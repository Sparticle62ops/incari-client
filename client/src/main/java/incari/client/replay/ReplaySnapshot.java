package incari.client.replay;

import com.mojang.authlib.GameProfile;
import com.mojang.datafixers.util.Pair;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundChangeDifficultyPacket;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundInitializeBorderPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheCenterPacket;
import net.minecraft.network.protocol.game.ClientboundSetDefaultSpawnPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSetDisplayObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.ClientboundSetObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket;
import net.minecraft.network.protocol.game.ClientboundSetScorePacket;
import net.minecraft.network.protocol.game.ClientboundUpdateAttributesPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The world as the client has it now, as the packets a server would send a player joining it
 * (ADR 0080): what a recording started part-way through a session begins with, after the join's
 * own login and configuration. Read from the client's level, never from a server: the players in
 * the tab list, teams and scores, the border, spawn and weather, every chunk loaded with its light,
 * and every entity with its data, equipment, attributes, effects and riders.
 *
 * <p>Not rebuilt (the client keeps no copy it can be read back from): boss bars and map pictures
 * until the server sends them again, and the leashes between entities. Game thread; built once, at
 * the press of the record key, so it may take a moment on a slow machine.
 */
final class ReplaySnapshot {

    private static final Logger LOGGER = LoggerFactory.getLogger(ReplaySnapshot.class);

    /** How far past the server's view distance the client may still hold chunks. */
    private static final int CHUNK_MARGIN = 3;

    private static final EquipmentSlot[] SLOTS = EquipmentSlot.values();

    private ReplaySnapshot() {}

    /**
     * Everything before the camera is placed: the players, teams, scores, level settings and
     * weather. {@code selfInfo} is left out: the recorder adds the player as an entity later.
     */
    static List<Packet<?>> world(Minecraft minecraft, ClientPacketListener connection, ClientLevel level) {
        List<Packet<?>> packets = new ArrayList<>();
        packets.add(new ClientboundChangeDifficultyPacket(
                level.getDifficulty(), level.getLevelData().isDifficultyLocked()));
        Packet<?> players = playerInfo(connection, level);
        if (players != null) {
            packets.add(players);
        }
        scoreboard(level.getScoreboard(), packets);
        packets.add(new ClientboundInitializeBorderPacket(level.getWorldBorder()));
        packets.add(new ClientboundSetDefaultSpawnPositionPacket(level.getRespawnData()));
        float rain = level.getRainLevel(1);
        if (rain > 0) {
            packets.add(new ClientboundGameEventPacket(ClientboundGameEventPacket.START_RAINING, 0));
            packets.add(new ClientboundGameEventPacket(ClientboundGameEventPacket.RAIN_LEVEL_CHANGE, rain));
            packets.add(new ClientboundGameEventPacket(
                    ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE, level.getThunderLevel(1) / rain));
        }
        return packets;
    }

    /** The camera's place: where the player is. */
    static Packet<?> place(LocalPlayer player) {
        return ClientboundPlayerPositionPacket.of(0, PositionMoveRotation.of(player), java.util.Set.of());
    }

    /**
     * The chunks the client holds around {@code player} (out to the server's view distance and
     * the margin the client keeps), nearest first, then the signal that they're all in.
     */
    static List<Packet<?>> chunks(ClientLevel level, LocalPlayer player, int serverRadius) {
        List<Packet<?>> packets = new ArrayList<>();
        ChunkPos center = player.chunkPosition();
        packets.add(new ClientboundSetChunkCacheCenterPacket(center.x(), center.z()));
        int radius = Math.max(2, serverRadius) + CHUNK_MARGIN;
        for (int ring = 0; ring <= radius; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) {
                        continue;
                    }
                    LevelChunk chunk =
                            level.getChunkSource().getChunk(center.x() + dx, center.z() + dz, ChunkStatus.FULL, false);
                    if (chunk == null || chunk.isEmpty()) {
                        continue;
                    }
                    try {
                        packets.add(
                                new ClientboundLevelChunkWithLightPacket(chunk, level.getLightEngine(), null, null));
                    } catch (RuntimeException e) {
                        // A chunk that won't write (a block entity the client can't save) is left
                        // out: the rest of the world still records.
                        LOGGER.warn("Couldn't record the chunk {}", chunk.getPos(), e);
                    }
                }
            }
        }
        packets.add(new ClientboundGameEventPacket(ClientboundGameEventPacket.LEVEL_CHUNKS_LOAD_START, 0));
        return packets;
    }

    /** Every entity but {@code self}, as a server spawns them for a player coming in, then who rides what. */
    @SuppressWarnings("ReferenceEquality") // the player's own entity, not an equal one
    static List<Packet<?>> entities(ClientLevel level, Entity self) {
        List<Packet<?>> packets = new ArrayList<>();
        List<Entity> vehicles = new ArrayList<>();
        for (Entity entity : level.entitiesForRendering()) {
            if (entity == self || entity.isRemoved()) {
                continue;
            }
            try {
                spawn(entity, packets);
            } catch (RuntimeException e) {
                // Kinds a server never sends (markers, a dragon's parts) refuse: left out.
                LOGGER.debug("Couldn't record the entity {}", entity, e);
                continue;
            }
            if (entity.isVehicle()) {
                vehicles.add(entity);
            }
        }
        for (Entity vehicle : vehicles) {
            packets.add(new ClientboundSetPassengersPacket(vehicle));
        }
        return packets;
    }

    private static void spawn(Entity entity, List<Packet<?>> packets) {
        // The entity's own spawn packet carries what each kind needs (a falling block's state, a
        // frame's facing, a projectile's owner). It reads its position and look from a server's
        // tracking entry, which reads them from the entity: one made here, never ticked.
        Packet<?> add = entity.getAddEntityPacket(tracking(entity));
        if (!(add instanceof ClientboundAddEntityPacket)) {
            return;
        }
        packets.add(add);
        List<SynchedEntityData.DataValue<?>> data = entity.getEntityData().getNonDefaultValues();
        if (data != null) {
            packets.add(new ClientboundSetEntityDataPacket(entity.getId(), data));
        }
        if (entity instanceof LivingEntity living) {
            List<Pair<EquipmentSlot, ItemStack>> held = new ArrayList<>();
            for (EquipmentSlot slot : SLOTS) {
                ItemStack item = living.getItemBySlot(slot);
                if (!item.isEmpty()) {
                    held.add(Pair.of(slot, item.copy()));
                }
            }
            if (!held.isEmpty()) {
                packets.add(new ClientboundSetEquipmentPacket(entity.getId(), held));
            }
            Collection<net.minecraft.world.entity.ai.attributes.AttributeInstance> attributes =
                    living.getAttributes().getSyncableAttributes();
            if (!attributes.isEmpty()) {
                packets.add(new ClientboundUpdateAttributesPacket(entity.getId(), attributes));
            }
            for (MobEffectInstance effect : living.getActiveEffects()) {
                packets.add(new ClientboundUpdateMobEffectPacket(entity.getId(), effect, false));
            }
        }
    }

    /**
     * A server's tracking entry for {@code entity}, with no server: its constructor keeps the level
     * and update interval without reading them, and the spawn packet reads neither.
     */
    @SuppressWarnings("NullAway") // no level and no interval: never read, see above
    private static ServerEntity tracking(Entity entity) {
        return new ServerEntity(null, entity, null, false, NO_ONE);
    }

    /** Tracking entries made here send nothing: they're read once, for the spawn packet. */
    private static final ServerEntity.Synchronizer NO_ONE = new ServerEntity.Synchronizer() {
        @Override
        public void sendToTrackingPlayers(
                Packet<? super net.minecraft.network.protocol.game.ClientGamePacketListener> packet) {}

        @Override
        public void sendToTrackingPlayersAndSelf(
                Packet<? super net.minecraft.network.protocol.game.ClientGamePacketListener> packet) {}

        @Override
        public void sendToTrackingPlayersFiltered(
                Packet<? super net.minecraft.network.protocol.game.ClientGamePacketListener> packet,
                java.util.function.Predicate<net.minecraft.server.level.ServerPlayer> predicate) {}
    };

    /**
     * Everyone in the tab list, as a server adds them on joining: name and skin, game mode, whether
     * they're listed, latency, display name, order and hat. Written as the server would and read
     * back: the packet has no constructor for entries that aren't a server's players.
     */
    private static @Nullable Packet<?> playerInfo(ClientPacketListener connection, ClientLevel level) {
        Collection<PlayerInfo> everyone = connection.getOnlinePlayers();
        if (everyone.isEmpty()) {
            return null;
        }
        Collection<PlayerInfo> listed = connection.getListedOnlinePlayers();
        EnumSet<ClientboundPlayerInfoUpdatePacket.Action> actions = EnumSet.of(
                ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER,
                ClientboundPlayerInfoUpdatePacket.Action.UPDATE_GAME_MODE,
                ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LISTED,
                ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LATENCY,
                ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME,
                ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LIST_ORDER,
                ClientboundPlayerInfoUpdatePacket.Action.UPDATE_HAT);
        RegistryFriendlyByteBuf body = new RegistryFriendlyByteBuf(Unpooled.buffer(256), level.registryAccess());
        try {
            body.writeEnumSet(actions, ClientboundPlayerInfoUpdatePacket.Action.class);
            body.writeVarInt(everyone.size());
            for (PlayerInfo info : everyone) {
                GameProfile profile = info.getProfile();
                // In the order the actions are written: the enum's.
                body.writeUUID(profile.id());
                ByteBufCodecs.PLAYER_NAME.encode(body, profile.name());
                ByteBufCodecs.GAME_PROFILE_PROPERTIES.encode(body, profile.properties());
                GameType.STREAM_CODEC.encode(body, info.getGameMode());
                body.writeBoolean(listed.contains(info));
                body.writeVarInt(info.getLatency());
                RegistryFriendlyByteBuf.writeNullable(
                        body, info.getTabListDisplayName(), ComponentSerialization.TRUSTED_STREAM_CODEC);
                body.writeVarInt(info.getTabListOrder());
                body.writeBoolean(info.showHat());
            }
            return ClientboundPlayerInfoUpdatePacket.STREAM_CODEC.decode(body);
        } finally {
            body.release();
        }
    }

    /** The teams, then the objectives with where they show and their scores. */
    private static void scoreboard(Scoreboard scoreboard, List<Packet<?>> packets) {
        for (PlayerTeam team : scoreboard.getPlayerTeams()) {
            packets.add(ClientboundSetPlayerTeamPacket.createAddOrModifyPacket(team, true));
        }
        for (Objective objective : scoreboard.getObjectives()) {
            packets.add(new ClientboundSetObjectivePacket(objective, ClientboundSetObjectivePacket.METHOD_ADD));
            for (PlayerScoreEntry score : scoreboard.listPlayerScores(objective)) {
                packets.add(new ClientboundSetScorePacket(
                        score.owner(),
                        objective.getName(),
                        score.value(),
                        Optional.ofNullable(score.display()),
                        Optional.ofNullable(score.numberFormatOverride())));
            }
        }
        for (DisplaySlot slot : DisplaySlot.values()) {
            Objective shown = scoreboard.getDisplayObjective(slot);
            if (shown != null) {
                packets.add(new ClientboundSetDisplayObjectivePacket(slot, shown));
            }
        }
    }
}
