//! The crafting dependency calculator: given target items, the recipes the
//! runtime knows, and stock (the inventory plus the chest index), work out
//! the missing raw items and the order to craft in. Multi-step item math is
//! where LLMs slip; this does it arithmetically and deterministically.

use crate::json::J;
use std::collections::BTreeMap;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CraftKind {
    Craft,
    Smelt,
    Brew,
    Other,
}

impl CraftKind {
    pub fn name(self) -> &'static str {
        match self {
            CraftKind::Craft => "craft",
            CraftKind::Smelt => "smelt",
            CraftKind::Brew => "brew",
            CraftKind::Other => "other",
        }
    }

    pub fn from(s: &str) -> Option<CraftKind> {
        match s {
            "craft" => Some(CraftKind::Craft),
            "smelt" => Some(CraftKind::Smelt),
            "brew" => Some(CraftKind::Brew),
            "other" => Some(CraftKind::Other),
            _ => None,
        }
    }
}

/// One recipe: what it makes, how many, and what it takes. The runtime loads
/// the game's own recipes; the scaffold ships the solver, not the database.
#[derive(Debug, Clone, PartialEq)]
pub struct Recipe {
    pub out: String,
    pub out_count: u32,
    pub kind: CraftKind,
    /// Where it's made: "inventory", "crafting_table", "furnace",
    /// "brewing_stand", and so on.
    pub station: String,
    pub inputs: Vec<(String, u32)>,
}

#[derive(Debug, Clone, PartialEq, Default)]
pub struct CraftDb {
    pub recipes: BTreeMap<String, Recipe>,
}

impl CraftDb {
    pub fn add(&mut self, recipe: Recipe) {
        self.recipes.insert(recipe.out.clone(), recipe);
    }

    pub fn get(&self, item: &str) -> Option<&Recipe> {
        self.recipes.get(item)
    }

    pub fn to_j(&self) -> J {
        J::Arr(
            self.recipes
                .values()
                .map(|r| {
                    J::obj(vec![
                        ("out", J::s(r.out.clone())),
                        ("out_count", J::n(r.out_count as f64)),
                        ("kind", J::s(r.kind.name())),
                        ("station", J::s(r.station.clone())),
                        (
                            "inputs",
                            J::Arr(
                                r.inputs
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

    pub fn from_j(v: &J) -> Result<CraftDb, String> {
        let mut db = CraftDb::default();
        for r in v.as_arr().ok_or_else(|| "expected an array".to_string())? {
            db.add(Recipe {
                out: r
                    .get("out")
                    .and_then(J::as_str)
                    .ok_or_else(|| "out".to_string())?
                    .to_string(),
                out_count: r.get("out_count").and_then(J::as_num).unwrap_or(1.0) as u32,
                kind: CraftKind::from(
                    r.get("kind")
                        .and_then(J::as_str)
                        .ok_or_else(|| "kind".to_string())?,
                )
                .ok_or_else(|| "bad kind".to_string())?,
                station: r
                    .get("station")
                    .and_then(J::as_str)
                    .unwrap_or("crafting_table")
                    .to_string(),
                inputs: r
                    .get("inputs")
                    .and_then(J::as_arr)
                    .ok_or_else(|| "inputs".to_string())?
                    .iter()
                    .map(|i| -> Result<(String, u32), String> {
                        Ok((
                            i.get("id")
                                .and_then(J::as_str)
                                .ok_or_else(|| "input id".to_string())?
                                .to_string(),
                            i.get("n").and_then(J::as_num).unwrap_or(1.0) as u32,
                        ))
                    })
                    .collect::<Result<Vec<_>, _>>()?,
            });
        }
        Ok(db)
    }
}

/// What the agent can already reach: inventory plus the chest index, merged
/// by item id.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct Stock {
    pub have: BTreeMap<String, u32>,
}

impl Stock {
    pub fn add(&mut self, item: &str, count: u32) {
        *self.have.entry(item.to_string()).or_insert(0) += count;
    }

    pub fn from_chest_entries(entries: &[(String, u32)]) -> Stock {
        let mut stock = Stock::default();
        for (id, n) in entries {
            stock.add(id, *n);
        }
        stock
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct Step {
    pub item: String,
    pub count: u32,
    pub kind: CraftKind,
    pub station: String,
    pub inputs: Vec<(String, u32)>,
}

#[derive(Debug, Clone, PartialEq, Default)]
pub struct Plan {
    /// Raw items the agent must go get, largest first.
    pub missing: Vec<(String, u32)>,
    /// The crafting order, leaves first: make planks before boats.
    pub order: Vec<Step>,
}

/// Plans `targets` against `stock`. Count math: a recipe makes `out_count`
/// per run, so `need` takes `ceil(need / out_count)` runs, and each input
/// scales by the run count. Stock depletes as steps consume it.
pub fn plan(db: &CraftDb, targets: &[(String, u32)], stock: &Stock) -> Result<Plan, String> {
    let mut p = Plan::default();
    let mut remaining = stock.have.clone();
    let mut missing: BTreeMap<String, u32> = BTreeMap::new();
    for (item, count) in targets {
        require(
            db,
            item,
            *count,
            &mut remaining,
            &mut missing,
            &mut p.order,
            &mut Vec::new(),
        )?;
    }
    p.missing = missing.into_iter().collect();
    p.missing.sort_by(|a, b| b.1.cmp(&a.1).then(a.0.cmp(&b.0)));
    Ok(p)
}

fn require(
    db: &CraftDb,
    item: &str,
    count: u32,
    remaining: &mut BTreeMap<String, u32>,
    missing: &mut BTreeMap<String, u32>,
    order: &mut Vec<Step>,
    visiting: &mut Vec<String>,
) -> Result<(), String> {
    // Consume what stock has, then craft or hunt for the rest.
    let have = remaining.entry(item.to_string()).or_insert(0);
    let need = count.saturating_sub(*have);
    *have = have.saturating_sub(count);
    if need == 0 {
        return Ok(());
    }
    if visiting.iter().any(|v| v == item) {
        return Err(format!("circular recipe at '{item}'"));
    }
    let Some(recipe) = db.get(item) else {
        *missing.entry(item.to_string()).or_insert(0) += need;
        return Ok(());
    };
    visiting.push(item.to_string());
    let runs = need.div_ceil(recipe.out_count.max(1));
    for (input, per_run) in &recipe.inputs {
        require(
            db,
            input,
            per_run.saturating_mul(runs),
            remaining,
            missing,
            order,
            visiting,
        )?;
    }
    visiting.pop();
    order.push(Step {
        item: item.to_string(),
        count: need,
        kind: recipe.kind,
        station: recipe.station.clone(),
        inputs: recipe.inputs.clone(),
    });
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn db() -> CraftDb {
        let mut db = CraftDb::default();
        db.add(Recipe {
            out: "oak_planks".into(),
            out_count: 4,
            kind: CraftKind::Craft,
            station: "inventory".into(),
            inputs: vec![("oak_log".into(), 1)],
        });
        db.add(Recipe {
            out: "oak_boat".into(),
            out_count: 1,
            kind: CraftKind::Craft,
            station: "crafting_table".into(),
            inputs: vec![("oak_planks".into(), 5)],
        });
        db.add(Recipe {
            out: "lead".into(),
            out_count: 1,
            kind: CraftKind::Craft,
            station: "crafting_table".into(),
            inputs: vec![("string".into(), 4), ("slime_ball".into(), 1)],
        });
        db.add(Recipe {
            out: "golden_apple".into(),
            out_count: 1,
            kind: CraftKind::Craft,
            station: "crafting_table".into(),
            inputs: vec![("apple".into(), 1), ("gold_ingot".into(), 8)],
        });
        db.add(Recipe {
            out: "awkward_potion".into(),
            out_count: 1,
            kind: CraftKind::Brew,
            station: "brewing_stand".into(),
            inputs: vec![("water_bottle".into(), 1), ("nether_wart".into(), 1)],
        });
        db.add(Recipe {
            out: "splash_potion_of_weakness".into(),
            out_count: 1,
            kind: CraftKind::Brew,
            station: "brewing_stand".into(),
            inputs: vec![("awkward_potion".into(), 1), ("gunpowder".into(), 1)],
        });
        db
    }

    fn stock() -> Stock {
        Stock::default()
    }

    fn targets() -> Vec<(String, u32)> {
        vec![
            ("oak_boat".into(), 2),
            ("lead".into(), 1),
            ("splash_potion_of_weakness".into(), 1),
            ("golden_apple".into(), 1),
        ]
    }

    #[test]
    fn computes_the_missing_raws_and_the_order() {
        let p = plan(&db(), &targets(), &stock()).unwrap();
        let missing: BTreeMap<String, u32> = p.missing.iter().cloned().collect();
        // 2 boats = 10 planks = 3 logs (ceil(10/4)); lead's string and slime;
        // apple and 8 gold; the potion chain to water bottle, wart, powder.
        assert_eq!(
            missing,
            BTreeMap::from([
                ("oak_log".into(), 3),
                ("string".into(), 4),
                ("slime_ball".into(), 1),
                ("apple".into(), 1),
                ("gold_ingot".into(), 8),
                ("water_bottle".into(), 1),
                ("nether_wart".into(), 1),
                ("gunpowder".into(), 1),
            ])
        );
        let names: Vec<&str> = p.order.iter().map(|s| s.item.as_str()).collect();
        // Planks are crafted before boats; the awkward potion before the splash.
        let planks = names.iter().position(|n| *n == "oak_planks").unwrap();
        let boat = names.iter().position(|n| *n == "oak_boat").unwrap();
        let awkward = names.iter().position(|n| *n == "awkward_potion").unwrap();
        let splash = names
            .iter()
            .position(|n| *n == "splash_potion_of_weakness")
            .unwrap();
        assert!(planks < boat);
        assert!(awkward < splash);
        assert_eq!(
            p.order
                .iter()
                .find(|s| s.item == "oak_planks")
                .unwrap()
                .count,
            10
        );
    }

    #[test]
    fn existing_stock_offsets_the_missing() {
        let mut s = Stock::default();
        s.add("oak_planks", 5);
        s.add("string", 4);
        let p = plan(&db(), &targets(), &s).unwrap();
        let missing: BTreeMap<String, u32> = p.missing.iter().cloned().collect();
        // 10 planks needed, 5 in stock: 5 more, so ceil(5/4) = 2 logs.
        assert_eq!(missing.get("oak_log"), Some(&2));
        assert!(!missing.contains_key("string"), "string already covered");
        let names: Vec<&str> = p.order.iter().map(|s| s.item.as_str()).collect();
        assert!(
            names.contains(&"oak_planks"),
            "still craft the other 5 planks"
        );
    }

    #[test]
    fn circular_recipes_are_an_error_not_a_hang() {
        let mut bad = CraftDb::default();
        bad.add(Recipe {
            out: "a".into(),
            out_count: 1,
            kind: CraftKind::Craft,
            station: "crafting_table".into(),
            inputs: vec![("b".into(), 1)],
        });
        bad.add(Recipe {
            out: "b".into(),
            out_count: 1,
            kind: CraftKind::Craft,
            station: "crafting_table".into(),
            inputs: vec![("a".into(), 1)],
        });
        assert!(plan(&bad, &[("a".into(), 1)], &stock()).is_err());
    }

    #[test]
    fn db_roundtrips_through_json() {
        let back = CraftDb::from_j(&db().to_j()).unwrap();
        assert_eq!(back, db());
    }
}
