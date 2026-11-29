# Plan: Android-Einstellungen neu ordnen + WoL Auto-Login + QR Auto-IP/MAC

## Kontext
- **Android-App** (`Android App/`): Einstellungen in `AppSettings.kt` + `MainActivity.kt` (SettingsTab/SettingsOverview)
- **Rust-Agent** (`PC Agent Rust/`): `src/pairing.rs` hat `lan_ipv4()` + `network_adapters()` (PowerShell); `GET /pairing-info`, `GET /pairing-qr.svg` existieren; WoL (`/wake`, `PC_WOL_BROADCAST`) vorhanden
- **Desktop-App** (`Desktop App/`): Startet `pc-agent.exe` per Watchdog, **kein Autostart** (AGENTS.md)

---

## Ziele (konsolidiert)

### A) Android-Einstellungen neu ordnen (aus bestehendem Plan)

| # | Ziel |
|---|------|
| A1 | PC-Profile: Verbindungstest prominent, Reihenfolge optimieren |
| A2 | Verbindungstest → eigener Bereich "Diagnose/Verbindung" (online/offline, Latenz) |
| A3 | Darstellung: Akzentfarbe (fester Material-Katalog), Kachelgröße 2/3-spaltig, Statusintervall-Hinweis |
| A4 | Reset: eigener Tab, per-Bereich (Aussehen, Steuerung, Live-Karte, Verlauf) mit Bestätigung |
| A5 | Live-Karte: eigener Tab, Schalter für `onlineCard`, `liveDownloads`, `liveCountdown`, `liveWarnings`, `liveStarting` |
| A6 | Simulation & PC-Web-UI aus Android-Settings entfernen |
| A7 | Verlauf: Filter (200/500/1000) + Zeilenwahl, optional eigener Tab |
| A8 | About: Version + Update-Check + Credits + GitHub-Link + Berechtigungen |
| A9 | Backup: Export/Import JSON (nur Einstellungen) via SAF |

### B) WoL + Auto-Login (Methode C)

| # | Ziel |
|---|------|
| B1 | `POST /unlock` Endpunkt: empfängt `{"unlock": true, "token": "..."}`, setzt WoL-Flag in `<Datenordner>\wol-flag.json` (Zeitstempel) |
| B2 | Windows Taskplanung "At Logon": startet `pc-agent.exe` headless (kein Fenster) — **kehrt "kein Autostart" für den Agent um** |
| B3 | Agent beim Logon-Start: prüft `wol-flag.json` (Alter < 5 Min); wenn gesetzt → Desktop bleibt entsperrt; sonst → `rundll32.exe user32.dll,LockWorkStation` nach 2s |
| B4 | Android Setup-Screen: Button "PC wecken + entsperren" → WoL senden → `/status` pollen (max 60s, alle 2s) → `POST /unlock` mit Token senden |
| B5 | `PC_AGENT_TOKEN`/`X-Token` Fallback für `/unlock` nutzen (konsistent mit anderen Endpunkten) |

### C) QR-Code Auto-IP/MAC

| # | Ziel |
|---|------|
| C1 | `GET /pairing-info` ergänzt: IP + MAC des **aktiven** Adapters (PowerShell `Get-NetAdapter | Where-Object Status -eq "Up"`) |
| C2 | `GET /pairing-qr.svg` nutzt automatisch erkannte Werte; manuelle `settings.mac` bleibt Fallback |

---

## Entscheidungen (binding)

| # | Entscheidung | Begründung |
|---|-------------|------------|
| P1 | Akzentfarbe: fester Material-Palette-Katalog (Primary, Secondary, Tertiary, Error, Surface) | Dynamic Colors inkonsistent über Android-Versionen |
| P2 | Kachelgröße: 2/3-spaltig Schalter nur für Home-Tab | Andere Tabs Listen-View |
| P3 | Reset: nur Einstellungen pro Bereich (keine Profile/Passwörter) | Backup-Konzept & Sicherheit |
| P4 | Simulation & PC-Web-UI aus Android Settings entfernen | Gehören zum Agent/Desktop |
| W1 | **Methode C mit Option A**: Task Scheduler "At Logon" für `pc-agent.exe` headless | Einzige Möglichkeit, WoL-Flag rechtzeitig zu prüfen; Desktop App erkennt laufenden Agent (Watchdog) und startet nicht doppelt |
| W2 | WoL-Flag: `<Datenordner>\wol-flag.json` `{ "timestamp": 1234567890, "token": "..." }` | Einfach, lesbar, kein Registry-Recht nötig |
| W3 | `/unlock` prüft `X-PC-Steuerung: 1` + Token-Validierung (bestehende Auth) | CSRF-Schutz localhost + Auth-Konsistenz |
| W4 | Auto-IP/MAC nur für Adapter mit Status "Up" | Vermeidet Loopback/veraltete IPs |
| W5 | QR-Code behält manuelle MAC als Fallback | Robustheit bei Erkennungsfehlern |

---

## Offene Fragen (in Plan geklärt, keine Blocker mehr)

1. **Akzentfarbe-Palette**: `["primary", "secondary", "tertiary", "error", "surface"]` — exakte Material-Color-Namen, UI zeigt Farbvorschau
2. **Netzwerk-Diagnose Tests**: `/status` (TCP+HTTP), `/pairing-info` (lokal), Port-8000-Ping (TCP Connect)
3. **Task Scheduler Eintrag**: Agent registriert sich selbst beim ersten Start (wenn Admin), sonst Doku für manuellen Eintrag

---

## Umsetzung (Reihenfolge — parallele Stränge möglich)

### Strang 1: Rust-Agent (B1, B3, C1, C2)
1. `src/app.rs`: `WolFlag`-Struktur, `load_wol_flag()`, `save_wol_flag(token)`, `check_and_clear_wol_flag()` → bool
2. `src/routes.rs`: 
   - `POST /unlock` (Header `X-PC-Steuerung: 1`, Body `{"unlock": true, "token": "..."}`) → speichert Flag, 200 OK
   - `GET /pairing-info`: ruft `network_adapters()` auf, filtert `status == "Up"`, nimmt ersten → `{ ip, mac, name }`
   - `GET /pairing-qr.svg`: nutzt Auto-IP/MAC aus `pairing_info` wenn vorhanden, sonst `settings.mac`
3. `src/main.rs`: Route registrieren; **beim Start prüfen ob Logon-Start (Arg `--check-wol-flag`)** → `check_and_clear_wol_flag()` → wenn false: `LockWorkStation` nach 2s, dann normal weiterlaufen; wenn true: normal weiterlaufen
4. Task Scheduler Registrierung (optional, beim ersten Start mit Admin-Rechten): `schtasks /create /tn "PC Agent WoL" /tr "pc-agent.exe --check-wol-flag" /sc ONLOGON /rl HIGHEST`

### Strang 2: Android-App (A1-A9, B4)
1. `AppSettings.kt`: Keys für `accentColor`, `tileColumns` (2/3), `historyLineLimit`, Live-Karte-Schalter (`onlineCard`, `liveDownloads`, `liveCountdown`, `liveWarnings`, `liveStarting`), Backup-Exclude-Profile
2. `SettingsDestination` erweitern: `RESET`, `LIVE_CARD`, `BACKUP`, `DIAGNOSE`
3. `SettingsOverview`: Tabs/Navigation für neue Destinationen; Simulation/WebUI-Einträge entfernen
4. `LiveCardSettingsScreen`: Erklärungstext + 5 Toggle-Schalter
5. `ResetScreen`: 4 Buttons (Aussehen, Steuerung, Live-Karte, Verlauf) → je eigener Bestätigungsdialog → SharedPreferences zurücksetzen
6. `BackupScreen`: Export (SAF) / Import (SAF) JSON; Checkbox "Profile ausschließen" (Default true)
7. `DiagnoseScreen`: Verbindungstest (Button), Anzeige: Status (online/offline), Latenz (ms), IP, MAC
8. `AppearanceScreen`: Akzentfarbe-Picker (Material-Katalog), Kachelgröße-Schalter (2/3), Dark/Light Segmented Control
9. `AboutScreen`: Version, Update-Check, GitHub-Link, Credits, Berechtigungen
10. `HistoryScreen`: Filter (200/500/1000) + Zeilenwahl (Dropdown), optional eigener Tab
11. `SetupScreen`: Button "PC wecken + entsperren" → `Wol.kt` → Poll `/status` (max 60s, 2s Intervall) → `POST /unlock` mit Profil-Token

### Strang 3: Skripte/Doku (B2)
1. `scripts/register-wol-task.ps1`: Registriert Task Scheduler Eintrag (Admin nötig)
2. Doku in `docs/`: "Auto-Login Setup" — User setzt Windows Auto-Login (Registry `AutoAdminLogon=1`), Agent übernimmt Flag-Prüfung

---

## Risiken & Gegenmaßnahmen

| Risiko | Auswirkung | Gegenmaßnahme |
|--------|-----------|---------------|
| Task Scheduler erfordert Admin | User ohne Admin kann Feature nicht nutzen | Doku: manueller Eintrag; Agent prüft `--check-wol-flag` Arg auch ohne Task |
| Auto-Login Registry (AutoAdminLogon) muss User setzen | Agent kann das nicht sicher automatisieren | Doku: User aktiviert Auto-Login selbst; Agent liefert nur Flag-Mechanismus |
| Windows Update Neustart → Flag zu alt (>5 Min) → Sperre | Unerwünschte Sperre nach Update | Flag-Zeitstempel < 5 Min prüfen; Task-Name eindeutig; Doku: Update-Sperre bewusst |
| Netzwerk nicht bereit nach WoL (60s Timeout) | Unlock schlägt fehl | App zeigt Fortschritt; User kann wiederholen |
| PowerShell `Get-NetAdapter` ohne Ausgabe | QR-Code ohne MAC | Fallback auf `settings.mac` (bereits implementiert) |

---

## Validierung

### Rust-Agent
- `cargo build --release` → `target/release/pc-agent.exe`
- `cargo test` (alle Tests grün)
- `cargo clippy -- -D warnings` (sauber)
- Manuell: `pc-agent.exe --check-wol-flag` ohne Flag → sperrt nach 2s; mit Flag → entsperrt
- `curl -X POST -H "X-PC-Steuerung: 1" -d '{"unlock":true,"token":"test"}' http://127.0.0.1:8000/unlock` → Flag gesetzt
- `GET /pairing-info` → enthält `ip`, `mac` des aktiven Adapters
- `GET /pairing-qr.svg` → QR enthält IP+MAC

### Android-App
- `./gradlew compileDebugKotlin` (sauber)
- `./gradlew testDebugUnitTest` (alle Tests grün)
- Manuell: Einstellungen-Tabs navigierbar, Reset-Dialogs öffnen, Backup-Export lesbar, Live-Karte-Schalter funktional
- UI: Dark/Light umschalten, Kachelgröße 2/3 ändern, Akzentfarbe ändern → sofort sichtbar
- Setup: "PC wecken + entsperren" → WoL gesendet, Polling sichtbar, Unlock gesendet

---

## Todo-Liste (Implementation Order)

### Phase 1: Rust-Agent Core (Blocker für B4)
- [ ] `src/app.rs`: `WolFlag` + Speicherfunktionen (`wol-flag.json`)
- [ ] `src/routes.rs`: `POST /unlock`, `GET /pairing-info` erweitert, `GET /pairing-qr.svg` Auto-IP/MAC
- [ ] `src/main.rs`: `--check-wol-flag` Arg, Logon-Start-Logik, Route registrieren
- [ ] Task Scheduler Registrierung (optional, `scripts/register-wol-task.ps1`)

### Phase 2: Android Settings Core (A3, A4, A5, A8)
- [ ] `AppSettings.kt`: neue Keys + Defaults
- [ ] `SettingsDestination`: `RESET`, `LIVE_CARD`, `BACKUP`, `DIAGNOSE`
- [ ] `SettingsOverview`: Tab-Navigation, Simulation/WebUI entfernen
- [ ] `AppearanceScreen`: Akzentfarbe-Picker, Kachelgröße, Dark/Light Segmented
- [ ] `AboutScreen`: Version, Update, GitHub, Credits, Berechtigungen

### Phase 3: Android Settings Features (A1, A2, A6, A7, A9)
- [ ] `ProfileScreen`: Verbindungstest prominent, Reihenfolge
- [ ] `DiagnoseScreen`: Verbindungstest + Status/Latenz/IP/MAC
- [ ] `LiveCardScreen`: 5 Toggle-Schalter + Erklärung
- [ ] `ResetScreen`: 4 Bereiche + Bestätigungsdialogs
- [ ] `BackupScreen`: SAF Export/Import, Profile-Exclude-Checkbox
- [ ] `HistoryScreen`: Zeilenwahl-Dropdown

### Phase 4: Android WoL+Unlock (B4)
- [ ] `SetupScreen`: "PC wecken + entsperren" Button + Logik (WoL → Poll → Unlock)
- [ ] `Core.kt`: `parsePairingMac` für Auto-MAC aus QR (falls neu)

### Phase 5: Tests & Polish
- [ ] Rust: `cargo test`, `cargo clippy -- -D warnings`
- [ ] Android: `compileDebugKotlin`, `testDebugUnitTest`
- [ ] E2E: WoL → Boot → Auto-Login → Entsperrt; Normaler Boot → Gesperrt
- [ ] QR-Scan: Auto-IP/MAC im Code enthalten

---

## Sub-Agent Delegation Plan

| Sub-Agent | Scope | Input | Expected Output |
|-----------|-------|-------|-----------------|
| **agent-rust** | Phase 1 (Rust-Agent Core) | This plan, `PC Agent Rust/src/` | `cargo build --release` ok, `cargo test` ok, `cargo clippy` clean |
| **agent-android** | Phases 2-4 (Android Settings + WoL+Unlock) | This plan, `Android App/app/src/main/java/...` | `compileDebugKotlin` ok, `testDebugUnitTest` ok, manuelle Checks |
| **agent-scripts** | Phase 1 Task Scheduler script + Doku | This plan, `scripts/` | `register-wol-task.ps1` funktional, Doku in `docs/` |

> **Note**: Sub-agents run in parallel where independent. Phase 1 must complete before Phase 4 (Android needs `/unlock` endpoint).

---

## Plan-Datei

`.kilo/plans/1795718749755-android-einstellungen-neu-ordnen-plan.md`