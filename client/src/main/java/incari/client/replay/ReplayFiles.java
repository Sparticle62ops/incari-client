package incari.client.replay;

import incari.client.platform.ClientPlatform;
import incari.features.replay.ReplayStorage;
import incari.features.replay.format.ReplayExtras;
import incari.features.replay.format.ReplayHeader;
import incari.features.replay.format.ReplayReader;
import incari.framework.lang.Lang;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import net.minecraft.client.Minecraft;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Where replays are kept: {@code replays/} in the game directory, one {@code .ireplay} file each. */
final class ReplayFiles {

    private static final Logger LOGGER = LoggerFactory.getLogger(ReplayFiles.class);

    static final String EXTENSION = ".ireplay";

    private ReplayFiles() {}

    /**
     * One saved replay, as the list shows it.
     *
     * @param header null if the file can't be read, {@code problem} says why
     */
    record Saved(Path file, @Nullable ReplayHeader header, String problem, long size, ReplayExtras extras) {}

    static Path folder(Minecraft minecraft) {
        return minecraft.gameDirectory.toPath().resolve("replays");
    }

    /** The saved replays, newest first. Reads only each file's header. */
    static List<Saved> list(Minecraft minecraft) {
        Path folder = folder(minecraft);
        List<Saved> saved = new ArrayList<>();
        if (!Files.isDirectory(folder)) {
            return saved;
        }
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                if (!file.getFileName().toString().endsWith(EXTENSION) || !Files.isRegularFile(file)) {
                    continue;
                }
                long size = sizeOf(file);
                try (InputStream in = Files.newInputStream(file)) {
                    ReplayHeader header = ReplayReader.header(in);
                    saved.add(new Saved(file, header, "", size, extras(file)));
                } catch (IOException e) {
                    saved.add(new Saved(
                            file,
                            null,
                            e.getMessage() != null ? e.getMessage() : Lang.tr("Can't be read"),
                            size,
                            new ReplayExtras()));
                }
            }
        } catch (IOException e) {
            return saved;
        }
        saved.sort(Comparator.comparingLong(
                        (Saved s) -> s.header() != null ? s.header().startedAt() : 0)
                .reversed()
                .thenComparing(s -> s.file().getFileName().toString()));
        return saved;
    }

    /** {@code file}'s name, markers and path; none if they can't be read (it still plays). */
    static ReplayExtras extras(Path file) {
        try (RandomAccessFile random = new RandomAccessFile(file.toFile(), "r")) {
            return ReplayExtras.read(random);
        } catch (IOException e) {
            return new ReplayExtras();
        }
    }

    /** Gives {@code file} the name {@code name} (kept in it, and its file renamed to match); the file it's in now. */
    static Path rename(Path file, String name) throws IOException {
        ReplayExtras extras = extras(file);
        extras.setName(name);
        try (RandomAccessFile random = new RandomAccessFile(file.toFile(), "rw")) {
            extras.write(random);
        }
        String old = file.getFileName().toString();
        // "2026-12-06_09.54.08 World.ireplay": the time stays, the rest becomes the name.
        String stamp = old.length() > 19 && old.charAt(19) == ' ' ? old.substring(0, 19) : "";
        String base = name.isBlank() ? title(file) : (stamp.isEmpty() ? "" : stamp + " ") + safeName(name);
        Path target = file.resolveSibling(base + EXTENSION);
        if (target.equals(file) || Files.exists(target)) {
            return file;
        }
        Path moved = Files.move(file, target);
        release(moved);
        return moved;
    }

    /**
     * Lets go of {@code file}'s bytes in memory once they're stored (the browser, ADR 0080): a
     * replay just recorded, changed or watched is read from storage again when next opened, so
     * replays never sit in memory. Closed first. May wait for storage; game thread.
     */
    static void release(Path file) {
        try {
            ClientPlatform.get().storage().release(file.toAbsolutePath().toString());
        } catch (RuntimeException e) {
            // Still in memory, as before: nothing lost.
            LOGGER.debug("Couldn't let go of {}", file, e);
        }
    }

    /**
     * Whether the player put work into {@code extras}' replay (a name, markers or a camera path):
     * the storage limit never deletes those.
     */
    static boolean kept(ReplayExtras extras) {
        return !extras.name().isBlank()
                || !extras.markers().isEmpty()
                || !extras.path().places().isEmpty()
                || !extras.path().times().isEmpty();
    }

    /**
     * Deletes the oldest replays until those left take at most {@code limit} bytes ({@link
     * ReplayStorage}), never one of {@code keep} (the one just recorded, the one being recorded) or
     * one the player put work into ({@link #kept}). How many it deleted.
     */
    static int prune(Minecraft minecraft, long limit, Set<Path> keep) {
        List<Saved> saved = list(minecraft);
        List<ReplayStorage.Entry> entries = new ArrayList<>(saved.size());
        java.util.Map<String, Path> files = new java.util.HashMap<>();
        for (Saved replay : saved) {
            String id = replay.file().toString();
            files.put(id, replay.file());
            entries.add(new ReplayStorage.Entry(
                    id,
                    replay.size(),
                    replay.header() != null ? replay.header().startedAt() : 0,
                    keep.contains(replay.file()) || kept(replay.extras())));
        }
        int deleted = 0;
        for (String id : ReplayStorage.toDelete(entries, limit)) {
            Path file = files.get(id);
            if (file == null) {
                continue;
            }
            try {
                Files.delete(file);
                deleted++;
                LOGGER.info("Deleted the replay {} to stay under {} MB", file.getFileName(), limit >> 20);
            } catch (IOException e) {
                LOGGER.warn("Couldn't delete the replay {}", file, e);
            }
        }
        return deleted;
    }

    private static long sizeOf(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            return 0;
        }
    }

    /** The file's name without its extension. */
    static String title(Path file) {
        String name = file.getFileName().toString();
        return name.endsWith(EXTENSION) ? name.substring(0, name.length() - EXTENSION.length()) : name;
    }

    /** {@code text} as part of a file name: letters, digits, spaces, dots and dashes, short. */
    static String safeName(String text) {
        StringBuilder name = new StringBuilder(Math.min(text.length(), 40));
        for (int i = 0; i < text.length() && name.length() < 40; i++) {
            char c = text.charAt(i);
            boolean plain = (c >= 'a' && c <= 'z')
                    || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || c == ' '
                    || c == '.'
                    || c == '-'
                    || c == '_';
            name.append(plain ? c : '_');
        }
        String trimmed = name.toString().trim();
        return trimmed.isEmpty() || trimmed.startsWith(".") ? "world" : trimmed;
    }
}
