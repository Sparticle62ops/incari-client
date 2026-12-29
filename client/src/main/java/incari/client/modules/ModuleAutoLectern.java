package incari.client.modules;

import incari.client.modules.IncariModules;
import incari.framework.ModuleSystem;
import incari.framework.event.Trades;
import incari.framework.game.LecternJob;
import incari.framework.game.TargetBlock;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.MerchantScreen;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Auto Lectern's cycle, driven by the game's own actions: break the lectern, place it back from
 * the player's main hand, wait for the villager beside it to re-employ, open its trades and hand
 * them to the module as {@link Trades}. Every packet the cycle sends is one the game sends for a
 * player doing the same things by hand.
 */
public final class ModuleAutoLectern {

    /** The cycle's steps. */
    private enum State {
        /** Breaking the lectern. */ DIG,
        /** Placing the lectern back from the main hand. */ PLACE,
        /** Letting the villager re-employ. */ WAIT,
        /** Finding the villager and opening its trades. */ VILLAGER,
        /** Waiting for the trade screen, then reading it. */ SCREEN,
    }

    private static volatile @Nullable LecternJob job;
    private static @Nullable State state;
    private static @Nullable BlockPos pos;
    private static int timer;
    private static int tries;
    private static int reading;
    private static boolean digging;

    private ModuleAutoLectern() {}

    /** Holds the cycle for {@code next}, or stops it for null. */
    static void hold(@Nullable LecternJob next) {
        if (next == null) {
            halt();
            return;
        }
        job = next;
        pos = new BlockPos(next.x(), next.y(), next.z());
        state = State.DIG;
        timer = 0;
        tries = 0;
        digging = false;
    }

    /** The block under the player's crosshair, or null with nothing in reach. */
    static @Nullable TargetBlock targetBlock() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.hitResult instanceof BlockHitResult hit && minecraft.level != null) {
            BlockPos at = hit.getBlockPos();
            boolean lectern = minecraft.level.getBlockState(at).is(Blocks.LECTERN);
            return new TargetBlock(at.getX(), at.getY(), at.getZ(), lectern);
        }
        return null;
    }

    /** Hook ({@code IncariTicks.tick}, game thread): the cycle's step for this tick. */
    public static void tick(Minecraft minecraft) {
        LecternJob current = job;
        State step = state;
        BlockPos at = pos;
        if (current == null || step == null || at == null) {
            return;
        }
        LocalPlayer player = minecraft.player;
        MultiPlayerGameMode mode = minecraft.gameMode;
        if (player == null || minecraft.level == null || mode == null) {
            halt();
            return;
        }
        switch (step) {
            case DIG -> {
                if (minecraft.level.getBlockState(at).isAir()) {
                    digging = false;
                    state = State.PLACE;
                    timer = 0;
                } else if (timer > 600) {
                    stop(minecraft, "The lectern wouldn't break.");
                } else if (!digging) {
                    mode.startDestroyBlock(at, Direction.UP);
                    digging = true;
                    timer++;
                } else {
                    mode.continueDestroyBlock(at, Direction.UP);
                    timer++;
                }
            }
            case PLACE -> {
                if (!player.getMainHandItem().is(Items.LECTERN)) {
                    stop(minecraft, "Hold a lectern in your main hand: the cycle places it back each round.");
                } else if (timer > 100) {
                    stop(minecraft, "The lectern wouldn't place.");
                } else if (timer == 0) {
                    mode.useItemOn(
                            player,
                            InteractionHand.MAIN_HAND,
                            new BlockHitResult(
                                    new Vec3(at.getX() + 0.5, at.getY(), at.getZ() + 0.5),
                                    Direction.UP,
                                    at.below(),
                                    false));
                    timer++;
                } else if (minecraft.level.getBlockState(at).is(Blocks.LECTERN)) {
                    state = State.WAIT;
                    timer = 0;
                } else {
                    timer++;
                }
            }
            case WAIT -> {
                if (timer >= current.waitTicks()) {
                    state = State.VILLAGER;
                    timer = 0;
                } else {
                    timer++;
                }
            }
            case VILLAGER -> {
                Villager villager = nearest(minecraft, at);
                if (villager == null) {
                    if (++tries > 100) {
                        stop(minecraft, "No villager near the lectern.");
                    }
                } else {
                    reading = villager.getId();
                    mode.interact(player, villager, new EntityHitResult(villager), InteractionHand.MAIN_HAND);
                    state = State.SCREEN;
                    timer = 0;
                }
            }
            case SCREEN -> {
                if (minecraft.gui.screen() instanceof MerchantScreen screen) {
                    read(minecraft, screen);
                } else if (++timer > 100) {
                    if (++tries > 3) {
                        stop(minecraft, "The trades wouldn't open.");
                    } else {
                        state = State.VILLAGER;
                        timer = 0;
                    }
                }
            }
        }
    }

    /** Reads the screen's offers, closes it and hands them to the modules. */
    private static void read(Minecraft minecraft, MerchantScreen screen) {
        MerchantOffers offers = screen.getMenu().getOffers();
        List<Trades.TradeOffer> list = new ArrayList<>();
        for (MerchantOffer offer : offers) {
            ItemStack sell = offer.getResult();
            int price = offer.getBaseCostA().getCount();
            String label = sell.getHoverName().getString();
            String id = "";
            int level = 0;
            ItemEnchantments enchants = sell.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
            if (!enchants.keySet().isEmpty()) {
                for (Holder<Enchantment> enchant : enchants.keySet()) {
                    level = enchants.getLevel(enchant);
                    id = enchant.unwrapKey().map(k -> k.identifier().toString()).orElse("");
                    label = Enchantment.getFullname(enchant, level).getString();
                }
            }
            list.add(new Trades.TradeOffer(label, id, price, level));
        }
        state = State.WAIT;
        timer = 0;
        LocalPlayer player = minecraft.player;
        if (player != null) {
            player.closeContainer();
        }
        ModuleSystem system = IncariModules.current();
        if (system != null) {
            system.events().fireTrades(new Trades(reading, list));
        }
    }

    /** The villager alive nearest the lectern, or null with none. */
    private static @Nullable Villager nearest(Minecraft minecraft, BlockPos at) {
        if (minecraft.level == null) {
            return null;
        }
        List<Villager> villagers =
                minecraft.level.getEntitiesOfClass(Villager.class, new AABB(at).inflate(8), Villager::isAlive);
        Villager best = null;
        double bestDistance = Double.MAX_VALUE;
        Vec3 center = Vec3.atCenterOf(at);
        for (Villager villager : villagers) {
            double distance = villager.distanceToSqr(center);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = villager;
            }
        }
        return best;
    }

    /** Stops the cycle and says why. */
    private static void stop(Minecraft minecraft, String reason) {
        halt();
        LocalPlayer messenger = minecraft.player;
        if (messenger != null) {
            messenger.sendSystemMessage(Component.literal("[Auto Lectern] " + reason));
        }
    }

    /** Stops the cycle quietly: the dig's hand off the block, the trade screen closed. */
    private static void halt() {
        job = null;
        state = null;
        Minecraft minecraft = Minecraft.getInstance();
        MultiPlayerGameMode mode = minecraft.gameMode;
        if (digging && mode != null) {
            mode.stopDestroyBlock();
        }
        digging = false;
        LocalPlayer player = minecraft.player;
        if (player != null && minecraft.gui.screen() instanceof MerchantScreen) {
            player.closeContainer();
        }
    }
}
