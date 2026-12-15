package incari.features.profileswitcher;

import incari.framework.Category;
import incari.framework.Module;
import incari.framework.lang.Lang;
import incari.framework.setting.Key;
import incari.framework.setting.KeySetting;
import java.util.List;

/**
 * Profile Quick-Switch: keybinds that move between the module profiles without opening the menu.
 * The next key goes one profile down the list, wrapping at the ends; the previous key goes back.
 * Both are unbound until the player binds them, and the module is off until they turn it on, like
 * every module's keys.
 */
public final class ProfileQuickSwitch extends Module {

    final KeySetting nextKey = settings()
            .key("next-profile", "Next profile", Key.NONE)
            .describedAs("Switches to the next profile in the list.")
            .onPress(() -> move(1));
    final KeySetting previousKey = settings()
            .key("previous-profile", "Previous profile", Key.NONE)
            .describedAs("Switches to the profile before this one in the list.")
            .onPress(() -> move(-1));

    /** Profile Quick-Switch, off until the player turns it on. */
    public ProfileQuickSwitch() {
        super("profileswitcher", "Profile Quick-Switch", "Switches profiles with a key.", Category.UTILITY);
    }

    /** Moves {@code step} profiles along the list, wrapping at the ends, and says which is on. */
    void move(int step) {
        List<String> names = system().profiles();
        if (names.size() < 2) {
            system().game().showMessage(Lang.tr("Profile"), Lang.tr("There's only one profile."));
            return;
        }
        int at = names.indexOf(system().activeProfile());
        String to = names.get(Math.floorMod(at + step, names.size()));
        if (system().switchProfile(to)) {
            system().game().showMessage(Lang.tr("Profile"), Lang.format("%s is on", to));
        }
    }
}
