package incari.features.pingdisplay;

import static org.assertj.core.api.Assertions.assertThat;

import incari.framework.hud.Tone;
import incari.framework.setting.BooleanSetting;
import incari.framework.setting.ChoiceSetting;
import incari.framework.testing.TestGame;
import org.junit.jupiter.api.Test;

class PingDisplayTest {

    private final PingDisplay module = new PingDisplay();
    private final TestGame game = new TestGame(module);

    @Test
    void drawsNothingWhileOff() {
        assertThat(game.drawHud().drawn).isEmpty();
    }

    @Test
    void drawsNothingBeforeTheServerAnswers() {
        module.setEnabled(true);
        assertThat(game.drawHud().drawn).isEmpty();
    }

    @Test
    void writesThePingOnTheGlass() {
        module.setEnabled(true);
        game.ping = 42;
        assertThat(game.drawHud().drawn)
                .contains("fill 44x14 at 2,30 BACKGROUND")
                .anyMatch(line -> line.startsWith("text \"42 ms\""));
    }

    @Test
    void followsTheFormat() {
        assertThat(PingDisplay.text(PingDisplay.Format.BEFORE, 60)).isEqualTo("Ping: 60 ms");
        assertThat(PingDisplay.text(PingDisplay.Format.NUMBER, 7)).isEqualTo("7");
    }

    @Test
    void colorsByLatencyWhenAsked() {
        module.setEnabled(true);
        ((BooleanSetting) module.settings().get("speed-colors")).set(true);
        game.ping = 240;
        assertThat(game.drawHud().drawn)
                .anyMatch(line -> line.startsWith("text \"240 ms\"") && line.endsWith("NEGATIVE"));
        game.ping = 60;
        assertThat(game.drawHud().drawn)
                .anyMatch(line -> line.startsWith("text \"60 ms\"") && line.endsWith("POSITIVE"));
        game.ping = 150;
        assertThat(game.drawHud().drawn)
                .anyMatch(line -> line.startsWith("text \"150 ms\"") && line.endsWith("WARNING"));
    }

    @Test
    void tonesFromTheLatency() {
        assertThat(PingDisplay.tone(80)).isEqualTo(Tone.POSITIVE);
        assertThat(PingDisplay.tone(81)).isEqualTo(Tone.WARNING);
        assertThat(PingDisplay.tone(200)).isEqualTo(Tone.WARNING);
        assertThat(PingDisplay.tone(201)).isEqualTo(Tone.NEGATIVE);
    }

    @Test
    void theAverageFillsInAfterASecond() {
        module.setEnabled(true);
        ((BooleanSetting) module.settings().get("show-average")).set(true);
        game.ping = 100;
        assertThat(game.drawHud().drawn).anyMatch(line -> line.startsWith("text \"100 ms\""));
        game.millis += 1_000;
        game.ping = 200;
        assertThat(game.drawHud().drawn).anyMatch(line -> line.startsWith("text \"200 ms (150)\""));
        game.millis += 1_000;
        game.ping = 300;
        assertThat(game.drawHud().drawn).anyMatch(line -> line.startsWith("text \"300 ms (200)\""));
    }

    @Test
    void theAverageOnlySamplesOnceASecond() {
        module.setEnabled(true);
        ((BooleanSetting) module.settings().get("show-average")).set(true);
        game.ping = 100;
        game.drawHud();
        game.millis += 200;
        game.ping = 500;
        game.drawHud();
        game.millis += 1_000;
        game.drawHud();
        assertThat(game.drawHud().drawn)
                .anyMatch(line -> line.contains("(300)"))
                .noneMatch(line -> line.contains("(366)"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void theFormatSettingMovesTheText() {
        module.setEnabled(true);
        game.ping = 9;
        ChoiceSetting<PingDisplay.Format> format = (ChoiceSetting<PingDisplay.Format>) module.settings().get("format");
        format.set(PingDisplay.Format.NUMBER);
        assertThat(game.drawHud().drawn).anyMatch(line -> line.startsWith("text \"9\""));
    }
}
