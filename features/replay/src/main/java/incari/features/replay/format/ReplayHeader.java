package incari.features.replay.format;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

/**
 * What a replay file says about itself, before its packets: enough for the replay list without
 * reading the rest. Written uncompressed at the file's start, big-endian:
 *
 * <pre>
 * int    magic "IRPL"
 * short  format version (1)
 * int    the game's protocol version the packets are in
 * int    length in milliseconds; 0 while recording, and in a file never finished
 * long   when recording started, milliseconds since 1970
 * UTF    what was recorded: the server's name or the world's
 * UTF    the game's version name ("26.3")
 * UTF    the player's name
 * </pre>
 *
 * The length is at a fixed offset ({@link #LENGTH_OFFSET}) so it can be written in when the
 * recording ends.
 *
 * @param protocol the game's protocol version: a replay plays only in the version that made it
 * @param lengthMillis 0 if the recording never finished (the game closed mid-way)
 */
public record ReplayHeader(
        int protocol, long lengthMillis, long startedAt, String title, String gameVersion, String player) {

    /** "IRPL". */
    public static final int MAGIC = 0x4952504C;

    /** This format's version. A newer one is refused. */
    public static final int VERSION = 1;

    /** Where the length is in the file. */
    public static final int LENGTH_OFFSET = 4 + 2 + 4;

    /** The same header with {@code millis} as its length. */
    public ReplayHeader withLength(long millis) {
        return new ReplayHeader(protocol, millis, startedAt, title, gameVersion, player);
    }

    /** Whether the recording ended properly, so its length is known. */
    public boolean finished() {
        return lengthMillis > 0;
    }

    /** Writes it. */
    public void write(DataOutput out) throws IOException {
        out.writeInt(MAGIC);
        out.writeShort(VERSION);
        out.writeInt(protocol);
        out.writeInt((int) Math.min(Integer.MAX_VALUE, lengthMillis));
        out.writeLong(startedAt);
        out.writeUTF(clip(title));
        out.writeUTF(clip(gameVersion));
        out.writeUTF(clip(player));
    }

    /**
     * Reads one.
     *
     * @throws ReplayException if it isn't a replay, or one of a newer format
     */
    public static ReplayHeader read(DataInput in) throws IOException {
        if (in.readInt() != MAGIC) {
            throw new ReplayException("Not a replay file");
        }
        int version = in.readUnsignedShort();
        if (version > VERSION) {
            throw new ReplayException("Made by a newer Incari");
        }
        int protocol = in.readInt();
        long length = in.readInt() & 0xFFFFFFFFL;
        long startedAt = in.readLong();
        return new ReplayHeader(protocol, length, startedAt, in.readUTF(), in.readUTF(), in.readUTF());
    }

    /** Names kept short: a server's MOTD-length name shouldn't bloat every file's header. */
    static String clip(String text) {
        return text.length() > 200 ? text.substring(0, 200) : text;
    }
}
