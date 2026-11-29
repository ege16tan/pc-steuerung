# Plan: Release-Stand bereinigen (Feature-Freeze)

Ziel: Alle Build-Blocker und schwerwiegenden Fehler beheben, Versionen angleichen,
Dokumentation auf den aktuellen Stand bringen, dann bauen/testen und taggen.

## Entscheidungen (vor Implementierung zu klären)

1. **Simulations-Default**: `main.rs:49` hat `unwrap_or(true)` (Simulation an),
   `Desktop App/AgentController.cs:132` setzt `PC_AGENT_SIMULATE=0` (Echtbetrieb).
   AGENTS.md sagt Manager Default `0`. Empfehlung: **Simulation = Default (true)**,
   weil AGENTS.md das so beschreibt und der Manager/Desktop-App explizit auf `0`
   überschreiben kann. Danach `main.rs` und Desktop-App angleichen (kein Widerspruch
   mehr).

2. **WoL-Flag (`/unlock`)**: `app.rs` hat `set_wol_flag`, `clear_wol_flag`,
   `wol_flag_is_recent` bereits implementiert. Die Behauptung, sie fehlen, ist falsch.
   Entscheidung offen: behalten und dokumentieren (in AGENTS.md + SECURITY.md) oder
   entfernen. Empfehlung: **behalten**, da `main.rs:91-102` und `routes.rs:196`
   darauf aufbauen; einfach in AGENTS.md als „Sonderweg mit Sperrbildschirm-Logik“
   dokumentieren.

3. **Versions-Stand**: Rust `0.16.0`, Desktop `0.16.0`, Installer `0.16.0`,
   Android `0.19.0` / `versionCode 29`. Empfehlung: alles auf **0.17.0** (Android
   `versionCode 30`) heben und Release-Notizen für 0.15–0.17 nachziehen.

## Phase 1 – Build-Blocker (muss grün sein, bevor weitergemacht wird)

### T1.1 Hash-Vergleich gross/klein (Rust, HARD BLOCKER)
- `plugin-catalog/plugins.json`: SHA-256-Hashes sind Grossbuchstaben.
- `PC Agent Rust/src/jsplugins.rs:1202`: Hash wird mit `{:x}` (klein) berechnet.
- `jsplugins.rs:1236`: Vergleich mit `!=` (case-sensitiv). Jede Katalog-Installation
  und jedes Update schlägt mit „Paket-Hash stimmt nicht überein“ fehl.
- Fix: Vergleich auf `eq_ignore_ascii_case` ändern (robuster als alle Katalog-Hashes
  umzuschreiben).
- Datei: `PC Agent Rust/src/jsplugins.rs`

### T1.2 `build.ps1` erstellt `dist/` nicht (Desktop, HARD BLOCKER)
- `Desktop App/build.ps1:25-26`: `Copy-Item` nach `$dist\pc-agent.exe`, aber
  `dist/` ist gitignored und fehlt auf einem frischen Klon. Build bricht ab.
- Fix: Vor dem Kopieren `New-Item -ItemType Directory -Force -Path $dist` einfügen.
- Datei: `Desktop App/build.ps1`

### T1.3 Routinen-Bedingung Feldnamen (Rust <-> Android)
- Rust `src/routines.rs:64-67`: `plugin_data_key`, `plugin_data_value`.
- Android `Routines.kt:202-203, 324-325`: sendet `data_key`, `data_value`.
- Der Agent ignoriert die unbekannten Felder still, die Bedingung geht verloren.
- Fix: Android auf Rust-Feldnamen umstellen (`plugin_data_key`, `plugin_data_value`).
- Dateien: `Android App/app/src/main/java/com/example/pcsteuerung/Routines.kt`

### T1.4 Simulations-Default angleichen
- `PC Agent Rust/src/main.rs:49`: `unwrap_or(true)` -> Simulation Default.
- `Desktop App/AgentController.cs:132`: `PC_AGENT_SIMULATE = "0"`.
- Fix: `main.rs` bei `true` belassen (Simulation Default), Kommentar in `main.rs`
  und `AGENTS.md` aktualisieren, sodass kein Widerspruch bleibt.
- Dateien: `PC Agent Rust/src/main.rs`, `AGENTS.md`

## Phase 2 – Fehlerbehebungen

### T2.1 Installer deinstalliert falsch (HARD)
- `installer/pc-steuerung.iss:43-44`: `[UninstallRun]` startet `PC Steuerung.exe`
  mit `Parameters: ""` -> App öffnet sich statt Dienst zu stoppen.
- Fix: `pc-agent.exe` beenden (z. B. über einen stop-Aufruf oder Taskkill) und
  dann erst die EXE deinstallieren. Ebenfalls: `pc-agent.exe` vor Deinstallation
  beenden, damit die Datei nicht gesperrt bleibt.
- Datei: `installer/pc-steuerung.iss`

### T2.2 Warnungs-Dauer UI vs. Agent
- `PC Agent Rust/src/page.html:481`: `max="86400"`.
- `PC Agent Rust/src/warnings.rs:35`: `DURATION_MAX_S = 3600`.
- Fix: `page.html` auf `max="3600"` setzen.
- Datei: `PC Agent Rust/src/page.html`

### T2.3 Android: Warnings-Kachel nicht erreichbar
- `Route.Warnings` existiert, `loadWarnings()` wird aufgerufen, aber keine Kachel
  in `HomeScreen` (`MainActivity.kt:5903-5970`).
- Fix: `HomeTileSpec` für `Route.Warnings` zur `tiles`-Liste hinzufügen.
- Datei: `Android App/app/src/main/java/com/example/pcsteuerung/MainActivity.kt`

### T2.4 Android: Einstellungen-Export/Import/Zurücksetzen leer
- `SettingsOverview`: `SettingsArea.PLUGINS` (MainActivity.kt:5247-5250) und
  Daten-Abschnitt (5263-5267) haben leere `entries`-Listen.
- `when` hat keine Fälle für `"live_card"` und `"updates"` -> Zeilen bleiben leer.
- Fix: Einträge für Plugins, Daten-Backup, Live-Karte und Updates ergänzen bzw.
  in den Reset-`when` aufnehmen.
- Datei: `Android App/app/src/main/java/com/example/pcsteuerung/MainActivity.kt`

### T2.5 Android: AppUpdaterPanel nie aufgerufen
- `AppUpdater.kt:196`: `AppUpdaterPanel` definiert, aber keine Call-Stelle gefunden.
- README nennt es als Feature.
- Fix: Im About-/Updates-Bereich der Settings verdrahten oder aus der Doku
  entfernen.
- Datei: `Android App/app/src/main/java/com/example/pcsteuerung/MainActivity.kt`
  (und ggf. `AppUpdater.kt`)

### T2.6 Android: Akzentfarbe und Kachelspalten ohne Wirkung
- `Settings.kt` speichert `accentColor` und `tileColumns`, aber `HomeScreen` nutzt
  hart `GridCells.Fixed(2)` (MainActivity.kt:3337, 5978).
- Fix: `tileColumns` aus `settings` verwenden für `LazyVerticalGrid`-Spalten.
- Datei: `Android App/app/src/main/java/com/example/pcsteuerung/MainActivity.kt`

### T2.7 Android: `allowBackup` nicht gesetzt
- `AndroidManifest.xml`: kein `android:allowBackup`. Nach Wiederherstellung auf neuem
  Handy fehlt der Keystore, `ProfileStore.load` liefert leere Liste.
- Fix: `android:allowBackup="false"` im `<application>`-Tag.
- Datei: `Android App/app/src/main/AndroidManifest.xml`

### T2.8 page.html Fusszeile
- `PC Agent Rust/src/page.html:554`: sagt noch „Phase 4 + Systemwerte/Warnungen“.
- Fix: auf aktuelle Phase (z. B. „Phase 4 + Systemwerte/Warnungen/Plugins“) oder
  Versionsangabe ändern.
- Datei: `PC Agent Rust/src/page.html`

## Phase 3 – Versionen und Dokumentation

### T3.1 Versionen auf einen Stand bringen
- `PC Agent Rust/Cargo.toml`: `0.16.0`
- `Desktop App/PcSteuerung.App.csproj`: `0.16.0`
- `installer/pc-steuerung.iss`: `0.16.0`
- `Android App/app/build.gradle.kts`: `0.19.0` / `versionCode 29`
- Fix: Alles auf `0.17.0` (Android `versionCode 30`) heben.
- Dateien: `Cargo.toml`, `PcSteuerung.App.csproj`, `pc-steuerung.iss`,
  `app/build.gradle.kts`

### T3.2 Release-Notizen
- `docs/releases/`: nur Notizen bis 0.14.0 vorhanden.
- Fix: Notizen für 0.15, 0.16, 0.17 nachziehen.
- Dateien: `docs/releases/*.md` (neu anlegen)

### T3.3 Dokumentation aktualisieren
- `ROADMAP.md`: Homescreen-Widget als erledigt markieren (wurde verworfen),
  Android-Kachel Routinen als erledigt (ist umgesetzt), automatisierte Tests als
  erledigt (`tests/http_endpoints.rs` existiert).
- `planung-webui.md`: W3-Punkte (Automatik-Schalter, Suchordner) als erledigt
  markieren (in `app.js` implementiert).
- `README.md`: Verweis auf `PC-Steuerung-Setup-0.9.4` und `launcher/` in
  `.gitignore` korrigieren.
- `AGENTS.md`: Endpunktliste ergänzen um `/clean-memory`, `/unlock`,
  `/routine-templates`, `/plugins/{id}/events|data|update`; WoL-Flag dokumentieren.
- `SECURITY.md`: Checkliste durchgehen (Git-Historie auf Secrets, LAN-IPs und
  Pfade wie `D:\Steam` aus Doku-Beispielen entfernen, Firewall-Regel
  `LocalSubnet` dokumentieren).
- Dateien: `ROADMAP.md`, `docs/planung-webui.md`, `Readme.md`, `AGENTS.md`,
  `SECURITY.md`

## Phase 4 – CI und optionale Prüfungen

### T4.1 CI-Workflow prüfen
- README und SECURITY.md sagen, eine GitHub Action prüfe Pushes. ROADMAP führt
  CI als offen.
- Fix: Prüfen, ob `.github/workflows/` existiert. Wenn nein, CI als offen lassen
  oder Workflow anlegen (Entscheidung beim User).
- Datei: `.github/workflows/` (prüfen)

### T4.2 R8 / Shizuku Keep-Regel (Android)
- `proguard-rules.pro` leer, `ShizukuInstallService` wird per Reflection
  instanziiert. Release-APK über Shizuku testen.
- Fix: ggf. Keep-Regel für Shizuku-Klassen ergänzen.
- Datei: `Android App/app/proguard-rules.pro`

## Phase 5 – Validierung (Ausführung durch Implementierungs-Agent)

### T5.1 Rust-Agent
- `cargo test` (alle Unit-Tests, incl. `tests/http_endpoints.rs`)
- `cargo build --release`
- `curl` gegen `http://127.0.0.1:8000/status`, `/warnings`, `/plugins`

### T5.2 Desktop-App
- `dotnet build` (Desktop App)
- `powershell -ExecutionPolicy Bypass -File Desktop App\build.ps1` (frischer Klon,
  `dist/` darf nicht existieren)

### T5.3 Android
- `cd Android App && gradlew.bat assembleRelease` (benutzt `keystore.properties`;
  ohne Keystore kein signiertes `app-release.apk`)

### T5.4 Abnahme auf echter Hardware (vom User durchzuführen)
- Installer installieren, starten, deinstallieren (mit T2.1-Fix).
- Android: Update von v0.13/0.14 mit signiertem APK (gleicher Keystore).
- Dauerkarte, Shutdown-Countdown, Abbrechen, Warnungen auslösen.
- Samsung Now Bar nur als „wenn One UI es erlaubt“ werten.

## Offene Fragen (nicht blockierend für Plan)

1. WoL-Flag `/unlock`: behalten und dokumentieren oder entfernen?
   Empfehlung: behalten.
2. CI-Workflow anlegen oder als offen belassen?
3. Welche Version soll released werden (0.17.0 vorgeschlagen)?

## Rollback / Risiko

- Alle Änderungen sind rückgängig machbar via `git`.
- Der Hash-Fix ist der einzige zwingend erforderliche Build-Fix für den Marktplatz.
- `build.ps1`-Fix ist zwingend für frische Klone.
- Android-Release benötigt Keystore (`keystore.properties` + `.jks`); ohne
  Keystore kein updatefähiges APK.
