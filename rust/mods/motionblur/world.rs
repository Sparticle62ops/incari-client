// Once the world is drawn (its post pass too), before the first-person hand, the HUD and the
// screens: the world smeared by its movement since the last frame while Motion Blur is on.
fn incari_motionblur_world(world: &mut crate::gfx::native_render::WorldDrawn<'_>) {
    crate::gfx::native_render::incari_motionblur_gpu::apply(world);
}
