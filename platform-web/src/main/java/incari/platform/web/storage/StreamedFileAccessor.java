package incari.platform.web.storage;

import java.io.IOException;
import org.teavm.runtime.fs.VirtualFileAccessor;

/**
 * An in-place file the page reads a block at a time (a replay, {@link InPlaceFiles#streamed}):
 * read-only, never whole in memory. One block is kept; a read outside it asks the store for the
 * block it starts in, which suspends (must not be called from a JavaScript callback). A replay is
 * read front to back, so most reads are a copy from the block.
 */
final class StreamedFileAccessor implements VirtualFileAccessor {

    /** How much is read from the store at a time: big enough that a replay's ticks rarely wait. */
    static final int BLOCK = 256 * 1024;

    private final InPlaceStore store;
    private final String path;
    private final int size;
    private byte[] block = new byte[0];
    /** Where {@link #block} starts in the file; -1 before the first read. */
    private int blockStart = -1;

    private int position;
    private boolean closed;

    /** @param size the file's size when it was opened; it doesn't change while it's open */
    StreamedFileAccessor(InPlaceStore store, String path, int size) {
        this.store = store;
        this.path = path;
        this.size = size;
    }

    @Override
    public int read(byte[] buffer, int offset, int limit) throws IOException {
        ensureOpen();
        int count = Math.max(0, Math.min(size - position, limit));
        if (count == 0) {
            return 0;
        }
        if (blockStart < 0 || position < blockStart || position >= blockStart + block.length) {
            int start = position - position % BLOCK;
            byte[] read = store.read(path, start, Math.min(BLOCK, size - start));
            if (read.length <= position - start) {
                // The store has less than the tree thought: the file shrank or went away.
                throw new IOException("Couldn't read " + path + " at " + position);
            }
            block = read;
            blockStart = start;
        }
        int copied = Math.min(count, blockStart + block.length - position);
        System.arraycopy(block, position - blockStart, buffer, offset, copied);
        position += copied;
        return copied;
    }

    @Override
    public void write(byte[] buffer, int offset, int limit) throws IOException {
        throw new IOException("File not open for writing");
    }

    @Override
    public int tell() throws IOException {
        ensureOpen();
        return position;
    }

    @Override
    public void seek(int target) throws IOException {
        ensureOpen();
        if (target < 0) {
            throw new IOException("Negative seek offset");
        }
        position = target;
    }

    @Override
    public void skip(int amount) throws IOException {
        ensureOpen();
        position = Math.max(0, position + amount);
    }

    @Override
    public int size() throws IOException {
        ensureOpen();
        return size;
    }

    @Override
    public void resize(int size) throws IOException {
        throw new IOException("File not open for writing");
    }

    @Override
    public void close() {
        closed = true;
        block = new byte[0];
        blockStart = -1;
    }

    @Override
    public void flush() throws IOException {
        ensureOpen();
    }

    private void ensureOpen() throws IOException {
        if (closed) {
            throw new IOException("File closed");
        }
    }
}
