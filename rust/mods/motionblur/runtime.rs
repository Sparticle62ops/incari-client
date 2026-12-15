// Incari's Motion Blur for the Rust build (ADR 0068, 0069), as features/motionblur and the Java
// client's `MotionBlur` do it: each pixel of the world smeared along the way it moved on screen
// since the last frame, found from its depth and the last frame's camera. Only this frame is drawn,
// so there are no ghost copies or trail. Before the hand, so the hand, the HUD and the menus stay
// sharp. Its settings are the module's in `incari_core::modules`. A support module of the
// renderer (`gfx::native_render`), since the frame's picture and depth are the renderer's: the
// game's `frame` hook hands it the strength here, through atomics (the game and the renderer
// needn't share a thread). No game types: rust/lib.rs tests it.

use std::cell::Cell;
use std::sync::atomic::{AtomicBool, AtomicU32, AtomicU64, Ordering};

/// The module's id, as the Java client's profiles name it.
pub const ID: &str = "motionblur";

/// The longest smear, in screen widths (Java's `LONGEST`).
pub const LONGEST: f32 = 0.08;

/// A camera move this far in a frame is a jump (a teleport, a respawn), not movement.
const JUMP_BLOCKS: f64 = 8.0;

/// How far past the player's box the third-person keep reaches, in blocks (Java's inflate).
const KEEP_MARGIN: f64 = 0.25;

/// The player's box from its feet, standing (`Player`'s 0.6 by 1.8): Horizon hands a client mod
/// no box of its own player, so a smaller pose (sneaking, swimming) is kept in this one.
const PLAYER_HALF_WIDTH: f64 = 0.3;
const PLAYER_HEIGHT: f64 = 1.8;

/// The strength, a percent; 0 while the module is off.
static STRENGTH: AtomicU32 = AtomicU32::new(0);
/// The game's frames so far (`frame`), to tell a frame that drew no world.
static FRAMES: AtomicU32 = AtomicU32::new(0);

/// The part of the world kept sharp in third person (the player, who moves with the camera), in
/// world coordinates: lowest then highest corner, as f64 bits; and whether there is one.
static KEEP: [AtomicU64; 6] = [const { AtomicU64::new(0) }; 6];
static KEEPING: AtomicBool = AtomicBool::new(false);

thread_local! {
    /// The window's player's feet at the last two ticks (`xo` and `x`), game thread only.
    static FEET: Cell<Option<([f64; 3], [f64; 3])>> = const { Cell::new(None) };
}

/// Game side, once a tick after the player moved: the player's feet, None out of a world.
pub fn tick(feet: Option<[f64; 3]>) {
    FEET.with(|f| f.set(feet.map(|now| (f.get().map_or(now, |(_, last)| last), now))));
}

/// Game side, as the frame's camera is placed `partial` ticks past the last tick: what to keep
/// sharp, the player's box there while the camera is out of first person (`third_person`).
pub fn camera(third_person: bool, partial: f32) {
    let keep = third_person
        .then(|| FEET.with(Cell::get))
        .flatten()
        .map(|(before, now)| player_box(lerp(f64::from(partial), before, now)));
    if let Some([low, high]) = keep {
        for (slot, value) in KEEP.iter().zip(low.into_iter().chain(high)) {
            slot.store(value.to_bits(), Ordering::Relaxed);
        }
    }
    KEEPING.store(keep.is_some(), Ordering::Relaxed);
}

/// Render side: the box `camera` keeps sharp this frame, None in first person.
pub fn keep() -> Option<[[f64; 3]; 2]> {
    if !KEEPING.load(Ordering::Relaxed) {
        return None;
    }
    let v = |i: usize| f64::from_bits(KEEP[i].load(Ordering::Relaxed));
    Some([[v(0), v(1), v(2)], [v(3), v(4), v(5)]])
}

/// The player's box at `feet`, grown by the keep's margin.
pub fn player_box([x, y, z]: [f64; 3]) -> [[f64; 3]; 2] {
    let (w, m) = (PLAYER_HALF_WIDTH, KEEP_MARGIN);
    [
        [x - w - m, y - m, z - w - m],
        [x + w + m, y + PLAYER_HEIGHT + m, z + w + m],
    ]
}

fn lerp(t: f64, a: [f64; 3], b: [f64; 3]) -> [f64; 3] {
    std::array::from_fn(|i| a[i] + (b[i] - a[i]) * t)
}

/// Game side, once a frame: the `strength` setting (a percent), None while the module is off.
pub fn frame(strength: Option<i32>) {
    let percent = strength.map_or(0, |p| p.clamp(0, 100) as u32);
    STRENGTH.store(percent, Ordering::Relaxed);
    FRAMES.fetch_add(1, Ordering::Relaxed);
}

/// Render side: how much of a sixtieth of a second's movement to smear (0 to 1), 0 while off.
pub fn strength() -> f32 {
    STRENGTH.load(Ordering::Relaxed) as f32 / 100.0
}

/// Render side: the game's frame count now.
pub fn frames() -> u32 {
    FRAMES.load(Ordering::Relaxed)
}

/// What the screen movement since the last frame is multiplied by, `frame_seconds` after it:
/// the movement over a sixtieth of a second times the strength, so the smear is as long at any
/// frame rate (at most four times the frame's own, past 240 frames a second).
pub fn scale(strength: f32, frame_seconds: f32) -> f32 {
    let seconds = frame_seconds.clamp(0.001, 0.25);
    strength * (1.0 / (60.0 * seconds)).min(4.0)
}

/// Whether the camera's step `moved` (blocks) since the last frame is a jump, not movement.
pub fn jumped(moved: [f64; 3]) -> bool {
    moved.iter().map(|d| d * d).sum::<f64>() > JUMP_BLOCKS * JUMP_BLOCKS
}

/// The frames the world was drawn in, to start afresh after one without it (the title screen, a
/// world loading): Java's `MotionBlur.skip`.
#[derive(Default)]
pub struct Run {
    last: Option<u32>,
}

impl Run {
    /// A frame drew the world at game frame `frame`: whether the frame before it did too.
    pub fn follows(&mut self, frame: u32) -> bool {
        let follows = self
            .last
            .is_some_and(|last| matches!(frame.wrapping_sub(last), 0 | 1));
        self.last = Some(frame);
        follows
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn smears_a_sixtieth_of_a_second_at_any_frame_rate() {
        assert!((scale(0.5, 1.0 / 60.0) - 0.5).abs() < 1e-5);
        // At 120 frames a second each frame moves half as far, so its movement counts twice.
        assert!((scale(1.0, 1.0 / 120.0) - 2.0).abs() < 1e-5);
        // At 30 half; past 240 no more than four times.
        assert!((scale(1.0, 1.0 / 30.0) - 0.5).abs() < 1e-5);
        assert_eq!(scale(1.0, 1.0 / 500.0), 4.0);
    }

    #[test]
    fn a_long_step_is_a_jump() {
        assert!(!jumped([0.0, 0.0, 0.0]));
        assert!(!jumped([4.0, 4.0, 4.0]));
        assert!(jumped([0.0, -9.0, 0.0]));
        assert!(jumped([6.0, 0.0, 6.0]));
    }

    #[test]
    fn starts_afresh_after_a_frame_without_the_world() {
        let mut run = Run::default();
        assert!(!run.follows(10));
        assert!(run.follows(11));
        assert!(run.follows(11));
        assert!(!run.follows(13));
        assert!(run.follows(14));
        assert!(!run.follows(u32::MAX));
        assert!(run.follows(0));
    }

    #[test]
    fn keeps_the_player_sharp_in_third_person_where_the_frame_draws_it() {
        tick(Some([0.0, 64.0, 0.0]));
        tick(Some([1.0, 64.0, 0.0]));
        camera(true, 0.5);
        let [low, high] = keep().unwrap();
        assert!((low[0] - (0.5 - 0.55)).abs() < 1e-9 && (high[0] - (0.5 + 0.55)).abs() < 1e-9);
        assert!((low[1] - 63.75).abs() < 1e-9 && (high[1] - 66.05).abs() < 1e-9);
        camera(false, 0.5);
        assert_eq!(keep(), None);
        // Out of a world there's no player to keep.
        tick(None);
        camera(true, 0.5);
        assert_eq!(keep(), None);
    }

    #[test]
    fn hands_the_setting_to_the_renderer() {
        frame(Some(50));
        assert_eq!(strength(), 0.5);
        frame(Some(100));
        assert_eq!(strength(), 1.0);
        frame(None);
        assert_eq!(strength(), 0.0);
    }
}
