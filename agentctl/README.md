# agentctl

The protocol crate for Incari's agent control: Fo (or any MCP client) drives the client the way
a person plays, through one JSON-line socket. [DESIGN.md](DESIGN.md) is the architecture map.

- `schema.rs`: the complete verb table (raw keys, mouse, look, interact, inventory, screens,
  chat, batches) with its JSON shapes.
- `perception.rs`: the state snapshot, delta-compressed to save tokens.
- `batch.rs`: the ordered batch runner and the reflex interrupts that abort it.
- `modules.rs`: the opt-in QoL and safety modules and the rules that turn a snapshot into
  suggested actions.
- `mission.rs`: long-range expedition rules (fresh chunks, the night bunker rule, extraction).
- `server.rs`: the line protocol: token auth, the agent-control switch, one JSON line each way.
- `main.rs`: `agentctl-serve`, the desktop socket on 127.0.0.1. Token auth is OFF by
  default; `--token auto|SECRET` requires an auth line, `--port 7021` moves the port,
  `--switch-off` demonstrates the kill switch.

```sh
cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo test
```
