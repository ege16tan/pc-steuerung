# Roadmap

## Erledigt

> **Historie:** Einträge mit Simulationsmodus beschreiben frühere Stände. Der
> Simulationsmodus wurde vollständig entfernt; der Agent läuft immer im Echtbetrieb.

- [x] Android-App: Status, Shutdown, Abort, Ruhezustand, Energieplan, Timer
- [x] Wake-on-LAN direkt vom Handy (Magic Packet per UDP-Broadcast)
- [x] Homescreen-Widget (Ein/Aus + Status)
- [x] Benutzername/Passwort (Basic Auth) statt Token
- [x] Web-Oberfläche mit Ersteinrichtung
- [x] Tray-Steuerung mit Quick-Action-Popup
- [x] Historisch: Autostart-Skripte (spaeter deaktiviert; aktueller Start ueber Desktop-App)
- [x] Agent-Endpunkte im Simulationsmodus getestet
- [x] Dauerhafte Logs mit Datum/Uhrzeit + Verlauf in App und Web
- [x] UI-Redesign: Bottom-Navigation, kombinierter Power-Button, Timer im Shutdown-Dialog
- [x] Default-Timer (Sofort/10/30/60 s) + Custom-Timer in der App
- [x] Debug-Umschalter Simulation/Echtzeit (App, Web-UI, API) – entfernt, der Agent läuft immer im Echtbetrieb
- [x] Widget-Bestätigung + Standard-Timer (öffnet die App)
- [x] Buttons je nach PC-Zustand (online/offline/login)
- [x] Snackbar-Feedback + rote ECHT-Modus-Warnung
- [x] Umlaute in der App-Oberfläche
- [x] Lade-/Sperrzustand (Busy) + Fortschrittsanzeige
- [x] Verbindungstest in der App
- [x] Countdown-Fix (Sekunden statt „0 min") + Duplikat entfernt
- [x] Log-Dialog aktualisierbar + Text auswählbar
- [x] Eingabevalidierung (Port/MAC/Passwort) + Passwort-Sichtbarkeit
- [x] Widget-Status wird von der App aktualisiert
- [x] Mehrere PCs (Profile): verwalten, umschalten, hinzufügen, löschen
- [x] App-Icon (adaptiv, Power-Symbol auf Teal/Navy-Verlauf)
- [x] Unit-Tests: Magic-Packet, MAC-Parsing, Status-Auswertung, Dauer
- [x] Animationen: Statuspuls, weiche Übergänge, Kaskaden-Einblendung, plan- und Kartenfarben
- [x] Fortschrittsbalken als Overlay am oberen Rand (kein Layout-Verschieben mehr), dezenter Statuspuls
- [x] Marktplatz (v0.6.0): 4. Tab „Markt+“ – Basis (An/Aus, Status, Ruhezustand, Energieplan) immer gratis, Timer + Verlauf als installierbare Module
- [x] Remote-Modulkatalog: `module-catalog/modules.json` im Repo, Katalog-Refresh per GitHub + lokaler Fallback offline, 8 neue Unit-Tests
- [x] App-Shortcuts (Long-Press aufs Icon): Einschalten und Herunterfahren
- [x] v0.8.0-preview: Live-Countdown, Pull-to-Refresh, Hell/Dunkel/System, einstellbares Status-Intervall, Wake-Fortschritt, Verlauf kopieren
- [x] In-App-Updater über GitHub Releases mit Android-Systemdialog oder optionaler Shizuku-Installation
- [x] PC-Agent in Rust (1:1 zum Python-Agent, einzelne EXE)
- [x] Rust-only: Python-Agent ins Archiv-Repo ausgelagert, Web-UI/Tray/Installer ohne Versionswechsel
- [x] Android-Einstellungen als gruppierte Kartenübersicht mit Detailseiten für PC-Profile, Darstellung, Updates und App-Info
- [x] QR-Scanner auf CameraX + ML Kit umgestellt (Android 17), Scan auch im Profil-Editor
- [x] Optionaler WoL-Schritt im Android-Assistenten inkl. MAC aus QR und automatischer Suche
- [x] Manueller Launcher `PC Steuerung.exe` für Agent, Tray und Web-UI
- [x] **v0.9.5 (11.11.2026, historisch):** Homescreen-Widget entfernt (war nie gewollt), GUI-Launcher ersetzt (Agent läuft rein im Hintergrund), Tray startet automatisch mit dem Agenten, Debug-Konsole `start-agent-debug.bat`, Simulationsmodus zeigte Banner; Agent-Binary simulierte damals standardmaessig, Desktop-App startete den Echtbetrieb (heute Echtbetrieb, Simulationsmodus entfernt), Statuspunkt bei „PC aus" rot, Setup lässt sich verlassen (Zurück-Button), Markt+ mit Basis-Chips und Versions-Badges, Energieplan mit animierter Aktiv-Leiste, weicher Theme-Wechsel, UI-Texte nach `strings.xml`, `CREDITS.md`
- [x] **v0.9.6 (12.11.2026):** Setup ohne Schritt 0 (Einstieg direkt bei „Verbindung" inkl. QR-Scan, Felder werden automatisch gefüllt), echter Theme-Crossfade (alle Farben animiert) statt Abblend-Hack, Markt+ ist ehrlich (kein Fake-Download: Module sind enthalten, Katalog steuert nur das Angebot), Agent wurde damals dauerhaft gestartet (Autostart-Aufgaben + Tray-Watchdog); dieser Startweg wurde spaeter durch die Desktop-App ersetzt
- [x] **Web-UI Phase 4 (14.11.2026):** Routinen (Uhrzeit/Wochentage oder manuell, Herunterfahren/Ruhezustand/Energieplan, `routines.json`, Scheduler alle 10 s) inkl. Kachel „Routinen"; eigener Bestätigungsdialog statt `window.confirm()`; gemeinsame Aktionsschicht `actions.rs`
- [x] **Plugin-System neu (15.11.2026):** JavaScript-Plugins laufen direkt im Agenten (Engine Boa, reines Rust – kein C-Toolchain nötig). Manifest + `main.js` im Datenordner, Freigaben pro Plugin (`log`, `status`, `metrics`, `power`, `games`, `process`), Host-API `pc.*`, `activate()`/`tick()`/`stop()`, Ausgabe im UI. Endpunkte `/plugins`, `/plugin-catalog`, `/plugins/{id}/install`, `DELETE /plugins/{id}`, `/plugins/{id}/bundle`. Eingebaute Plugins `game-optimizer` und `system-monitor`, Markt+ zeigt sie in der Android-App
- [x] **Build-Härtung (15.11.2026):** `windows-link`-Patch erzeugt Alias-Importbibliotheken (`lib*.dll.a`), damit GNU-Toolchain und `cdylib` (boa_engine) ohne `dlltool` linken; `getrandom` fährt den Legacy-Backend (`advapi32`)

- [x] **Kachel-Rework Phase A+B (22.11.2026):** Systemwerte (`GET /sensors` + Seite mit CPU/RAM/GPU/Netz/Datentraeger), Plugin-Raster mit Detailseiten, Steam- und Spiele-Optimierungs-Seite
- [x] **Kachel-Rework Phase C+D (23.11.2026):** Warnregeln mit Dauer (`warnings.json`, `GET/POST /warnings`, Takt 30 s) inkl. Android-Benachrichtigung je Ereignis; Pflichtregeln D1-D3 (keine Dauerabfrage, Plugin-Idle-Timeout `idle_timeout_s` Standard 300 s)

- [x] **Kachel-Rework v0.14.0 (23.11.2026):** Startseite ohne Plugin-Inhalte plus
  Kachel „Systemwerte“ (`GET /sensors`), Plugins als Kachelraster mit Detailseiten
  (Steam, Spiel-Optimierung mit Ausblenden/eigenen Spielen), Systemwerte-Warnungen
  mit Dauer (`warnings.json`, Benachrichtigung je Ereignis), Plugin-Idle-Timeout,
  Routinen mit Ereignis-Auslösern/Bedingungen/Ketten/Vorlagen, Verlauf mit Filter,
  Suche und Export, Einstellungen mit Suche/Reset/Export und Plugin-Schema

## Umgesetzt

> **Historischer Plan (18.11.2026):** Steam-Plugin (Millennium), Kachel-Startbildschirm und
> Now-Bar-Live-Benachrichtigungen. Verbindliche Checkliste:
> [`docs/architecture/steam-plugin-und-kacheln.md`](docs/architecture/steam-plugin-und-kacheln.md)

- [x] Steam-Plugin `steam-millennium`: Release **v0.11.0**, Katalog live
      (Markt+ findet es)
- [x] Agent: `GET /steam` + `GET /downloads` (read-only), Plugin-Freigabe `steam`
- [x] Katalog-Infrastruktur: `plugin-catalog/README.md` + `scripts/new-plugin.ps1`
- [x] App: Home als Kachel-Raster mit eigenen Aktionsseiten
- [x] Live-Notification/Now Bar: Steam-Download, Shutdown-Countdown, Startphase
- [x] **Live-Updates + Steam-Feinschliff (19.11.2026, spaeter vereinfacht):** Tempo und Restzeit in
      Benachrichtigung und Kachel (`speed_bps`/`eta_seconds` je Download),
      Android-16-`Notification.ProgressStyle` mit Statusleisten-Chip
      (`POST_PROMOTED_NOTIFICATIONS`), Countdown tickt lokal im Sekundentakt,
      Steam-Plugin **v2** (Start-/Fortschritts-/Fertig-Meldungen statt Spam)

- [x] Routinen (ersetzt den Zeitplan): Auslöser (Uhrzeit, App-Knopf) + Aktionen
  (Herunterfahren, Ruhezustand, Energieplan); PC muss dafür wach/entsperrt bleiben
- [x] Routinen erweitern: Ereignis-Auslöser (Spiel beendet, Download fertig, Idle),
      Bedingungen, Aktionsketten, Vorlagen, Verlauf (v0.14.0); eigene Android-Kachel
      umgesetzt
- [x] Plugin-Katalog per GitHub Raw-Inhalten befuellt (Pakete liegen unter `plugin-catalog/`)
- [x] Web-UI: Plugins als Kachelraster mit Detailansichten fuer alle Plugins

- [x] Finales Design (Restpolitur) (19.12.2026: Schalter-/Checkbox-Kontraste, finale Sichtprüfung mit 25 Screenshots; README-Screenshots in `docs/screenshots/`)
- [x] Automatisierte Tests für den Rust-Agenten (HTTP-Endpunkte,
      `tests/http_endpoints.rs` existiert)
- [x] CI über GitHub Actions (`.github/workflows/checks.yml`)
- [x] Screenshots fürs README (19.12.2026: `docs/screenshots/`, eingebunden in `Readme.md`)
- [x] Home-Assistant-/Tasker-Integration (19.12.2026: Doku + HA-Paket über die vorhandene REST-API, keine Änderung am Agenten)
- [x] **PC-Apps (27.12.2026):** Markt+ und Plugin-Marktplatz in Android und Web-UI durch feste PC-Apps ersetzt. Die vier eingebauten Apps (Game Optimization, System-Monitor, Steam + Millennium, Steam + Millennium live) sind nicht löschbar, einzeln an/aus schaltbar und optional per Auto-Start beim Dienststart aktiv (`pc-apps.json`, `POST /plugins/{id}/autostart`); kein Idle-Stopp mehr.


## Stand 02.12.2026

Stand 19.12.2026: Alle Komponenten stehen auf 0.21.0 (Rust-Agent `PC Agent Rust/Cargo.toml`, Desktop/Installer aus `Desktop App/PcSteuerung.App.csproj`, Android `versionName` 0.21.0 / `versionCode` 32); Release v0.21.0 enthält Installer und APK. Die Releases bis v0.20.0 dokumentieren historische Stände.
