package incari.features.nofog;

import static org.assertj.core.api.Assertions.assertThat;

import incari.framework.testing.TestGame;
import org.junit.jupiter.api.Test;

class NoFogTest {

    private final NoFog module = new NoFog();
    private final TestGame game = new TestGame(module);

    @Test
    void liftsTheFogWhileOnAndGivesTheGamesBack() {
        assertThat(game.noFog).isFalse();
        module.setEnabled(true);
        assertThat(game.noFog).isTrue();
        module.setEnabled(false);
        assertThat(game.noFog).isFalse();
    }
}
