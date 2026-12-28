package incari.client.render.mesher;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.CompactVectorArray;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.renderpearl.api.pipeline.IndexType;
import incari.client.render.AnimatedSprites;
import incari.client.startup.DeferredModels;
import incari.mesher.Bytes;
import incari.mesher.MeshJobs;
import incari.mesher.MeshResult;
import incari.mesher.MeshTables;
import incari.mesher.SectionMesher;
import incari.mesher.Snapshot;
import incari.platform.api.Platforms;
import incari.platform.api.threads.WorkerException;
import incari.platform.api.threads.WorkerJob;
import incari.platform.api.threads.WorkerPool;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.renderer.SectionBufferBuilderPack;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import java.util.function.Predicate;

import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.client.renderer.block.FluidStateModelSet;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Util;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Where the game's section compiles come to Incari's mesher (ADR 0023). Two hooks in the
 * game's section dispatcher call in here: one for each section compile, one for each re-sort of a
 * translucent layer; one in the section compiler's constructor says which models and settings the
 * compiles that follow use; one sizes the section buffers.
 *
 * <p>How a section is meshed: the game's own compiler ({@link Mode#VANILLA}, the desktop's default),
 * Incari's mesher ({@link Mode#INCARI}), or both, compared ({@link Mode#VERIFY},
 * {@code -Dincari.mesher=verify}). Incari's mesher runs in the platform's mesher workers where it
 * has them (the page's Web Workers), for compiles on the background pool; a compile the render
 * thread needs at once, or one on a platform without workers, is meshed where it's asked for.
 */
public final class Meshing {

    private static final Logger LOGGER = LoggerFactory.getLogger(Meshing.class);

    /** How sections are meshed. */
    public enum Mode {
        /** The game's section compiler. */
        VANILLA,
        /** Incari's mesher. */
        INCARI,
        /** Both, compared; the game's mesh is drawn. */
        VERIFY
    }

    /** The section buffers' starting size when they only ever hold finished meshes (Incari's). */
    private static final int SMALL_SECTION_BUFFER = 64 * 1024;

    /**
     * Whether Incari's mesher can mesh for this game. It writes 26.4's faces and quad tables
     * ({@code incari.mesher.Faces}); {@code smokeMesher} compares it with the game's compiler on real
     * worlds (26.4-pre-3: 17,889 sections, none different). Off, the game's compiler draws every
     * section ({@link Mode#VERIFY} still compares).
     */
    static final boolean MESHES_GAME_FORMAT = true;

    private static volatile Mode mode = supported(parseMode(System.getProperty("incari.mesher", "vanilla")));
    private static volatile boolean useWorkers;
    private static volatile boolean fixedOrder;

    /** The models and settings the current section compiler was made with. */
    private record Settings(
            SectionCompiler compiler,
            boolean ambientOcclusion,
            boolean cutoutLeaves,
            BlockStateModelSet models,
            FluidStateModelSet fluids,
            BlockColors colors) {}

    private static volatile @Nullable Settings settings;
    private static @Nullable Settings tablesFor;
    private static volatile @Nullable MeshTables tables;
    /** The animated sprite ids' generation the tables were made with (ADR 0030). */
    private static volatile int tablesGeneration;

    private static volatile boolean failed;

    /** The X-Ray filter, set by the X-Ray module: which blocks stay meshed, null the world whole. */
    private static volatile @Nullable Predicate<BlockState> xray;

    /** Sets which blocks stay meshed for X-Ray ({@code null} draws the world whole again). */
    public static void xray(@Nullable Predicate<BlockState> shows) {
        xray = shows;
    }

    private static @Nullable WorkerPool pool;
    private static boolean poolStarted;
    private static @Nullable MeshTables tablesSent;
    /** The current tables as the workers' message, encoded once (or read from the last start), until sent. */
    private static @Nullable ByteBuffer tablesMessage;

    /** How long one slice of the title screen's table build runs: well inside a frame's leftover time. */
    private static final long PREBUILD_SLICE_NANOS = 4_000_000L;

    /** Tables being built ahead of the first world ({@link #prebuild}), or null. Guarded by the class. */
    private static @Nullable Prebuild prebuild;
    /** The inputs {@link #prebuild} last looked at, so it looks at each once. Game thread. */
    private static @Nullable TableInputs prebuildChecked;

    /** What the tables are built from: they don't read the block colours. */
    @SuppressWarnings("ReferenceEquality") // a reload makes new model sets; identity is the test
    private record TableInputs(
            boolean ambientOcclusion,
            boolean cutoutLeaves,
            BlockStateModelSet models,
            FluidStateModelSet fluids,
            int generation) {

        boolean same(boolean ao, boolean leaves, BlockStateModelSet m, FluidStateModelSet f, int g) {
            return ambientOcclusion == ao && cutoutLeaves == leaves && models == m && fluids == f && generation == g;
        }
    }

    /**
     * Tables built a slice at a time on the title screen, as far as they go without a world's tags;
     * the world finishes, encodes and keeps them.
     */
    private static final class Prebuild {
        final TableInputs inputs;
        final MeshTableExport.Build build;

        @Nullable
        MeshTables tables;

        @Nullable
        ByteBuffer message;

        Prebuild(TableInputs inputs) {
            this.inputs = inputs;
            this.build = new MeshTableExport.Build(
                    inputs.ambientOcclusion(), inputs.cutoutLeaves(), inputs.models(), inputs.fluids());
        }

        /**
         * Works until {@code deadline} ({@link System#nanoTime}); whether the tables are built and
         * encoded. Without a world it stops where the rest reads the world's tags.
         */
        boolean step(long deadline) {
            if (message != null) {
                return true;
            }
            MeshTables built = tables;
            if (built == null) {
                if (!build.step(deadline)) {
                    return false;
                }
                built = build.tables();
                tables = built;
                if (System.nanoTime() >= deadline) {
                    return false;
                }
            }
            ByteBuffer encoded = message(built);
            MeshTableCache.store(inputs.ambientOcclusion(), inputs.cutoutLeaves(), encoded);
            message = encoded;
            return true;
        }
    }

    /** One thread's meshing state: the snapshot, the mesher over the current tables, its output. */
    private static final class Local {
        final SnapshotBuilder builder = new SnapshotBuilder();
        final Snapshot snapshot = new Snapshot();
        final MeshResult result = new MeshResult();
        final Bytes.Out encoded = new Bytes.Out(128 * 1024);

        @Nullable
        SectionMesher mesher;
    }

    private static final ThreadLocal<Local> LOCAL = ThreadLocal.withInitial(Local::new);

    private Meshing() {}

    public static Mode mode() {
        return mode;
    }

    /**
     * Sets how sections are meshed, and whether in the platform's workers. Call before the game
     * starts: the section buffers are sized for the mode when they're made.
     */
    public static void configure(Mode wanted, boolean workers) {
        Mode newMode = supported(wanted);
        mode = newMode;
        useWorkers = workers;
        LOGGER.info("Sections are meshed by {}{}", describe(newMode), workers ? ", in the platform's workers" : "");
    }

    /**
     * Whether translucent layers whose order holds from every camera are written in it and never
     * re-sorted (the mesher's {@code FixedOrder}). Only in {@link Mode#INCARI}: the comparison with
     * the game's compiler wants the game's order. Off unless the page turns it on.
     */
    public static void setFixedOrder(boolean on) {
        fixedOrder = on;
    }

    /**
     * Whether snapshots read each section's copied blocks directly, rather than a block at a time
     * through the game's region (ADR 0034). On by default; the page's {@code ?snapshotreads=game}
     * turns it off, to compare.
     */
    public static void setDirectReads(boolean on) {
        SnapshotBuilder.setDirectReads(on);
    }

    /** In {@link Mode#VERIFY}: the sections compared so far, and how many differed. */
    public static int[] verifyCounts() {
        return MeshVerifier.counts();
    }

    /** Meshes sent to workers and not yet back, for the profiler's mesh queue. */
    public static int inFlight() {
        WorkerPool p = pool;
        return p == null ? 0 : p.inFlight();
    }

    private static String describe(Mode m) {
        return switch (m) {
            case VANILLA -> "the game's compiler";
            case INCARI -> "Incari's mesher";
            case VERIFY -> "the game's compiler, checked against Incari's mesher";
        };
    }

    private static Mode supported(Mode wanted) {
        // Verifying draws the game's own meshes, so it runs whatever the switch says: it's how the
        // switch is earned.
        if (wanted == Mode.INCARI && !MESHES_GAME_FORMAT) {
            LOGGER.warn("Incari's mesher doesn't write this game's section format yet; using the game's compiler");
            return Mode.VANILLA;
        }
        return wanted;
    }

    private static Mode parseMode(String value) {
        try {
            return Mode.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            LOGGER.warn("Unknown incari.mesher mode {}; using the game's compiler", value);
            return Mode.VANILLA;
        }
    }

    /**
     * Hook: the starting size of a section buffer pack's buffer for a layer. Incari's mesher only
     * copies finished meshes into them, so they start small and grow to the largest; the game's
     * compiler builds its meshes in them, so it gets the sizes it asks for.
     */
    public static int sectionBufferSize(int vanillaSize) {
        return mode == Mode.INCARI ? Math.min(vanillaSize, SMALL_SECTION_BUFFER) : vanillaSize;
    }

    /**
     * Hook, each client tick: with no world yet (the title screen, the world list, creating one),
     * builds the tables the first world will mesh with, a few milliseconds at a time in the game's
     * background pool (on the page, in the time left after each frame). Not when the last start's
     * kept tables will do ({@link MeshTableCache#holds}), or the last world's. It stops before the
     * states' flags and skip rules, which read the block tags a world's data binds; the world
     * finishes them ({@link #tablesFor}), with whatever else was left. 26.4-pre-3 at 4x CPU
     * slowdown, the build was 2.8 s of creating the first world after each new build.
     */
    public static void prebuild(Minecraft minecraft) {
        // Until the models are loaded the model manager's getters throw. On the page that's after
        // the title screen: the models load in a second reload behind it (DeferredModels).
        if (mode == Mode.VANILLA
                || failed
                || !minecraft.isGameLoadFinished()
                || !DeferredModels.ready()
                || minecraft.level != null
                || minecraft.gui.overlay() != null) {
            return;
        }
        boolean ao = minecraft.options.ambientOcclusion().get();
        boolean leaves = minecraft.options.cutoutLeaves().get();
        BlockStateModelSet models = minecraft.getModelManager().getBlockStateModelSet();
        FluidStateModelSet fluids = minecraft.getModelManager().getFluidStateModelSet();
        int generation = AnimatedSprites.generation();
        TableInputs checked = prebuildChecked;
        if (checked != null && checked.same(ao, leaves, models, fluids, generation)) {
            return; // hot path: allocates nothing once the inputs are looked at
        }
        TableInputs inputs = new TableInputs(ao, leaves, models, fluids, generation);
        prebuildChecked = inputs;
        Prebuild started;
        synchronized (Meshing.class) {
            prebuild = null;
            Settings last = tablesFor;
            if (tables != null
                    && last != null
                    && tablesGeneration == generation
                    && inputs.same(
                            last.ambientOcclusion(), last.cutoutLeaves(), last.models(), last.fluids(), generation)) {
                return;
            }
            if (MeshTableCache.holds(ao, leaves)) {
                return;
            }
            try {
                started = new Prebuild(inputs);
            } catch (RuntimeException e) {
                LOGGER.warn("Can't build the mesher tables ahead; the first world builds them", e);
                return;
            }
            prebuild = started;
        }
        LOGGER.info("Building the mesher tables while there's no world");
        Util.backgroundExecutor().execute(() -> prebuildSlice(started));
    }

    /** One slice of {@code build}, then the next queued behind the pool's other work. */
    private static void prebuildSlice(Prebuild build) {
        synchronized (Meshing.class) {
            if (prebuild != build) {
                return; // a world took it, or new inputs replaced it
            }
            try {
                if (build.step(System.nanoTime() + PREBUILD_SLICE_NANOS)) {
                    return;
                }
                if (build.build.waitingForWorld()) {
                    LOGGER.info(
                            "Mesher tables built ahead as far as they go without a world ({} ms)",
                            build.build.workMillis());
                    return;
                }
            } catch (RuntimeException e) {
                LOGGER.warn("Can't build the mesher tables ahead; the first world builds them", e);
                prebuild = null;
                return;
            }
        }
        Util.backgroundExecutor().execute(() -> prebuildSlice(build));
    }

    /** In {@link Mode#VERIFY}: tables built in slices must be the ones built whole, byte for byte. */
    private static void checkPrebuild(Prebuild ahead) {
        TableInputs in = ahead.inputs;
        ByteBuffer whole =
                message(MeshTableExport.build(in.ambientOcclusion(), in.cutoutLeaves(), in.models(), in.fluids()));
        ByteBuffer sliced = Objects.requireNonNull(ahead.message);
        if (whole.equals(sliced)) {
            LOGGER.info("Mesher tables built ahead match the tables built whole ({} KB)", whole.remaining() / 1024);
        } else {
            LOGGER.error("Mesher tables built ahead differ from the tables built whole");
        }
    }

    /** Hook: a section compiler was made with these models and settings. */
    public static void compilerCreated(
            SectionCompiler compiler,
            boolean ambientOcclusion,
            boolean cutoutLeaves,
            BlockStateModelSet models,
            FluidStateModelSet fluids,
            BlockColors colors) {
        settings = new Settings(compiler, ambientOcclusion, cutoutLeaves, models, fluids, colors);
    }

    /**
     * Hook: meshes a section, the game's section dispatcher's compile step.
     *
     * @param camera the camera, which translucent geometry is sorted from
     * @param sorting the game's sorting from that camera, for its own compiler
     */
    public static SectionCompiler.Results compile(
            SectionCompiler compiler,
            SectionPos section,
            RenderSectionRegion region,
            Vec3 camera,
            VertexSorting sorting,
            SectionBufferBuilderPack buffers) {
        Mode current = mode;
        if (current == Mode.VANILLA || failed) {
            // X-Ray rides Incari's mesher even when it isn't the default: the game's compiler can't
            // leave blocks unmeshed, ours just leaves them out of the snapshot. With no filter, or
            // when the mesher failed, the game's compiler draws as usual.
            if (failed || xray == null) {
                return compiler.compile(section, region, sorting, buffers);
            }
            current = Mode.INCARI;
        }
        Settings s = settings;
        MeshTables t = tablesFor(compiler);
        if (t == null || s == null) {
            return compiler.compile(section, region, sorting, buffers);
        }
        Local local = LOCAL.get();
        List<BlockEntity> blockEntities = new ArrayList<>();
        boolean supported =
                local.builder.fill(
                        local.snapshot, t, s.colors(), s.fluids(), region, section, camera, blockEntities,
                        current == Mode.VERIFY ? null : xray);
        if (!supported) {
            // Blocks the tables can't describe: the game's compiler meshes the section.
            return compiler.compile(section, region, sorting, buffers);
        }
        local.snapshot.fixedOrder = fixedOrder && current == Mode.INCARI;
        if (local.builder.empty) {
            SectionCompiler.Results results = new SectionCompiler.Results();
            results.blockEntities.addAll(blockEntities);
            return results;
        }
        if (current == Mode.VERIFY) {
            mesher(local, t).mesh(local.snapshot, local.result);
            SectionCompiler.Results vanilla = compiler.compile(section, region, sorting, buffers);
            MeshVerifier.compare(section, region, vanilla, local.result, blockEntities);
            return vanilla;
        }
        WorkerPool workers = workers();
        if (workers != null && !RenderSystem.isOnRenderThread()) {
            try {
                return inWorker(workers, t, local, buffers, blockEntities);
            } catch (WorkerException e) {
                disableWorkers(e);
            }
        }
        mesher(local, t).mesh(local.snapshot, local.result);
        local.encoded.clear();
        local.result.encode(local.encoded);
        return MeshReply.results(wrap(local.encoded), buffers, blockEntities, tablesGeneration);
    }

    private static SectionCompiler.Results inWorker(
            WorkerPool workers,
            MeshTables t,
            Local local,
            SectionBufferBuilderPack buffers,
            List<BlockEntity> blockEntities) {
        sendTables(workers, t);
        local.encoded.clear();
        local.encoded.putInt(MeshJobs.MESH);
        local.snapshot.encode(local.encoded);
        WorkerJob job = workers.submit(wrap(local.encoded));
        try {
            ByteBuffer reply = job.await();
            int status = reply.getInt(0);
            if (status != MeshJobs.OK && status != MeshJobs.UNSUPPORTED) {
                throw new WorkerException(failure(reply, status));
            }
            return MeshReply.results(reply.position(4), buffers, blockEntities, tablesGeneration);
        } finally {
            job.release();
        }
    }

    /**
     * Hook: sorts a translucent layer again for a camera that moved, the game's re-sort step.
     *
     * @return the sorted index buffer, built in {@code target}
     */
    public static ByteBufferBuilder.@Nullable Result sortedIndices(
            MeshData.SortState state, ByteBufferBuilder target, VertexSorting sorting, Vec3 camera, long sectionNode) {
        WorkerPool workers = mode == Mode.INCARI ? workers() : null;
        MeshTables t = tables;
        if (workers == null || t == null || RenderSystem.isOnRenderThread()) {
            return state.buildSortedIndexBuffer(target, sorting);
        }
        try {
            return sortInWorker(workers, t, state, target, camera, sectionNode);
        } catch (WorkerException e) {
            disableWorkers(e);
            return state.buildSortedIndexBuffer(target, sorting);
        }
    }

    private static ByteBufferBuilder.@Nullable Result sortInWorker(
            WorkerPool workers,
            MeshTables t,
            MeshData.SortState state,
            ByteBufferBuilder target,
            Vec3 camera,
            long sectionNode) {
        Local local = LOCAL.get();
        sendTables(workers, t);
        CompactVectorArray centroids = state.centroids();
        int count = centroids.size();
        float[] values = new float[count * 3];
        for (int i = 0; i < count; i++) {
            values[i * 3] = centroids.getX(i);
            values[i * 3 + 1] = centroids.getY(i);
            values[i * 3 + 2] = centroids.getZ(i);
        }
        SectionPos section = SectionPos.of(sectionNode);
        local.encoded.clear();
        MeshJobs.encodeSort(
                local.encoded,
                values,
                count,
                (float) (camera.x - section.minBlockX()),
                (float) (camera.y - section.minBlockY()),
                (float) (camera.z - section.minBlockZ()),
                state.indexType() == IndexType.INT);
        WorkerJob job = workers.submit(wrap(local.encoded));
        try {
            ByteBuffer reply = job.await();
            int status = reply.getInt(0);
            if (status != MeshJobs.OK) {
                throw new WorkerException(failure(reply, status));
            }
            int length = reply.getInt(4);
            if (length == 0) {
                return null;
            }
            target.reserve(length);
            ByteBufferBuilder.Result sorted = target.build();
            if (sorted != null) {
                sorted.byteBuffer().put(0, reply, 8, length);
            }
            return sorted;
        } finally {
            job.release();
        }
    }

    /** Sends the tables to the workers if they don't have these yet; every job after reads them. */
    private static void sendTables(WorkerPool workers, MeshTables t) {
        synchronized (Meshing.class) {
            if (tablesSent == t) {
                return;
            }
            ByteBuffer message = tablesMessage;
            if (message == null || tables != t) {
                message = message(t);
            }
            workers.broadcast(message.duplicate());
            tablesSent = t;
            // The workers have their copy; the page needs it no more (11 MB of heap).
            tablesMessage = null;
            LOGGER.info("Mesher tables sent to {} workers ({} KB)", workers.size(), message.remaining() / 1024);
        }
    }

    /** The workers' message carrying these tables. */
    private static ByteBuffer message(MeshTables t) {
        Bytes.Out out = new Bytes.Out(8 * 1024 * 1024);
        out.putInt(MeshJobs.TABLES);
        t.encode(out);
        return ByteBuffer.wrap(out.array(), 0, out.size()).slice();
    }

    private static String failure(ByteBuffer reply, int status) {
        if (status == MeshJobs.FAILED) {
            int length = reply.getInt(4);
            byte[] text = new byte[length];
            reply.get(8, text);
            return "the mesher failed: " + new String(text, java.nio.charset.StandardCharsets.US_ASCII);
        }
        return "the mesher answered " + status;
    }

    private static @Nullable WorkerPool workers() {
        if (!useWorkers) {
            return null;
        }
        synchronized (Meshing.class) {
            if (!poolStarted) {
                poolStarted = true;
                pool = Platforms.current().threads().workers("mesher");
                if (pool == null) {
                    LOGGER.info("No mesher workers here; sections are meshed on the game's threads");
                } else {
                    LOGGER.info("Meshing in {} workers", pool.size());
                }
            }
            return pool;
        }
    }

    private static void disableWorkers(WorkerException e) {
        synchronized (Meshing.class) {
            if (useWorkers) {
                LOGGER.error("The mesher workers failed; meshing on the game's threads from now on", e);
                useWorkers = false;
            }
        }
    }

    private static SectionMesher mesher(Local local, MeshTables t) {
        SectionMesher mesher = local.mesher;
        if (mesher == null || mesher.tables() != t) {
            mesher = new SectionMesher(t);
            local.mesher = mesher;
        }
        return mesher;
    }

    private static ByteBuffer wrap(Bytes.Out out) {
        return ByteBuffer.wrap(out.array(), 0, out.size()).order(ByteOrder.LITTLE_ENDIAN);
    }

    /** The tables for this compiler's models and settings, built the first time they're needed. */
    @SuppressWarnings("ReferenceEquality") // the compiler and settings objects themselves
    private static @Nullable MeshTables tablesFor(SectionCompiler compiler) {
        Settings s = settings;
        if (s == null || s.compiler() != compiler) {
            return null;
        }
        MeshTables t = tables;
        if (t != null && tablesFor == s) {
            return t;
        }
        synchronized (Meshing.class) {
            // A world is here: what the title screen was building is this world's or nobody's.
            Prebuild ahead = prebuild;
            prebuild = null;
            if (tablesFor != s && !failed && t != null && sameInputs(tablesFor, s)) {
                // A new compiler over the same models: a level change (a dimension, a server
                // switch). Rebuilding would stall every section for seconds with a player's pack,
                // which the disk cache doesn't keep.
                tablesFor = s;
            }
            if (tablesFor != s && !failed) {
                try {
                    // Read first: if the atlas is rebuilt while the tables are, they're the older ones.
                    int generation = AnimatedSprites.generation();
                    MeshTableCache.Kept kept;
                    if (ahead != null
                            && ahead.inputs.same(
                                    s.ambientOcclusion(), s.cutoutLeaves(), s.models(), s.fluids(), generation)) {
                        // Built on the title screen as far as it went: the rest now, tags and all.
                        ahead.build.worldReady();
                        ahead.step(Long.MAX_VALUE);
                        tablesMessage = ahead.message;
                        tables = ahead.tables;
                        if (mode == Mode.VERIFY) {
                            checkPrebuild(ahead);
                        }
                    } else if ((kept = MeshTableCache.load(s.ambientOcclusion(), s.cutoutLeaves())) != null) {
                        MeshTableExport.checkArithmetic();
                        tablesMessage = kept.message();
                        tables = kept.tables();
                    } else {
                        MeshTables built =
                                MeshTableExport.build(s.ambientOcclusion(), s.cutoutLeaves(), s.models(), s.fluids());
                        ByteBuffer message = message(built);
                        MeshTableCache.store(s.ambientOcclusion(), s.cutoutLeaves(), message);
                        tablesMessage = message;
                        tables = built;
                    }
                    tablesGeneration = generation;
                    tablesFor = s;
                } catch (RuntimeException e) {
                    LOGGER.error("Incari's mesher can't describe this game's blocks; the game meshes them", e);
                    failed = true;
                    return null;
                }
            }
            return failed ? null : tables;
        }
    }

    /**
     * Whether tables built for {@code built} describe {@code next} too: the same model, fluid and
     * colour objects (a resource reload makes new ones), the same options, and the same atlas.
     */
    @SuppressWarnings("ReferenceEquality") // a reload makes new model sets; identity is the test
    private static boolean sameInputs(@Nullable Settings built, Settings next) {
        return built != null
                && built.models() == next.models()
                && built.fluids() == next.fluids()
                && built.colors() == next.colors()
                && built.ambientOcclusion() == next.ambientOcclusion()
                && built.cutoutLeaves() == next.cutoutLeaves()
                && tablesGeneration == AnimatedSprites.generation();
    }
}
