//! The perception snapshot: what the agent sees, one compact JSON object per
//! step. Deltas carry only what changed since the previous snapshot, so an
//! LLM turn spends tokens on what is new, not on re-reading the world.

use crate::json::J;
use crate::schema::{BlockPos, Face};

#[derive(Debug, Clone, PartialEq)]
pub struct ItemStack {
    /// (enchant id, level), when the item carries any.
    pub enchants: Vec<(String, u8)>,
    /// Potion type for tipped arrows and potions, when any.
    pub potion: Option<String>,
    pub id: String,
    pub count: u32,
    /// (left, max); `None` for items that don't wear.
    pub durability: Option<(u16, u16)>,
}

impl ItemStack {
    pub fn new(id: impl Into<String>, count: u32) -> ItemStack {
        ItemStack {
            id: id.into(),
            count,
            durability: None,
            enchants: Vec::new(),
            potion: None,
        }
    }

    pub fn with_durability(mut self, left: u16, max: u16) -> ItemStack {
        self.durability = Some((left, max));
        self
    }

    fn to_j(&self) -> J {
        let mut pairs = vec![
            ("id", J::s(self.id.clone())),
            ("count", J::n(self.count as f64)),
        ];
        if let Some((left, max)) = self.durability {
            pairs.push(("dur", J::n(left as f64)));
            pairs.push(("dur_max", J::n(max as f64)));
        }
        if !self.enchants.is_empty() {
            pairs.push((
                "enchants",
                J::Arr(
                    self.enchants
                        .iter()
                        .map(|(e, lvl)| {
                            J::obj(vec![("id", J::s(e.clone())), ("lvl", J::n(*lvl as f64))])
                        })
                        .collect(),
                ),
            ));
        }
        if let Some(p) = &self.potion {
            pairs.push(("potion", J::s(p.clone())));
        }
        J::obj(pairs)
    }

    pub fn from_j(v: &J) -> Result<ItemStack, String> {
        Ok(ItemStack {
            id: v
                .get("id")
                .and_then(J::as_str)
                .ok_or_else(|| "item id".to_string())?
                .to_string(),
            enchants: Vec::new(),
            potion: None,
            count: v.get("count").and_then(J::as_num).unwrap_or(1.0) as u32,
            durability: match (
                v.get("dur").and_then(J::as_num),
                v.get("dur_max").and_then(J::as_num),
            ) {
                (Some(a), Some(b)) => Some((a as u16, b as u16)),
                _ => None,
            },
        })
    }
}

/// The player's own body: health, hunger, air and what is hurting it.
#[derive(Debug, Clone, PartialEq)]
pub struct Vitals {
    /// Melee charge meter, 0..1: 1.0 means a full-cooldown swing is ready.
    pub attack_cooldown: f32,
    /// "overworld", "nether" or "end": decides which fall clutch runs.
    pub dimension: String,
    /// How far this fall has already dropped, in blocks.
    pub fall_dist: f32,
    pub hp: f32,
    pub max_hp: f32,
    pub food: u8,
    pub saturation: f32,
    pub air_bubbles: u8,
    pub armor_points: u8,
    pub on_fire: bool,
    pub in_lava: bool,
    pub drowning: bool,
    pub in_powder_snow: bool,
    pub frozen_ticks: u16,
}

impl Vitals {
    fn to_j(&self) -> J {
        J::obj(vec![
            ("hp", J::n(round(self.hp as f64, 0.5))),
            ("max_hp", J::n(self.max_hp as f64)),
            ("food", J::n(self.food as f64)),
            ("saturation", J::n(round(self.saturation as f64, 0.5))),
            ("air", J::n(self.air_bubbles as f64)),
            ("armor", J::n(self.armor_points as f64)),
            ("on_fire", J::b(self.on_fire)),
            ("in_lava", J::b(self.in_lava)),
            ("drowning", J::b(self.drowning)),
            ("powder_snow", J::b(self.in_powder_snow)),
            ("frozen_ticks", J::n(self.frozen_ticks as f64)),
            (
                "attack_cooldown",
                J::n(round(self.attack_cooldown as f64, 0.1)),
            ),
            ("dimension", J::s(self.dimension.clone())),
            ("fall_dist", J::n(round(self.fall_dist as f64, 0.5))),
        ])
    }
}

/// Where the body is and what it is doing.
/// A sound the client heard recently, with a rough bearing (degrees, where 0
/// is the agent's own facing) and distance. Hearing what is behind you is
/// half of vanilla survival.
#[derive(Debug, Clone, PartialEq)]
pub struct SoundEvent {
    pub name: String,
    pub bearing_deg: f32,
    pub dist: f32,
}

impl SoundEvent {
    fn to_j(&self) -> J {
        J::obj(vec![
            ("name", J::s(self.name.clone())),
            ("bearing", J::n(round(self.bearing_deg as f64, 1.0))),
            ("dist", J::n(round(self.dist as f64, 0.5))),
        ])
    }
}

/// The per-mob state flag that changes the fight: a creeper's fuse countdown,
/// a skeleton drawing its bow, an enderman being stared at.
#[derive(Debug, Clone, PartialEq)]
pub enum ThreatState {
    None,
    /// Fuse countdown in seconds.
    CreeperFuse(f32),
    SkeletonDraw,
    EndermanStare,
    SpiderClimbing,
    DrownedTrident,
    AxeWielder,
}

impl ThreatState {
    fn to_j(&self) -> J {
        match self {
            ThreatState::None => J::s("none"),
            ThreatState::CreeperFuse(s) => J::obj(vec![("creeper_fuse", J::n(*s as f64))]),
            ThreatState::SkeletonDraw => J::s("skeleton_draw"),
            ThreatState::EndermanStare => J::s("enderman_stare"),
            ThreatState::SpiderClimbing => J::s("spider_climbing"),
            ThreatState::DrownedTrident => J::s("drowned_trident"),
            ThreatState::AxeWielder => J::s("axe_wielder"),
        }
    }
}

/// One nearby hostile, already sorted by danger.
#[derive(Debug, Clone, PartialEq)]
pub struct Threat {
    pub id: u64,
    pub kind: String,
    pub dist: f32,
    pub can_see: bool,
    pub state: ThreatState,
}

impl Threat {
    fn to_j(&self) -> J {
        J::obj(vec![
            ("id", J::n(self.id as f64)),
            ("kind", J::s(self.kind.clone())),
            ("dist", J::n(round(self.dist as f64, 0.5))),
            ("can_see", J::b(self.can_see)),
            ("state", self.state.to_j()),
        ])
    }
}

/// An arrow or trident in the air, for the dodge reflex.
#[derive(Debug, Clone, PartialEq)]
pub struct Projectile {
    pub kind: String,
    pub pos: [f32; 3],
    pub vel: [f32; 3],
}

impl Projectile {
    fn to_j(&self) -> J {
        J::obj(vec![
            ("kind", J::s(self.kind.clone())),
            (
                "pos",
                J::Arr(self.pos.iter().map(|v| J::n(*v as f64)).collect()),
            ),
            (
                "vel",
                J::Arr(self.vel.iter().map(|v| J::n(*v as f64)).collect()),
            ),
        ])
    }
}

/// What a villager trading screen is showing: inputs, output, and how many
/// uses are left on the offer.
#[derive(Debug, Clone, PartialEq)]
pub struct TradeUi {
    pub inputs: Vec<ItemStack>,
    pub output: Option<ItemStack>,
    pub uses: u32,
    pub max_uses: u32,
}

impl TradeUi {
    fn to_j(&self) -> J {
        J::obj(vec![
            (
                "inputs",
                J::Arr(self.inputs.iter().map(|i| i.to_j()).collect()),
            ),
            ("output", item_j(&self.output)),
            ("uses", J::n(self.uses as f64)),
            ("max_uses", J::n(self.max_uses as f64)),
        ])
    }
}

/// One block looked at closely, with its block-state properties (facing,
/// half, age, open, waterlogged, and so on).
#[derive(Debug, Clone, PartialEq)]
pub struct InspectedBlock {
    pub pos: BlockPos,
    pub id: String,
    pub props: Vec<(String, String)>,
}

impl InspectedBlock {
    fn to_j(&self) -> J {
        J::obj(vec![
            ("x", J::n(self.pos.x as f64)),
            ("y", J::n(self.pos.y as f64)),
            ("z", J::n(self.pos.z as f64)),
            ("id", J::s(self.id.clone())),
            (
                "props",
                J::obj(
                    self.props
                        .iter()
                        .map(|(k, v)| (k.as_str(), J::s(v.clone())))
                        .collect(),
                ),
            ),
        ])
    }
}

/// The modal screens that change what input means at all: on any of these,
/// movement keys do nothing and the runner stops before it acts.
pub fn is_modal(kind: &str) -> bool {
    matches!(
        kind,
        "death" | "disconnect" | "pause" | "anvil" | "sign" | "book"
    )
}

#[derive(Debug, Clone, PartialEq)]
pub struct Pose {
    pub x: f64,
    pub y: f64,
    pub z: f64,
    pub yaw: f32,
    pub pitch: f32,
    pub on_ground: bool,
    pub sprinting: bool,
    pub sneaking: bool,
    pub in_water: bool,
}

impl Pose {
    fn to_j(&self) -> J {
        J::obj(vec![
            ("x", J::n(round(self.x, 0.1))),
            ("y", J::n(round(self.y, 0.1))),
            ("z", J::n(round(self.z, 0.1))),
            ("yaw", J::n(round(self.yaw as f64, 1.0))),
            ("pitch", J::n(round(self.pitch as f64, 1.0))),
            ("ground", J::b(self.on_ground)),
            ("sprint", J::b(self.sprinting)),
            ("sneak", J::b(self.sneaking)),
            ("water", J::b(self.in_water)),
        ])
    }
}

/// What the crosshair rests on: a block and its face, or an entity.
#[derive(Debug, Clone, PartialEq)]
pub enum CrosshairTarget {
    None,
    Block {
        pos: BlockPos,
        face: Face,
        id: String,
    },
    Entity {
        id: u64,
        kind: String,
        dist: f32,
    },
}

impl CrosshairTarget {
    fn to_j(&self) -> J {
        match self {
            CrosshairTarget::None => J::Null,
            CrosshairTarget::Block { pos, face, id } => J::obj(vec![
                ("kind", J::s("block")),
                ("id", J::s(id.clone())),
                ("x", J::n(pos.x as f64)),
                ("y", J::n(pos.y as f64)),
                ("z", J::n(pos.z as f64)),
                ("face", J::s(face.name())),
            ]),
            CrosshairTarget::Entity { id, kind, dist } => J::obj(vec![
                ("kind", J::s("entity")),
                ("entity_id", J::n(*id as f64)),
                ("type", J::s(kind.clone())),
                ("dist", J::n(round(*dist as f64, 0.1))),
            ]),
        }
    }
}

/// The nine hotbar slots plus what is in the offhand and worn.
#[derive(Debug, Clone, PartialEq)]
pub struct Hotbar {
    pub selected: u8,
    pub slots: Vec<Option<ItemStack>>,
    pub offhand: Option<ItemStack>,
    pub armor: Vec<Option<ItemStack>>,
}

impl Hotbar {
    fn to_j(&self) -> J {
        J::obj(vec![
            ("sel", J::n(self.selected as f64)),
            ("slots", J::Arr(self.slots.iter().map(item_j).collect())),
            ("offhand", item_j(&self.offhand)),
            ("armor", J::Arr(self.armor.iter().map(item_j).collect())),
        ])
    }
}

fn item_j(item: &Option<ItemStack>) -> J {
    match item {
        Some(i) => i.to_j(),
        None => J::Null,
    }
}

/// One slot of the open container or inventory screen.
#[derive(Debug, Clone, PartialEq)]
pub struct ContainerSlot {
    pub index: u32,
    pub item: Option<ItemStack>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct OpenScreen {
    pub name: String,
    pub slots: Vec<ContainerSlot>,
    pub carried: Option<ItemStack>,
    /// The villager trade offer on screen, when this is a trading screen.
    pub trade: Option<TradeUi>,
}

impl OpenScreen {
    fn to_j(&self) -> J {
        J::obj(vec![
            ("name", J::s(self.name.clone())),
            (
                "slots",
                J::Arr(
                    self.slots
                        .iter()
                        .map(|s| {
                            J::obj(vec![("i", J::n(s.index as f64)), ("item", item_j(&s.item))])
                        })
                        .collect(),
                ),
            ),
            ("carried", item_j(&self.carried)),
            (
                "trade",
                self.trade.as_ref().map(|t| t.to_j()).unwrap_or(J::Null),
            ),
        ])
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct NearbyEntity {
    pub id: u64,
    pub kind: String,
    pub hostile: bool,
    pub dist: f32,
    pub hp: Option<f32>,
    pub pos: [f64; 3],
}

impl NearbyEntity {
    fn to_j(&self) -> J {
        let mut pairs = vec![
            ("id", J::n(self.id as f64)),
            ("type", J::s(self.kind.clone())),
            ("hostile", J::b(self.hostile)),
            ("dist", J::n(round(self.dist as f64, 0.1))),
        ];
        if let Some(hp) = self.hp {
            pairs.push(("hp", J::n(round(hp as f64, 0.5))));
        }
        pairs.push((
            "pos",
            J::Arr(self.pos.iter().map(|p| J::n(round(*p, 0.1))).collect()),
        ));
        J::obj(pairs)
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum HazardKind {
    Lava,
    Fire,
    PowderSnow,
    Cactus,
    Void,
    CliffDrop { drop_h: u8 },
}

impl HazardKind {
    pub fn name(self) -> String {
        match self {
            HazardKind::Lava => "lava".into(),
            HazardKind::Fire => "fire".into(),
            HazardKind::PowderSnow => "powder_snow".into(),
            HazardKind::Cactus => "cactus".into(),
            HazardKind::Void => "void".into(),
            HazardKind::CliffDrop { drop_h } => format!("cliff_{drop_h}"),
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct Hazard {
    pub kind: HazardKind,
    pub pos: BlockPos,
    pub dist: f32,
}

impl Hazard {
    fn to_j(&self) -> J {
        J::obj(vec![
            ("kind", J::s(self.kind.name())),
            ("x", J::n(self.pos.x as f64)),
            ("y", J::n(self.pos.y as f64)),
            ("z", J::n(self.pos.z as f64)),
            ("dist", J::n(round(self.dist as f64, 0.1))),
        ])
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct ChatLine {
    pub seq: u64,
    pub from: String,
    pub text: String,
}

impl ChatLine {
    fn to_j(&self) -> J {
        J::obj(vec![
            ("seq", J::n(self.seq as f64)),
            ("from", J::s(self.from.clone())),
            ("text", J::s(self.text.clone())),
        ])
    }
}

/// Whether the window renders, and at what pace. CPU-rendered runs save their
/// ticks by rendering offscreen or throttled.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RenderMode {
    Full,
    Offscreen { fps: u8 },
}

impl RenderMode {
    fn to_j(self) -> J {
        match self {
            RenderMode::Full => J::s("full"),
            RenderMode::Offscreen { fps } => J::obj(vec![("offscreen_fps", J::n(fps as f64))]),
        }
    }
}

/// A compact slice of local terrain around the feet: five by five blocks in
/// x and z, three layers of y below to above the feet, one character per
/// block. See `terrain_char` for the alphabet.
#[derive(Debug, Clone, PartialEq)]
pub struct TerrainSlice {
    /// Row-major `[y][z][x]`, three strings of 25 characters.
    pub layers: [String; 3],
    /// The block position of the slice's center: the feet.
    pub origin: BlockPos,
}

impl TerrainSlice {
    /// `cells` is row-major `[y][z][x]`, y 0 = one below the feet, 2 = eye
    /// level; `ids` names blocks in the client's own ids.
    pub fn from_cells(cells: &[&str], origin: BlockPos) -> TerrainSlice {
        assert_eq!(cells.len(), 75, "expected 5x5x3 cells");
        let mut layers = [String::new(), String::new(), String::new()];
        for (i, id) in cells.iter().enumerate() {
            layers[i / 25].push(terrain_char(id));
        }
        TerrainSlice { layers, origin }
    }

    /// The character at `(dx, dy, dz)` from the feet, dy 0 = feet level; out
    /// of range reads as air.
    pub fn at(&self, dx: i32, dy: i32, dz: i32) -> char {
        if !(-2..=2).contains(&dx) || !(-2..=2).contains(&dz) || !(-1..=1).contains(&dy) {
            return '.';
        }
        let y = (dy + 1) as usize;
        let z = (dz + 2) as usize;
        let x = (dx + 2) as usize;
        self.layers[y].as_bytes()[z * 5 + x] as char
    }

    fn to_j(&self) -> J {
        J::obj(vec![
            (
                "at",
                J::obj(vec![
                    ("x", J::n(self.origin.x as f64)),
                    ("y", J::n(self.origin.y as f64)),
                    ("z", J::n(self.origin.z as f64)),
                ]),
            ),
            (
                "layers",
                J::Arr(self.layers.iter().map(|l| J::s(l.clone())).collect()),
            ),
        ])
    }
}

/// One character per block kind, chosen so hazards are unmistakable at a
/// glance: `.` air, `#` solid, `L` lava, `W` water, `F` fire, `P` powder
/// snow, `C` cactus, `~` foliage, `?` anything else.
pub fn terrain_char(block_id: &str) -> char {
    let id = block_id;
    if id.is_empty() || id == "air" {
        '.'
    } else if id.contains("lava") {
        'L'
    } else if id.contains("water") {
        'W'
    } else if id == "fire" || id.contains("soul_fire") {
        'F'
    } else if id.contains("powder_snow") {
        'P'
    } else if id.contains("cactus") {
        'C'
    } else if id.contains("leaves")
        || id.contains("grass")
        || id.contains("flower")
        || id.contains("vine")
        || id.contains("sprouts")
        || id.contains("bush")
    {
        '~'
    } else {
        '#'
    }
}

fn round(v: f64, step: f64) -> f64 {
    (v / step).round() * step
}

/// Everything the agent sees at one moment. `to_delta_j` carries only the
/// sections that changed since `prev`; `seq` and `tick` always ride along.
#[derive(Debug, Clone, PartialEq)]
pub struct Snapshot {
    /// Nearby hostiles sorted by danger, with their state flags.
    pub threats: Vec<Threat>,
    /// Recent sounds with a rough bearing.
    pub sounds: Vec<SoundEvent>,
    /// Incoming arrows and tridents.
    pub projectiles: Vec<Projectile>,
    /// The block the crosshair is on, with its block-state properties.
    pub target_block: Option<InspectedBlock>,
    pub seq: u64,
    pub tick: u64,
    pub vitals: Vitals,
    pub pose: Pose,
    pub crosshair: CrosshairTarget,
    pub hotbar: Hotbar,
    /// The main inventory, 27 slots; empty when nothing is visible.
    pub inventory: Vec<Option<ItemStack>>,
    pub screen: Option<OpenScreen>,
    pub entities: Vec<NearbyEntity>,
    pub hazards: Vec<Hazard>,
    pub terrain: TerrainSlice,
    pub light_level: u8,
    pub chat: Vec<ChatLine>,
    pub render: RenderMode,
}

impl Snapshot {
    pub fn to_full_j(&self) -> J {
        self.to_delta_j(None)
    }

    pub fn to_delta_j(&self, prev: Option<&Snapshot>) -> J {
        let sections = self.sections();
        let mut pairs: Vec<(String, J)> = vec![
            ("seq".into(), J::n(self.seq as f64)),
            ("tick".into(), J::n(self.tick as f64)),
        ];
        if prev.is_none() {
            pairs.push(("full".into(), J::b(true)));
        }
        let prev_sections = prev.map(Snapshot::sections);
        for (i, (key, value)) in sections.into_iter().enumerate() {
            let changed = match &prev_sections {
                None => true,
                Some(prev) => prev[i].1 != value,
            };
            if changed {
                pairs.push((key.into(), value));
            }
        }
        J::Obj(pairs)
    }

    fn sections(&self) -> Vec<(&'static str, J)> {
        vec![
            ("vitals", self.vitals.to_j()),
            ("pose", self.pose.to_j()),
            ("crosshair", self.crosshair.to_j()),
            ("hotbar", self.hotbar.to_j()),
            (
                "inventory",
                J::Arr(self.inventory.iter().map(item_j).collect()),
            ),
            (
                "screen",
                self.screen
                    .as_ref()
                    .map(OpenScreen::to_j)
                    .unwrap_or(J::Null),
            ),
            (
                "entities",
                J::Arr(self.entities.iter().map(|e| e.to_j()).collect()),
            ),
            (
                "hazards",
                J::Arr(self.hazards.iter().map(|h| h.to_j()).collect()),
            ),
            ("terrain", self.terrain.to_j()),
            ("light", J::n(self.light_level as f64)),
            ("chat", J::Arr(self.chat.iter().map(|c| c.to_j()).collect())),
            ("render", self.render.to_j()),
            (
                "threats",
                J::Arr(self.threats.iter().map(|t| t.to_j()).collect()),
            ),
            (
                "sounds",
                J::Arr(self.sounds.iter().map(|s| s.to_j()).collect()),
            ),
            (
                "projectiles",
                J::Arr(self.projectiles.iter().map(|p| p.to_j()).collect()),
            ),
            (
                "target_block",
                self.target_block
                    .as_ref()
                    .map(|b| b.to_j())
                    .unwrap_or(J::Null),
            ),
        ]
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn hotbar() -> Hotbar {
        Hotbar {
            selected: 0,
            slots: vec![
                Some(ItemStack::new("iron_pickaxe", 1).with_durability(200, 250)),
                Some(ItemStack::new("cooked_beef", 16)),
                None,
                None,
                None,
                None,
                None,
                None,
                Some(ItemStack::new("torch", 32)),
            ],
            offhand: None,
            armor: vec![None; 4],
        }
    }

    fn snapshot(seq: u64) -> Snapshot {
        Snapshot {
            threats: vec![],
            sounds: vec![],
            projectiles: vec![],
            target_block: None,
            seq,
            tick: seq * 20,
            vitals: Vitals {
                attack_cooldown: 0.0,
                dimension: "overworld".to_string(),
                fall_dist: 0.0,
                hp: 20.0,
                max_hp: 20.0,
                food: 20,
                saturation: 5.0,
                air_bubbles: 10,
                armor_points: 0,
                on_fire: false,
                in_lava: false,
                drowning: false,
                in_powder_snow: false,
                frozen_ticks: 0,
            },
            pose: Pose {
                x: 100.0,
                y: 64.0,
                z: -200.0,
                yaw: 0.0,
                pitch: 0.0,
                on_ground: true,
                sprinting: false,
                sneaking: false,
                in_water: false,
            },
            crosshair: CrosshairTarget::Block {
                pos: BlockPos::new(100, 64, -198),
                face: Face::Top,
                id: "grass_block".into(),
            },
            hotbar: hotbar(),
            inventory: vec![None; 27],
            screen: None,
            entities: vec![NearbyEntity {
                id: 7,
                kind: "zombie".into(),
                hostile: true,
                dist: 5.5,
                hp: Some(20.0),
                pos: [104.0, 64.0, -200.0],
            }],
            hazards: vec![],
            terrain: TerrainSlice::from_cells(&["air"; 75], BlockPos::new(100, 64, -200)),
            light_level: 15,
            chat: vec![],
            render: RenderMode::Full,
        }
    }

    #[test]
    fn full_snapshot_lists_every_section() {
        let j = snapshot(1).to_full_j();
        assert_eq!(j.get("full").and_then(J::as_bool), Some(true));
        for key in [
            "vitals",
            "pose",
            "crosshair",
            "hotbar",
            "inventory",
            "screen",
            "entities",
            "hazards",
            "terrain",
            "light",
            "chat",
            "render",
        ] {
            assert!(j.get(key).is_some(), "missing {key}");
        }
    }

    #[test]
    fn delta_carries_only_what_changed() {
        let prev = snapshot(1);
        let mut next = snapshot(2);
        next.vitals.hp = 17.0;
        next.chat.push(ChatLine {
            seq: 1,
            from: "danil".into(),
            text: "hi".into(),
        });
        let j = next.to_delta_j(Some(&prev));
        assert!(j.get("vitals").is_some(), "hp changed");
        assert!(j.get("chat").is_some(), "chat changed");
        for stable in [
            "pose",
            "crosshair",
            "hotbar",
            "inventory",
            "screen",
            "entities",
            "hazards",
            "terrain",
            "light",
            "render",
        ] {
            assert!(j.get(stable).is_none(), "{stable} should be omitted");
        }
        assert_eq!(j.get("seq").and_then(J::as_num), Some(2.0));
    }

    #[test]
    fn identical_snapshot_deltas_to_nothing() {
        let prev = snapshot(1);
        let next = snapshot(2);
        let j = next.to_delta_j(Some(&prev));
        assert!(j.get("vitals").is_none());
        assert!(j.get("pose").is_none());
    }

    #[test]
    fn terrain_alphabet_maps_hazards() {
        assert_eq!(terrain_char("air"), '.');
        assert_eq!(terrain_char("lava"), 'L');
        assert_eq!(terrain_char("flowing_lava"), 'L');
        assert_eq!(terrain_char("powder_snow"), 'P');
        assert_eq!(terrain_char("cactus"), 'C');
        assert_eq!(terrain_char("oak_leaves"), '~');
        assert_eq!(terrain_char("stone"), '#');
    }

    #[test]
    fn terrain_slice_addresses_cells() {
        let mut cells: Vec<&str> = vec!["air"; 75];
        // Feet level (y=1): the cell two ahead in +x is lava.
        cells[25 + 2 * 5 + 4] = "lava";
        let slice = TerrainSlice::from_cells(&cells, BlockPos::new(0, 64, 0));
        assert_eq!(slice.at(0, 0, 0), '.');
        assert_eq!(slice.at(2, 0, 0), 'L');
        assert_eq!(slice.at(3, 0, 0), '.');
        assert_eq!(slice.at(0, -1, 0), '.');
    }

    #[test]
    fn items_roundtrip_through_json() {
        let item = ItemStack::new("iron_pickaxe", 1).with_durability(200, 250);
        let j = item.to_j();
        let back = ItemStack::from_j(&j).unwrap();
        assert_eq!(back, item);
    }
}
