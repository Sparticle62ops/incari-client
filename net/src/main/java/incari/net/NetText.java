package incari.net;

import java.util.Objects;
import java.util.function.BiFunction;

/**
 * The text this module shows the player (relay progress and failures, the connection report), in
 * the player's language (ADR 0079). Keyed by the English: {@code :client} plugs in its {@code
 * Lang}, which {@code net} may not depend on; until then, and in tests, text stays English.
 * Templates take {@code %s} arguments and {@code %%} for a percent sign. Any thread.
 */
public final class NetText {

    private static volatile BiFunction<String, Object[], String> language = NetText::fill;

    private NetText() {}

    /** Plugs in the language: {@code (english template, arguments) -> text}. */
    public static void install(BiFunction<String, Object[], String> translate) {
        language = Objects.requireNonNull(translate);
    }

    /** {@code english} in the player's language, with {@code args} in its {@code %s}. */
    public static String format(String english, Object... args) {
        return language.apply(english, args);
    }

    /** English {@code template} with {@code args} in its {@code %s}, untranslated. */
    static String fill(String template, Object[] args) {
        StringBuilder out = new StringBuilder(template.length() + 16 * args.length);
        int next = 0;
        for (int i = 0; i < template.length(); i++) {
            char c = template.charAt(i);
            if (c == '%' && i + 1 < template.length() && template.charAt(i + 1) == '%') {
                out.append('%');
                i++;
            } else if (c == '%' && i + 1 < template.length() && template.charAt(i + 1) == 's') {
                out.append(next < args.length ? String.valueOf(args[next]) : "");
                next++;
                i++;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }
}
