package incari.features.replay.format;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/**
 * Reads a replay file ({@link ReplayWriter}'s format) a packet at a time, inflating as it goes:
 * only the packet being read is held, not the replay. A file cut off mid-way (the game closed while
 * recording) reads to its last whole packet, then ends. Not thread-safe.
 */
public final class ReplayReader implements Closeable {

    private final ReplayHeader header;
    private final InputStream source;
    private final Inflater inflater = new Inflater();
    private final DataInputStream body;
    private byte[] buffer = new byte[8 * 1024];
    private long time;
    private ReplayPhase phase = ReplayPhase.LOGIN;
    private int length;
    private long endMillis = -1;
    private boolean ended;

    /**
     * Reads {@code in}'s header now and its packets on {@link #next}. Closing the reader closes
     * {@code in}.
     *
     * @throws ReplayException if it isn't a replay this build reads
     */
    public ReplayReader(InputStream in) throws IOException {
        this.source = in;
        this.header = ReplayHeader.read(new DataInputStream(in));
        this.body = new DataInputStream(
                new BufferedInputStream(new InflaterInputStream(in, inflater, 16 * 1024), 16 * 1024));
    }

    /** Only the header of {@code in}, which is left open. */
    public static ReplayHeader header(InputStream in) throws IOException {
        return ReplayHeader.read(new DataInputStream(in));
    }

    /** The file's header. */
    public ReplayHeader header() {
        return header;
    }

    /**
     * Moves to the next packet: false at the end (or where a file cut off ends).
     *
     * @throws ReplayException if the file is damaged
     */
    public boolean next() throws IOException {
        if (ended) {
            return false;
        }
        try {
            int kind = body.read();
            if (kind == ReplayWriter.END) {
                endMillis = readVarint();
                ended = true;
                return false;
            }
            if (kind != ReplayWriter.PACKET) {
                if (kind < 0) {
                    ended = true;
                    return false;
                }
                throw new ReplayException("Damaged replay (record " + kind + ")");
            }
            time += readVarint();
            phase = ReplayPhase.of(body.readUnsignedByte());
            int size = readVarint();
            if (size < 0 || size > 1 << 24) {
                throw new ReplayException("Damaged replay (a packet of " + size + " bytes)");
            }
            if (size > buffer.length) {
                buffer = new byte[Math.max(size, buffer.length * 2)];
            }
            body.readFully(buffer, 0, size);
            length = size;
            return true;
        } catch (EOFException e) {
            // Cut off: it plays to here.
            ended = true;
            return false;
        }
    }

    /** The packet's time, in milliseconds from the start. */
    public long time() {
        return time;
    }

    /** Its phase. */
    public ReplayPhase phase() {
        return phase;
    }

    /** Its bytes: the first {@link #length} of this buffer, reused by the next packet. */
    public byte[] buffer() {
        return buffer;
    }

    /** Its length. */
    public int length() {
        return length;
    }

    /** Whether the last packet has been read. */
    public boolean ended() {
        return ended;
    }

    /**
     * The length the file's end gives, once {@link #ended}: the header's if it has one, else the
     * end record's, else (a cut-off file) the last packet's time.
     */
    public long lengthMillis() {
        if (header.finished()) {
            return header.lengthMillis();
        }
        return endMillis >= 0 ? endMillis : time;
    }

    private int readVarint() throws IOException {
        int value = 0;
        for (int shift = 0; shift < 35; shift += 7) {
            int b = body.readUnsignedByte();
            value |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return value;
            }
        }
        throw new ReplayException("Damaged replay (a number too long)");
    }

    @Override
    public void close() throws IOException {
        inflater.end();
        source.close();
    }
}
