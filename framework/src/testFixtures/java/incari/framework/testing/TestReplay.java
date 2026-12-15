package incari.framework.testing;

import incari.framework.game.Replay;

/** {@link TestGame}'s replays: what a module asked for, and a replay a test says is being watched. */
public final class TestReplay implements Replay {

    /** Whether servers' worlds are recorded ({@link #record}). */
    public boolean servers;

    /** Whether singleplayer's are. */
    public boolean singleplayer;

    /** Whether a recording is under way, as a test sets it. */
    public boolean recording;

    /** How long it has run. */
    public long recordedMillis;

    /** How big its file is. */
    public long recordedBytes;

    /** How many times a recording was started by hand ({@link #startRecording}). */
    public int starts;

    /** How many times one was stopped ({@link #stopRecording}). */
    public int stops;

    /** The storage limit asked for, in megabytes ({@link #setStorageLimit}); -1 before. */
    public int storageLimit = -1;

    /** Whether a replay is being watched, as a test sets it. */
    public boolean watching;

    /** Where in it, as a test sets it or {@link #seek} left it. */
    public long position;

    /** Its length. */
    public long length;

    /** Whether it's paused. */
    public boolean paused;

    /** Whether it's catching up. */
    public boolean seeking;

    /** Its speed. */
    public float speed = 1;

    /** How many times the replay list was opened. */
    public int listsOpened;

    /** How many times the timeline was opened. */
    public int timelinesOpened;

    @Override
    public void record(boolean servers, boolean singleplayer) {
        this.servers = servers;
        this.singleplayer = singleplayer;
    }

    @Override
    public void startRecording() {
        starts++;
        recording = true;
    }

    @Override
    public void stopRecording() {
        stops++;
        recording = false;
    }

    @Override
    public void setStorageLimit(int megabytes) {
        storageLimit = megabytes;
    }

    @Override
    public long recordedBytes() {
        return recordedBytes;
    }

    @Override
    public boolean recording() {
        return recording;
    }

    @Override
    public long recordedMillis() {
        return recordedMillis;
    }

    @Override
    public boolean watching() {
        return watching;
    }

    @Override
    public long position() {
        return position;
    }

    @Override
    public long length() {
        return length;
    }

    @Override
    public boolean paused() {
        return paused;
    }

    @Override
    public boolean seeking() {
        return seeking;
    }

    @Override
    public float speed() {
        return speed;
    }

    @Override
    public void setPaused(boolean paused) {
        this.paused = paused;
    }

    @Override
    public void setSpeed(float speed) {
        this.speed = Math.max(0.25F, Math.min(4, speed));
    }

    @Override
    public void seek(long millis) {
        position = Math.max(0, length > 0 ? Math.min(length, millis) : millis);
    }

    @Override
    public void openReplays() {
        listsOpened++;
    }

    @Override
    public void openTimeline() {
        timelinesOpened++;
    }

    /** Markers added ({@link #mark}), at the position then. */
    public final java.util.List<Long> marks = new java.util.ArrayList<>();

    /** How many times the player list was opened. */
    public int playersOpened;

    /** The camera's roll, in degrees. */
    public float roll;

    /** Ambient lighting. */
    public boolean lit;

    /** Whether the path is drawn. */
    public boolean pathShown;

    /** Whether the path curves. */
    public boolean smoothPath = true;

    /** Camera and time keyframes added. */
    public int cameraKeyframes;

    public int timeKeyframes;

    /** Whether the path plays. */
    public boolean playingPath;

    @Override
    public void mark() {
        marks.add(watching ? position : recordedMillis);
    }

    @Override
    public int markers() {
        return marks.size();
    }

    @Override
    public long markerAt(int index) {
        return marks.get(index);
    }

    @Override
    public void openPlayers() {
        playersOpened++;
    }

    @Override
    public void roll(float degrees) {
        roll = degrees == 0 ? 0 : roll + degrees;
    }

    @Override
    public boolean lit() {
        return lit;
    }

    @Override
    public void setLit(boolean lit) {
        this.lit = lit;
    }

    @Override
    public boolean pathShown() {
        return pathShown;
    }

    @Override
    public void setPathShown(boolean shown) {
        pathShown = shown;
    }

    @Override
    public boolean smoothPath() {
        return smoothPath;
    }

    @Override
    public void setSmoothPath(boolean smooth) {
        smoothPath = smooth;
    }

    @Override
    public void addCameraKeyframe() {
        cameraKeyframes++;
    }

    @Override
    public void addTimeKeyframe() {
        timeKeyframes++;
    }

    @Override
    public boolean playingPath() {
        return playingPath;
    }

    @Override
    public void playPath(boolean play) {
        playingPath = play;
    }
}
