package incari.features.replay;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ReplayClockTest {

    private final ReplayClock clock = new ReplayClock();

    @Test
    void runsWithRealTimeTimesItsSpeed() {
        clock.start(60_000);
        assertThat(clock.advance(1_000)).isEqualTo(1_000);
        clock.setSpeed(2);
        assertThat(clock.advance(1_000)).isEqualTo(3_000);
        clock.setSpeed(0.25F);
        assertThat(clock.advance(1_000)).isEqualTo(3_250);
    }

    @Test
    void standsStillWhilePaused() {
        clock.start(60_000);
        clock.advance(500);
        clock.setPaused(true);
        assertThat(clock.advance(10_000)).isEqualTo(500);
    }

    @Test
    void pausesAtTheEnd() {
        clock.start(2_000);
        assertThat(clock.advance(5_000)).isEqualTo(2_000);
        assertThat(clock.paused()).isTrue();
    }

    @Test
    void aJumpForwardHoldsAtTheTargetUntilCaughtUp() {
        clock.start(60_000);
        clock.advance(1_000);
        clock.heard(1_000);
        assertThat(clock.seek(30_000)).as("forward: no restart").isFalse();
        assertThat(clock.seeking()).isTrue();
        assertThat(clock.advance(1_000)).isEqualTo(30_000);
        assertThat(clock.position()).isEqualTo(30_000);
        clock.heard(20_000);
        assertThat(clock.seeking()).isTrue();
        clock.heard(30_000);
        assertThat(clock.seeking()).isFalse();
        assertThat(clock.advance(1_000)).as("runs on from the target").isEqualTo(31_000);
    }

    @Test
    void aJumpBackRestartsAndCatchesUp() {
        clock.start(60_000);
        clock.advance(20_000);
        clock.heard(20_000);
        assertThat(clock.seek(5_000)).as("back: from the start again").isTrue();
        clock.restartAt(5_000);
        assertThat(clock.seeking()).isTrue();
        assertThat(clock.due()).isEqualTo(5_000);
        clock.heard(5_000);
        assertThat(clock.seeking()).isFalse();
        assertThat(clock.position()).isEqualTo(5_000);
    }

    @Test
    void jumpsStayWithinTheReplay() {
        clock.start(10_000);
        clock.seek(99_000);
        assertThat(clock.due()).isEqualTo(10_000);
    }

    @Test
    void runningOutOfPacketsEndsAJumpAndGivesAnUnknownLength() {
        clock.start(0);
        clock.seek(50_000);
        clock.heard(12_000);
        clock.ranOut();
        assertThat(clock.seeking()).isFalse();
        assertThat(clock.position()).isEqualTo(12_000);
        assertThat(clock.length()).isEqualTo(12_000);
    }

    @Test
    void speedsStepThroughTheList() {
        assertThat(clock.faster()).isEqualTo(2);
        clock.setSpeed(8);
        assertThat(clock.faster()).isEqualTo(8);
        clock.setSpeed(0.25F);
        assertThat(clock.slower()).isEqualTo(0.25F);
        clock.setSpeed(9);
        assertThat(clock.speed()).isEqualTo(8);
    }

    @Test
    void timesReadAsTheyShow() {
        assertThat(ReplayTimes.format(7_900)).isEqualTo("0:07");
        assertThat(ReplayTimes.format(754_000)).isEqualTo("12:34");
        assertThat(ReplayTimes.format(3_723_000)).isEqualTo("1:02:03");
        assertThat(ReplayTimes.speed(0.25F)).isEqualTo("0.25x");
        assertThat(ReplayTimes.speed(0.5F)).isEqualTo("0.5x");
        assertThat(ReplayTimes.speed(4)).isEqualTo("4x");
    }

    @Test
    void aCameraPathDrivesTheTimeAndRealTimeWaits() {
        ReplayClock clock = new ReplayClock();
        clock.start(60_000);
        clock.drive(5_000, 2);
        assertThat(clock.driving()).isTrue();
        assertThat(clock.rate()).isEqualTo(2);
        assertThat(clock.advance(1_000)).isEqualTo(5_000);
        clock.heard(5_000);
        clock.drive(3_000, 0);
        assertThat(clock.position()).as("never back").isEqualTo(5_000);
        assertThat(clock.rate()).isZero();
        clock.stopDriving();
        assertThat(clock.rate()).isEqualTo(clock.speed());
        assertThat(clock.advance(1_000)).isEqualTo(6_000);
    }

    @Test
    void speedsGoUpTo8x() {
        assertThat(ReplayClock.step(4, true)).isEqualTo(8);
        assertThat(ReplayClock.step(8, true)).isEqualTo(8);
    }
}
