package incari.client.replay;

import incari.client.modules.ModuleEffects;
import incari.client.recorder.ScreenRecorder;
import incari.features.replay.CameraPath;
import incari.features.replay.ReplayClock;
import incari.features.replay.ReplayTimes;
import incari.features.replay.format.ReplayExtras;
import incari.framework.game.Replay;
import incari.framework.lang.Lang;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Replays as the Replay module sees them ({@link Replay}, ADR 0078): recording through {@link
 * ReplayTap}, and the replay being watched, if any ({@link ReplayPlayback}), with what it keeps in
 * its file's trailer ({@link ReplayExtras}: markers, the camera path, hidden players). Game thread.
 */
public final class Replays implements Replay {

    /** The one there is. */
    public static final Replays INSTANCE = new Replays();

    private static final Logger LOGGER = LoggerFactory.getLogger(Replays.class);
    private static final SystemToast.SystemToastId PROBLEM = new SystemToast.SystemToastId();

    /** How far the path's cursor moves on after a camera keyframe added by key, in milliseconds. */
    static final long KEYFRAME_STEP = 3_000;

    /** The players hidden, as the renderer reads them: replaced whole, never changed in place. */
    private static volatile Set<UUID> hiddenNow = Set.of();

    /** One clock for every replay: the speed carries over. */
    private final ReplayClock clock = new ReplayClock();

    private @Nullable ReplayPlayback playback;

    /**
     * Whether a jump was made while paused: it plays until the world is shown again (a moment
     * before the world exists would leave the loading screen up for good), then pauses.
     */
    private boolean pauseWhenShown;

    /** The playback a jump back is about to replace: it plays no more meanwhile. */
    private @Nullable ReplayPlayback restarting;

    private @Nullable Path file;
    private ReplayExtras extras = new ReplayExtras();

    /** Whether the player just left a replay: the multiplayer screen it leaves to becomes the list. */
    private boolean leftReplay;

    private boolean lit;
    private boolean pathShown = true;
    private long pathCursor;
    /** Where the last camera keyframe added by key went, while the cursor's moved on from it; else -1. */
    private long keyedAt = -1;

    /** The path: not playing, waiting for the replay to reach its start, or playing. */
    private PathState pathState = PathState.STOPPED;

    /** Whether the path playing is being rendered: recorded to a video, the HUD hidden. */
    private boolean rendering;

    /** Whether the render's recording was asked for: from then, its recorder stopping ends the render. */
    private boolean renderAsked;

    /** Whether the render hid the HUD (and shows it again when done). */
    private boolean renderHidHud;

    private enum PathState {
        STOPPED,
        WAITING,
        PLAYING
    }

    private Replays() {}

    /** Once a client tick (IncariTicks): the recording, then the replay being watched. */
    public static void tick(Minecraft minecraft) {
        ReplayTap.tick(minecraft);
        INSTANCE.tickPlayback(minecraft);
    }

    /**
     * Hook ({@code ModuleNoRender.hides}): whether {@code entity} is a player the viewer hid in the
     * replay. Render thread; a hot path.
     */
    public static boolean hides(Entity entity) {
        Set<UUID> hidden = hiddenNow;
        return !hidden.isEmpty() && entity instanceof Player && hidden.contains(entity.getUUID());
    }

    private void tickPlayback(Minecraft minecraft) {
        if (leftReplay) {
            leftReplay = false;
            // Leaving a replay from the pause menu goes where leaving a server does: back to the list instead.
            if (minecraft.gui.screen() instanceof JoinMultiplayerScreen) {
                minecraft.gui.setScreen(new ReplayListScreen(new TitleScreen()));
            }
        }
        ReplayPlayback current = playback;
        if (current == null) {
            return;
        }
        if (current.left()) {
            left();
            return;
        }
        ReplayCamera.roll(ReplayCamera.roll());
        if (current == restarting) {
            // Played on, it would reach the jump's target in the old world and end the jump.
            return;
        }
        try {
            current.tick(minecraft);
        } catch (IOException e) {
            // Damaged from here on: it stays where it got to.
            LOGGER.warn("Couldn't read on in the replay {}", current.file(), e);
            tell(
                    minecraft,
                    Lang.tr("Replay damaged here"),
                    e.getMessage() != null ? e.getMessage() : Lang.tr("It can't be read on."));
            current.close();
            current.stopReading();
        }
        if (pauseWhenShown
                && !clock.seeking()
                && minecraft.level != null
                && minecraft.player != null
                && !(minecraft.gui.screen() instanceof net.minecraft.client.gui.screens.LevelLoadingScreen)) {
            pauseWhenShown = false;
            clock.setPaused(true);
        }
        tickPath(minecraft);
        if (lit) {
            ModuleEffects.brightness(1);
        }
    }

    private void left() {
        ReplayPlayback current = playback;
        playback = null;
        restarting = null;
        pauseWhenShown = false;
        if (current != null) {
            current.close();
            ReplayFiles.release(current.file());
        }
        stopPath(false);
        clock.stopDriving();
        if (lit) {
            lit = false;
            ModuleEffects.brightness(0);
        }
        ReplayCamera.level();
        hiddenNow = Set.of();
        file = null;
        extras = new ReplayExtras();
        leftReplay = true;
    }

    /**
     * Starts watching the replay in {@code file}, leaving the world the player is in. Not from
     * within a tick: from a screen.
     *
     * @return null if it started, else why not, to show
     */
    public @Nullable String watch(Minecraft minecraft, Path file) {
        ReplayPlayback previous = playback;
        playback = null;
        if (previous != null) {
            previous.close();
        }
        stopPath(false);
        try {
            ReplayExtras read;
            try (RandomAccessFile random = new RandomAccessFile(file.toFile(), "r")) {
                read = ReplayExtras.read(random);
            }
            playback = ReplayPlayback.open(minecraft, file, clock, 0, null);
            this.file = file;
            extras = read;
            hiddenNow = Set.copyOf(read.hidden());
            pathCursor = 0;
            keyedAt = -1;
            return null;
        } catch (IOException e) {
            LOGGER.warn("Couldn't watch the replay {}", file, e);
            return e.getMessage() != null ? e.getMessage() : Lang.tr("It can't be read.");
        }
    }

    /** Writes the replay's markers, path and hidden players into its file. */
    void save() {
        Path current = file;
        if (current == null) {
            return;
        }
        try (RandomAccessFile random = new RandomAccessFile(current.toFile(), "rw")) {
            extras.write(random);
        } catch (IOException e) {
            LOGGER.warn("Couldn't save the replay's markers and path in {}", current, e);
            tell(Minecraft.getInstance(), Lang.tr("Couldn't save the changes"), String.valueOf(e.getMessage()));
        }
    }

    /** The replay's file, while watching. */
    @Nullable
    Path file() {
        return file;
    }

    /** The replay's markers, path and hidden players. */
    ReplayExtras extras() {
        return extras;
    }

    CameraPath path() {
        return extras.path();
    }

    @Override
    public void record(boolean servers, boolean singleplayer) {
        ReplayTap.record(servers, singleplayer);
    }

    @Override
    public boolean recording() {
        return ReplayTap.recording() != null;
    }

    @Override
    public long recordedMillis() {
        ReplayRecorder current = ReplayTap.recording();
        return current != null ? current.millis() : 0;
    }

    @Override
    public long recordedBytes() {
        ReplayRecorder current = ReplayTap.recording();
        return current != null ? current.bytes() : 0;
    }

    @Override
    public void startRecording() {
        ReplayTap.start(Minecraft.getInstance());
    }

    @Override
    public void stopRecording() {
        ReplayTap.stop();
    }

    @Override
    public void setStorageLimit(int megabytes) {
        ReplayTap.limit(megabytes);
    }

    @Override
    public boolean watching() {
        return playback != null;
    }

    @Override
    public long position() {
        return clock.position();
    }

    @Override
    public long length() {
        return clock.length();
    }

    @Override
    public boolean paused() {
        return clock.paused();
    }

    @Override
    public boolean seeking() {
        return clock.seeking();
    }

    @Override
    public float speed() {
        return clock.speed();
    }

    @Override
    public void setPaused(boolean paused) {
        if (playback == null) {
            return;
        }
        if (pathState != PathState.STOPPED) {
            // Pausing takes the replay back from the path.
            stopPath(true);
            clock.setPaused(paused);
            return;
        }
        if (!paused && clock.length() > 0 && clock.position() >= clock.length()) {
            // Play at the end: from the start again.
            seek(0);
            pauseWhenShown = false;
        }
        clock.setPaused(paused);
    }

    @Override
    public void setSpeed(float speed) {
        clock.setSpeed(speed);
    }

    @Override
    public void seek(long millis) {
        if (pathState == PathState.PLAYING) {
            stopPath(true);
        }
        jump(millis);
    }

    private void jump(long millis) {
        ReplayPlayback current = playback;
        if (current == null || !clock.seek(millis)) {
            return;
        }
        // Back: the replay again from the start, caught up fast. Joining anew mid-tick would pull
        // the world out from under the rest of the tick, so it waits for the next.
        Minecraft minecraft = Minecraft.getInstance();
        double[] camera = ReplayPlayback.camera(minecraft);
        // Catching up from now: the timeline shows the target, not the time being left.
        clock.restartAt(Math.max(0, millis));
        if (clock.paused() && pathState == PathState.STOPPED) {
            clock.setPaused(false);
            pauseWhenShown = true;
        }
        restarting = current;
        minecraft.schedule(minecraft.wrapRunnable(() -> restart(minecraft, current, Math.max(0, millis), camera)));
    }

    private void restart(Minecraft minecraft, ReplayPlayback from, long millis, double @Nullable [] camera) {
        if (restarting == from) {
            restarting = null;
        }
        if (playback != from) {
            return;
        }
        from.close();
        playback = null;
        try {
            playback = ReplayPlayback.open(minecraft, from.file(), clock, millis, camera);
        } catch (IOException e) {
            LOGGER.warn("Couldn't jump back in the replay {}", from.file(), e);
            tell(minecraft, Lang.tr("Couldn't jump back"), e.getMessage() != null ? e.getMessage() : "");
            left();
        }
    }

    @Override
    public void openReplays() {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.gui.setScreen(new ReplayListScreen(minecraft.gui.screen()));
    }

    @Override
    public void openTimeline() {
        Minecraft minecraft = Minecraft.getInstance();
        if (playback != null) {
            minecraft.gui.setScreen(new ReplayTimelineScreen(this));
        }
    }

    @Override
    public void openPlayers() {
        Minecraft minecraft = Minecraft.getInstance();
        if (playback != null && minecraft.level != null) {
            minecraft.gui.setScreen(new ReplayPlayersScreen(this, minecraft.gui.screen()));
        }
    }

    // Markers.

    @Override
    public void mark() {
        Minecraft minecraft = Minecraft.getInstance();
        if (playback != null) {
            long at = clock.position();
            extras.mark(new ReplayExtras.Marker(at, ""));
            save();
            say(minecraft, Lang.format("Marker at %s", ReplayTimes.format(at)));
            return;
        }
        ReplayRecorder recording = ReplayTap.recording();
        if (recording != null) {
            long at = recording.mark();
            say(minecraft, Lang.format("Marker at %s", ReplayTimes.format(at)));
        }
    }

    @Override
    public int markers() {
        return extras.markers().size();
    }

    @Override
    public long markerAt(int index) {
        List<ReplayExtras.Marker> markers = extras.markers();
        return index < markers.size() ? markers.get(index).at() : 0;
    }

    void renameMarker(ReplayExtras.Marker marker, String name) {
        List<ReplayExtras.Marker> markers = extras.markers();
        int i = markers.indexOf(marker);
        if (i >= 0) {
            markers.set(i, new ReplayExtras.Marker(marker.at(), name.strip()));
            save();
        }
    }

    void removeMarker(ReplayExtras.Marker marker) {
        if (extras.markers().remove(marker)) {
            save();
        }
    }

    // Players.

    boolean hidden(UUID player) {
        return extras.hidden().contains(player);
    }

    void setHidden(UUID player, boolean hide) {
        boolean changed = hide ? extras.hidden().add(player) : extras.hidden().remove(player);
        if (changed) {
            hiddenNow = Set.copyOf(extras.hidden());
            save();
        }
    }

    void setAllHidden(List<UUID> players, boolean hide) {
        Set<UUID> before = new HashSet<>(extras.hidden());
        if (hide) {
            extras.hidden().addAll(players);
        } else {
            extras.hidden().clear();
        }
        if (!before.equals(extras.hidden())) {
            hiddenNow = Set.copyOf(extras.hidden());
            save();
        }
    }

    // The camera.

    @Override
    public void roll(float degrees) {
        if (playback == null) {
            return;
        }
        float to = degrees == 0 ? 0 : ReplayCamera.roll() + degrees;
        // Kept within a turn either way.
        to = to > 180 ? to - 360 : to < -180 ? to + 360 : to;
        if (degrees == 0) {
            ReplayCamera.level();
        } else {
            ReplayCamera.roll(to);
        }
    }

    @Override
    public boolean lit() {
        return lit;
    }

    @Override
    public void setLit(boolean lit) {
        if (playback == null || this.lit == lit) {
            return;
        }
        this.lit = lit;
        // Off: Fullbright, if it's on, takes over again next tick.
        ModuleEffects.brightness(lit ? 1 : 0);
        say(Minecraft.getInstance(), lit ? Lang.tr("Light on") : Lang.tr("Light off"));
    }

    // The camera path.

    @Override
    public boolean pathShown() {
        return pathShown;
    }

    @Override
    public void setPathShown(boolean shown) {
        if (pathShown != shown) {
            pathShown = shown;
            if (playback != null) {
                say(Minecraft.getInstance(), shown ? Lang.tr("Path shown") : Lang.tr("Path hidden"));
            }
        }
    }

    @Override
    public boolean smoothPath() {
        return extras.path().smooth();
    }

    @Override
    public void setSmoothPath(boolean smooth) {
        if (playback == null || extras.path().smooth() == smooth) {
            return;
        }
        extras.path().setSmooth(smooth);
        save();
        say(Minecraft.getInstance(), smooth ? Lang.tr("Path: smooth curves") : Lang.tr("Path: straight lines"));
    }

    @Override
    public long pathPosition() {
        return pathState == PathState.PLAYING ? (long) ReplayCamera.pathMillis() : pathCursor;
    }

    @Override
    public long pathLength() {
        return extras.path().length();
    }

    /** Moves the path's cursor (the timeline). */
    void setPathCursor(long millis) {
        pathCursor = Math.max(0, millis);
        keyedAt = -1;
    }

    @Override
    public void addCameraKeyframe() {
        addCameraKeyframe(true);
    }

    /**
     * A camera keyframe where the camera is, at the path's cursor.
     *
     * @param stepOn whether the cursor then moves on (a key press, laying a path spot by spot)
     */
    void addCameraKeyframe(boolean stepOn) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (playback == null || player == null || pathState != PathState.STOPPED) {
            return;
        }
        Entity view = minecraft.getCameraEntity() != null ? minecraft.getCameraEntity() : player;
        CameraPath path = extras.path();
        long at = pathCursor;
        path.put(new CameraPath.Place(
                at, view.getX(), view.getEyeY(), view.getZ(), view.getYRot(), view.getXRot(), ReplayCamera.roll()));
        boolean last = path.places().get(path.places().size() - 1).at() == at;
        if (stepOn && last) {
            keyedAt = at;
            pathCursor = at + KEYFRAME_STEP;
        }
        save();
        say(minecraft, Lang.format("Camera keyframe %s at %s", path.places().size(), ReplayTimes.format(at)));
    }

    @Override
    public void addTimeKeyframe() {
        if (playback == null || pathState != PathState.STOPPED) {
            return;
        }
        // Pressed at the same spot as a camera keyframe, before or after it: it goes with that one.
        long at = keyedAt >= 0 ? keyedAt : pathCursor;
        CameraPath path = extras.path();
        path.put(new CameraPath.TimeKey(at, clock.position()));
        save();
        say(
                Minecraft.getInstance(),
                Lang.format(
                        "Time keyframe at %s: shows %s", ReplayTimes.format(at), ReplayTimes.format(clock.position())));
    }

    void removePlace(long at) {
        if (extras.path().removePlace(at)) {
            save();
        }
    }

    void removeTime(long at) {
        if (extras.path().removeTime(at)) {
            save();
        }
    }

    void movePlace(long from, long to) {
        if (extras.path().movePlace(from, to)) {
            save();
        }
    }

    void moveTime(long from, long to) {
        if (extras.path().moveTime(from, to)) {
            save();
        }
    }

    void clearPath() {
        extras.path().clear();
        pathCursor = 0;
        keyedAt = -1;
        save();
    }

    /** Puts the camera at the path's camera keyframe at {@code at}. */
    void goTo(CameraPath.Place place) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        Minecraft.getInstance().setCameraEntity(player);
        player.snapTo(place.x(), place.y() - player.getEyeHeight(), place.z(), place.yaw(), place.pitch());
        ReplayCamera.roll(place.roll());
        setPathCursor(place.at());
    }

    @Override
    public boolean playingPath() {
        return pathState != PathState.STOPPED;
    }

    @Override
    public void playPath(boolean play) {
        Minecraft minecraft = Minecraft.getInstance();
        if (playback == null) {
            return;
        }
        if (!play) {
            stopPath(true);
            return;
        }
        if (pathState != PathState.STOPPED) {
            return;
        }
        CameraPath path = extras.path();
        String problem = path.problem();
        if (problem != null) {
            say(minecraft, problem);
            return;
        }
        LocalPlayer player = minecraft.player;
        if (player != null) {
            minecraft.setCameraEntity(player);
        }
        pathState = PathState.WAITING;
        long start = path.replayTime(0);
        if (start >= 0) {
            clock.stopDriving();
            jump(start);
        }
    }

    /** Whether this platform can render a path to a video: the browser's screen recorder (ADR 0062). */
    public boolean canRender() {
        return ScreenRecorder.supported();
    }

    /** Whether the path playing is being rendered. */
    public boolean rendering() {
        return rendering;
    }

    /**
     * Renders the camera path to a video (ADR 0078): plays it with the HUD hidden while the
     * screen recorder records the game's picture and sound, from the path's first frame to its
     * last. The video downloads when it ends; stopping the path, or the recorder, ends it early.
     */
    public void renderPath() {
        Minecraft minecraft = Minecraft.getInstance();
        if (playback == null || pathState != PathState.STOPPED) {
            return;
        }
        if (!ScreenRecorder.supported()) {
            say(minecraft, Lang.tr("Rendering is in the browser only: here, record Play path with a screen recorder"));
            return;
        }
        if (ScreenRecorder.active()) {
            say(minecraft, Lang.tr("The screen recorder is on: stop it first (F8)"));
            return;
        }
        playPath(true);
        rendering = pathState != PathState.STOPPED;
    }

    private void tickPath(Minecraft minecraft) {
        if (pathState == PathState.STOPPED) {
            return;
        }
        CameraPath path = extras.path();
        LocalPlayer player = minecraft.player;
        if (rendering && renderAsked && !ScreenRecorder.active()) {
            // The recorder stopped (F8, or it failed): what it recorded has downloaded.
            stopPath(true);
            say(minecraft, Lang.tr("Render stopped"));
            return;
        }
        if (pathState == PathState.WAITING) {
            // Starts once the world is shown: not under a loading screen, or any other.
            if (clock.seeking() || player == null || minecraft.gui.screen() != null) {
                return;
            }
            if (rendering && !ScreenRecorder.recording()) {
                if (!renderAsked) {
                    // The first frame recorded is the path's first: the camera waits there, HUD hidden.
                    double[] start = new double[6];
                    path.pose(0, start);
                    player.snapTo(
                            start[0], start[1] - player.getEyeHeight(), start[2], (float) start[3], (float) start[4]);
                    player.setDeltaMovement(0, 0, 0);
                    ReplayCamera.roll((float) start[5]);
                    clock.setPaused(true);
                    if (!minecraft.gui.hud.isHidden()) {
                        minecraft.gui.hud.toggle();
                        renderHidHud = true;
                    }
                    minecraft.gui.hud.setOverlayMessage(Component.empty(), false);
                    renderAsked = ScreenRecorder.startClean("incari-replay");
                    if (!renderAsked) {
                        stopPath(true);
                        say(minecraft, Lang.tr("Couldn't start recording"));
                    }
                }
                return;
            }
            pathState = PathState.PLAYING;
            clock.setPaused(false);
            ReplayCamera.play(path);
        }
        double at = ReplayCamera.pathMillis();
        if (path.times().size() >= 2) {
            clock.drive(path.replayTime(at), path.rate(at));
        }
        double[] pose = new double[6];
        path.pose(at, pose);
        if (player != null) {
            // The player goes along, so the world loads and is culled around the camera.
            player.snapTo(pose[0], pose[1] - player.getEyeHeight(), pose[2], (float) pose[3], (float) pose[4]);
            player.setDeltaMovement(0, 0, 0);
        }
        if (at >= path.length()) {
            ReplayCamera.roll((float) pose[5]);
            boolean rendered = rendering;
            stopPath(true);
            say(minecraft, rendered ? Lang.tr("Rendered: the video downloads") : Lang.tr("Path done"));
        }
    }

    /** Stops the path; {@code pause} pauses the replay where it got to. */
    private void stopPath(boolean pause) {
        if (pathState == PathState.STOPPED) {
            return;
        }
        boolean wasDriving = clock.driving();
        pathState = PathState.STOPPED;
        if (rendering) {
            rendering = false;
            if (renderAsked && ScreenRecorder.active()) {
                ScreenRecorder.stop();
            }
            renderAsked = false;
            Minecraft minecraft = Minecraft.getInstance();
            if (renderHidHud && minecraft.gui.hud.isHidden()) {
                minecraft.gui.hud.toggle();
            }
            renderHidHud = false;
        }
        ReplayCamera.play(null);
        clock.stopDriving();
        if (pause && (wasDriving || !clock.paused())) {
            clock.setPaused(true);
        }
    }

    static void say(Minecraft minecraft, String message) {
        minecraft.gui.hud.setOverlayMessage(Component.literal(message), false);
    }

    private static void tell(Minecraft minecraft, String title, String message) {
        SystemToast.addOrUpdate(
                minecraft.gui.toastManager(), PROBLEM, Component.literal(title), Component.literal(message));
    }
}
