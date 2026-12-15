package incari.features.replay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class CameraPathTest {

    private final CameraPath path = new CameraPath();
    private final double[] pose = new double[6];

    @Test
    void theCameraPassesThroughEachKeyframeAndHoldsAtTheEnds() {
        path.put(new CameraPath.Place(0, 0, 64, 0, 0, 0, 0));
        path.put(new CameraPath.Place(2_000, 10, 64, 0, 90, 10, 0));
        path.put(new CameraPath.Place(4_000, 10, 70, 10, 180, 0, 0));

        assertThat(path.pose(2_000, pose)).isTrue();
        assertThat(pose[0]).isEqualTo(10);
        assertThat(pose[3]).isEqualTo(90);
        path.pose(-500, pose);
        assertThat(pose[0]).isZero();
        path.pose(9_000, pose);
        assertThat(pose[2]).isEqualTo(10);
        assertThat(path.length()).isEqualTo(4_000);
    }

    @Test
    void straightPathsGoEvenlyAndCurvesEaseInAndOut() {
        path.put(new CameraPath.Place(0, 0, 0, 0, 0, 0, 0));
        path.put(new CameraPath.Place(1_000, 10, 0, 0, 0, 0, 0));
        path.setSmooth(false);
        path.pose(250, pose);
        assertThat(pose[0]).isCloseTo(2.5, within(1e-9));
        path.setSmooth(true);
        path.pose(250, pose);
        // Eased from a standstill at the first keyframe: behind the even pace.
        assertThat(pose[0]).isLessThan(2.5).isGreaterThan(0);
        path.pose(500, pose);
        assertThat(pose[0]).isCloseTo(5, within(1e-9));
    }

    @Test
    void theCameraTurnsTheShortWayRound() {
        path.put(new CameraPath.Place(0, 0, 0, 0, 170, 0, 0));
        path.put(new CameraPath.Place(1_000, 0, 0, 0, -170, 0, 0));
        path.setSmooth(false);
        path.pose(500, pose);
        // Through 180, not back through 0.
        assertThat(pose[3]).isCloseTo(180, within(1e-6));
    }

    @Test
    void timeKeyframesMoveTheReplayEvenlyAndHoldItBetweenEqualOnes() {
        assertThat(path.replayTime(0)).isEqualTo(-1);
        path.put(new CameraPath.TimeKey(0, 10_000));
        path.put(new CameraPath.TimeKey(2_000, 14_000));
        path.put(new CameraPath.TimeKey(4_000, 14_000));
        assertThat(path.replayTime(1_000)).isEqualTo(12_000);
        assertThat(path.rate(1_000)).isEqualTo(2);
        assertThat(path.replayTime(3_000)).isEqualTo(14_000);
        assertThat(path.rate(3_000)).isZero();
        assertThat(path.replayTime(9_000)).isEqualTo(14_000);
    }

    @Test
    void sayWhyItCantPlay() {
        assertThat(path.problem()).contains("two camera keyframes");
        path.put(new CameraPath.Place(0, 0, 0, 0, 0, 0, 0));
        path.put(new CameraPath.Place(1_000, 1, 0, 0, 0, 0, 0));
        assertThat(path.problem()).isNull();
        path.put(new CameraPath.TimeKey(0, 5_000));
        path.put(new CameraPath.TimeKey(1_000, 2_000));
        assertThat(path.problem()).contains("back");
    }

    @Test
    void keyframesMoveAndReplaceOnesAtTheSameTime() {
        path.put(new CameraPath.Place(0, 0, 0, 0, 0, 0, 0));
        path.put(new CameraPath.Place(1_000, 1, 0, 0, 0, 0, 0));
        path.put(new CameraPath.Place(1_000, 2, 0, 0, 0, 0, 0));
        assertThat(path.places()).hasSize(2);
        assertThat(path.places().get(1).x()).isEqualTo(2);
        int revision = path.revision();
        assertThat(path.movePlace(0, 3_000)).isTrue();
        assertThat(path.places()).extracting(CameraPath.Place::at).containsExactly(1_000L, 3_000L);
        assertThat(path.revision()).isGreaterThan(revision);
        path.put(new CameraPath.TimeKey(500, 1));
        assertThat(path.moveTime(500, 700)).isTrue();
        assertThat(path.times().get(0).at()).isEqualTo(700);
    }
}
