//! The complete verb table: one JSON shape per command, one source of truth
//! every transport (local socket, stdio MCP) and every runtime (app-desktop
//! now, platform-web later) implements. The raw verbs are exactly what a key
//! or the mouse does; the helpers (`look_at`, `interact`, `move`, `hold`)
//! still direct a person's actions, they only save the pixel hunting.

use crate::json::J;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Dir {
    Forward,
    Back,
    Left,
    Right,
}

impl Dir {
    pub fn name(self) -> &'static str {
        match self {
            Dir::Forward => "forward",
            Dir::Back => "back",
            Dir::Left => "left",
            Dir::Right => "right",
        }
    }

    pub fn from(s: &str) -> Option<Dir> {
        match s {
            "forward" => Some(Dir::Forward),
            "back" => Some(Dir::Back),
            "left" => Some(Dir::Left),
            "right" => Some(Dir::Right),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Face {
    Top,
    Bottom,
    North,
    South,
    East,
    West,
}

impl Face {
    pub fn name(self) -> &'static str {
        match self {
            Face::Top => "top",
            Face::Bottom => "bottom",
            Face::North => "north",
            Face::South => "south",
            Face::East => "east",
            Face::West => "west",
        }
    }

    pub fn from(s: &str) -> Option<Face> {
        match s {
            "top" => Some(Face::Top),
            "bottom" => Some(Face::Bottom),
            "north" => Some(Face::North),
            "south" => Some(Face::South),
            "east" => Some(Face::East),
            "west" => Some(Face::West),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum KeyAction {
    Down,
    Up,
    Tap,
    Repeat,
}

impl KeyAction {
    pub fn name(self) -> &'static str {
        match self {
            KeyAction::Down => "down",
            KeyAction::Up => "up",
            KeyAction::Tap => "tap",
            KeyAction::Repeat => "repeat",
        }
    }

    pub fn from(s: &str) -> Option<KeyAction> {
        match s {
            "down" => Some(KeyAction::Down),
            "up" => Some(KeyAction::Up),
            "tap" => Some(KeyAction::Tap),
            "repeat" => Some(KeyAction::Repeat),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum MouseButton {
    Left,
    Right,
    Middle,
}

impl MouseButton {
    pub fn name(self) -> &'static str {
        match self {
            MouseButton::Left => "left",
            MouseButton::Right => "right",
            MouseButton::Middle => "middle",
        }
    }

    pub fn from(s: &str) -> Option<MouseButton> {
        match s {
            "left" => Some(MouseButton::Left),
            "right" => Some(MouseButton::Right),
            "middle" => Some(MouseButton::Middle),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ButtonAction {
    Down,
    Up,
    Click,
}

impl ButtonAction {
    pub fn name(self) -> &'static str {
        match self {
            ButtonAction::Down => "down",
            ButtonAction::Up => "up",
            ButtonAction::Click => "click",
        }
    }

    pub fn from(s: &str) -> Option<ButtonAction> {
        match s {
            "down" => Some(ButtonAction::Down),
            "up" => Some(ButtonAction::Up),
            "click" => Some(ButtonAction::Click),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TypeTarget {
    Chat,
    Sign,
    AnvilRename,
    BookTitle,
    UiField,
    WorldName,
}

impl TypeTarget {
    pub fn name(self) -> &'static str {
        match self {
            TypeTarget::Chat => "chat",
            TypeTarget::Sign => "sign",
            TypeTarget::AnvilRename => "anvil",
            TypeTarget::BookTitle => "book_title",
            TypeTarget::UiField => "ui_field",
            TypeTarget::WorldName => "world_name",
        }
    }

    pub fn from(s: &str) -> Option<TypeTarget> {
        match s {
            "chat" => Some(TypeTarget::Chat),
            "sign" => Some(TypeTarget::Sign),
            "anvil" => Some(TypeTarget::AnvilRename),
            "book_title" => Some(TypeTarget::BookTitle),
            "ui_field" => Some(TypeTarget::UiField),
            "world_name" => Some(TypeTarget::WorldName),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum HoldAct {
    Mine,
    Attack,
    Use,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct BlockPos {
    pub x: i32,
    pub y: i32,
    pub z: i32,
}

impl BlockPos {
    pub fn new(x: i32, y: i32, z: i32) -> BlockPos {
        BlockPos { x, y, z }
    }

    fn to_j(self) -> J {
        J::obj(vec![
            ("x", J::n(self.x as f64)),
            ("y", J::n(self.y as f64)),
            ("z", J::n(self.z as f64)),
        ])
    }

    fn from_j(v: &J) -> Result<BlockPos, String> {
        Ok(BlockPos {
            x: num_i32(v, "x")?,
            y: num_i32(v, "y")?,
            z: num_i32(v, "z")?,
        })
    }
}

#[derive(Debug, Clone, PartialEq)]
pub enum LookTarget {
    Pos { x: f64, y: f64, z: f64 },
    Block { pos: BlockPos, face: Face },
    Entity { id: u64 },
}

#[derive(Debug, Clone, PartialEq)]
pub enum WaitCond {
    Screen(String),
    Widget(String),
    Loaded,
    Chat(String),
    Event(String),
}

#[derive(Debug, Clone, PartialEq)]
pub enum WaypointOp {
    List,
    Add {
        name: String,
        kind: String,
        x: f64,
        y: f64,
        z: f64,
    },
    Remove {
        name: String,
    },
}

/// One module's opt-in state, by name (`auto_eat` and friends); `threshold`'s
/// meaning is the module's own.
#[derive(Debug, Clone, PartialEq)]
pub struct ModuleToggle {
    pub name: String,
    pub enabled: bool,
    pub threshold: f32,
}

/// The combat doctrine the LLM picks for a target; the runtime runs it at
/// 20 Hz.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Doctrine {
    /// Hit and keep distance: swing, strafe, back off (creepers, spiders).
    Kite,
    /// Shield-forward zigzag (skeletons, pillagers, blockable melee).
    Block,
    /// Close and swing (baby zombies, axe wielders with no shield game).
    Rush,
    /// Two-block pillar and fight from height.
    Pillar,
    /// Get out: hp or food below the floor.
    Retreat,
}

impl Doctrine {
    pub fn name(self) -> &'static str {
        match self {
            Doctrine::Kite => "kite",
            Doctrine::Block => "block",
            Doctrine::Rush => "rush",
            Doctrine::Pillar => "pillar",
            Doctrine::Retreat => "retreat",
        }
    }

    pub fn from(s: &str) -> Option<Doctrine> {
        match s {
            "kite" => Some(Doctrine::Kite),
            "block" => Some(Doctrine::Block),
            "rush" => Some(Doctrine::Rush),
            "pillar" => Some(Doctrine::Pillar),
            "retreat" => Some(Doctrine::Retreat),
            _ => None,
        }
    }
}

/// Where a `retreat` goes.
#[derive(Debug, Clone, PartialEq)]
pub enum RetreatMode {
    /// Sprint N blocks on the reverse heading, after the behind-check.
    Away {
        blocks: f64,
    },
    Pos {
        x: f64,
        y: f64,
        z: f64,
    },
    Waypoint {
        name: String,
    },
}

impl RetreatMode {
    pub fn to_j(&self) -> J {
        match self {
            RetreatMode::Away { blocks } => {
                J::obj(vec![("kind", J::s("away")), ("blocks", J::n(*blocks))])
            }
            RetreatMode::Pos { x, y, z } => J::obj(vec![
                ("kind", J::s("pos")),
                ("x", J::n(*x)),
                ("y", J::n(*y)),
                ("z", J::n(*z)),
            ]),
            RetreatMode::Waypoint { name } => J::obj(vec![
                ("kind", J::s("waypoint")),
                ("name", J::s(name.clone())),
            ]),
        }
    }

    pub fn from_j(v: &J) -> Result<RetreatMode, String> {
        match v.get("kind").and_then(J::as_str) {
            Some("away") => Ok(RetreatMode::Away {
                blocks: v
                    .get("blocks")
                    .and_then(J::as_num)
                    .ok_or_else(|| "missing blocks".to_string())?,
            }),
            Some("pos") => Ok(RetreatMode::Pos {
                x: v.get("x")
                    .and_then(J::as_num)
                    .ok_or_else(|| "missing x".to_string())?,
                y: v.get("y")
                    .and_then(J::as_num)
                    .ok_or_else(|| "missing y".to_string())?,
                z: v.get("z")
                    .and_then(J::as_num)
                    .ok_or_else(|| "missing z".to_string())?,
            }),
            Some("waypoint") => Ok(RetreatMode::Waypoint {
                name: v
                    .get("name")
                    .and_then(J::as_str)
                    .ok_or_else(|| "missing name".to_string())?
                    .to_string(),
            }),
            _ => Err("bad retreat mode".to_string()),
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
pub enum Command {
    // Session and reads.
    Hello,
    Status,
    WaitReady {
        seconds: f64,
    },
    Events {
        since: Option<u64>,
        limit: Option<u32>,
    },
    WaitFor {
        cond: WaitCond,
        timeout_s: f64,
        since: Option<u64>,
    },
    /// Sit still for `seconds` (a night in the bunker, a cure) with the
    /// reflexes live: any interrupt returns immediately instead of the
    /// agent polling through it.
    WaitUntil {
        seconds: f64,
    },
    Screenshot,
    Save,
    Quit,
    State,
    Inventory,
    Screen,
    Entities {
        radius: f32,
    },
    Blocks {
        from: BlockPos,
        to: BlockPos,
    },
    Messages {
        n: u32,
    },
    // Raw input: exactly what a key or the mouse does.
    Key {
        action: KeyAction,
        key: String,
        times: u8,
        interval_s: f32,
    },
    Mouse {
        button: MouseButton,
        action: ButtonAction,
    },
    MouseMove {
        dx: i32,
        dy: i32,
    },
    Turn {
        dyaw: f32,
        dpitch: f32,
        over_s: Option<f32>,
    },
    Type {
        text: String,
        target: TypeTarget,
        /// Chat coord guard override: coordinate-like text is rejected in
        /// chat unless this is set.
        force: bool,
    },
    UiClick {
        id: String,
        button: MouseButton,
        shift: bool,
    },
    UiSet {
        id: String,
        value: f64,
    },
    ClickSlot {
        slot: u32,
        button: MouseButton,
        shift: bool,
    },
    // Aim and act on the world, human-directed.
    LookAt {
        target: LookTarget,
        over_s: Option<f32>,
    },
    Interact {
        pos: BlockPos,
        face: Face,
        sneak: bool,
    },
    InteractEntity {
        id: u64,
    },
    UseItem {
        hold_s: Option<f32>,
    },
    Move {
        dir: Dir,
        seconds: f32,
        sprint: bool,
        sneak: bool,
        jump: bool,
    },
    Hold {
        act: HoldAct,
        timeout_s: f32,
    },
    Jump,
    SelectSlot {
        slot: u8,
    },
    Drop {
        slot: Option<u8>,
        all: bool,
    },
    Respawn,
    SignEdit {
        pos: BlockPos,
        lines: Vec<String>,
    },
    BookEdit {
        lines: Vec<String>,
        done: bool,
    },
    // Agent infrastructure.
    Batch {
        steps: Vec<Command>,
        stop_on_interrupt: bool,
    },
    SetConfig {
        modules: Vec<ModuleToggle>,
    },
    Waypoints {
        op: WaypointOp,
    },
    Panic {
        reason: String,
    },
    // Combat and movement: doctrine loops the runtime drives at 20 Hz.
    Attack {
        entity_id: u64,
        crit: bool,
    },
    Combat {
        entity_id: u64,
        doctrine: Option<Doctrine>,
        disengage_hp: Option<f32>,
    },
    Shoot {
        target: LookTarget,
        ammo_slot: Option<u8>,
    },
    Shield {
        on: bool,
    },
    Retreat {
        mode: RetreatMode,
    },
    /// Sleep in the base bed. Never a travel bed.
    Sleep,
    /// Runtime pathfinds to the column (x, z) over loaded chunks.
    Goto {
        x: f64,
        z: f64,
        y: Option<f64>,
        run: bool,
    },
    // World queries: ask instead of dumping every block.
    FindBlocks {
        ids: Vec<String>,
        max: u32,
    },
    InspectBox {
        center: BlockPos,
        radius: u8,
    },
    SurfaceMap {
        radius_chunks: u8,
    },
    // Human actions: built-ins plus ones the session defines itself.
    DefineAction {
        name: String,
        description: String,
        params: Vec<String>,
        steps: Vec<J>,
    },
    RunAction {
        name: String,
        args: J,
    },
    // Session safety: watchdog keepalive and the human takeover.
    Heartbeat,
    Pause,
    Resume,
    // Extra aim helpers for skills and hand-written moves.
    LookDir {
        yaw: f32,
        pitch: f32,
    },
    SelectItem {
        id: String,
    },
    /// Horde mode: sweep or trigger-fire on aggressive mobs only. Never
    /// targets villagers, golems, players, or neutral mobs that aggro on hit.
    Aura {
        on: bool,
        /// TriggerBot mode: only fire when the crosshair is already on a
        /// valid target, never snap-aim.
        trigger_only: bool,
    },
}

pub fn tag(c: &Command) -> &'static str {
    match c {
        Command::Hello => "hello",
        Command::Status => "status",
        Command::WaitReady { .. } => "wait_ready",
        Command::Events { .. } => "events",
        Command::WaitFor { .. } => "wait_for",
        Command::WaitUntil { .. } => "wait_until",
        Command::Screenshot => "screenshot",
        Command::Save => "save",
        Command::Quit => "quit",
        Command::State => "state",
        Command::Inventory => "inventory",
        Command::Screen => "screen",
        Command::Entities { .. } => "entities",
        Command::Blocks { .. } => "blocks",
        Command::Messages { .. } => "messages",
        Command::Key { .. } => "key",
        Command::Mouse { .. } => "mouse",
        Command::MouseMove { .. } => "mouse_move",
        Command::Turn { .. } => "turn",
        Command::Type { .. } => "type",
        Command::UiClick { .. } => "ui_click",
        Command::UiSet { .. } => "ui_set",
        Command::ClickSlot { .. } => "click_slot",
        Command::LookAt { .. } => "look_at",
        Command::Interact { .. } => "interact",
        Command::InteractEntity { .. } => "interact_entity",
        Command::UseItem { .. } => "use_item",
        Command::Move { .. } => "move",
        Command::Hold { .. } => "hold",
        Command::Jump => "jump",
        Command::SelectSlot { .. } => "select_slot",
        Command::Drop { .. } => "drop",
        Command::Respawn => "respawn",
        Command::SignEdit { .. } => "sign_edit",
        Command::BookEdit { .. } => "book_edit",
        Command::Batch { .. } => "batch",
        Command::SetConfig { .. } => "set_config",
        Command::Waypoints { .. } => "waypoints",
        Command::Panic { .. } => "panic",
        Command::Attack { .. } => "attack",
        Command::Combat { .. } => "combat",
        Command::Shoot { .. } => "shoot",
        Command::Shield { .. } => "shield",
        Command::Retreat { .. } => "retreat",
        Command::Sleep => "sleep",
        Command::Goto { .. } => "goto",
        Command::FindBlocks { .. } => "find_blocks",
        Command::InspectBox { .. } => "inspect_box",
        Command::SurfaceMap { .. } => "surface_map",
        Command::DefineAction { .. } => "define_action",
        Command::RunAction { .. } => "run_action",
        Command::Heartbeat => "heartbeat",
        Command::Pause => "pause",
        Command::Resume => "resume",
        Command::LookDir { .. } => "look_dir",
        Command::SelectItem { .. } => "select_item",
        Command::Aura { .. } => "aura",
    }
}

impl Command {
    pub fn to_j(&self) -> J {
        let mut pairs: Vec<(&str, J)> = vec![("cmd", J::s(tag(self)))];
        match self {
            Command::Hello
            | Command::Status
            | Command::Screenshot
            | Command::Save
            | Command::Quit
            | Command::State
            | Command::Inventory
            | Command::Screen
            | Command::Jump
            | Command::Respawn => {}
            Command::WaitReady { seconds } => pairs.push(("seconds", J::n(*seconds))),
            Command::WaitUntil { seconds } => pairs.push(("seconds", J::n(*seconds))),
            Command::Events { since, limit } => {
                if let Some(s) = since {
                    pairs.push(("since", J::n(*s as f64)));
                }
                if let Some(l) = limit {
                    pairs.push(("limit", J::n(*l as f64)));
                }
            }
            Command::WaitFor {
                cond,
                timeout_s,
                since,
            } => {
                pairs.push(("wait_for", cond_to_j(cond)));
                pairs.push(("timeout_s", J::n(*timeout_s)));
                if let Some(s) = since {
                    pairs.push(("since", J::n(*s as f64)));
                }
            }
            Command::Entities { radius } => pairs.push(("radius", J::n(*radius as f64))),
            Command::Blocks { from, to } => {
                pairs.push(("from", from.to_j()));
                pairs.push(("to", to.to_j()));
            }
            Command::Messages { n } => pairs.push(("n", J::n(*n as f64))),
            Command::Key {
                action,
                key,
                times,
                interval_s,
            } => {
                pairs.push(("action", J::s(action.name())));
                pairs.push(("key", J::s(key.clone())));
                pairs.push(("times", J::n(*times as f64)));
                pairs.push(("interval_s", J::n(*interval_s as f64)));
            }
            Command::Mouse { button, action } => {
                pairs.push(("button", J::s(button.name())));
                pairs.push(("action", J::s(action.name())));
            }
            Command::MouseMove { dx, dy } => {
                pairs.push(("dx", J::n(*dx as f64)));
                pairs.push(("dy", J::n(*dy as f64)));
            }
            Command::Turn {
                dyaw,
                dpitch,
                over_s,
            } => {
                pairs.push(("dyaw", J::n(*dyaw as f64)));
                pairs.push(("dpitch", J::n(*dpitch as f64)));
                if let Some(s) = over_s {
                    pairs.push(("over_s", J::n(*s as f64)));
                }
            }
            Command::Type {
                text,
                target,
                force,
            } => {
                pairs.push(("text", J::s(text.clone())));
                pairs.push(("target", J::s(target.name())));
                pairs.push(("force", J::b(*force)));
            }
            Command::UiClick { id, button, shift } => {
                pairs.push(("id", J::s(id.clone())));
                pairs.push(("button", J::s(button.name())));
                pairs.push(("shift", J::b(*shift)));
            }
            Command::UiSet { id, value } => {
                pairs.push(("id", J::s(id.clone())));
                pairs.push(("value", J::n(*value)));
            }
            Command::ClickSlot {
                slot,
                button,
                shift,
            } => {
                pairs.push(("slot", J::n(*slot as f64)));
                pairs.push(("button", J::s(button.name())));
                pairs.push(("shift", J::b(*shift)));
            }
            Command::LookAt { target, over_s } => {
                pairs.push(("target", look_target_to_j(target)));
                if let Some(s) = over_s {
                    pairs.push(("over_s", J::n(*s as f64)));
                }
            }
            Command::Interact { pos, face, sneak } => {
                pairs.push(("pos", pos.to_j()));
                pairs.push(("face", J::s(face.name())));
                pairs.push(("sneak", J::b(*sneak)));
            }
            Command::InteractEntity { id } => pairs.push(("id", J::n(*id as f64))),
            Command::UseItem { hold_s } => {
                if let Some(s) = hold_s {
                    pairs.push(("hold_s", J::n(*s as f64)));
                }
            }
            Command::Move {
                dir,
                seconds,
                sprint,
                sneak,
                jump,
            } => {
                pairs.push(("dir", J::s(dir.name())));
                pairs.push(("seconds", J::n(*seconds as f64)));
                pairs.push(("sprint", J::b(*sprint)));
                pairs.push(("sneak", J::b(*sneak)));
                pairs.push(("jump", J::b(*jump)));
            }
            Command::Hold { act, timeout_s } => {
                pairs.push((
                    "act",
                    J::s(match act {
                        HoldAct::Mine => "mine",
                        HoldAct::Attack => "attack",
                        HoldAct::Use => "use",
                    }),
                ));
                pairs.push(("timeout_s", J::n(*timeout_s)));
            }
            Command::SelectSlot { slot } => pairs.push(("slot", J::n(*slot as f64))),
            Command::Drop { slot, all } => {
                if let Some(s) = slot {
                    pairs.push(("slot", J::n(*s as f64)));
                }
                pairs.push(("all", J::b(*all)));
            }
            Command::SignEdit { pos, lines } => {
                pairs.push(("pos", pos.to_j()));
                pairs.push((
                    "lines",
                    J::Arr(lines.iter().map(|l| J::s(l.clone())).collect()),
                ));
            }
            Command::BookEdit { lines, done } => {
                pairs.push((
                    "lines",
                    J::Arr(lines.iter().map(|l| J::s(l.clone())).collect()),
                ));
                pairs.push(("done", J::b(*done)));
            }
            Command::Batch {
                steps,
                stop_on_interrupt,
            } => {
                pairs.push(("steps", J::Arr(steps.iter().map(|s| s.to_j()).collect())));
                pairs.push(("stop_on_interrupt", J::b(*stop_on_interrupt)));
            }
            Command::SetConfig { modules } => pairs.push((
                "modules",
                J::Arr(
                    modules
                        .iter()
                        .map(|m| {
                            J::obj(vec![
                                ("name", J::s(m.name.clone())),
                                ("enabled", J::b(m.enabled)),
                                ("threshold", J::n(m.threshold as f64)),
                            ])
                        })
                        .collect(),
                ),
            )),
            Command::Waypoints { op } => pairs.push(("op", waypoint_op_to_j(op))),
            Command::Panic { reason } => pairs.push(("reason", J::s(reason.clone()))),
            Command::Attack { entity_id, crit } => {
                pairs.push(("entity_id", J::n(*entity_id as f64)));
                pairs.push(("crit", J::b(*crit)));
            }
            Command::Combat {
                entity_id,
                doctrine,
                disengage_hp,
            } => {
                pairs.push(("entity_id", J::n(*entity_id as f64)));
                if let Some(d) = doctrine {
                    pairs.push(("doctrine", J::s(d.name())));
                }
                if let Some(hp) = disengage_hp {
                    pairs.push(("disengage_hp", J::n(*hp as f64)));
                }
            }
            Command::Shoot { target, ammo_slot } => {
                pairs.push(("target", look_target_to_j(target)));
                if let Some(s) = ammo_slot {
                    pairs.push(("ammo_slot", J::n(*s as f64)));
                }
            }
            Command::Shield { on } => pairs.push(("on", J::b(*on))),
            Command::Retreat { mode } => pairs.push(("mode", mode.to_j())),
            Command::Sleep | Command::Heartbeat | Command::Pause | Command::Resume => {}
            Command::Goto { x, z, y, run } => {
                pairs.push(("x", J::n(*x)));
                pairs.push(("z", J::n(*z)));
                if let Some(yy) = y {
                    pairs.push(("y", J::n(*yy)));
                }
                pairs.push(("run", J::b(*run)));
            }
            Command::FindBlocks { ids, max } => {
                pairs.push(("ids", J::Arr(ids.iter().map(|i| J::s(i.clone())).collect())));
                pairs.push(("max", J::n(*max as f64)));
            }
            Command::InspectBox { center, radius } => {
                pairs.push(("center", center.to_j()));
                pairs.push(("radius", J::n(*radius as f64)));
            }
            Command::SurfaceMap { radius_chunks } => {
                pairs.push(("radius_chunks", J::n(*radius_chunks as f64)));
            }
            Command::DefineAction {
                name,
                description,
                params,
                steps,
            } => {
                pairs.push(("name", J::s(name.clone())));
                pairs.push(("description", J::s(description.clone())));
                pairs.push((
                    "params",
                    J::Arr(params.iter().map(|p| J::s(p.clone())).collect()),
                ));
                pairs.push(("steps", J::Arr(steps.clone())));
            }
            Command::RunAction { name, args } => {
                pairs.push(("name", J::s(name.clone())));
                pairs.push(("args", args.clone()));
            }
            Command::LookDir { yaw, pitch } => {
                pairs.push(("yaw", J::n(*yaw as f64)));
                pairs.push(("pitch", J::n(*pitch as f64)));
            }
            Command::SelectItem { id } => pairs.push(("id", J::s(id.clone()))),
            Command::Aura { on, trigger_only } => {
                pairs.push(("on", J::b(*on)));
                pairs.push(("trigger_only", J::b(*trigger_only)));
            }
        }
        J::obj(pairs)
    }

    pub fn to_json(&self) -> String {
        self.to_j().to_json()
    }

    pub fn from_json(line: &str) -> Result<Command, String> {
        let v = J::parse(line)?;
        Command::from_j(&v)
    }

    pub fn from_j(v: &J) -> Result<Command, String> {
        let cmd = req_str(v, "cmd")?;
        match cmd.as_str() {
            "hello" => Ok(Command::Hello),
            "status" => Ok(Command::Status),
            "wait_ready" => Ok(Command::WaitReady {
                seconds: req_f64(v, "seconds")?,
            }),
            "events" => Ok(Command::Events {
                since: opt_u64(v, "since")?,
                limit: opt_u32(v, "limit")?,
            }),
            "wait_for" => Ok(Command::WaitFor {
                cond: cond_from_j(req(v, "wait_for")?)?,
                timeout_s: req_f64(v, "timeout_s")?,
                since: opt_u64(v, "since")?,
            }),
            "wait_until" => Ok(Command::WaitUntil {
                seconds: req_f64(v, "seconds")?,
            }),
            "screenshot" => Ok(Command::Screenshot),
            "save" => Ok(Command::Save),
            "quit" => Ok(Command::Quit),
            "state" => Ok(Command::State),
            "inventory" => Ok(Command::Inventory),
            "screen" => Ok(Command::Screen),
            "entities" => Ok(Command::Entities {
                radius: req_f32(v, "radius")?,
            }),
            "blocks" => Ok(Command::Blocks {
                from: BlockPos::from_j(req(v, "from")?)?,
                to: BlockPos::from_j(req(v, "to")?)?,
            }),
            "messages" => Ok(Command::Messages {
                n: req_u32(v, "n")?,
            }),
            "key" => Ok(Command::Key {
                action: KeyAction::from(&req_str(v, "action")?)
                    .ok_or_else(|| "bad key action".to_string())?,
                key: req_str(v, "key")?,
                times: req_u8(v, "times")?,
                interval_s: req_f32(v, "interval_s")?,
            }),
            "mouse" => Ok(Command::Mouse {
                button: MouseButton::from(&req_str(v, "button")?)
                    .ok_or_else(|| "bad mouse button".to_string())?,
                action: ButtonAction::from(&req_str(v, "action")?)
                    .ok_or_else(|| "bad button action".to_string())?,
            }),
            "mouse_move" => Ok(Command::MouseMove {
                dx: req_i32(v, "dx")?,
                dy: req_i32(v, "dy")?,
            }),
            "turn" => Ok(Command::Turn {
                dyaw: req_f32(v, "dyaw")?,
                dpitch: req_f32(v, "dpitch")?,
                over_s: opt_f32(v, "over_s")?,
            }),
            "type" => Ok(Command::Type {
                text: req_str(v, "text")?,
                target: TypeTarget::from(&req_str(v, "target")?)
                    .ok_or_else(|| "bad type target".to_string())?,
                force: opt_bool(v, "force")?,
            }),
            "ui_click" => Ok(Command::UiClick {
                id: req_str(v, "id")?,
                button: MouseButton::from(&req_str(v, "button")?)
                    .ok_or_else(|| "bad mouse button".to_string())?,
                shift: req_bool(v, "shift")?,
            }),
            "ui_set" => Ok(Command::UiSet {
                id: req_str(v, "id")?,
                value: req_f64(v, "value")?,
            }),
            "click_slot" => Ok(Command::ClickSlot {
                slot: req_u32(v, "slot")?,
                button: MouseButton::from(&req_str(v, "button")?)
                    .ok_or_else(|| "bad mouse button".to_string())?,
                shift: req_bool(v, "shift")?,
            }),
            "look_at" => Ok(Command::LookAt {
                target: look_target_from_j(req(v, "target")?)?,
                over_s: opt_f32(v, "over_s")?,
            }),
            "interact" => Ok(Command::Interact {
                pos: BlockPos::from_j(req(v, "pos")?)?,
                face: Face::from(&req_str(v, "face")?).ok_or_else(|| "bad face".to_string())?,
                sneak: req_bool(v, "sneak")?,
            }),
            "interact_entity" => Ok(Command::InteractEntity {
                id: req_u64(v, "id")?,
            }),
            "use_item" => Ok(Command::UseItem {
                hold_s: opt_f32(v, "hold_s")?,
            }),
            "move" => Ok(Command::Move {
                dir: Dir::from(&req_str(v, "dir")?).ok_or_else(|| "bad dir".to_string())?,
                seconds: req_f32(v, "seconds")?,
                sprint: req_bool(v, "sprint")?,
                sneak: req_bool(v, "sneak")?,
                jump: req_bool(v, "jump")?,
            }),
            "hold" => Ok(Command::Hold {
                act: match req_str(v, "act")?.as_str() {
                    "mine" => HoldAct::Mine,
                    "attack" => HoldAct::Attack,
                    "use" => HoldAct::Use,
                    _ => return Err("bad hold act".into()),
                },
                timeout_s: req_f32(v, "timeout_s")?,
            }),
            "jump" => Ok(Command::Jump),
            "select_slot" => Ok(Command::SelectSlot {
                slot: req_u8(v, "slot")?,
            }),
            "drop" => Ok(Command::Drop {
                slot: opt_u32(v, "slot")?.map(|s| s as u8),
                all: req_bool(v, "all")?,
            }),
            "respawn" => Ok(Command::Respawn),
            "sign_edit" => Ok(Command::SignEdit {
                pos: BlockPos::from_j(req(v, "pos")?)?,
                lines: strings(req(v, "lines")?)?,
            }),
            "book_edit" => Ok(Command::BookEdit {
                lines: strings(req(v, "lines")?)?,
                done: req_bool(v, "done")?,
            }),
            "batch" => Ok(Command::Batch {
                steps: arr(req(v, "steps")?)?
                    .iter()
                    .map(Command::from_j)
                    .collect::<Result<Vec<_>, _>>()?,
                stop_on_interrupt: req_bool(v, "stop_on_interrupt")?,
            }),
            "set_config" => Ok(Command::SetConfig {
                modules: arr(req(v, "modules")?)?
                    .iter()
                    .map(|m| -> Result<ModuleToggle, String> {
                        Ok(ModuleToggle {
                            name: req_str(m, "name")?,
                            enabled: req_bool(m, "enabled")?,
                            threshold: req_f32(m, "threshold")?,
                        })
                    })
                    .collect::<Result<Vec<_>, _>>()?,
            }),
            "waypoints" => Ok(Command::Waypoints {
                op: waypoint_op_from_j(req(v, "op")?)?,
            }),
            "panic" => Ok(Command::Panic {
                reason: req_str(v, "reason")?,
            }),
            "attack" => Ok(Command::Attack {
                entity_id: req_u64(v, "entity_id")?,
                crit: req_bool(v, "crit")?,
            }),
            "combat" => Ok(Command::Combat {
                entity_id: req_u64(v, "entity_id")?,
                doctrine: match v.get("doctrine") {
                    None => None,
                    Some(d) => Some(
                        Doctrine::from(d.as_str().ok_or_else(|| "bad doctrine".to_string())?)
                            .ok_or_else(|| "bad doctrine".to_string())?,
                    ),
                },
                disengage_hp: opt_f32(v, "disengage_hp")?,
            }),
            "shoot" => Ok(Command::Shoot {
                target: look_target_from_j(req(v, "target")?)?,
                ammo_slot: opt_u8(v, "ammo_slot")?,
            }),
            "shield" => Ok(Command::Shield {
                on: req_bool(v, "on")?,
            }),
            "retreat" => Ok(Command::Retreat {
                mode: RetreatMode::from_j(req(v, "mode")?)?,
            }),
            "sleep" => Ok(Command::Sleep),
            "goto" => Ok(Command::Goto {
                x: req_f64(v, "x")?,
                z: req_f64(v, "z")?,
                y: v.get("y").and_then(J::as_num),
                run: req_bool(v, "run")?,
            }),
            "find_blocks" => Ok(Command::FindBlocks {
                ids: v
                    .get("ids")
                    .and_then(J::as_arr)
                    .ok_or_else(|| "missing ids".to_string())?
                    .iter()
                    .map(|i| {
                        i.as_str()
                            .ok_or_else(|| "bad block id".to_string())
                            .map(|s| s.to_string())
                    })
                    .collect::<Result<Vec<String>, String>>()?,
                max: opt_u32(v, "max")?.unwrap_or(64),
            }),
            "inspect_box" => Ok(Command::InspectBox {
                center: BlockPos::from_j(req(v, "center")?)?,
                radius: opt_u8(v, "radius")?.unwrap_or(8),
            }),
            "surface_map" => Ok(Command::SurfaceMap {
                radius_chunks: opt_u8(v, "radius_chunks")?.unwrap_or(12),
            }),
            "define_action" => Ok(Command::DefineAction {
                name: req_str(v, "name")?,
                description: v
                    .get("description")
                    .and_then(J::as_str)
                    .unwrap_or("")
                    .to_string(),
                params: v
                    .get("params")
                    .and_then(J::as_arr)
                    .unwrap_or(&[])
                    .iter()
                    .map(|p| {
                        p.as_str()
                            .ok_or_else(|| "bad param".to_string())
                            .map(|s| s.to_string())
                    })
                    .collect::<Result<Vec<String>, String>>()?,
                steps: v
                    .get("steps")
                    .and_then(J::as_arr)
                    .ok_or_else(|| "missing steps".to_string())?
                    .to_vec(),
            }),
            "run_action" => Ok(Command::RunAction {
                name: req_str(v, "name")?,
                args: v.get("args").cloned().unwrap_or(J::Obj(vec![])),
            }),
            "heartbeat" => Ok(Command::Heartbeat),
            "pause" => Ok(Command::Pause),
            "resume" => Ok(Command::Resume),
            "look_dir" => Ok(Command::LookDir {
                yaw: v.get("yaw").and_then(J::as_num).unwrap_or(0.0) as f32,
                pitch: req_f32(v, "pitch")?,
            }),
            "select_item" => Ok(Command::SelectItem {
                id: req_str(v, "id")?,
            }),
            "aura" => Ok(Command::Aura {
                on: req_bool(v, "on")?,
                trigger_only: req_bool(v, "trigger_only")?,
            }),
            other => Err(format!("unknown command '{other}'")),
        }
    }
}

fn cond_to_j(c: &WaitCond) -> J {
    match c {
        WaitCond::Screen(s) => J::obj(vec![("kind", J::s("screen")), ("value", J::s(s.clone()))]),
        WaitCond::Widget(s) => J::obj(vec![("kind", J::s("widget")), ("value", J::s(s.clone()))]),
        WaitCond::Loaded => J::obj(vec![("kind", J::s("loaded"))]),
        WaitCond::Chat(s) => J::obj(vec![("kind", J::s("chat")), ("value", J::s(s.clone()))]),
        WaitCond::Event(s) => J::obj(vec![("kind", J::s("event")), ("value", J::s(s.clone()))]),
    }
}

fn cond_from_j(v: &J) -> Result<WaitCond, String> {
    let kind = req_str(v, "kind")?;
    let value = v.get("value").and_then(J::as_str).unwrap_or("");
    match kind.as_str() {
        "screen" => Ok(WaitCond::Screen(value.to_string())),
        "widget" => Ok(WaitCond::Widget(value.to_string())),
        "loaded" => Ok(WaitCond::Loaded),
        "chat" => Ok(WaitCond::Chat(value.to_string())),
        "event" => Ok(WaitCond::Event(value.to_string())),
        _ => Err(format!("bad wait condition '{kind}'")),
    }
}

fn look_target_to_j(t: &LookTarget) -> J {
    match t {
        LookTarget::Pos { x, y, z } => J::obj(vec![
            ("kind", J::s("pos")),
            ("x", J::n(*x)),
            ("y", J::n(*y)),
            ("z", J::n(*z)),
        ]),
        LookTarget::Block { pos, face } => J::obj(vec![
            ("kind", J::s("block")),
            ("x", J::n(pos.x as f64)),
            ("y", J::n(pos.y as f64)),
            ("z", J::n(pos.z as f64)),
            ("face", J::s(face.name())),
        ]),
        LookTarget::Entity { id } => {
            J::obj(vec![("kind", J::s("entity")), ("id", J::n(*id as f64))])
        }
    }
}

fn look_target_from_j(v: &J) -> Result<LookTarget, String> {
    match req_str(v, "kind")?.as_str() {
        "pos" => Ok(LookTarget::Pos {
            x: req_f64(v, "x")?,
            y: req_f64(v, "y")?,
            z: req_f64(v, "z")?,
        }),
        "block" => Ok(LookTarget::Block {
            pos: BlockPos {
                x: num_i32(v, "x")?,
                y: num_i32(v, "y")?,
                z: num_i32(v, "z")?,
            },
            face: Face::from(&req_str(v, "face")?).ok_or_else(|| "bad face".to_string())?,
        }),
        "entity" => Ok(LookTarget::Entity {
            id: req_u64(v, "id")?,
        }),
        k => Err(format!("bad look target '{k}'")),
    }
}

fn waypoint_op_to_j(op: &WaypointOp) -> J {
    match op {
        WaypointOp::List => J::obj(vec![("kind", J::s("list"))]),
        WaypointOp::Add {
            name,
            kind,
            x,
            y,
            z,
        } => J::obj(vec![
            ("kind", J::s("add")),
            ("name", J::s(name.clone())),
            ("wp_kind", J::s(kind.clone())),
            ("x", J::n(*x)),
            ("y", J::n(*y)),
            ("z", J::n(*z)),
        ]),
        WaypointOp::Remove { name } => {
            J::obj(vec![("kind", J::s("remove")), ("name", J::s(name.clone()))])
        }
    }
}

fn waypoint_op_from_j(v: &J) -> Result<WaypointOp, String> {
    match req_str(v, "kind")?.as_str() {
        "list" => Ok(WaypointOp::List),
        "add" => Ok(WaypointOp::Add {
            name: req_str(v, "name")?,
            kind: req_str(v, "wp_kind")?,
            x: req_f64(v, "x")?,
            y: req_f64(v, "y")?,
            z: req_f64(v, "z")?,
        }),
        "remove" => Ok(WaypointOp::Remove {
            name: req_str(v, "name")?,
        }),
        k => Err(format!("bad waypoint op '{k}'")),
    }
}

fn req<'a>(v: &'a J, k: &str) -> Result<&'a J, String> {
    v.get(k).ok_or_else(|| format!("missing '{k}'"))
}

fn req_str(v: &J, k: &str) -> Result<String, String> {
    Ok(req(v, k)?
        .as_str()
        .ok_or_else(|| format!("'{k}' is not a string"))?
        .to_string())
}

fn req_bool(v: &J, k: &str) -> Result<bool, String> {
    req(v, k)?
        .as_bool()
        .ok_or_else(|| format!("'{k}' is not a bool"))
}

fn req_f64(v: &J, k: &str) -> Result<f64, String> {
    req(v, k)?
        .as_num()
        .ok_or_else(|| format!("'{k}' is not a number"))
}

fn req_f32(v: &J, k: &str) -> Result<f32, String> {
    Ok(req_f64(v, k)? as f32)
}

fn num_i32(v: &J, k: &str) -> Result<i32, String> {
    Ok(req(v, k)?
        .as_num()
        .ok_or_else(|| format!("'{k}' is not a number"))? as i32)
}

fn req_i32(v: &J, k: &str) -> Result<i32, String> {
    num_i32(v, k)
}

fn req_u8(v: &J, k: &str) -> Result<u8, String> {
    let n = req_f64(v, k)?;
    if !(0.0..=255.0).contains(&n) {
        return Err(format!("'{k}' out of range"));
    }
    Ok(n as u8)
}

fn req_u32(v: &J, k: &str) -> Result<u32, String> {
    let n = req_f64(v, k)?;
    if !(0.0..=u32::MAX as f64).contains(&n) {
        return Err(format!("'{k}' out of range"));
    }
    Ok(n as u32)
}

fn req_u64(v: &J, k: &str) -> Result<u64, String> {
    let n = req_f64(v, k)?;
    if !(0.0..=9.0e15).contains(&n) {
        return Err(format!("'{k}' out of range"));
    }
    Ok(n as u64)
}

fn opt_num(v: &J, k: &str) -> Result<Option<f64>, String> {
    match v.get(k) {
        Some(x) => Ok(Some(x.as_num().ok_or(format!("'{k}' is not a number"))?)),
        None => Ok(None),
    }
}

fn opt_f32(v: &J, k: &str) -> Result<Option<f32>, String> {
    Ok(opt_num(v, k)?.map(|n| n as f32))
}

fn opt_u32(v: &J, k: &str) -> Result<Option<u32>, String> {
    Ok(opt_num(v, k)?.map(|n| n as u32))
}

fn opt_u64(v: &J, k: &str) -> Result<Option<u64>, String> {
    Ok(opt_num(v, k)?.map(|n| n as u64))
}

fn arr(v: &J) -> Result<&[J], String> {
    v.as_arr().ok_or_else(|| "expected an array".to_string())
}

fn strings(v: &J) -> Result<Vec<String>, String> {
    arr(v)?
        .iter()
        .map(|x| {
            x.as_str()
                .map(String::from)
                .ok_or_else(|| "expected a string".to_string())
        })
        .collect()
}

fn opt_bool(v: &J, key: &str) -> Result<bool, String> {
    Ok(v.get(key).and_then(J::as_bool).unwrap_or(false))
}

fn opt_u8(v: &J, key: &str) -> Result<Option<u8>, String> {
    Ok(v.get(key).and_then(J::as_num).map(|n| n as u8))
}

impl Command {
    /// The verb name for this command, as used on the wire.
    pub fn tag(&self) -> &'static str {
        tag(self)
    }
}

/// Whether a verb name is a real command. The action registry uses it to
/// validate action steps without needing their parameters filled in yet.
pub fn known_verb(s: &str) -> bool {
    matches!(
        s,
        "attack"
            | "aura"
            | "batch"
            | "blocks"
            | "book_edit"
            | "click_slot"
            | "combat"
            | "define_action"
            | "drop"
            | "entities"
            | "events"
            | "find_blocks"
            | "goto"
            | "heartbeat"
            | "hello"
            | "hold"
            | "inspect_box"
            | "interact"
            | "interact_entity"
            | "inventory"
            | "jump"
            | "key"
            | "look_at"
            | "look_dir"
            | "messages"
            | "mouse"
            | "mouse_move"
            | "move"
            | "panic"
            | "pause"
            | "quit"
            | "respawn"
            | "resume"
            | "retreat"
            | "run_action"
            | "save"
            | "screen"
            | "screenshot"
            | "select_item"
            | "select_slot"
            | "set_config"
            | "shield"
            | "shoot"
            | "sign_edit"
            | "sleep"
            | "state"
            | "status"
            | "surface_map"
            | "turn"
            | "type"
            | "ui_click"
            | "ui_set"
            | "use_item"
            | "wait_for"
            | "wait_ready"
            | "wait_until"
            | "waypoints"
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_commands() -> Vec<Command> {
        vec![
            Command::Hello,
            Command::Status,
            Command::WaitReady { seconds: 90.0 },
            Command::Events {
                since: Some(4),
                limit: Some(20),
            },
            Command::Events {
                since: None,
                limit: None,
            },
            Command::WaitFor {
                cond: WaitCond::Screen("inventory".into()),
                timeout_s: 5.0,
                since: Some(2),
            },
            Command::WaitFor {
                cond: WaitCond::Event("hurt".into()),
                timeout_s: 30.0,
                since: None,
            },
            Command::WaitUntil { seconds: 420.0 },
            Command::WaitFor {
                cond: WaitCond::Loaded,
                timeout_s: 60.0,
                since: None,
            },
            Command::Screenshot,
            Command::Save,
            Command::Quit,
            Command::State,
            Command::Inventory,
            Command::Screen,
            Command::Entities { radius: 24.0 },
            Command::Blocks {
                from: BlockPos::new(0, -1, 0),
                to: BlockPos::new(4, 3, 4),
            },
            Command::Messages { n: 10 },
            Command::Key {
                action: KeyAction::Tap,
                key: "key.keyboard.e".into(),
                times: 1,
                interval_s: 0.0,
            },
            Command::Key {
                action: KeyAction::Repeat,
                key: "key.keyboard.space".into(),
                times: 3,
                interval_s: 0.25,
            },
            Command::Mouse {
                button: MouseButton::Right,
                action: ButtonAction::Click,
            },
            Command::Mouse {
                button: MouseButton::Left,
                action: ButtonAction::Down,
            },
            Command::MouseMove { dx: 40, dy: -12 },
            Command::Turn {
                dyaw: 90.0,
                dpitch: -15.0,
                over_s: Some(0.4),
            },
            Command::Type {
                text: "hello there".into(),
                target: TypeTarget::Chat,
                force: false,
            },
            Command::Type {
                text: "Fo's base".into(),
                target: TypeTarget::AnvilRename,
                force: false,
            },
            Command::Type {
                text: "new world".into(),
                target: TypeTarget::WorldName,
                force: false,
            },
            Command::UiClick {
                id: "done".into(),
                button: MouseButton::Left,
                shift: false,
            },
            Command::UiSet {
                id: "fov".into(),
                value: 0.5,
            },
            Command::ClickSlot {
                slot: 12,
                button: MouseButton::Left,
                shift: true,
            },
            Command::LookAt {
                target: LookTarget::Pos {
                    x: 10.5,
                    y: 64.0,
                    z: -3.25,
                },
                over_s: Some(0.3),
            },
            Command::LookAt {
                target: LookTarget::Block {
                    pos: BlockPos::new(7, 64, 7),
                    face: Face::Top,
                },
                over_s: None,
            },
            Command::LookAt {
                target: LookTarget::Entity { id: 42 },
                over_s: None,
            },
            Command::Interact {
                pos: BlockPos::new(7, 64, 7),
                face: Face::Top,
                sneak: false,
            },
            Command::Interact {
                pos: BlockPos::new(1, 70, 2),
                face: Face::East,
                sneak: true,
            },
            Command::InteractEntity { id: 42 },
            Command::UseItem { hold_s: Some(1.6) },
            Command::UseItem { hold_s: None },
            Command::Move {
                dir: Dir::Forward,
                seconds: 2.5,
                sprint: true,
                sneak: false,
                jump: false,
            },
            Command::Hold {
                act: HoldAct::Mine,
                timeout_s: 8.0,
            },
            Command::Hold {
                act: HoldAct::Attack,
                timeout_s: 2.0,
            },
            Command::Jump,
            Command::SelectSlot { slot: 3 },
            Command::Drop {
                slot: Some(0),
                all: false,
            },
            Command::Drop {
                slot: None,
                all: true,
            },
            Command::Respawn,
            Command::SignEdit {
                pos: BlockPos::new(0, 64, 0),
                lines: vec!["a".into(), "b".into(), "c".into(), "d".into()],
            },
            Command::BookEdit {
                lines: vec!["page one".into()],
                done: true,
            },
            Command::Batch {
                steps: vec![Command::SelectSlot { slot: 0 }, Command::Jump],
                stop_on_interrupt: true,
            },
            Command::SetConfig {
                modules: vec![ModuleToggle {
                    name: "auto_eat".into(),
                    enabled: true,
                    threshold: 10.0,
                }],
            },
            Command::Waypoints {
                op: WaypointOp::Add {
                    name: "igloo-1".into(),
                    kind: "igloo".into(),
                    x: 1234.5,
                    y: 70.0,
                    z: -2048.0,
                },
            },
            Command::Waypoints {
                op: WaypointOp::List,
            },
            Command::Waypoints {
                op: WaypointOp::Remove {
                    name: "igloo-1".into(),
                },
            },
            Command::Panic {
                reason: "lava".into(),
            },
            Command::Attack {
                entity_id: 42,
                crit: false,
            },
            Command::Combat {
                entity_id: 42,
                doctrine: Some(Doctrine::Kite),
                disengage_hp: Some(8.0),
            },
            Command::Shoot {
                target: LookTarget::Entity { id: 42 },
                ammo_slot: Some(2),
            },
            Command::Shield { on: true },
            Command::Retreat {
                mode: RetreatMode::Away { blocks: 8.0 },
            },
            Command::Retreat {
                mode: RetreatMode::Waypoint {
                    name: "base".into(),
                },
            },
            Command::Sleep,
            Command::Goto {
                x: 12.5,
                z: -30.0,
                y: None,
                run: true,
            },
            Command::FindBlocks {
                ids: vec!["chest".into(), "spruce_log".into()],
                max: 20,
            },
            Command::InspectBox {
                center: BlockPos::new(10, 64, 10),
                radius: 8,
            },
            Command::SurfaceMap { radius_chunks: 12 },
            Command::DefineAction {
                name: "wall_patch".into(),
                description: "fill one breach block".into(),
                params: vec!["x".into(), "y".into(), "z".into()],
                steps: vec![J::obj(vec![("cmd", J::s("state"))])],
            },
            Command::RunAction {
                name: "wall_patch".into(),
                args: J::obj(vec![("x", J::n(1.0))]),
            },
            Command::Heartbeat,
            Command::Pause,
            Command::Resume,
            Command::LookDir {
                yaw: 180.0,
                pitch: 90.0,
            },
            Command::SelectItem {
                id: "water_bucket".into(),
            },
            Command::Aura {
                on: true,
                trigger_only: false,
            },
        ]
    }

    #[test]
    fn every_command_roundtrips() {
        for c in sample_commands() {
            let line = c.to_json();
            let back = Command::from_json(&line).expect(&line);
            assert_eq!(back, c, "roundtrip failed for {line}");
        }
    }

    #[test]
    fn nested_batch_roundtrips() {
        let c = Command::Batch {
            steps: vec![
                Command::Batch {
                    steps: vec![Command::Jump],
                    stop_on_interrupt: false,
                },
                Command::Move {
                    dir: Dir::Left,
                    seconds: 1.0,
                    sprint: false,
                    sneak: true,
                    jump: false,
                },
            ],
            stop_on_interrupt: true,
        };
        assert_eq!(Command::from_json(&c.to_json()).unwrap(), c);
    }

    #[test]
    fn unknown_or_missing_fields_are_errors() {
        assert!(Command::from_json("{\"cmd\":\"nope\"}").is_err());
        assert!(Command::from_json("{\"cmd\":\"move\"}").is_err());
        assert!(Command::from_json("{\"cmd\":\"move\",\"dir\":\"sideways\",\"seconds\":1,\"sprint\":false,\"sneak\":false,\"jump\":false}").is_err());
        assert!(Command::from_json("not json").is_err());
    }
}
