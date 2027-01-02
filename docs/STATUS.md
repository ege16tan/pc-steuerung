# Projektstatus

> Stand v0.26.0. Die geplante UI-Überarbeitung (`docs/planung-oberflaeche-neu.md`) ist noch ein Entwurf und nicht umgesetzt.

Diese Datei fasst den im Repository belegten Stand zusammen. Sie ist eine Orientierung, kein Ersatz für die technischen Details in `AGENTS.md` und den Komponenten-READMEs.

## Was bereits funktioniert

- **Windows-Agent in Rust:** HTTP-API, lokale Web-UI, Status/Systemmesswerte, Steueraktionen, Benutzerrollen und Ereignisprotokoll.
- **Windows-Desktop-App:** ein Fenster und Tray-Symbol in einer WinForms-EXE; startet und überwacht den Agenten.
- **Android-App:** Jetpack-Compose-Oberfläche mit PC-Profilen, Wake-on-LAN, Steuerung, Routinen, Plugins, Warnungen und laufendem Status.
- **PC-Apps:** JavaScript-Engine Boa mit eingeschränkter `pc.*`-Host-API und Manifest-Einstellungen; zwei feste, nicht löschbare Apps (Game Optimization und System-Monitor) mit An/Aus und Auto-Start beim Dienststart (`pc-apps.json`). Marktplatz, Entdecken, Installieren, Aktualisieren und Entfernen gibt es in Android und Web-UI nicht mehr; der interne Plugin-Store bleibt als Paketquelle.
- **Routinen:** Uhrzeit-, manuelle und Ereignis-Auslöser, Bedingungen, Aktionsketten mit Wartezeiten sowie Laufverlauf.
- **Warnungen:** Schwellenregeln mit Dauer, die vom Agenten ausgewertet und von Android gemeldet werden.
- **Wake & Login:** optionaler einmaliger Windows-Login nach WoL über `\PC Agent WoL`.
- **Mini-Agent + Service-Autostart:** `pc-mini-agent.exe` läuft als Windows-Dienst `pc-mini-agent` (LocalSystem, Start automatic) ab dem Boot und damit vor der Windows-Anmeldung; `/mini/ping` und `/wake` funktionieren schon dann, `/mini/start-main` antwortet vor dem Login mit 409. `pc-agent.exe` startet der Dienst einmalig je Anmeldung in der aktiven Benutzersitzung (`ServiceAutoStart`) oder auf Anforderung. Optional im LAN erreichbar (Desktop-Checkbox; der Dienst bindet ohne Neustart neu). Die Android-App kann den Service öffnen/schließen, solange sie sichtbar ist.
- **Installer (Inno Setup, updatefähig):** `installer\build-installer.ps1` baut `dist\PC-Steuerung-Setup-<version>.exe`; eine neue Setup-Datei aktualisiert eine vorhandene Installation (gleiche AppId), beendet App/Service/Mini-Agent und lässt den Datenordner unangetastet. Kein In-App-Updater der Desktop-App.
- **Steam:** Integration und automatische Suche nach Steam-Spielen wurden entfernt. Bestehende Download-fertig-Routinen bleiben gespeichert, lösen jedoch nicht mehr aus; frühere PC-App-Dateien bleiben erhalten.

## Versionsstand im Quellcode

| Komponente | Versionswert im Repository | Quelle |
|---|---:|---|
| Rust-Agent | 0.26.0 | `PC Agent Rust/Cargo.toml` |
| Desktop-App | 0.26.0 | `Desktop App/PcSteuerung.App.csproj` |
| Android-App | 0.26.0, versionCode 39 | `Android App/app/build.gradle.kts` |
| Installer | 0.26.0 (wird beim Bau aus der Desktop-App gelesen) | `installer/build-installer.ps1` |
| Release-Notizen | bis v0.26.0 vorhanden | `docs/releases/` |

Die Versionswerte sind seit 02.01.2027 auf 0.26.0 synchronisiert. Ältere Release-Notizen (bis v0.24.0) halten historische Release-Stände fest.

## Geprüfte Umgebung (19.12.2026)

- **PC:** Windows 11 Pro, Version 26H2, Build 26300.10253 (Registry: `ProductName` = „Windows 10 Pro" aus Kompatibilitätsgründen, `EditionID` = Professional, `DisplayVersion` = 26H2, `CurrentBuild` = 26300, `UBR` = 10253; `cmd /c ver` = 10.0.26300.10253). Read-only per Registry und `ver` geprüft; Build ≥ 22000 kennzeichnet Windows 11.

## Betrieb und Sicherheit

- Der Agent bindet standardmäßig an `0.0.0.0:47821`, damit Geräte im LAN zugreifen können; bestehende Installationen ohne `desktop-settings.json` bleiben auf `8000`. Port und Bind-Adresse lassen sich lokal über die Listener-Einstellungen (`GET/POST /listener-settings`) ändern; die Übernahme erfordert einen Neustart. Die Windows-Firewall soll auf `LocalSubnet` begrenzt bleiben; keine Router-Portfreigabe.
- Der Agent läuft immer im Echtbetrieb; einen Simulationsmodus gibt es nicht mehr. `PC_AGENT_SIMULATE` und `POST /mode` existieren nicht, `/status` enthält kein `simulate`-Feld und Android zeigt keine Simulationsbanner. Aktionen (Herunterfahren, Ruhezustand, Registry, WoL, Auto-Login) wirken echt – destruktive Systemaktionen nie auf dem echten PC ohne ausdrückliche Rückfrage; Tests nutzen isolierte Datenordner und nur lesende/Validierungsaufrufe.
- Kein Autostart-Eintrag für `pc-agent.exe` oder die Desktop-App. Der Mini-Agent (`pc-mini-agent.exe`) läuft als Windows-Dienst `pc-mini-agent` ab dem Boot (Installation mit einmaliger UAC-Bestätigung) und startet den Service einmalig je Anmeldung, wenn `ServiceAutoStart` in `desktop-settings.json` gesetzt ist (Standard an); sonst erst auf Anforderung von Desktop/Android. Der alte HKCU-Run `PCMiniAgent` wird bei der Installation entfernt. `\PC Agent WoL` ist ausschließlich für den einmaligen Auto-Login-Import.
- Die Web-UI lässt sich getrennt vom Service abschalten (`POST /webui?enabled=0|1`, nur `admin` mit CSRF); API, Handy und Desktop laufen weiter. Der Zustand liegt dauerhaft in `webui.json`; Service-Start/Stop ändert die Web-UI nicht.
- Beim Auto-Login wird das Windows-/Microsoft-Kontokennwort (nicht die Windows-Hello-PIN) unverschlüsselt per HTTP (kein TLS) lokal an den Agenten auf demselben PC übertragen. `POST /auto-logon` und die Task-Einrichtung sind nur von localhost erlaubt; Aufrufe aus dem LAN lehnt der Agent mit 403 ab. `GET /auto-logon` bleibt erreichbar und liefert nie das Kennwort. Die Funktion ist optional und durch eine ausdrückliche Bestätigungskopfzeile geschützt. Den Task `\PC Agent WoL` richtet man einmalig am PC per UAC-Abfrage in der Web-UI („Wake & Login“) über `POST /auto-logon/setup-task` ein. Siehe `SECURITY.md` und ADR-002.

## Bekannte offene Doku-/Produktarbeit

- Release v0.26.0 (02.01.2027): Eigene Energiepläne im Energie-Bereich von Android und Web-UI erstellen (`GET /power-plans`, `POST /power-plan/create`); Details in `docs/releases/v0.26.0.md`.
- Release v0.25.1 (01.01.2027): Android zeigt „VPN aktiv“ auf Start und „Mehr“, nur solange ein VPN läuft; Details in `docs/releases/v0.25.1.md`.
- Release v0.25.0 (01.01.2027): Kachel und Seite **Programme** – installierte Apps des PCs werden gescannt (`GET /installed-apps`) und lassen sich vom Handy starten (`POST /installed-apps/launch`); Details in `docs/releases/v0.25.0.md`.
- Release v0.24.1 (28.12.2026): Haupt-Port `47821` mit Legacy-Fallback `8000`, lokale Listener-Einstellungen (`GET/POST /listener-settings`), Stabilitäts- und Performance-Fixes; Details in `docs/releases/v0.24.1.md`.
- Release v0.24.0 (28.12.2026): PC-Apps-Umbau, Web-UI-Darstellung mit Farbwahl, Steam-Integration entfernt, Android-versionCode 35.
- Release v0.23.0 (27.12.2026): PC-Apps-Umbau, Web-UI-Darstellung mit Farbwahl und Android-versionCode (34); Installer und APK liegen als Assets im GitHub-Release.
- Web-UI: Sichtprüfung auf Handy (390 px), Tablet (768 px) und Desktop (1440 px) sowie Tastaturfokus, `aria`-Schalter und Statusfarben sind am 18./19.12.2026 erfolgt und behoben (B1–B5, Kontraste ≥ 4,5:1 für Text, Schalter ≥ 3:1; finale Screenshots in `docs/screenshots/`).
- Screenshots für das README: erstellt am 19.12.2026 (`docs/screenshots/`, in `README.md` eingebunden).
- `docs/planung-webui.md`: alle Punkte erledigt, inklusive SSE für Sensoren und Plugin-Ausgabe (Live-`state` mit `sensors`, Event `plugin-output`), Offline-Katalog-Fallback, Barrierefreiheit und Screenshots.
- Home-Assistant-/Tasker-Integration ist als Doku und Beispiele über die vorhandene REST-API umgesetzt (Anleitung `integration-home-assistant-tasker.md`, HA-Paket `integration/home-assistant-package.yaml`, Stand 19.12.2026); kein neuer Agent-Endpunkt, keine neue Abhängigkeit.

## Dokumentationseinstieg

Siehe [`README.md`](README.md) für die vollständige Dokumentationsübersicht.
