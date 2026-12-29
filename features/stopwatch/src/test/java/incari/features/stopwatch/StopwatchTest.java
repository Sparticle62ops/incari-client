package incari.features.stopwatch;

import static org.assertj.core.api.Assertions.assertThat;

import incari.framework.setting.Key;
import incari.framework.testing.TestGame;
import org.junit.jupiter.api.Test;

class StopwatchTest {

    private static final Key START_STOP = Key.keyboard(Stopwatch.START_STOP_SCANCODE);
    private static final Key RESET = Key.keyboard(Stopwatch.RESET_SCANCODE);

    private final Stopwatch module = new Stopwatch();
    private final TestGame game = new TestGame(module);

    @Test
    void countsFromStartToStop() {
        module.setEnabled(true);
        game.press(START_STOP);
        game.tick();
        game.millis += 5_430;
        assertThat(game.drawHud().drawn).anyMatch(line -> line.startsWith("text \"0:05.4\""));

        game.press(START_STOP);
        game.tick();
        game.millis += 10_000;
        assertThat(game.drawHud().drawn).anyMatch(line -> line.startsWith("text \"0:05.4\""));
    }

    @Test
    void runsOverAMinute() {
        module.setEnabled(true);
        game.press(START_STOP);
        game.tick();
        game.millis += 65_430;
        assertThat(game.drawHud().drawn).anyMatch(line -> line.startsWith("text \"1:05.4\""));
    }

    @Test
    void resetStopsAndZeroes() {
        module.setEnabled(true);
        game.press(START_STOP);
        game.tick();
        game.millis += 5_000;
        game.press(RESET);
        game.tick();
        assertThat(game.drawHud().drawn).anyMatch(line -> line.startsWith("text \"0:00.0\""));

        game.millis += 10_000;
        assertThat(game.drawHud().drawn).anyMatch(line -> line.startsWith("text \"0:00.0\""));
    }

    @Test
    void resumesWhereItLeftOff() {
        module.setEnabled(true);
        game.press(START_STOP);
        game.tick();
        game.millis += 4_000;
        game.press(START_STOP);
        game.tick();
        game.millis += 10_000;
        game.press(START_STOP);
        game.tick();
        game.millis += 2_000;
        assertThat(game.drawHud().drawn).anyMatch(line -> line.startsWith("text \"0:06.0\""));
    }

    @Test
    void keepsCountingWhileOff() {
        game.press(START_STOP);
        game.tick();
        game.millis += 3_000;
        module.setEnabled(true);
        game.millis += 2_000;
        assertThat(game.drawHud().drawn).anyMatch(line -> line.startsWith("text \"0:05.0\""));
    }

    @Test
    void writesTheFormat() {
        assertThat(Stopwatch.format(0)).isEqualTo("0:00.0");
        assertThat(Stopwatch.format(65_430)).isEqualTo("1:05.4");
        assertThat(Stopwatch.format(3_654_300)).isEqualTo("60:54.3");
    }
}
