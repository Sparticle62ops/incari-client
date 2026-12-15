package incari.client.replay;

import incari.features.replay.CameraPath;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.phys.Vec3;

/**
 * The camera path of the replay being watched, drawn into the world while the player has it shown
 * (ADR 0078): a red line along it, a green point at each camera keyframe and a white one where the
 * path's cursor puts the camera. The line is worked out again only when the path changes. Render
 * thread; a hot path.
 */
public final class ReplayPreview {

    /** The line's points, this far apart along the path, in milliseconds. */
    private static final long STEP = 100;

    private static final int LINE = 0xFFFF4040;
    private static final int KEYFRAME = 0xFF40FF60;
    private static final int CURSOR = 0xFFFFFFFF;

    private static final List<Vec3> line = new ArrayList<>();
    private static final double[] POSE = new double[6];
    private static int drawnRevision = -1;
    private static CameraPath drawnPath = new CameraPath();

    private ReplayPreview() {}

    /** Hook ({@code ModuleWorld.submit}): whether there's a path to draw this frame. */
    public static boolean wanted() {
        Replays replays = Replays.INSTANCE;
        return replays.watching()
                && replays.pathShown()
                && !replays.playingPath()
                && !replays.path().places().isEmpty();
    }

    /** Hook ({@code ModuleWorld.submit}, while the frame's gizmos are collected): draws it. */
    public static void draw() {
        CameraPath path = Replays.INSTANCE.path();
        if (path != drawnPath || path.revision() != drawnRevision) {
            drawnPath = path;
            drawnRevision = path.revision();
            line.clear();
            long length = path.length();
            for (long at = 0; ; at += STEP) {
                long t = Math.min(at, length);
                if (path.pose((double) t, POSE)) {
                    line.add(new Vec3(POSE[0], POSE[1], POSE[2]));
                }
                if (t >= length) {
                    break;
                }
            }
        }
        for (int i = 1; i < line.size(); i++) {
            Gizmos.line(line.get(i - 1), line.get(i), LINE, 2.5F);
        }
        for (CameraPath.Place place : path.places()) {
            Gizmos.point(new Vec3(place.x(), place.y(), place.z()), KEYFRAME, 8);
        }
        if (path.pose((double) Replays.INSTANCE.pathPosition(), POSE)) {
            Gizmos.point(new Vec3(POSE[0], POSE[1], POSE[2]), CURSOR, 6);
        }
    }
}
