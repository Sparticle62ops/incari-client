# ADR 0079: Incari in the player's language

- Status: proposed
- Date: 2026-12-06
- Builds on: ADR 0046 (module framework), ADR 0047 (UI kit), ADR 0069 (the Rust build is the same client)

## Context

The game follows the language picked in Options, but Incari's own text (its menus, the module
menu, settings, HUD lines, messages) was English only. Players asked for it in their language.

## Decision

| What | How | Where |
| --- | --- | --- |
| Which language | The game's: the one picked in Options. Changing it there changes Incari's at once, with no restart | the game's `Language` (Horizon's `lang`) |
| Keys | The English text itself (`Lang.tr("Module menu")`). Text with no translation shows the English, so nothing is ever blank or a raw key, and the code reads as it shows | `incari.framework.lang.Lang`, `incari_core::lang` |
| Arguments | One template a sentence, `%s` or, where a language reorders them, `%1$s`, `%2$s`; `%%` is a percent sign. Never translated pieces glued together | `Lang.format`, Rust `lang::format`; `NetText` in `net`, which can't see `Lang` |
| Files | `assets/incari/lang/<code>.json` in Incari's pack, which is always on. The game's language reads them with its own files, so packs could override them. Regional variants are served from their language's file in `files.txt` (`es_mx` = `es_es`) | `client/.../incari-pack` |
| Languages | German, Spanish, French, Italian, Dutch, Polish, Brazilian Portuguese, Russian, Ukrainian, Turkish, Simplified and Traditional Chinese, Japanese, Korean; regional variants read these. Any other language shows English | `assets/incari/lang/` |
| Rust build | The same files: the build copies the pack over Horizon's resources, whose language reads every namespace | `Horizon.incariPack` |
| Letters | Red Hat Display, then `fallback.ttf` (Inter: Cyrillic, Greek, accented Latin), then the game's fonts (Unifont: CJK and the rest), so each script draws with nothing to switch. Lines with no spaces (Chinese, Japanese) break between characters; a long label is cut beside its count, whole in a tooltip | `font/default.json`, ADR 0048 |
| When text is translated | Where it's shown, never where it's declared: modules, settings, choices, categories and HUD elements stay English in code and their getters translate | `Module.name()`, `Setting.name()`... |
| What isn't | Anything someone else wrote (players' names and chat, server text, world, file and waypoint names) and the brands | |
| Kept honest | A test lists every key (the modules' declarations read through `Lang`, and every `Lang.tr`, `Lang.format`, `NetText.format`, Rust `tr`, `lang::format` or `// lang` line; Rust's declarations in `lang_keys.rs`) and fails on a missing, extra, or argument-changed key in any language. It writes the list to `client/build/lang/keys.json`, the start of a new language | `LangFilesTest` |

The first translations are machine-made. A player who speaks the language should check them; a fix
is an edit to that language's JSON.

## Rejected

- **Keys like `incari.menu.modules`.** Every string would need a name and an English file, and a
  missed one would show the key. With the English as the key, a missed one shows English.
- **Translating when modules are declared.** The language can change after start-up, and features
  would each have to know about it.
- **Fetching Mojang's language files for Incari's text.** They don't have it.
