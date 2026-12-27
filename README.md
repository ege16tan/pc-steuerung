# PC Steuerung

[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)
[![Rust](https://img.shields.io/badge/agent-Rust-orange)](PC%20Agent%20Rust)
[![.NET 8](https://img.shields.io/badge/desktop-.NET%208-512BD4)](Desktop%20App)
[![Kotlin](https://img.shields.io/badge/android-Kotlin-7F52FF)](Android%20App)

> Steuere deinen Windows-PC bequem vom Android-Handy im Heimnetz – Einschalten,
> Herunterfahren, Ruhezustand, Energieplan und Status.

![Platform](https://img.shields.io/badge/platform-Windows-0078D6)
![Rust](https://img.shields.io/badge/rust-1.75%2B-000000)
![Kotlin](https://img.shields.io/badge/kotlin-2.3-7F52FF)
![Android](https://img.shields.io/badge/android-8.0%2B-3DDC84)
![License](https://img.shields.io/badge/license-MIT-green)

## Features

| Funktion | Beschreibung |
|---|---|
| 🔌 **Einschalten** | Wake-on-LAN per Magic Packet – direkt vom Handy |
| 🔓 **Wake & Login** | Auf Wunsch meldet sich Windows nach dem Wecken einmalig selbst an – Vormerken am laufenden PC, danach ist der Sperrbildschirm wieder normal (ADR-002) |
| ⏻ **Herunterfahren** | Mit einstellbarer Verzögerung und Bestätigungsdialog |
| ❌ **Abbrechen** | Ein geplantes Herunterfahren stoppen |
| 🌙 **Ruhezustand** | PC in den Hibernate-Modus schicken |
| ⚡ **Energieplan** | Höchstleistung, Ausbalanciert oder Energiesparen |
| 📊 **Status** | PC an/aus, aktiver Plan und Live-Countdown (grün/gelb/rot) |
| ⏱️ **Timer** | Herunterfahren in 1, 2, 4 oder 8 Stunden – oder eigene Zeit |
| 🎮 **Game Optimization** | PC-App auf Knopfdruck: Spiele scannen, Energieplan hoch, Hintergrund-Apps zu, RAM frei (kein Auto-Start) |
| 🧩 **PC-Apps** | Unter **Mehr → PC-Apps** schaltest du die festen Apps wie System-Monitor und Steam + Millennium ein/aus und stellst **Auto-Start beim Dienststart** ein. Ist der PC-Dienst aus, sind alle Apps aus; ein manuelles Ausschalten bleibt bis zum nächsten Dienststart oder manuellen Einschalten. |
| 🎮 **Steam + Millennium** | Erkennt Steam, Millennium und aktive Downloads samt Spielname über den Agenten (`GET /steam`) – Steam selbst wird dabei nicht angefasst |
| 🧱 **Kachel-Start** | Startbildschirm als Kachel-Raster mit Kurzstatus: jede Kachel öffnet ihre eigene Aktionsseite |
| 🔔 **Live-Benachrichtigung** | Laufender Steam-Download mit Spielname, Shutdown-Countdown mit „Abbrechen“ und Startphase – auf Android 16 als Live Update mit Statusleisten-Chip, sonst als laufende Karte (Samsung Now Bar) |
| 🚀 **App-Shortcuts** | Einschalten/Herunterfahren per Long-Press aufs App-Symbol |
| Darstellung | Hell, Dunkel oder System – Farben blenden weich über (Crossfade) |
| ⬆️ **App-Update** | Neue Version in den Einstellungen über GitHub Releases laden und per Android oder Shizuku installieren |
| 🖥️ **Web-Oberfläche** | Status, Steuerung und Ereignis-Log im Browser |
| 📝 **Verlauf** | Dauerhafte Logdatei mit Datum/Uhrzeit – einsehbar in App und Web |
| 🪟 **Desktop-App** | Fenster und Tray-Symbol in einer EXE; Agent starten/stoppen und Status sehen |
| 🔐 **Login** | Benutzername/Passwort (Basic Auth) für LAN-Zugriffe |
| 📦 **Windows-Installer** | Agenten und Mini-Agent-Dienst installieren (einmalig UAC) |
| 📷 **QR-Einrichtung** | PC-Adresse auf dem Bildschirm zeigen und in Android scannen |

## Screenshots

Web-UI im Browser – dunkel/hell, auf Desktop, Tablet und Handy (Stand 19.12.2026):

| Übersicht (Desktop, dunkel) | Übersicht (Desktop, hell) |
|---|---|
| ![Web-UI Übersicht Desktop dunkel](docs/screenshots/webui-desktop-dark-overview.png) | ![Web-UI Übersicht Desktop hell](docs/screenshots/webui-desktop-light-overview.png) |

| Systemwerte | Warnungen & Regeln |
|---|---|
| ![Web-UI Systemwerte](docs/screenshots/webui-desktop-dark-system.png) | ![Web-UI Warnungen und Regeln](docs/screenshots/webui-desktop-dark-warnings.png) |

| PC-Apps-Detail mit Live-Ausgabe | Tablet-Übersicht |
|---|---|
| ![Web-UI Plugin-Detail](docs/screenshots/webui-desktop-dark-plugin-detail.png) | ![Web-UI Übersicht Tablet dunkel](docs/screenshots/webui-tablet-dark-overview.png) |

| Handy (dunkel) | Handy (hell) |
|---|---|
| ![Web-UI Übersicht Handy dunkel](docs/screenshots/webui-phone-dark-overview.png) | ![Web-UI Übersicht Handy hell](docs/screenshots/webui-phone-light-overview.png) |

## Architektur

```
┌──────────────────┐        HTTP + Basic Auth        ┌──────────────────────┐
│   Android-App    │ ──────────────────────────────► │   PC-Agent           │
│  (Kotlin/Compose)│                                 │  Rust (einzelne EXE) │
└────────┬─────────┘                                 └──────────┬───────────┘
         │                                                      │
         │ Wake-on-LAN Magic Packet (UDP-Broadcast)             │ localhost
         ▼                                                      ▼
   Netzwerkkarte des PCs                              Web-UI & Desktop-App (PC)
```

## Voraussetzungen

- **Windows 10/11** (PC)
- **Android 8.0+** (minSdk 26)
- PC und Handy im **selben Heimnetz**
- Für Wake-on-LAN: **Ethernet** empfohlen, WoL im BIOS/UEFI und in der
  Netzwerkkarte aktiviert

## Schnellstart

### 1. Desktop-App starten

```powershell
powershell -ExecutionPolicy Bypass -File "Desktop App\build.ps1"   # einmalig bauen
dist\PC Steuerung.exe                                              # oder: Desktop-Symbol
```

Die App zeigt **Fenster und Tray-Symbol aus einer EXE**: Status (gelb „wird gestartet",
grün „läuft", grau „gestoppt", rot bei Fehlern), Service starten/stoppen, ein
kombinierter Herunterfahren/Abbrechen-Knopf, Ruhezustand, eine getrennt schaltbare
Web-UI, den Mini-Agenten und Beenden.
Das X versteckt nur ins Tray. Der Watchdog startet `pc-agent.exe` automatisch,
solange die App läuft; die Desktop-App selbst startet **nicht** mit Windows.

**Mini-Agent (Windows-Dienst) + Service-Autostart:** Der Installer richtet mit
einmaliger UAC-Bestätigung den Windows-Dienst `pc-mini-agent` ein (LocalSystem,
Starttyp automatisch, `pc-mini-agent.exe --service`). Er läuft ab dem Boot und
damit vor der Windows-Anmeldung; vor dem Login sind `/mini/ping` und `/wake`
erreichbar, `/mini/start-main` antwortet dann mit HTTP 409. Der Dienst startet
`pc-agent.exe` in der angemeldeten Benutzersitzung. Mit der Checkbox **„Service
mit Windows starten (Anmeldung)"** (standardmässig an) startet er den Service
beim Anmelden einmalig; ein bewusst geschlossener Service bleibt aus. Ohne Dienst
(Dev/Portable) bleibt der alte HKCU-Run `PCMiniAgent` als Fallback. Die Checkbox
**„Mini-Agent im LAN erreichbar (Port 8001)"** öffnet ihn zusätzlich fürs Handy
(schreibende Aufrufe brauchen eine Admin-Anmeldung aus der Web-UI).

**Handy: Service starten/schließen:** Die Android-App fragt den Mini-Agenten nur,
solange sie sichtbar ist. Auf der Steuerungs-Seite gibt es die Karte
**„PC-Service"**: „Service schließen" beendet `pc-agent.exe`, „Service starten"
(oder die App neu öffnen) holt ihn zurück. Der Mini-Agent läuft weiter.

**Web-UI getrennt vom Service:** Der Knopf **„Web-UI ausschalten"** schaltet nur
`/`, `/app.css` und `/app.js` ab; Status-API, Handy und Desktop laufen weiter.
Der Zustand liegt dauerhaft in `webui.json`; Service starten/stoppen ändert die
Web-UI nicht (bei gestopptem Service ist sie logischerweise nicht erreichbar).
Vor der Ersteinrichtung ist Abschalten gesperrt, weil die Web-UI die Setup-Seite ist.
Voraussetzung: .NET 8 Desktop-Runtime (`build.ps1 -SelfContained` baut ohne).

Danach **`http://localhost:8000/`** öffnen und einmalig **Benutzername + Passwort**
festlegen.

**Notfallweg ohne Desktop-App:** `scripts\start-agent.bat` (Agent + PowerShell-Tray),
`scripts\start-agent-debug.bat` (sichtbare Konsole + `agent.log` live),
`scripts\start-tray.bat` (nur Tray).

**Desktop-Symbol:** `scripts\create-desktop-shortcut.ps1` legt die Verknüpfung
„PC Steuerung" an – Ziel ist die Desktop-App (`dist\PC Steuerung.exe`), das Icon kommt
direkt aus der EXE. Das App-Icon selbst erzeugt `scripts\build-icon.ps1` aus den
Android-Vektoren (`assets\PC Steuerung.ico`).

Der Installer wird mit Inno Setup 6.3+ (oder 7) und `installer\build-installer.ps1`
gebaut (Version aus der Desktop-App, Ergebnis `dist\PC-Steuerung-Setup-<version>.exe`).
Er braucht einmalig Administratorrechte (UAC) und installiert nach
`%LOCALAPPDATA%\Programs\PC Steuerung` (Desktop-App, `pc-agent.exe`,
`pc-mini-agent.exe`). Dabei registriert er den Windows-Dienst `pc-mini-agent`
(LocalSystem, Starttyp automatisch, `pc-mini-agent.exe --service`), richtet
`HKLM\SOFTWARE\PC Steuerung` ein und entfernt den alten HKCU-Run `PCMiniAgent`;
das Desktop-Symbol ist optional. Der Installer ist **updatefähig**: Eine neue
Setup-Datei einfach über die bestehende Installation laufen lassen – laufende
App, Service und Mini-Agent werden beendet, der Datenordner mit Zugangsdaten,
Einstellungen, Routinen und PC-Apps bleibt erhalten, danach startet die App
wieder. Bei der Deinstallation fragt das Setup, ob der Datenordner gelöscht werden
soll (Standard: Nein). Einen In-App-Updater der Desktop-App gibt es bewusst nicht.

Danach in Android „QR-Code vom PC scannen“ wählen. Der QR-Code enthält PC-Name,
IP, Port und – falls im PC-Setup hinterlegt – die WoL-MAC; Zugangsdaten werden
nie übertragen.

Optionaler Notfallweg:

```powershell
# Firewall (als Administrator)
netsh advfirewall firewall add rule name="PC Agent 8000" dir=in action=allow protocol=TCP localport=8000 remoteip=localsubnet profile=private

# PowerShell-Tray starten (Notfallweg; die Desktop-App hat ein eigenes Tray)
scripts\start-tray.bat
```

Mehr Details: [`PC Agent Rust/README.md`](PC%20Agent%20Rust/README.md)

Die Python-Version wurde eingestellt und liegt nur noch im
[Archiv-Repo](https://github.com/ege16tan/pc-steuerung-python).

### 2. Android-App installieren

```powershell
cd "Android App"
gradlew.bat assembleDebug
```

Die APK liegt danach unter `app/build/outputs/apk/debug/app-debug.apk`.

In der App eintragen:

- IP des PCs (z. B. `192.168.x.x`)
- Port (`8000`)
- Benutzername + Passwort (wie in der Web-Oberfläche angelegt)
- Wake-on-LAN ist optional: Die MAC-Adresse kann aus dem QR-Code übernommen,
  automatisch vom PC geholt oder manuell eingetragen werden.
- Broadcast-Adresse (optional, Standard `255.255.255.255`)

### App aktualisieren

Unter Einstellungen → App-Update kann die App das neueste stabile GitHub
Release prüfen und die APK laden. Zur Installation stehen der Android-
Systemdialog (mit einmaliger Freigabe für unbekannte Apps) und Shizuku bereit.
Shizuku muss laufen und der App ausdrücklich autorisiert werden.

## API (Auszug)

| Methode | Pfad | Wirkung |
|---|---|---|
| GET | `/status` | online, Energieplan, laufendes Herunterfahren |
| POST | `/shutdown?delay=60` | Herunterfahren in `delay` Sekunden |
| POST | `/abort` | laufendes Herunterfahren abbrechen |
| POST | `/hibernate` | Ruhezustand |
| POST | `/power-plan?name=high\|balanced\|saver` | Energieplan wechseln |
| POST | `/wake?mac=AA:BB:CC:DD:EE:FF&port=9` | Magic Packet senden |
| GET | `/auto-logon` | Auto-Login-Status (nie das Passwort) |
| POST | `/auto-logon` | Auto-Login vormerken/aufheben (nur localhost, `admin` + `X-Allow-Insecure-Autologon: 1`) |
| GET | `/events` | letzte 50 Kommandos (mit Datum/Uhrzeit) |
| GET | `/log?lines=200` | letzte Zeilen der Logdatei (Klartext) |
| GET | `/setup-status` | ob Zugangsdaten noch fehlen |
| GET | `/pairing-info` | PC-Name, LAN-IP und Port für die Einrichtung |
| GET | `/pairing-qr.svg` | QR-Code ohne Zugangsdaten |
| POST | `/setup` | Zugangsdaten anlegen (nur localhost) |

Home Assistant und Tasker lassen sich über dieselbe HTTP-API anbinden (REST-Sensoren,
REST-Commands, Tasker-HTTP-Request) – ohne Add-on oder Cloud. Anleitung:
[Home Assistant und Tasker einbinden](docs/integration-home-assistant-tasker.md),
kopierfertiges Paket: [`docs/integration/home-assistant-package.yaml`](docs/integration/home-assistant-package.yaml).

## Sicherheit

- **Basic Auth** für alle LAN-Zugriffe; Passwort nur als **PBKDF2-Hash**
  (`%LOCALAPPDATA%\PC Steuerung\credentials.json`, wird nicht committet)
- **Localhost** (PC selbst) ist ohne Login erreichbar – für Desktop-App und Web-UI
- Firewall-Regel auf `LocalSubnet` beschränken
- **Nicht ins Internet freigeben** (HTTP, nur fürs Heimnetz gedacht)
- **Wake & Login** (Auto-Login) gibt es nur bewusst: Vormerken und
  Task-Einrichtung gehen nur lokal am PC über localhost (LAN-Aufrufe lehnt der
  Agent mit 403 ab). Das Windows-Passwort geht unverschlüsselt per HTTP (kein
  TLS) an den Agenten auf demselben PC und liegt bis zum Import kurzzeitig in
  einer `.reg`. Den Task `\PC Agent WoL` richtet man einmalig per UAC in der
  Web-UI ein. Details in [SECURITY.md](SECURITY.md) und
  [ADR-002](docs/decisions/ADR-002-windows-auto-logon.md)
- **Echtbetrieb:** Es gibt keinen Simulationsmodus; alle Aktionen wie
  Herunterfahren, Ruhezustand, Registry-Änderungen, Wake-on-LAN und Auto-Login
  wirken echt. Vorsicht bei destruktiven Systemaktionen – nie ohne ausdrückliche
  Rückfrage auf dem echten PC ausführen; Tests nutzen isolierte Datenordner und
  nur lesende/Validierungsaufrufe.

## Projektstruktur

```
Desktop App/     WinForms-App: Fenster + Tray in einer EXE (dist\PC Steuerung.exe)
Android App/     Kotlin-/Jetpack-Compose-App (ohne Homescreen-Widget)
PC Agent Rust/   Rust-Agent (einzelne EXE), Web-UI und Plugin-System
scripts/         Start-/Notfallskripte, Icon-, Prüf- und Desktop-Helfer
assets/          Icons (PC Steuerung.ico aus scripts\build-icon.ps1)
installer/       Inno-Setup-Skript und Build-/Setup-Helfer
docs/            Technik (architecture/, decisions/), Planung und Releases
```

## Credits

Genutzte Bibliotheken, Tools und Agent-Skills sind in [CREDITS.md](CREDITS.md)
mit Quelle und Zweck aufgeführt. Danke an die jeweiligen Autorinnen und Autoren.

## Roadmap

Geplante Erweiterungen stehen in [ROADMAP.md](ROADMAP.md).

## Entwicklungsstand & Sicherheit

Die Komponenten werden unabhängig versioniert und können unterschiedliche
Versionsnummern tragen. Der Agent läuft immer im Echtbetrieb – Aktionen sind echt;
Vorsicht bei destruktiven Systemaktionen. Vor Netzwerkbetrieb Sicherheitsregeln
und Hinweise in [SECURITY.md](SECURITY.md) beachten.

## Sicherheit vor dem Push

Ein **Pre-Push-Hook** und eine **GitHub Action** prüfen bei jedem Push:

- keine Zugangsdaten (`credentials.json`, `.env`, Keys/Zertifikate)
- keine Build-Artefakte (`build/`, `.gradle/`, `target/`, APKs)
- keine offensichtlichen Secrets (GitHub-Tokens, AWS-Keys, Private Keys)
- keine Dateien über 10 MB

Einmalig aktivieren:

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\install-hooks.ps1
```

Manuell prüfen: `bash scripts/check-sensitive.sh`  
Umgehen (nicht empfohlen): `git push --no-verify`

## Lizenz

[MIT](LICENSE) – frei nutzbar, änderbar und teilbar.

## Haftungsausschluss

Nutzung auf eigene Gefahr. Das Projekt ist für den Betrieb im eigenen Heimnetz
gedacht und nicht für den Zugriff aus dem Internet ausgelegt.
