//! The agent-control protocol's own logic: the verb table (`schema`), the
//! perception snapshot and its delta form (`perception`), the batch runner with
//! the reflex interrupts (`batch`), the opt-in QoL and safety modules
//! (`modules`), the expedition rules (`mission`) and the line protocol with
//! its token auth (`server`).
//!
//! Nothing here knows the game, the platform or the transport: the runtimes
//! call in. See `DESIGN.md` for the architecture map.

pub mod batch;
pub mod combat;
pub mod craft;
pub mod json;
pub mod mission;
pub mod modules;
pub mod ops;
pub mod perception;
pub mod schema;
pub mod server;
pub mod skills;
pub mod watchdog;
pub mod world;
