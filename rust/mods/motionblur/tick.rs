// Each tick, after the player moved: its feet, for the box kept sharp in third person. The
// window's game only (the single player server's ticks too).
fn incari_motionblur_tick(game: &mut crate::game::Game<'_>) {
    use horizon_client::gfx::native_render::incari_motionblur as m;
    if game.native_window() {
        m::tick(game.native_player().map(|p| [p.x, p.y, p.z]));
    }
}
