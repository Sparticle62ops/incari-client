//! The client's text in the language the player picked in the game's options (ADR 0079), as the
//! Java client's `incari.framework.lang.Lang`. Every key is the English text itself, so text with
//! no translation reads as it's written. The game side (`glue.rs`) installs Horizon's language,
//! which reads Incari's `assets/incari/lang/<code>.json` with the game's own; until then, and in
//! tests, text stays English.
//!
//! Translate where text is shown, not where it's declared: the language can change at any time.
//! A name or message someone else wrote (a player, a server, a world) is never translated.
//!
//! Window's thread. [`tr`] doesn't allocate once a key has been looked up in the current language
//! (a thread-local cache, cleared when [`generation`] moves), so the HUD can call it every frame.
use std::cell::RefCell;
use std::collections::HashMap;
use std::fmt::{Display, Write};
use std::rc::Rc;
use std::sync::OnceLock;

/// The game's language: a key's translation (None when it has none), and a count that changes
/// whenever the language does.
struct Language {
    lookup: fn(&str) -> Option<String>,
    generation: fn() -> u64,
}

static LANGUAGE: OnceLock<Language> = OnceLock::new();

/// Text looked up in one language, kept on this thread.
struct Cache {
    generation: u64,
    texts: HashMap<Box<str>, Rc<str>>,
}

thread_local! {
    static CACHE: RefCell<Cache> = RefCell::new(Cache { generation: 0, texts: HashMap::new() });
}

/// Plugs in the language: `lookup(english)` is its translation or None, `generation()` a count
/// that grows whenever the language changes. Only the first call counts.
pub fn install(lookup: fn(&str) -> Option<String>, generation: fn() -> u64) {
    let _ = LANGUAGE.set(Language { lookup, generation });
}

/// Which language text is in now: a count that changes when it does. Text made from [`tr`] or
/// [`format`] and kept is stale once this moves.
pub fn generation() -> u64 {
    // 0 is English before anything is installed; the installed count is moved past it.
    LANGUAGE
        .get()
        .map_or(0, |l| (l.generation)().wrapping_add(1))
}

/// `english` in the player's language. Hot path: after the first look-up in a language it's a
/// hash and a reference count, no allocation.
pub fn tr(english: &str) -> Rc<str> {
    let generation = generation();
    CACHE.with(|c| {
        let Ok(mut c) = c.try_borrow_mut() else {
            return look_up(english);
        };
        if c.generation != generation {
            c.texts.clear();
            c.generation = generation;
        }
        if let Some(text) = c.texts.get(english) {
            return text.clone();
        }
        let text = look_up(english);
        c.texts.insert(english.into(), text.clone());
        text
    })
}

fn look_up(english: &str) -> Rc<str> {
    match LANGUAGE.get().and_then(|l| (l.lookup)(english)) {
        Some(text) if !text.is_empty() => text.into(),
        _ => english.into(),
    }
}

/// `english` in the player's language, with `args` put in its `%s` (or, for a language that
/// orders them differently, `%1$s`, `%2$s`...). `%%` is a percent sign. Arguments are put in as
/// they are: translate them first if they're Incari's text.
pub fn format(english: &str, args: &[&dyn Display]) -> String {
    let mut out = String::new();
    format_into(&mut out, english, args);
    out
}

/// [`format`] written over `out` (cleared first), for text kept and remade in place.
pub fn format_into(out: &mut String, english: &str, args: &[&dyn Display]) {
    out.clear();
    fill_into(out, &tr(english), args);
}

/// `template` with `args` put in, as [`format`] does it; not translated.
pub fn fill(template: &str, args: &[&dyn Display]) -> String {
    let mut out = String::new();
    fill_into(&mut out, template, args);
    out
}

/// Java's `Lang.fill`: `%s` takes the next argument, `%<n>$s` the n-th, `%%` is `%`; a missing
/// argument is nothing, anything else is written as it is.
fn fill_into(out: &mut String, template: &str, args: &[&dyn Display]) {
    let put = |out: &mut String, i: usize| {
        if let Some(arg) = args.get(i) {
            let _ = write!(out, "{arg}");
        }
    };
    let bytes = template.as_bytes();
    let mut next = 0;
    let mut start = 0; // of the text not yet written
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] != b'%' || i + 1 >= bytes.len() {
            i += 1;
            continue;
        }
        out.push_str(&template[start..i]);
        match bytes[i + 1] {
            b'%' => {
                out.push('%');
                i += 2;
            }
            b's' => {
                put(out, next);
                next += 1;
                i += 2;
            }
            b'1'..=b'9' => {
                let mut end = i + 1;
                let mut index = 0usize;
                while end < bytes.len() && bytes[end].is_ascii_digit() {
                    index = index
                        .saturating_mul(10)
                        .saturating_add((bytes[end] - b'0') as usize);
                    end += 1;
                }
                if end + 1 < bytes.len() && bytes[end] == b'$' && bytes[end + 1] == b's' {
                    put(out, index - 1);
                    i = end + 2;
                } else {
                    out.push('%');
                    i += 1;
                }
            }
            _ => {
                out.push('%');
                i += 1;
            }
        }
        start = i;
    }
    out.push_str(&template[start..]);
}

/// The text of Horizon's own Edit Profile screen (the fork's `title/profile_screen.rs`), which
/// looks it up in the game's language by its English: listed here so the lang files keep it
/// (`lang_keys.rs`, `LangFilesTest`).
pub const HORIZON_PROFILE_SCREEN: &[&str] = &[
    "Edit Profile",                                // lang
    "Username",                                    // lang
    "Skin",                                        // lang
    "Imported Skin",                               // lang
    "Arms: Slim",                                  // lang
    "Arms: Classic",                               // lang
    "Remove Cape",                                 // lang
    "Import Cape...",                              // lang
    "Import Skin...",                              // lang
    "Pictures are imported in the browser build.", // lang
    "Could not save the profile: %s",              // lang
];

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn text_with_no_language_stays_english() {
        assert_eq!(&*tr("Done"), "Done");
        assert_eq!(&*tr(""), "");
        assert_eq!(format("Saved %s files", &[&3]), "Saved 3 files");
    }

    #[test]
    fn looked_up_text_is_kept() {
        let a = tr("Kept text");
        let b = tr("Kept text");
        assert!(Rc::ptr_eq(&a, &b));
    }

    #[test]
    fn fills_as_java_does() {
        assert_eq!(fill("%s and %s", &[&"a", &"b"]), "a and b");
        assert_eq!(fill("%2$s then %1$s", &[&"a", &"b"]), "b then a");
        assert_eq!(fill("100%% of %s", &[&"it"]), "100% of it");
        assert_eq!(fill("%s %s", &[&1]), "1 ");
        assert_eq!(fill("50% off", &[]), "50% off");
        assert_eq!(fill("ends in %", &[]), "ends in %");
        assert_eq!(fill("%3x", &[&1]), "%3x");
        assert_eq!(fill("%9$s.", &[&1]), ".");
        assert_eq!(fill("é %s ü", &[&"ß"]), "é ß ü");
        assert_eq!(fill("%d", &[&1]), "%d");
    }

    #[test]
    fn formats_into_a_kept_string() {
        let mut out = String::from("old");
        format_into(&mut out, "%s blocks", &[&4]);
        assert_eq!(out, "4 blocks");
    }
}
