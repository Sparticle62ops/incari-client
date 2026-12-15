package incari.features.replay.format;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/**
 * Writes a replay file as it's recorded: the header ({@link ReplayHeader}), then the packets
 * deflated, each as
 *
 * <pre>
 * byte   1 (a packet)
 * varint milliseconds since the packet before (since the start for the first)
 * byte   its phase ({@link ReplayPhase})
 * varint its length, then its bytes: one frame of the game's protocol, packet id first,
 *        uncompressed and unencrypted
 * </pre>
 *
 * and at the end {@code byte 2, varint length in milliseconds}, with the length written into the
 * header too. The deflater is flushed every few seconds ({@link #flushIfDue}), so a game closed
 * mid-recording leaves a file that plays up to its last flush.
 *
 * <p>Thread-safe: the network thread writes packets, the game thread writes its own and ends it.
 * Deflates at its fastest level: on a Chromebook it shares the page's thread with the game.
 */
public final class ReplayWriter {

    static final int PACKET = 1;
    static final int END = 2;

    /** How often what's written is flushed through to the file, in milliseconds. */
    static final long FLUSH_EVERY = 5_000;

    private final RandomAccessFile file;
    private final Deflater deflater;
    private final DeflaterOutputStream body;
    private final byte[] varint = new byte[5];
    private long last;
    private long lastFlush;
    private boolean closed;

    private ReplayWriter(RandomAccessFile file) {
        this.file = file;
        this.deflater = new Deflater(Deflater.BEST_SPEED);
        this.body = new DeflaterOutputStream(
                new BufferedOutputStream(new FileOut(file), 16 * 1024), deflater, 16 * 1024, true);
    }

    /** Starts a replay in {@code file}, emptied first, with {@code header} (its length 0). */
    public static ReplayWriter create(RandomAccessFile file, ReplayHeader header) throws IOException {
        file.setLength(0);
        file.seek(0);
        header.withLength(0).write(file);
        return new ReplayWriter(file);
    }

    /**
     * Adds a packet received {@code at} milliseconds into the recording ({@code length} bytes of
     * {@code bytes} from {@code offset}). Times that go back are taken as the last one's.
     */
    public synchronized void packet(long at, ReplayPhase phase, byte[] bytes, int offset, int length)
            throws IOException {
        if (closed) {
            return;
        }
        long delta = Math.max(0, at - last);
        last = Math.max(last, at);
        body.write(PACKET);
        writeVarint(delta > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) delta);
        body.write(phase.code());
        writeVarint(length);
        body.write(bytes, offset, length);
    }

    /** Flushes through to the file if it's been {@link #FLUSH_EVERY} since the last time. */
    public synchronized void flushIfDue(long now) throws IOException {
        if (!closed && now - lastFlush >= FLUSH_EVERY) {
            lastFlush = now;
            body.flush();
        }
    }

    /** How many bytes the file holds so far, about (what's still in the deflater isn't counted). */
    public synchronized long size() throws IOException {
        return closed ? file.length() : ReplayHeader.LENGTH_OFFSET + deflater.getBytesWritten();
    }

    /** Ends the replay at {@code lengthMillis} and closes the file. */
    public synchronized void finish(long lengthMillis) throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        long length = Math.max(1, Math.max(lengthMillis, last));
        try {
            body.write(END);
            writeVarint(length > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) length);
            body.finish();
            body.flush();
            file.seek(ReplayHeader.LENGTH_OFFSET);
            file.writeInt((int) Math.min(Integer.MAX_VALUE, length));
        } finally {
            deflater.end();
            file.close();
        }
    }

    /** Closes the file as it is, unfinished (it still plays to its last flush). */
    public synchronized void abandon() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            body.flush();
        } catch (IOException ignored) {
            // The file's being given up on: what reached it is all it gets.
        }
        deflater.end();
        try {
            file.close();
        } catch (IOException ignored) {
            // As above.
        }
    }

    private void writeVarint(int value) throws IOException {
        int n = 0;
        int rest = value;
        while ((rest & ~0x7F) != 0) {
            varint[n++] = (byte) ((rest & 0x7F) | 0x80);
            rest >>>= 7;
        }
        varint[n++] = (byte) rest;
        body.write(varint, 0, n);
    }

    /** The file from where it is, as a stream. */
    private static final class FileOut extends OutputStream {

        private final RandomAccessFile file;

        FileOut(RandomAccessFile file) {
            this.file = file;
        }

        @Override
        public void write(int b) throws IOException {
            file.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            file.write(b, off, len);
        }
    }
}
