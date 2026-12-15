package incari.client.modules;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import incari.framework.Module;
import incari.framework.hud.HudElement;
import incari.framework.lang.Lang;
import incari.framework.setting.ActionSetting;
import incari.framework.setting.ChoiceSetting;
import incari.framework.setting.Setting;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Incari's lang files (ADR 0079) against the text the client shows: every key each file needs, no
 * key the client no longer has, and the same {@code %s} arguments as the English. The keys are
 * read two ways: the modules' names, settings and choices by reading them through {@link Lang},
 * and the English written in {@code Lang.tr("...")}, {@code Lang.format("...")} (Rust: {@code
 * tr("...")}, {@code lang::format("...")}, {@code lang::format_into(out, "...")}) or on a line ending in {@code // lang}. The list is written to
 * {@code client/build/lang/keys.json}, the file a new language starts from.
 */
class LangFilesTest {

    private static final Path ROOT = Path.of(System.getProperty("incari.repoRoot", ".."));
    private static final Path LANG = ROOT.resolve("client/src/main/resources/incari-pack/assets/incari/lang");

    /** Where the English is written: Incari's own code in both builds. */
    private static final List<String> SOURCES = List.of(
            "framework/src/main/java",
            "online/src/main/java",
            "features",
            "client/src/main/java/incari",
            "client/src/main/java/com",
            "client/src/main/java/net",
            "rust/mods");

    private static final Pattern CALL = Pattern.compile(
            "(?:(?:Lang\\.tr|Lang\\.format|NetText\\.format|\\btr|lang::format)\\(|lang::format_into\\(\\s*[^,()]+,)"
                    + "\\s*\"((?:[^\"\\\\]++|\\\\.)*+)\"");
    private static final Pattern LITERAL = Pattern.compile("\"((?:[^\"\\\\]++|\\\\.)*+)\"");
    private static final Pattern ARGUMENT = Pattern.compile("%(?:(\\d+)\\$)?s");

    @AfterEach
    void english() {
        Lang.install(text -> text);
    }

    @Test
    void everyLanguageHasEveryKeyAndNoOther() throws IOException {
        Set<String> keys = keys();
        writeKeys(keys);
        assertThat(keys).as("keys found").hasSizeGreaterThan(100);
        if (!Files.isDirectory(LANG)) {
            return;
        }
        Set<String> rust = rustLiterals();
        List<String> problems = new ArrayList<>();
        try (Stream<Path> files = Files.list(LANG)) {
            for (Path file :
                    files.filter(f -> f.toString().endsWith(".json")).sorted().toList()) {
                Map<String, String> lang = read(file);
                String name = file.getFileName().toString();
                for (String key : keys) {
                    String text = lang.get(key);
                    if (text == null) {
                        problems.add(name + " lacks: " + key);
                    } else if (!arguments(key).equals(arguments(text))) {
                        problems.add(name + " has other arguments than the English: " + key + " -> " + text);
                    }
                }
                for (String key : lang.keySet()) {
                    // The Rust build's declarations (rust/mods/incari/core/tests/lang_keys.rs checks those).
                    if (!keys.contains(key) && !rust.contains(key)) {
                        problems.add(name + " has a key the client no longer shows: " + key);
                    }
                }
            }
        }
        assertThat(problems)
                .as("lang files (keys: client/build/lang/keys.json)")
                .isEmpty();
    }

    @Test
    void everyLangFileIsListedInThePack() throws IOException {
        if (!Files.isDirectory(LANG)) {
            return;
        }
        String listed = Files.readString(ROOT.resolve("client/src/main/resources/incari-pack/files.txt"));
        try (Stream<Path> files = Files.list(LANG)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".json")).toList()) {
                assertThat(listed).contains("assets/incari/lang/" + file.getFileName());
            }
        }
    }

    /** Every key the client looks up. */
    static Set<String> keys() throws IOException {
        Set<String> keys = new TreeSet<>();
        Lang.install(text -> {
            keys.add(text);
            return text;
        });
        for (Module module : Features.all()) {
            module.name();
            module.description();
            module.category().label();
            module.menuButtons().forEach(button -> button.label());
            read(module.settings().all());
            for (HudElement element : module.hudElements()) {
                element.name();
                read(element.settings().all());
            }
        }
        Lang.install(text -> text);
        // The cosmetics' names, translated where the Wardrobe shows them (Lang.tr(cosmetic.name())).
        for (incari.online.Cosmetic cosmetic : incari.online.Catalog.all()) {
            keys.add(cosmetic.name());
        }
        for (String source : SOURCES) {
            Path dir = ROOT.resolve(source);
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(dir)) {
                for (Path file : files.filter(LangFilesTest::isSource).toList()) {
                    scan(Files.readString(file), keys);
                }
            }
        }
        keys.remove("");
        return keys;
    }

    /** Every string literal in the Rust build's sources. */
    private static Set<String> rustLiterals() throws IOException {
        Set<String> literals = new TreeSet<>();
        Path dir = ROOT.resolve("rust/mods");
        if (Files.isDirectory(dir)) {
            try (Stream<Path> files = Files.walk(dir)) {
                for (Path file : files.filter(f -> f.toString().endsWith(".rs")).toList()) {
                    Matcher literal = LITERAL.matcher(Files.readString(file));
                    while (literal.find()) {
                        literals.add(unescape(literal.group(1)));
                    }
                }
            }
        }
        return literals;
    }

    private static boolean isSource(Path file) {
        String path = file.toString().replace('\\', '/');
        return (path.endsWith(".java") || path.endsWith(".rs"))
                && !path.contains("/test/")
                && !path.contains("/tests/")
                && !path.contains("/build/");
    }

    private static void read(List<Setting<?>> settings) {
        for (Setting<?> setting : settings) {
            setting.name();
            setting.description();
            if (setting instanceof ChoiceSetting<?> choice) {
                labels(choice);
            } else if (setting instanceof ActionSetting action) {
                action.label();
            }
        }
    }

    private static <E extends Enum<E>> void labels(ChoiceSetting<E> choice) {
        for (E value : choice.values()) {
            choice.label(value);
        }
    }

    static void scan(String source, Set<String> keys) {
        Matcher call = CALL.matcher(source);
        while (call.find()) {
            keys.add(unescape(call.group(1)));
        }
        for (String line : source.lines().toList()) {
            if (line.stripTrailing().endsWith("// lang")) {
                Matcher literal = LITERAL.matcher(line.substring(0, line.lastIndexOf("// lang")));
                while (literal.find()) {
                    keys.add(unescape(literal.group(1)));
                }
            }
        }
    }

    private static String unescape(String literal) {
        StringBuilder out = new StringBuilder(literal.length());
        for (int i = 0; i < literal.length(); i++) {
            char c = literal.charAt(i);
            if (c != '\\' || i + 1 == literal.length()) {
                out.append(c);
                continue;
            }
            char next = literal.charAt(++i);
            switch (next) {
                case 'n' -> out.append('\n');
                case '\n' -> { // Rust's continued line: its leading spaces aren't text
                    while (i + 1 < literal.length() && Character.isWhitespace(literal.charAt(i + 1))) {
                        i++;
                    }
                }
                case 't' -> out.append('\t');
                case 'u' -> {
                    if (literal.charAt(i + 1) == '{') { // Rust's \\u{...}
                        int end = literal.indexOf('}', i);
                        out.appendCodePoint(Integer.parseInt(literal.substring(i + 2, end), 16));
                        i = end;
                    } else {
                        out.append((char) Integer.parseInt(literal.substring(i + 1, i + 5), 16));
                        i += 4;
                    }
                }
                default -> out.append(next);
            }
        }
        return out.toString();
    }

    /** The arguments a text takes: each {@code %s}'s number, counted in order where unnumbered. */
    private static List<Integer> arguments(String text) {
        List<Integer> numbers = new ArrayList<>();
        Matcher argument = ARGUMENT.matcher(text.replace("%%", ""));
        int next = 1;
        while (argument.find()) {
            numbers.add(argument.group(1) == null ? next++ : Integer.parseInt(argument.group(1)));
        }
        numbers.sort(null);
        return numbers;
    }

    private static Map<String, String> read(Path file) throws IOException {
        Map<String, String> map = new LinkedHashMap<>();
        JsonObject json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        for (Map.Entry<String, JsonElement> entry : json.entrySet()) {
            map.put(entry.getKey(), entry.getValue().getAsString());
        }
        return map;
    }

    private static void writeKeys(Set<String> keys) throws IOException {
        Map<String, String> english = new TreeMap<>();
        for (String key : keys) {
            english.put(key, key);
        }
        Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
        Path out = ROOT.resolve("client/build/lang/keys.json");
        Files.createDirectories(out.getParent());
        Files.writeString(out, gson.toJson(english) + "\n", StandardCharsets.UTF_8);
    }
}
