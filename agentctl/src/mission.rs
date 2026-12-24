//! Long-range expedition rules: straight-line travel into fresh chunks, the
//! night bunker rule, the biome targets, and the villager extraction
//! preference. This is the mission config the agent reads and the notes it
//! plays by; the runtime loads it as config, the same shape the client
//! stores.

use crate::json::J;

#[derive(Debug, Clone, PartialEq)]
pub struct MissionConfig {
    /// The base's coordinates, kept for distance checks only.
    pub base: [f64; 3],
    /// The heading to travel on, in the game's yaw degrees.
    pub heading_yaw: f32,
    /// Travel straight out into fresh chunks at least this far.
    pub min_blocks: f64,
    /// ...and no further than this before turning to the next objective.
    pub max_blocks: f64,
    /// Biomes to seek for villages, in order.
    pub village_biomes: Vec<String>,
    /// Biomes to seek for igloos, in order. Igloo basements are 50%: a
    /// villager, a zombie villager and the curing supplies, all in one.
    pub igloo_biomes: Vec<String>,
    /// Biomes to route around, never sweep through.
    pub avoid_biomes: Vec<String>,
    pub night: NightRule,
    pub extraction: ExtractionPreference,
}

#[derive(Debug, Clone, PartialEq)]
pub struct NightRule {
    /// Past this distance from base, night means a bunker, never a walk
    /// home.
    pub bunker_min_dist: f64,
    pub night_minutes: f64,
}

/// How to bring villagers home, in preference order. A sealed nether tunnel
/// is fast and keeps the villagers out of sight; the ghast tow is the
/// flexible fallback; the overland boat tow is for flat or water routes.
#[derive(Debug, Clone, PartialEq)]
pub enum ExtractionPreference {
    NetherTunnel {
        min_len: f64,
        max_len: f64,
        y_min: i32,
        y_max: i32,
        hide_portal_after: bool,
    },
    HappyGhastBoat,
    OverlandBoat,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum NightPlan {
    Continue,
    /// Seal into a lit 2x2 underground bunker until morning. Sleeping in a
    /// travel bed is never part of it: the base bed stays the respawn.
    Bunker,
    HeadHome,
}

pub fn night_plan(cfg: &MissionConfig, dist_from_base: f64, is_night: bool) -> NightPlan {
    if !is_night {
        NightPlan::Continue
    } else if dist_from_base > cfg.night.bunker_min_dist {
        NightPlan::Bunker
    } else {
        NightPlan::HeadHome
    }
}

impl MissionConfig {
    /// The mission's plain-language rules, for the agent's notes. These are
    /// the rules it plays by on a 1,000+ block expedition.
    pub fn expedition_notes(&self) -> Vec<String> {
        let notes = vec![
            format!(
                "Travel straight out on heading {} into fresh chunks; work the band {}-{} blocks from base instead of spiraling near it.",
                self.heading_yaw, self.min_blocks, self.max_blocks
            ),
            format!(
                "Seek villages in: {}. Seek igloos in: {} (half have a basement holding a villager, a zombie villager and the curing supplies).",
                self.village_biomes.join(", "),
                self.igloo_biomes.join(", ")
            ),
            format!(
                "Route around, never sweep through: {}.",
                self.avoid_biomes.join(", ")
            ),
            format!(
                "Night beyond {} blocks from base: seal into a lit 2x2 underground bunker for the ~{}-minute night. Never sleep in a travel bed; the base bed stays the respawn. Come home only within {} blocks.",
                self.night.bunker_min_dist, self.night.night_minutes, self.night.bunker_min_dist
            ),
            match &self.extraction {
                ExtractionPreference::NetherTunnel { min_len, max_len, y_min, y_max, hide_portal_after } => {
                    format!(
                        "Villager extraction prefers a sealed nether tunnel: {}-{} blocks at y {}-{},{} the destination portal afterward.",
                        min_len, max_len, y_min, y_max,
                        if *hide_portal_after { " then hide or break" } else { " leaving" }
                    )
                }
                ExtractionPreference::HappyGhastBoat => {
                    "Villager extraction prefers a Happy Ghast towing a two-seat boat, when one is available.".into()
                }
                ExtractionPreference::OverlandBoat => {
                    "Villager extraction prefers an overland boat tow, flat or water routes only.".into()
                }
            },
            "Backup when expeditions keep dying: any naturally spawned zombie underground or at night has a 5% chance to be a zombie villager. Trap two in boats and cure them; that skips the expedition entirely.".to_string(),
        ];
        notes
    }

    pub fn to_j(&self) -> J {
        let extraction = match &self.extraction {
            ExtractionPreference::NetherTunnel {
                min_len,
                max_len,
                y_min,
                y_max,
                hide_portal_after,
            } => J::obj(vec![
                ("kind", J::s("nether_tunnel")),
                ("min_len", J::n(*min_len)),
                ("max_len", J::n(*max_len)),
                ("y_min", J::n(*y_min as f64)),
                ("y_max", J::n(*y_max as f64)),
                ("hide_portal_after", J::b(*hide_portal_after)),
            ]),
            ExtractionPreference::HappyGhastBoat => {
                J::obj(vec![("kind", J::s("happy_ghast_boat"))])
            }
            ExtractionPreference::OverlandBoat => J::obj(vec![("kind", J::s("overland_boat"))]),
        };
        J::obj(vec![
            ("base", J::Arr(self.base.iter().map(|b| J::n(*b)).collect())),
            ("heading_yaw", J::n(self.heading_yaw as f64)),
            ("min_blocks", J::n(self.min_blocks)),
            ("max_blocks", J::n(self.max_blocks)),
            ("village_biomes", strs_j(&self.village_biomes)),
            ("igloo_biomes", strs_j(&self.igloo_biomes)),
            ("avoid_biomes", strs_j(&self.avoid_biomes)),
            (
                "night",
                J::obj(vec![
                    ("bunker_min_dist", J::n(self.night.bunker_min_dist)),
                    ("night_minutes", J::n(self.night.night_minutes)),
                ]),
            ),
            ("extraction", extraction),
        ])
    }

    pub fn from_j(v: &J) -> Result<MissionConfig, String> {
        let base: Vec<f64> = v
            .get("base")
            .and_then(J::as_arr)
            .ok_or_else(|| "base".to_string())?
            .iter()
            .map(|b| b.as_num().ok_or_else(|| "base is not numbers".to_string()))
            .collect::<Result<Vec<_>, _>>()?;
        let night = v.get("night").ok_or_else(|| "night".to_string())?;
        let extraction = match v
            .get("extraction")
            .and_then(|e| e.get("kind"))
            .and_then(J::as_str)
            .ok_or_else(|| "extraction".to_string())?
        {
            "nether_tunnel" => {
                let e = v.get("extraction").unwrap();
                ExtractionPreference::NetherTunnel {
                    min_len: num(e, "min_len")?,
                    max_len: num(e, "max_len")?,
                    y_min: num(e, "y_min")? as i32,
                    y_max: num(e, "y_max")? as i32,
                    hide_portal_after: e
                        .get("hide_portal_after")
                        .and_then(J::as_bool)
                        .unwrap_or(true),
                }
            }
            "happy_ghast_boat" => ExtractionPreference::HappyGhastBoat,
            "overland_boat" => ExtractionPreference::OverlandBoat,
            k => return Err(format!("bad extraction '{k}'")),
        };
        Ok(MissionConfig {
            base: [
                base.first().copied().unwrap_or(0.0),
                base.get(1).copied().unwrap_or(0.0),
                base.get(2).copied().unwrap_or(0.0),
            ],
            heading_yaw: num(v, "heading_yaw")? as f32,
            min_blocks: num(v, "min_blocks")?,
            max_blocks: num(v, "max_blocks")?,
            village_biomes: str_list(v, "village_biomes")?,
            igloo_biomes: str_list(v, "igloo_biomes")?,
            avoid_biomes: str_list(v, "avoid_biomes")?,
            night: NightRule {
                bunker_min_dist: num(night, "bunker_min_dist")?,
                night_minutes: num(night, "night_minutes")?,
            },
            extraction,
        })
    }
}

fn strs_j(list: &[String]) -> J {
    J::Arr(list.iter().map(|s| J::s(s.clone())).collect())
}

fn str_list(v: &J, k: &str) -> Result<Vec<String>, String> {
    v.get(k)
        .and_then(J::as_arr)
        .ok_or_else(|| k.to_string())?
        .iter()
        .map(|b| {
            b.as_str()
                .map(String::from)
                .ok_or_else(|| format!("'{k}' is not strings"))
        })
        .collect()
}

fn num(v: &J, k: &str) -> Result<f64, String> {
    v.get(k)
        .and_then(J::as_num)
        .ok_or(format!("'{k}' is not a number"))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn config() -> MissionConfig {
        MissionConfig {
            base: [100.0, 64.0, 100.0],
            heading_yaw: 225.0,
            min_blocks: 1000.0,
            max_blocks: 1500.0,
            village_biomes: vec![
                "plains".into(),
                "meadow".into(),
                "desert".into(),
                "savanna".into(),
                "taiga".into(),
                "snowy_plains".into(),
            ],
            igloo_biomes: vec![
                "snowy_plains".into(),
                "snowy_taiga".into(),
                "snowy_slopes".into(),
            ],
            avoid_biomes: vec![
                "ocean".into(),
                "jungle".into(),
                "swamp".into(),
                "dark_forest".into(),
            ],
            night: NightRule {
                bunker_min_dist: 250.0,
                night_minutes: 7.0,
            },
            extraction: ExtractionPreference::NetherTunnel {
                min_len: 125.0,
                max_len: 250.0,
                y_min: 115,
                y_max: 120,
                hide_portal_after: true,
            },
        }
    }

    #[test]
    fn night_past_the_radius_means_bunker_not_home() {
        let cfg = config();
        assert_eq!(night_plan(&cfg, 300.0, true), NightPlan::Bunker);
        assert_eq!(night_plan(&cfg, 251.0, true), NightPlan::Bunker);
        assert_eq!(night_plan(&cfg, 100.0, true), NightPlan::HeadHome);
        assert_eq!(night_plan(&cfg, 300.0, false), NightPlan::Continue);
    }

    #[test]
    fn notes_carry_the_rules() {
        let notes = config().expedition_notes().join("\n");
        assert!(notes.contains("1000-1500"));
        assert!(notes.contains("snowy_plains, snowy_taiga, snowy_slopes"));
        assert!(
            notes.contains("Route around, never sweep through: ocean, jungle, swamp, dark_forest")
        );
        assert!(notes.contains("2x2 underground bunker"));
        assert!(notes.contains("Never sleep in a travel bed"));
        assert!(notes.contains("y 115-120"));
        assert!(notes.contains("then hide or break"));
        assert!(notes.contains("5% chance to be a zombie villager"));
        assert!(notes.contains("Trap two in boats and cure them"));
    }

    #[test]
    fn config_roundtrips() {
        let cfg = config();
        let back = MissionConfig::from_j(&cfg.to_j()).unwrap();
        assert_eq!(back, cfg);
    }
}
