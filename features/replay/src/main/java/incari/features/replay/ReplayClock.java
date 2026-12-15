package incari.features.replay;

/**
 * Where a replay being watched is: its time runs with the real one, times its speed, unless
 * paused; a jump forward ({@link #seek}) holds it at the target while the packets before it are
 * caught up; a jump back means playing again from the start ({@link #seek} says so). Holds no
 * packets: whoever plays the replay asks it how far they're due ({@link #due}). Game thread.
 */
public final class ReplayClock {

    /** The speeds Faster and Slower step through. */
    static final float[] SPEEDS = {0.25F, 0.5F, 1, 2, 4, 8};

    private double position;
    private float speed = 1;
    private boolean paused;
    private long length;
    /** Where a jump is headed, or -1. */
    private long target = -1;
    /** How far packets have been played. */
    private long heard;
    /** Whether a camera path sets the time ({@link #drive}), not the real clock. */
    private boolean driving;
    /** How fast a camera path moves the time now: replay milliseconds a real one. */
    private float drivenRate;

    /**
     * Starts at the beginning, playing at the current speed.
     *
     * @param lengthMillis the replay's length, 0 if not known yet
     */
    public void start(long lengthMillis) {
        driving = false;
        position = 0;
        heard = 0;
        target = -1;
        paused = false;
        length = Math.max(0, lengthMillis);
    }

    /** The replay's length, once known (the file says, or its last packet was played). */
    public void knowLength(long lengthMillis) {
        length = Math.max(0, lengthMillis);
        if (length > 0 && position > length) {
            position = length;
        }
    }

    /** The length, 0 if not known. */
    public long length() {
        return length;
    }

    /** Where it is, in milliseconds. */
    public long position() {
        return target >= 0 ? target : (long) position;
    }

    /** Whether it's paused. */
    public boolean paused() {
        return paused;
    }

    /** Pauses or plays. Playing at the end goes back nowhere: it stays at the end. */
    public void setPaused(boolean paused) {
        this.paused = paused;
    }

    /** How fast it plays. */
    public float speed() {
        return speed;
    }

    /** Plays at {@code speed}, held to the slowest and fastest of {@link #SPEEDS}. */
    public void setSpeed(float speed) {
        this.speed = Math.max(SPEEDS[0], Math.min(SPEEDS[SPEEDS.length - 1], speed));
    }

    /**
     * How fast the world moves now: the speed, or while a camera path sets the time, its rate (0
     * where the path holds the time still).
     */
    public float rate() {
        return driving ? drivenRate : speed;
    }

    /**
     * A camera path sets the time to {@code millis}, moving at {@code rate}. Time doesn't go back:
     * an earlier {@code millis} than what's been played is taken as that. Real time no longer
     * moves it until {@link #stopDriving}.
     */
    public void drive(long millis, float rate) {
        driving = true;
        drivenRate = Math.max(0, rate);
        paused = false;
        long to = Math.max(heard, length > 0 ? Math.min(length, millis) : millis);
        if (target < 0) {
            position = Math.max(position, (double) to);
        }
    }

    /** Real time moves it again, at its speed. */
    public void stopDriving() {
        driving = false;
    }

    /** Whether a camera path sets the time. */
    public boolean driving() {
        return driving;
    }

    /** The next speed up from the current one. */
    public float faster() {
        return step(speed, true);
    }

    /** The next speed down. */
    public float slower() {
        return step(speed, false);
    }

    /** The next of the speeds Faster and Slower step through from {@code speed}, up or down. */
    public static float step(float speed, boolean up) {
        if (up) {
            for (float step : SPEEDS) {
                if (step > speed + 1e-3F) {
                    return step;
                }
            }
            return SPEEDS[SPEEDS.length - 1];
        }
        for (int i = SPEEDS.length - 1; i >= 0; i--) {
            if (SPEEDS[i] < speed - 1e-3F) {
                return SPEEDS[i];
            }
        }
        return SPEEDS[0];
    }

    /** Whether it's catching up to a jump. */
    public boolean seeking() {
        return target >= 0;
    }

    /**
     * Jumps to {@code millis}, held between the start and the end (if known).
     *
     * @return true if that's back from what's been played: the caller plays again from the start,
     *     calling {@link #restartAt}
     */
    public boolean seek(long millis) {
        long to = Math.max(0, length > 0 ? Math.min(length, millis) : millis);
        if (to < heard) {
            return true;
        }
        target = to;
        return false;
    }

    /** Playing again from the start, to catch up to {@code millis}: the end of a jump back. */
    public void restartAt(long millis) {
        position = 0;
        heard = 0;
        target = Math.max(0, millis);
    }

    /**
     * Moves on by {@code realMillis} of real time, and says up to when packets are due: everything
     * at or before it should be played now.
     */
    public long advance(long realMillis) {
        if (target < 0 && !paused && !driving) {
            position += Math.max(0, realMillis) * (double) speed;
            if (length > 0 && position >= length) {
                position = length;
                paused = true;
            }
        }
        return due();
    }

    /** Up to when packets are due now. */
    public long due() {
        return target >= 0 ? target : (long) position;
    }

    /**
     * Packets up to {@code millis} have been played. If that reaches a jump's target, the jump is
     * done and time runs from there.
     */
    public void heard(long millis) {
        heard = Math.max(heard, millis);
        if (target >= 0 && heard >= target) {
            position = target;
            target = -1;
        }
    }

    /** The packets ran out before a jump's target: it ends where they did, the replay's end. */
    public void ranOut() {
        if (target >= 0) {
            position = heard;
            target = -1;
        }
        if (length == 0) {
            length = heard;
        }
    }
}
