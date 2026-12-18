package incari.features.profileswitcher;

import static org.assertj.core.api.Assertions.assertThat;

import incari.framework.setting.Key;
import incari.framework.testing.TestGame;
import org.junit.jupiter.api.Test;

class ProfileQuickSwitchTest {

    private static final Key KEY = Key.keyboard(87);

    private final ProfileQuickSwitch module = new ProfileQuickSwitch();
    private final TestGame game = new TestGame(module);

    @Test
    void staysPutWithoutOtherProfiles() {
        game.module().setEnabled(true);
        ((incari.framework.setting.KeySetting) module.settings().get("next-profile")).set(KEY);
        game.press(KEY);
        game.tick();
        assertThat(game.system().activeProfile()).isEqualTo("Default");
        assertThat(game.messages).anyMatch(line -> line.startsWith("Profile: There's only one profile."));
    }

    @Test
    void movesToTheNextProfile() {
        game.module().setEnabled(true);
        ((incari.framework.setting.KeySetting) module.settings().get("next-profile")).set(KEY);
        game.system().createProfile("PvP");
        game.system().switchProfile("Default");
        game.press(KEY);
        game.tick();
        assertThat(game.system().activeProfile()).isEqualTo("PvP");
        assertThat(game.messages).anyMatch(line -> line.equals("Profile: PvP is on"));
    }

    @Test
    void wrapsToTheFirstProfile() {
        game.module().setEnabled(true);
        ((incari.framework.setting.KeySetting) module.settings().get("next-profile")).set(KEY);
        game.system().createProfile("PvP");
        game.system().switchProfile("Default");
        game.press(KEY);
        game.tick();
        game.press(KEY);
        game.tick();
        assertThat(game.system().activeProfile()).isEqualTo("Default");
    }

    @Test
    void movesBack() {
        game.module().setEnabled(true);
        ((incari.framework.setting.KeySetting) module.settings().get("previous-profile")).set(KEY);
        game.system().createProfile("PvP");
        game.system().switchProfile("Default");
        game.press(KEY);
        game.tick();
        assertThat(game.system().activeProfile()).isEqualTo("PvP");
    }

    @Test
    void doesNothingWhileOff() {
        ((incari.framework.setting.KeySetting) module.settings().get("next-profile")).set(KEY);
        game.system().createProfile("PvP");
        game.system().switchProfile("Default");
        game.press(KEY);
        game.tick();
        assertThat(game.system().activeProfile()).isEqualTo("Default");
    }
}
