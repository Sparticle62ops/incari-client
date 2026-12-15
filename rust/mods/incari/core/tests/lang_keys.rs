//! Every key of Incari's text in the Rust build (ADR 0079), for checking against the lang files:
//! `cargo test -p incari-core --test lang_keys -- --ignored --nocapture` prints them, one a line.
//! The keys are the declarations' names, descriptions and labels (`incari_core::modules`), and in
//! the sources under `rust/` the first string literal of each `tr(` and `lang::format(` /
//! `lang::format_into(` call, and every string literal on a line ending with `// lang`.
use std::collections::BTreeSet;
use std::path::Path;

/// The declarations' text, as the module menu and the HUD editor show it.
fn declared(keys: &mut BTreeSet<String>) {
    use incari_core::framework::module::CATEGORIES;
    use incari_core::framework::setting::{Kind, Setting};
    let setting = |s: &Setting, keys: &mut BTreeSet<String>| {
        keys.insert(s.name.into());
        keys.insert(s.description.into());
        match &s.kind {
            Kind::Choice { choices, .. } => keys.extend(choices.iter().map(|c| c.1.to_owned())),
            Kind::Action { label } => {
                keys.insert((*label).into());
            }
            Kind::Bool { .. } => keys.extend(["On".to_owned(), "Off".to_owned()]),
            _ => {}
        }
    };
    for c in CATEGORIES {
        keys.insert(c.english().into());
    }
    for m in incari_core::modules::all() {
        keys.insert(m.name.into());
        keys.insert(m.description.into());
        for s in &m.settings.all {
            setting(s, keys);
        }
        for e in &m.hud {
            keys.insert(e.name.into());
            for s in &e.settings.all {
                setting(s, keys);
            }
        }
        for b in &m.menu_buttons {
            keys.insert(b.label.into());
        }
    }
    // The cosmetics' names, translated where the Wardrobe shows them.
    for c in incari_core::cosmetics::catalog::all() {
        keys.insert(c.name.into());
    }
}

/// The string literal at the start of `text` (after spaces), unescaped.
fn literal(text: &str) -> Option<String> {
    let mut chars = text.trim_start().strip_prefix('"')?.chars().peekable();
    let mut out = String::new();
    while let Some(c) = chars.next() {
        match c {
            '"' => return Some(out),
            '\\' => match chars.next()? {
                'n' => out.push('\n'),
                't' => out.push('\t'),
                // A continued line: its leading spaces aren't part of the text.
                '\n' => while chars.next_if(|c| c.is_whitespace()).is_some() {},
                c => out.push(c),
            },
            c => out.push(c),
        }
    }
    None
}

/// Every string literal in `line`.
fn literals(line: &str) -> Vec<String> {
    let mut found = Vec::new();
    let mut rest = line;
    while let Some(at) = rest.find('"') {
        let Some(text) = literal(&rest[at..]) else {
            break;
        };
        // Past the closing quote: the literal's length in the source is at least its text's.
        let mut end = at + 1;
        let bytes = rest.as_bytes();
        while end < bytes.len() && bytes[end] != b'"' {
            end += if bytes[end] == b'\\' { 2 } else { 1 };
        }
        found.push(text);
        rest = &rest[(end + 1).min(rest.len())..];
    }
    found
}

fn scan(source: &str, keys: &mut BTreeSet<String>) {
    for call in ["tr(", "lang::format(", "lang::format_into("] {
        let mut from = 0;
        while let Some(at) = source[from..].find(call) {
            let start = from + at;
            from = start + call.len();
            // `tr(` on its own: not the end of a longer name (`str(`, `name_tr(`).
            let before = source[..start].chars().next_back();
            if before.is_some_and(|c| c.is_alphanumeric() || c == '_') {
                continue;
            }
            let args = &source[from..];
            // format_into's text comes after the String it writes over.
            let args = if call == "lang::format_into(" {
                args.split_once(',').map_or("", |(_, r)| r)
            } else {
                args
            };
            if let Some(key) = literal(args) {
                keys.insert(key);
            }
        }
    }
    for line in source.lines() {
        if line.trim_end().ends_with("// lang") {
            keys.extend(literals(line.split("// lang").next().unwrap_or("")));
        }
    }
}

fn walk(dir: &Path, keys: &mut BTreeSet<String>) {
    let Ok(entries) = std::fs::read_dir(dir) else {
        return;
    };
    for entry in entries.flatten() {
        let path = entry.path();
        if path.is_dir() {
            // Not the build's output, nor tests (this file's own examples).
            if path
                .file_name()
                .is_some_and(|n| n != "target" && n != "tests")
            {
                walk(&path, keys);
            }
        } else if path.extension().is_some_and(|e| e == "rs")
            && let Ok(source) = std::fs::read_to_string(&path)
        {
            scan(&source, keys);
        }
    }
}

fn all_keys() -> BTreeSet<String> {
    let mut keys = BTreeSet::new();
    declared(&mut keys);
    let rust = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../..");
    walk(&rust.join("mods"), &mut keys);
    keys.remove("");
    keys
}

#[test]
#[ignore = "prints the keys: run with --ignored --nocapture"]
fn prints_every_key() {
    for key in all_keys() {
        println!("{}", key.replace('\n', "\\n"));
    }
}

#[test]
fn finds_the_keys_the_client_shows() {
    let keys = all_keys();
    for key in [
        "Toggle key",
        "Turns %s on and off.",
        "HUD",
        "Search modules",
        "Snap",
        "Never",
    ] {
        assert!(keys.contains(key), "{key}");
    }
    let mut found = BTreeSet::new();
    scan(
        "let a = tr(\"One\"); name_tr(x); lang::format(\n  \"Saved %s\", &[&n]);\n\
         lang::format_into(&mut out, \"Into %s\", &[]);\nconst A: &str = \"Two \\\"q\\\"\"; // lang\n",
        &mut found,
    );
    assert_eq!(
        found.into_iter().collect::<Vec<_>>(),
        ["Into %s", "One", "Saved %s", "Two \"q\""]
    );
}

/// Every key the Rust build shows is in every lang file of Incari's pack (`LangFilesTest` checks
/// the Java client's, and that no file keeps a key neither build has).
#[test]
fn every_language_has_every_key() {
    let dir = Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("../../../../client/src/main/resources/incari-pack/assets/incari/lang");
    let Ok(entries) = std::fs::read_dir(&dir) else {
        return;
    };
    let keys = all_keys();
    let mut missing = Vec::new();
    for entry in entries.flatten() {
        let path = entry.path();
        if path.extension().is_none_or(|e| e != "json") {
            continue;
        }
        let text = std::fs::read_to_string(&path).unwrap();
        let lang: serde_json::Map<String, serde_json::Value> = serde_json::from_str(&text).unwrap();
        let name = path.file_name().unwrap().to_string_lossy().into_owned();
        missing.extend(
            keys.iter()
                .filter(|k| !lang.contains_key(*k))
                .map(|k| format!("{name} lacks: {k}")),
        );
    }
    missing.sort();
    assert!(missing.is_empty(), "{}", missing.join("\n"));
}
