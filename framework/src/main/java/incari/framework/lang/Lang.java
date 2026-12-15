package incari.framework.lang;

import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * The client's text in the language the player picked in the game's options (ADR 0079). Every key
 * is the English text itself, so text with no translation reads as it's written. {@code :client}
 * plugs in the game's language, whose files are Incari's {@code assets/incari/lang/<code>.json};
 * until then, and in tests, text stays English.
 *
 * <p>Translate where text is shown, not where it's declared: the language can change at any time.
 * A name or message someone else wrote (a player, a server, a world) is never translated.
 *
 * <p>Game thread. Looking up text doesn't allocate unless it has arguments.
 */
public final class Lang {

    private static UnaryOperator<String> lookup = UnaryOperator.identity();

    private Lang() {}

    /**
     * Plugs in the language: {@code english -> translation}, giving back {@code english} itself
     * when the language has none.
     */
    public static void install(UnaryOperator<String> language) {
        lookup = Objects.requireNonNull(language);
    }

    /** {@code english} in the player's language. */
    public static String tr(String english) {
        if (english.isEmpty()) {
            return english;
        }
        String text = lookup.apply(english);
        return text == null ? english : text;
    }

    /**
     * {@code english} in the player's language, with {@code args} put in its {@code %s} (or, for a
     * language that orders them differently, {@code %1$s}, {@code %2$s}...). {@code %%} is a
     * percent sign. Arguments are put in as they are: translate them first if they're Incari's text.
     */
    public static String format(String english, Object... args) {
        return fill(tr(english), args);
    }

    /** {@code template} with {@code args} put in, as {@link #format} does it; not translated. */
    public static String fill(String template, Object... args) {
        StringBuilder out = new StringBuilder(template.length() + 16 * args.length);
        int next = 0;
        int length = template.length();
        for (int i = 0; i < length; i++) {
            char c = template.charAt(i);
            if (c != '%' || i + 1 >= length) {
                out.append(c);
                continue;
            }
            char d = template.charAt(i + 1);
            if (d == '%') {
                out.append('%');
                i++;
            } else if (d == 's') {
                out.append(next < args.length ? String.valueOf(args[next]) : "");
                next++;
                i++;
            } else if (d >= '1' && d <= '9') {
                int end = i + 1;
                int index = 0;
                while (end < length && Character.isDigit(template.charAt(end))) {
                    index = index * 10 + template.charAt(end) - '0';
                    end++;
                }
                if (end + 1 < length && template.charAt(end) == '$' && template.charAt(end + 1) == 's') {
                    out.append(index - 1 < args.length ? String.valueOf(args[index - 1]) : "");
                    i = end + 1;
                } else {
                    out.append(c);
                }
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }
}
