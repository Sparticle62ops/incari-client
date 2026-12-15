package incari.client.render;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;

/**
 * Motion blur (the Motion Blur module): each pixel of the world is smeared along the way it moved
 * on screen since the last frame ({@link IncariPipelines#MOTION_BLUR}). Where it was comes from
 * its depth and the last frame's camera, so turning and moving blur while what stands still on
 * screen stays sharp, and there are no ghost copies or trail: only this frame is drawn.
 *
 * <p>It runs after the level and before the hand, so the hand, the HUD and the menus stay sharp.
 * The smear is as long as the movement over a sixtieth of a second times the strength, at any
 * frame rate. A frame without the world, or a jump (a teleport, a respawn), starts afresh. In third
 * person the player (and what it rides) moves with the camera, so stays put on screen: its box is
 * left sharp, or it would smear as if it were the world going by.
 *
 * <p>Costs one full-screen copy and one full-screen pass of eight samples a frame while on;
 * nothing while off. Render thread only.
 */
public final class MotionBlur {

    private static final float MAX_STRENGTH = 1.0F;

    /** The longest smear, in screen widths. */
    private static final float LONGEST = 0.08F;

    /** A camera move this far in a frame is a jump, not movement. */
    private static final double JUMP_BLOCKS = 8;

    private static final int INFO_SIZE = new Std140SizeCalculator()
            .putMat4f()
            .putMat4f()
            .putVec4()
            .putVec4()
            .putVec4()
            .get();

    /** How far past the camera entity's box its pixels are kept sharp, in blocks. */
    private static final float KEEP_MARGIN = 0.25F;

    private static float strength;
    private static boolean valid;
    private static long lastNanos;
    private static double lastX;
    private static double lastY;
    private static double lastZ;
    private static final Matrix4f LAST_VIEW_PROJECTION = new Matrix4f();
    private static final Matrix4f VIEW_PROJECTION = new Matrix4f();
    private static final Matrix4f REPROJECTION = new Matrix4f();
    private static final Matrix4f INVERSE = new Matrix4f();
    private static @Nullable TextureTarget copy;
    private static @Nullable MappableRingBuffer info;

    private MotionBlur() {}

    /** {@code Game.motionBlur}'s: 0 turns it off and frees its texture. */
    public static void strength(float value) {
        strength = Math.clamp(value, 0, MAX_STRENGTH);
        if (strength == 0) {
            free();
        }
    }

    /**
     * Hook ({@code GameRenderer.renderLevel}, after the level, before the hand): blurs the world on
     * {@code main} by its movement since the last frame.
     *
     * @param projection the projection the level was drawn with (bobbing and warps included)
     */
    public static void apply(RenderTarget main, Matrix4f projection, CameraRenderState camera) {
        if (strength == 0) {
            return;
        }
        long now = System.nanoTime();
        float frameSeconds = Math.clamp((now - lastNanos) / 1.0E9F, 0.001F, 0.25F);
        lastNanos = now;

        Vec3 pos = camera.pos;
        projection.mul(camera.viewRotationMatrix, VIEW_PROJECTION);
        double dx = pos.x - lastX;
        double dy = pos.y - lastY;
        double dz = pos.z - lastZ;
        boolean jumped = dx * dx + dy * dy + dz * dz > JUMP_BLOCKS * JUMP_BLOCKS;
        boolean had = valid && !jumped;
        if (had) {
            // This frame's device coordinates -> camera-relative world -> the last camera's
            // relative world (moved by the camera's step) -> the last frame's clip space.
            VIEW_PROJECTION.invert(INVERSE);
            REPROJECTION
                    .set(LAST_VIEW_PROJECTION)
                    .translate((float) dx, (float) dy, (float) dz)
                    .mul(INVERSE);
        }
        LAST_VIEW_PROJECTION.set(VIEW_PROJECTION);
        lastX = pos.x;
        lastY = pos.y;
        lastZ = pos.z;
        valid = true;
        if (!had) {
            return;
        }

        GpuTextureView screen = main.getColorTextureView();
        GpuTexture screenTexture = main.getColorTexture();
        GpuTextureView depth = main.getDepthTextureView();
        if (screen == null || screenTexture == null || depth == null) {
            return;
        }
        TextureTarget kept = copy(main);
        GpuTextureView keptView = kept.getColorTextureView();
        GpuTexture keptTexture = kept.getColorTexture();
        if (keptView == null || keptTexture == null) {
            return;
        }

        boolean zeroToOne = RenderSystem.getDevice().getDeviceInfo().isZZeroToOne();
        // The same smear at any frame rate: the movement over a sixtieth of a second.
        float scale = strength * Math.min(4.0F, 1.0F / (60.0F * frameSeconds));
        MappableRingBuffer buffer = info();
        GpuBufferSlice slice;
        // Seen from behind or in front, the player moves with the camera: its box stays sharp.
        AABB keep = camera.isFirstPerson ? null : keptBox(camera);
        try (GpuBufferSlice.MappedView view = buffer.currentBuffer().map(false, true)) {
            Std140Builder.intoBuffer(view.data())
                    .putMat4f(REPROJECTION)
                    .putMat4f(INVERSE)
                    .putVec4(zeroToOne ? 1.0F : 2.0F, zeroToOne ? 0.0F : -1.0F, scale, LONGEST)
                    .putVec4(
                            keep == null ? 0 : (float) (keep.minX - pos.x),
                            keep == null ? 0 : (float) (keep.minY - pos.y),
                            keep == null ? 0 : (float) (keep.minZ - pos.z),
                            keep == null ? 0 : 1)
                    .putVec4(
                            keep == null ? 0 : (float) (keep.maxX - pos.x),
                            keep == null ? 0 : (float) (keep.maxY - pos.y),
                            keep == null ? 0 : (float) (keep.maxZ - pos.z),
                            0);
        }
        slice = buffer.currentBuffer().slice(0, INFO_SIZE);

        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        encoder.copyTextureToTexture(screenTexture, keptTexture, 0, 0, 0, 0, 0, main.width, main.height);
        try (RenderPass pass = encoder.createRenderPass(() -> "Incari motion blur", screen, Optional.empty())) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(IncariPipelines.MOTION_BLUR));
            pass.setUniform(
                    "InSampler", keptView, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            pass.setUniform(
                    "DepthSampler", depth, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
            pass.setUniform("MotionBlurInfo", slice);
            pass.draw(3, 1, 0, 0);
        }
        buffer.rotate();
    }

    /**
     * Where the camera's entity, and what it rides, are drawn this frame (at the frame's partial
     * tick, as they're drawn), a little bigger: null if there's none.
     */
    private static @Nullable AABB keptBox(CameraRenderState camera) {
        Entity entity = Minecraft.getInstance().getCameraEntity();
        if (entity == null) {
            return null;
        }
        float partial = camera.cameraEntityPartialTicks;
        AABB box = drawnBox(entity, partial);
        Entity vehicle = entity.getRootVehicle();
        if (vehicle != entity) {
            box = box.minmax(drawnBox(vehicle, partial));
        }
        return box.inflate(KEEP_MARGIN);
    }

    private static AABB drawnBox(Entity entity, float partial) {
        Vec3 at = entity.getPosition(partial);
        Vec3 now = entity.position();
        return entity.getBoundingBox().move(at.x - now.x, at.y - now.y, at.z - now.z);
    }

    /** Hook ({@code GameRenderer.render}): a frame without the world, so the next starts afresh. */
    public static void skip() {
        valid = false;
    }

    private static TextureTarget copy(RenderTarget main) {
        TextureTarget current = copy;
        if (current != null && current.width == main.width && current.height == main.height) {
            return current;
        }
        if (current != null) {
            current.destroyBuffers();
        }
        current = new TextureTarget("Incari motion blur", main.width, main.height, GpuFormat.RGBA8_UNORM, null);
        copy = current;
        return current;
    }

    private static MappableRingBuffer info() {
        MappableRingBuffer buffer = info;
        if (buffer == null) {
            // Uniform, and written by the CPU each frame (the game's fog buffer's usage).
            buffer = new MappableRingBuffer(() -> "Incari motion blur", 130, INFO_SIZE);
            info = buffer;
        }
        return buffer;
    }

    private static void free() {
        valid = false;
        if (copy != null) {
            copy.destroyBuffers();
            copy = null;
        }
        if (info != null) {
            info.close();
            info = null;
        }
    }
}
