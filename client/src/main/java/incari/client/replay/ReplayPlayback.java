package incari.client.replay;

import incari.client.net.PlatformEventLoopGroupHolder;
import incari.client.net.PlatformSocketChannel;
import incari.features.replay.ReplayClock;
import incari.features.replay.format.BoundedInputStream;
import incari.features.replay.format.ReplayException;
import incari.features.replay.format.ReplayExtras;
import incari.features.replay.format.ReplayPhase;
import incari.features.replay.format.ReplayReader;
import incari.framework.lang.Lang;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelPipeline;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.LevelLoadTracker;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.login.ServerboundHelloPacket;
import net.minecraft.util.Util;
import net.minecraft.world.TickRateManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.phys.EntityHitResult;
import org.jspecify.annotations.Nullable;

/**
 * A replay being watched (ADR 0078). The game joins it as it joins a server, through a connection
 * of its own ({@link ReplayLink}); once a tick the packets that are due ({@link ReplayClock}) are
 * read from the file and handed over. The world's ticking follows the clock: frozen while paused,
 * slowed below 1x. Left-clicking an entity watches from its eyes; sneaking comes back out.
 * Game thread.
 */
final class ReplayPlayback {

    /** What a tick hands over while catching up to a jump, at most: the game takes it in pieces. */
    private static final int CATCH_UP_BYTES = 2 * 1024 * 1024;

    /** The longest a jump back's world loading holds the time, in milliseconds. */
    private static final long MOST_HOLD = 3_000;

    /** At most this much real time counts as passing in one tick, so a stall doesn't skip ahead. */
    private static final long LONGEST_TICK = 250;

    private final Path file;
    private final ReplayClock clock;
    private final ReplayReader reader;
    private final ReplayLink link;
    private final Connection connection;
    private boolean holding;
    private boolean ranOut;
    private boolean broken;
    private long lastMillis = Util.getMillis();

    /** Whether this is a jump back's replay, caught up to a moment: held there while the world loads. */
    private boolean jumpedBack;

    /** Held no later than this. */
    private long holdUntil;

    /** Where the camera goes once a jump back has caught up: where it was. */
    private double @Nullable [] cameraBack;

    /** The flying speed the player chose; scaled while slowed, so the camera keeps its pace. */
    private float baseFlySpeed = -1;

    private float setFlySpeed = -1;
    private float setScale = 1;

    /** The camera last stepped back from the recording player, so it's done once each. */
    private @Nullable LocalPlayer placed;

    private ReplayPlayback(Path file, ReplayClock clock, ReplayReader reader, ReplayLink link, Connection connection) {
        this.file = file;
        this.clock = clock;
        this.reader = reader;
        this.link = link;
        this.connection = connection;
    }

    /**
     * Joins the replay in {@code file}, leaving any world (or replay) the player is in.
     *
     * @param from where to start: 0, or a jump back's target, caught up to fast
     * @param camera where to put the camera once there, or null
     * @throws ReplayException if the file can't be played here, with why
     */
    static ReplayPlayback open(Minecraft minecraft, Path file, ReplayClock clock, long from, double @Nullable [] camera)
            throws IOException {
        long bodyEnd;
        try (RandomAccessFile random = new RandomAccessFile(file.toFile(), "r")) {
            bodyEnd = ReplayExtras.bodyEnd(random);
        }
        // Its packets only: never its trailer (markers, path), even in a file cut off mid-way.
        ReplayReader reader = new ReplayReader(
                new BufferedInputStream(new BoundedInputStream(Files.newInputStream(file), bodyEnd), 64 * 1024));
        int protocol = SharedConstants.getProtocolVersion();
        if (reader.header().protocol() != protocol) {
            String made = reader.header().gameVersion();
            reader.close();
            // Shown to the player as why the replay didn't open.
            throw new ReplayException(Lang.format(
                    "Recorded in %s: plays only there, not in %s",
                    made, SharedConstants.getCurrentVersion().name()));
        }
        if (minecraft.level != null || minecraft.getConnection() != null) {
            minecraft.disconnectWithProgressScreen(false);
        }
        LevelLoadTracker tracker = new LevelLoadTracker(0L);
        minecraft.gui.setScreen(new LevelLoadingScreen(tracker, LevelLoadingScreen.Reason.OTHER));
        ReplayLink link = new ReplayLink();
        Connection connection = new Connection(PacketFlow.CLIENTBOUND);
        new Bootstrap()
                .group(PlatformEventLoopGroupHolder.INSTANCE.eventLoopGroup())
                .channelFactory(PlatformSocketChannel::new)
                .handler(new ChannelInitializer<Channel>() {
                    @Override
                    protected void initChannel(Channel channel) {
                        ChannelPipeline pipeline = channel.pipeline();
                        Connection.configureSerialization(pipeline, PacketFlow.CLIENTBOUND, false, null);
                        connection.configurePacketHandler(pipeline);
                    }
                })
                .connect(link.address())
                .syncUninterruptibly();
        connection.initiateServerboundPlayConnection(
                "replay",
                0,
                new ClientHandshakePacketListenerImpl(
                        connection, minecraft, null, null, false, null, status -> {}, tracker, null));
        // Its answer is the recording's first packet: the server's login reply.
        connection.send(new ServerboundHelloPacket(
                minecraft.getUser().getName(), minecraft.getUser().getProfileId()));
        if (from > 0) {
            clock.restartAt(from);
        } else {
            clock.start(reader.header().lengthMillis());
        }
        clock.knowLength(reader.header().lengthMillis());
        ReplayPlayback playback = new ReplayPlayback(file, clock, reader, link, connection);
        playback.cameraBack = camera;
        playback.jumpedBack = from > 0;
        playback.holdUntil = Util.getMillis() + MOST_HOLD;
        return playback;
    }

    Path file() {
        return file;
    }

    ReplayClock clock() {
        return clock;
    }

    /** Whether the game has left it (the pause menu's Disconnect, or a failure). */
    boolean left() {
        return link.closed() || (!connection.isConnected() && !connection.isConnecting());
    }

    /**
     * Once a client tick: time moves on, the packets due go to the game, and the world and the
     * camera follow.
     *
     * @throws IOException if the file can't be read on
     */
    void tick(Minecraft minecraft) throws IOException {
        long now = Util.getMillis();
        long elapsed = Math.min(LONGEST_TICK, now - lastMillis);
        lastMillis = now;
        if (minecraft.level == null && connection.isConnected()) {
            // As the game does for a join's connection until there's a world to tick it with.
            connection.tick();
        }
        // Keys the Replay module uses that the game would act on too: L (advancements), P (players).
        while (minecraft.options.keyAdvancements.consumeClick()) {
            // Swallowed: rolls the camera here.
        }
        while (minecraft.options.keySocialInteractions.consumeClick()) {
            // Swallowed: plays and pauses here.
        }
        // The pause menu pauses the replay too. So does loading the world after a jump back (its
        // packets up to the moment jumped to are all in), so that moment is there to see; not
        // for long, in case the world waits on packets after it.
        boolean loading = minecraft.gui.screen() instanceof LevelLoadingScreen
                && jumpedBack
                && minecraft.level != null
                && !clock.seeking()
                && now < holdUntil;
        boolean menu = minecraft.gui.screen() instanceof PauseScreen || loading;
        long due = clock.advance(menu ? 0 : elapsed);
        handOver(due);
        follow(minecraft, menu);
        watchFromEntities(minecraft);
    }

    /** The file can't be read on: the replay stays where it got to, its end. */
    void stopReading() {
        broken = true;
        ranOut = true;
        clock.ranOut();
    }

    private void handOver(long due) throws IOException {
        if (broken) {
            clock.ranOut();
            return;
        }
        int budget = clock.seeking() ? CATCH_UP_BYTES : Integer.MAX_VALUE;
        long heard = -1;
        while (link.pending() < budget) {
            if (!holding) {
                if (!reader.next()) {
                    if (!ranOut) {
                        ranOut = true;
                        clock.knowLength(reader.lengthMillis());
                    }
                    break;
                }
                holding = true;
            }
            if (reader.time() > due) {
                heard = due;
                break;
            }
            if (!switchedTo(reader.phase())) {
                // A live server waits for the client to switch phases before it sends the next
                // phase's packets: the game takes them in only then (it adds the bundler after it
                // reads what's waiting). So the next phase waits for the next tick.
                break;
            }
            link.add(reader.buffer(), reader.length());
            holding = false;
            heard = reader.time();
        }
        link.flushBatch();
        if (heard >= 0) {
            clock.heard(heard);
        }
        if (ranOut) {
            clock.ranOut();
        }
    }

    /** Whether the game reads packets of {@code phase} now. */
    private boolean switchedTo(ReplayPhase phase) {
        PacketListener listener = connection.getPacketListener();
        if (listener == null) {
            return phase == ReplayPhase.LOGIN;
        }
        ConnectionProtocol protocol = listener.protocol();
        return switch (phase) {
            case LOGIN -> protocol == ConnectionProtocol.LOGIN;
            case CONFIGURATION -> protocol == ConnectionProtocol.CONFIGURATION;
            case PLAY -> protocol == ConnectionProtocol.PLAY;
        };
    }

    /** The world ticks as the clock runs; the camera keeps its own pace. */
    private void follow(Minecraft minecraft, boolean menu) {
        ClientLevel level = minecraft.level;
        LocalPlayer player = minecraft.player;
        if (level == null || player == null) {
            return;
        }
        // A camera path holding the time still freezes the world as a pause does.
        boolean frozen = clock.paused() || menu || clock.rate() <= 0;
        TickRateManager rates = level.tickRateManager();
        if (rates.isFrozen() != frozen) {
            rates.setFrozen(frozen);
        }
        // The game never ticks faster than 20 a second: faster replays just hand packets over sooner.
        float scale = frozen ? 1 : Math.min(1, clock.rate());
        float rate = frozen ? 20 : 20 * Math.max(0.05F, Math.min(1, clock.rate()));
        if (rates.tickrate() != rate) {
            rates.setTickRate(rate);
        }
        // Slowed, the camera's ticks come less often: it flies further each, to keep its pace.
        Abilities abilities = player.getAbilities();
        float speed = abilities.getFlyingSpeed();
        if (baseFlySpeed < 0 || speed != setFlySpeed) {
            // First time, or the player changed it (the scroll wheel): taken back to 1x.
            baseFlySpeed = speed * setScale;
        }
        float wanted = baseFlySpeed / scale;
        if (wanted != speed) {
            abilities.setFlyingSpeed(wanted);
        }
        setFlySpeed = wanted;
        setScale = scale;
        double[] back = cameraBack;
        if (back != null && !clock.seeking()) {
            cameraBack = null;
            player.snapTo(back[0], back[1], back[2], (float) back[3], (float) back[4]);
            placed = player;
        } else if (back == null && placed != player && !(minecraft.gui.screen() instanceof LevelLoadingScreen)) {
            // A new camera (the join, a respawn) starts where the recording player is, in their
            // head: it steps back and up to look at them.
            placed = player;
            float yaw = player.getYRot();
            double behindX = Math.sin(Math.toRadians(yaw)) * 3;
            double behindZ = -Math.cos(Math.toRadians(yaw)) * 3;
            player.snapTo(player.getX() + behindX, player.getY() + 1.2, player.getZ() + behindZ, yaw, 20);
        }
    }

    /** Left-click watches from an entity's eyes, as a spectator does; sneak leaves. */
    @SuppressWarnings("ReferenceEquality") // the camera is the player itself or another entity
    private static void watchFromEntities(Minecraft minecraft) {
        LocalPlayer player = minecraft.player;
        if (player == null) {
            return;
        }
        Entity camera = minecraft.getCameraEntity();
        if (camera != null && camera != player && (camera.isRemoved() || minecraft.options.keyShift.isDown())) {
            player.snapTo(
                    camera.getX(),
                    camera.getEyeY() - player.getEyeHeight(),
                    camera.getZ(),
                    camera.getYRot(),
                    camera.getXRot());
            minecraft.setCameraEntity(player);
            camera = player;
        }
        // Left-click as the game's spectators do, right-click as the Replay Mod does.
        boolean clicked = false;
        while (minecraft.options.keyAttack.consumeClick()) {
            clicked = true;
        }
        while (minecraft.options.keyUse.consumeClick()) {
            clicked = true;
        }
        if (clicked
                && minecraft.gui.screen() == null
                && camera == player
                && !Replays.INSTANCE.playingPath()
                && minecraft.hitResult instanceof EntityHitResult hit) {
            minecraft.setCameraEntity(hit.getEntity());
        }
    }

    /** Where the camera is: x, y, z, yaw, pitch; null outside the world. */
    static double @Nullable [] camera(Minecraft minecraft) {
        LocalPlayer player = minecraft.player;
        return player == null
                ? null
                : new double[] {player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot()};
    }

    /** Lets go of the file. The connection is the game's to close. */
    void close() {
        try {
            reader.close();
        } catch (IOException ignored) {
            // Nothing more is read from it.
        }
    }
}
