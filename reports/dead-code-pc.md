# Dead-Code-Bericht PC-Seite

Stand: 2026-12-15, Branch `feat/chat-live-review-polish`.
Geprueft: `PC Agent Rust/src/**` (inkl. Mini-Agent), `Cargo.toml`, `Desktop App/**`,
`installer/**`, `scripts/**`, `docs/**`, Web-UI (`app.js`, `app.css`, `page.html`).
Android wurde nicht angefasst.

## Entfernt

| Datei | Was | Referenzen |
| --- | --- | --- |
| `PC Agent Rust/src/pairing.rs` | `default_adapter()` samt Doc-Kommentar (ungenutzter `Get-NetAdapter`-Pfad; `network_adapters()` bleibt die einzige Adapterquelle) | 0 (nur `#[allow(dead_code)]`-Definition) |
| `PC Agent Rust/src/app.js` | `stopSlow()` (nie aufgerufen; `slowTimer` wird nur von `startSlow()` gesetzt) | 0 |
| `PC Agent Rust/src/app.js` | Konstante `DEVICE_PING_MS` | 0 (nur Definition) |
| `PC Agent Rust/src/app.css` | Regeln `.pluginRow` und `.pluginRow:first-child` (Klasse kommt in HTML/JS nicht vor) | 0 |
| `PC Agent Rust/Cargo.toml` + `Cargo.lock` | direkte Dependency `hmac = "0.12"` (weder in `src/**` noch in `tests/**` verwendet; `pbkdf2` bringt sie transitiv weiter mit) | 0 Imports |

Zusaetzlich markiert statt entfernt:

| Datei | Was | Grund |
| --- | --- | --- |
| `PC Agent Rust/src/auth.rs` | `check_basic()` von `#[allow(dead_code)]` auf `#[cfg(test)]` umgestellt | wird nur von Unit-Tests genutzt; produktiv bleibt `check_basic_role()` |

Verhalten unveraendert: keine Route, kein JSON-Feld, keine Rolle, keine Auth-Pruefung
angefasst. `cargo check --all-targets` war vor der Aenderung warnungsfrei; ausser den
drei `#[allow(dead_code)]`-Stellen gab es keine vom Compiler unterdrueckten Kandidaten.
Alle uebrigen `fn` mit nur einer Fundstelle sind `#[test]`-Funktionen.

## Bewusst behalten (Kandidaten, nicht entfernt)

- `PC Agent Rust/src/jsplugins.rs` `JsRun.host` (`#[allow(dead_code)]`): haelt bewusst das
  `Arc<HostCtx>` am Leben, dessen Pointer die Host-Bruecke im Plugin-Thread nutzt
  (Kommentar bei `JsRun.host` und Zeile ~1675). Kein toter Code.
- `PC Agent Rust/src/steam.rs` `_args` / `steam_launch_with_millennium`: laut Review
  Attrappen, aber Prelude/Katalog/Doku haengen daran; Aenderung waere Verhaltens-/API-
  Wechsel, nicht Dead-Code-Bereinigung.
- `PC Agent Rust/src/bin/game-optimizer.rs`: laut AGENTS.md Referenz/Notfall, wird
  weiter als Binary gebaut. Ein Cargo-Ausschluss waere eine Build-Entscheidung.
- `PC Agent Rust/src/plugins.rs`: altes EXE-Plugin-System, wird von Routen als Fallback
  genutzt (nicht tot).
- `Desktop App/AgentController.cs`: zwei `HttpClient`-Instanzen werden nicht disposed
  (Klasse nicht `IDisposable`, App-Lebensdauer). Reine Kosmetik, nicht angefasst.
- `scripts/legacy/**` (u. a. `tray.ps1`, `agent-manager.ps1`, `start-agent*.bat`,
  `start-tray.bat`): bewusst als Notfallweg dokumentiert.
- `scripts/open-web-ui.ps1`: nur in `docs/projektstruktur.md` referenziert; kein
  offensichtlich toter Code, Doku-/Komfortskript bleibt liegen.
- `docs/**`: keine Doku geloescht. Historische Release-Notizen, ADRs und
  `docs/architecture/webui-konzept.{md,html}` bleiben als Historie/Planung erhalten;
  `docs/steam-download-fortschritt-befund.md` und `docs/STATUS.md` sind historische
  Staende, keine Code-Duplikate.
- `Desktop App/**`, `installer/**`: keine unreferenzierten Methoden/Dateien gefunden
  (C#-Scan: nur `Program.Main` ohne Aufrufer, Einstiegspunkt). Keine Aenderung, daher
  kein Desktop-Build noetig.

## Testergebnis

- `cd "PC Agent Rust"; cargo test`: gruen, 195 Tests bestanden (173 pc-agent, 7
  pc-mini-agent, 4 game-optimizer, 11 Integrationstests `tests/http_endpoints.rs`),
  0 fehlgeschlagen.
- `cargo build --release`: gruen.
- `node --check "PC Agent Rust/src/app.js"`: gruen.
- Desktop unveraendert, Build nicht erneut ausgefuehrt.
