# Projektstatus – 15.12.2026

Diese Datei fasst den im Repository belegten Stand zusammen. Sie ist eine Orientierung, kein Ersatz für die technischen Details in `AGENTS.md` und den Komponenten-READMEs.

## Was bereits funktioniert

- **Windows-Agent in Rust:** HTTP-API, lokale Web-UI, Status/Systemmesswerte, Steueraktionen, Benutzerrollen und Ereignisprotokoll.
- **Windows-Desktop-App:** ein Fenster und Tray-Symbol in einer WinForms-EXE; startet und überwacht den Agenten.
- **Android-App:** Jetpack-Compose-Oberfläche mit PC-Profilen, Wake-on-LAN, Steuerung, Routinen, Plugins, Warnungen und laufendem Status.
- **Plugins:** JavaScript-Engine Boa mit eingeschränkter `pc.*`-Host-API, Manifest-Einstellungen, Katalog, Installation und Update-Endpunkten.
- **Routinen:** Uhrzeit-, manuelle und Ereignis-Auslöser, Bedingungen, Aktionsketten mit Wartezeiten sowie Laufverlauf.
- **Warnungen:** Schwellenregeln mit Dauer, die vom Agenten ausgewertet und von Android gemeldet werden.
- **Wake & Login:** optionaler einmaliger Windows-Login nach WoL über `\PC Agent WoL`.
- **Mini-Agent + Service-Autostart:** `pc-mini-agent.exe` läuft dauerhaft ab der Windows-Anmeldung (HKCU-Run, Standard an) und startet `pc-agent.exe` beim Anmelden einmalig (`ServiceAutoStart`) oder auf Anforderung. Optional im LAN erreichbar (Desktop-Checkbox). Die Android-App kann den Service öffnen/schließen, solange sie sichtbar ist.
- **Installer (Inno Setup, updatefähig):** `installer\build-installer.ps1` baut `dist\PC-Steuerung-Setup-<version>.exe`; eine neue Setup-Datei aktualisiert eine vorhandene Installation (gleiche AppId), beendet App/Service/Mini-Agent und lässt den Datenordner unangetastet. Kein In-App-Updater der Desktop-App.
- **Steam:** Erkennung von Steam/Millennium und aktive Downloads mit Spielname. Prozent, Tempo und Restzeit wurden bewusst entfernt.

## Versionsstand im Quellcode

| Komponente | Versionswert im Repository | Quelle |
|---|---:|---|
| Rust-Agent | 0.17.0 | `PC Agent Rust/Cargo.toml` |
| Desktop-App | 0.17.0 | `Desktop App/PcSteuerung.App.csproj` |
| Android-App | 0.17.0, versionCode 30 | `Android App/app/build.gradle.kts` |
| Installer | 0.20.0 (wird beim Bau aus der Desktop-App gelesen) | `installer/build-installer.ps1` |
| Release-Notizen | bis v0.20.0 vorhanden | `docs/releases/` |

Die Versionswerte sind nicht synchron. Die Release-Notizen v0.17.0 und v0.20.0 halten historische Release-Stände fest; sie beweisen nicht, dass die Komponenten im aktuellen Arbeitsbaum dieselbe Version haben.

## Betrieb und Sicherheit

- Der Agent bindet standardmäßig an `0.0.0.0:8000`, damit Geräte im LAN zugreifen können. Die Windows-Firewall soll auf `LocalSubnet` begrenzt bleiben; keine Router-Portfreigabe.
- Das Agent-Binary startet mit Simulation (`PC_AGENT_SIMULATE=1`). Die Desktop-App startet den Agenten regulär mit `PC_AGENT_SIMULATE=0`.
- Kein Autostart-Eintrag für `pc-agent.exe` oder die Desktop-App. Der Mini-Agent (`pc-mini-agent.exe`, HKCU-Run `PCMiniAgent`, standardmäßig an) startet bei der Anmeldung und startet den Service einmalig, wenn `ServiceAutoStart` in `desktop-settings.json` gesetzt ist (Standard an); sonst erst auf Anforderung von Desktop/Android. `\PC Agent WoL` ist ausschließlich für den einmaligen Auto-Login-Import.
- Die Web-UI lässt sich getrennt vom Service abschalten (`POST /webui?enabled=0|1`, nur `admin` mit CSRF); API, Handy und Desktop laufen weiter. Der Zustand liegt dauerhaft in `webui.json`; Service-Start/Stop ändert die Web-UI nicht.
- Beim Auto-Login wird das Windows-Kennwort unverschlüsselt über HTTP im LAN übertragen. Die Funktion ist optional und durch eine ausdrückliche Bestätigungskopfzeile geschützt. Siehe `SECURITY.md` und ADR-002.

## Bekannte offene Doku-/Produktarbeit

- Versionsnummern und Android-versionCode zwischen Agent (0.17.0), Desktop/Installer (0.20.0) und App (0.20.0) abstimmen, bevor ein Release gebaut wird.
- Web-UI visuell auf Handy, Tablet und Desktop prüfen; Tastaturfokus und Statusfarben prüfen.
- Screenshots für das README erstellen.
- `docs/planung-webui.md` enthält noch offene Punkte; SSE für Sensoren/Plugin-Ausgabe ist optional.
- Home-Assistant-/Tasker-Integration ist noch nicht umgesetzt.

## Dokumentationseinstieg

Siehe [`README.md`](README.md) für die vollständige Dokumentationsübersicht.
