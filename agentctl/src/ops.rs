//! The expedition's own small databases, all local, all JSON: the mission
//! ledger (the mission.json the runtime writes), the chest index, the
//! explored-biome breadcrumb map and the stuck detector. Nothing here
//! touches the file system; the runtime reads and writes the JSON these
//! produce, so a session expiring or reconnecting never loses the mission.

use crate::json::J;
use std::collections::BTreeMap;

/// The persistent mission ledger: where the expedition stands, what is done,
/// what was seen and what went wrong. Written to disk as mission.json.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct MissionLedger {
    /// "outbound", "bunker", "extraction", "home", and so on.
    pub phase: String,
    pub checklist: Vec<(String, bool)>,
    /// The headings already walked, so a reconnect resumes forward.
    pub headings_explored: Vec<f32>,
    pub pois: Vec<Poi>,
    /// Where the agent died or panicked, and why, so the route changes.
    pub danger_spots: Vec<DangerSpot>,
    pub pending_goals: Vec<String>,
    /// The last 20 events, persisted with the ledger for clean session and
    /// context recovery after a reconnect or crash.
    pub event_log: Vec<EventEntry>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Poi {
    /// "igloo", "village", "portal", "hazard", "base", and so on.
    pub kind: String,
    pub x: f64,
    pub y: f64,
    pub z: f64,
    pub note: String,
}

#[derive(Debug, Clone, PartialEq)]
pub struct DangerSpot {
    pub x: f64,
    pub y: f64,
    pub z: f64,
    pub why: String,
}

impl MissionLedger {
    pub fn mark(&mut self, step: &str, done: bool) {
        match self.checklist.iter_mut().find(|(s, _)| s == step) {
            Some(entry) => entry.1 = done,
            None => self.checklist.push((step.to_string(), done)),
        }
    }

    pub fn complete(&mut self, step: &str) {
        self.mark(step, true);
    }

    pub fn explore_heading(&mut self, yaw: f32) {
        if !self.headings_explored.contains(&yaw) {
            self.headings_explored.push(yaw);
        }
    }

    pub fn add_poi(&mut self, poi: Poi) {
        self.pois.push(poi);
    }

    pub fn add_danger(&mut self, spot: DangerSpot) {
        self.danger_spots.push(spot);
    }

    pub fn add_goal(&mut self, goal: &str) {
        self.pending_goals.push(goal.to_string());
    }

    pub fn to_j(&self) -> J {
        J::obj(vec![
            ("phase", J::s(self.phase.clone())),
            (
                "checklist",
                J::Arr(
                    self.checklist
                        .iter()
                        .map(|(s, done)| {
                            J::obj(vec![("step", J::s(s.clone())), ("done", J::b(*done))])
                        })
                        .collect(),
                ),
            ),
            (
                "headings_explored",
                J::Arr(
                    self.headings_explored
                        .iter()
                        .map(|h| J::n(*h as f64))
                        .collect(),
                ),
            ),
            (
                "pois",
                J::Arr(
                    self.pois
                        .iter()
                        .map(|p| {
                            J::obj(vec![
                                ("kind", J::s(p.kind.clone())),
                                ("x", J::n(p.x)),
                                ("y", J::n(p.y)),
                                ("z", J::n(p.z)),
                                ("note", J::s(p.note.clone())),
                            ])
                        })
                        .collect(),
                ),
            ),
            (
                "danger_spots",
                J::Arr(
                    self.danger_spots
                        .iter()
                        .map(|d| {
                            J::obj(vec![
                                ("x", J::n(d.x)),
                                ("y", J::n(d.y)),
                                ("z", J::n(d.z)),
                                ("why", J::s(d.why.clone())),
                            ])
                        })
                        .collect(),
                ),
            ),
            (
                "pending_goals",
                J::Arr(self.pending_goals.iter().map(|g| J::s(g.clone())).collect()),
            ),
            (
                "event_log",
                J::Arr(
                    self.event_log
                        .iter()
                        .map(|e| {
                            J::obj(vec![
                                ("tick", J::n(e.tick as f64)),
                                ("kind", J::s(e.kind.clone())),
                                ("text", J::s(e.text.clone())),
                            ])
                        })
                        .collect(),
                ),
            ),
        ])
    }

    pub fn from_j(v: &J) -> Result<MissionLedger, String> {
        Ok(MissionLedger {
            phase: v.get("phase").and_then(J::as_str).unwrap_or("").to_string(),
            checklist: v
                .get("checklist")
                .and_then(J::as_arr)
                .unwrap_or(&[])
                .iter()
                .map(|c| -> Result<(String, bool), String> {
                    Ok((
                        c.get("step")
                            .and_then(J::as_str)
                            .ok_or_else(|| "step".to_string())?
                            .to_string(),
                        c.get("done").and_then(J::as_bool).unwrap_or(false),
                    ))
                })
                .collect::<Result<Vec<_>, _>>()?,
            headings_explored: v
                .get("headings_explored")
                .and_then(J::as_arr)
                .unwrap_or(&[])
                .iter()
                .map(|h| h.as_num().unwrap_or(0.0) as f32)
                .collect(),
            pois: v
                .get("pois")
                .and_then(J::as_arr)
                .unwrap_or(&[])
                .iter()
                .map(|p| -> Result<Poi, String> {
                    Ok(Poi {
                        kind: p
                            .get("kind")
                            .and_then(J::as_str)
                            .ok_or_else(|| "poi kind".to_string())?
                            .to_string(),
                        x: p.get("x").and_then(J::as_num).unwrap_or(0.0),
                        y: p.get("y").and_then(J::as_num).unwrap_or(0.0),
                        z: p.get("z").and_then(J::as_num).unwrap_or(0.0),
                        note: p.get("note").and_then(J::as_str).unwrap_or("").to_string(),
                    })
                })
                .collect::<Result<Vec<_>, _>>()?,
            danger_spots: v
                .get("danger_spots")
                .and_then(J::as_arr)
                .unwrap_or(&[])
                .iter()
                .map(|d| -> Result<DangerSpot, String> {
                    Ok(DangerSpot {
                        x: d.get("x").and_then(J::as_num).unwrap_or(0.0),
                        y: d.get("y").and_then(J::as_num).unwrap_or(0.0),
                        z: d.get("z").and_then(J::as_num).unwrap_or(0.0),
                        why: d.get("why").and_then(J::as_str).unwrap_or("").to_string(),
                    })
                })
                .collect::<Result<Vec<_>, _>>()?,
            pending_goals: v
                .get("pending_goals")
                .and_then(J::as_arr)
                .unwrap_or(&[])
                .iter()
                .map(|g| g.as_str().unwrap_or("").to_string())
                .collect(),
            event_log: parse_event_log(v),
        })
    }
}

/// Everything the agent has legitimately opened, cached: chest position to
/// its contents. Finding oak logs means checking this first, not reopening
/// ten chests.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct ChestIndex {
    entries: Vec<ChestEntry>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct ChestEntry {
    pub x: i32,
    pub y: i32,
    pub z: i32,
    pub items: Vec<(String, u32)>,
}

impl ChestIndex {
    pub fn record(&mut self, x: i32, y: i32, z: i32, items: Vec<(String, u32)>) {
        if let Some(existing) = self
            .entries
            .iter_mut()
            .find(|e| (e.x, e.y, e.z) == (x, y, z))
        {
            existing.items = items;
        } else {
            self.entries.push(ChestEntry { x, y, z, items });
        }
    }

    pub fn remove(&mut self, x: i32, y: i32, z: i32) {
        self.entries.retain(|e| (e.x, e.y, e.z) != (x, y, z));
    }

    pub fn find(&self, item: &str) -> Vec<&ChestEntry> {
        self.entries
            .iter()
            .filter(|e| e.items.iter().any(|(id, _)| id == item))
            .collect()
    }

    /// Total count of one item across every indexed chest.
    pub fn count(&self, item: &str) -> u32 {
        self.entries
            .iter()
            .flat_map(|e| e.items.iter())
            .filter(|(id, _)| id == item)
            .map(|(_, n)| *n)
            .sum()
    }

    pub fn to_j(&self) -> J {
        J::Arr(
            self.entries
                .iter()
                .map(|e| {
                    J::obj(vec![
                        ("x", J::n(e.x as f64)),
                        ("y", J::n(e.y as f64)),
                        ("z", J::n(e.z as f64)),
                        (
                            "items",
                            J::Arr(
                                e.items
                                    .iter()
                                    .map(|(id, n)| {
                                        J::obj(vec![
                                            ("id", J::s(id.clone())),
                                            ("n", J::n(*n as f64)),
                                        ])
                                    })
                                    .collect(),
                            ),
                        ),
                    ])
                })
                .collect(),
        )
    }

    pub fn from_j(v: &J) -> Result<ChestIndex, String> {
        let mut index = ChestIndex::default();
        for e in v.as_arr().ok_or_else(|| "expected an array".to_string())? {
            let items = e
                .get("items")
                .and_then(J::as_arr)
                .ok_or_else(|| "items".to_string())?
                .iter()
                .map(|i| -> Result<(String, u32), String> {
                    Ok((
                        i.get("id")
                            .and_then(J::as_str)
                            .ok_or_else(|| "item id".to_string())?
                            .to_string(),
                        i.get("n").and_then(J::as_num).unwrap_or(0.0) as u32,
                    ))
                })
                .collect::<Result<Vec<_>, _>>()?;
            index.record(
                e.get("x")
                    .and_then(J::as_num)
                    .ok_or_else(|| "x".to_string())? as i32,
                e.get("y")
                    .and_then(J::as_num)
                    .ok_or_else(|| "y".to_string())? as i32,
                e.get("z")
                    .and_then(J::as_num)
                    .ok_or_else(|| "z".to_string())? as i32,
                items,
            );
        }
        Ok(index)
    }
}

/// The explored-biome breadcrumb map: one entry per chunk actually walked
/// through, rendered as a compact text grid on request. Keeps the agent from
/// backtracking and makes heading straight for snowy biomes clean.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct Breadcrumbs {
    cells: BTreeMap<(i32, i32), ChunkNote>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct ChunkNote {
    pub biome: String,
    pub hazards: Vec<String>,
    pub pois: Vec<String>,
}

impl Breadcrumbs {
    pub fn record(&mut self, chunk_x: i32, chunk_z: i32, note: ChunkNote) {
        self.cells.insert((chunk_x, chunk_z), note);
    }

    pub fn get(&self, chunk_x: i32, chunk_z: i32) -> Option<&ChunkNote> {
        self.cells.get(&(chunk_x, chunk_z))
    }

    /// A compact text map: rows are z, columns are x, one character per
    /// chunk, `.` for unexplored.
    pub fn render(&self, chunk_x: i32, chunk_z: i32, width: i32, height: i32) -> String {
        let mut out = String::new();
        let z0 = chunk_z - height / 2;
        let x0 = chunk_x - width / 2;
        for z in z0..z0 + height {
            for x in x0..x0 + width {
                match self.cells.get(&(x, z)) {
                    Some(note) => out.push(biome_char(&note.biome)),
                    None => out.push('.'),
                }
            }
            out.push('\n');
        }
        out
    }

    /// What the map has seen, for the ledger.
    pub fn chunks(&self) -> impl Iterator<Item = (&(i32, i32), &ChunkNote)> {
        self.cells.iter()
    }
}

/// One character per biome, hazards and snow easy to spot at a glance.
fn biome_char(biome: &str) -> char {
    match biome {
        "ocean" => 'O',
        "jungle" => 'J',
        "swamp" => 'S',
        "forest" => 'F',
        "dark_forest" => 'D',
        "birch_forest" => 'B',
        "plains" => 'p',
        "meadow" => 'm',
        "desert" => 'd',
        "savanna" => 'v',
        "taiga" => 't',
        b if b.starts_with("snowy") => 'w',
        b if b.contains("mountain") || b.contains("peaks") => 'M',
        "river" => 'r',
        b if b.contains("beach") || b.contains("shore") => 'b',
        _ => '?',
    }
}

/// The simple stuck detector: while movement input is held, a position that
/// barely moves for the window is stuck, and the blocking coordinate comes
/// back so the agent jumps, mines around or reroutes instead of pressing
/// into a fence for turns.
#[derive(Debug, Clone)]
pub struct StuckDetector {
    last: Option<StuckPos>,
    window_ticks: u64,
}

#[derive(Debug, Clone, Copy)]
struct StuckPos {
    pos: [f64; 3],
    since_tick: u64,
}

/// The game's fixed tick rate.
const TICKS_PER_SECOND: f64 = 20.0;

impl StuckDetector {
    pub fn new(window_s: f64) -> StuckDetector {
        StuckDetector {
            last: None,
            window_ticks: (window_s * TICKS_PER_SECOND).round() as u64,
        }
    }

    /// Feed once per tick while the agent is trying to move. Returns the
    /// blocked position when stuck; `None` otherwise.
    pub fn feed(&mut self, tick: u64, pos: [f64; 3], moving: bool) -> Option<[f64; 3]> {
        if !moving {
            self.last = None;
            return None;
        }
        match self.last {
            Some(p) if distance(p.pos, pos) < 0.05 => {
                if tick - p.since_tick >= self.window_ticks {
                    self.last = Some(StuckPos {
                        pos,
                        since_tick: tick,
                    });
                    Some(pos)
                } else {
                    None
                }
            }
            _ => {
                self.last = Some(StuckPos {
                    pos,
                    since_tick: tick,
                });
                None
            }
        }
    }
}

fn distance(a: [f64; 3], b: [f64; 3]) -> f64 {
    let (dx, dy, dz) = (a[0] - b[0], a[1] - b[1], a[2] - b[2]);
    (dx * dx + dy * dy + dz * dz).sqrt()
}

/// One entry of the mission event log.
#[derive(Debug, Clone, PartialEq)]
pub struct EventEntry {
    pub tick: u64,
    pub kind: String,
    pub text: String,
}

/// How many events the ledger keeps: the last 20, nothing more.
pub const EVENT_LOG_CAP: usize = 20;

impl MissionLedger {
    /// Append one event; the log stays capped so the ledger cannot grow
    /// without bound across a long expedition.
    pub fn push_event(&mut self, tick: u64, kind: &str, text: &str) {
        if self.event_log.len() >= EVENT_LOG_CAP {
            self.event_log.remove(0);
        }
        self.event_log.push(EventEntry {
            tick,
            kind: kind.to_string(),
            text: text.to_string(),
        });
    }
}

fn parse_event_log(v: &J) -> Vec<EventEntry> {
    v.get("event_log")
        .and_then(J::as_arr)
        .unwrap_or(&[])
        .iter()
        .filter_map(|e| {
            Some(EventEntry {
                tick: e.get("tick").and_then(J::as_num)? as u64,
                kind: e.get("kind").and_then(J::as_str)?.to_string(),
                text: e.get("text").and_then(J::as_str)?.to_string(),
            })
        })
        .collect()
}

/// The Nether's 1:8 coordinate ratio. Walking 8 blocks in the Overworld is
/// 1 block in the Nether, so a waypoint set at home converts exactly.
pub fn overworld_to_nether(x: f64, z: f64) -> (i32, i32) {
    ((x / 8.0).floor() as i32, (z / 8.0).floor() as i32)
}

pub fn nether_to_overworld(x: f64, z: f64) -> (f64, f64) {
    (x * 8.0, z * 8.0)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ledger_roundtrips_and_tracks_checklist() {
        let mut ledger = MissionLedger {
            phase: "outbound".into(),
            ..MissionLedger::default()
        };
        ledger.complete("leaving base");
        ledger.mark("find igloo", false);
        ledger.explore_heading(225.0);
        ledger.add_poi(Poi {
            kind: "igloo".into(),
            x: 1204.0,
            y: 71.0,
            z: -2310.0,
            note: "has basement".into(),
        });
        ledger.add_danger(DangerSpot {
            x: 900.0,
            y: 64.0,
            z: -300.0,
            why: "lava pool".into(),
        });
        ledger.add_goal("extract 2 villagers");

        let back = MissionLedger::from_j(&ledger.to_j()).unwrap();
        assert_eq!(back, ledger);
        assert_eq!(back.checklist[0], ("leaving base".into(), true));
        assert_eq!(back.pois[0].kind, "igloo");
        assert_eq!(back.danger_spots[0].why, "lava pool");
    }

    #[test]
    fn chest_index_records_and_finds() {
        let mut index = ChestIndex::default();
        index.record(
            10,
            64,
            -12,
            vec![("oak_log".into(), 23), ("cobblestone".into(), 64)],
        );
        index.record(30, 70, 5, vec![("carrot".into(), 12)]);
        index.record(10, 64, -12, vec![("oak_log".into(), 10)]); // re-opened: replace

        assert_eq!(index.count("oak_log"), 10, "re-recording replaces");
        assert_eq!(index.count("carrot"), 12);
        assert!(index.find("oak_log").len() == 1);
        assert!(index.find("diamond").is_empty());
        index.remove(30, 70, 5);
        assert_eq!(index.count("carrot"), 0);

        let back = ChestIndex::from_j(&index.to_j()).unwrap();
        assert_eq!(back, index);
    }

    #[test]
    fn breadcrumbs_render_a_text_map() {
        let mut crumbs = Breadcrumbs::default();
        crumbs.record(
            0,
            0,
            ChunkNote {
                biome: "plains".into(),
                hazards: vec![],
                pois: vec![],
            },
        );
        crumbs.record(
            1,
            0,
            ChunkNote {
                biome: "snowy_plains".into(),
                hazards: vec![],
                pois: vec![],
            },
        );
        crumbs.record(
            2,
            0,
            ChunkNote {
                biome: "ocean".into(),
                hazards: vec![],
                pois: vec![],
            },
        );
        let map = crumbs.render(1, 0, 5, 1);
        assert_eq!(map, ".pwO.\n");
        assert_eq!(biome_char("snowy_taiga"), 'w');
        assert_eq!(biome_char("dark_forest"), 'D');
    }

    #[test]
    fn stuck_detector_fires_after_two_seconds() {
        let mut stuck = StuckDetector::new(2.0);
        assert_eq!(stuck.feed(0, [10.0, 64.0, 20.0], true), None);
        assert_eq!(
            stuck.feed(20, [10.02, 64.0, 20.0], true),
            None,
            "1s in: not yet"
        );
        let at = stuck
            .feed(41, [10.03, 64.0, 20.0], true)
            .expect("2s of no movement");
        assert_eq!(at, [10.03, 64.0, 20.0]);

        stuck.feed(42, [10.0, 64.0, 20.0], false);
        assert_eq!(
            stuck.feed(60, [10.0, 64.0, 20.0], true),
            None,
            "released input resets"
        );

        assert_eq!(
            stuck.feed(80, [10.0, 65.0, 20.0], true),
            None,
            "actual movement resets"
        );
    }
}
