//! The opt-in QoL and safety modules: each turns a snapshot into suggested
//! actions (or a panic). Nothing here runs on its own; the runtime applies
//! the returned actions only while its module is on, and every action stays
//! a normal command from the verb table, so the agent can inspect it.

use crate::json::J;
use crate::perception::{CrosshairTarget, Snapshot, TerrainSlice, Vitals};
use crate::schema::{Command, Face, KeyAction, MouseButton};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ModuleName {
    AutoEat,
    AutoTool,
    AutoArmor,
    OffhandGuard,
    HazardStop,
    DurabilityGuard,
    Fullbright,
    AutoTorch,
    AutoRestock,
    Waypoints,
    PanicDisconnect,
}

impl ModuleName {
    pub fn name(self) -> &'static str {
        match self {
            ModuleName::AutoEat => "auto_eat",
            ModuleName::AutoTool => "auto_tool",
            ModuleName::AutoArmor => "auto_armor",
            ModuleName::OffhandGuard => "offhand_guard",
            ModuleName::HazardStop => "hazard_stop",
            ModuleName::DurabilityGuard => "durability_guard",
            ModuleName::Fullbright => "fullbright",
            ModuleName::AutoTorch => "auto_torch",
            ModuleName::AutoRestock => "auto_restock",
            ModuleName::Waypoints => "waypoints",
            ModuleName::PanicDisconnect => "panic_disconnect",
        }
    }

    pub fn from(s: &str) -> Option<ModuleName> {
        let names = [
            ("auto_eat", ModuleName::AutoEat),
            ("auto_tool", ModuleName::AutoTool),
            ("auto_armor", ModuleName::AutoArmor),
            ("offhand_guard", ModuleName::OffhandGuard),
            ("hazard_stop", ModuleName::HazardStop),
            ("durability_guard", ModuleName::DurabilityGuard),
            ("fullbright", ModuleName::Fullbright),
            ("auto_torch", ModuleName::AutoTorch),
            ("auto_restock", ModuleName::AutoRestock),
            ("waypoints", ModuleName::Waypoints),
            ("panic_disconnect", ModuleName::PanicDisconnect),
        ];
        names.iter().find(|(n, _)| *n == s).map(|(_, m)| *m)
    }
}

/// One suggested action: a plain verb-table command plus why it fired.
#[derive(Debug, Clone, PartialEq)]
pub struct Action {
    pub command: Command,
    pub why: &'static str,
}

fn action(command: Command, why: &'static str) -> Action {
    Action { command, why }
}

/// The module switches a session carries. Everything is opt-in: the default
/// is all off. `threshold`'s meaning is the module's own (hp for `auto_eat`,
/// light level for `auto_torch`, blocks for `hazard_stop`).
#[derive(Debug, Clone)]
pub struct ModuleToggles {
    entries: Vec<(ModuleName, bool, f32)>,
}

impl ModuleToggles {
    pub fn all_off() -> ModuleToggles {
        let names = [
            ModuleName::AutoEat,
            ModuleName::AutoTool,
            ModuleName::AutoArmor,
            ModuleName::OffhandGuard,
            ModuleName::HazardStop,
            ModuleName::DurabilityGuard,
            ModuleName::Fullbright,
            ModuleName::AutoTorch,
            ModuleName::AutoRestock,
            ModuleName::Waypoints,
            ModuleName::PanicDisconnect,
        ];
        ModuleToggles {
            entries: names
                .iter()
                .map(|m| (*m, false, default_threshold(*m)))
                .collect(),
        }
    }

    pub fn apply(&mut self, toggles: &[crate::schema::ModuleToggle]) {
        for t in toggles {
            let Some(name) = ModuleName::from(&t.name) else {
                continue;
            };
            if let Some(entry) = self.entries.iter_mut().find(|(m, _, _)| *m == name) {
                entry.1 = t.enabled;
                entry.2 = t.threshold;
            }
        }
    }

    pub fn is_on(&self, m: ModuleName) -> bool {
        self.entries
            .iter()
            .find(|(n, _, _)| *n == m)
            .is_some_and(|e| e.1)
    }

    pub fn threshold(&self, m: ModuleName) -> f32 {
        self.entries
            .iter()
            .find(|(n, _, _)| *n == m)
            .map_or(0.0, |e| e.2)
    }
}

fn default_threshold(m: ModuleName) -> f32 {
    match m {
        ModuleName::AutoEat => 10.0,
        ModuleName::AutoTool => 0.0,
        ModuleName::AutoArmor => 8.0,
        ModuleName::OffhandGuard => 0.0,
        ModuleName::HazardStop => 4.0,
        ModuleName::DurabilityGuard => 10.0,
        ModuleName::Fullbright => 0.0,
        ModuleName::AutoTorch => 7.0,
        ModuleName::AutoRestock => 0.0,
        ModuleName::Waypoints => 0.0,
        ModuleName::PanicDisconnect => 4.0,
    }
}

/// Evaluates every enabled module against one snapshot. The runtime applies
/// the actions in order and drops any that no longer apply when it reaches
/// them.
pub fn apply_rules(cfg: &ModuleToggles, snap: &Snapshot) -> Vec<Action> {
    let mut out = Vec::new();
    if cfg.is_on(ModuleName::PanicDisconnect) {
        panic_disconnect(cfg, snap, &mut out);
    }
    if cfg.is_on(ModuleName::AutoEat) {
        auto_eat(cfg, snap, &mut out);
    }
    if cfg.is_on(ModuleName::AutoTool) {
        auto_tool(snap, &mut out);
    }
    if cfg.is_on(ModuleName::AutoArmor) {
        auto_armor(cfg, snap, &mut out);
    }
    if cfg.is_on(ModuleName::OffhandGuard) {
        offhand_guard(snap, &mut out);
    }
    if cfg.is_on(ModuleName::HazardStop) {
        hazard_stop(cfg, snap, &mut out);
    }
    if cfg.is_on(ModuleName::DurabilityGuard) {
        durability_guard(cfg, snap, &mut out);
    }
    if cfg.is_on(ModuleName::AutoTorch) {
        auto_torch(cfg, snap, &mut out);
    }
    if cfg.is_on(ModuleName::AutoRestock) {
        auto_restock(snap, &mut out);
    }
    // fullbright is a render setting the client's own fullbright feature
    // module owns; `set_config` routes the toggle to it, so no rule here.
    out
}

const FOOD_BITS: [&str; 16] = [
    "apple", "bread", "beef", "porkchop", "chicken", "mutton", "rabbit", "cod", "salmon", "carrot",
    "potato", "beetroot", "berries", "melon", "cookie", "stew",
];

fn is_food(id: &str) -> bool {
    id.contains("cooked_") || id.contains("golden_") || FOOD_BITS.iter().any(|b| id.contains(b))
}

/// Eats from the hotbar when health or hunger is low.
fn auto_eat(cfg: &ModuleToggles, snap: &Snapshot, out: &mut Vec<Action>) {
    let hungry = snap.vitals.hp <= cfg.threshold(ModuleName::AutoEat) || snap.vitals.food <= 6;
    if !hungry {
        return;
    }
    if let Some(slot) = snap
        .hotbar
        .slots
        .iter()
        .position(|s| s.as_ref().is_some_and(|i| is_food(&i.id)))
    {
        let slot = slot as u8;
        out.push(action(Command::SelectSlot { slot }, "auto_eat: eat"));
        out.push(action(
            Command::UseItem { hold_s: Some(1.6) },
            "auto_eat: eat",
        ));
    }
}

/// The block class a tool should match, or the crosshair's entity wants a
/// sword.
fn tool_class(id: &str) -> Option<&'static str> {
    const PICK: [&str; 6] = ["ore", "stone", "cobble", "granite", "deepslate", "obsidian"];
    const AXE: [&str; 4] = ["log", "planks", "wood", "fence"];
    const SHOVEL: [&str; 6] = ["dirt", "grass_block", "sand", "gravel", "snow", "clay"];
    if PICK.iter().any(|b| id.contains(b)) {
        Some("pickaxe")
    } else if AXE.iter().any(|b| id.contains(b)) {
        Some("axe")
    } else if SHOVEL.iter().any(|b| id.contains(b)) {
        Some("shovel")
    } else {
        None
    }
}

fn is_tool_of(id: &str, class: &str) -> bool {
    id.contains(class)
}

/// Selects the best hotbar tool for what the crosshair rests on.
fn auto_tool(snap: &Snapshot, out: &mut Vec<Action>) {
    let want: Option<&'static str> = match &snap.crosshair {
        CrosshairTarget::Block { id, .. } => tool_class(id),
        CrosshairTarget::Entity { .. } => Some("sword"),
        CrosshairTarget::None => None,
    };
    let Some(class) = want else { return };
    let held_ok = snap
        .hotbar
        .slots
        .get(snap.hotbar.selected as usize)
        .and_then(|s| s.as_ref())
        .is_some_and(|i| is_tool_of(&i.id, class));
    if held_ok {
        return;
    }
    if let Some(slot) = snap
        .hotbar
        .slots
        .iter()
        .position(|s| s.as_ref().is_some_and(|i| is_tool_of(&i.id, class)))
    {
        out.push(action(
            Command::SelectSlot { slot: slot as u8 },
            "auto_tool: best tool",
        ));
    }
}

/// Equips armor pieces the snapshot shows lying in the inventory.
fn auto_armor(cfg: &ModuleToggles, snap: &Snapshot, out: &mut Vec<Action>) {
    if snap.vitals.armor_points as f32 >= cfg.threshold(ModuleName::AutoArmor) {
        return;
    }
    for (inv_index, item) in snap.inventory.iter().enumerate() {
        let Some(item) = item else { continue };
        let Some(armor_slot) = armor_slot_of(&item.id) else {
            continue;
        };
        if snap
            .hotbar
            .armor
            .get(armor_slot)
            .is_some_and(|s| s.is_some())
        {
            continue;
        }
        // The player-inventory screen's container slot for main-inventory
        // index i is 9 + i; a shift-click sends it to its natural home,
        // armor included.
        out.push(action(
            Command::ClickSlot {
                slot: 9 + inv_index as u32,
                button: MouseButton::Left,
                shift: true,
            },
            "auto_armor: equip",
        ));
    }
}

fn armor_slot_of(id: &str) -> Option<usize> {
    if id.contains("helmet") {
        Some(0)
    } else if id.contains("chestplate") {
        Some(1)
    } else if id.contains("leggings") {
        Some(2)
    } else if id.contains("boots") {
        Some(3)
    } else {
        None
    }
}

/// Keeps something in the offhand: a totem first, then a shield, then food.
fn offhand_guard(snap: &Snapshot, out: &mut Vec<Action>) {
    if snap.hotbar.offhand.is_some() {
        return;
    }
    let want = |id: &str| -> u8 {
        if id.contains("totem") {
            0
        } else if id.contains("shield") {
            1
        } else if is_food(id) {
            2
        } else {
            u8::MAX
        }
    };
    let pick = snap
        .inventory
        .iter()
        .filter(|i| i.is_some())
        .min_by_key(|i| want(i.as_ref().map(|it| it.id.as_str()).unwrap_or("")));
    if pick.is_some() {
        // Slot 45 is the player-inventory screen's offhand slot; the runtime
        // may drag rather than shift-click, its choice.
        out.push(action(
            Command::ClickSlot {
                slot: 45,
                button: MouseButton::Left,
                shift: true,
            },
            "offhand_guard: equip",
        ));
    }
}

/// Stabilizes near hazards: slow down, sneak at ledges. The batch runner
/// already interrupts on contact; this rule keeps the approach careful.
fn hazard_stop(cfg: &ModuleToggles, snap: &Snapshot, out: &mut Vec<Action>) {
    let near = snap
        .hazards
        .iter()
        .any(|h| h.dist <= cfg.threshold(ModuleName::HazardStop));
    if near && snap.pose.sprinting {
        out.push(action(
            Command::Key {
                action: KeyAction::Up,
                key: "key.sprint".into(),
                times: 1,
                interval_s: 0.0,
            },
            "hazard_stop: slow down",
        ));
    }
    if !snap.pose.sneaking && cliff_ahead(&snap.terrain, snap.pose.yaw) {
        out.push(action(
            Command::Key {
                action: KeyAction::Down,
                key: "key.sneak".into(),
                times: 1,
                interval_s: 0.0,
            },
            "hazard_stop: ledge ahead",
        ));
    }
}

/// True when the two cells ahead in the facing direction are air at feet
/// level and below: a drop the agent should sneak up to.
pub fn cliff_ahead(terrain: &TerrainSlice, yaw: f32) -> bool {
    let rad = yaw as f64 * std::f64::consts::PI / 180.0;
    // The game's yaw: 0 faces +z, 90 faces -x.
    let dx = (-rad.sin() * 2.0).round() as i32;
    let dz = (rad.cos() * 2.0).round() as i32;
    terrain.at(dx, 0, dz) == '.' && terrain.at(dx, -1, dz) == '.'
}

/// Stops using gear that is about to break when a spare exists.
fn durability_guard(cfg: &ModuleToggles, snap: &Snapshot, out: &mut Vec<Action>) {
    let min_left = cfg.threshold(ModuleName::DurabilityGuard);
    let held = snap
        .hotbar
        .slots
        .get(snap.hotbar.selected as usize)
        .and_then(|s| s.as_ref());
    let Some(held) = held else { return };
    let Some((left, _max)) = held.durability else {
        return;
    };
    if left > min_left as u16 {
        return;
    }
    let family = |id: &str| -> Option<&'static str> {
        [
            "pickaxe",
            "axe",
            "shovel",
            "sword",
            "hoe",
            "bow",
            "helmet",
            "chestplate",
            "leggings",
            "boots",
        ]
        .iter()
        .find(|f| id.contains(**f))
        .copied()
    };
    let Some(family) = family(&held.id) else {
        return;
    };
    let best = snap
        .hotbar
        .slots
        .iter()
        .enumerate()
        .filter(|(i, s)| {
            *i != snap.hotbar.selected as usize
                && s.as_ref().is_some_and(|it| {
                    it.id.contains(family) && it.durability.is_some_and(|(l, _)| l > left)
                })
        })
        .map(|(i, _)| i)
        .min();
    if let Some(slot) = best {
        out.push(action(
            Command::SelectSlot { slot: slot as u8 },
            "durability_guard: swap",
        ));
    }
}

/// Places a torch from the hotbar when it is too dark to see.
fn auto_torch(cfg: &ModuleToggles, snap: &Snapshot, out: &mut Vec<Action>) {
    if snap.light_level >= cfg.threshold(ModuleName::AutoTorch) as u8 || !snap.pose.on_ground {
        return;
    }
    let Some(slot) = snap
        .hotbar
        .slots
        .iter()
        .position(|s| s.as_ref().is_some_and(|i| i.id.contains("torch")))
    else {
        return;
    };
    let feet = snap.terrain.origin;
    out.push(action(
        Command::SelectSlot { slot: slot as u8 },
        "auto_torch: light",
    ));
    out.push(action(
        Command::Interact {
            pos: feet,
            face: Face::Top,
            sneak: false,
        },
        "auto_torch: light",
    ));
}

/// Refills empty hotbar slots from the inventory.
fn auto_restock(snap: &Snapshot, out: &mut Vec<Action>) {
    if snap.hotbar.slots.iter().all(|s| s.is_some()) {
        return;
    }
    if let Some((inv_index, _)) = snap.inventory.iter().enumerate().find(|(_, i)| i.is_some()) {
        out.push(action(
            Command::ClickSlot {
                slot: 9 + inv_index as u32,
                button: MouseButton::Left,
                shift: true,
            },
            "auto_restock: refill hotbar",
        ));
        // One refill per pass; the next snapshot re-evaluates.
    }
}

/// The last resort: disconnect and alert. The runtime also disables
/// auto-reconnect after a panic, until the agent re-arms it.
fn panic_disconnect(cfg: &ModuleToggles, snap: &Snapshot, out: &mut Vec<Action>) {
    if snap.vitals.hp <= cfg.threshold(ModuleName::PanicDisconnect) {
        out.push(action(
            Command::Panic {
                reason: "hp critical".into(),
            },
            "panic_disconnect: hp critical",
        ));
        return;
    }
    let hostile_player = snap
        .entities
        .iter()
        .any(|e| e.kind == "player" && e.hostile && e.dist < 8.0);
    if hostile_player {
        out.push(action(
            Command::Panic {
                reason: "hostile player".into(),
            },
            "panic_disconnect: hostile player",
        ));
    }
}

/// The only route text takes toward the game's chat: coordinate-like number
/// triples (waypoints, positions, portal returns) never survive it.
pub fn sanitize_for_chat(text: &str) -> String {
    let chars: Vec<char> = text.chars().collect();
    let mut out = String::new();
    let mut i = 0;
    while i < chars.len() {
        if let Some(len) = coord_len_at(&chars, i) {
            out.push_str("[coords]");
            i += len;
        } else {
            out.push(chars[i]);
            i += 1;
        }
    }
    out
}

fn coord_len_at(chars: &[char], start: usize) -> Option<usize> {
    let mut i = start;
    i += num_len(chars, i)?;
    i += sep_len(chars, i)?;
    i += num_len(chars, i)?;
    i += sep_len(chars, i)?;
    i += num_len(chars, i)?;
    Some(i - start)
}

fn num_len(chars: &[char], i: usize) -> Option<usize> {
    let mut j = i;
    if j < chars.len() && chars[j] == '-' {
        j += 1;
    }
    let digits = chars[j..].iter().take_while(|c| c.is_ascii_digit()).count();
    if (1..=6).contains(&digits) {
        Some(j - i + digits)
    } else {
        None
    }
}

/// One separator: a space, or a comma plus any spaces after it.
fn sep_len(chars: &[char], i: usize) -> Option<usize> {
    match chars.get(i) {
        Some(',') => {
            let mut len = 1;
            while chars.get(i + len) == Some(&' ') {
                len += 1;
            }
            Some(len)
        }
        Some(' ') => Some(1),
        _ => None,
    }
}

/// True when the text contains a coordinate-like `x y z` triple. The server
/// rejects such chat text unless the sender explicitly overrides it, so the
/// agent never leaks its own position into public chat by accident.
pub fn looks_like_coords(text: &str) -> bool {
    let chars: Vec<char> = text.chars().collect();
    (0..chars.len()).any(|i| coord_len_at(&chars, i).is_some())
}

/// The 20 Hz fall-clutch reflex, called by the runtime loop before the module
/// actions: once the agent has fallen past 3 blocks, clutch. The Overworld
/// clutches with water; the Nether switches to the dry fallbacks (hay bale,
/// powder snow, slime, cobweb, boat) and never tries water there. The runtime
/// substitutes whichever clutch item the hotbar actually holds.
pub fn clutch_decision(v: &Vitals, clutch_enabled: bool) -> Option<Command> {
    if !clutch_enabled || v.fall_dist <= 3.0 {
        return None;
    }
    if v.dimension == "nether" {
        return Some(Command::RunAction {
            name: "nether_fall_clutch".to_string(),
            args: J::obj(vec![("fallback_item", J::s("hay_block"))]),
        });
    }
    Some(Command::RunAction {
        name: "water_bucket_clutch".to_string(),
        args: J::Obj(vec![]),
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::perception::{
        ChatLine, Hazard, HazardKind, Hotbar, ItemStack, Pose, RenderMode, TerrainSlice, Vitals,
    };
    use crate::schema::{BlockPos, Face};

    fn vitals(hp: f32, food: u8) -> Vitals {
        Vitals {
            attack_cooldown: 0.0,
            dimension: "overworld".to_string(),
            fall_dist: 0.0,
            hp,
            max_hp: 20.0,
            food,
            saturation: 5.0,
            air_bubbles: 10,
            armor_points: 0,
            on_fire: false,
            in_lava: false,
            drowning: false,
            in_powder_snow: false,
            frozen_ticks: 0,
        }
    }

    fn pose(yaw: f32, sneaking: bool) -> Pose {
        Pose {
            x: 0.0,
            y: 64.0,
            z: 0.0,
            yaw,
            pitch: 0.0,
            on_ground: true,
            sprinting: false,
            sneaking,
            in_water: false,
        }
    }

    fn snapshot() -> Snapshot {
        Snapshot {
            threats: vec![],
            sounds: vec![],
            projectiles: vec![],
            target_block: None,
            seq: 1,
            tick: 20,
            vitals: vitals(20.0, 20),
            pose: pose(0.0, false),
            crosshair: CrosshairTarget::None,
            hotbar: Hotbar {
                selected: 0,
                slots: vec![None; 9],
                offhand: None,
                armor: vec![None; 4],
            },
            inventory: vec![None; 27],
            screen: None,
            entities: vec![],
            hazards: vec![],
            terrain: TerrainSlice::from_cells(&["stone"; 75], BlockPos::new(0, 64, 0)),
            light_level: 15,
            chat: vec![ChatLine {
                seq: 0,
                from: String::new(),
                text: String::new(),
            }],
            render: RenderMode::Full,
        }
    }

    fn toggles(on: &[ModuleName]) -> ModuleToggles {
        let mut cfg = ModuleToggles::all_off();
        let list: Vec<crate::schema::ModuleToggle> = on
            .iter()
            .map(|m| crate::schema::ModuleToggle {
                name: m.name().into(),
                enabled: true,
                threshold: default_threshold(*m),
            })
            .collect();
        cfg.apply(&list);
        cfg
    }

    #[test]
    fn everything_is_opt_in() {
        let cfg = ModuleToggles::all_off();
        let snap = snapshot();
        assert!(apply_rules(&cfg, &snap).is_empty(), "off means off");
    }

    #[test]
    fn auto_eat_eats_when_hurt_or_hungry() {
        let mut snap = snapshot();
        snap.hotbar.slots[3] = Some(ItemStack::new("cooked_beef", 8));
        let cfg = toggles(&[ModuleName::AutoEat]);

        snap.vitals = vitals(20.0, 20);
        assert!(
            apply_rules(&cfg, &snap).is_empty(),
            "healthy and fed: nothing"
        );

        snap.vitals = vitals(8.0, 20);
        let actions = apply_rules(&cfg, &snap);
        assert_eq!(
            actions[0],
            action(Command::SelectSlot { slot: 3 }, "auto_eat: eat")
        );
        assert_eq!(actions[1].command, Command::UseItem { hold_s: Some(1.6) });

        snap.vitals = vitals(20.0, 5);
        assert!(!apply_rules(&cfg, &snap).is_empty(), "hunger fires too");
    }

    #[test]
    fn auto_tool_picks_the_right_tool() {
        let mut snap = snapshot();
        snap.crosshair = CrosshairTarget::Block {
            pos: BlockPos::new(0, 63, 2),
            face: Face::Top,
            id: "iron_ore".into(),
        };
        snap.hotbar.slots[0] = Some(ItemStack::new("bread", 3));
        snap.hotbar.slots[1] = Some(ItemStack::new("iron_pickaxe", 1));
        let actions = apply_rules(&toggles(&[ModuleName::AutoTool]), &snap);
        assert_eq!(
            actions[0],
            action(Command::SelectSlot { slot: 1 }, "auto_tool: best tool")
        );

        snap.hotbar.selected = 1;
        assert!(apply_rules(&toggles(&[ModuleName::AutoTool]), &snap).is_empty());
    }

    #[test]
    fn hazard_stop_sneaks_at_a_ledge() {
        let mut snap = snapshot();
        // Facing +z (yaw 0): a hole two cells ahead.
        let mut cells: Vec<&str> = vec!["stone"; 75];
        cells[25 + 4 * 5 + 2] = "air"; // dy=1, z=+2, x=0: feet level ahead
        cells[4 * 5 + 2] = "air"; // dy=0: below it
        snap.terrain = TerrainSlice::from_cells(&cells, BlockPos::new(0, 64, 0));
        snap.pose = pose(0.0, false);
        let actions = apply_rules(&toggles(&[ModuleName::HazardStop]), &snap);
        assert!(actions.iter().any(|a| a.command
            == Command::Key {
                action: KeyAction::Down,
                key: "key.sneak".into(),
                times: 1,
                interval_s: 0.0
            }));

        snap.pose = pose(0.0, true);
        assert!(apply_rules(&toggles(&[ModuleName::HazardStop]), &snap).is_empty());
    }

    #[test]
    fn durability_guard_swaps_to_a_healthier_tool() {
        let mut snap = snapshot();
        snap.hotbar.selected = 0;
        snap.hotbar.slots[0] = Some(ItemStack::new("iron_pickaxe", 1).with_durability(5, 250));
        snap.hotbar.slots[1] = Some(ItemStack::new("iron_pickaxe", 1).with_durability(200, 250));
        let actions = apply_rules(&toggles(&[ModuleName::DurabilityGuard]), &snap);
        assert_eq!(
            actions[0],
            action(Command::SelectSlot { slot: 1 }, "durability_guard: swap")
        );
    }

    #[test]
    fn auto_torch_places_light_in_the_dark() {
        let mut snap = snapshot();
        snap.light_level = 3;
        snap.hotbar.slots[2] = Some(ItemStack::new("torch", 16));
        snap.terrain = TerrainSlice::from_cells(&["stone"; 75], BlockPos::new(0, 64, 0));
        let actions = apply_rules(&toggles(&[ModuleName::AutoTorch]), &snap);
        assert_eq!(actions.len(), 2);
        assert_eq!(
            actions[1].command,
            Command::Interact {
                pos: BlockPos::new(0, 64, 0),
                face: Face::Top,
                sneak: false
            }
        );
    }

    #[test]
    fn auto_restock_refills_from_the_inventory() {
        let mut snap = snapshot();
        snap.hotbar.slots[0] = None;
        snap.inventory[10] = Some(ItemStack::new("cobblestone", 64));
        let actions = apply_rules(&toggles(&[ModuleName::AutoRestock]), &snap);
        assert_eq!(
            actions[0].command,
            Command::ClickSlot {
                slot: 9 + 10,
                button: MouseButton::Left,
                shift: true
            }
        );
    }

    #[test]
    fn panic_disconnect_fires_on_critical_hp_or_a_hostile_player() {
        let mut snap = snapshot();
        snap.vitals = vitals(3.0, 20);
        let actions = apply_rules(&toggles(&[ModuleName::PanicDisconnect]), &snap);
        assert_eq!(
            actions[0].command,
            Command::Panic {
                reason: "hp critical".into()
            }
        );

        let mut snap = snapshot();
        snap.entities.push(crate::perception::NearbyEntity {
            id: 12,
            kind: "player".into(),
            hostile: true,
            dist: 4.0,
            hp: None,
            pos: [2.0, 64.0, 0.0],
        });
        let actions = apply_rules(&toggles(&[ModuleName::PanicDisconnect]), &snap);
        assert_eq!(
            actions[0].command,
            Command::Panic {
                reason: "hostile player".into()
            }
        );
    }

    #[test]
    fn hazard_list_reaches_the_rules() {
        let mut snap = snapshot();
        snap.hazards.push(Hazard {
            kind: HazardKind::Lava,
            pos: BlockPos::new(1, 64, 1),
            dist: 2.0,
        });
        snap.pose = pose(0.0, false);
        // No panic, no sprint: hazard_stop only slows a sprinting pose here.
        assert!(apply_rules(&toggles(&[ModuleName::HazardStop]), &snap).is_empty());
    }

    #[test]
    fn chat_never_carries_coordinates() {
        assert_eq!(
            sanitize_for_chat("base at 123, 64, -2048"),
            "base at [coords]"
        );
        assert_eq!(
            sanitize_for_chat("igloo found 1234 70 -2048 run!"),
            "igloo found [coords] run!"
        );
        assert_eq!(
            sanitize_for_chat("i have 3 apples and 12 eggs"),
            "i have 3 apples and 12 eggs"
        );
        assert_eq!(sanitize_for_chat("see you at 5"), "see you at 5");
    }
}
