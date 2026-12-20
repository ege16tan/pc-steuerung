# PC-Agent (Rust)

Windows-Agent des Projekts **PC Steuerung** – eine einzelne EXE ohne
Python-Installation, kompatibel zur Android-App und zur Web-Oberfläche.
Die frühere Python-Version ist archiviert und wird nicht mehr gepflegt.

## Daten und Ablage

| | Rust-Agent |
|---|---|
| Start | `pc-agent.exe` |
| Abhängigkeiten | keine (alles im Binary) |
| Bindung | `0.0.0.0:8000` für Geräte im LAN (`PC_AGENT_PORT` optional) |
| Datenordner | `%LOCALAPPDATA%\PC Steuerung` (`PC_AGENT_DATA` optional) |
| Zugangsdaten | `credentials.json` im Datenordner |
| Log | `agent.log` (+Rotation `.log.1`) im Datenordner |
| Routinen | `routines.json` im Datenordner |
| PBKDF2 | sha256, 200000 Iterationen |
| Web-Oberfläche | `src/page.html` |
| Bedienung | Desktop-App mit Fenster und Tray-Symbol; PowerShell-Tray bleibt Notfallweg |

Alte Daten aus `PC App/` oder neben der EXE werden beim Start einmalig
übernommen; vorhandene Zieldateien werden nur ersetzt, wenn die Quelle neuer ist.

## API-Endpunkte

Die wichtigsten Endpunkte sind `GET /status`, `GET /metrics`, `GET /sensors`,
`GET/POST /warnings`, `POST /shutdown`, `/abort`, `/hibernate`, `/power-plan`,
`/wake` und `/clean-memory`; außerdem `GET/POST /routines`,
`GET /routine-templates`, `GET/POST /plugins`-Funktionen, `GET /games`,
`GET /steam`, `GET /downloads`, `GET /events`, `GET /events/stream` und
`GET /log`. Benutzerverwaltung läuft über `GET/POST /users` und
`DELETE /users/{user}`. Einrichtung und Pairing: `/setup-status`,
`/network-adapters`, `/pairing-info`, `/pairing-qr.svg`, `/device-setup` und
`POST /setup`. Wake & Login: `GET/POST /auto-logon`.

Die Plugin-Routen umfassen zusätzlich Katalog, Installation, Entfernung,
Start/Stopp, Ausgabe, Einstellungen, Events, Daten, Update und Bundle.
Die vollständige Route-Registrierung steht in `src/main.rs`.

`GET /events/stream` ist ein Server-Sent-Events-Strom: alle zwei Sekunden ein
`state`-Ereignis (Status, Messwerte, letzte Ereignisse), neue Log-Einträge sofort
als `event`. Die Web-Oberfläche nutzt ihn, faellt aber auf Polling zurueck.

Die Routen und Erfolgsantworten entsprechen der Android-App. Anmeldung wie
bisher: Basic Auth für LAN-Zugriffe, localhost ohne Login,
`X-Token`/`PC_AGENT_TOKEN` als Fallback, Ersteinrichtung nur am PC
(`POST /setup`, nur localhost).

## Rollen (Phase 3)

`credentials.json` traegt neben dem Hauptbenutzer (`user`/`salt`/`hash`/`role`)
eine Liste weiterer Benutzer. Rollen:

- `admin` – alles (schalten, Spiele starten, Benutzer verwalten)
- `viewer` – nur lesen (`/status`, `/metrics`, `/events`, `/log`, `/plugins`,
  `/games`); schreibende Aufrufe antworten mit 403

Alte Dateien ohne `role`/`users` bleiben gueltig (Hauptbenutzer = `admin`).
Benutzer anlegen/entfernen ueber `POST /users` bzw. `DELETE /users/{user}`
oder in der Web-UI (Kachel „Benutzer & Rechte“).

## Routinen

Routinen liegen in `routines.json` (Version 2) und werden in Web-UI und
Android-App verwaltet. Auslöser sind Uhrzeit (`HH:MM`, optional Wochentage),
manuell oder Ereignisse (`game_stopped`, `download_done`, `idle`). Bedingungen
können Wochentage, Plugin-Status/Ereignisse/Daten und Energieplan prüfen.

Aktionsketten mit Herunterfahren (mit Verzögerung), Ruhezustand, Energieplan
und Wartezeiten (maximal drei Aktionen, höchstens 20 Routinen). Herunterfahren
muss der letzte Schritt sein. Der Agent prüft alle 10 s und speichert
`last_run` vor der Ausführung. Verpasste Uhrzeiten werden nicht nachgeholt;
der Verlauf speichert die letzten fünf Läufe.

`admin` darf Routinen anlegen, ausfuehren und loeschen; `viewer` sieht sie nur.
Aktionen aus Routinen werden echt ausgefuehrt. Ein „Einschalten“ per Routine
gibt es nicht: Der Agent laeuft nur, wenn der PC an ist (WoL braeuchte ein
zweites Geraet oder einen RTC-Wake-Timer).

## Mehrere PCs (CORS)

Die Web-UI fuehrt eine Geräteliste im Browser (`localStorage`). Damit die Seite
eines PCs einen anderen Agenten lesen darf, muss der **andere** Agent die
Origin freischalten:

```
PC_AGENT_CORS=http://192.168.x.x:8000
```

Komma-getrennt, nur vollstaendige Origins mit Schema; `*` gibt es bewusst
nicht. Ohne `PC_AGENT_CORS` verhaelt sich der Agent wie bisher (keine
CORS-Kopfzeilen).

## Bauen

Erfordert Rust mit der GNU-Toolchain (keine Visual-Studio-Bauwerkzeuge
noetig):

```
cd "PC Agent Rust"
cargo test          # Einheitstests
cargo build --release
```

Ergebnis: `target\release\pc-agent.exe`. `start.bat` kopiert die EXE
zusaetzlich als `pc-agent.exe` in diesen Ordner und startet sie von dort.

Die von rustup mitgelieferte GNU-Toolchain enthaelt keinen GNU-Assembler
(`as.exe`). `windows-sys` wuerde fuer `raw-dylib` aber `dlltool` benoetigen.
Deshalb patcht `patches/windows-link` die Link-Deklarationen auf klassische
Import-Bibliotheken; `build.rs` legt dafuer die passenden Alias-Dateien im
Build-Ordner an. Das ist nur fuer `x86_64-pc-windows-gnu` aktiv.

## Starten

- `start.bat` baut mit Cargo den aktuellen Quellstand (Cargo ueberspringt
  unveraenderte Builds), ersetzt danach sicher die EXE und startet sie.
  Ohne Cargo wird eine vorhandene `pc-agent.exe` verwendet.
- Standardstart: Desktop-Symbol **„PC Steuerung"** (Desktop-App: Fenster + Tray in einer
  EXE). Ohne App: `..\scripts\start-agent.bat` (Agent + PowerShell-Tray).
- Der Agent schreibt Zugangsdaten, Token, Geraeteeinstellungen und Log nach
  `%LOCALAPPDATA%\PC Steuerung`.

## Installer und Handy-Setup

Der Inno-Setup-Installer braucht einmalig Administratorrechte (UAC,
`PrivilegesRequired=admin`) und installiert nach
`%LOCALAPPDATA%\Programs\PC Steuerung` `pc-agent.exe` **und** `pc-mini-agent.exe`.
Er registriert den Windows-Dienst `pc-mini-agent` (LocalSystem, Starttyp
automatic, `pc-mini-agent.exe --service`, ab dem Boot/vor der Anmeldung),
richtet `HKLM\SOFTWARE\PC Steuerung` mit `DataDir`, `User` und `InstallDir` ein
und entfernt den alten HKCU-Run `PCMiniAgent`. Der Agent wird über die
Desktop-App oder den Mini-Agenten gestartet. Die Desktop-App selbst hat keinen
Autostart-Eintrag.

Mit Inno Setup 6/7:

```
powershell -ExecutionPolicy Bypass -File .\installer\build-installer.ps1
```

Der Build erstellt den Installer gemäß den Versionsangaben des Projekts. Nach der Installation
oeffnet der Assistent die Web-Einrichtung. Der QR-Code uebertraegt PC-Name,
LAN-IP, Port und – falls im PC-Setup hinterlegt – die WoL-MAC; Zugangsdaten
bleiben ausserhalb des Codes. In der Android-App `QR-Code vom PC scannen`
waehlen und danach das Login eintragen.

## Tray-Steuerung (Taskleiste)

`..\scripts\start-tray.bat` oeffnet das Tray-Symbol (Notfallweg; die Desktop-App
bringt ihr eigenes Tray-Symbol mit). Doppelklick oeffnet die Web-UI;
das Kontextmenue kann den Agenten starten oder stoppen und den Browser
oeffnen. Gruen = laeuft, grau = gestoppt, orange = Port belegt.

## Start bei der Anmeldung

Die Desktop-App startet **nicht** automatisch mit Windows; die frühere Aufgabe
`\\PC Steuerung Tray` bleibt deaktiviert.

Der schlanke **Mini-Agent** laeuft dagegen dauerhaft als Windows-Dienst
`pc-mini-agent` (LocalSystem, Starttyp automatic, `pc-mini-agent.exe --service`)
ab dem Boot und damit vor der Windows-Anmeldung. Der Installer registriert ihn
mit einmaliger UAC-Bestaetigung; der alte HKCU-Run `PCMiniAgent` wird entfernt
und bleibt nur Fallback fuer Dev/Portable ohne Dienst. Er lauscht
standardmaessig nur auf `127.0.0.1:8001` (im LAN per Checkbox „Mini-Agent im LAN
erreichbar") und startet `pc-agent.exe` in der angemeldeten Benutzersitzung
(nie als SYSTEM):

- einmalig je neuer Anmeldung, wenn `ServiceAutoStart` in
  `desktop-settings.json` gesetzt ist (Checkbox „Service mit Windows starten",
  Standard an), oder
- auf Anforderung von Desktop-App/Android (`POST /mini/start-main`; vor dem
  Login HTTP 409).

Vor dem Login sind `/mini/ping` und `/wake` erreichbar.

Ein bewusst gestoppter Service bleibt aus, bis er manuell oder beim naechsten
Anmelden wieder startet. Die Web-UI hat ihren eigenen Zustand in `webui.json`;
Service-Start/-Stop aendert ihn nicht. `scripts\start-agent.bat` und
`scripts\start-tray.bat` bleiben Notfallwege. Die schmale Aufgabe
`\PC Agent WoL` dient ausschliesslich dem One-Shot-Auto-Login nach Wake-on-LAN
(siehe ADR-002), nicht dem Agent-Autostart.

## Umgebungsvariablen

- `PC_AGENT_TOKEN`           Fallback-Schutz, wenn keine Zugangsdaten existieren.
- `PC_WOL_BROADCAST`         Broadcast-Ziel fuer `/wake` (Standard 192.168.1.255).
- `PC_AGENT_PORT`            Optionaler Port (Standard 8000), z. B. fuer Tests.
- `PC_AGENT_BIND`            Bind-Adresse (Standard `0.0.0.0`): `127.0.0.1` = nur PC,
                              eigene IP = nur dieses Interface.
- `PC_AGENT_WEBUI`           `0` startet mit ausgeschalteter Web-UI; die API bleibt
                              aktiv. Gilt nur als Startwert, solange `webui.json`
                              im Datenordner fehlt. Laufzeit: `POST /webui?enabled=0|1`
                              (admin) schreibt `webui.json`; Service-Start/-Stop
                              aendert den Zustand nicht.
- `PC_AGENT_MINI_PORT`       Port des Mini-Agenten (Standard 8001).
- `PC_AGENT_MINI_BIND`       Bind-Adresse des Mini-Agenten (Standard `127.0.0.1`;
                              ohne Env gilt `MiniLan` aus `desktop-settings.json`,
                              `0.0.0.0` nur bewusst fuer LAN-Zugriff).
- `PC_AGENT_DATA`            Optionaler Datenordner (absolut oder relativ zur EXE).
- `PC_AGENT_CORS`            Komma-getrennte Origins, die die Geräteliste im
                              Browser lesen darf (z. B. `http://192.168.x.x:8000`).
                             Leer = kein CORS (Standard).

## Wake & Login (One-Shot-Auto-Login)

`GET/POST /auto-logon` ermöglicht optional einen einmaligen Windows-Login nach
Wake-on-LAN. Das Vormerken erfordert Admin-Rechte, die Kopfzeile
`X-Allow-Insecure-Autologon: 1`, den eingerichteten Task `\\PC Agent WoL` und
läuft nur von localhost (`127.0.0.1`/`::1`); Aufrufe aus dem LAN beantwortet der
Agent mit 403. `GET /auto-logon` bleibt wie bisher erreichbar und liefert nie
das Kennwort. Registry und `.reg`-Datei werden echt geschrieben. Das Kennwort
wird unverschlüsselt per HTTP (kein TLS) lokal an den Agenten übertragen; die
Task-Einrichtung erfolgt einmalig per UAC in der Web-UI am PC. Details und
Grenzen stehen in `SECURITY.md` und
`docs/decisions/ADR-002-windows-auto-logon.md`.

## Hinweise

- Windows-Firewall: beim ersten Start einmalig Netzwerkzugriff erlauben
  (private Netzwerke), damit das Handy den Agent erreicht.
- Echtbetrieb: Der Agent fuehrt Aktionen immer echt aus; einen Simulationsmodus
  gibt es nicht mehr. Herunterfahren, Ruhezustand, Energieplan, WoL und
  Auto-Login nur bewusst und mit ausdruecklicher Rueckfrage ausloesen.
- `target/`, `agent.log*`, `token.json`, `device.json` und `credentials.json`
  sind ignoriert und duerfen nicht committet werden.

## Status

- Einheitstests: PBKDF2-Kompatibilitaetsvektor, Basic Auth (inkl. Rollen),
  MAC-Parsing, WoL-Paket, Log-Format/Rotation, Query-Validierung, Ringpuffer,
  CORS-Allowlist.
- Integrationstests (`tests/http_endpoints.rs`): Sie starten die gebaute EXE mit
  isoliertem Datenordner und pruefen nur lesende Endpunkte sowie Validierungs-
  und Auth-Fehler (u. a. Status ohne `simulate`-Feld, entferntes `/mode`,
  ungueltiger Shutdown-Delay); echte Aktionen werden nicht ausgeloest.
- Phase 3 geprueft: `/events/stream` liefert `state` alle 2 s und `event`
  sofort; `viewer` bekommt 403 auf `/shutdown`, `/users` und DELETE, `admin`
  200; CORS-Preflight und -Kopfzeilen nur fuer erlaubte Origins.
- Phase 4 geprueft: Unit-Tests fuer Zeitparsing, Wochentage, `last_run`,
  `next_run`, Validierung und Journal; Live-Test auf
  Port 8123: Routine in der aktuellen
  Minute feuert innerhalb von 10 s (Ereignis `routine`), `next_in` zeigt den
  Folgetag, `POST /routines/{id}/run` fuehrt manuell aus, ungueltige Zeit -> 422,
  Loeschen -> 200, zweites Loeschen -> 404, POST ohne CSRF-Kopfzeile -> 403.
