package incari.features.xray;

import static org.assertj.core.api.Assertions.assertThat;

import incari.framework.game.Xray;
import org.junit.jupiter.api.Test;

class XrayTest {

    private final XrayModule module = new XrayModule();

    @Test
    void defaultsShowOresOnly() {
        assertThat(module.choice()).isEqualTo(new Xray(true, false, false, false));
        assertThat(module.choice().anything()).isTrue();
    }

    @Test
    void nothingPickedMeansNoFilter() {
        assertThat(new Xray(false, false, false, false).anything()).isFalse();
        assertThat(new Xray(true, false, false, false).anything()).isTrue();
        assertThat(new Xray(false, true, true, true).anything()).isTrue();
    }
}
