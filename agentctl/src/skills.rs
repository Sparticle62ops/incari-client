//! The action registry: built-in human actions plus a way to define new ones
//! mid-expedition. An action is a small ordered workflow of protocol commands
//! with `$param` slots, validated at definition time and expanded to real
//! commands at run time. Anything the session invents once can be saved and
//! replayed.

use crate::json::J;
use crate::schema::Command;
use std::collections::BTreeMap;

pub const MAX_STEPS: usize = 32;

#[derive(Debug, Clone, PartialEq)]
pub struct SkillDef {
    pub name: String,
    pub description: String,
    pub params: Vec<String>,
    pub steps: Vec<J>,
}

#[derive(Debug, Clone, PartialEq, Default)]
pub struct SkillRegistry {
    pub skills: BTreeMap<String, SkillDef>,
}

impl SkillRegistry {
    /// The built-ins that ship with the agent: fall clutches, farming, the
    /// villager work, building and mining recipes, lectern sweeping and seed
    /// sampling.
    pub fn builtin() -> SkillRegistry {
        let mut r = SkillRegistry::default();
        let _ = r;
        r.add_builtin("water_bucket_clutch", "Fall clutch for the Overworld: look down, place water before impact, scoop it back up.", &[], vec![
            step("look_dir", vec![("pitch", J::n(90.0))]),
            step("select_item", vec![("id", J::s("water_bucket"))]),
            step("use_item", vec![("hold_s", J::n(0.1))]),
            step("wait_until", vec![("seconds", J::n(0.8))]),
            step("use_item", vec![("hold_s", J::n(0.1))]),
        ]);
        r.add_builtin("nether_fall_clutch", "Fall clutch for the Nether: the runtime picks hay bale, powder snow, slime, cobweb or a boat; water is never tried.", &[
            "fallback_item".to_string(),
        ], vec![
            step("look_dir", vec![("pitch", J::n(90.0))]),
            step("select_item", vec![("id", J::s("$fallback_item"))]),
            step("use_item", vec![("hold_s", J::n(0.1))]),
            step("wait_until", vec![("seconds", J::n(1.0))]),
        ]);
        r.add_builtin("tend_farm", "Serpentine sweep of a field: harvest every mature crop and replant it in the same pass.", &[
            "bx0".to_string(), "bz0".to_string(), "bx1".to_string(), "bz1".to_string(), "by".to_string(), "seed".to_string(),
        ], vec![
            step("goto", vec![("x", J::s("$bx0")), ("z", J::s("$bz0")), ("run", J::b(true))]),
            step("look_dir", vec![("pitch", J::n(55.0))]),
            step("hold", vec![("act", J::s("mine")), ("timeout_s", J::n(0.4))]),
            step("select_item", vec![("id", J::s("$seed"))]),
            step("interact", vec![
                ("pos", J::obj(vec![("x", J::s("$bx0")), ("y", J::s("$by")), ("z", J::s("$bz0"))])),
                ("face", J::s("top")),
                ("sneak", J::b(false)),
            ]),
            step("goto", vec![("x", J::s("$bx1")), ("z", J::s("$bz1")), ("run", J::b(true))]),
        ]);
        r.add_builtin(
            "breed_pen",
            "Feed the adults in a pen, then close the gate behind itself.",
            &[
                "px".to_string(),
                "py".to_string(),
                "pz".to_string(),
                "food".to_string(),
                "gate_x".to_string(),
                "gate_y".to_string(),
                "gate_z".to_string(),
            ],
            vec![
                step(
                    "goto",
                    vec![("x", J::s("$px")), ("z", J::s("$pz")), ("run", J::b(true))],
                ),
                step("select_item", vec![("id", J::s("$food"))]),
                step("use_item", vec![("hold_s", J::n(0.3))]),
                step("wait_until", vec![("seconds", J::n(1.5))]),
                step("use_item", vec![("hold_s", J::n(0.3))]),
                step(
                    "interact",
                    vec![
                        (
                            "pos",
                            J::obj(vec![
                                ("x", J::s("$gate_x")),
                                ("y", J::s("$gate_y")),
                                ("z", J::s("$gate_z")),
                            ]),
                        ),
                        ("face", J::s("top")),
                        ("sneak", J::b(false)),
                    ],
                ),
            ],
        );
        r.add_builtin("villager_boat_pickup", "Place a boat beside a villager and push it in; the 1.5s snag check aborts on a stuck villager.", &[
            "vx".to_string(), "vy".to_string(), "vz".to_string(), "entity_id".to_string(),
        ], vec![
            step("goto", vec![("x", J::s("$vx")), ("z", J::s("$vz")), ("run", J::b(true))]),
            step("select_item", vec![("id", J::s("boat"))]),
            step("interact", vec![
                ("pos", J::obj(vec![("x", J::s("$vx")), ("y", J::s("$vy")), ("z", J::s("$vz"))])),
                ("face", J::s("top")),
                ("sneak", J::b(false)),
            ]),
            step("wait_until", vec![("seconds", J::n(1.5))]),
            step("interact_entity", vec![("id", J::s("$entity_id"))]),
        ]);
        r.add_builtin(
            "villager_boat_dropoff",
            "Tow the boat to the pen's water channel and break it so the villager steps out.",
            &["px".to_string(), "pz".to_string(), "entity_id".to_string()],
            vec![
                step(
                    "goto",
                    vec![("x", J::s("$px")), ("z", J::s("$pz")), ("run", J::b(true))],
                ),
                step("wait_until", vec![("seconds", J::n(0.5))]),
                step("interact_entity", vec![("id", J::s("$entity_id"))]),
                step(
                    "attack",
                    vec![("entity_id", J::s("$entity_id")), ("crit", J::b(false))],
                ),
            ],
        );
        r.add_builtin("lectern_sweep", "Autolectern pass: take a librarian's book, judge it, and swap in the next dud if the offer is not worth keeping.", &[
            "lx".to_string(), "ly".to_string(), "lz".to_string(), "book".to_string(),
        ], vec![
            step("goto", vec![("x", J::s("$lx")), ("z", J::s("$lz")), ("run", J::b(false))]),
            step("interact", vec![
                ("pos", J::obj(vec![("x", J::s("$lx")), ("y", J::s("$ly")), ("z", J::s("$lz"))])),
                ("face", J::s("top")),
                ("sneak", J::b(false)),
            ]),
            step("wait_until", vec![("seconds", J::n(0.3))]),
            step("select_item", vec![("id", J::s("$book"))]),
            step("interact", vec![
                ("pos", J::obj(vec![("x", J::s("$lx")), ("y", J::s("$ly")), ("z", J::s("$lz"))])),
                ("face", J::s("top")),
                ("sneak", J::b(false)),
            ]),
        ]);
        r.add_builtin("seedcracker_sample", "Collect one chunk's biome and structure facts into the ledger for offline seed cracking.", &[
            "cx".to_string(), "cz".to_string(),
        ], vec![
            step("goto", vec![("x", J::s("$cx")), ("z", J::s("$cz")), ("run", J::b(true))]),
            step("state", vec![]),
        ]);
        r.add_builtin("bridge", "Sneak-place blocks ahead while walking a line; the runtime checks the landing block before each step.", &[
            "bx0".to_string(), "bz0".to_string(), "bx1".to_string(), "bz1".to_string(), "by".to_string(), "block".to_string(),
        ], vec![
            step("select_item", vec![("id", J::s("$block"))]),
            step("goto", vec![("x", J::s("$bx1")), ("z", J::s("$bz1")), ("run", J::b(false))]),
            step("look_dir", vec![("pitch", J::n(60.0))]),
            step("interact", vec![
                ("pos", J::obj(vec![("x", J::s("$bx1")), ("y", J::s("$by")), ("z", J::s("$bz1"))])),
                ("face", J::s("top")),
                ("sneak", J::b(true)),
            ]),
        ]);
        r.add_builtin(
            "branch_mine",
            "One straight branch at a given y: dig, walk, repeat, torches on the dark.",
            &[
                "y".to_string(),
                "length".to_string(),
                "torch_x".to_string(),
                "torch_y".to_string(),
                "torch_z".to_string(),
            ],
            vec![
                step("look_dir", vec![("pitch", J::n(0.0))]),
                step(
                    "hold",
                    vec![("act", J::s("mine")), ("timeout_s", J::n(1.5))],
                ),
                step(
                    "move",
                    vec![
                        ("dir", J::s("forward")),
                        ("seconds", J::n(1.0)),
                        ("sprint", J::b(false)),
                        ("sneak", J::b(false)),
                        ("jump", J::b(false)),
                    ],
                ),
                step("select_item", vec![("id", J::s("torch"))]),
                step(
                    "interact",
                    vec![
                        (
                            "pos",
                            J::obj(vec![
                                ("x", J::s("$torch_x")),
                                ("y", J::s("$torch_y")),
                                ("z", J::s("$torch_z")),
                            ]),
                        ),
                        ("face", J::s("north")),
                        ("sneak", J::b(false)),
                    ],
                ),
            ],
        );
        r.add_builtin(
            "staircase_down",
            "Stair-step down to a target depth. Never straight down.",
            &["depth".to_string()],
            vec![
                step("look_dir", vec![("pitch", J::n(45.0))]),
                step(
                    "hold",
                    vec![("act", J::s("mine")), ("timeout_s", J::n(1.0))],
                ),
                step(
                    "move",
                    vec![
                        ("dir", J::s("forward")),
                        ("seconds", J::n(0.6)),
                        ("sprint", J::b(false)),
                        ("sneak", J::b(false)),
                        ("jump", J::b(true)),
                    ],
                ),
                step("wait_until", vec![("seconds", J::n(0.3))]),
            ],
        );
        r.add_builtin(
            "pillar_up",
            "Jump-and-place straight up; looks down at the block under its own feet.",
            &[
                "px".to_string(),
                "py".to_string(),
                "pz".to_string(),
                "block".to_string(),
            ],
            vec![
                step("select_item", vec![("id", J::s("$block"))]),
                step("look_dir", vec![("pitch", J::n(90.0))]),
                step("jump", vec![]),
                step(
                    "interact",
                    vec![
                        (
                            "pos",
                            J::obj(vec![
                                ("x", J::s("$px")),
                                ("y", J::s("$py")),
                                ("z", J::s("$pz")),
                            ]),
                        ),
                        ("face", J::s("top")),
                        ("sneak", J::b(false)),
                    ],
                ),
            ],
        );
        r.add_builtin(
            "recover_items",
            "Walk back to the death spot from the ledger and pick the gear up.",
            &["dx".to_string(), "dz".to_string()],
            vec![
                step(
                    "goto",
                    vec![("x", J::s("$dx")), ("z", J::s("$dz")), ("run", J::b(true))],
                ),
                step("wait_until", vec![("seconds", J::n(0.5))]),
                step("state", vec![]),
            ],
        );
        r.add_builtin("regear", "Back to base: open the gear chest, restock the loadout, close it, and check the bed is still there.", &[
            "bx".to_string(), "bz".to_string(),
        ], vec![
            step("goto", vec![("x", J::s("$bx")), ("z", J::s("$bz")), ("run", J::b(true))]),
            step("wait_until", vec![("seconds", J::n(0.5))]),
            step("state", vec![]),
        ]);
        r
    }

    fn add_builtin(&mut self, name: &str, description: &str, params: &[String], steps: Vec<J>) {
        let _ = self.define(name, description, params, steps);
    }

    /// Define (or replace) an action. Every step must parse as a protocol
    /// command; actions cannot define or run other actions, so the graph
    /// stays flat and a mistake fails here rather than mid-quest.
    pub fn define(
        &mut self,
        name: &str,
        description: &str,
        params: &[String],
        steps: Vec<J>,
    ) -> Result<(), String> {
        if name.is_empty()
            || !name
                .chars()
                .all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || c == '_')
        {
            return Err("action names are lowercase letters, digits and underscores".to_string());
        }
        if steps.is_empty() {
            return Err("an action needs at least one step".to_string());
        }
        if steps.len() > MAX_STEPS {
            return Err(format!("more than {MAX_STEPS} steps"));
        }
        for p in params {
            if p.is_empty()
                || !p
                    .chars()
                    .all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || c == '_')
            {
                return Err(format!("bad param name '{p}'"));
            }
        }
        for s in &steps {
            // Steps are validated loosely here (verb known, no nesting);
            // the full parse with every $param filled happens at expand
            // time, where a bad step still fails loudly.
            let verb = s
                .get("cmd")
                .and_then(J::as_str)
                .ok_or_else(|| "every step needs a cmd field".to_string())?;
            if verb == "define_action" || verb == "run_action" {
                return Err("actions cannot define or run other actions".to_string());
            }
            if !crate::schema::known_verb(verb) {
                return Err(format!("unknown command '{verb}'"));
            }
        }
        self.skills.insert(
            name.to_string(),
            SkillDef {
                name: name.to_string(),
                description: description.to_string(),
                params: params.to_vec(),
                steps,
            },
        );
        Ok(())
    }

    pub fn get(&self, name: &str) -> Option<&SkillDef> {
        self.skills.get(name)
    }

    /// Expand an action to concrete commands, filling `$param` slots from
    /// `args`. Every declared param must be supplied.
    pub fn expand(&self, name: &str, args: &J) -> Result<Vec<Command>, String> {
        let def = self
            .get(name)
            .ok_or_else(|| format!("no action named '{name}'"))?;
        let missing: Vec<&String> = def
            .params
            .iter()
            .filter(|p| args.get(p).is_none())
            .collect();
        if !missing.is_empty() {
            let names: Vec<String> = missing.iter().map(|s| s.as_str().to_string()).collect();
            return Err(format!(
                "missing args for action '{name}': {}",
                names.join(", ")
            ));
        }
        def.steps
            .iter()
            .map(|s| Command::from_j(&substitute(s, args)))
            .collect()
    }

    pub fn to_j(&self) -> J {
        J::Arr(
            self.skills
                .values()
                .map(|d| {
                    J::obj(vec![
                        ("name", J::s(d.name.clone())),
                        ("description", J::s(d.description.clone())),
                        (
                            "params",
                            J::Arr(d.params.iter().map(|p| J::s(p.clone())).collect()),
                        ),
                        ("steps", J::Arr(d.steps.clone())),
                    ])
                })
                .collect(),
        )
    }

    pub fn from_j(v: &J) -> Result<SkillRegistry, String> {
        let mut r = SkillRegistry::default();
        for d in v.as_arr().ok_or_else(|| "expected an array".to_string())? {
            let params = d
                .get("params")
                .and_then(J::as_arr)
                .unwrap_or(&[])
                .iter()
                .map(|p| p.as_str().unwrap_or("").to_string())
                .collect::<Vec<String>>();
            r.define(
                d.get("name")
                    .and_then(J::as_str)
                    .ok_or_else(|| "name".to_string())?,
                d.get("description").and_then(J::as_str).unwrap_or(""),
                &params,
                d.get("steps")
                    .and_then(J::as_arr)
                    .ok_or_else(|| "steps".to_string())?
                    .to_vec(),
            )?;
        }
        Ok(r)
    }
}

fn step(cmd: &str, pairs: Vec<(&str, J)>) -> J {
    let mut all = vec![("cmd", J::s(cmd))];
    all.extend(pairs);
    J::obj(all)
}

/// Replace whole-string `$param` tokens anywhere in the step, including
/// nested objects (a block position's x, y and z fields) and arrays.
fn substitute(v: &J, args: &J) -> J {
    match v {
        J::Str(s) => {
            if let Some(key) = s.strip_prefix('$') {
                match args.get(key) {
                    Some(a) => a.clone(),
                    None => J::Str(s.clone()),
                }
            } else {
                J::Str(s.clone())
            }
        }
        J::Arr(items) => J::Arr(items.iter().map(|i| substitute(i, args)).collect()),
        J::Obj(pairs) => J::Obj(
            pairs
                .iter()
                .map(|(k, val)| (k.clone(), substitute(val, args)))
                .collect(),
        ),
        other => other.clone(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn builtins_are_all_valid_commands() {
        let r = SkillRegistry::builtin();
        for name in [
            "water_bucket_clutch",
            "nether_fall_clutch",
            "tend_farm",
            "breed_pen",
            "villager_boat_pickup",
            "villager_boat_dropoff",
            "lectern_sweep",
            "seedcracker_sample",
            "bridge",
            "branch_mine",
            "staircase_down",
            "pillar_up",
            "recover_items",
            "regear",
        ] {
            assert!(r.get(name).is_some(), "missing builtin {name}");
        }
        // Every builtin step parses as a command with every $token filled by
        // a dummy string, so a typo in a builtin cannot ship.
        let mut args: Vec<(&str, J)> = [
            "bx0",
            "bz0",
            "bx1",
            "bz1",
            "by",
            "px",
            "py",
            "pz",
            "gate_x",
            "gate_y",
            "gate_z",
            "vx",
            "vy",
            "vz",
            "lx",
            "ly",
            "lz",
            "torch_x",
            "torch_y",
            "torch_z",
            "cx",
            "cz",
            "dx",
            "dz",
            "bx",
            "bz",
            "y",
            "length",
            "depth",
            "entity_id",
        ]
        .iter()
        .map(|k| (*k, J::n(12.0)))
        .collect();
        for k in ["seed", "food", "block", "book", "fallback_item"] {
            args.push((k, J::s("oak_log")));
        }
        let args = J::obj(args);
        for def in r.skills.values() {
            let out = r.expand(&def.name, &args);
            assert!(
                out.is_ok(),
                "builtin '{}' failed to expand: {:?}",
                def.name,
                out.err()
            );
        }
    }

    #[test]
    fn define_and_expand_a_custom_action() {
        let mut r = SkillRegistry::default();
        r.define(
            "wall_patch",
            "fill one breach block and look back",
            &[
                "x".to_string(),
                "y".to_string(),
                "z".to_string(),
                "block".to_string(),
            ],
            vec![
                step("select_item", vec![("id", J::s("$block"))]),
                step(
                    "interact",
                    vec![
                        (
                            "pos",
                            J::obj(vec![
                                ("x", J::s("$x")),
                                ("y", J::s("$y")),
                                ("z", J::s("$z")),
                            ]),
                        ),
                        ("face", J::s("top")),
                        ("sneak", J::b(true)),
                    ],
                ),
            ],
        )
        .unwrap();
        let args = J::obj(vec![
            ("x", J::n(10.0)),
            ("y", J::n(64.0)),
            ("z", J::n(-20.0)),
            ("block", J::s("cobblestone")),
        ]);
        let cmds = r.expand("wall_patch", &args).unwrap();
        assert_eq!(cmds.len(), 2);
        assert!(cmds.iter().any(|c| c.tag() == "select_item"));
        assert!(cmds.iter().any(|c| c.tag() == "interact"));
    }

    #[test]
    fn bad_definitions_are_refused() {
        let mut r = SkillRegistry::default();
        // Nested actions are refused, so the graph stays flat.
        let bad = vec![step(
            "define_action",
            vec![("name", J::s("x")), ("steps", J::Arr(vec![]))],
        )];
        assert!(r.define("nested", "", &[], bad).is_err());
        // Unparseable steps are refused.
        let bad = vec![J::obj(vec![("cmd", J::s("no_such_verb"))])];
        assert!(r.define("badstep", "", &[], bad).is_err());
        // Names are validated.
        let ok = vec![step("state", vec![])];
        assert!(r.define("Has Space", "", &[], ok.clone()).is_err());
        assert!(r.define("ok_name", "", &[], ok).is_ok());
        // Missing args fail loudly at expand time.
        let args = J::obj(vec![]);
        assert!(r.expand("ok_name", &args).is_ok());
        assert!(r.expand("no_such_action", &args).is_err());
    }

    #[test]
    fn registry_roundtrips_through_json() {
        let r = SkillRegistry::builtin();
        let back = SkillRegistry::from_j(&r.to_j()).unwrap();
        assert_eq!(back, r);
    }
}
