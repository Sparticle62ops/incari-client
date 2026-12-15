package incari.client.render;

import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import java.util.List;
import net.minecraft.resources.Identifier;

/**
 * Incari's own render pipelines, beside the game's {@code RenderPipelines}. Their shaders are
 * Incari's, in Incari's pack ({@code assets/incari/shaders}); the game compiles them the first time
 * one is used, and the browser build has them translated at build time with the game's ({@code
 * tools/shaders} lists {@link #all()}, ADR 0007).
 */
public final class IncariPipelines {

    /**
     * Motion Blur: the world smeared along each pixel's movement on screen, from its depth and the
     * last frame's camera. Draws one triangle over the target with the game's {@code screenquad}.
     */
    public static final RenderPipeline MOTION_BLUR = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("incari", "pipeline/motion_blur"))
            .withVertexShader("core/screenquad")
            .withFragmentShader(Identifier.fromNamespaceAndPath("incari", "post/motion_blur"))
            .withBindGroupLayout(BindGroupLayout.builder()
                    .withUniform("InSampler", UniformType.COMBINED_IMAGE_SAMPLER)
                    .withUniform("DepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
                    .withUniform("MotionBlurInfo", UniformType.UNIFORM_BUFFER)
                    .build())
            .withColorTargetState(ColorTargetState.DEFAULT)
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
            .build();

    private IncariPipelines() {}

    /** Every pipeline here, for the build's shader translation. */
    public static List<RenderPipeline> all() {
        return List.of(MOTION_BLUR);
    }
}
