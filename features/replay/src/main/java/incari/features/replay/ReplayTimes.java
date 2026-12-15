package incari.features.replay;

/** Replay times as the player reads them. */
public final class ReplayTimes {

    private ReplayTimes() {}

    /** "0:07", "12:34", "1:02:03": whole seconds, rounded down. */
    public static String format(long millis) {
        long seconds = Math.max(0, millis) / 1000;
        long hours = seconds / 3600;
        long minutes = seconds / 60 % 60;
        long rest = seconds % 60;
        StringBuilder text = new StringBuilder(8);
        if (hours > 0) {
            text.append(hours).append(':');
            if (minutes < 10) {
                text.append('0');
            }
        }
        text.append(minutes).append(':');
        if (rest < 10) {
            text.append('0');
        }
        return text.append(rest).toString();
    }

    /** "0.25x", "1x", "4x". */
    public static String speed(float speed) {
        int hundredths = Math.round(speed * 100);
        if (hundredths % 100 == 0) {
            return hundredths / 100 + "x";
        }
        String text = hundredths / 100 + "." + (hundredths % 100 < 10 ? "0" : "") + hundredths % 100;
        if (text.endsWith("0")) {
            text = text.substring(0, text.length() - 1);
        }
        return text + "x";
    }
}
