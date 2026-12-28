package incari.features.xray;

import incari.framework.Category;
import incari.framework.Module;
import incari.framework.game.Xray;
import incari.framework.setting.BooleanSetting;
import incari.framework.setting.Setting;

/**
 * X-Ray: the world drawn see-through to what the player names. The picked blocks stay drawn and
 * everything else goes unmeshed, so ores, lava and chests show through stone. What's hidden is
 * still there, to mine and collide with. The choice is handed to the game once per change, not
 * per tick: the mesher checks it as it meshes.
 */
public final class XrayModule extends Module {

    final BooleanSetting ores = settings()
            .bool("ores", "Ores", true)
            .describedAs("Vanilla's ores show through: coal, copper, iron, gold, redstone, lapis, diamond, emerald and ancient debris.");
    final BooleanSetting lava =
            settings().bool("lava", "Lava", false).describedAs("Lava shows through, so caves can't surprise you.");
    final BooleanSetting chests = settings()
            .bool("chests", "Chests and barrels", false)
            .describedAs("Chests, trapped and ender chests, barrels and shulker boxes show through.");
    final BooleanSetting spawners =
            settings().bool("spawners", "Spawners", false).describedAs("Monster spawners show through.");

    /** X-Ray, off until the player turns it on. */
    public XrayModule() {
        super("xray", "X-Ray", "The world see-through to what you name: ores, lava, chests.", Category.VISUAL);
        for (Setting<?> setting : settings()) {
            setting.onChange(this::changed);
        }
    }

    private void changed() {
        if (isEnabled()) {
            system().game().overrideXray(choice());
        }
    }

    @Override
    protected void onEnable() {
        system().game().overrideXray(choice());
    }

    @Override
    protected void onDisable() {
        system().game().overrideXray(null);
    }

    /** What the settings say, as the game takes it. */
    Xray choice() {
        return new Xray(ores.get(), lava.get(), chests.get(), spawners.get());
    }
}
