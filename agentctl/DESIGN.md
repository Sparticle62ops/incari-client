# Incari agent control (v0.1 design)

Fo plays the client the way a person does: every movement, look, click, interaction,
inventory, container, combat, build and chat input is a human verb, never a rigid macro. The
design is ported from Horizon's agent-control architecture onto Incari's own seams, and is
optimized for LLM turn tempo instead of 20 Hz pixel polling.

This crate (`agentctl`) is the protocol's pure logic: the verb table, the perception snapshot,
the batch runner with reflex interrupts, the opt-in QoL and safety modules, the mission rules
and the line protocol. No game types, no dependencies, like the Rust build's mods.

## What the repo already has (verified paths)

- `rust/` is a standalone crate of mods with no game types (`rust/Cargo.toml`, ADR 0068);
  `agentctl` follows the same rule so it compiles and tests alone.
- `platform-api/src/main/java/incari/platform/api/input/PlatformInput.java` is the input seam
  the platforms implement (`isKeyDown`, `modifiers`, `keyName`), with `KeyAction`,
  `KeyModifiers`, `Scancodes` beside it. Mouse and pointer live in
  `platform-api/.../window/` (`PlatformWindow`, `PlatformEventListener`, `SystemCursor`).
- `platform-desktop/src/main/java/incari/platform/desktop/SdlInput.java` implements it, and
  `app-desktop/src/main/java/incari/app/desktop/DesktopMain.java` boots the real game
  (Mojang renderpearl GL/Vulkan backends) on the desktop JVM.
- `app-desktop/src/main/java/incari/app/desktop/smoke/SdlInjector.java` already pushes
  synthetic SDL events through the same queue a player's input takes, and the smoke package
  has `SceneAgent`, `Rcon` and a worldgen server: the scripted-driving path exists, v0.2
  generalizes it into a live socket.
- `framework/src/main/java/incari/framework/ModuleSystem.java` registers every module, its
  events, keybinds, HUD and profiles; the event bus lives in `framework/.../event/`
  (tick, movement input, camera angles, crosshair, kill, fire overlay, world listeners).
  Waypoints are already a framework facility (`framework/.../waypoint/Waypoints.java`).
- `features/` holds 44 modules, `fullbright` among them (Java + tests); feature house rules
  are `features/AGENTS.md` (depend on `:framework` only, declare don't wire, BoundaryTest).
- `net/` has the Eagler WebSocket framing (`MessageFraming`, `NetConnectionChannel`,
  `WebSocketAddress`); the browser runtime's socket transport reuses this layer.
- `.github/workflows/ci.yml` runs guards, TypeScript, the Rust mods, the Java build and perf.

## Horizon patterns borrowed (verified in hz-sdk)

- `docs/agent-control.md`: one command table behind every surface (CLI, MCP, docs);
  local-first transports (Unix socket or localhost TCP + token); a UI widget tree with
  stable ids; `wait-for`/`events` with sequence numbers; input provenance (user/agent/game);
  an explicit agent-control switch with a hard kill switch; offscreen/headless support.
- `crates/horizon-client/src/control.rs`: the endpoint file
  `{"transport":"tcp","port":N,"token":"..."}` a CLI reads; `random_token()` is 128 bits of
  OS entropy as 32 hex digits; the compare is constant-time.
- `crates/horizon-client/src/game/runtime/control.rs` (commands),
  `ui_control.rs` (widget tree), `agent/agent_navigation.rs`, `agent_settings.rs`.

## Runtime choice

v0.1 iterates on **app-desktop**: the real game runs there on the desktop JVM, input
injection is already proven through the smoke harness's SDL queue, and iteration is fast.
v0.2 brings **platform-web** (the browser build, Fo's actual target), where the socket
becomes a WebSocket over the existing `net/` framing; the ~20 GB TeaVM bundle compiles only
on Danil's machine or CI, never in the sandbox. The **rust/** build sits on Horizon directly;
whether the pinned revision (`cf7085fe`) ships the control socket needs one check. If it
does, the Rust build gets this stack nearly free.

## The files to create and modify

- NEW `platform-api/src/main/java/incari/platform/api/agent/`:
  `AgentInput.java` (inject: key down/up by scancode, mouse button down/up/click, motion,
  typed text), `AgentSnapshot.java` (the perception struct), `AgentListener.java` (reflex
  events). Pure interfaces; both platforms implement them.
- `platform-desktop/.../SdlInput.java` + `DesktopPlatform`: implement `AgentInput` by
  injecting into the same SDL queue the smoke harness uses.
- `platform-web`: the browser implementation of the same interfaces plus the WS bridge.
- `framework/`: one `AgentController` registered through `ModuleSystem` like a module
  (so profiles, keybind-free settings and the settings screen come free); a new agent event
  channel in `framework/.../event/`; the snapshot assembles from what the bus already
  exposes (crosshair, movement, camera, tick, world).
- `client/src/main/java/incari/client/`: tick-order integration beside `IncariTicks.java`:
  execute queued commands, sample the snapshot, fire reflex checks, in that order.
- `app-desktop/`: NEW `agent/AgentSocketServer.java`: unix socket or localhost TCP + token,
  speaking `agentctl`'s line protocol (`server.rs`), wired from `DesktopMain` next to the
  smoke tools.
- `features/`: new modules per house rules: `auto_eat`, `auto_tool`, `auto_armor`,
  `offhand_guard`, `hazard_stop`, `durability_guard`, `auto_torch`, `auto_restock`,
  `panic_disconnect`. Reuse what exists: `fullbright`, `waypoints`, `togglesprint`. Every
  module is opt-in with configurable thresholds; nothing ships enabled.
- `agentctl/` (this crate): schema is the single source of truth; the Java mirror is checked
  in CI by round-tripping this crate's fixture JSON through the Java parser.
- The MCP stdio server is a thin wrapper over the same schema, added after v0.2.

## The verb table

See `schema.rs`; the JSON shapes round-trip in tests. Groups:

- Session and reads: `hello`, `status`, `wait_ready`, `events`/`wait_for`/`wait_until`,
  `screenshot`, `save`, `quit`, `state`, `inventory`, `screen`, `entities`, `blocks`,
  `messages`.
- Raw input: `key` (down/up/tap/repeat), `mouse` (left/right/middle, down/up/click),
  `mouse_move`, `turn` (dyaw dpitch, eased `over_s`), `type` (chat, sign, anvil rename,
  book title, UI field, world name), `ui_click`/`ui_set` by stable widget id, `click_slot`.
- Aim and act (human-directed, pixel-hunt-free): `look_at` (xyz, block+face, entity id),
  `interact` (block+face, `--sneak`), `interact_entity`, `use_item`, `move` (direction,
  seconds, sprint/sneak/jump), `hold` (mine/attack/use until break, hit or timeout), `jump`,
  `select_slot`, `drop`, `respawn`, `sign_edit`, `book_edit`.
- Agent infrastructure: `batch` (ordered steps, stop_on_interrupt), `set_config` (module
  toggles), `waypoints` (list/add/remove, local JSON only), `panic`.

## Reflex interrupts

`batch.rs`: a batch runs ordered steps inside the tick loop; the reflexes abort it and
release every held key and button before control returns. Hard (always abort): hp at or
below threshold, lava, fire, powder snow, drowning, death, a hostile inside radius, the
user's own input. Soft (abort when `stop_on_interrupt`): an unexpected screen opening or the
expected one closing, new chat. `wait_until` sleeps one call with the reflexes live, so a
7-minute bunker night or a 3-5 minute cure does not burn polling turns.

## Perception

`perception.rs`: one compact JSON snapshot per step, delta-compressed (only changed
sections ride along; `seq`/`tick` always). Sections: vitals, pose, crosshair (block+face or
entity), hotbar/offhand/armor, inventory, open screen with slots and carried item, nearby
entities, hazards, a 5x5x3 terrain slice around the feet (one character per block, hazards
unmistakable), light level, recent chat, render mode (`full` or offscreen/throttled fps, so
CPU SwiftShader runs don't waste ticks). Screenshots are on demand only.

## Opt-in modules

`modules.rs`: `auto_eat` (hp/hunger threshold), `auto_tool` (best hotbar tool for the aimed
block), `auto_armor` + `offhand_guard` (shield/totem/food), `hazard_stop` (slow near
hazards, auto-sneak at ledges), `durability_guard` (swap below min durability), `fullbright`
(the existing feature), `auto_torch` (place when dark), `auto_restock` (refill empty hotbar
stacks), `panic_disconnect` (disconnect + alert on critical hp, a lava trap or a hostile
player; the runtime disables auto-reconnect until re-armed). Waypoints stay local JSON and
never reach game chat: `sanitize_for_chat` is the only route text takes toward chat, and it
strips coordinate triples.

## Mission systems

- `mission.rs`: the expedition config. Straight out on a heading into fresh chunks, working
  the 1,000-1,500 block band. Village biomes: plains, meadow, desert, savanna, taiga, snowy
  plains. Igloo biomes: snowy plains, snowy taiga, snowy slopes (half have a basement: a
  villager, a zombie villager, curing supplies). Route around, never sweep: ocean, jungle,
  swamp, dark forest. Night beyond 250 blocks means a lit 2x2 underground bunker, never a
  walk home and never a travel-bed sleep; the base bed stays the respawn. Extraction prefers
  a sealed nether tunnel (125-250 blocks at y 115-120, hide or break the destination portal),
  then the Happy Ghast + leashed two-seat boat, then an overland boat tow on flat or water
  routes. Backup when expeditions keep dying: any natural zombie underground or at night has
  a 5% chance to be a zombie villager; trap two in boats and cure them and the expedition is
  skipped entirely.
- `ops.rs`: the persistent mission ledger (`mission.json`: phase, checklist, explored
  headings, pois, death/panic spots, pending goals), the chest index (chest position to
  contents, checked before reopening anything), the explored-biome breadcrumb map (chunk
  grid to biome + hazards + pois, rendered as a compact text grid) and the stuck detector
  (movement input with near-zero position change for ~2 s returns the blocked coordinate).
- `craft.rs`: the crafting dependency calculator: targets against inventory + chest index
  gives the exact missing raw items and the craft order, with stock depletion and cycle
  detection. Milestone screenshots stay on demand (`screenshot` after a breach patched, an
  igloo found, a villager boated, a wall done) to keep turns fast while catching visual
  mistakes.

## Safety

The agent-control switch is off by default; everything is refused while it is off, auth
included (`server.rs`). Localhost + token only, 128-bit hex token, constant-time compare.
Agent input is tagged as agent in the input provenance. `panic` disconnects and disables
auto-reconnect. No chat coordinates, ever.

Out of v0.1 scope on purpose: movement cheats and combat cheats (Fly, Speed, NoFall,
KillAura, Reach, X-Ray). The module registry is where they would live if Danil wants them
later; the architecture does not depend on their absence.

## Phases

1. v0.1 (this branch): this crate, green under `cargo fmt`/`clippy`/`test` in CI.
2. v0.2: app-desktop socket server, `AgentInput` injection, snapshot assembly, screenshot
   path; a live Fo session drives one world end to end.
3. v0.3: the feature modules, panic/waypoint wiring, Java-side schema conformance in CI.
4. v0.4: platform-web WebSocket bridge (TeaVM build on Danil's machine or CI, never the
   sandbox), MCP stdio server, rust/ build check.

Guardrails that hold throughout: no TeaVM compile in this sandbox, no Mojang-containing
builds uploaded anywhere (the repo's CI guards already enforce that), and nothing outside
this repo is touched (pssa, the CM night work, hz-work's unpushed commits, HeyBolt).

## Combat: fighting mobs like a player

Philosophy: the LLM picks the doctrine, the runtime runs the 20 Hz loop. The agent never
starts fights; the default doctrine is survive-and-continue, and it fights only what blocks
the path or cornered it.

Snapshot additions that make real combat possible:

- `threats`: nearby hostiles sorted by danger, each with distance, line-of-sight and a state
  flag: creeper fuse countdown (1.5 s), skeleton draw, zombie aggro, enderman stare, spider
  climbing, drowned trident. Sorted so the LLM reads one line, not a scan.
- `attack_cooldown`: the melee charge meter, so clicks land at full damage instead of spam.
- `projectiles`: incoming arrows and tridents with their vectors, for the dodge reflex.
- `sounds`: recent sound events with a rough bearing (bow draw, hiss, groans, footsteps).
  Hearing what is behind you is half of vanilla survival.
- `time` and `weather` in vitals: night, moon and rain change every threat decision.

New verbs:

- `attack <entity_id>`: one look-at-plus-swing, cooldown-timed, optional falling crit.
- `combat <entity_id> [--doctrine kite|block|rush|pillar|retreat]`: the composite loop. Face
  the target, swing on cooldown reset, strafe between swings, raise the shield on incoming
  melee or arrows, disengage at the hp threshold, report the outcome and the damage taken.
- `shoot <entity_id|pos>`: bow or crossbow with draw time, gravity-arc lead and ammo slot
  selection.
- `shield on|off`: raise or lower the offhand.
- `retreat <away|pos|waypoint>`: sprint out N blocks or back to a safe point.
- `sleep`: base bed only, never a travel bed (mission rule).

Per-mob doctrines, the actual vanilla tactics:

- Zombie, husk, drowned on land: strafe in melee range, shield their swing, two or three
  hits, reset. Drowned get the shield, their trident is a shield-eater.
- Skeleton and stray: skeletons fire FASTER up close in vanilla Java, so the shield stays
  raised through the whole zigzag rush and drops only for the instant of a full-cooldown
  swing; at point blank their fire rate punishes a dropped guard. Pillar two and bow is the
  low-hp alternative.
- Creeper: hit once, sprint back 7 to 8 blocks (the fuse cancels past 7, not 6), repeat.
  Before backing up, the runner checks what is behind: no backing into lava, a cliff or a
  second mob. Never corner-fight, never in a tunnel. Fuse hiss means immediate retreat. Two
  or more: leave.
- Spider: hold a two-block gap and swing on approach; it cannot reach at the right distance.
- Baby zombie: first target always, fastest, and the aim point sits LOWER: its hitbox is
  about 0.975 blocks tall, so swings and arrows aim below the standing-eye line.
- Spider: a two-block gap does not stop a spider, it climbs. Hold it at knockback timing
  (swing just as it lands from the last knock) or funnel it through a one-wide choke and
  fight there.
- Enderman: never look at one. Not a fight, a routing hazard.
- Witch: splash potions ignore the shield, and the poison is the real threat: disengage the
  moment a potion lands, drink milk or wait it out behind cover, never tank poison to trade
  hits.
- Drowned with a trident: the shield is mandatory, their throw hits through a dropped guard.
- Axe wielders (vindicators, piglin brutes, players with axes): the axe DISABLES the shield
  for a few seconds, so against them the shield comes down permanently and the fight is pure
  strafe-and-swing.
- Pillager: shield until the crossbow reloads, then rush.
- Phantom: bow on the dive, or sleep to skip them entirely.
- Anything in a group of three or more at night: terrain chokepoint or avoid. Hordes are not
  a fight, they are a routing problem.

Horde mode: KillAura and TriggerBot, aggressive mobs ONLY. KillAura sweeps
the nearest valid hostile in reach each cooldown; TriggerBot fires only when
the crosshair is already on a valid target, never snapping aim. The allowlist
is aggressive mobs alone (zombies, husks, drowned, skeletons, strays, bogged,
creepers, spiders, silverfish, witches, pillagers, vindicators, evokers,
ravagers, vexes, slimes, magma cubes, phantoms, blazes, hoglins). The hard
exclusions are the accidental-hit disasters Danil flagged: villagers and
wandering traders, iron and snow golems, players, endermen (one hit provokes
a teleport fight), and zombified piglins (one hit angers the whole group).
A provoked enderman stays excluded: doctrine is retreat, never swing at a
teleporter. The hp and food floors govern the aura too: below them it goes
silent and the doctrine loop retreats.

Doctrine defaults: below 8 hp means no fights, retreat; the food floor is 8, not 6, because
at 6 food sprinting is gone and there is no escaping a creeper or a chase. auto_eat stays
proactive at a 14 to 16 threshold so the floor is never tested. Unarmored, the retreat floor
is higher (12 hp): no armor means every hit lands full. Night plus multiple hostiles: bunker.
Hostile in the path: kill at range or route around, whichever is cheaper. Combat never
targets players or animals; panic_disconnect already covers player-proximity danger.

## QoL backlog beyond combat

- Background task queue: `queue` a furnace feed or a craft batch and keep exploring while the
  runtime services it, WITH one hard caveat: furnaces freeze when their chunk unloads, so
  smelting while 1,000+ blocks away does not progress in real time, it resumes on return.
  The queue books it as a return-trip task, not a parallel one.
- Inventory roles: named hotbar loadouts (`loadout expedition`), inventory sort, and filtered
  deposit/withdraw between chest and inventory on top of the chest index.
- Mining recipes: `branch_mine`, `staircase_down` (never straight down), and a fall-clutch
  reflex for drops over three blocks: the water-bucket clutch runs in the 20 Hz reflex loop in
  the Overworld (place water before impact, scoop it back up after landing) and automatically
  switches to hay bale, powder snow bucket, slime block, cobweb or a boat in the Nether,
  where water can never be placed.
- Building: `place` with sneak-edge protection, `pillar up`, wall and bridge composites;
  bridging lava is a mission-grade skill.
- `tend_farm`: serpentine sweep of mature crops, harvest and replant in the same pass.
- `breed_pen`: feed the adults, close the gate behind itself.
- Villager ops: boat pickup and drop-off, leash and pen with the 5 to 9 block leash sweet
  spot (the Java snap-back limit sits under 12 blocks), bed placement, name tags, and a
  1.5-second snag check: if the villager's XYZ stops changing while leashed or boated, abort
  and reposition instead of dragging. This is what makes the extraction plan executable end
  to end.
- Death recovery: on respawn, a tombstone waypoint is written automatically from the ledger's
  danger spot, with a gear-recovery plan as the next pending goal.
- Fishing as a food-and-book trickle while the agent does nothing else risky.
- `autolectern`: once the villagers are home, the trading-hall skill. Sweep lectern stands,
  read the enchant, swap the book when it is a dud (break and replace, or use a hopper-based
  roller), and keep a per-librarian ledger of offers seen so a good book is never missed.
- `seedcracker`: a terrain-data collector that samples chunk biomes and structure placements
  into the ledger and runs the seed-cracking math (biome constraints and structure spacing
  narrow the 2^48 structure seed, then the terrain seed) so the client knows the world seed
  for things like slime chunks and exact biome maps. Runs offline over data already in the
  breadcrumb ledger; no extra server round trips.

Priority: threats and attack timing land with v0.2's snapshot; the combat composite and
per-mob doctrines with v0.3 alongside the goto pathfinder; bow, building and villager ops
with v0.4; the task queue, loadouts and death recovery after.
