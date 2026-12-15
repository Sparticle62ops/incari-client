package incari.client.replay;

import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.protocol.BundleDelimiterPacket;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheRadiusPacket;
import net.minecraft.network.protocol.game.ClientboundSetSimulationDistancePacket;
import net.minecraft.network.protocol.game.CommonPlayerSpawnInfo;
import net.minecraft.network.protocol.game.GamePacketTypes;
import net.minecraft.network.protocol.login.ClientboundLoginFinishedPacket;
import org.jspecify.annotations.Nullable;

/**
 * What a recording started part-way through a session needs from its join (ADR 0080), which the
 * client keeps nowhere it can be read back: the server's login reply, the configuration it sent
 * (registries, tags, features: a replay can't be read without them), its play login, and the few
 * settings that come only then, and the latest time and tab list header. Kept for the connection
 * in use, recording or not: the configuration's bytes (a few hundred KB) while connected, the rest
 * a field each.
 *
 * <p>Network thread writes ({@link #seen}), the game thread reads once, when recording starts.
 */
final class ReplayJoin {

    /** A packet kept as the server sent it: its kind (to leave out what a replay leaves out) and bytes. */
    @SuppressWarnings("ArrayRecordComponent") // never compared: written out once, as is
    record Raw(PacketType<?> type, byte[] bytes) {}

    private final Channel channel;
    private @Nullable ProtocolInfo<?> loginInfo;
    private @Nullable ClientboundLoginFinishedPacket loginFinished;
    private final List<Raw> configuration = new ArrayList<>();
    private boolean configuring;
    private @Nullable ProtocolInfo<?> play;
    private @Nullable ClientboundLoginPacket login;
    private @Nullable CommonPlayerSpawnInfo spawn;
    private int chunkRadius = -1;
    private int simulationDistance = -1;
    private byte @Nullable [] tabList;
    private byte @Nullable [] time;

    /** Whether the server has opened a bundle it hasn't closed yet: the game applies it whole, once closed. */
    private boolean inBundle;

    ReplayJoin(Channel channel) {
        this.channel = channel;
    }

    Channel channel() {
        return channel;
    }

    /** Whether a bundle is open: the packets decoded since its start are applied only once it's closed. Network thread. */
    synchronized boolean inBundle() {
        return inBundle;
    }

    /**
     * A packet the client decoded on this connection: kept if a recording needs it. Network
     * thread; hot path while playing, so play packets are only looked at, never copied, but for
     * the time and the tab list's header and footer.
     */
    synchronized void seen(ProtocolInfo<?> info, Packet<?> packet, ByteBuf input, int offset, int length) {
        ConnectionProtocol protocol = info.id();
        if (protocol == ConnectionProtocol.PLAY) {
            configuring = false;
            play = info;
            if (packet instanceof ClientboundLoginPacket joined) {
                login = joined;
                spawn = joined.commonPlayerSpawnInfo();
                chunkRadius = joined.chunkRadius();
                simulationDistance = joined.simulationDistance();
            } else if (packet instanceof BundleDelimiterPacket<?>) {
                inBundle = !inBundle;
            } else if (packet instanceof ClientboundRespawnPacket respawn) {
                spawn = respawn.commonPlayerSpawnInfo();
            } else if (packet instanceof ClientboundSetChunkCacheRadiusPacket radius) {
                chunkRadius = radius.getRadius();
            } else if (packet instanceof ClientboundSetSimulationDistancePacket distance) {
                simulationDistance = distance.simulationDistance();
            } else if (packet.type().equals(GamePacketTypes.CLIENTBOUND_SET_TIME)) {
                // About once a second: the day's time and the clocks, which the client keeps
                // nowhere they can be written back from.
                time = copy(input, offset, length);
            } else if (packet.type().equals(GamePacketTypes.CLIENTBOUND_TAB_LIST)) {
                tabList = copy(input, offset, length);
            }
        } else if (protocol == ConnectionProtocol.CONFIGURATION) {
            inBundle = false;
            if (!configuring) {
                // A new configuration (a proxy moving the player on) replaces the last one whole.
                configuring = true;
                configuration.clear();
            }
            configuration.add(new Raw(packet.type(), copy(input, offset, length)));
        } else if (protocol == ConnectionProtocol.LOGIN && packet instanceof ClientboundLoginFinishedPacket finished) {
            loginInfo = info;
            loginFinished = finished;
        }
    }

    /** Whether it has all a recording needs: the session is in play, with its join seen whole. */
    synchronized boolean complete() {
        return loginFinished != null && loginInfo != null && !configuration.isEmpty() && login != null && play != null;
    }

    synchronized @Nullable ProtocolInfo<?> loginInfo() {
        return loginInfo;
    }

    synchronized @Nullable ClientboundLoginFinishedPacket loginFinished() {
        return loginFinished;
    }

    /** The last configuration, in order. */
    synchronized List<Raw> configuration() {
        return List.copyOf(configuration);
    }

    synchronized @Nullable ProtocolInfo<?> play() {
        return play;
    }

    /** The play login, in the dimension the player is in now. */
    synchronized @Nullable ClientboundLoginPacket login() {
        ClientboundLoginPacket joined = login;
        CommonPlayerSpawnInfo now = spawn;
        if (joined == null || now == null) {
            return joined;
        }
        return new ClientboundLoginPacket(
                joined.playerId(),
                joined.hardcore(),
                joined.levels(),
                joined.maxPlayers(),
                chunkRadius >= 0 ? chunkRadius : joined.chunkRadius(),
                simulationDistance >= 0 ? simulationDistance : joined.simulationDistance(),
                joined.reducedDebugInfo(),
                joined.showDeathScreen(),
                joined.doLimitedCrafting(),
                now,
                joined.onlineMode(),
                joined.enforcesSecureChat());
    }

    /** The server's view distance, in chunks; -1 before its login. */
    synchronized int chunkRadius() {
        return chunkRadius;
    }

    /** The tab list's header and footer as last sent, or null if none was. */
    synchronized byte @Nullable [] tabList() {
        return tabList;
    }

    /** The time as last sent, or null if it wasn't. */
    synchronized byte @Nullable [] time() {
        return time;
    }

    private static byte[] copy(ByteBuf input, int offset, int length) {
        byte[] bytes = new byte[length];
        input.getBytes(offset, bytes);
        return bytes;
    }
}
