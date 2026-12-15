// Each frame: the strength handed to the renderer's blur, 0 once the module is off.
fn incari_motionblur_frame(game: &mut crate::game::Game<'_>) {
    use crate::game::incari_client as c;
    use horizon_client::gfx::native_render::incari_motionblur as m;
    let _ = game;
    m::frame(c::settings(m::ID, |s| s.int("strength")));
}
