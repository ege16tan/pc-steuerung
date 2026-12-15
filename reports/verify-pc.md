# PC-Verifikation 15.12.2026

Gepruft: Commit `9c0f54d` (Rust-Agent, Mini-Agent, Desktop, Web-UI, Installer, ROADMAP) gegen `reports/code-review-2026-12-15.md` und `reports/improvements-applied.md`.

## Ergebnis je Punkt

- **auth.rs:** LAN-Open nur noch Loopback; Nicht-lokal ohne Zugangsdaten erhalt 401, `/setup*` und `/pairing-info|qr.svg` bleiben ohne Auth. PBKDF2 lauft in `spawn_blocking`, keine `.lock().expect` mehr in Auth/Sensoren. Tests gruen.
- **steam.rs:** App-ID (1-10 Ziffern) und Prioritaet (high/normal/low) validiert, kein `cmd /c`; Argumente gehen als einzelne Argv-Eintraege an `steam.exe`. **Fehler behoben:** `launch_game` wartete per `commands::run` auf das Ende von `steam.exe`; ohne laufenden Steam-Client wird dieser Prozess selbst zum Client und blockiert den Aufrufer. Start nutzt jetzt `Command::spawn` mit `CREATE_NO_WINDOW` und gibt sofort zurueck.
- **jsplugins.rs:** `uninstall` stoppt und raeumt `runs/output/status/events` auf; `dataSet` verlangt `data` (`setStatus` weiter frei, dokumentiert); Start-Reservierung atomar; Boa-Limit begrenzt Iterationen je Frame (Endlosschleife bricht ab); `bundle_of` ohne `data.json`; HTTPS inkl. Redirect (`--proto-redir =https`) und Pflicht-SHA256; eindeutiger Temp-Name. **Fehler behoben:** (1) `plugin_dir` bevorzugte jeden Datenordner; ein von `settings.json`/`data.json` eines EXE-Ordner-Plugins erzeugter Ordner ohne `plugin.json` verdeckte danach das EXE-Plugin. `plugin_dir` prueft jetzt auf `plugin.json`. (2) `DoneOnDrop` setzte nur `done`; nach Ladefehler oder spaetem Thread-Ende blieb der Lauf fuer immer in `runs`. Er entfernt jetzt den eigenen Lauf. (3) Temp-Datei wird auch bei Lesefehlern geloescht.
- **Katalog/SHA256:** Alle vier Eintraege in `plugins.json` haben SHA256, alle vier stimmen mit den Paketdateien ueberein; Katalogpakete nutzen keine unberechtigten Host-Funktionen. `plugin-catalog/README.md` dokumentiert Pflicht-Hash, HTTPS, neue Rechte; `scripts/new-plugin.ps1` schreibt den Hash und hat `-UpdateHash` fuer die Pflege.
- **routes.rs:** `/abort` setzt `pending` nur bei Code 0, sonst 500 mit `detail`. Web-UI (`api()` wirft, `runAction` zeigt Banner) und Android (`LiveStatusService`: `notificationAbortFailed()` + Countdown bleibt; `MainActivity`: HTTP-Meldung) vertragen das. Keine Frontend-Aenderung noetig. Plugin-Update-Pruefung und Installation laufen in `spawn_blocking`, Routine-Rollback setzt In-Memory-Stand zurueck (Restrisiko: parallele Mutationen zwischen Snapshot und Schreibfehler, praxisfern).
- **plugins.rs (EXE):** `starting`-Reservierung unter derselben Sperre, Freigabe per Guard bei Fehlern.
- **mini-agent.rs:** JSON ueber `serde_json`, Header-Limits 64 Zeilen / 16 KiB; Pfadabgleich bewusst offen.
- **AgentController.cs:** `Uri.TryCreate`-Fallback auf `127.0.0.1`, nur reine http-Basis; `MatchesPath(null) == false`.
- **ROADMAP.md:** Werte stimmen: Cargo 0.17.0, Desktop/Installer-Default/Android 0.20.0, versionCode 31.
- **Installer/Web-UI:** Keine Aenderungen im Commit; Web-UI-Abort passt.

## Testergebnis

- `cd "PC Agent Rust"; cargo test` -> 173 + 7 + 11 Tests gruen (inkl. 2 neuer Tests).
- `cargo build --release` -> erfolgreich.
- `node --check "PC Agent Rust/src/app.js"` -> OK.
- `powershell -ExecutionPolicy Bypass -File "Desktop App\build.ps1"` -> `dist\PC Steuerung.exe` gebaut.
- `new-plugin.ps1` in Temp-Kopie getestet: Hash beim Anlegen korrekt, `-UpdateHash` aktualisiert, fehlendes Paket wird abgelehnt.

## Geaenderte Dateien

- `PC Agent Rust/src/jsplugins.rs`
- `PC Agent Rust/src/steam.rs`
- `plugin-catalog/README.md`
- `scripts/new-plugin.ps1` (fuer SHA256-Pflicht noetig; liegt ausserhalb der urspruenglich genannten Pfadliste)
- `reports/verify-pc.md`

## Restrisiken

- Boa-Limit zaehlt je Aufruf-Frame; verschachtelte Aufrufe koennen das Vielfache ausfuehren. Native Host-Aufrufe bleiben unbegrenzt.
- `plugin_update` ersetzt den Plugin-Ordner nicht atomar und stoppt kein laufendes Plugin (vorbestehend).
- EXE-Ordner-Plugins sind ueber `DELETE /plugins/{id}` weiter nicht entfernbar (nur Datenordner-Installationen); `available` ist fuer sie jetzt wahr.
- `steam.exe -applaunch` wird nicht mehr auf Exit-Code geprueft; nur Spawn-Fehler werden gemeldet.
- `scripts/new-plugin.ps1 -UpdateHash` muss nach jeder Paketaenderung laufen, sonst lehnt der Agent die Installation ab (gewollt).
