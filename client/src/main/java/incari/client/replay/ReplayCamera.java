package incari.client.replay;

import incari.features.replay.CameraPath;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

/**
 * Where a replay's camera is each frame (ADR 0078): on its camera path while that plays, placed
 * from the path at the frame's own time so it moves smoothly at any frame rate; and its roll.
 * Hooked into {@code Camera.alignWithEntity}. Render thread, which is the game thread; a hot path:
 * allocates nothing.
 */
public final class ReplayCamera {

    private static final Vector3fc UP = new Vector3f(0.0F, 1.0F, 0.0F);
    private static final Vector3fc LEFT = new Vector3f(-1.0F, 0.0F, 0.0F);

    private static @Nullable CameraPath path;
    private static long startNanos;
    private static final double[] POSE = new double[6];

    /** The roll the keys set, in degrees, this tick and the last (drawn between them). */
    private static float roll;

    private static float rollBefore;

    private ReplayCamera() {}

    /** The path starts playing now ({@link Replays}); null stops it. */
    static void play(@Nullable CameraPath playing) {
        path = playing;
        startNanos = Util.getNanos();
    }

    /** Where the path playing is, in milliseconds of its own time. */
    static double pathMillis() {
        return (Util.getNanos() - startNanos) / 1_000_000.0;
    }

    static boolean playing() {
        return path != null;
    }

    /** Sets the keys' roll for this tick. */
    static void roll(float degrees) {
        rollBefore = roll;
        roll = degrees;
    }

    static float roll() {
        return roll;
    }

    /** Levels the camera at once, with no turn between ticks (leaving a replay). */
    static void level() {
        roll = 0;
        rollBefore = 0;
    }

    /**
     * Hook ({@code Camera.alignWithEntity}): whether the path places the camera this frame; then
     * {@link #x}, {@link #y}, {@link #z}, {@link #yaw} and {@link #pitch} say where.
     */
    public static boolean onPath() {
        CameraPath playing = path;
        return playing != null && playing.pose(pathMillis(), POSE);
    }

    public static double x() {
        return POSE[0];
    }

    public static double y() {
        return POSE[1];
    }

    public static double z() {
        return POSE[2];
    }

    public static float yaw() {
        return (float) POSE[3];
    }

    public static float pitch() {
        return (float) POSE[4];
    }

    /**
     * Hook ({@code Camera.alignWithEntity}, after it's turned): rolls {@code rotation} (and turns
     * {@code up} and {@code left} with it) by the path's roll or the keys'.
     *
     * @return whether it rolled: the camera's matrices are then out of date
     */
    public static boolean roll(float partialTicks, Quaternionf rotation, Vector3f up, Vector3f left) {
        float degrees = path != null ? (float) POSE[5] : Mth.lerp(partialTicks, rollBefore, roll);
        if (degrees == 0 || !Replays.INSTANCE.watching()) {
            return false;
        }
        rotation.rotateZ(degrees * Mth.DEG_TO_RAD);
        UP.rotate(rotation, up);
        LEFT.rotate(rotation, left);
        return true;
    }
}
