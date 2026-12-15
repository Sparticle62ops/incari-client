package incari.features.replay;

import incari.framework.lang.Lang;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A camera path through a replay, as the Replay Mod's keyframes make one (ADR 0078): camera
 * keyframes ({@link Place}) say where the camera is at a point of the path's own time, and time
 * keyframes ({@link TimeKey}) say which moment of the replay is shown then. Between camera
 * keyframes the camera moves on a smooth curve through them (or straight, {@link #smooth}); between
 * time keyframes the replay's time moves evenly. Times are real milliseconds from the path's start.
 *
 * <p>Not thread-safe: the game thread changes it, the render thread reads it while it plays
 * ({@link #pose}), and it isn't changed then.
 */
public final class CameraPath {

    /** Where the camera is at {@code at}: degrees, yaw and pitch as the game's, roll clockwise. */
    public record Place(long at, double x, double y, double z, float yaw, float pitch, float roll) {}

    /** Which moment of the replay ({@code replay} milliseconds in) is shown at {@code at}. */
    public record TimeKey(long at, long replay) {}

    private final List<Place> places = new ArrayList<>();
    private final List<TimeKey> times = new ArrayList<>();
    private boolean smooth = true;
    private int revision;

    /** Yaw, pitch and roll unwrapped: each keyframe's turned the short way from the last. */
    private double[] angles = new double[0];

    /** The camera keyframes, in time order. */
    public List<Place> places() {
        return Collections.unmodifiableList(places);
    }

    /** The time keyframes, in time order. */
    public List<TimeKey> times() {
        return Collections.unmodifiableList(times);
    }

    /** Whether the camera moves on a curve through its keyframes (else straight between them). */
    public boolean smooth() {
        return smooth;
    }

    public void setSmooth(boolean smooth) {
        if (this.smooth != smooth) {
            this.smooth = smooth;
            revision++;
        }
    }

    /** Goes up with every change: who draws the path redraws it. */
    public int revision() {
        return revision;
    }

    /** Whether it has nothing to play: fewer than two camera keyframes. */
    public boolean empty() {
        return places.size() < 2;
    }

    /** How long it plays: to its last keyframe. */
    public long length() {
        long last = 0;
        if (!places.isEmpty()) {
            last = places.get(places.size() - 1).at();
        }
        if (!times.isEmpty()) {
            last = Math.max(last, times.get(times.size() - 1).at());
        }
        return last;
    }

    /** Adds a camera keyframe, replacing one at the same time. */
    public void put(Place place) {
        removePlace(place.at());
        int i = 0;
        while (i < places.size() && places.get(i).at() < place.at()) {
            i++;
        }
        places.add(i, place);
        changed();
    }

    /** Adds a time keyframe, replacing one at the same time. */
    public void put(TimeKey key) {
        removeTime(key.at());
        int i = 0;
        while (i < times.size() && times.get(i).at() < key.at()) {
            i++;
        }
        times.add(i, key);
        changed();
    }

    /** Removes the camera keyframe at {@code at}, if any. */
    public boolean removePlace(long at) {
        boolean removed = places.removeIf(p -> p.at() == at);
        if (removed) {
            changed();
        }
        return removed;
    }

    /** Removes the time keyframe at {@code at}, if any. */
    public boolean removeTime(long at) {
        boolean removed = times.removeIf(t -> t.at() == at);
        if (removed) {
            changed();
        }
        return removed;
    }

    /** Moves the camera keyframe at {@code from} to {@code to} (no further than 0); false if none. */
    public boolean movePlace(long from, long to) {
        for (Place place : places) {
            if (place.at() == from) {
                long at = Math.max(0, to);
                if (at != from) {
                    removePlace(from);
                    put(new Place(at, place.x(), place.y(), place.z(), place.yaw(), place.pitch(), place.roll()));
                }
                return true;
            }
        }
        return false;
    }

    /** Moves the time keyframe at {@code from} to {@code to}; false if none. */
    public boolean moveTime(long from, long to) {
        for (TimeKey key : times) {
            if (key.at() == from) {
                long at = Math.max(0, to);
                if (at != from) {
                    removeTime(from);
                    put(new TimeKey(at, key.replay()));
                }
                return true;
            }
        }
        return false;
    }

    /** Removes every keyframe. */
    public void clear() {
        places.clear();
        times.clear();
        changed();
    }

    /**
     * Why it can't be played, or null if it can: fewer than two camera keyframes, or time keyframes
     * that go back in the replay (which only plays forward).
     */
    public @Nullable String problem() {
        if (places.size() < 2) {
            return Lang.tr("Add at least two camera keyframes.");
        }
        for (int i = 1; i < times.size(); i++) {
            if (times.get(i).replay() < times.get(i - 1).replay()) {
                return Lang.tr("Time keyframes go back in the replay: it only plays forward.");
            }
        }
        return null;
    }

    private void changed() {
        revision++;
        angles = new double[places.size() * 3];
        for (int i = 0; i < places.size(); i++) {
            Place place = places.get(i);
            if (i == 0) {
                angles[0] = place.yaw();
                angles[1] = place.pitch();
                angles[2] = place.roll();
            } else {
                angles[i * 3] = angles[i * 3 - 3] + wrap(place.yaw() - angles[i * 3 - 3]);
                angles[i * 3 + 1] = place.pitch();
                angles[i * 3 + 2] = angles[i * 3 - 1] + wrap(place.roll() - angles[i * 3 - 1]);
            }
        }
    }

    private static double wrap(double degrees) {
        double d = degrees % 360;
        if (d >= 180) {
            d -= 360;
        } else if (d < -180) {
            d += 360;
        }
        return d;
    }

    /**
     * Where the camera is at {@code at}, into {@code out}: x, y, z, yaw, pitch, roll (yaw and roll
     * unwrapped, so they turn smoothly past 180). Before the first keyframe it's at the first,
     * after the last at the last. Hot path: allocates nothing.
     *
     * @return false (and {@code out} untouched) with no camera keyframes
     */
    public boolean pose(double at, double[] out) {
        int n = places.size();
        if (n == 0) {
            return false;
        }
        if (n == 1 || at <= places.get(0).at()) {
            write(0, out);
            return true;
        }
        if (at >= places.get(n - 1).at()) {
            write(n - 1, out);
            return true;
        }
        int i = 0;
        while (places.get(i + 1).at() < at) {
            i++;
        }
        Place a = places.get(i);
        Place b = places.get(i + 1);
        double span = Math.max(1, b.at() - a.at());
        double s = (at - a.at()) / span;
        for (int c = 0; c < 6; c++) {
            double from = value(i, c);
            double to = value(i + 1, c);
            if (!smooth) {
                out[c] = from + (to - from) * s;
                continue;
            }
            // Cubic Hermite through the keyframes, its slopes from the neighbours (Catmull-Rom
            // with the keyframes' own spacing in time): no bumps where keyframes bunch up.
            double m0 = slope(i, c) * span;
            double m1 = slope(i + 1, c) * span;
            double s2 = s * s;
            double s3 = s2 * s;
            out[c] = (2 * s3 - 3 * s2 + 1) * from + (s3 - 2 * s2 + s) * m0 + (-2 * s3 + 3 * s2) * to + (s3 - s2) * m1;
        }
        return true;
    }

    private void write(int i, double[] out) {
        for (int c = 0; c < 6; c++) {
            out[c] = value(i, c);
        }
    }

    private double value(int i, int c) {
        Place place = places.get(i);
        return switch (c) {
            case 0 -> place.x();
            case 1 -> place.y();
            case 2 -> place.z();
            default -> angles[i * 3 + c - 3];
        };
    }

    /** The slope at keyframe {@code i}, per millisecond: 0 at the ends, so the camera eases in and out. */
    private double slope(int i, int c) {
        if (i == 0 || i == places.size() - 1) {
            return 0;
        }
        double dt = places.get(i + 1).at() - places.get(i - 1).at();
        return dt <= 0 ? 0 : (value(i + 1, c) - value(i - 1, c)) / dt;
    }

    /**
     * The replay's time at {@code at}: between time keyframes it moves evenly; before the first
     * it's the first's, after the last the last's.
     *
     * @return -1 with no time keyframes: the replay plays on at its own pace
     */
    public long replayTime(double at) {
        int n = times.size();
        if (n == 0) {
            return -1;
        }
        if (n == 1 || at <= times.get(0).at()) {
            return times.get(0).replay();
        }
        if (at >= times.get(n - 1).at()) {
            return times.get(n - 1).replay();
        }
        int i = 0;
        while (times.get(i + 1).at() < at) {
            i++;
        }
        TimeKey a = times.get(i);
        TimeKey b = times.get(i + 1);
        double s = (at - a.at()) / Math.max(1.0, (double) (b.at() - a.at()));
        return Math.round(a.replay() + (b.replay() - a.replay()) * s);
    }

    /**
     * How fast the replay moves at {@code at}, replay milliseconds a real one: 0 before the first
     * time keyframe, after the last, and where two hold the same moment.
     */
    public float rate(double at) {
        int n = times.size();
        if (n < 2 || at < times.get(0).at() || at >= times.get(n - 1).at()) {
            return 0;
        }
        int i = 0;
        while (times.get(i + 1).at() <= at) {
            i++;
        }
        TimeKey a = times.get(i);
        TimeKey b = times.get(i + 1);
        return (float) ((b.replay() - a.replay()) / (double) Math.max(1, b.at() - a.at()));
    }
}
