//! The dead-man's watchdog and the flight recorder. The watchdog releases
//! every held key and button when no bounded skill is running and no command
//! or heartbeat has arrived for the timeout, so a dead session never leaves
//! the character walking into a wall. The flight recorder keeps a ring
//! buffer of the last minute of compact ticks and dumps it to disk on a death
//! or panic for post-mortem debugging.

use crate::json::J;
use std::collections::VecDeque;

const TICKS_PER_SECOND: f64 = 20.0;

pub struct Watchdog {
    timeout_ticks: u64,
    last_beat: Option<u64>,
    skill_active: bool,
    fired: bool,
}

impl Watchdog {
    pub fn new(timeout_s: f64) -> Watchdog {
        Watchdog {
            timeout_ticks: (timeout_s * TICKS_PER_SECOND).round() as u64,
            last_beat: None,
            skill_active: false,
            fired: false,
        }
    }

    /// Any client command or heartbeat counts as alive.
    pub fn beat(&mut self, tick: u64) {
        self.last_beat = Some(tick);
        self.fired = false;
    }

    pub fn skill_begin(&mut self, tick: u64) {
        self.skill_active = true;
        self.beat(tick);
    }

    pub fn skill_end(&mut self, tick: u64) {
        self.skill_active = false;
        self.beat(tick);
    }

    /// True once: release every held key and button now. Stays latched until
    /// the next beat re-arms it, so a dead session cannot re-fire in a loop.
    pub fn check(&mut self, tick: u64) -> bool {
        if self.skill_active {
            return false;
        }
        if self.fired {
            return false;
        }
        match self.last_beat {
            Some(t) if tick.saturating_sub(t) >= self.timeout_ticks => {
                self.fired = true;
                true
            }
            _ => false,
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct RecEntry {
    pub tick: u64,
    pub kind: String,
    pub text: String,
}

/// Ring buffer of compact tick entries; ~60 s at 20 Hz by default.
pub struct FlightRecorder {
    entries: VecDeque<RecEntry>,
    cap: usize,
}

impl FlightRecorder {
    pub fn new(cap: usize) -> FlightRecorder {
        FlightRecorder {
            entries: VecDeque::new(),
            cap,
        }
    }

    pub fn push(&mut self, tick: u64, kind: &str, text: &str) {
        if self.entries.len() == self.cap {
            self.entries.pop_front();
        }
        self.entries.push_back(RecEntry {
            tick,
            kind: kind.to_string(),
            text: text.to_string(),
        });
    }

    pub fn len(&self) -> usize {
        self.entries.len()
    }

    pub fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }

    /// Dump everything and clear the ring: the JSON goes to disk next to the
    /// mission ledger.
    pub fn dump(&mut self, reason: &str) -> J {
        let entries: Vec<J> = self
            .entries
            .drain(..)
            .map(|e| {
                J::obj(vec![
                    ("tick", J::n(e.tick as f64)),
                    ("kind", J::s(e.kind)),
                    ("text", J::s(e.text)),
                ])
            })
            .collect();
        J::obj(vec![("reason", J::s(reason)), ("entries", J::Arr(entries))])
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn watchdog_fires_only_after_quiet_outside_a_skill() {
        let mut w = Watchdog::new(5.0); // 100 ticks
        w.beat(0);
        assert!(!w.check(50));
        assert!(w.check(100), "no beat for 5s with no skill running");
        // One fire, then silence until the next beat.
        assert!(!w.check(200));
        w.beat(300);
        assert!(!w.check(350));
        // While a bounded skill runs, its own timeout governs: no watchdog.
        w.skill_begin(400);
        assert!(!w.check(600));
        w.skill_end(700);
        assert!(!w.check(750));
        assert!(w.check(801));
    }

    #[test]
    fn recorder_is_a_ring_and_dumps_everything() {
        let mut r = FlightRecorder::new(3);
        for t in 0..5 {
            r.push(t, "tick", "pos moved");
        }
        assert_eq!(r.len(), 3, "ring keeps only the last 3");
        let dump = r.dump("death");
        assert_eq!(r.len(), 0, "dump drains the ring");
        let text = dump.to_json();
        assert!(text.contains("\"reason\":\"death\""));
        assert!(text.contains("\"tick\":4"), "keeps the newest entries");
        assert!(
            !text.contains("\"tick\":1"),
            "oldest entries fell out of the ring"
        );
    }
}
