// While Motion Blur is on, the world pass keeps its depth for the world_drawn hook.
fn incari_motionblur_needs(needs: &mut crate::gfx::native_render::RenderNeeds) {
    if crate::gfx::native_render::incari_motionblur::strength() > 0.0 {
        needs.world_depth = true;
    }
}
