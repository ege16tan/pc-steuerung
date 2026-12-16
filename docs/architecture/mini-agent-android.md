# Mini-Agent, Service-Autostart und Android

Kurze Uebersicht der Komponenten, die seit 15.12.2026 zusammenspielen.

## Komponenten

| Teil | Aufgabe |
|---|---|
| `pc-mini-agent.exe` (`src/bin/mini-agent.rs`) | Dauerlaeufer, Port 8001, startet/stoppt `pc-agent.exe`, kennt WoL. Regulaer Windows-Dienst `pc-mini-agent` (LocalSystem, automatic); ohne `--service` weiterhin Benutzerprozess (Dev/Portable). Liest `desktop-settings.json`. |
| `pc-agent.exe` (`PC Agent Rust`) | Service/API/Web-UI. Web-UI-Zustand liegt in `<Datenordner>\webui.json`. |
| Desktop-App | Fenster + Tray; Checkboxen „Mini-Agent im LAN erreichbar“, „Service mit Windows starten“, „Mini-Agent mit Windows starten“; Watchdog. |
| Android-App | Spricht den Mini-Agenten nur im Vordergrund an (`repeatOnLifecycle(STARTED)`). |

## Windows-Dienst `pc-mini-agent` (ab 16.12.2026)

- Der Installer registriert `pc-mini-agent.exe --service` als Dienst
  `pc-mini-agent` (Anzeigename „PC Steuerung Mini-Agent“, Starttyp `automatic`,
  Konto `LocalSystem`) und startet ihn. Der Dienst laeuft ab dem Boot und vor
  jeder Benutzeranmeldung.
- **Schon vor dem Login** funktionieren `GET /mini/ping` (`main_running=false`,
  zusaetzlich `service:true`) und `POST /wake` (Broadcast braucht keine Session).
  `POST /mini/start-main` antwortet ohne angemeldeten Benutzer mit HTTP 409 und
  `{"ok":false,"started":false,"detail":"..."}` und startet nichts.
- **Dienstkonfiguration** liegt maschinenweit unter `HKLM\SOFTWARE\PC Steuerung`:
  `DataDir` (Datenordner des installierenden Benutzers, Standard
  `%LOCALAPPDATA%\PC Steuerung`), `User` (`DOMAIN\User`) und `InstallDir`.
  Der Dienst nutzt `DataDir` fuer `mini-agent.log`, `desktop-settings.json` und
  `credentials.json`; als SYSTEM ist der Benutzerordner lesbar. Der Log-Pfad
  funktioniert damit auch ohne Anmeldung.
- **pc-agent.exe starten:** Der Dienst ermittelt die aktive Konsolensitzung mit
  angemeldetem Benutzer (`WTSGetActiveConsoleSessionId` + `WTSQueryUserToken`)
  und startet `pc-agent.exe` mit `CreateProcessAsUserW` in `winsta0\default`,
  `CREATE_NO_WINDOW`, Benutzer-Umgebungsblock (korrektes `LOCALAPPDATA`,
  `USERPROFILE`, HKCU) und `PC_AGENT_PORT=8000`, `PC_AGENT_SIMULATE=0`,
  `PC_AGENT_BIND` aus `BindAddress` bzw. `?bind=`, kein `PC_AGENT_WEBUI`.
  Nur wenn der konfigurierte `DataDir` vom Benutzer-Datenordner abweicht, geht
  zusaetzlich `PC_AGENT_DATA` mit. Der grosse Agent laeuft nie als SYSTEM.
- **Autostart:** Ist `ServiceAutoStart` in `desktop-settings.json` gesetzt
  (Standard an), startet der Dienst pc-agent einmalig beim Dienststart (wenn
  bereits eine Sitzung angemeldet ist) und einmalig bei jeder neuen Anmeldung
  (Polling alle ~25 ms ueber die Sitzungserkennung). Ein bewusst gestoppter
  Service bleibt aus (kein periodisches Nachstarten); ein bereits laufender
  pc-agent wird nicht doppelt gestartet.
- **MiniLan ohne Adminrechte:** Der Dienst beobachtet `desktop-settings.json`
  (mtime, ~25 ms Takt). Aendert der Benutzer die Checkbox, droppt der Dienst den
  alten Listener und bindet neu (`MiniLan=true` -> `0.0.0.0`, sonst
  `127.0.0.1`). `PC_AGENT_MINI_BIND` gilt nur im Konsolenmodus. Schlaegt das
  Binden kurzzeitig fehl (z. B. TIME_WAIT), versucht er es weiter.
- **Stop:** Der Control-Handler setzt ein Stop-Flag; die Dienstschleife
  schliesst den Listener, meldet `STOP_PENDING` und danach `STOPPED`.
- **Desktop-App:** Antwortet `/mini/ping`, aber laeuft kein
  `pc-mini-agent.exe` in der eigenen Sitzung, ist der Dienst aktiv.
  `EnsureMiniAsync` liefert dann einfach ok; `StopMini`/der MiniLan-Neustart
  werden nicht auf den Dienst angewandt. Ohne installierten Dienst (Dev/
  Portable) bleibt der bisherige Benutzerprozess-Weg inklusive HKCU-Run
  `PCMiniAgent` als Fallback.

## Autostart (Fallback ohne Dienst)

1. Ohne Dienst startet Windows `pc-mini-agent.exe` ueber `HKCU\...\Run`
   (`PCMiniAgent`). Der Installer entfernt diesen Alt-Eintrag bei der
   Installation/Deinstallation; gesetzt wird er nur noch vom
   Benutzerprozess-Fallback der Desktop-App.
2. Ist `ServiceAutoStart` in `desktop-settings.json` gesetzt (Standard an),
   ruft der Mini-Agent einmalig seine `start_main`-Logik auf.
3. Danach startet er nichts mehr von selbst. „Service schliessen“ (Desktop oder
   Handy) bleibt wirksam, bis der Service manuell oder beim naechsten Anmelden
   wieder gestartet wird.

Die Desktop-App selbst hat weiterhin keinen Autostart. Wird sie geoeffnet,
sichert sie wie bisher Mini-Agent und Service per Watchdog ab.

## Android-Ablauf (nur solange die App offen ist)

- Profilfeld `Profile.miniPort` (Standard `8001`, leer = aus).
- Status-Schleife (nur `STARTED`): `GET /status` (Service) und
  `GET <host>:<miniPort>/mini/ping` (Mini-Agent, kurze Timeouts).
- App offen, Service aus, Mini-Agent bereit: einmalig `POST /mini/start-main`
  (Einstellung „Service automatisch starten“, Default an) mit Basic-Auth des
  Profils und `X-PC-Steuerung: 1`; danach schnelleres Polling, bis der Service
  antwortet.
- Steuerungs-Seite:
  - **PC-Service**: „Service starten“ / „Service schliessen“ (Bestaetigung).
    Schliessen sperrt den Auto-Start bis zum Verlassen/Neuoeffnen der App.
  - **Web-UI**: eigener Schalter `POST /webui?enabled=0|1` und „Im Browser
    oeffnen“; unabhaengig vom Service (nur bei laufendem Service schaltbar).
- Verlaesst man die App (`STOPPED`), endet die Schleife; es gibt keine
  Hintergrundverbindung und `LiveStatusService` fragt den Mini-Agenten nie.

## Watchdog der Desktop-App und Fremd-Stopp

Stoppt das Handy den Service ueber `/mini/stop-main`, merkt sich der Mini-Agent
Zeitpunkt und Quelle (`last_stop_seconds`, `last_stop_remote` in `/mini/ping`).
Sieht die Desktop-App den Uebergang „lief → gestoppt“ und meldet der Mini-Agent
einen frischen Remote-Stopp (≤ 30 s), setzt sie `_stopRequested` wie nach einem
eigenen Stopp und startet nicht neu. Laeuft der Service wieder (z. B. vom Handy
gestartet), ist der Watchdog wieder aktiv.

## Web-UI getrennt vom Service

- `webui.json` (`{"enabled":true|false}`) ist die einzige dauerhafte Quelle.
  Reihenfolge beim Start: Datei → `PC_AGENT_WEBUI` → an.
- Nur `POST /webui?enabled=0|1` schreibt die Datei (und ins Journal).
- Service-Start/-Stop (Desktop, Mini, Android) sendet kein `PC_AGENT_WEBUI` und
  aendert den Zustand nicht. Ist der Service aus, ist die Web-UI natuerlich
  nicht erreichbar; beim naechsten Start gilt wieder der gespeicherte Zustand.

## Sicherheit

- Mini-Agent standardmaessig nur `127.0.0.1`; LAN nur per Checkbox/`PC_AGENT_MINI_BIND`.
- Loopback-Erkennung gilt fuer `127.0.0.0/8` und `::1`; schreibende Aufrufe von
  localhost brauchen weiterhin `X-PC-Steuerung: 1`, entfernte eine `admin`-Anmeldung.
- Remote-Schreibzugriffe (`start-main`, `stop-main`, `wake`) brauchen eine
  `admin`-Anmeldung aus `credentials.json`; ohne Zugangsdaten werden sie
  abgelehnt.
- `GET /mini/ping` ist ohne Login lesbar (Version, `main_running`, Port,
  letzter Stopp, `service`) – bewusst, damit die App den Zustand erkennen kann.
- Dienstkonfiguration (`HKLM\SOFTWARE\PC Steuerung`) enthaelt nur Datenordner,
  Benutzername und Installationspfad, keine Zugangsdaten oder Tokens.
