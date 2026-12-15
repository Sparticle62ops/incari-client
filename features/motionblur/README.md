# motionblur: Motion Blur

Blurs the world as you turn and move, for you only: each pixel is smeared along the way it moved on
screen since the last frame, worked out from its depth and the camera's movement. No ghost copies
and no trail: what stands still on screen stays sharp. The hand, HUD and menus are never blurred.
The smear is as long at any frame rate. It costs one full-screen copy and one eight-sample
full-screen pass a frame, so on a slow Chromebook expect a few frames a second less.

| Setting | Kind | Default |
| --- | --- | --- |
| Strength | 10-100% | 50%: half of a sixtieth of a second's movement |

```sh
./gradlew :features:motionblur:check
```
