package incari.features.pingdisplay;

import incari.framework.Category;
import incari.framework.Module;
import incari.framework.hud.Anchor;
import incari.framework.hud.HudCanvas;
import incari.framework.hud.TextElement;
import incari.framework.hud.Tone;
import incari.framework.setting.BooleanSetting;
import incari.framework.setting.ChoiceSetting;
import org.jspecify.annotations.Nullable;

/**
 * Ping Display: the connection's latency, as the game's tab list counts it (the time since the last
 * keepalive round trip answered). Nothing draws before one has, so singleplayer and the moments
 * before a server's first answer show nothing.
 */
public final class PingDisplay extends Module {

    /** How the count is written. */
    public enum Format {
        /** "120 ms". */
        AFTER("120 ms"),
        /** "Ping: 120 ms". */
        BEFORE("Ping: 120 ms"),
        /** "120". */
        NUMBER("120");

        private final String label;

        Format(String label) {
            this.label = label;
        }

        /** What the settings screen calls it. */
        public String label() {
            return label;
        }
    }

    final ChoiceSetting<Format> format = settings()
            .choice("format", "Format", Format.values(), Format.AFTER, Format::label)
            .describedAs("How the ping is shown.");
    final BooleanSetting speedColors = settings()
            .bool("speed-colors", "Color by latency", false)
            .describedAs("Green to 80 ms, amber to 200, red past that.");
    final BooleanSetting showAverage = settings()
            .bool("show-average", "Show average", false)
            .describedAs("Adds a rolling average over the last five seconds in parentheses.");

    /** Ping Display, off until the player turns it on. */
    public PingDisplay() {
        super("pingdisplay", "Ping Display", "Shows how far the connection to the server is behind.", Category.HUD);
        hud(new Meter());
    }

    /** The ping in {@code format}, milliseconds. */
    static String text(Format format, int ping) {
        return switch (format) {
            case AFTER -> ping + " ms";
            case BEFORE -> "Ping: " + ping + " ms";
            case NUMBER -> Integer.toString(ping);
        };
    }

    /** What the latency reads as: green to 80 ms, amber to 200, red past that. */
    static Tone tone(int ping) {
        return ping <= 80 ? Tone.POSITIVE : ping <= 200 ? Tone.WARNING : Tone.NEGATIVE;
    }

    /** The count, and a rolling average, on the glass. */
    private final class Meter extends TextElement {

        private int cachedPing = -2;
        private @Nullable Format cachedFormat;
        private int cachedAverage;
        private boolean cachedHasAverage;
        private String cached = "";

        /** The rolling average, over answers taken a second apart. */
        private long sum;
        private int count;
        private long lastSampleMillis = Long.MIN_VALUE;

        Meter() {
            super("ping", "Ping", Anchor.TOP_LEFT, 2, 30);
        }

        @Override
        public boolean isVisible() {
            return system().game().ping() >= 0 || editing();
        }

        private boolean editing() {
            return false;
        }

        @Override
        protected @Nullable String text(HudCanvas canvas) {
            int ping = system().game().ping();
            if (ping < 0) {
                // The HUD editor wants a sample; in play there's nothing to show yet.
                return canvas.editing() ? PingDisplay.text(format.get(), 45) : null;
            }
            boolean wantAverage = showAverage.get();
            int average = wantAverage ? sample(ping) : 0;
            Format chosen = format.get();
            if (ping != cachedPing
                    || chosen != cachedFormat
                    || (wantAverage && (count < 2 || average != cachedAverage))
                    || wantAverage != cachedHasAverage) {
                cachedPing = ping;
                cachedFormat = chosen;
                cachedAverage = average;
                cachedHasAverage = wantAverage;
                cached = wantAverage && count >= 2
                        ? PingDisplay.text(chosen, ping) + " (" + average + ")"
                        : PingDisplay.text(chosen, ping);
            }
            return cached;
        }

        /** Folds {@code ping} into the rolling average, at most once a second, and returns it. */
        private int sample(int ping) {
            long now = system().game().millis();
            if (lastSampleMillis == Long.MIN_VALUE || now - lastSampleMillis >= 1_000) {
                sum += ping;
                count++;
                lastSampleMillis = now;
            }
            return (int) (sum / count);
        }

        @Override
        protected @Nullable String widest() {
            return switch (format.get()) {
                case AFTER -> "000 ms";
                case BEFORE -> "Ping: 000 ms";
                case NUMBER -> "000";
            };
        }

        @Override
        protected Tone tone() {
            if (!speedColors.get()) {
                return Tone.TEXT;
            }
            int ping = system().game().ping();
            return ping < 0 ? Tone.TEXT : PingDisplay.tone(ping);
        }
    }
}
