# ADR 0080: Replay records on demand, keeps to a limit, and stays out of memory

- Status: proposed
- Date: 2026-12-08
- Builds on: ADR 0078 (Replay), ADR 0041 (files in place), ADR 0011 (storage)

## Context

Replay (ADR 0078) recorded only from a join, so a player who wanted to record a fight had to know
before joining. Its files had no limit, and in the browser every saved replay was loaded into
memory at every start-up: 4 MB to join, then about 1-4 MB a minute, kept forever.

## Decision

| What | How | Where |
| --- | --- | --- |
| Record key | F7 starts recording the world the player is in, from that moment; F7 again stops and saves. Turning the module off stops too | `ReplayModule`, `ReplayTap.start`/`stop` |
| On join | "Record servers on join" and "Record singleplayer on join", both off: nothing records unless the player presses the key or turns one on. They only decide what starts by itself; neither ends a recording under way | `ReplayModule`, `ReplayTap.record` |
| Starting part-way | A replay must begin as a join does. The connection in use keeps what only its join had: the login reply, the configuration's packets as sent (registries, tags, features: a few hundred KB, freed on leaving), the play login, the view and simulation distances, and the latest time and tab list header. At the key, those are written first, then the world as the client has it now, rebuilt as packets (`ReplaySnapshot`): tab list players, teams and scores, border, spawn, weather, every chunk loaded with its light, and every entity with its data, equipment, attributes, effects and riders. The split is made on the connection's event loop, between two packets, not inside a bundle: what was decoded before it is applied before the snapshot (queued behind it on the game's packet queue), what comes after is held back and written after | `ReplayJoin`, `ReplaySnapshot`, `ReplayRecorder.beginFromJoin`/`snapshot` |
| Upgrading from 0.1.8 | Profiles saved every value, defaults too, so a 0.1.8 profile says "Record servers on join: on" whether the player chose it or not. Profile format 2: reading a format 1 profile drops that one value, so it starts off like everyone else's. The storage limit applies to upgrading players too (0.1.8 was out too briefly to fill 500 MB) | `ProfileCodec.migrate`, Rust `profiles::migrate` |
| Storage limit | 0-2000 MB in steps of 50, default 500 MB. When a recording ends, the oldest replays past the limit are deleted; never the one just made or the one being made (a join can start one before this runs), or one the player named, marked or laid a path in. A toast says how many | `ReplayStorage.toDelete`, `ReplayFiles.prune` |
| Size shown | "REC 1:23  12 MB": the file's size so far | `ReplayModule.RecordingLight` |
| Out of memory (browser) | Replays are in-place files (ADR 0041): start-up lists them by size; reading one fetches 256 KiB blocks from storage; once a recording ends, or one stops being watched or is renamed, the page lets go of its bytes after storage has them (`PlatformStorage.release`) | `InPlaceFiles`, `StreamedFileAccessor`, `storage-worker.js` |
| Rust build | The module's settings and keys, and the limit's choice (`to_delete`); it still can't record (ADR 0078) | `modules.rs`, `mods/replay/runtime.rs` |

## Rejected

- **Always recording, keeping what's between the presses.** Costs memory and a deflater's CPU the
  whole session on a Chromebook, to save a moment at the key.
- **Re-encoding the configuration from the client's registries.** The client can't tell which
  entries the server sent and which came from known packs; the bytes as sent are exact.
- **A limit in files rather than size.** Replays range from 4 MB to hundreds.

## Consequences

- Pressing the key writes a few MB at once: a short hitch on a slow machine.
- Not rebuilt at the key, until the server sends them again: boss bars, map pictures, leashes
  between entities.
- In the browser, a recording under way is still in memory until it ends.
- `smokeReplay` records from the key part-way through a world and watches it (its chunks, a mob, the
  scoreboard and the player are there).
