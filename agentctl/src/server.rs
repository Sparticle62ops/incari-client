//! The line protocol: one JSON command line in, one JSON reply line out,
//! after a token auth line. The same shape Horizon's control socket uses: a
//! 128-bit hex token from the OS's random generator, a constant-time
//! compare, and refusal while the agent-control switch is off.

use crate::json::J;
use crate::schema::Command;
use std::io::Read;

pub const AGENT_CONTROL_OFF: &str = "agent control is off";

pub struct Session {
    token: String,
    authed: bool,
    seq: u64,
}

impl Session {
    pub fn new(token: impl Into<String>) -> Session {
        Session {
            token: token.into(),
            authed: false,
            seq: 0,
        }
    }

    /// 128 random bits as 32 hex digits, Horizon's pattern. Reads
    /// `/dev/urandom`; on the desktop and browser runtimes that is the
    /// platform's own source.
    pub fn random_token() -> String {
        let mut bytes = [0u8; 16];
        if let Ok(mut f) = std::fs::File::open("/dev/urandom") {
            let _ = f.read_exact(&mut bytes);
        }
        bytes.iter().map(|b| format!("{b:02x}")).collect()
    }

    /// Handles one incoming line and answers one outgoing line. Everything
    /// is refused while `agent_control_on` is false, auth included.
    pub fn line(&mut self, line: &str, agent_control_on: bool) -> String {
        if !agent_control_on {
            return refusal();
        }
        if !self.authed {
            return match line.strip_prefix("auth ") {
                Some(t) if same_token(t, &self.token) => {
                    self.authed = true;
                    J::obj(vec![("ok", J::b(true)), ("authed", J::b(true))]).to_json()
                }
                _ => err("bad or missing auth token"),
            };
        }
        match Command::from_json(line) {
            Ok(_) => {
                self.seq += 1;
                J::obj(vec![("ok", J::b(true)), ("seq", J::n(self.seq as f64))]).to_json()
            }
            Err(e) => err(&e),
        }
    }
}

fn refusal() -> String {
    err(AGENT_CONTROL_OFF)
}

fn err(msg: &str) -> String {
    J::obj(vec![("ok", J::b(false)), ("error", J::s(msg))]).to_json()
}

/// Constant-time compare: XOR-fold every byte, so the answer never leaks how
/// many characters matched.
fn same_token(a: &str, b: &str) -> bool {
    if a.len() != b.len() {
        return false;
    }
    let (a, b) = (a.as_bytes(), b.as_bytes());
    let mut diff = 0u8;
    for i in 0..a.len() {
        diff |= a[i] ^ b[i];
    }
    diff == 0
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn nothing_answers_while_the_switch_is_off() {
        let mut s = Session::new("abcd");
        let r = s.line("auth abcd", false);
        assert!(r.contains(AGENT_CONTROL_OFF), "got {r}");
        // Even after the switch turns on, the auth had not happened: a
        // plain command is still refused until a fresh auth line arrives.
        let r = s.line("status", true);
        assert!(r.contains("bad or missing auth token"), "got {r}");
    }

    #[test]
    fn wrong_tokens_are_refused_right_tokens_accepted() {
        let mut s = Session::new("0123456789abcdef");
        assert!(s.line("auth 0123456789abcdee", true).contains("error"));
        assert!(
            s.line("auth 0123456789abcdef", true)
                .contains("\"authed\":true")
        );
    }

    #[test]
    fn commands_answer_ok_after_auth() {
        let mut s = Session::new("t0k3n");
        s.line("auth t0k3n", true);
        let r = s.line(r#"{"cmd":"status"}"#, true);
        assert!(r.contains("\"ok\":true"), "got {r}");
        assert!(r.contains("\"seq\":1"), "got {r}");
        let r = s.line("not json", true);
        assert!(r.contains("\"ok\":false"), "got {r}");
    }

    #[test]
    fn tokens_are_constant_length_hex() {
        let t = Session::random_token();
        assert_eq!(t.len(), 32);
        assert!(t.chars().all(|c| c.is_ascii_hexdigit()));
    }
}
