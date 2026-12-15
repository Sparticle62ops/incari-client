// As the frame's camera is placed: the player's box at the frame's partial tick, kept sharp
// while the camera is out of first person (F5).
fn incari_motionblur_camera(game: &crate::game::Game<'_>, partial: f32) {
    use horizon_client::gfx::native_render::incari_motionblur as m;
    if game.native_window() {
        m::camera(game.native_camera_type() != 0, partial);
    }
}
