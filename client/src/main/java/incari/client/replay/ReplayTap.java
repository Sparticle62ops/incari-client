package incari.client.replay;

import incari.client.singleplayer.ChannelLink;
import incari.client.singleplayer.WorkerWorlds;
import incari.features.replay.format.ReplayHeader;
import incari.framework.lang.Lang;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.local.LocalAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.login.ClientboundLoginFinishedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.component.SwingAnimation;
import org.jspecify.annotations.Nullable;

/**
 * Recording (ADR 0078, ADR 0080): which worlds the Replay module wants recorded as they're joined,
 * and the recording under way. One hook in the game's packet decoder ({@link #decoded}) hands it
 * every packet the client decodes. A recording starts at the server's login reply on a connection
 * of a kind recorded on joining, or at the record key ({@link #start(Minecraft)}) from the world as
 * it is; it ends at the key again or when the connection closes. The connection in use keeps what
 * a recording started part-way needs from its join ({@link ReplayJoin}).
 */
public final class ReplayTap {

    private static final SystemToast.SystemToastId SAVED = new SystemToast.SystemToastId();
    private static final SystemToast.SystemToastId NOT_RECORDING = new SystemToast.SystemToastId();
    private static final SystemToast.SystemToastId DELETED = new SystemToast.SystemToastId();
    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss", Locale.ROOT);

    private static volatile boolean servers;
    private static volatile boolean singleplayer;
    private static volatile @Nullable ReplayRecorder recorder;
    private static volatile @Nullable ReplayJoin join;

    /** How many megabytes replays may take; 0 for no limit. */
    private static volatile int limit;

    private ReplayTap() {}

    /**
     * Which worlds joined from now start recording on their own (the module's settings). A
     * recording under way goes on. Game thread.
     */
    static void record(boolean servers, boolean singleplayer) {
        ReplayTap.servers = servers;
        ReplayTap.singleplayer = singleplayer;
    }

    /** How much room replays may take, in megabytes; 0 for no limit. Applied as a recording ends. */
    static void limit(int megabytes) {
        limit = Math.max(0, megabytes);
    }

    /**
     * The record key: records the world the player is in from now, or says why it can't. Game
     * thread, from a tick.
     */
    static void start(Minecraft minecraft) {
        if (recording() != null) {
            return;
        }
        if (Replays.INSTANCE.watching()) {
            refuse(minecraft, Lang.tr("You're watching a replay"), Lang.tr("Leave it to record."));
            return;
        }
        ReplayJoin current = join;
        ClientPacketListener listener = minecraft.getConnection();
        if (listener == null || minecraft.player == null || minecraft.level == null) {
            refuse(minecraft, Lang.tr("Not in a world"), Lang.tr("Join a world to record it."));
            return;
        }
        if (current == null || !current.channel().isOpen() || !current.complete()) {
            refuse(minecraft, Lang.tr("Can't record this world yet"), Lang.tr("Leave and join it again."));
            return;
        }
        Channel channel = current.channel();
        ReplayRecorder started = open(minecraft, channel);
        if (started == null) {
            refuse(minecraft, Lang.tr("Couldn't start recording"), Lang.tr("The replay file can't be written."));
            return;
        }
        started.beginFromJoin(current);
        if (started.finished()) {
            refuse(minecraft, Lang.tr("Couldn't start recording"), Lang.tr("The world couldn't be recorded."));
            return;
        }
        recorder = started;
        channel.closeFuture().addListener(future -> end(started));
        // Packets decoded but not yet applied (queued for the game's thread) must land in the
        // snapshot or the recording, not between them: the split is made on the connection's
        // event loop, between two packets, and the snapshot is queued behind those before it.
        channel.eventLoop().execute(() -> split(minecraft, started, current, listener));
    }

    /**
     * The split ({@link ReplayRecorder#holdFromHere}), on the connection's event loop, where the
     * packets are decoded and queued for the game's thread: every packet before it is queued, none
     * after it, so the snapshot queued here comes after exactly those it leaves out. Put off to
     * the end of a bundle the server has open, which the game applies only once it's closed.
     */
    private static void split(
            Minecraft minecraft, ReplayRecorder started, ReplayJoin join, ClientPacketListener listener) {
        if (join.inBundle()) {
            started.afterBundle(
                    () -> started.channel().eventLoop().execute(() -> split(minecraft, started, join, listener)));
            return;
        }
        if (!started.holdFromHere()) {
            return;
        }
        try {
            minecraft
                    .packetProcessor()
                    .scheduleIfPossible(listener, new Snapshot(() -> snapshot(minecraft, started, join)));
        } catch (RejectedExecutionException e) {
            // The game is stopping.
            end(started);
        }
    }

    /** The world as it is into the recording, behind the packets queued before the split. Game thread. */
    private static void snapshot(Minecraft minecraft, ReplayRecorder started, ReplayJoin join) {
        if (started.finished()) {
            return;
        }
        started.snapshot(minecraft, join);
        if (started.finished()) {
            end(started);
            refuse(minecraft, Lang.tr("Couldn't start recording"), Lang.tr("The world couldn't be recorded."));
        }
    }

    /**
     * Not a packet: the snapshot, put in the game's queue of packets to apply so it runs after the
     * packets queued before it and before those after. Never sent or written.
     */
    private record Snapshot(Runnable task) implements Packet<ClientGamePacketListener> {

        private static final PacketType<Snapshot> TYPE =
                new PacketType<>(PacketFlow.CLIENTBOUND, Identifier.fromNamespaceAndPath("incari", "replay_snapshot"));

        @Override
        public PacketType<Snapshot> type() {
            return TYPE;
        }

        @Override
        public void handle(ClientGamePacketListener listener) {
            task.run();
        }
    }

    /** The record key again: ends the recording under way and saves it. Game thread. */
    static void stop() {
        ReplayRecorder current = recorder;
        if (current != null) {
            end(current);
        }
    }

    /** The recording under way, or null. */
    static @Nullable ReplayRecorder recording() {
        ReplayRecorder current = recorder;
        return current != null && !current.finished() ? current : null;
    }

    /**
     * Hook ({@code PacketDecoder.decode}, after a packet is decoded): {@code length} bytes just read
     * from {@code input} made {@code packet}. Network thread; a length check when not recording.
     */
    @SuppressWarnings("ReferenceEquality") // the recording's own channel, not an equal one
    public static void decoded(
            ChannelHandlerContext ctx, ProtocolInfo<?> info, Packet<?> packet, ByteBuf input, int length) {
        if (info.flow() != PacketFlow.CLIENTBOUND) {
            return;
        }
        Channel channel = ctx.channel();
        remember(channel, info, packet, input, length);
        ReplayRecorder current = recorder;
        if (current != null && current.channel() == channel) {
            current.received(info, packet, input, input.readerIndex() - length, length);
            return;
        }
        if (packet instanceof ClientboundLoginFinishedPacket && (servers || singleplayer)) {
            ReplayRecorder started = startOnJoin(channel);
            if (started != null) {
                started.received(info, packet, input, input.readerIndex() - length, length);
            }
        }
    }

    /**
     * Keeps what a recording started part-way through needs from the connection's join: from its
     * login reply on, the connection in use only (a replay being watched isn't one).
     */
    @SuppressWarnings("ReferenceEquality") // the connection's own channel, not an equal one
    private static void remember(Channel channel, ProtocolInfo<?> info, Packet<?> packet, ByteBuf input, int length) {
        ReplayJoin current = join;
        if (current == null || current.channel() != channel) {
            if (!(packet instanceof ClientboundLoginFinishedPacket)
                    || channel.remoteAddress() instanceof ReplayLink.Address) {
                return;
            }
            ReplayJoin started = new ReplayJoin(channel);
            join = started;
            channel.closeFuture().addListener(future -> {
                if (join == started) {
                    join = null;
                }
            });
            current = started;
        }
        current.seen(info, packet, input, input.readerIndex() - length, length);
    }

    /**
     * Hook ({@code LivingEntity.swing}, when a swing starts): the client's own player's swings are
     * recorded, as no server sends them back. Game thread.
     */
    public static void swung(LivingEntity entity, InteractionHand hand, SwingAnimation animation) {
        ReplayRecorder current = recorder;
        if (current != null && entity.level().isClientSide()) {
            current.swung(entity, hand, animation);
        }
    }

    /** Once a client tick: the player's own movement into the recording. */
    static void tick(Minecraft minecraft) {
        ReplayRecorder current = recorder;
        if (current == null) {
            return;
        }
        if (current.finished() || !current.channel().isOpen()) {
            end(current);
            return;
        }
        current.tick(minecraft);
    }

    /** A recording of a world as it's joined, if its kind is recorded on joining. Network thread. */
    private static @Nullable ReplayRecorder startOnJoin(Channel channel) {
        SocketAddress address = channel.remoteAddress();
        if (address instanceof ReplayLink.Address) {
            // A replay being watched isn't recorded again.
            return null;
        }
        if (!(local(address) ? singleplayer : servers)) {
            return null;
        }
        ReplayRecorder previous = recorder;
        if (previous != null) {
            end(previous);
        }
        ReplayRecorder started = open(Minecraft.getInstance(), channel);
        if (started == null) {
            return null;
        }
        recorder = started;
        channel.closeFuture().addListener(future -> end(started));
        return started;
    }

    private static boolean local(SocketAddress address) {
        return address instanceof ChannelLink.Address || address instanceof LocalAddress;
    }

    /** A new replay file for the world on {@code channel}, its header written; null if it can't be. */
    private static @Nullable ReplayRecorder open(Minecraft minecraft, Channel channel) {
        SocketAddress address = channel.remoteAddress();
        boolean local = local(address);
        ServerData server = minecraft.getCurrentServer();
        String title = server != null ? server.name : local ? worldName(minecraft) : String.valueOf(address);
        ReplayHeader header = new ReplayHeader(
                SharedConstants.getProtocolVersion(),
                0,
                System.currentTimeMillis(),
                title,
                SharedConstants.getCurrentVersion().name(),
                minecraft.getUser().getName());
        Path file = ReplayFiles.folder(minecraft)
                .resolve(FILE_TIME.format(LocalDateTime.now(ZoneId.systemDefault())) + " " + ReplayFiles.safeName(title)
                        + ReplayFiles.EXTENSION);
        return ReplayRecorder.start(channel, file, header, local);
    }

    /** The singleplayer world's name: its folder's, in a worker or on the game's own server. */
    private static String worldName(Minecraft minecraft) {
        String folder = WorkerWorlds.worldFolder();
        if (folder != null) {
            return folder;
        }
        IntegratedServer server = minecraft.getSingleplayerServer();
        return server != null ? server.getWorldData().getLevelName() : "Singleplayer";
    }

    private static void end(ReplayRecorder ending) {
        if (recorder == ending) {
            recorder = null;
        }
        if (ending.finished()) {
            return;
        }
        ending.finish();
        Path file = ending.file();
        String name = ReplayFiles.title(file);
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> {
            SystemToast.addOrUpdate(
                    minecraft.gui.toastManager(),
                    SAVED,
                    Component.literal(Lang.tr("Replay saved")),
                    Component.literal(name));
            ReplayFiles.release(file);
            prune(minecraft, file);
        });
    }

    /**
     * Keeps replays under the storage limit, never deleting {@code keep} or the recording under
     * way (one begun on a new join before this ran); says if it deleted any. Game thread.
     */
    private static void prune(Minecraft minecraft, Path keep) {
        int megabytes = limit;
        if (megabytes <= 0) {
            return;
        }
        ReplayRecorder current = recorder;
        Set<Path> kept = current != null && !current.file().equals(keep) ? Set.of(keep, current.file()) : Set.of(keep);
        int deleted = ReplayFiles.prune(minecraft, (long) megabytes << 20, kept);
        if (deleted > 0) {
            SystemToast.addOrUpdate(
                    minecraft.gui.toastManager(),
                    DELETED,
                    Component.literal(Lang.tr("Old replays deleted")),
                    Component.literal(Lang.format("%s deleted to stay under %s MB", deleted, megabytes)));
        }
    }

    private static void refuse(Minecraft minecraft, String title, String detail) {
        SystemToast.addOrUpdate(
                minecraft.gui.toastManager(), NOT_RECORDING, Component.literal(title), Component.literal(detail));
    }
}
