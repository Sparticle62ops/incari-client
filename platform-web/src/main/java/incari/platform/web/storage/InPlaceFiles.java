package incari.platform.web.storage;

/**
 * Which stored files stay where they are instead of being loaded into memory (ADR 0041): a world's
 * region files ({@code .mca}, and {@code .mcc} for a chunk too large for its region), the files
 * that grow with how much of a world has been explored; and replays ({@code .ireplay}, ADR 0078),
 * which grow with how long one plays. The page knows them by their size alone and reads one only
 * when something opens it; singleplayer's server in a worker reads and writes region files in the
 * origin private file system with synchronous access handles. The storage worker applies the same
 * rules ({@code storage-worker.js}, told them at {@code open}: {@link #WITHIN} and its suffixes,
 * {@link #REPLAYS} and its).
 */
final class InPlaceFiles {

    /** A world's files are inside a folder of this name. */
    static final String WITHIN = "/saves/";

    /** Replays are inside a folder of this name. */
    static final String REPLAYS = "/replays/";

    /** A replay's file name ends so. */
    static final String REPLAY = ".ireplay";

    private InPlaceFiles() {}

    /** Whether the file at {@code path} is kept in place. */
    static boolean matches(String path) {
        return (path.contains(WITHIN) && (path.endsWith(".mca") || path.endsWith(".mcc"))) || streamed(path);
    }

    /**
     * Whether the page reads the in-place file at {@code path} a block at a time when it opens it to
     * read, instead of whole: a replay, read from front to back while it's watched, and big. A region
     * file is read whole (its reads jump about, and the server on the page writes it).
     */
    static boolean streamed(String path) {
        return path.contains(REPLAYS) && path.endsWith(REPLAY);
    }
}
