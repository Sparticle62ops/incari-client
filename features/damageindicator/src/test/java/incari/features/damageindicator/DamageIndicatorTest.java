package incari.features.damageindicator;

import static org.assertj.core.api.Assertions.assertThat;

import incari.framework.game.PlayerView;
import incari.framework.testing.TestGame;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.within;

class DamageIndicatorTest {

    private final DamageIndicator module = new DamageIndicator();
    private final TestGame game = new TestGame(module);

    @Test
    void drawsNothingWhileOff() {
        assertThat(game.drawHud().drawn).isEmpty();
    }

    @Test
    void drawsNothingWithoutAHit() {
        module.setEnabled(true);
        game.join().at(0, 64, 0).facing(0);
        game.tick();
        assertThat(game.drawHud().drawn).isEmpty();
    }

    @Test
    void pointsWhereTheHitCameFrom() {
        module.setEnabled(true);
        game.join().at(0, 64, 0).facing(0).hurt(10).hurtBy(new PlayerView.HurtSource(8, 64, 0));
        game.tick();
        assertThat(game.drawHud().drawn).anyMatch(line -> line.startsWith("shape ARROW 10 at") && line.contains("turned 90"));
    }

    @Test
    void turnsWithThePlayer() {
        module.setEnabled(true);
        game.join().at(0, 64, 0).facing(0).hurt(10).hurtBy(new PlayerView.HurtSource(0, 64, 8));
        game.tick();
        assertThat(game.drawHud().drawn).anyMatch(line -> line.contains("turned 180"));
    }

    @Test
    void hidesWhenTheGameNamesNoAttacker() {
        module.setEnabled(true);
        game.join().at(0, 64, 0).facing(0).hurt(10);
        game.tick();
        assertThat(game.drawHud().drawn).isEmpty();
    }

    @Test
    void showsInTheEditorWithoutAHit() {
        module.setEnabled(true);
        game.join().at(0, 64, 0).facing(0);
        game.tick();
        assertThat(game.drawHud(true).drawn).anyMatch(line -> line.startsWith("shape ARROW"));
    }

    @Test
    void fadesAndGoes() {
        module.setEnabled(true);
        game.join().at(0, 64, 0).facing(0).hurt(10).hurtBy(new PlayerView.HurtSource(0, 64, 8));
        game.tick();
        String first = game.drawHud().drawn.stream().filter(line -> line.startsWith("shape ARROW")).findFirst().orElseThrow();
        long firstColor = Long.parseLong(first.substring(first.indexOf('#') + 1), 16);
        game.millis += 1_000;
        String faded = game.drawHud().drawn.stream().filter(line -> line.startsWith("shape ARROW")).findFirst().orElseThrow();
        long secondColor = Long.parseLong(faded.substring(faded.indexOf('#') + 1), 16);
        assertThat(secondColor & 0xFFFFFF).isEqualTo(firstColor & 0xFFFFFF);
        assertThat((secondColor >>> 24) & 0xFF).isLessThan((firstColor >>> 24) & 0xFF);
        game.millis += 1_100;
        assertThat(game.drawHud().drawn).isEmpty();
    }

    @Test
    void countsANewHitWhenTheFlashRestarts() {
        module.setEnabled(true);
        incari.framework.testing.FakePlayer player = game.join().at(0, 64, 0).facing(0).hurt(10).hurtBy(new PlayerView.HurtSource(0, 64, 8));
        game.tick();
        player.hurt(0).hurtBy(null);
        game.tick();
        assertThat(game.drawHud().drawn).isEmpty();
        player.hurt(10).hurtBy(new PlayerView.HurtSource(0, 64, 8));
        game.tick();
        assertThat(game.drawHud().drawn).anyMatch(line -> line.startsWith("shape ARROW"));
    }

    @Test
    void forgetsTheWorld() {
        module.setEnabled(true);
        game.join().at(0, 64, 0).facing(0).hurt(10).hurtBy(new PlayerView.HurtSource(0, 64, 8));
        game.tick();
        game.leave();
        game.tick();
        assertThat(game.drawHud().drawn).isEmpty();
    }

    @Test
    void theBearings() {
        assertThat(DamageIndicator.bearingTo(
                new incari.framework.testing.FakePlayer().at(0, 64, 0).facing(0), new PlayerView.HurtSource(8, 64, 0)))
                .isEqualTo(90.0, within(0.01));
        assertThat(DamageIndicator.bearingTo(
                new incari.framework.testing.FakePlayer().at(0, 64, 0).facing(0), new PlayerView.HurtSource(0, 64, -8)))
                .isEqualTo(0.0, within(0.01));
        assertThat(DamageIndicator.turn(350, 0)).isEqualTo(-10, within(0.01));
    }
}
