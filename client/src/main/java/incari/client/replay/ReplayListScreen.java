package incari.client.replay;

import incari.client.modules.TextEntryScreen;
import incari.client.platform.ClientPlatform;
import incari.client.ui.ControlList;
import incari.client.ui.ListScreen;
import incari.client.ui.Theme;
import incari.client.ui.Ui;
import incari.features.replay.ReplayTimes;
import incari.features.replay.format.ReplayExtras;
import incari.features.replay.format.ReplayHeader;
import incari.framework.lang.Lang;
import incari.platform.api.PlatformShell;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/**
 * The saved replays (ADR 0078), newest first: watch one, download it, or delete it. Watching
 * leaves a replay being watched, but not a world: the player leaves that first.
 */
public final class ReplayListScreen extends ListScreen {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ROOT);
    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ROOT);
    private static final int BUTTON = 40;

    private long revision;
    private List<ReplayFiles.Saved> saved = List.of();
    private String problem = "";
    private int ticks;

    public ReplayListScreen(@Nullable Screen parent) {
        super(Component.literal(Lang.tr("Replays")), parent);
    }

    @Override
    protected void init() {
        saved = ReplayFiles.list(minecraft);
        super.init();
    }

    @Override
    protected Component caption() {
        if (!problem.isEmpty()) {
            return Component.literal(problem).withColor(Theme.WARNING);
        }
        if (inWorld()) {
            return Component.literal(Lang.tr("Leave the world to watch a replay."));
        }
        if (saved.isEmpty()) {
            return Component.literal(Lang.tr("No replays yet. With Replay on, each world you join is recorded."));
        }
        return Component.literal(Lang.tr("Watch from any angle: fly around, click a player to see what they saw."));
    }

    @Override
    protected long revision() {
        return revision;
    }

    @Override
    protected List<ControlList.Row> rows(ControlList list) {
        List<ControlList.Row> rows = new ArrayList<>();
        PlatformShell shell = ClientPlatform.get().shell();
        boolean inWorld = inWorld();
        int protocol = SharedConstants.getProtocolVersion();
        for (ReplayFiles.Saved replay : saved) {
            ReplayHeader header = replay.header();
            String given = replay.extras().name();
            String name = !given.isEmpty()
                    ? given
                    : header != null
                            ? header.title() + ", "
                                    + SHORT.format(Instant.ofEpochMilli(header.startedAt())
                                            .atZone(ZoneId.systemDefault()))
                            : ReplayFiles.title(replay.file());
            Button watch = Ui.button(Component.literal(Lang.tr("Watch")), BUTTON, () -> watch(replay));
            String why = "";
            if (header == null) {
                why = replay.problem();
            } else if (header.protocol() != protocol) {
                why = Lang.format("Recorded in %s: plays only there.", header.gameVersion());
            } else if (inWorld) {
                why = Lang.tr("Leave the world first.");
            }
            watch.active = why.isEmpty();
            if (!why.isEmpty()) {
                watch.setTooltip(Tooltip.create(Component.literal(why)));
            }
            Button download = Ui.button(
                    Component.literal(Lang.tr("Save")),
                    BUTTON,
                    () -> shell.openPath(replay.file().toAbsolutePath().toString()));
            download.setTooltip(
                    Tooltip.create(Component.literal(Lang.tr("Downloads the replay file, to keep or share."))));
            Button rename = Ui.button(Component.literal(Lang.tr("Rename")), BUTTON, () -> rename(replay, given));
            Button delete = Ui.button(Component.literal(Lang.tr("Delete")), BUTTON, () -> confirmDelete(replay, name));
            rows.add(list.row(
                    Component.literal(name), describe(replay), List.of(watch, download, rename, delete), () -> {}));
        }
        return rows;
    }

    private static String describe(ReplayFiles.Saved replay) {
        ReplayHeader header = replay.header();
        String size = String.format(Locale.ROOT, "%.1f MB", replay.size() / (1024.0 * 1024.0));
        if (header == null) {
            return replay.problem() + ". " + size;
        }
        String when = WHEN.format(Instant.ofEpochMilli(header.startedAt()).atZone(ZoneId.systemDefault()));
        String length = header.finished() ? ReplayTimes.format(header.lengthMillis()) : Lang.tr("unfinished");
        ReplayExtras extras = replay.extras();
        String more = "";
        if (!extras.markers().isEmpty()) {
            more += " "
                    + (extras.markers().size() == 1
                            ? Lang.tr("1 marker.")
                            : Lang.format("%s markers.", extras.markers().size()));
        }
        if (!extras.path().places().isEmpty()) {
            more += " "
                    + Lang.format(
                            "A camera path of %s keyframes.",
                            extras.path().places().size());
        }
        String about = Lang.format("%s, %s, %s. %s in %s.", when, length, size, header.player(), header.gameVersion());
        // A replay given its own name says the world's too.
        return (extras.name().isEmpty() ? "" : header.title() + ", ") + about + more;
    }

    private void rename(ReplayFiles.Saved replay, String given) {
        minecraft.gui.setScreen(new TextEntryScreen(
                this,
                Lang.tr("Rename the replay"),
                Lang.tr("A name to find it by. Empty: its world or server's."),
                given,
                name -> {
                    try {
                        ReplayFiles.rename(replay.file(), name);
                    } catch (IOException e) {
                        problem = Lang.format("Couldn't rename it: %s", String.valueOf(e.getMessage()));
                    }
                    saved = ReplayFiles.list(minecraft);
                    revision++;
                }));
    }

    private boolean inWorld() {
        return minecraft.level != null && !Replays.INSTANCE.watching();
    }

    private void watch(ReplayFiles.Saved replay) {
        String failed = Replays.INSTANCE.watch(minecraft, replay.file());
        if (failed != null) {
            problem = failed;
            minecraft.gui.setScreen(this);
            revision++;
        }
    }

    private void confirmDelete(ReplayFiles.Saved replay, String name) {
        minecraft.gui.setScreen(new ConfirmScreen(
                yes -> {
                    if (yes) {
                        try {
                            Files.deleteIfExists(replay.file());
                        } catch (IOException e) {
                            problem = Lang.format("Couldn't delete it: %s", String.valueOf(e.getMessage()));
                        }
                        revision++;
                    }
                    minecraft.gui.setScreen(this);
                },
                Component.literal(Lang.format("Delete %s?", name)),
                Component.literal(Lang.tr("This can't be undone."))));
    }

    @Override
    protected void footer(LinearLayout footer) {
        PlatformShell shell = ClientPlatform.get().shell();
        Component label = Component.literal(shell.showsFolders() ? Lang.tr("Open Folder") : Lang.tr("Add Replays"));
        footer.addChild(Ui.button(label, Theme.FOOTER_BUTTON_WIDTH, () -> {
            try {
                Files.createDirectories(ReplayFiles.folder(minecraft));
            } catch (IOException e) {
                problem = Lang.format("Couldn't make the replays folder: %s", String.valueOf(e.getMessage()));
                revision++;
                return;
            }
            shell.openPath(ReplayFiles.folder(minecraft).toAbsolutePath().toString());
        }));
        footer.addChild(Ui.button(CommonComponents.GUI_DONE, Theme.FOOTER_BUTTON_WIDTH, this::onClose));
    }

    @Override
    public void tick() {
        super.tick();
        // Files added from outside (the browser's import) show up.
        if (minecraft.level == null && (minecraft.gui.screen() == this) && ticks++ % 40 == 39) {
            List<ReplayFiles.Saved> now = ReplayFiles.list(minecraft);
            if (now.size() != saved.size()) {
                saved = now;
                revision++;
            }
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
