package incari.features.replay.format;

import incari.features.replay.CameraPath;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * What a replay file holds besides what was recorded, in a trailer after the packets (ADR 0078): a
 * name the player gave it, its markers, its camera path and the players hidden while watching. It
 * travels with the file, so a shared replay keeps them. The trailer is
 *
 * <pre>
 * byte   version (1)
 * UTF    name ("" for none)
 * int    markers, each: int milliseconds, UTF name
 * byte   1 if the path is smooth, 0 if straight
 * int    camera keyframes, each: int at, double x, y, z, float yaw, pitch, roll
 * int    time keyframes, each: int at, int replay milliseconds
 * int    hidden players, each: long, long (their UUID)
 * int    the trailer's length (what's above)
 * int    "IRPX"
 * </pre>
 *
 * A file without one ends at its packets. Readers of the packets stop at {@link #bodyEnd}, so the
 * trailer is never taken for packets, even in a file cut off mid-recording. Game thread.
 */
public final class ReplayExtras {

    /** "IRPX": a trailer's last four bytes. */
    static final int MAGIC = 0x49525058;

    static final int VERSION = 1;

    /** What the replay's trailer can hold at most: more is a damaged file. */
    private static final int MOST = 4 * 1024 * 1024;

    /** A marker: a moment of the replay, named or not ({@code ""}). */
    public record Marker(long at, String name) {}

    private String name = "";
    private final List<Marker> markers = new ArrayList<>();
    private final CameraPath path = new CameraPath();
    private final Set<UUID> hidden = new LinkedHashSet<>();

    /** The name the player gave the replay, or "" for none (its title shows). */
    public String name() {
        return name;
    }

    public void setName(String name) {
        this.name = name.strip();
    }

    /** The markers, in time order. */
    public List<Marker> markers() {
        return markers;
    }

    /** Adds a marker, keeping them in time order. */
    public void mark(Marker marker) {
        markers.add(marker);
        markers.sort(Comparator.comparingLong(Marker::at));
    }

    /** The camera path. */
    public CameraPath path() {
        return path;
    }

    /** The players hidden while watching, remembered for next time. */
    public Set<UUID> hidden() {
        return hidden;
    }

    /** Whether there's nothing to keep: no trailer is written. */
    public boolean isEmpty() {
        return name.isEmpty()
                && markers.isEmpty()
                && path.places().isEmpty()
                && path.times().isEmpty()
                && hidden.isEmpty();
    }

    /**
     * Where {@code file}'s packets end: its length, or where its trailer starts.
     *
     * @throws ReplayException if its trailer is damaged
     */
    public static long bodyEnd(RandomAccessFile file) throws IOException {
        long length = file.length();
        if (length < ReplayHeader.LENGTH_OFFSET + 4 + 8) {
            return length;
        }
        file.seek(length - 8);
        int size = file.readInt();
        int magic = file.readInt();
        if (magic != MAGIC) {
            return length;
        }
        if (size < 0 || size > MOST || size > length - 8 - ReplayHeader.LENGTH_OFFSET) {
            throw new ReplayException("Damaged replay (its markers and path)");
        }
        return length - 8 - size;
    }

    /**
     * Reads {@code file}'s trailer; empty extras if it has none.
     *
     * @throws ReplayException if it's damaged or newer than this build reads
     */
    public static ReplayExtras read(RandomAccessFile file) throws IOException {
        ReplayExtras extras = new ReplayExtras();
        long end = bodyEnd(file);
        int size = (int) (file.length() - 8 - end);
        if (end == file.length() || size <= 0) {
            return extras;
        }
        byte[] bytes = new byte[size];
        file.seek(end);
        file.readFully(bytes);
        try {
            extras.decode(new DataInputStream(new ByteArrayInputStream(bytes)));
        } catch (IOException | RuntimeException e) {
            throw new ReplayException("Damaged replay (its markers and path)");
        }
        return extras;
    }

    /** Replaces {@code file}'s trailer with this one (or takes it away, if there's nothing to keep). */
    public void write(RandomAccessFile file) throws IOException {
        long end = bodyEnd(file);
        file.setLength(end);
        if (isEmpty()) {
            return;
        }
        byte[] bytes = encode();
        file.seek(end);
        file.write(bytes);
        file.writeInt(bytes.length);
        file.writeInt(MAGIC);
    }

    byte[] encode() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(256);
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeByte(VERSION);
        out.writeUTF(ReplayHeader.clip(name));
        out.writeInt(markers.size());
        for (Marker marker : markers) {
            out.writeInt(toInt(marker.at()));
            out.writeUTF(ReplayHeader.clip(marker.name()));
        }
        out.writeByte(path.smooth() ? 1 : 0);
        out.writeInt(path.places().size());
        for (CameraPath.Place place : path.places()) {
            out.writeInt(toInt(place.at()));
            out.writeDouble(place.x());
            out.writeDouble(place.y());
            out.writeDouble(place.z());
            out.writeFloat(place.yaw());
            out.writeFloat(place.pitch());
            out.writeFloat(place.roll());
        }
        out.writeInt(path.times().size());
        for (CameraPath.TimeKey key : path.times()) {
            out.writeInt(toInt(key.at()));
            out.writeInt(toInt(key.replay()));
        }
        out.writeInt(hidden.size());
        for (UUID id : hidden) {
            out.writeLong(id.getMostSignificantBits());
            out.writeLong(id.getLeastSignificantBits());
        }
        return bytes.toByteArray();
    }

    void decode(DataInputStream in) throws IOException {
        int version = in.readUnsignedByte();
        if (version > VERSION) {
            throw new ReplayException("Made by a newer Incari");
        }
        name = in.readUTF();
        int count = count(in);
        for (int i = 0; i < count; i++) {
            markers.add(new Marker(in.readInt(), in.readUTF()));
        }
        path.setSmooth(in.readUnsignedByte() != 0);
        count = count(in);
        for (int i = 0; i < count; i++) {
            path.put(new CameraPath.Place(
                    in.readInt(),
                    in.readDouble(),
                    in.readDouble(),
                    in.readDouble(),
                    in.readFloat(),
                    in.readFloat(),
                    in.readFloat()));
        }
        count = count(in);
        for (int i = 0; i < count; i++) {
            path.put(new CameraPath.TimeKey(in.readInt(), in.readInt()));
        }
        count = count(in);
        for (int i = 0; i < count; i++) {
            hidden.add(new UUID(in.readLong(), in.readLong()));
        }
        markers.sort(Comparator.comparingLong(Marker::at));
    }

    private static int count(DataInputStream in) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > 100_000) {
            throw new ReplayException("Damaged replay (its markers and path)");
        }
        return count;
    }

    private static int toInt(long millis) {
        return (int) Math.max(0, Math.min(Integer.MAX_VALUE, millis));
    }
}
