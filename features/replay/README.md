# replay: Replay

Records what you play and lets you watch it again from any angle, as the Replay Mod does
(ADR 0078, ADR 0080).

## Recording

| How | Does |
| --- | --- |
| F7 (the record key) | Records the world you're in, from now. F7 again stops and saves |
| On join | Off unless you turn it on: servers, singleplayer, or both start recording by themselves as you join |
| Leaving the world | Stops and saves |

While recording, a red "REC 1:23  12 MB" shows in the corner: the time and the file's size. Started
part-way through, a replay begins with the world as your client had it at the press (chunks,
mobs, players, scores, weather); boss bars and maps come back when the server next sends them. Watch from **Replays** on the title screen or the pause
menu: you fly around as a spectator, through walls. Click a player (left or right) to see what they
saw, and sneak to come back out.

## While watching

| Key | Does |
| --- | --- |
| P | Play or pause. The pause menu pauses too |
| Left, Right | Jump back or forward (10 s, a setting) |
| Up, Down | Faster or slower: 0.25x, 0.5x, 1x, 2x, 4x, 8x |
| R | The timeline: click or drag to jump, markers, the camera path |
| M | A marker here (while recording too) |
| B | The players: watch from one, hide one, hide all |
| J, L, K | Roll the camera clockwise, counterclockwise, level it |
| Z | Light: caves and nights lit as by day |
| I | A camera keyframe where you are; the path's cursor moves on 3 s |
| U | A time keyframe: the path shows this moment of the replay there |
| Enter | Play the camera path, or stop it |
| H | Show or hide the path as a red line in the world |
| O | Path between keyframes: curved or straight |

Every key is a setting. The game's own L (advancements) and P (social) do nothing while watching.

## Markers

Press M at a moment worth finding. They show as yellow ticks on the timeline. In the timeline
screen: right-click one to jump to it, double-click to name it, click and Delete to remove it.

## Camera paths

A path is camera keyframes (where the camera is, its look and roll) and time keyframes (which
moment of the replay shows), on the path's own clock, as the Replay Mod's.

1. Fly to the first spot. Press U, then I: the replay's moment and the camera, at 0:00.
2. Let the replay play (or jump), fly to the next spot, press U and I again: at 0:03.
3. Press Enter. The camera flies the path while the replay plays from moment to moment.

Without time keyframes the replay just plays on while the camera flies. Two time keyframes at the
same moment hold the replay still (a frozen moment to fly around). The replay only plays forward: a
path whose time keyframes go back won't play. Starting a path behind the replay's moment jumps back
first, behind a loading screen.

In the timeline screen's path track: click to move the cursor, then **+ Camera** or **+ Time**;
drag a keyframe to move it, right-click to go to it, Delete to remove it, **Clear** for all.

### Rendering to a video (browser)

**Render** in the timeline screen plays the path with the HUD hidden while the screen recorder
(ADR 0062) records it, from its first frame to its last; the video (MP4 or WebM) downloads when
it ends. It uses the recorder's frame rate, bit rate and game volume, never the microphone. Stop
the path (Enter) or the recorder (F8) to end it early. It records in real time, as it's shown:
a slow Chromebook's dropped frames are in the video too. The desktop has no recorder: record
Play path with a screen recorder there.

## Other

- **Rename** in the list gives a replay a name (and renames its file to match).
- Hidden players, markers, names and the path are kept in the replay file, after its packets, so
  they go with it when shared.
- Files are `replays/<date> <world>.ireplay` in the game folder. A recording cut off (the game
  closed) still plays up to a few seconds before the end. A replay plays only in the game version
  that recorded it.
- Size: about 4 MB to start (the world around you), then roughly 1-4 MB a minute. In the browser,
  saved replays stay in storage and are read a piece at a time, not kept in memory (ADR 0080).
- Not in a replay: your own footsteps and attack sounds, block-breaking cracks, and server
  resource packs. Nothing about your health, inventory or screens is recorded.
- Not here (the Replay Mod has them): frame-by-frame rendering (360°, stereo, higher than the
  screen's resolution), spectator keyframes, thumbnails, quick mode, undo, and saved keyframe
  presets.

| Setting | Kind | Default |
| --- | --- | --- |
| Record key | key | F7 |
| Record servers on join | on/off | Off. Servers, Via servers, LAN and shared worlds |
| Record singleplayer on join | on/off | Off |
| Storage limit | 0-2000 MB (0: no limit) | 500 MB. When a recording ends, the oldest replays past it are deleted; never one you named, marked or laid a path in |
| Jump by (seconds) | 1-60 | 10 |
| Keys | key | As above |
| Saved replays | button | Opens the list: watch, save (download), rename or delete |

| HUD element | Shows |
| --- | --- |
| Recording light | "REC 1:23  12 MB" while recording |
| Timeline | Time, length, speed, markers and a progress bar while watching |

```sh
./gradlew :features:replay:check
./gradlew :app-desktop:smokeReplay   # records singleplayer, watches it, lays and plays a path;
                                     # then records from the key part-way and watches that
```
