# Mini-Agent, Service-Autostart und Android

Kurze Uebersicht der Komponenten, die seit 15.12.2026 zusammenspielen.

## Komponenten

| Teil | Aufgabe |
|---|---|
| `pc-mini-agent.exe` (`src/bin/mini-agent.rs`) | Dauerlaeufer, Port 8001, startet/stoppt `pc-agent.exe`, kennt WoL. Liest `desktop-settings.json`. |
| `pc-agent.exe` (`PC Agent Rust`) | Service/API/Web-UI. Web-UI-Zustand liegt in `<Datenordner>\webui.json`. |
| Desktop-App | Fenster + Tray; Checkboxen „Mini-Agent im LAN erreichbar“, „Service mit Windows starten“, „Mini-Agent mit Windows starten“; Watchdog. |
| Android-App | Spricht den Mini-Agenten nur im Vordergrund an (`repeatOnLifecycle(STARTED)`). |

## Autostart bei der Windows-Anmeldung

1. Windows startet `pc-mini-agent.exe` ueber `HKCU\...\Run` (`PCMiniAgent`,
   Standard an).
2. Ist `ServiceAutoStart` in `desktop-settings.json` gesetzt (Standard an),
   ruft der Mini-Agent einmalig seine `start_main`-Logik auf:
   `PC_AGENT_SIMULATE=0`, `PC_AGENT_BIND` aus `BindAddress`, kein
   `PC_AGENT_WEBUI` (die Web-UI liest `webui.json`).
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
- Remote-Schreibzugriffe (`start-main`, `stop-main`, `wake`) brauchen eine
  `admin`-Anmeldung aus `credentials.json`; ohne Zugangsdaten werden sie
  abgelehnt.
- `GET /mini/ping` ist ohne Login lesbar (Version, `main_running`, Port,
  letzter Stopp) – bewusst, damit die App den Zustand erkennen kann.
