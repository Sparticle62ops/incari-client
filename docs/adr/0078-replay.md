# ADR 0078: Replay, recorded as the client heard it

- Status: proposed
- Date: 2026-12-06
- Builds on: ADR 0011 (storage), ADR 0039 (singleplayer's worker link), ADR 0046 (module framework)
- Amended by: ADR 0080 (the record key, the storage limit, replays out of memory)

## Context

Players asked for the Replay Mod: record a fight, then watch it again from any angle. The browser
build has no server of its own to re-run a world, and a Chromebook has little memory or CPU to spare
while playing.

## Decision

| What | How | Where |
| --- | --- | --- |
| Recording | What the server sent, as the client decoded it: one hook in `PacketDecoder` copies each clientbound frame (after Via, decompression and decryption) into a file. Recording starts at the server's login reply. Servers, Via, LAN and relays are recorded by default; singleplayer only when the setting is on | `ReplayTap`, `ReplayRecorder` |
| Made to be watched | Changed as it's written: the viewer joins as a spectator camera with its own entity id and profile, and the recording player becomes an ordinary player. Left out: what only that player's client heard about itself (health, inventory, screens, being moved), upkeep, and anything that sends the viewer elsewhere (transfers, resource packs, dialogs). Added each tick: the player's own movement, look, held items and swings, which no server sends to its own player (one more hook, in `LivingEntity.swing`) | `ReplayRecorder` |
| The file | `replays/<time> <world>.ireplay`: a header (version, protocol, length, title, player), then packets deflated at the fastest level and flushed every 5 s, so a closed game leaves a file that plays up to its last flush | `features/replay/.../format` |
| Watching | The game joins the file as it joins a server: a connection of its own (`ReplayLink`, as singleplayer's worker link) through the normal pipeline, its replies dropped. Each tick the packets that are due are handed over | `ReplayPlayback`, `ReplayLink` |
| Time | Real time × speed (0.25x to 8x). Paused, or in the pause menu, the level's tick rate is frozen; below 1x it's slowed, and the camera flies faster to keep its pace. Forward jumps hand packets over fast (2 MB a tick); a jump back joins the file again from the start and catches up | `ReplayClock`, `ReplayPlayback` |
| The camera | Vanilla spectator: flies through walls. Left-click a player or mob to watch from its eyes; sneak to leave | `ReplayPlayback` |
| Markers, paths, names, hidden players | Kept in a trailer after the packets (`IRPX` and its length at the file's end), so they travel with the file; readers stop at it. Markers made while recording are written there when it ends | `ReplayExtras`, `BoundedInputStream` |
| Camera paths | As the Replay Mod's: camera keyframes (position, look, roll) and time keyframes (the replay's moment) on the path's own clock. The camera follows a cubic curve with ease in and out (or straight lines); the replay's time moves evenly between time keyframes, driving the clock, which only goes forward. The camera is placed each frame from the path at that frame's time, through one hook in `Camera.alignWithEntity` that also rolls it; the player is moved along each tick so the world loads around it | `CameraPath`, `ReplayCamera` |
| Rendering | **Render** plays the path with the HUD hidden while the browser's screen recorder (ADR 0062) records it: the canvas and game sound into a `MediaRecorder`, the browser's own encoder, off the page's thread. Recording starts with the camera at the path's first pose and stops at its end, then the video downloads. No REC in the picture, no microphone. Real time, so dropped frames are kept; the desktop has no recorder | `Replays.renderPath`, `ScreenRecorder.startClean` |
| Phases | Packets of the next phase (login, configuration, play) wait until the game has switched to it, as a live server waits for the client: the game reads held-back bytes before it adds its bundler, so a bundle in the same batch broke catching up | `ReplayPlayback` |
| Module | Settings and keys as the Replay Mod's (P pause, M marker, B players, J/L/K roll, Z light, H path, O curves), plus arrows to jump and change speed, R timeline, I/U keyframes, Enter to play a path; the REC light and the timeline bar; Replays on the title screen and pause menu | `features/replay`, `Replay` in `:framework` |

## Rejected

- **The Replay Mod's `.mcpr`.** It records from a different point (no login reply, no camera of
  its own) and needs its own protocol tables. Incari's file plays only in the game version that
  recorded it, as packets are the game's own.
- **Re-encoding decoded packets.** Encoding every chunk again costs a Chromebook CPU it doesn't
  have. The bytes are already there: a copy is cheaper. Only the few packets that change are encoded.
- **Rendering paths frame by frame**, as the Replay Mod does (each frame drawn at a fixed step,
  read back and encoded). A Chromebook can't read back and encode frames at any useful speed in
  the page, and TeaVM has no encoder; `MediaRecorder` encodes in real time off the page's thread.
- **Spectator keyframes, quick mode, keyframe presets and undo.** Left for later: the path editor
  covers the common case (a fly-through of a moment).
- **Keyframes for jumping back.** Snapshots of the world cost memory. Jumping back joins the replay
  again, which takes a loading screen.

## Consequences

- TeaVM's `RandomAccessFile` opens only files that exist, even `"rw"`: the recorder creates its
  file first (until then, no recording started in the browser). `replay-render.steps` covers
  recording, watching and rendering in the page.
- Recordings are big at the start: the smoke test's 12 seconds of singleplayer came to 4 MB, mostly
  the chunks sent on joining. In the browser the file lives in the in-memory file system (ADR 0011),
  so long recordings use memory.
- Things the server never sent the player aren't in the replay: their own footsteps and attack
  sounds, their block-breaking cracks. Server resource packs aren't applied while watching.
- Replays from one game version don't play in the next. The list says which version recorded each.
- One more hook, in `Camera.alignWithEntity`: two lines.
- The Rust build has the module, the file format (trailer too) and the path's curve, but doesn't record or play: Horizon hands mods
  only decoded play packets, and has no way to play a connection from a file.
