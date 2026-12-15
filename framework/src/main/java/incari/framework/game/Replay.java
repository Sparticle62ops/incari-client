package incari.framework.game;

/**
 * Replays (ADR 0078): worlds recorded as the client heard them, and watched again from a free
 * camera. The client records and plays; the Replay module says when to record and works the
 * player's keys and HUD through this. Game thread.
 */
public interface Replay {

    /** No recording and nothing to watch: every read is empty, every write dropped. */
    Replay NONE = new Replay() {
        @Override
        public void record(boolean servers, boolean singleplayer) {}

        @Override
        public boolean recording() {
            return false;
        }

        @Override
        public long recordedMillis() {
            return 0;
        }

        @Override
        public boolean watching() {
            return false;
        }

        @Override
        public long position() {
            return 0;
        }

        @Override
        public long length() {
            return 0;
        }

        @Override
        public boolean paused() {
            return false;
        }

        @Override
        public boolean seeking() {
            return false;
        }

        @Override
        public float speed() {
            return 1;
        }

        @Override
        public void setPaused(boolean paused) {}

        @Override
        public void setSpeed(float speed) {}

        @Override
        public void seek(long millis) {}

        @Override
        public void openReplays() {}

        @Override
        public void openTimeline() {}
    };

    /**
     * Which worlds start recording on their own as they're joined, from the moment the server
     * accepts the join: servers' (multiplayer, Via and LAN too), singleplayer's, both or neither.
     * A recording under way goes on: {@link #stopRecording} ends it.
     */
    void record(boolean servers, boolean singleplayer);

    /**
     * Starts recording the world the player is in, from now: what the client knows of it (the
     * chunks, entities and players around) is written first, then what the server sends. Says why
     * not if it can't (no world, watching a replay, already recording).
     */
    default void startRecording() {}

    /** Ends the recording under way and saves it; nothing if there's none. */
    default void stopRecording() {}

    /**
     * How much room saved replays may take, in megabytes; 0 for no limit. When a recording ends,
     * the oldest past it are deleted, but never one the player named, marked or laid a path in.
     */
    default void setStorageLimit(int megabytes) {}

    /** Whether a recording is being written. */
    boolean recording();

    /** How long the recording under way has run, in milliseconds; 0 if none is. */
    long recordedMillis();

    /** About how big the recording under way's file is, in bytes; 0 if none is. */
    default long recordedBytes() {
        return 0;
    }

    /** Whether the player is watching a replay. The rest of the reads are about it. */
    boolean watching();

    /** Where in the replay it is, in milliseconds from its start. */
    long position();

    /** How long the replay is, in milliseconds; 0 if not known (a recording never finished). */
    long length();

    /** Whether it's paused: the world stands still, the camera still flies. */
    boolean paused();

    /** Whether it's catching up to a point the player jumped to. */
    boolean seeking();

    /** How fast it plays: 1 as recorded. */
    float speed();

    /** Pauses or plays. */
    void setPaused(boolean paused);

    /** Plays at {@code speed} times the recorded pace, from 0.25 to 8 (clamped). */
    void setSpeed(float speed);

    /** Jumps to {@code millis} from the start. Back is a replay from the start, caught up fast. */
    void seek(long millis);

    /** Opens the list of saved replays over whatever's shown. */
    void openReplays();

    /**
     * Opens the timeline over the replay being watched: play, pause, jump, speed, its markers and
     * its camera path.
     */
    void openTimeline();

    /** Adds a marker where the recording or the replay being watched is now. */
    default void mark() {}

    /** How many markers the replay being watched has. */
    default int markers() {
        return 0;
    }

    /** Where its {@code index}th marker is, in milliseconds. */
    default long markerAt(int index) {
        return 0;
    }

    /** Opens the list of the replay's players: watch one, or hide them. */
    default void openPlayers() {}

    /** Rolls the camera by {@code degrees}, clockwise; 0 levels it again. */
    default void roll(float degrees) {}

    /** Whether the world is lit as by day while watching (ambient lighting). */
    default boolean lit() {
        return false;
    }

    default void setLit(boolean lit) {}

    /** Whether the camera path is drawn in the world. */
    default boolean pathShown() {
        return false;
    }

    default void setPathShown(boolean shown) {}

    /** Whether the camera path curves through its keyframes (else goes straight between them). */
    default boolean smoothPath() {
        return true;
    }

    default void setSmoothPath(boolean smooth) {}

    /**
     * Adds a camera keyframe where the camera is, at the path's cursor; the cursor then moves on,
     * so one press per spot lays a path.
     */
    default void addCameraKeyframe() {}

    /** Adds a time keyframe at the path's cursor: the replay's moment now. */
    default void addTimeKeyframe() {}

    /** Whether the camera path is playing. */
    default boolean playingPath() {
        return false;
    }

    /** Plays the camera path from its start, or stops it. */
    default void playPath(boolean play) {}

    /** Where the path playing is, or its cursor, in milliseconds of the path's own time. */
    default long pathPosition() {
        return 0;
    }

    /** How long the camera path is. */
    default long pathLength() {
        return 0;
    }
}
