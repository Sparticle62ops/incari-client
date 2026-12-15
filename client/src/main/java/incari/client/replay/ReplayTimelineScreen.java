package incari.client.replay;

import com.mojang.blaze3d.platform.InputConstants;
import incari.client.modules.TextEntryScreen;
import incari.client.ui.Theme;
import incari.client.ui.Ui;
import incari.features.replay.CameraPath;
import incari.features.replay.ReplayClock;
import incari.features.replay.ReplayTimes;
import incari.features.replay.format.ReplayExtras;
import incari.framework.lang.Lang;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/**
 * The timeline of the replay being watched (ADR 0078), over the world, which keeps playing. Its
 * bar: click or drag to jump; its markers: right-click one to jump to it, double-click to name it.
 * Below, the camera path, as the Replay Mod's keyframe timeline: click to put the cursor, add
 * camera and time keyframes there, drag one to move it, right-click to go to it, Delete to remove
 * the one selected; then play the path. Space, the arrow keys and Escape work too.
 */
final class ReplayTimelineScreen extends Screen {

    private static final long STEP = 10_000;
    private static final int PAD = 8;
    private static final int BAR_HEIGHT = 6;
    private static final int TRACK_HEIGHT = 14;
    private static final int BUTTON = 52;
    /** How near (in pixels) a click must be to a marker or keyframe to take it. */
    private static final int REACH = 3;
    /** Keyframes snap to this, in milliseconds. */
    private static final long SNAP = 100;

    private static final int PLACE_COLOR = 0xFF40FF60;
    private static final int TIME_COLOR = 0xFF40C8FF;
    private static final int MARKER_COLOR = 0xFFFFC040;

    private enum Kind {
        NONE,
        MARKER,
        PLACE,
        TIME
    }

    private final Replays replays;
    private int panelX;
    private int panelY;
    private int panelWidth;
    private int panelHeight;
    private int barX;
    private int barY;
    private int barWidth;
    private int trackY;
    private boolean dragging;

    private Kind selected = Kind.NONE;
    private long selectedAt;
    private ReplayExtras.@Nullable Marker selectedMarker;
    /** A keyframe being dragged along the track, from where. */
    private boolean draggingKey;

    private double dragStartX;

    private @Nullable Button playButton;
    private @Nullable Button pathButton;
    private @Nullable Button renderButton;
    private @Nullable Button showButton;
    private @Nullable Button smoothButton;
    private @Nullable Button addCamera;
    private @Nullable Button addTime;
    private @Nullable Button clear;

    ReplayTimelineScreen(Replays replays) {
        super(Component.literal(Lang.tr("Replay timeline")));
        this.replays = replays;
    }

    @Override
    protected void init() {
        // The action bar's message ("Camera keyframe 2 at 0:03") would show through the panel.
        minecraft.gui.hud.setOverlayMessage(Component.empty(), false);
        panelWidth = Math.min(this.width - 16, 400);
        panelHeight = PAD
                + 10
                + 4
                + BAR_HEIGHT
                + 6
                + Theme.CONTROL_HEIGHT
                + 10
                + 10
                + 4
                + TRACK_HEIGHT
                + 6
                + Theme.CONTROL_HEIGHT
                + PAD;
        panelX = (this.width - panelWidth) / 2;
        panelY = this.height - panelHeight - 8;
        barX = panelX + PAD;
        barWidth = panelWidth - 2 * PAD;
        barY = panelY + PAD + 10 + 4;
        int y = barY + BAR_HEIGHT + 6;
        int each = Math.min(BUTTON, (barWidth - 5 * 2) / 6);
        int x = panelX + (panelWidth - (6 * each + 5 * 2)) / 2;
        add(Ui.button(Component.literal("-10s"), each, () -> replays.seek(replays.position() - STEP)), x, y);
        x += each + 2;
        playButton = add(Ui.button(playLabel(), each, this::togglePause), x, y);
        x += each + 2;
        add(Ui.button(Component.literal("+10s"), each, () -> replays.seek(replays.position() + STEP)), x, y);
        x += each + 2;
        add(Ui.button(Component.literal(Lang.tr("Slower")), each, () -> replays.setSpeed(step(false))), x, y);
        x += each + 2;
        add(Ui.button(Component.literal(Lang.tr("Faster")), each, () -> replays.setSpeed(step(true))), x, y);
        x += each + 2;
        Button marker = add(Ui.button(Component.literal(Lang.tr("Marker")), each, replays::mark), x, y);
        marker.setTooltip(Tooltip.create(Component.literal(Lang.tr("Marks this moment on the timeline."))));

        trackY = y + Theme.CONTROL_HEIGHT + 10 + 10 + 4;
        y = trackY + TRACK_HEIGHT + 6;
        int buttons = 8;
        each = Math.min(BUTTON, (barWidth - (buttons - 1) * 2) / buttons);
        x = panelX + (panelWidth - (buttons * each + (buttons - 1) * 2)) / 2;
        addCamera = add(
                Ui.button(Component.literal(Lang.tr("+ Camera")), each, () -> replays.addCameraKeyframe(false)), x, y);
        addCamera.setTooltip(
                Tooltip.create(
                        Component.literal(
                                Lang.tr(
                                        "A camera keyframe at the cursor: where the camera is now. Fly there first (I adds one as you fly)."))));
        x += each + 2;
        addTime = add(Ui.button(Component.literal(Lang.tr("+ Time")), each, replays::addTimeKeyframe), x, y);
        addTime.setTooltip(Tooltip.create(Component.literal(
                Lang.tr("A time keyframe at the cursor: the path shows this moment of the replay there."))));
        x += each + 2;
        pathButton = add(
                Ui.button(pathLabel(), each, () -> {
                    replays.playPath(!replays.playingPath());
                    if (replays.playingPath()) {
                        onClose();
                    }
                }),
                x,
                y);
        x += each + 2;
        renderButton = add(
                Ui.button(Component.literal(Lang.tr("Render")), each, () -> {
                    replays.renderPath();
                    if (replays.playingPath()) {
                        onClose();
                    }
                }),
                x,
                y);
        renderButton.setTooltip(
                Tooltip.create(
                        Component.literal(
                                replays.canRender()
                                        ? Lang.tr(
                                                "Records the path to a video, without the HUD: it downloads when the path ends. Uses the screen recorder's settings.")
                                        : Lang.tr(
                                                "Records the path to a video: in the browser only. Here, use a screen recorder and Play path."))));
        x += each + 2;
        showButton = add(Ui.button(showLabel(), each, () -> replays.setPathShown(!replays.pathShown())), x, y);
        x += each + 2;
        smoothButton = add(Ui.button(smoothLabel(), each, () -> replays.setSmoothPath(!replays.smoothPath())), x, y);
        x += each + 2;
        clear = add(
                Ui.button(Component.literal(Lang.tr("Clear")), each, () -> {
                    replays.clearPath();
                    selected = Kind.NONE;
                }),
                x,
                y);
        clear.setTooltip(Tooltip.create(Component.literal(Lang.tr("Removes every keyframe of the path."))));
        x += each + 2;
        add(Ui.button(CommonComponents.GUI_DONE, each, this::onClose), x, y);
    }

    private Button add(Button button, int x, int y) {
        button.setPosition(x, y);
        return addRenderableWidget(button);
    }

    private float step(boolean up) {
        return ReplayClock.step(replays.speed(), up);
    }

    private void togglePause() {
        replays.setPaused(!replays.paused());
    }

    private Component playLabel() {
        return Component.literal(replays.paused() || replays.playingPath() ? Lang.tr("Play") : Lang.tr("Pause"));
    }

    private Component pathLabel() {
        return Component.literal(replays.playingPath() ? Lang.tr("Stop") : Lang.tr("Play path"));
    }

    private Component showLabel() {
        return Component.literal(replays.pathShown() ? Lang.tr("Hide path") : Lang.tr("Show path"));
    }

    private Component smoothLabel() {
        return Component.literal(replays.smoothPath() ? Lang.tr("Curved") : Lang.tr("Straight"));
    }

    @Override
    public void tick() {
        if (!replays.watching()) {
            onClose();
            return;
        }
        label(playButton, playLabel());
        label(pathButton, pathLabel());
        label(showButton, showLabel());
        label(smoothButton, smoothLabel());
        boolean editing = !replays.playingPath();
        for (Button button : new Button[] {addCamera, addTime, clear}) {
            if (button != null) {
                button.active = editing;
            }
        }
        if (renderButton != null) {
            renderButton.active = editing && replays.canRender();
        }
    }

    private static void label(@Nullable Button button, Component label) {
        if (button != null) {
            button.setMessage(label);
        }
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
        // The replay is what's being looked at: no blur, no tint.
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
        graphics.fill(panelX, panelY, panelX + panelWidth, panelY + panelHeight, Theme.GLASS_SOLID);
        long position = replays.position();
        long length = replays.length();
        String time = ReplayTimes.format(position) + (length > 0 ? " / " + ReplayTimes.format(length) : "");
        graphics.text(this.font, time, barX, panelY + PAD, Theme.TEXT, false);
        String state = replays.playingPath()
                ? Lang.tr("Path")
                : replays.seeking() ? Lang.tr("Catching up") : replays.paused() ? Lang.tr("Paused") : "";
        String speed = ReplayTimes.speed(replays.speed());
        String right = state.isEmpty() ? speed : state + "  " + speed;
        graphics.text(this.font, right, barX + barWidth - this.font.width(right), panelY + PAD, Theme.MUTED, false);
        @Nullable String tip = null;
        int tipX = mouseX;
        int tipY = barY - 11;

        // The replay and its markers.
        graphics.fill(barX, barY, barX + barWidth, barY + BAR_HEIGHT, Theme.BUTTON);
        if (length > 0) {
            int filled = (int) (barWidth * Math.min(1, position / (double) length));
            graphics.fill(barX, barY, barX + filled, barY + BAR_HEIGHT, Theme.ACCENT);
            ReplayExtras.Marker over = markerAt(mouseX, mouseY);
            for (ReplayExtras.Marker marker : replays.extras().markers()) {
                int x = barX + (int) (barWidth * Math.min(1, marker.at() / (double) length));
                boolean chosen = selected == Kind.MARKER && marker.equals(selectedMarker);
                graphics.fill(x - 1, barY - 3, x + 2, barY + BAR_HEIGHT + 3, chosen ? Theme.TEXT : MARKER_COLOR);
            }
            if (over != null) {
                tip = (over.name().isEmpty() ? Lang.tr("Marker") : over.name()) + " " + ReplayTimes.format(over.at());
            } else if (overBar(mouseX, mouseY)) {
                tip = ReplayTimes.format(timeAt(mouseX));
            }
        }

        // The camera path.
        CameraPath path = replays.path();
        int headY = trackY - 4 - 10;
        graphics.text(this.font, Lang.tr("Camera path"), barX, headY, Theme.TEXT, false);
        // Put together every frame as the times change: the template only adds a word to it.
        String times = ReplayTimes.format(replays.pathPosition()) + " / " + ReplayTimes.format(path.length());
        String where = replays.playingPath() ? times : Lang.format("cursor %s", times);
        graphics.text(this.font, where, barX + barWidth - this.font.width(where), headY, Theme.MUTED, false);
        graphics.fill(barX, trackY, barX + barWidth, trackY + TRACK_HEIGHT, Theme.BUTTON);
        int mid = trackY + TRACK_HEIGHT / 2;
        graphics.fill(barX, mid, barX + barWidth, mid + 1, Theme.GLASS_SOLID);
        long span = span();
        for (CameraPath.Place place : path.places()) {
            boolean chosen = selected == Kind.PLACE && place.at() == selectedAt;
            long at = chosen && draggingKey ? snapped(trackTime(mouseX)) : place.at();
            diamond(graphics, trackX(at, span), trackY + 3, chosen ? Theme.TEXT : PLACE_COLOR);
        }
        for (CameraPath.TimeKey key : path.times()) {
            boolean chosen = selected == Kind.TIME && key.at() == selectedAt;
            long at = chosen && draggingKey ? snapped(trackTime(mouseX)) : key.at();
            diamond(graphics, trackX(at, span), mid + 3, chosen ? Theme.TEXT : TIME_COLOR);
        }
        int cursor = trackX(replays.pathPosition(), span);
        graphics.fill(cursor, trackY - 2, cursor + 1, trackY + TRACK_HEIGHT + 2, Theme.TEXT);
        if (overTrack(mouseX, mouseY)) {
            tipY = trackY - 11;
            CameraPath.Place place = placeAt(mouseX, mouseY);
            CameraPath.TimeKey key = timeKeyAt(mouseX, mouseY);
            if (place != null) {
                tip = Lang.format("Camera keyframe %s. Right-click: go there", ReplayTimes.format(place.at()));
            } else if (key != null) {
                tip = Lang.format(
                        "Time keyframe %s: shows %s", ReplayTimes.format(key.at()), ReplayTimes.format(key.replay()));
            } else {
                tip = Lang.format("%s. Click: put the cursor here", ReplayTimes.format(trackTime(mouseX)));
            }
        }
        if (tip != null) {
            String fitted = Ui.fit(this.font, tip, panelWidth);
            int x = Math.max(
                    panelX,
                    Math.min(panelX + panelWidth - this.font.width(fitted), tipX - this.font.width(fitted) / 2));
            graphics.text(this.font, fitted, x, tipY, Theme.ACCENT, true);
        }
        super.extractRenderState(graphics, mouseX, mouseY, a);
    }

    private static void diamond(GuiGraphicsExtractor graphics, int x, int y, int color) {
        graphics.fill(x - 1, y - 2, x + 2, y + 3, color);
        graphics.fill(x - 2, y - 1, x + 3, y + 2, color);
    }

    /** How long the path track shows: the path and some room after it, in whole 5 seconds. */
    private long span() {
        long end = Math.max(10_000, Math.max(replays.pathLength(), replays.pathPosition()) + 3_000);
        return (end + 4_999) / 5_000 * 5_000;
    }

    private int trackX(long at, long span) {
        return barX + (int) (barWidth * Math.min(1, at / (double) span));
    }

    private long trackTime(double x) {
        double fraction = Math.max(0, Math.min(1, (x - barX) / barWidth));
        return (long) (fraction * span());
    }

    private static long snapped(long at) {
        return Math.round(at / (double) SNAP) * SNAP;
    }

    private boolean overBar(double x, double y) {
        return x >= barX && x <= barX + barWidth && y >= barY - 3 && y <= barY + BAR_HEIGHT + 3;
    }

    private boolean overTrack(double x, double y) {
        return x >= barX - REACH && x <= barX + barWidth + REACH && y >= trackY - 2 && y <= trackY + TRACK_HEIGHT + 2;
    }

    private long timeAt(double x) {
        double fraction = Math.max(0, Math.min(1, (x - barX) / barWidth));
        return (long) (fraction * replays.length());
    }

    private ReplayExtras.@Nullable Marker markerAt(double x, double y) {
        long length = replays.length();
        if (length <= 0 || !overBar(x, y)) {
            return null;
        }
        List<ReplayExtras.Marker> markers = replays.extras().markers();
        for (ReplayExtras.Marker marker : markers) {
            int at = barX + (int) (barWidth * Math.min(1, marker.at() / (double) length));
            if (Math.abs(at - x) <= REACH) {
                return marker;
            }
        }
        return null;
    }

    private CameraPath.@Nullable Place placeAt(double x, double y) {
        if (!overTrack(x, y) || y > trackY + TRACK_HEIGHT / 2.0) {
            return null;
        }
        long span = span();
        for (CameraPath.Place place : replays.path().places()) {
            if (Math.abs(trackX(place.at(), span) - x) <= REACH) {
                return place;
            }
        }
        return null;
    }

    private CameraPath.@Nullable TimeKey timeKeyAt(double x, double y) {
        if (!overTrack(x, y) || y < trackY + TRACK_HEIGHT / 2.0) {
            return null;
        }
        long span = span();
        for (CameraPath.TimeKey key : replays.path().times()) {
            if (Math.abs(trackX(key.at(), span) - x) <= REACH) {
                return key;
            }
        }
        return null;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        boolean left = event.button() == InputConstants.MOUSE_BUTTON_LEFT;
        boolean right = event.button() == InputConstants.MOUSE_BUTTON_RIGHT;
        ReplayExtras.Marker marker = markerAt(event.x(), event.y());
        if (marker != null && (left || right)) {
            if (right) {
                replays.seek(marker.at());
            } else if (doubleClick) {
                rename(marker);
            } else {
                selected = Kind.MARKER;
                selectedMarker = marker;
            }
            return true;
        }
        if (left && replays.length() > 0 && overBar(event.x(), event.y())) {
            dragging = true;
            return true;
        }
        if (overTrack(event.x(), event.y()) && (left || right)) {
            if (replays.playingPath()) {
                return true;
            }
            CameraPath.Place place = placeAt(event.x(), event.y());
            CameraPath.TimeKey key = timeKeyAt(event.x(), event.y());
            if (right) {
                if (place != null) {
                    replays.goTo(place);
                } else if (key != null) {
                    replays.setPathCursor(key.at());
                    replays.seek(key.replay());
                }
                return true;
            }
            if (place != null || key != null) {
                selected = place != null ? Kind.PLACE : Kind.TIME;
                selectedAt = place != null ? place.at() : key != null ? key.at() : 0;
                draggingKey = true;
                dragStartX = event.x();
            } else {
                selected = Kind.NONE;
                replays.setPathCursor(snapped(trackTime(event.x())));
            }
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    private void rename(ReplayExtras.Marker marker) {
        minecraft.gui.setScreen(new TextEntryScreen(
                this,
                Lang.tr("Name the marker"),
                Lang.format("What happens at %s? Shown when you point at it.", ReplayTimes.format(marker.at())),
                marker.name(),
                name -> replays.renameMarker(marker, name)));
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (dragging) {
            dragging = false;
            // One jump, where the drag ended: a jump back means playing from the start again.
            replays.seek(timeAt(event.x()));
            return true;
        }
        if (draggingKey) {
            draggingKey = false;
            if (Math.abs(event.x() - dragStartX) > REACH) {
                long to = snapped(trackTime(event.x()));
                if (selected == Kind.PLACE) {
                    replays.movePlace(selectedAt, to);
                } else if (selected == Kind.TIME) {
                    replays.moveTime(selectedAt, to);
                }
                selectedAt = to;
            }
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        switch (event.key()) {
            case InputConstants.KEY_SPACE -> togglePause();
            case InputConstants.KEY_LEFT -> replays.seek(replays.position() - STEP);
            case InputConstants.KEY_RIGHT -> replays.seek(replays.position() + STEP);
            case InputConstants.KEY_UP -> replays.setSpeed(step(true));
            case InputConstants.KEY_DOWN -> replays.setSpeed(step(false));
            case InputConstants.KEY_DELETE, InputConstants.KEY_BACKSPACE -> removeSelected();
            default -> {
                return super.keyPressed(event);
            }
        }
        return true;
    }

    private void removeSelected() {
        switch (selected) {
            case MARKER -> {
                ReplayExtras.Marker marker = selectedMarker;
                if (marker != null) {
                    replays.removeMarker(marker);
                }
            }
            case PLACE -> replays.removePlace(selectedAt);
            case TIME -> replays.removeTime(selectedAt);
            case NONE -> {
                return;
            }
        }
        selected = Kind.NONE;
        selectedMarker = null;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
