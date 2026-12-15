// Incari's No Fog for the Rust build (ADR 0068, 0069), as features/nofog does it: the air, the
// sky and the render distance's edge without fog, on this client only. Its module is in `incari_core::modules`. Water,
// lava, powder snow, blindness and darkness keep their fog. No game types: rust/lib.rs tests it.

/// The module's id, as the Java client's profiles name it.
pub const ID: &str = "nofog";

/// Whether the frame's fog is lifted: only the air's (`air`, Horizon's `FogType::Atmospheric`),
/// and not while blindness or darkness (`effect_fog`) sets it, as their environments come before
/// the air's in `FogRenderer.FOG_ENVIRONMENTS`.
pub fn lifts(air: bool, effect_fog: bool) -> bool {
    air && !effect_fog
}

/// The fog's environmental start and end once lifted, for `render` blocks of render distance.
/// The air's fog is measured as a sphere and the render distance's fade as a cylinder, whose
/// corners are up to √2 times as far: at `render` itself the air's fog would be a hard sphere of
/// fog color cutting through what the cylinder still shows. Twice it is past every corner. Horizon
/// keeps a frame's fog only while its end is past its start, so the end is a block further.
pub fn lifted(render: f32) -> [f32; 2] {
    [2.0 * render, 2.0 * render + 1.0]
}

/// The sky's fog end once lifted: past the sky's farthest point (its disc is 512 blocks out), so
/// none of it is fogged. The sky's fog is what paints it fog-colored out from the render distance.
pub const NO_SKY_FOG: f32 = 4096.0;

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn lifts_only_the_airs_fog() {
        assert!(lifts(true, false));
        assert!(
            !lifts(false, false),
            "water, lava and powder snow keep theirs"
        );
        assert!(!lifts(true, true), "blindness and darkness keep theirs");
    }

    #[test]
    fn lifts_past_the_render_distances_corners() {
        let [start, end] = lifted(192.0);
        assert!(start > 192.0 * std::f32::consts::SQRT_2, "no sphere of fog inside the cylinder");
        assert!(end > start);
    }

    #[test]
    fn lifts_the_skys_fog_past_the_sky_disc() {
        assert!(NO_SKY_FOG > 512.0);
    }
}
