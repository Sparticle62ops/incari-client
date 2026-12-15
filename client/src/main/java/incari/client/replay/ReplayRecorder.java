package incari.client.replay;

import com.mojang.authlib.GameProfile;
import com.mojang.datafixers.util.Pair;
import incari.features.replay.format.ReplayExtras;
import incari.features.replay.format.ReplayHeader;
import incari.features.replay.format.ReplayPhase;
import incari.features.replay.format.ReplayWriter;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.PacketListener;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.protocol.BundleDelimiterPacket;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.common.CommonPacketTypes;
import net.minecraft.network.protocol.configuration.ConfigurationPacketTypes;
import net.minecraft.network.protocol.cookie.CookiePacketTypes;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundRotateHeadPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.network.protocol.game.ClientboundSwingAnimationPacket;
import net.minecraft.network.protocol.game.CommonPlayerSpawnInfo;
import net.minecraft.network.protocol.game.GamePacketTypes;
import net.minecraft.network.protocol.login.ClientboundLoginFinishedPacket;
import net.minecraft.network.protocol.ping.PingPacketTypes;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.PositionPath;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One recording (ADR 0078): from the server's login reply (or the press of the record key, ADR
 * 0080) to the connection's end (or the next press), the packets the client decoded, into a
 * replay file. A recording is made to be watched from a camera of its
 * own, so as it's written:
 *
 * <ul>
 *   <li>the viewer joins as a spectator "camera" ({@link #CAMERA_ID}, a profile of its own), and
 *       the recording player is an ordinary player in the world, with their own entity id;
 *   <li>what only the player's own client heard about itself (health, inventory, screens, being
 *       moved, game mode) is left out, and so are the connection's upkeep and anything that would
 *       take the viewer elsewhere (transfers, resource packs, dialogs);
 *   <li>the player's own movement, look, held items and swings, which no server sends its own
 *       player, are added once a tick from the client's player ({@link #tick}).
 * </ul>
 *
 * Thread-safe: packets come on the network thread, the player's own on the game thread.
 */
final class ReplayRecorder {

    private static final Logger LOGGER = LoggerFactory.getLogger(ReplayRecorder.class);

    /** The viewer's entity id: no server hands out negative ones. */
    static final int CAMERA_ID = -1_978_400;

    /** The viewer's name in a replay. */
    static final String CAMERA_NAME = "Replay_Camera";

    /** Packets left out: about the player alone, upkeep, or taking the viewer elsewhere. */
    private static final Set<PacketType<?>> LEFT_OUT = Set.of(
            CommonPacketTypes.CLIENTBOUND_DISCONNECT,
            CommonPacketTypes.CLIENTBOUND_TRANSFER,
            CommonPacketTypes.CLIENTBOUND_KEEP_ALIVE,
            CommonPacketTypes.CLIENTBOUND_PING,
            CommonPacketTypes.CLIENTBOUND_RESOURCE_PACK_PUSH,
            CommonPacketTypes.CLIENTBOUND_RESOURCE_PACK_POP,
            CommonPacketTypes.CLIENTBOUND_SHOW_DIALOG,
            CommonPacketTypes.CLIENTBOUND_CLEAR_DIALOG,
            CommonPacketTypes.CLIENTBOUND_STORE_COOKIE,
            CookiePacketTypes.CLIENTBOUND_COOKIE_REQUEST,
            PingPacketTypes.CLIENTBOUND_PONG_RESPONSE,
            ConfigurationPacketTypes.CLIENTBOUND_CODE_OF_CONDUCT,
            GamePacketTypes.CLIENTBOUND_PLAYER_ABILITIES,
            GamePacketTypes.CLIENTBOUND_SET_HEALTH,
            GamePacketTypes.CLIENTBOUND_SET_EXPERIENCE,
            GamePacketTypes.CLIENTBOUND_SET_HELD_SLOT,
            GamePacketTypes.CLIENTBOUND_SET_CURSOR_ITEM,
            GamePacketTypes.CLIENTBOUND_SET_PLAYER_INVENTORY,
            GamePacketTypes.CLIENTBOUND_CONTAINER_CLOSE,
            GamePacketTypes.CLIENTBOUND_CONTAINER_SET_CONTENT,
            GamePacketTypes.CLIENTBOUND_CONTAINER_SET_DATA,
            GamePacketTypes.CLIENTBOUND_CONTAINER_SET_SLOT,
            GamePacketTypes.CLIENTBOUND_OPEN_SCREEN,
            GamePacketTypes.CLIENTBOUND_OPEN_BOOK,
            GamePacketTypes.CLIENTBOUND_OPEN_SIGN_EDITOR,
            GamePacketTypes.CLIENTBOUND_MOUNT_SCREEN_OPEN,
            GamePacketTypes.CLIENTBOUND_MERCHANT_OFFERS,
            GamePacketTypes.CLIENTBOUND_PLACE_GHOST_RECIPE,
            GamePacketTypes.CLIENTBOUND_RECIPE_BOOK_ADD,
            GamePacketTypes.CLIENTBOUND_RECIPE_BOOK_REMOVE,
            GamePacketTypes.CLIENTBOUND_RECIPE_BOOK_SETTINGS,
            GamePacketTypes.CLIENTBOUND_AWARD_STATS,
            GamePacketTypes.CLIENTBOUND_SELECT_ADVANCEMENTS_TAB,
            GamePacketTypes.CLIENTBOUND_COOLDOWN,
            GamePacketTypes.CLIENTBOUND_PLAYER_COMBAT_KILL,
            GamePacketTypes.CLIENTBOUND_SET_CAMERA,
            GamePacketTypes.CLIENTBOUND_PLAYER_LOOK_AT,
            GamePacketTypes.CLIENTBOUND_PLAYER_ROTATION,
            GamePacketTypes.CLIENTBOUND_BLOCK_CHANGED_ACK,
            GamePacketTypes.CLIENTBOUND_COMMAND_SUGGESTIONS,
            GamePacketTypes.CLIENTBOUND_CUSTOM_CHAT_COMPLETIONS,
            GamePacketTypes.CLIENTBOUND_TAG_QUERY,
            GamePacketTypes.CLIENTBOUND_TICKING_STATE,
            GamePacketTypes.CLIENTBOUND_TICKING_STEP);

    private static final EquipmentSlot[] SLOTS = EquipmentSlot.values();

    private final Channel channel;
    private final Path file;
    private final ReplayWriter writer;
    private final boolean singleplayer;
    private final long start = Util.getMillis();
    private final UUID cameraId = UUID.randomUUID();
    private boolean finished;

    /** The markers the player added while recording, written after the packets at the end. */
    private final ReplayExtras markers = new ReplayExtras();

    /** The play protocol as the connection last had it, to write the player's own packets in. */
    private volatile @Nullable ProtocolInfo<?> play;

    /** The recording player's entity id, from the server's login. -1 before. */
    private volatile int selfId = -1;

    /** Whether the player is still to be added to the world (after a login or respawn). */
    private volatile boolean spawnDue;

    /** Whether the server's next placing of the player is kept: where the camera starts. */
    private boolean placeCamera;

    /**
     * Whether a recording started part-way through waits for its split ({@link #holdFromHere}):
     * what's decoded until then is applied before {@link #snapshot}, so it's in the snapshot.
     */
    private boolean waiting;

    /**
     * While {@link #waiting}, the split put off to the end of a bundle ({@link #afterBundle}): run
     * at the bundle's closing delimiter. Null when not put off.
     */
    private @Nullable Runnable splitDue;

    /**
     * Packets the server sent while a recording started part-way through is still writing what
     * came before them ({@link #snapshot}): written after it, in order. Null when not holding.
     */
    private @Nullable List<Held> held;

    /** A packet held back: as {@link #received} was given it. */
    @SuppressWarnings("ArrayRecordComponent") // never compared: written out once, as is
    private record Held(ProtocolInfo<?> info, Packet<?> packet, byte[] bytes) {}

    // What the replay last said about the player: game thread.
    private double lastX = Double.NaN;
    private double lastY;
    private double lastZ;
    private float lastYaw;
    private float lastPitch;
    private boolean lastOnGround;
    private byte lastHead;
    private final @Nullable ItemStack[] lastEquipment = new ItemStack[SLOTS.length];

    private ReplayRecorder(Channel channel, Path file, ReplayWriter writer, boolean singleplayer) {
        this.channel = channel;
        this.file = file;
        this.writer = writer;
        this.singleplayer = singleplayer;
    }

    /** Starts recording to {@code file}; null (logged) if it can't be written. Network thread. */
    static @Nullable ReplayRecorder start(Channel channel, Path file, ReplayHeader header, boolean singleplayer) {
        try {
            java.nio.file.Files.createDirectories(file.getParent());
            // The browser's RandomAccessFile (TeaVM's) opens only a file that exists, even "rw".
            if (!java.nio.file.Files.exists(file)) {
                java.nio.file.Files.createFile(file);
            }
            ReplayWriter writer = ReplayWriter.create(new RandomAccessFile(file.toFile(), "rw"), header);
            LOGGER.info("Recording a replay to {}", file.getFileName());
            return new ReplayRecorder(channel, file, writer, singleplayer);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Couldn't start a replay at {}", file, e);
            return null;
        }
    }

    Channel channel() {
        return channel;
    }

    Path file() {
        return file;
    }

    boolean singleplayer() {
        return singleplayer;
    }

    /** How long it has run. */
    long millis() {
        return Util.getMillis() - start;
    }

    /** About how big its file is so far. */
    long bytes() {
        try {
            return writer.size();
        } catch (IOException e) {
            return 0;
        }
    }

    /**
     * A packet the client decoded: {@code length} bytes of {@code input} from {@code offset}, in
     * {@code info}'s protocol. Kept, changed or left out. Network thread.
     */
    synchronized void received(ProtocolInfo<?> info, Packet<?> packet, ByteBuf input, int offset, int length) {
        if (finished) {
            return;
        }
        if (waiting) {
            Runnable split = splitDue;
            if (split != null && packet instanceof BundleDelimiterPacket<?>) {
                splitDue = null;
                split.run();
            }
            return;
        }
        byte[] bytes = new byte[length];
        input.getBytes(offset, bytes);
        List<Held> holding = held;
        if (holding != null) {
            holding.add(new Held(info, packet, bytes));
            return;
        }
        process(info, packet, bytes);
    }

    /** A packet the server sent, kept, changed or left out. */
    private void process(ProtocolInfo<?> info, Packet<?> packet, byte[] bytes) {
        ConnectionProtocol protocol = info.id();
        ReplayPhase phase =
                switch (protocol) {
                    case LOGIN -> ReplayPhase.LOGIN;
                    case CONFIGURATION -> ReplayPhase.CONFIGURATION;
                    case PLAY -> ReplayPhase.PLAY;
                    default -> null;
                };
        if (phase == null) {
            return;
        }
        PacketType<?> type = packet.type();
        if (protocol == ConnectionProtocol.LOGIN) {
            // Only the server's yes: the replay joins as its camera.
            if (packet instanceof ClientboundLoginFinishedPacket finishedLogin) {
                write(
                        info,
                        phase,
                        new ClientboundLoginFinishedPacket(
                                new GameProfile(cameraId, CAMERA_NAME), finishedLogin.sessionId()));
            }
            return;
        }
        if (LEFT_OUT.contains(type)) {
            return;
        }
        if (protocol == ConnectionProtocol.PLAY) {
            play = info;
            if (packet instanceof ClientboundLoginPacket login) {
                selfId = login.playerId();
                spawnDue = true;
                placeCamera = true;
                write(info, phase, asCamera(login));
                write(info, phase, cameraInfo());
                return;
            }
            if (packet instanceof ClientboundRespawnPacket respawn) {
                spawnDue = true;
                placeCamera = true;
                write(
                        info,
                        phase,
                        new ClientboundRespawnPacket(
                                spectating(respawn.commonPlayerSpawnInfo()), respawn.dataToKeep()));
                return;
            }
            if (type.equals(GamePacketTypes.CLIENTBOUND_PLAYER_POSITION)) {
                // The first after a (re)spawn puts the camera where the player came in; the rest
                // would yank it about.
                if (!placeCamera) {
                    return;
                }
                placeCamera = false;
            }
            if (packet instanceof ClientboundGameEventPacket event) {
                ClientboundGameEventPacket.Type kind = event.getEvent();
                if (kind.equals(ClientboundGameEventPacket.CHANGE_GAME_MODE)
                        || kind.equals(ClientboundGameEventPacket.WIN_GAME)
                        || kind.equals(ClientboundGameEventPacket.DEMO_EVENT)) {
                    return;
                }
            }
        }
        writeRaw(phase, bytes);
    }

    /** Writes a packet as the server sent it. */
    private synchronized void writeRaw(ReplayPhase phase, byte[] bytes) {
        if (finished) {
            return;
        }
        try {
            writer.packet(millis(), phase, bytes, 0, bytes.length);
            writer.flushIfDue(Util.getMillis());
        } catch (IOException e) {
            fail(e);
        }
    }

    /**
     * Starts a recording part-way through a session (ADR 0080), first part, on the game thread:
     * the join as the server made it ({@code join}: its login reply, as the camera's, and its
     * configuration). Then it waits for {@link #holdFromHere}, leaving out what the server sends
     * meanwhile. Never with packets already written.
     */
    synchronized void beginFromJoin(ReplayJoin join) {
        ProtocolInfo<?> loginInfo = join.loginInfo();
        ClientboundLoginFinishedPacket finishedLogin = join.loginFinished();
        if (loginInfo == null || finishedLogin == null) {
            fail(new IOException("No join to record"));
            return;
        }
        waiting = true;
        write(
                loginInfo,
                ReplayPhase.LOGIN,
                new ClientboundLoginFinishedPacket(new GameProfile(cameraId, CAMERA_NAME), finishedLogin.sessionId()));
        for (ReplayJoin.Raw raw : join.configuration()) {
            if (!LEFT_OUT.contains(raw.type())) {
                writeRaw(ReplayPhase.CONFIGURATION, raw.bytes());
            }
        }
    }

    /**
     * The split ({@link #beginFromJoin}), on the connection's event loop between two packets: what
     * was decoded before it is left out, as the game applies it before {@link #snapshot} (queued
     * behind it); what's decoded from here is held back until the snapshot is written. False if
     * the recording isn't waiting for it (it ended).
     */
    synchronized boolean holdFromHere() {
        if (!waiting || finished) {
            return false;
        }
        waiting = false;
        held = new ArrayList<>();
        return true;
    }

    /**
     * Puts the split off to the end of the bundle the server has open: its first packets were
     * left out, and the game applies the bundle only once it's closed, after a snapshot taken now.
     * {@code split} runs at the closing delimiter, on the event loop. False if the recording isn't
     * waiting for its split (it ended).
     */
    synchronized boolean afterBundle(Runnable split) {
        if (!waiting || finished) {
            return false;
        }
        splitDue = split;
        return true;
    }

    /**
     * The third part ({@link #holdFromHere}): the play login, the world as the client has it now
     * ({@link ReplaySnapshot}), then what the server sent meanwhile. The player is added at the
     * next {@link #tick}, as after a login. Game thread.
     */
    void snapshot(Minecraft minecraft, ReplayJoin join) {
        ProtocolInfo<?> info = join.play();
        ClientboundLoginPacket login = join.login();
        LocalPlayer player = minecraft.player;
        ClientPacketListener connection = minecraft.getConnection();
        net.minecraft.client.multiplayer.ClientLevel level = minecraft.level;
        try {
            if (info == null || login == null || player == null || connection == null || level == null) {
                fail(new IOException("No world to record"));
                return;
            }
            play = info;
            selfId = player.getId();
            write(info, ReplayPhase.PLAY, asCamera(login));
            write(info, ReplayPhase.PLAY, cameraInfo());
            for (Packet<?> packet : ReplaySnapshot.world(minecraft, connection, level)) {
                write(info, ReplayPhase.PLAY, packet);
            }
            byte[] tabList = join.tabList();
            if (tabList != null) {
                writeRaw(ReplayPhase.PLAY, tabList);
            }
            byte[] time = join.time();
            if (time != null) {
                writeRaw(ReplayPhase.PLAY, time);
            }
            write(info, ReplayPhase.PLAY, ReplaySnapshot.place(player));
            for (Packet<?> packet : ReplaySnapshot.chunks(level, player, Math.max(join.chunkRadius(), 2))) {
                write(info, ReplayPhase.PLAY, packet);
            }
            for (Packet<?> packet : ReplaySnapshot.entities(level, player)) {
                write(info, ReplayPhase.PLAY, packet);
            }
            spawnDue = true;
        } catch (RuntimeException e) {
            LOGGER.warn("Couldn't record the world as it is", e);
            fail(new IOException("The world couldn't be recorded", e));
        } finally {
            release();
        }
    }

    /** Writes what was held back, and stops holding. */
    private synchronized void release() {
        List<Held> holding = held;
        held = null;
        if (holding == null || finished) {
            return;
        }
        for (Held packet : holding) {
            process(packet.info(), packet.packet(), packet.bytes());
        }
    }

    /**
     * The player swung {@code hand}: no server tells a player of their own swings. Game thread.
     */
    void swung(Entity player, InteractionHand hand, SwingAnimation animation) {
        ProtocolInfo<?> info = play;
        if (info != null && !spawnDue && player.getId() == selfId) {
            write(info, ReplayPhase.PLAY, new ClientboundSwingAnimationPacket(player, hand, animation));
        }
    }

    /** The player's own movement, look and held items, as the replay last had them. Game thread. */
    void tick(Minecraft minecraft) {
        ProtocolInfo<?> info = play;
        LocalPlayer player = minecraft.player;
        ClientPacketListener connection = minecraft.getConnection();
        if (info == null || player == null || connection == null || player.getId() != selfId) {
            return;
        }
        if (spawnDue) {
            // A player is added only once the tab list has them, as the server would.
            if (connection.getPlayerInfo(player.getUUID()) == null) {
                return;
            }
            spawnDue = false;
            spawn(info, player);
            return;
        }
        if (!player.isPassenger()) {
            Vec3 position = player.position();
            if (position.x != lastX
                    || position.y != lastY
                    || position.z != lastZ
                    || player.getYRot() != lastYaw
                    || player.getXRot() != lastPitch
                    || player.onGround() != lastOnGround) {
                remember(player);
                write(
                        info,
                        ReplayPhase.PLAY,
                        ClientboundEntityPositionSyncPacket.of(player, PositionPath.of(position)));
            }
        }
        byte head = Mth.packDegrees(player.getYHeadRot());
        if (head != lastHead) {
            lastHead = head;
            write(info, ReplayPhase.PLAY, new ClientboundRotateHeadPacket(player, head));
        }
        List<Pair<EquipmentSlot, ItemStack>> changed = equipmentChanges(player, false);
        if (!changed.isEmpty()) {
            write(info, ReplayPhase.PLAY, new ClientboundSetEquipmentPacket(selfId, changed));
        }
    }

    private void spawn(ProtocolInfo<?> info, LocalPlayer player) {
        remember(player);
        lastHead = Mth.packDegrees(player.getYHeadRot());
        write(
                info,
                ReplayPhase.PLAY,
                new ClientboundAddEntityPacket(
                        selfId,
                        player.getUUID(),
                        player.getX(),
                        player.getY(),
                        player.getZ(),
                        player.getXRot(),
                        player.getYRot(),
                        EntityTypes.PLAYER,
                        0,
                        Vec3.ZERO,
                        player.getYHeadRot()));
        // What others were sent with the player (skin layers, main arm, pose), which arrived for
        // this player before there was one to put it on.
        List<SynchedEntityData.DataValue<?>> data = player.getEntityData().getNonDefaultValues();
        if (data != null) {
            write(info, ReplayPhase.PLAY, new ClientboundSetEntityDataPacket(selfId, data));
        }
        java.util.Arrays.fill(lastEquipment, null);
        List<Pair<EquipmentSlot, ItemStack>> held = equipmentChanges(player, true);
        if (!held.isEmpty()) {
            write(info, ReplayPhase.PLAY, new ClientboundSetEquipmentPacket(selfId, held));
        }
        Entity vehicle = player.getVehicle();
        if (vehicle != null) {
            write(info, ReplayPhase.PLAY, new ClientboundSetPassengersPacket(vehicle));
        }
    }

    private void remember(LocalPlayer player) {
        lastX = player.getX();
        lastY = player.getY();
        lastZ = player.getZ();
        lastYaw = player.getYRot();
        lastPitch = player.getXRot();
        lastOnGround = player.onGround();
    }

    /** The slots whose items changed since last time; all that hold anything if {@code all}. */
    private List<Pair<EquipmentSlot, ItemStack>> equipmentChanges(LocalPlayer player, boolean all) {
        List<Pair<EquipmentSlot, ItemStack>> changed = List.of();
        for (int i = 0; i < SLOTS.length; i++) {
            EquipmentSlot slot = SLOTS[i];
            if (!player.hasItemInSlot(slot) && lastEquipment[i] == null && !all) {
                continue;
            }
            ItemStack now = player.getItemBySlot(slot);
            ItemStack before = lastEquipment[i];
            boolean same = before == null ? now.isEmpty() : ItemStack.matches(before, now);
            if (all ? now.isEmpty() : same) {
                continue;
            }
            if (changed.isEmpty()) {
                changed = new ArrayList<>();
            }
            ItemStack copy = now.copy();
            lastEquipment[i] = copy.isEmpty() ? null : copy;
            changed.add(Pair.of(slot, copy));
        }
        return changed;
    }

    /** The server's login, with the camera joining in the player's place, as a spectator. */
    private static ClientboundLoginPacket asCamera(ClientboundLoginPacket login) {
        return new ClientboundLoginPacket(
                CAMERA_ID,
                login.hardcore(),
                login.levels(),
                login.maxPlayers(),
                login.chunkRadius(),
                login.simulationDistance(),
                login.reducedDebugInfo(),
                false,
                login.doLimitedCrafting(),
                spectating(login.commonPlayerSpawnInfo()),
                login.onlineMode(),
                false);
    }

    private static CommonPlayerSpawnInfo spectating(CommonPlayerSpawnInfo info) {
        return new CommonPlayerSpawnInfo(
                info.dimensionType(),
                info.dimension(),
                info.seed(),
                GameType.SPECTATOR,
                Optional.empty(),
                info.isDebug(),
                info.isFlat(),
                Optional.empty(),
                info.portalCooldown(),
                info.seaLevel());
    }

    /**
     * The camera in the tab list, unlisted, as a spectator: a client player's game mode is its
     * tab list entry's, and a spectator flies through walls.
     */
    private ClientboundPlayerInfoUpdatePacket cameraInfo() {
        EnumSet<ClientboundPlayerInfoUpdatePacket.Action> actions = EnumSet.of(
                ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER,
                ClientboundPlayerInfoUpdatePacket.Action.UPDATE_GAME_MODE,
                ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LISTED);
        // The packet has no constructor for an entry of our own: written as the server would, read back.
        RegistryFriendlyByteBuf body = new RegistryFriendlyByteBuf(Unpooled.buffer(64), RegistryAccess.EMPTY);
        try {
            body.writeEnumSet(actions, ClientboundPlayerInfoUpdatePacket.Action.class);
            body.writeVarInt(1);
            body.writeUUID(cameraId);
            GameProfile camera = new GameProfile(cameraId, CAMERA_NAME);
            ByteBufCodecs.PLAYER_NAME.encode(body, camera.name());
            ByteBufCodecs.GAME_PROFILE_PROPERTIES.encode(body, camera.properties());
            GameType.STREAM_CODEC.encode(body, GameType.SPECTATOR);
            body.writeBoolean(false);
            return ClientboundPlayerInfoUpdatePacket.STREAM_CODEC.decode(body);
        } finally {
            body.release();
        }
    }

    /** Writes a packet of the recorder's own in {@code info}'s protocol. Any thread. */
    private synchronized void write(ProtocolInfo<?> info, ReplayPhase phase, Packet<?> packet) {
        if (finished) {
            return;
        }
        ByteBuf out = Unpooled.buffer(256);
        try {
            encode(info, packet, out);
            int length = out.readableBytes();
            byte[] bytes = new byte[length];
            out.readBytes(bytes);
            writer.packet(millis(), phase, bytes, 0, length);
        } catch (IOException e) {
            fail(e);
        } catch (RuntimeException e) {
            // One packet the codec refused (an item it can't write): the rest still record.
            LOGGER.warn("Couldn't record {}", packet.type(), e);
        } finally {
            out.release();
        }
    }

    @SuppressWarnings("unchecked")
    private static <T extends PacketListener> void encode(ProtocolInfo<T> info, Packet<?> packet, ByteBuf out) {
        info.codec().encode(out, (Packet<? super T>) packet);
    }

    /** Adds a marker where the recording is now; says where. Game thread. */
    synchronized long mark() {
        long at = millis();
        if (!finished) {
            markers.mark(new ReplayExtras.Marker(at, ""));
        }
        return at;
    }

    /** Ends the recording: the file gets its length, and its markers. Any thread. */
    synchronized void finish() {
        if (finished) {
            return;
        }
        finished = true;
        long length = millis();
        try {
            writer.finish(length);
            if (!markers.isEmpty()) {
                try (RandomAccessFile random = new RandomAccessFile(file.toFile(), "rw")) {
                    markers.write(random);
                }
            }
            LOGGER.info("Saved a replay of {} s to {}", length / 1000, file.getFileName());
        } catch (IOException e) {
            LOGGER.warn("Couldn't finish the replay {}", file, e);
        }
    }

    /** Whether it has ended. */
    synchronized boolean finished() {
        return finished;
    }

    private synchronized void fail(IOException e) {
        LOGGER.warn("Stopped recording a replay: couldn't write {}", file, e);
        finished = true;
        waiting = false;
        splitDue = null;
        held = null;
        writer.abandon();
    }
}
