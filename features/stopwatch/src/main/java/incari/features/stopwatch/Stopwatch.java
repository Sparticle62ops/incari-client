package incari.features.stopwatch;

import incari.framework.Category;
import incari.framework.Module;
import incari.framework.hud.Anchor;
import incari.framework.hud.HudCanvas;
import incari.framework.hud.TextElement;
import incari.framework.setting.Key;
import incari.framework.setting.KeySetting;
import org.jspecify.annotations.Nullable;

/**
 * Stopwatch (from Feather's stopwatch1): a timer on the HUD, started, stopped and reset with keys.
 * It keeps counting while the module is off; turning the module back on shows the same time.
 */
public final class Stopwatch extends Module {

    /** Scancode 66 is F9. */
    static final int START_STOP_SCANCODE = 66;
    /** Scancode 67 is F10. */
    static final int RESET_SCANCODE = 67;

    final KeySetting startStop = settings()
            .key("start-stop", "Start / stop", Key.keyboard(START_STOP_SCANCODE))
            .onPress(this::startStop)
            .describedAs("Starts the stopwatch, or stops it while it runs.");
    final KeySetting reset = settings()
            .key("reset", "Reset", Key.keyboard(RESET_SCANCODE))
            .onPress(this::reset)
            .describedAs("Stops the stopwatch and puts it back to zero.");

    private boolean running;
    /** Time the stopwatch had already run when its current stretch began. */
    private long base;
    /** When the running stretch began, on the game's clock. */
    private long startedAt;

    /** Stopwatch, off until the player turns it on. */
    public Stopwatch() {
        super("stopwatch", "Stopwatch", "Shows a stopwatch you start, stop and reset with keys.", Category.HUD);
        hud(new Clock());
    }

    /** Starts it, or stops it while it runs. */
    void startStop() {
        if (running) {
            base += system().game().millis() - startedAt;
            running = false;
        } else {
            startedAt = system().game().millis();
            running = true;
        }
    }

    /** Stops it and puts it back to zero. */
    void reset() {
        running = false;
        base = 0;
        startedAt = 0;
    }

    /** The time on the stopwatch, in milliseconds. */
    long elapsed() {
        long e = base;
        if (running) {
            e += system().game().millis() - startedAt;
        }
        return e;
    }

    /** "1:05.4" for a minute and 5.4 seconds: minutes, seconds, tenths. */
    static String format(long millis) {
        long minutes = millis / 60_000;
        long seconds = millis / 1_000 % 60;
        long tenths = millis / 100 % 10;
        return minutes + ":" + (seconds < 10 ? "0" : "") + seconds + "." + tenths;
    }

    /** The time, on the glass. */
    private final class Clock extends TextElement {

        Clock() {
            super("stopwatch", "Stopwatch", Anchor.TOP_LEFT, 2, 78);
        }

        @Override
        protected @Nullable String text(HudCanvas canvas) {
            return format(elapsed());
        }

        @Override
        protected @Nullable String widest() {
            return "00:00.0";
        }
    }
}
