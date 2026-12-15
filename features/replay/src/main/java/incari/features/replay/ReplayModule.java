package incari.features.replay;

import incari.framework.Category;
import incari.framework.Module;
import incari.framework.event.Events;
import incari.framework.game.Replay;
import incari.framework.hud.Anchor;
import incari.framework.hud.HudCanvas;
import incari.framework.hud.HudElement;
import incari.framework.hud.TextElement;
import incari.framework.hud.Tone;
import incari.framework.lang.Lang;
import incari.framework.setting.BooleanSetting;
import incari.framework.setting.IntSetting;
import incari.framework.setting.Key;
import incari.framework.setting.KeySetting;
import org.jspecify.annotations.Nullable;

/**
 * Replay (ADR 0078, ADR 0080): while it's on, the record key records the world the player is in
 * from that moment, and worlds can start recording on their own as they're joined; saved replays
 * can be watched again from a free camera, as the Replay Mod does. Recording and playing are the
 * client's ({@link Replay}); this module says when to record, how much room replays may take, and
 * gives the player keys, a recording light and a timeline while watching.
 */
public final class ReplayModule extends Module {

    /** Scancodes (USB HID) of the default keys: the Replay Mod's where it has one. */
    static final int KEY_B = 5;

    static final int KEY_H = 11;
    static final int KEY_I = 12;
    static final int KEY_J = 13;
    static final int KEY_K = 14;
    static final int KEY_L = 15;
    static final int KEY_M = 16;
    static final int KEY_O = 18;
    static final int KEY_P = 19;
    static final int KEY_R = 21;
    static final int KEY_U = 24;
    static final int KEY_Z = 29;
    static final int ENTER = 40;
    static final int F7 = 64;
    static final int RIGHT = 79;
    static final int LEFT = 80;
    static final int DOWN = 81;
    static final int UP = 82;

    /** How far the roll keys turn the camera each tick they're held, in degrees. */
    static final float ROLL_STEP = 2;

    /** The storage limit's steps: each is this many megabytes. */
    static final int LIMIT_STEP = 50;

    final KeySetting record = settings()
            .key("record", "Record key", Key.keyboard(F7))
            .describedAs("Starts recording the world you're in, from now. Press again to stop and save.");
    final BooleanSetting servers = settings()
            .bool("servers", "Record servers on join", false)
            .describedAs("Starts recording by itself as you join a server.");
    final BooleanSetting singleplayer = settings()
            .bool("singleplayer", "Record singleplayer on join", false)
            .describedAs("Starts recording by itself as you open a singleplayer world.");
    final IntSetting limit = settings()
            .integer("limit", "Storage limit", 0, 40, 10)
            .formattedAs(steps -> steps == 0 ? Lang.tr("No limit") : Lang.format("%s MB", steps * LIMIT_STEP))
            .describedAs("When a recording ends, the oldest replays past this are deleted. Replays you named or"
                    + " marked are kept.");
    final IntSetting skip = settings()
            .integer("skip", "Jump by (seconds)", 1, 60, 10)
            .describedAs("How far the back and forward keys jump while watching.");
    final KeySetting pause = settings()
            .key("pause", "Play/pause key", Key.keyboard(KEY_P))
            .describedAs("Pauses or plays the replay you're watching.");
    final KeySetting back = settings()
            .key("back", "Back key", Key.keyboard(LEFT))
            .describedAs("Jumps back in the replay you're watching.");
    final KeySetting forward = settings()
            .key("forward", "Forward key", Key.keyboard(RIGHT))
            .describedAs("Jumps forward in the replay you're watching.");
    final KeySetting faster = settings()
            .key("faster", "Faster key", Key.keyboard(UP))
            .describedAs("Plays the replay you're watching faster, up to 8x.");
    final KeySetting slower = settings()
            .key("slower", "Slower key", Key.keyboard(DOWN))
            .describedAs("Plays the replay you're watching slower, down to 0.25x.");
    final KeySetting timeline = settings()
            .key("timeline", "Timeline key", Key.keyboard(KEY_R))
            .describedAs("Opens the timeline: jump with the mouse, edit markers and the camera path.");
    final KeySetting marker = settings()
            .key("marker", "Marker key", Key.keyboard(KEY_M))
            .describedAs("Marks the moment, while recording or watching, to find it on the timeline.");
    final KeySetting players = settings()
            .key("players", "Players key", Key.keyboard(KEY_B))
            .describedAs("Lists the replay's players: watch from one, or hide them.");
    final KeySetting rollRight = settings()
            .key("roll-right", "Roll clockwise key", Key.keyboard(KEY_J))
            .describedAs("Tilts the camera clockwise while held.");
    final KeySetting rollLeft = settings()
            .key("roll-left", "Roll counterclockwise key", Key.keyboard(KEY_L))
            .describedAs("Tilts the camera counterclockwise while held.");
    final KeySetting rollReset = settings()
            .key("roll-reset", "Level camera key", Key.keyboard(KEY_K))
            .describedAs("Levels the camera again.");
    final KeySetting light = settings()
            .key("light", "Light key", Key.keyboard(KEY_Z))
            .describedAs("Lights the replay as by day, caves and nights too.");
    final KeySetting cameraKeyframe = settings()
            .key("camera-keyframe", "Camera keyframe key", Key.keyboard(KEY_I))
            .describedAs("Adds a camera keyframe where you are; the path's cursor then moves on 3 seconds.");
    final KeySetting timeKeyframe = settings()
            .key("time-keyframe", "Time keyframe key", Key.keyboard(KEY_U))
            .describedAs("Adds a time keyframe: the path shows this moment of the replay there.");
    final KeySetting playPath = settings()
            .key("play-path", "Play path key", Key.keyboard(ENTER))
            .describedAs("Plays the camera path from its start, or stops it.");
    final KeySetting preview = settings()
            .key("preview", "Show path key", Key.keyboard(KEY_H))
            .describedAs("Shows or hides the camera path as a line in the world.");
    final KeySetting smooth = settings()
            .key("smooth", "Smooth path key", Key.keyboard(KEY_O))
            .describedAs("Switches the camera path between curves and straight lines.");

    /** Replay, off until the player turns it on. */
    @SuppressWarnings("this-escape") // Listeners and HUD are registered before the system holds it.
    public ReplayModule() {
        super("replay", "Replay", "Record what you play and watch it again from any angle.", Category.UTILITY);
        settings()
                .action("open", "Saved replays", "Open", () -> replay().openReplays())
                .describedAs("Lists your replays, to watch, download or delete.");
        menuButton("replays", "Replays", "replay", () -> replay().openReplays());
        servers.onChange(this::applyRecording);
        singleplayer.onChange(this::applyRecording);
        limit.onChange(this::applyLimit);
        record.onPress(() -> {
            Replay replay = replay();
            if (replay.recording()) {
                replay.stopRecording();
            } else {
                replay.startRecording();
            }
        });
        pause.onPress(() -> {
            Replay replay = replay();
            if (replay.watching()) {
                replay.setPaused(!replay.paused());
            }
        });
        back.onPress(() -> jump(-1));
        forward.onPress(() -> jump(1));
        faster.onPress(() -> {
            Replay replay = replay();
            if (replay.watching()) {
                replay.setSpeed(ReplayClock.step(replay.speed(), true));
            }
        });
        slower.onPress(() -> {
            Replay replay = replay();
            if (replay.watching()) {
                replay.setSpeed(ReplayClock.step(replay.speed(), false));
            }
        });
        timeline.onPress(() -> whileWatching(Replay::openTimeline));
        marker.onPress(() -> {
            Replay replay = replay();
            if (replay.watching() || replay.recording()) {
                replay.mark();
            }
        });
        players.onPress(() -> whileWatching(Replay::openPlayers));
        rollReset.onPress(() -> whileWatching(replay -> replay.roll(0)));
        light.onPress(() -> whileWatching(replay -> replay.setLit(!replay.lit())));
        cameraKeyframe.onPress(() -> whileWatching(Replay::addCameraKeyframe));
        timeKeyframe.onPress(() -> whileWatching(Replay::addTimeKeyframe));
        playPath.onPress(() -> whileWatching(replay -> replay.playPath(!replay.playingPath())));
        preview.onPress(() -> whileWatching(replay -> replay.setPathShown(!replay.pathShown())));
        smooth.onPress(() -> whileWatching(replay -> replay.setSmoothPath(!replay.smoothPath())));
        on(Events.TICK, this::rollHeld);
        hud(new RecordingLight());
        hud(new Timeline());
    }

    @Override
    protected void onEnable() {
        applyRecording();
        applyLimit();
    }

    @Override
    protected void onDisable() {
        Replay replay = replay();
        replay.record(false, false);
        replay.stopRecording();
    }

    private void applyRecording() {
        if (isEnabled()) {
            replay().record(servers.get(), singleplayer.get());
        }
    }

    private void applyLimit() {
        if (isEnabled()) {
            replay().setStorageLimit(limit.get() * LIMIT_STEP);
        }
    }

    private Replay replay() {
        return system().game().replay();
    }

    private void whileWatching(java.util.function.Consumer<Replay> action) {
        Replay replay = replay();
        if (replay.watching()) {
            action.accept(replay);
        }
    }

    private void rollHeld() {
        if (rollRight.isDown() == rollLeft.isDown()) {
            return;
        }
        Replay replay = replay();
        if (replay.watching()) {
            replay.roll(rollRight.isDown() ? ROLL_STEP : -ROLL_STEP);
        }
    }

    private void jump(int direction) {
        Replay replay = replay();
        if (replay.watching()) {
            replay.seek(Math.max(0, replay.position() + direction * 1000L * skip.get()));
        }
    }

    /** "REC 1:23  12 MB" in the top left while recording. */
    final class RecordingLight extends TextElement {

        private long shownSecond = -1;
        private long shownMegabytes = -1;
        private String text = "";

        RecordingLight() {
            super("recording", "Recording light", Anchor.TOP_LEFT, 4, 4);
        }

        @Override
        protected @Nullable String text(HudCanvas canvas) {
            Replay replay = replay();
            if (!replay.recording()) {
                return canvas.editing() ? "REC 0:00  4 MB" : null;
            }
            long second = replay.recordedMillis() / 1000;
            long megabytes = replay.recordedBytes() / (1024 * 1024);
            if (second != shownSecond || megabytes != shownMegabytes) {
                shownSecond = second;
                shownMegabytes = megabytes;
                text = "REC " + ReplayTimes.format(second * 1000) + "  " + Lang.format("%s MB", megabytes);
            }
            return text;
        }

        @Override
        protected Tone tone() {
            return Tone.NEGATIVE;
        }

        @Override
        protected String widest() {
            return "REC 00:00  0000 MB";
        }
    }

    /** While watching: how far along the replay is, its time, speed and whether it's paused. */
    final class Timeline extends HudElement {

        static final int WIDTH = 220;
        static final int BAR = 3;

        private long shownSecond = -1;
        private long shownLength = -1;
        private float shownSpeed = -1;
        private int shownState = -1;
        private @Nullable String shownStatus;
        private String left = "";
        private String right = "";

        Timeline() {
            super("timeline", "Timeline", Anchor.BOTTOM, 0, 6);
        }

        @Override
        public boolean isVisible() {
            return replay().watching();
        }

        @Override
        public int width(HudCanvas canvas) {
            return WIDTH;
        }

        @Override
        public int height(HudCanvas canvas) {
            return canvas.lineHeight() + BAR + 9;
        }

        @Override
        @SuppressWarnings("ReferenceEquality") // Lang hands out the same String until the language changes.
        public void draw(HudCanvas canvas) {
            Replay replay = replay();
            boolean sample = !replay.watching();
            long position = sample ? 83_000 : replay.position();
            long length = sample ? 300_000 : replay.length();
            float speed = sample ? 1 : replay.speed();
            int state = sample ? 0 : replay.playingPath() ? 3 : replay.seeking() ? 2 : replay.paused() ? 1 : 0;
            long second = position / 1000;
            if (second != shownSecond || length != shownLength) {
                shownSecond = second;
                shownLength = length;
                left = ReplayTimes.format(position) + (length > 0 ? " / " + ReplayTimes.format(length) : "");
            }
            String status = state == 3
                    ? Lang.tr("Path")
                    : state == 2 ? Lang.tr("Catching up") : state == 1 ? Lang.tr("Paused") : "";
            if (speed != shownSpeed || state != shownState || status != shownStatus) {
                shownSpeed = speed;
                shownState = state;
                shownStatus = status;
                right = status.isEmpty() ? ReplayTimes.speed(speed) : status + "  " + ReplayTimes.speed(speed);
            }
            int height = height(canvas);
            canvas.fill(0, 0, WIDTH, height, Tone.BACKGROUND);
            canvas.text(left, 4, 3, Tone.TEXT);
            canvas.text(right, WIDTH - 4 - canvas.textWidth(right), 3, state == 0 ? Tone.MUTED : Tone.WARNING);
            int barY = height - BAR - 3;
            canvas.fill(4, barY, WIDTH - 8, BAR, Tone.EDGE);
            if (length > 0) {
                int filled = (int) ((WIDTH - 8) * Math.min(1, position / (double) length));
                canvas.fill(4, barY, filled, BAR, Tone.ACCENT);
                int markers = sample ? 0 : replay.markers();
                for (int i = 0; i < markers; i++) {
                    int x = 4 + (int) ((WIDTH - 9) * Math.min(1, replay.markerAt(i) / (double) length));
                    canvas.fill(x, barY - 2, 1, BAR + 4, Tone.WARNING);
                }
            }
        }
    }
}
