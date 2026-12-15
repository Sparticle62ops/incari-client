# ADR 0076: Motion Blur, Incari's first shader of its own

- Status: proposed
- Date: 2026-11-29
- Builds on: ADR 0007 (build-time shaders), ADR 0046 (module framework)

## Context

Players asked for motion blur. No pipeline in the game draws it, and the browser build runs only
shaders translated at build time (ADR 0007). Blending each frame with the last one, with the game's
sprite-mixing pipeline, needed no new shader but gave ghost copies and a trail that felt like lag.
Smooth blur needs a shader that smears each pixel along its own movement.

## Decision

| What | How | Where |
| --- | --- | --- |
| The blur | Each pixel's depth takes it back to the world with this frame's camera and forward with the last frame's; eight samples along that movement, scaled to a sixtieth of a second times the strength and capped at 8% of the screen. After the level, before the hand. In third person the camera entity's box (and its vehicle's) isn't smeared: it moves with the camera | `features/motionblur`, `client/.../render/MotionBlur` |
| Incari's shaders | Kept in Incari's pack as `.frag`/`.vert` (the repo holds no `.fsh`/`.vsh`) and served to the game under the game's names through `files.txt`; pipelines in `IncariPipelines` | `assets/incari/shaders/post/motion_blur.frag`, `IncariPipelines` |
| The browser | `tools/shaders` reads Incari's pack shaders and `IncariPipelines.all()` and translates them with the game's | `GameShaderFiles`, `PipelineCatalog` |

## Rejected

- **Clear Fog** (water's, lava's and powder snow's fog moved out to the render distance). Packs
  that change fog shaders still do nothing in the browser (ADR 0007). No Fog (`features/nofog`,
  added later) lifts only the air's fog the same way, from the fog's values; water, lava, powder
  snow, blindness and darkness keep theirs.

## Consequences

- One full-screen copy and one eight-sample full-screen pass a frame while on (off by default).
- Mobs and players moving on their own blur only by the camera's movement, not their own: that
  would need their velocity drawn into a buffer.
