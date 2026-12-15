package incari.client.replay;

import incari.client.ui.ControlList;
import incari.client.ui.ListScreen;
import incari.client.ui.Theme;
import incari.client.ui.Ui;
import incari.framework.lang.Lang;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import org.jspecify.annotations.Nullable;

/**
 * The players in the replay being watched, near enough to be loaded (ADR 0078), as the Replay
 * Mod's player overview: watch from one's eyes, or hide them (remembered in the replay's file).
 */
final class ReplayPlayersScreen extends ListScreen {

    private static final int BUTTON = 44;

    private final Replays replays;
    private long revision;
    private int ticks;
    private List<UUID> shown = List.of();

    ReplayPlayersScreen(Replays replays, @Nullable Screen parent) {
        super(Component.literal(Lang.tr("Players")), parent);
        this.replays = replays;
    }

    @Override
    protected Component caption() {
        return Component.literal(
                players().isEmpty()
                        ? Lang.tr("No players nearby in the replay.")
                        : Lang.tr("Watch from a player's eyes, or hide players. Hidden ones stay hidden next time."));
    }

    @Override
    protected long revision() {
        return revision;
    }

    private List<Player> players() {
        ClientLevel level = minecraft.level;
        if (level == null) {
            return List.of();
        }
        List<Player> players = new ArrayList<>();
        for (Player player : level.players()) {
            if (minecraft.player == null || player.getId() != minecraft.player.getId()) {
                players.add(player);
            }
        }
        players.sort(Comparator.comparing(p -> p.getGameProfile().name().toLowerCase(java.util.Locale.ROOT)));
        return players;
    }

    @Override
    protected List<ControlList.Row> rows(ControlList list) {
        List<ControlList.Row> rows = new ArrayList<>();
        List<UUID> ids = new ArrayList<>();
        for (Player player : players()) {
            UUID id = player.getUUID();
            ids.add(id);
            boolean hidden = replays.hidden(id);
            Button watch = Ui.button(Component.literal(Lang.tr("Watch")), BUTTON, () -> {
                minecraft.setCameraEntity(player);
                minecraft.gui.setScreen(null);
            });
            Button hide = Ui.button(Component.literal(hidden ? Lang.tr("Show") : Lang.tr("Hide")), BUTTON, () -> {
                replays.setHidden(id, !replays.hidden(id));
                revision++;
            });
            String name = player.getGameProfile().name();
            rows.add(list.row(
                    Component.literal(hidden ? Lang.format("%s (hidden)", name) : name)
                            .withColor(hidden ? Theme.MUTED : Theme.TEXT),
                    hidden ? Lang.tr("Hidden in this replay.") : "",
                    List.of(watch, hide),
                    () -> {}));
        }
        shown = ids;
        return rows;
    }

    @Override
    protected void footer(LinearLayout footer) {
        int width = (Theme.FOOTER_BUTTON_WIDTH * 2 + Theme.GAP) / 3;
        footer.addChild(Ui.button(Component.literal(Lang.tr("Hide All")), width, () -> {
            replays.setAllHidden(players().stream().map(Player::getUUID).toList(), true);
            revision++;
        }));
        footer.addChild(Ui.button(Component.literal(Lang.tr("Show All")), width, () -> {
            replays.setAllHidden(List.of(), false);
            revision++;
        }));
        footer.addChild(Ui.button(CommonComponents.GUI_DONE, width, this::onClose));
    }

    @Override
    public void tick() {
        super.tick();
        if (!replays.watching()) {
            onClose();
            return;
        }
        // Players come and go as the replay plays.
        if (ticks++ % 20 == 19
                && !players().stream().map(Player::getUUID).toList().equals(shown)) {
            revision++;
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
