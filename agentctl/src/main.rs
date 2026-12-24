//! `agentctl`: the desktop socket server. One client at a time on
//! 127.0.0.1, one JSON command line in, one JSON reply line out.
//!
//! Token auth is OFF by default (a local-socket trust boundary Danil
//! chose); pass `--token auto` or `--token SECRET` to require an auth
//! line. The agent-control kill switch is ON unless `--switch-off`.

use agentctl::server::Session;
use std::io::{BufRead, BufWriter, Write};
use std::net::TcpListener;

fn main() {
    let mut port: u16 = 7021;
    let mut token: Option<String> = None;
    let mut switch_on = true;
    let mut args = std::env::args().skip(1);
    while let Some(a) = args.next() {
        match a.as_str() {
            "--port" => {
                if let Some(v) = args.next().and_then(|v| v.parse().ok()) {
                    port = v;
                }
            }
            "--token" => match args.next().as_deref() {
                Some("auto") => {
                    let t = Session::random_token();
                    eprintln!("generated token: {t}");
                    token = Some(t);
                }
                Some(secret) => token = Some(secret.to_string()),
                None => usage(),
            },
            "--switch-off" => switch_on = false,
            other => {
                eprintln!("unknown flag: {other}");
                usage();
            }
        }
    }

    let listener = match TcpListener::bind(("127.0.0.1", port)) {
        Ok(l) => l,
        Err(e) => {
            eprintln!("cannot bind 127.0.0.1:{port}: {e}");
            std::process::exit(1);
        }
    };
    eprintln!(
        "agentctl-serve on 127.0.0.1:{port} (token auth {}, agent control {})",
        if token.is_some() { "ON" } else { "OFF" },
        if switch_on { "on" } else { "off" }
    );

    for stream in listener.incoming() {
        let Ok(stream) = stream else { continue };
        let mut reader = std::io::BufReader::new(stream);
        let mut out = BufWriter::new(reader.get_ref().try_clone().expect("socket clone"));
        // The socket is the desktop bridge; it always carries a session,
        // whose own logic is identical whichever auth mode the host picked.
        let mut session = match token.clone() {
            Some(t) => Session::new(t),
            None => Session::open("local-only"),
        };
        let mut line = String::new();
        while matches!(reader.read_line(&mut line), Ok(n) if n > 0) {
            let reply = session.line(line.trim_end(), switch_on);
            if writeln!(out, "{reply}").is_err() {
                break;
            }
            let _ = out.flush();
            line.clear();
        }
        eprintln!("client disconnected");
    }
}

fn usage() -> ! {
    eprintln!("usage: agentctl-serve [--port 7021] [--token auto|SECRET] [--switch-off]");
    std::process::exit(2);
}
