package incari.features.motionblur;

import static org.assertj.core.api.Assertions.assertThat;

import incari.framework.testing.TestGame;
import org.junit.jupiter.api.Test;

class MotionBlurModuleTest {

    private final MotionBlurModule module = new MotionBlurModule();
    private final TestGame game = new TestGame(module);

    @Test
    void blursWhileOnAndGivesTheGamesPictureBack() {
        assertThat(game.motionBlur).isZero();
        module.setEnabled(true);
        assertThat(game.motionBlur).isEqualTo(0.5F);

        module.strength.set(80);
        game.tick();
        assertThat(game.motionBlur).isEqualTo(0.8F);

        module.setEnabled(false);
        assertThat(game.motionBlur).isZero();
    }
}
