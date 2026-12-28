package incari.client.modules;

import incari.client.render.mesher.Meshing;
import incari.framework.game.Xray;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The X-Ray module's choice, held for the terrain mesher: which blocks stay meshed while the rest
 * goes unmeshed, so the world shows through to them. The block set is built here, where the game's
 * block registry lives, from the framework's toggle-only choice.
 */
final class ModuleXray {

    private ModuleXray() {}

    /** Holds the choice for the mesher, or clears it for null. */
    static void hold(@Nullable Xray xray) {
        if (xray == null || !xray.anything()) {
            Meshing.xray(null);
            remesh();
            return;
        }
        Set<Block> visible = new HashSet<>();
        if (xray.ores()) {
            Block[] ores = {
                    Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE,
                    Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE,
                    Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE,
                    Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE, Blocks.NETHER_GOLD_ORE,
                    Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE,
                    Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE,
                    Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE,
                    Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE,
                    Blocks.NETHER_QUARTZ_ORE, Blocks.ANCIENT_DEBRIS};
            for (Block ore : ores) {
                visible.add(ore);
            }
        }
        if (xray.lava()) {
            visible.add(Blocks.LAVA);
        }
        if (xray.chests()) {
            Block[] chests = {
                    Blocks.CHEST, Blocks.TRAPPED_CHEST, Blocks.ENDER_CHEST, Blocks.BARREL,
                    Blocks.SHULKER_BOX, Blocks.WHITE_SHULKER_BOX, Blocks.ORANGE_SHULKER_BOX,
                    Blocks.MAGENTA_SHULKER_BOX, Blocks.LIGHT_BLUE_SHULKER_BOX, Blocks.YELLOW_SHULKER_BOX,
                    Blocks.LIME_SHULKER_BOX, Blocks.PINK_SHULKER_BOX, Blocks.GRAY_SHULKER_BOX,
                    Blocks.LIGHT_GRAY_SHULKER_BOX, Blocks.CYAN_SHULKER_BOX, Blocks.PURPLE_SHULKER_BOX,
                    Blocks.BLUE_SHULKER_BOX, Blocks.BROWN_SHULKER_BOX, Blocks.GREEN_SHULKER_BOX,
                    Blocks.RED_SHULKER_BOX, Blocks.BLACK_SHULKER_BOX};
            for (Block chest : chests) {
                visible.add(chest);
            }
        }
        if (xray.spawners()) {
            visible.add(Blocks.SPAWNER);
        }
        Meshing.xray(state -> visible.contains(state.getBlock()));
        remesh();
    }

    /** Already-meshed sections keep what they meshed until they compile again: mesh them all. */
    private static void remesh() {
        try {
            Minecraft minecraft = Minecraft.getInstance();
            Object levelRenderer = minecraft.levelRenderer;
            for (String name : new String[] {"setAllSectionsDirty", "setSectionsDirty", "remeshAll"}) {
                try {
                    levelRenderer.getClass().getMethod(name).invoke(levelRenderer);
                    return;
                } catch (NoSuchMethodException ignored) {
                    // the next candidate
                }
            }
        } catch (RuntimeException e) {
            // no world yet, or no trigger: sections mesh with the filter as they compile
        }
    }
}
