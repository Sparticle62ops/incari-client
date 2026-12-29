package incari.client.profile;

import com.mojang.logging.LogUtils;
import incari.client.account.MicrosoftAccounts;
import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Random;
import net.minecraft.client.User;
import net.minecraft.core.UUIDUtil;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * The name this player plays under offline, as Eagler clients let them choose it: kept in {@code
 * incari/profile.properties} in the game directory, and answered in place of the launch's name
 * wherever the game asks who the player is ({@code Minecraft.getUser}), with the offline UUID that
 * name has, as offline servers work it out. A launch with a real account (any access token but
 * {@code 0}) keeps its own.
 *
 * <p>An entry point that names the player itself (a page's {@code ?name=}, the desktop's tests)
 * calls {@link #fixAtLaunch}: the saved name is ignored and the profile screen doesn't open at
 * start-up.
 */
public final class PlayerName {

    public static final int MIN_LENGTH = 3;
    public static final int MAX_LENGTH = 16;

    private static final Logger LOGGER = LogUtils.getLogger();
    /**
     * What a suggested name puts beside "Incari", as Eagler's YeeYeeg926 or EagleDarv633: six letters
     * at most, so the name and its digits fit in 16.
     */
    private static final List<String> WORDS = List.of(
            "Fox", "Wolf", "Bear", "Owl", "Hawk", "Lynx", "Otter", "Panda", "Tiger", "Raven", "Moose", "Gecko", "Frog",
            "Duck", "Llama", "Yak", "Axo", "Slime", "Creep", "Ghast", "Blaze", "Golem", "Allay", "Sniff", "Pvp", "Crit",
            "Combo", "Clutch", "Bow", "Rod", "Pearl", "Mace", "Spear", "Axe", "Totem", "Anvil", "Pixel", "Turbo",
            "Hyper", "Ninja", "Swift", "Lucky", "Sly", "Zoom", "Blitz", "Nova", "Comet", "Frost", "Ember", "Storm",
            "Echo", "Byte", "Glitch", "Noob", "Pro", "Epic", "Yee", "Darv", "Bob", "Chip");

    private static final String INCARI = "Incari";
    /** The access token offline launches pass. */
    private static final String OFFLINE_TOKEN = "0";

    /**
     * How a launch treats Incari's own Microsoft sign-in, said in {@code incari/auth.properties}
     * ({@code mode=offline} or {@code mode=msa}; no file, or anything else, is {@link Mode#AUTO}).
     * A headless launch names the player there instead of clicking through the profile screen.
     */
    public enum Mode {
        /** The saved Microsoft account, if there is one, plays: today's behaviour. */
        AUTO,
        /** Incari's own sign-in is out: the offline player stands, whatever is saved. */
        OFFLINE,
        /** The Microsoft account is the player; without one, no name is chosen. */
        MSA
    }

    private static final String AUTH_FILE = "auth.properties";
    /** The launch's mode, read once; null until the first question, which reads as {@link Mode#AUTO}. */
    private static volatile @Nullable Mode mode;

    private static volatile boolean fixedAtLaunch;

    // Set once, on the first question (in the game's constructor).
    private static @Nullable User launched;
    private static @Nullable Path file;
    /** What {@code getUser} answers. */
    private static volatile @Nullable User current;

    private PlayerName() {}

    /** The entry point named the player: that name stands, and nothing asks for another. */
    public static void fixAtLaunch() {
        fixedAtLaunch = true;
    }

    /** Whether the profile screen opens at start-up: offline, with the name the player's to choose. */
    public static boolean asksAtStartup() {
        return !fixedAtLaunch && editable();
    }

    /**
     * How this launch treats Incari's own Microsoft sign-in, from {@code incari/auth.properties}:
     * {@code mode=offline} keeps the sign-in out entirely, {@code mode=msa} makes the account the
     * player even before it is saved, and anything else is {@link Mode#AUTO}. Read once, cached.
     */
    public static Mode mode(Path gameDirectory) {
        Mode resolved = mode;
        if (resolved == null) {
            resolved = readMode(gameDirectory.resolve("incari").resolve(AUTH_FILE));
            mode = resolved;
        }
        return resolved;
    }

    private static synchronized Mode readMode(Path file) {
        if (!Files.isRegularFile(file)) {
            return Mode.AUTO;
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException e) {
            LOGGER.warn("Couldn't read {}", file, e);
            return Mode.AUTO;
        }
        return switch (properties.getProperty("mode", "").strip().toLowerCase(Locale.ROOT)) {
            case "offline" -> Mode.OFFLINE;
            case "msa", "microsoft" -> Mode.MSA;
            default -> Mode.AUTO;
        };
    }

    /**
     * Hook ({@code Minecraft.getUser}): the player, as {@code launched} or under the name they
     * chose. Called often; after the first call it's a field read.
     */
    public static User user(User launchedUser, File gameDirectory) {
        User user = current;
        if (user == null) {
            user = first(launchedUser, gameDirectory.toPath());
        }
        // Signed in with Microsoft (ADR 0070): that account, whatever the launch said, unless the
        // launch switched the sign-in off.
        User microsoft = MicrosoftAccounts.user();
        return microsoft != null && mode(gameDirectory.toPath()) != Mode.OFFLINE ? microsoft : user;
    }

    private static synchronized User first(User launchedUser, Path gameDirectory) {
        User user = current;
        if (user != null) {
            return user;
        }
        launched = launchedUser;
        file = gameDirectory.resolve("incari").resolve("profile.properties");
        if (offline(launchedUser) && mode(gameDirectory) != Mode.OFFLINE) {
            MicrosoftAccounts.load(gameDirectory);
        }
        String saved = fixedAtLaunch || !offline(launchedUser) ? null : read(file);
        user = saved == null ? launchedUser : named(launchedUser, saved);
        current = user;
        return user;
    }

    /** Whether the player can choose their name: they play offline, not signed in with Microsoft. */
    public static boolean editable() {
        if (mode == Mode.OFFLINE) {
            return launchedOffline();
        }
        if (mode == Mode.MSA) {
            return false;
        }
        return launchedOffline() && MicrosoftAccounts.user() == null;
    }

    /** Whether the game was launched offline (no launcher account), so Incari's own sign-in applies. */
    public static boolean launchedOffline() {
        User user = launched;
        return user != null && offline(user);
    }

    /** The name the player plays under. */
    public static String name() {
        User microsoft = MicrosoftAccounts.user();
        if (microsoft != null && mode != Mode.OFFLINE) {
            return microsoft.getName();
        }
        User user = current;
        return user != null ? user.getName() : "";
    }

    /** Plays as {@code name} from now on, and keeps it for the next start. */
    public static synchronized void set(String name) {
        User user = launched;
        boolean microsoftPlays = MicrosoftAccounts.user() != null && mode != Mode.OFFLINE;
        if (!isValid(name) || user == null || !offline(user) || microsoftPlays || mode == Mode.MSA) {
            throw new IllegalArgumentException("Can't play as " + name);
        }
        current = named(user, name);
        Path target = file;
        if (target != null) {
            try {
                Files.createDirectories(target.getParent());
                // Written by hand: the browser build's Properties can read but not store.
                Files.writeString(
                        target,
                        "# Incari: the name this player plays under offline\nname=" + name + "\n",
                        StandardCharsets.UTF_8);
            } catch (IOException e) {
                LOGGER.warn("Couldn't save the player's name", e);
            }
        }
    }

    /**
     * A name for a first start, as Eagler clients make one up: "Incari" and a word, either way round,
     * then 2 to 4 digits. Made-up names repeat, so someone may already play under it.
     */
    public static String suggest(Random random) {
        String word = WORDS.get(random.nextInt(WORDS.size()));
        String letters = random.nextBoolean() ? INCARI + word : word + INCARI;
        int digits = 2 + random.nextInt(3);
        int low = (int) Math.pow(10, digits - 1);
        return letters + (low + random.nextInt(9 * low));
    }

    /** Whether {@code name} has the shape {@link #suggest} gives: likely made up, not chosen. */
    public static boolean isSuggestion(String name) {
        int end = name.length();
        while (end > 0 && Character.isDigit(name.charAt(end - 1))) {
            end--;
        }
        int digits = name.length() - end;
        if (digits < 2 || digits > 4 || name.charAt(end) == '0') {
            return false;
        }
        String letters = name.substring(0, end);
        for (String word : WORDS) {
            if (letters.equals(INCARI + word) || letters.equals(word + INCARI)) {
                return true;
            }
        }
        return false;
    }

    /** A name every server takes: 3 to 16 letters, digits and underscores, as Eagler requires. */
    public static boolean isValid(String name) {
        return name.length() >= MIN_LENGTH
                && name.length() <= MAX_LENGTH
                && filter(name).equals(name);
    }

    /** {@code text} with what a name can't hold left out. */
    public static String filter(String text) {
        StringBuilder kept = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_') {
                kept.append(c);
            }
        }
        return kept.toString();
    }

    /** Forgets everything, as a new start would. Tests only. */
    static synchronized void reset() {
        fixedAtLaunch = false;
        launched = null;
        file = null;
        current = null;
        mode = null;
    }

    private static boolean offline(User user) {
        return OFFLINE_TOKEN.equals(user.getAccessToken());
    }

    private static User named(User launchedUser, String name) {
        if (name.equals(launchedUser.getName())) {
            return launchedUser;
        }
        return new User(
                name,
                UUIDUtil.createOfflinePlayerUUID(name),
                launchedUser.getAccessToken(),
                launchedUser.getXuid(),
                launchedUser.getClientId());
    }

    private static @Nullable String read(Path file) {
        if (!Files.isRegularFile(file)) {
            return null;
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException e) {
            LOGGER.warn("Couldn't read {}", file, e);
            return null;
        }
        String name = properties.getProperty("name", "");
        return isValid(name) ? name : null;
    }
}
