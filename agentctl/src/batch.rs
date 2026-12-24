//! The batch runner: ordered agent commands executed inside the tick loop,
//! with the reflex interrupts that hand control back the moment something
//! needs attention. A batch never outruns its reflexes: health, hazards,
//! hostiles, screens and the person's own input all abort it, and every held
//! key and button is released before the hand-off.

use crate::perception::{ChatLine, Vitals};
use crate::schema::{ButtonAction, Command, Dir, KeyAction, MouseButton};

/// When the reflexes fire. Thresholds are configurable per session; the
/// defaults are conservative on purpose.
#[derive(Debug, Clone)]
pub struct ReflexConfig {
    /// Interrupt when health is at or below this.
    pub hp_threshold: f32,
    /// Interrupt when a hostile entity is inside this radius.
    pub hostile_radius: f32,
    pub abort_on_screen_change: bool,
    pub abort_on_chat: bool,
    pub abort_on_user_input: bool,
}

impl Default for ReflexConfig {
    fn default() -> ReflexConfig {
        ReflexConfig {
            hp_threshold: 8.0,
            hostile_radius: 6.0,
            abort_on_screen_change: true,
            abort_on_chat: true,
            abort_on_user_input: true,
        }
    }
}

/// What the runtime reports each tick. The runner matches it against the
/// reflex rules.
#[derive(Debug, Clone)]
pub enum ReflexEvent {
    Vitals(Vitals),
    Died,
    Chat(ChatLine),
    HostileNear { id: u64, dist: f32 },
    ScreenOpened { name: String },
    ScreenClosed,
    UserInput,
}

/// Why a batch stopped. The agent gets this instead of its next step.
#[derive(Debug, Clone, PartialEq)]
pub enum Interrupt {
    HpDropped { hp: f32, threshold: f32 },
    InHazard { kind: String },
    Drowning,
    Died,
    HostileClose { id: u64, dist: f32 },
    UnexpectedScreen { got: Option<String> },
    ChatArrived,
    UserTookOver,
}

impl Interrupt {
    pub fn reason(&self) -> String {
        match self {
            Interrupt::HpDropped { hp, threshold } => {
                format!("hp {hp} at or below threshold {threshold}")
            }
            Interrupt::InHazard { kind } => format!("in {kind}"),
            Interrupt::Drowning => "drowning".into(),
            Interrupt::Died => "died".into(),
            Interrupt::HostileClose { id, dist } => format!("hostile {id} within {dist}"),
            Interrupt::UnexpectedScreen { got } => match got {
                Some(name) => format!("unexpected screen '{name}'"),
                None => "screen closed unexpectedly".into(),
            },
            Interrupt::ChatArrived => "new chat arrived".into(),
            Interrupt::UserTookOver => "user input took over".into(),
        }
    }
}

/// What a running batch is holding down right now, so an abort can let go of
/// exactly that.
#[derive(Debug, Default, PartialEq)]
pub struct Holds {
    pub keys: Vec<String>,
    pub buttons: Vec<MouseButton>,
}

#[derive(Debug, PartialEq)]
pub enum RunState {
    Idle,
    Running,
    Interrupted(Interrupt),
    Done { completed: usize },
}

pub struct BatchRunner {
    cfg: ReflexConfig,
    steps: Vec<Command>,
    next: usize,
    expected_screen: Option<String>,
    stop_on_interrupt: bool,
    holds: Holds,
    state: RunState,
    last_release: Vec<Command>,
}

impl BatchRunner {
    pub fn new(cfg: ReflexConfig) -> BatchRunner {
        BatchRunner {
            cfg,
            steps: Vec::new(),
            next: 0,
            expected_screen: None,
            stop_on_interrupt: true,
            holds: Holds::default(),
            state: RunState::Idle,
            last_release: Vec::new(),
        }
    }

    /// Starts a batch. `expected_screen` names the screen the batch itself
    /// opens (an inventory, a chest): opening it is part of the plan,
    /// anything else is an interrupt. Soft interrupts (screens, chat) only
    /// stop the batch when `stop_on_interrupt` is set; hard reflexes (hp,
    /// hazards, hostiles, death, user input) always do.
    pub fn start(
        &mut self,
        steps: Vec<Command>,
        expected_screen: Option<String>,
        stop_on_interrupt: bool,
    ) -> Result<(), String> {
        if self.state == RunState::Running {
            return Err("a batch is already running".into());
        }
        self.steps = steps;
        self.next = 0;
        self.expected_screen = expected_screen;
        self.stop_on_interrupt = stop_on_interrupt;
        self.holds = Holds::default();
        self.state = RunState::Running;
        Ok(())
    }

    pub fn is_running(&self) -> bool {
        self.state == RunState::Running
    }

    pub fn state(&self) -> &RunState {
        &self.state
    }

    /// The next step to execute, or `None` when nothing is running.
    pub fn next(&self) -> Option<&Command> {
        if self.state == RunState::Running && self.next < self.steps.len() {
            Some(&self.steps[self.next])
        } else {
            None
        }
    }

    /// The runtime executed `next()`'s step; mark it done and track what it
    /// is now holding down.
    pub fn advance(&mut self) {
        if !self.is_running() {
            return;
        }
        if let Some(c) = self.steps.get(self.next).cloned() {
            self.record_hold(&c);
        }
        self.next += 1;
        if self.next >= self.steps.len() {
            let completed = self.next;
            self.state = RunState::Done { completed };
            self.expected_screen = None;
        }
    }

    /// Feed one reflex event. Returns the interrupt when the batch stopped
    /// because of it; the release commands ride in `release_commands()`.
    pub fn on_event(&mut self, event: &ReflexEvent) -> Option<Interrupt> {
        if !self.is_running() {
            return None;
        }
        let verdict = self.evaluate(event);
        let (interrupt, hard) = verdict?;
        if hard || self.stop_on_interrupt {
            let release = self.release_all();
            self.state = RunState::Interrupted(interrupt.clone());
            self.steps.clear();
            self.next = 0;
            self.expected_screen = None;
            self.holds = Holds::default();
            self.last_release = release;
            Some(interrupt)
        } else {
            None
        }
    }

    /// The commands that undo the holds: key ups and button ups. After an
    /// interrupt these are the exact commands that let go; the runtime runs
    /// them before anything else.
    pub fn release_commands(&self) -> &[Command] {
        &self.last_release
    }

    /// The commands that would undo the holds right now.
    pub fn release_all(&self) -> Vec<Command> {
        let mut out = Vec::new();
        for key in &self.holds.keys {
            out.push(Command::Key {
                action: KeyAction::Up,
                key: key.clone(),
                times: 1,
                interval_s: 0.0,
            });
        }
        for button in &self.holds.buttons {
            out.push(Command::Mouse {
                button: *button,
                action: ButtonAction::Up,
            });
        }
        out
    }

    fn evaluate(&self, event: &ReflexEvent) -> Option<(Interrupt, bool)> {
        match event {
            ReflexEvent::Died => Some((Interrupt::Died, true)),
            ReflexEvent::Vitals(v) => {
                if v.in_lava {
                    Some((
                        Interrupt::InHazard {
                            kind: "lava".into(),
                        },
                        true,
                    ))
                } else if v.on_fire {
                    Some((
                        Interrupt::InHazard {
                            kind: "fire".into(),
                        },
                        true,
                    ))
                } else if v.in_powder_snow {
                    Some((
                        Interrupt::InHazard {
                            kind: "powder_snow".into(),
                        },
                        true,
                    ))
                } else if v.drowning {
                    Some((Interrupt::Drowning, true))
                } else if v.hp <= self.cfg.hp_threshold {
                    Some((
                        Interrupt::HpDropped {
                            hp: v.hp,
                            threshold: self.cfg.hp_threshold,
                        },
                        true,
                    ))
                } else {
                    None
                }
            }
            ReflexEvent::HostileNear { id, dist } => {
                if *dist <= self.cfg.hostile_radius {
                    Some((
                        Interrupt::HostileClose {
                            id: *id,
                            dist: *dist,
                        },
                        true,
                    ))
                } else {
                    None
                }
            }
            ReflexEvent::ScreenOpened { name } => {
                if self.expected_screen.as_deref() == Some(name.as_str()) {
                    None
                } else if self.cfg.abort_on_screen_change {
                    Some((
                        Interrupt::UnexpectedScreen {
                            got: Some(name.clone()),
                        },
                        false,
                    ))
                } else {
                    None
                }
            }
            ReflexEvent::ScreenClosed => {
                if self.expected_screen.is_some() && self.cfg.abort_on_screen_change {
                    Some((Interrupt::UnexpectedScreen { got: None }, false))
                } else {
                    None
                }
            }
            ReflexEvent::Chat(_) if self.cfg.abort_on_chat => Some((Interrupt::ChatArrived, false)),
            ReflexEvent::UserInput if self.cfg.abort_on_user_input => {
                Some((Interrupt::UserTookOver, true))
            }
            _ => None,
        }
    }

    fn ensure_button(&mut self, button: MouseButton) {
        if !self.holds.buttons.contains(&button) {
            self.holds.buttons.push(button);
        }
    }

    fn record_hold(&mut self, c: &Command) {
        match c {
            Command::Key {
                action: KeyAction::Down,
                key,
                ..
            } => {
                if !self.holds.keys.contains(key) {
                    self.holds.keys.push(key.clone());
                }
            }
            Command::Key {
                action: KeyAction::Up,
                key,
                ..
            } => {
                self.holds.keys.retain(|k| k != key);
            }
            Command::Mouse {
                button,
                action: ButtonAction::Down,
            } => {
                if !self.holds.buttons.contains(button) {
                    self.holds.buttons.push(*button);
                }
            }
            Command::Mouse {
                button,
                action: ButtonAction::Up,
            } => {
                self.holds.buttons.retain(|b| b != button);
            }
            Command::Move {
                dir,
                seconds: _,
                sprint,
                sneak,
                jump: _,
            } => {
                let key = move_key(*dir).to_string();
                if !self.holds.keys.contains(&key) {
                    self.holds.keys.push(key);
                }
                if *sprint && !self.holds.keys.contains(&"key.sprint".to_string()) {
                    self.holds.keys.push("key.sprint".into());
                }
                if *sneak && !self.holds.keys.contains(&"key.sneak".to_string()) {
                    self.holds.keys.push("key.sneak".into());
                }
            }
            Command::Hold { act, .. } => {
                let button = match act {
                    crate::schema::HoldAct::Mine | crate::schema::HoldAct::Attack => {
                        MouseButton::Left
                    }
                    crate::schema::HoldAct::Use => MouseButton::Right,
                };
                self.ensure_button(button);
            }
            Command::UseItem { .. } => self.ensure_button(MouseButton::Right),
            _ => {}
        }
    }
}

/// The canonical movement key names; the runtime maps them to the game's own
/// keybinds (which the player may have rebound).
pub fn move_key(dir: Dir) -> &'static str {
    match dir {
        Dir::Forward => "key.forward",
        Dir::Back => "key.back",
        Dir::Left => "key.left",
        Dir::Right => "key.right",
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::perception::ChatLine;

    fn vitals(hp: f32) -> Vitals {
        Vitals {
            attack_cooldown: 0.0,
            dimension: "overworld".to_string(),
            fall_dist: 0.0,
            hp,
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
        }
    }

    fn batch() -> Vec<Command> {
        vec![
            Command::SelectSlot { slot: 0 },
            Command::Move {
                dir: Dir::Forward,
                seconds: 2.0,
                sprint: true,
                sneak: false,
                jump: false,
            },
            Command::Jump,
        ]
    }

    #[test]
    fn runs_steps_in_order_and_completes() {
        let mut r = BatchRunner::new(ReflexConfig::default());
        r.start(batch(), None, true).unwrap();
        assert_eq!(r.next(), Some(&Command::SelectSlot { slot: 0 }));
        r.advance();
        assert_eq!(
            r.next(),
            Some(&Command::Move {
                dir: Dir::Forward,
                seconds: 2.0,
                sprint: true,
                sneak: false,
                jump: false
            })
        );
        r.advance();
        r.advance();
        assert_eq!(r.state(), &RunState::Done { completed: 3 });
        assert!(r.next().is_none());
    }

    #[test]
    fn hp_drop_aborts_and_releases_what_is_held() {
        let mut r = BatchRunner::new(ReflexConfig::default());
        r.start(batch(), None, true).unwrap();
        r.advance(); // select slot
        r.advance(); // move forward, sprinting
        let why = r
            .on_event(&ReflexEvent::Vitals(vitals(4.0)))
            .expect("should interrupt");
        assert_eq!(
            why,
            Interrupt::HpDropped {
                hp: 4.0,
                threshold: 8.0
            }
        );
        let release = r.release_commands().to_vec();
        assert_eq!(
            release,
            vec![
                Command::Key {
                    action: KeyAction::Up,
                    key: "key.forward".into(),
                    times: 1,
                    interval_s: 0.0
                },
                Command::Key {
                    action: KeyAction::Up,
                    key: "key.sprint".into(),
                    times: 1,
                    interval_s: 0.0
                },
            ]
        );
        assert_eq!(r.state(), &RunState::Interrupted(why.clone()));
        assert!(r.next().is_none(), "an aborted batch has no more steps");
    }

    #[test]
    fn lava_interrupts_with_a_named_hazard() {
        let mut r = BatchRunner::new(ReflexConfig::default());
        r.start(batch(), None, true).unwrap();
        let mut v = vitals(20.0);
        v.in_lava = true;
        assert_eq!(
            r.on_event(&ReflexEvent::Vitals(v)),
            Some(Interrupt::InHazard {
                kind: "lava".into()
            })
        );
    }

    #[test]
    fn expected_screen_is_not_an_interrupt_but_others_are() {
        let mut r = BatchRunner::new(ReflexConfig::default());
        r.start(
            vec![Command::ClickSlot {
                slot: 0,
                button: MouseButton::Left,
                shift: false,
            }],
            Some("inventory".into()),
            true,
        )
        .unwrap();
        assert_eq!(
            r.on_event(&ReflexEvent::ScreenOpened {
                name: "inventory".into()
            }),
            None,
            "the screen the batch opened is part of the plan"
        );
        assert_eq!(
            r.on_event(&ReflexEvent::ScreenOpened {
                name: "crafting".into()
            }),
            Some(Interrupt::UnexpectedScreen {
                got: Some("crafting".into())
            })
        );
    }

    #[test]
    fn soft_interrupts_respect_stop_on_interrupt_but_hard_never_relents() {
        let mut r = BatchRunner::new(ReflexConfig::default());
        r.start(batch(), None, false).unwrap();
        assert_eq!(
            r.on_event(&ReflexEvent::Chat(ChatLine {
                seq: 1,
                from: "a".into(),
                text: "hi".into()
            })),
            None,
            "soft interrupt on a batch that tolerates them"
        );
        assert!(r.is_running(), "the batch kept going");
        assert_eq!(
            r.on_event(&ReflexEvent::HostileNear { id: 9, dist: 2.0 }),
            Some(Interrupt::HostileClose { id: 9, dist: 2.0 }),
            "hard reflexes stop even a tolerant batch"
        );
    }

    #[test]
    fn user_input_always_takes_over() {
        let mut r = BatchRunner::new(ReflexConfig::default());
        r.start(batch(), None, false).unwrap();
        assert_eq!(
            r.on_event(&ReflexEvent::UserInput),
            Some(Interrupt::UserTookOver)
        );
    }

    #[test]
    fn cannot_start_two_batches() {
        let mut r = BatchRunner::new(ReflexConfig::default());
        r.start(batch(), None, true).unwrap();
        assert!(r.start(batch(), None, true).is_err());
    }
}
