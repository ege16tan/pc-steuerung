# Umgesetzte Verbesserungen – 15.12.2026

Basis: Review `reports/code-review-2026-12-15.md`, Branch `feat/chat-live-review-polish`.
Keine neuen Abhaengigkeiten, kein Commit/Push, kein ADB.

## Umgesetzt

| # | Datei | Aenderung | Warum | Test |
|---|-------|-----------|-------|------|
| 1 | `PC Agent Rust/src/auth.rs` | Open-Modus endet jetzt mit `401` (`missing_login`), wenn ein nicht-lokaler Client ohne `credentials.json`, `token.json` und `PC_AGENT_TOKEN` zugreift. Loopback bleibt ohne Login `admin`. | LAN darf vor der Ersteinrichtung nicht schreiben; `/setup-status`, `/pairing-info`, `/pairing-qr.svg` bleiben ohne Auth. | `auth::tests::lan_ohne_zugangsdaten_bekommt_401`, `loopback_bleibt_ohne_login_admin` |
| 2 | `PC Agent Rust/src/steam.rs` | `validate_app_id` (nur Ziffern, 1–10 Stellen) und `validate_priority` (`high|normal|low`); `steam_launch_game`/`steam_launch_with_millennium` starten direkt `steam.exe -applaunch <id> [args]` per `Command` ohne `cmd.exe`/Shell. `args` werden als einzelne Argumente angehaengt (max. 512 Zeichen, keine Steuerzeichen). Download-Steuerung validiert `app_id` ebenfalls. | Command-Injection ueber `cmd /c` schliessen; `_args` war eine Attrappe. | `app_id_nur_ziffern_1_bis_10`, `priority_nur_high_normal_low`, `start_ohne_shell_und_mit_validierter_id` |
| 3 | `PC Agent Rust/src/jsplugins.rs` | `uninstall(&Arc<App>)` stoppt ein laufendes Plugin zuerst; meldet `stop` „beendet sich nicht“, wird nicht geloescht. Entfernt `output`, `status`, `events`, `runs`. | Laufende Plugins behielten sonst Host-Rechte und blockierten Neuinstallation. | `uninstall_stoppt_laufendes_plugin_und_raeumt_auf` |
| 4 | `PC Agent Rust/src/jsplugins.rs` | `"data" | "dataSet" => Some("data")`. `setStatus` bleibt bewusst ohne Freigabe (kommentiert: nur Anzeigetext, eingebaute Plugins nutzen es ohne `status`-Recht). | Fehlende Rechtepruefung fuer `dataSet`. | `data_set_braucht_freigabe_data` |
| 5 | `PC Agent Rust/src/auth.rs`, `sensors.rs` | PBKDF2 fuer Basic- und Token-Pruefung laeuft in `tokio::task::spawn_blocking`; `.lock().expect(...)` durch `unwrap_or_else(|e| e.into_inner())` ersetzt (Auth-Limiter, Sensor-Cache). | Async-Worker nicht durch 200k Runden blockieren; Projektregel bei Mutex-Poisoning. | `cargo test` (alle Auth-Tests gruen) |
| 6 | `Android App/.../ProfileStore.kt`, `ProfileStoreTest.kt` (neu) | `decode()` in `runCatching { ... }.getOrDefault(emptyList())`; `internal` fuer Tests. | Korrupter Store stuerzt App/Dienst/BootReceiver nicht mehr ab. | `ProfileStoreTest`: kaputtes JSON, falsche Struktur, gueltige Profile |
| 7 | `PC Agent Rust/src/routes.rs` | `/abort` loescht `pending_at`/`pending_seconds` nur bei `code == 0`; bei Fehler `500` mit `detail`, `ok` entfaellt auf dem Fehlerpfad. | Fehlgeschlagener Abbruch zeigte faelschlich „kein Herunterfahren geplant“. | `shutdown_und_abort_setzen_pending` (Simulation) |
| 8 | `PC Agent Rust/src/jsplugins.rs` | `bundle_of` schliesst `data.json` aus. Downloads nur `https://` (curl zusaetzlich `--proto =https`), SHA-256 im Katalog/`install_from_url` Pflicht; eindeutiger Temp-Dateiname (PID+Zeit+Zaehler). | Laufzeitdaten im Paket, ungepruefte HTTP-Pakete, kollidierende Temp-Dateien. | `paket_download_nur_https_mit_pflicht_hash`, `einstellungen_stehen_nicht_im_paket` (angepasst: lokaler HTTP-Test durch Validierungs- + `install_bundle`-Test ersetzt) |
| 9 | `PC Agent Rust/src/jsplugins.rs`, `plugins.rs` | Start reserviert den Lauf unter derselben Sperre wie die Pruefung; Thread-/Spawn-Fehler nimmt die Reservierung zurueck. JS: `DoneOnDrop` setzt `done` auch bei Panik; `stop` entfernt einen haengenden Lauf nicht mehr aus `runs`. EXE: `starting`-Set als Reservierung. | Parallele Start-Requests erzeugten doppelte Threads/Prozesse; haengende Plugins waren mehrfach startbar. | `uninstall_stoppt_laufendes_plugin_und_raeumt_auf`, `cargo test` |
| 10 | `Desktop App/AgentController.cs`, `ROADMAP.md`, `PC Agent Rust/src/routes.rs` | `BuildServiceBase`: `Uri.TryCreate` + Pruefung auf reine `http`-Basis, sonst Fallback `127.0.0.1`; `MatchesPath(null)` liefert `false`. `/setup` trimmt das Passwort jetzt wie Login-QR/Android. ROADMAP-Versionsstand auf 0.20.0/0.20.0/0.20.0/0.17.0, versionCode 31 korrigiert. | Ungueltige `BindAddress` crashte die App; `MatchesPath(null)` beendete fremde Prozesse; QR-Passwoerter mit Rand-Leerzeichen passten nicht. | Desktop-Build; Rust-Tests |
| 7 (Zusatz) | `PC Agent Rust/src/jsplugins.rs` | Boa-`RuntimeLimits::set_loop_iteration_limit(1_000_000)` je Context (`new_context`). | Endlosschleifen in `activate`/`tick` blockierten Plugin-Threads dauerhaft. | `boa_loop_limit_bricht_endlosschleife_ab` |
| 13 | `PC Agent Rust/src/routes.rs` | `GET /plugins/{id}/update` ruft `plugin_update_available` in `spawn_blocking`. | curl bis 20 s blockierte Tokio-Worker. | `cargo test` |
| 18 | `PC Agent Rust/src/routes.rs` | `routine_save` haelt Snapshot vor der Mutation und setzt `guard.routines` bei Schreibfehler zurueck. | In-Memory-Zustand und Datei blieben inkonsistent. | `cargo test` |
| 22 | `PC Agent Rust/src/auth.rs` | Leeres gespeichertes `user`-Feld passt auf keinen Benutzernamen mehr (`!expected_user.is_empty() && ...`). | Konsistenz zum Mini-Agenten, kein „match-any“. | `leeres_gespeichertes_user_feld_passt_auf_niemanden` |
| 23 | `PC Agent Rust/src/jsplugins.rs` | `plugin_dir` faellt auf `<EXE>/plugins/<id>` zurueck (Lesen/Start/Bundle); Schreiben (Install, Settings, Daten, Update-Backup, Uninstall) nutzt `data_plugin_dir`. | EXE-Ordner-Plugins wurden gelistet, waren aber nicht startbar. | `einstellungen_stehen_nicht_im_paket`, `cargo test` |
| 25/26 | `PC Agent Rust/src/bin/mini-agent.rs` | JSON-Antworten mit `serde_json::json!` statt roher Formatstrings (`error`, `mac`). Header-Limit 64 Zeilen / 16 KiB; Ueberschreitung schliesst die Verbindung. | Ungueltiges JSON bei Backslashes/Quotes; unbegrenzte Header. | `cargo test` (mini-agent 7 Tests) |

## Bewusst nicht gemacht

- **#8 Chat-Polling (inkrementelles Lesen/Cache, Android-Intervall):** groesserer Umbau an `chat.rs`, `routes.rs` und `Chat.kt`; nicht risikofrei in diesem Durchgang, kein Sicherheitsfix.
- **#11 Katalog-Branch pinnen:** `CATALOG_URL` bleibt `main`, sonst käme kein Katalog-Update mehr an. Paketintegritaet ist ueber Pflicht-SHA-256 und HTTPS abgesichert; Pinning braucht einen Release-Prozess.
- **#12 Host-Header-Schutz gegen DNS-Rebinding:** nicht umgesetzt, da er legitime Loopback-Aufrufe ueber eigene Hostnamen brechen koennte und als Risiko (nicht bestaetigter Exploit) markiert ist.
- **#19 `plugin_event`-Bedingung „sticky“:** Semantik-/Datenmodellentscheidung in `routines.rs`, nicht ohne Produktentscheidung geaendert.
- **#20 Millennium:** `launchWithMillennium` startet weiter normales Steam und meldet `millennium_profile` nur zurueck; eine echte Millennium-Anbindung gibt es nicht. `launchGame`-Argumente werden jetzt tatsaechlich sicher uebergeben.
- **#24 Mini-Agent `taskkill /IM`:** beendet weiter alle `pc-agent.exe`; PID-/Pfadzuordnung im Mini-Agenten braucht Windows-Prozessabfrage, nicht quick fix.
- **#27 Installer-Prozessstopp, #28 Android-Warnungs-IDs/`seen`-Beschneidung, #29 klickbare Markdown-Links:** nicht angefasst (P3, ausserhalb des Kernauftrags).
- **#7 Boa:** Loop-Iterationslimit statt Wall-Clock-Interrupt; lang andauernde native Host-Aufrufe sind davon nicht begrenzt.

## Testlaeufe

- `cd "PC Agent Rust"; cargo test` -> 171 + 7 + 11 Tests gruen.
- `cd "PC Agent Rust"; cargo build --release` -> erfolgreich.
- `node --check "PC Agent Rust/src/app.js"` -> erfolgreich.
- `cd "Android App"; .\gradlew.bat testDebugUnitTest assembleDebug --console=plain` -> BUILD SUCCESSFUL.
- `powershell -ExecutionPolicy Bypass -File "Desktop App\build.ps1"` -> erfolgreich (`dist\PC Steuerung.exe`).
