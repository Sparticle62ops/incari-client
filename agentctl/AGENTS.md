# agentctl

The agent-control protocol's own logic, as a dependency-free crate that compiles and tests
alone (the same rule the Rust build's mods follow). [DESIGN.md](DESIGN.md) is the architecture
map: the exact client files to modify, the Horizon patterns borrowed and the runtime choice.

- **The schema is the source of truth.** Every verb lives in `schema.rs` with one JSON shape.
  Other implementations (the Java seam, the stdio MCP server) mirror it and must round-trip
  the same fixtures; when a verb changes, change it here first.
- **Nothing here touches the game, the network or the file system.** No game types, no
  dependencies, no I/O beyond reading `/dev/urandom` for tokens. The runtimes call in.
- **Interrupts always win.** Reflexes (`batch.rs`) abort whatever is running and release every
  held key and button before anything else happens. Never weaken that to make a test pass.
- **Coordinates never reach chat.** `modules.rs`'s `sanitize_for_chat` is the only route text
  takes toward the game's chat, and waypoint or position numbers must not survive it.
- **`cargo fmt`, `cargo clippy --all-targets -- -D warnings` and `cargo test` stay green**;
  CI runs all three.
