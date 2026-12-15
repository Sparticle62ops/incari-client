package incari.client.replay;

import incari.platform.api.net.NetConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import org.jspecify.annotations.Nullable;

/**
 * The far end of a replay's connection (ADR 0078): the game's network channel hears it as a
 * server, and it says what the recording says. What the game sends back (its replies, the camera's
 * movement) goes nowhere. Packets are gathered a tick at a time ({@link #add}) and handed over
 * together ({@link #flush}), each with its length in front, as over TCP. Game thread, but the
 * channel takes what it's handed on any thread.
 */
public final class ReplayLink implements NetConnection {

    /** What the next {@link #flush} hands over, with lengths. */
    private byte[] batch = new byte[64 * 1024];

    private int batchLength;
    private volatile @Nullable Listener listener;
    private volatile boolean open = true;
    private boolean closedHeard;

    /** The address the game's network channel "connects" to, taking this end over. */
    InetSocketAddress address() {
        return new Address(this);
    }

    /** Whether the game has let go of it (left the replay). */
    boolean closed() {
        return !open;
    }

    /** How many bytes wait for {@link #flush}. */
    int pending() {
        return batchLength;
    }

    /** Adds one packet: {@code length} bytes of {@code bytes}, a frame of the game's protocol. */
    void add(byte[] bytes, int length) {
        int needed = batchLength + 5 + length;
        if (needed > batch.length) {
            batch = Arrays.copyOf(batch, Math.max(needed, batch.length * 2));
        }
        int rest = length;
        while ((rest & ~0x7F) != 0) {
            batch[batchLength++] = (byte) ((rest & 0x7F) | 0x80);
            rest >>>= 7;
        }
        batch[batchLength++] = (byte) rest;
        System.arraycopy(bytes, 0, batch, batchLength, length);
        batchLength += length;
    }

    /** Hands what was added to the game's channel. */
    void flushBatch() {
        Listener heard = listener;
        if (batchLength == 0 || heard == null || !open) {
            return;
        }
        // The channel keeps the buffer: a copy, so the batch's array can be reused.
        heard.received(ByteBuffer.wrap(Arrays.copyOf(batch, batchLength)));
        batchLength = 0;
        if (batch.length > 1 << 20) {
            batch = new byte[64 * 1024];
        }
    }

    @Override
    public void send(ByteBuffer data) {
        // The game's answers to a recording go nowhere.
    }

    @Override
    public void close() {
        Listener heard;
        synchronized (this) {
            open = false;
            if (closedHeard) {
                return;
            }
            closedHeard = true;
            heard = listener;
        }
        if (heard != null) {
            heard.closed(null);
        }
    }

    @Override
    public boolean isOpen() {
        return open;
    }

    @Override
    public String remoteDescription() {
        return "a replay";
    }

    /** The game's channel takes this end over: it's connected at once. */
    NetConnection open(Listener heard) {
        listener = heard;
        heard.connected();
        return this;
    }

    /** An address that opens a {@link ReplayLink}: 0.0.0.0 named "replay", resolving nothing. */
    public static final class Address extends InetSocketAddress {

        private static final long serialVersionUID = 1L;

        private final transient ReplayLink link;

        Address(ReplayLink link) {
            super(placeholder(), 0);
            this.link = link;
        }

        /** The game's client channel takes this end over ({@code PlatformSocketChannel}). */
        public NetConnection open(Listener heard) {
            return link.open(heard);
        }

        private static InetAddress placeholder() {
            try {
                return InetAddress.getByAddress("replay", new byte[4]);
            } catch (UnknownHostException e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        public String toString() {
            return "replay";
        }
    }
}
