# AGENTS.md

Kompakte Agenten-Anleitung für dieses Repository.

## Projekt

**PC Steuerung** – Lokale Heimnetz-Steuerung: Android-Handy als Fernbedienung für
einen Windows-PC (Wake-on-LAN, Herunterfahren, Abbrechen, Ruhezustand, Energieplan,
Status).

- `PC Agent Rust/` – Windows-Agent als einzelne Rust-EXE (einzige PC-Version).
- `Desktop App/` – WinForms-Desktop-App (.NET 8): Fenster + Tray-Symbol in **einer**
  EXE (`dist\PC Steuerung.exe`), startet/stoppt den Rust-Agenten per HTTP.
- `Android App/` – Kotlin/Jetpack Compose-Client, läuft auf dem Handy.
- **Autostart:** Der schlanke `pc-mini-agent.exe` (Port 8001, standardmaessig nur
  `127.0.0.1`, im LAN per Checkbox „Mini-Agent im LAN erreichbar“/`MiniLan`)
  laeuft als Windows-Dienst **`pc-mini-agent`** (LocalSystem, Starttyp automatic,
  `pc-mini-agent.exe --service`) ab dem Boot und damit **vor** der
  Windows-Anmeldung. Das Setup (erhoeht, UAC) registriert den Dienst und legt
  `HKLM\SOFTWARE\PC Steuerung` mit `DataDir`, `User` und `InstallDir` an; der
  alte HKCU-Run `PCMiniAgent` wird entfernt und bleibt nur Fallback fuer
  Dev/Portable ohne Dienst. Vor dem Login sind `/mini/ping` und `/wake`
  erreichbar; `/mini/start-main` antwortet dann mit HTTP 409 und startet nichts.
  Der grosse Agent `pc-agent.exe` wird in der aktiven Konsolensitzung als der
  angemeldete Benutzer gestartet (`WTSQueryUserToken` + `CreateProcessAsUserW`,
  nie als SYSTEM): (a) einmalig je neuer Anmeldung, wenn `ServiceAutoStart` in
  `desktop-settings.json` gesetzt ist (Checkbox „Service mit Windows starten“,
  Standard an) oder (b) auf Anforderung von Desktop-App/Android ueber
  `/mini/start-main`. Ein bewusst gestoppter Service bleibt aus (kein
  periodisches Nachstarten); beim naechsten Anmelden startet er wieder, solange
  `ServiceAutoStart` an ist. `MiniLan` aendert der Dienst ohne Neustart
  (beobachtet `desktop-settings.json` und bindet neu). Die Desktop-App selbst
  hat **keinen** Autostart. Die drei alten PowerShell-Aufgaben (`\PC Agent`,
  `\PC Steuerung Agent`, `\PC Steuerung Tray`) bleiben deaktiviert. Einzige
  weitere Ausnahme ist der schmale, in ADR-002 dokumentierte Task
  `\PC Agent WoL`: er startet **nicht** den Agenten, sondern importiert
  on-demand eine kurzlebige `.reg` fuer den One-Shot-Auto-Login.
- **Web-UI getrennt schaltbar:** `POST /webui?enabled=0|1` schaltet nur `/`,
  `/app.css` und `/app.js`; API, Handy und Desktop laufen weiter. Der Zustand
  liegt dauerhaft in `<Datenordner>\webui.json` und wird nur von `POST /webui`
  geaendert – Service-Start/Stop fasst die Web-UI also nicht an.
  `PC_AGENT_WEBUI` wirkt nur als Startwert, solange `webui.json` fehlt. Vor der
  Ersteinrichtung ist Abschalten gesperrt (die Web-UI ist die Setup-Seite).
- Die frühere Python-Version liegt archiviert unter
  https://github.com/ege16tan/pc-steuerung-python und wird nicht mehr gepflegt.
- **Dokumentation:** Einstieg ist `docs/README.md`; laufende Übersichten sind
  `README.md`, `ROADMAP.md`, `SECURITY.md` und `docs/planung-webui.md`. Historische
  Release-Notizen und ADRs bleiben unter `docs/`.

## Befehle

- **Desktop-App bauen:** `powershell -ExecutionPolicy Bypass -File "Desktop App\build.ps1"`
  → `dist\PC Steuerung.exe` plus `pc-agent.exe`, `pc-mini-agent.exe` und `pc-sensors.exe`
  (framework-abhängig, braucht .NET 8 Desktop-Runtime;
  `-SelfContained` für eine EXE ohne Runtime). Start per Desktop-Symbol; das Fenster
  zeigt Status, Start/Stop, Herunterfahren/Abbrechen, Ruhezustand, Web-UI, den
  Mini-Agenten und Beenden.
- **Release bauen:** `Android App` → `gradlew.bat assembleRelease` (braucht
  `app\keystore.properties` + `.jks`; ohne Keystore gibt es kein updatefähiges APK –
  genau das fehlte v0.13.0 zuerst) und `Desktop App\build.ps1`. Hochladen mit
  `gh release upload <tag> <datei> --repo ege16tan/pc-steuerung`; das APK **muss**
  `app-release.apk` heißen, weil der Android-In-App-Updater genau diesen Namen
  sucht. Desktop-Updates laufen **nicht** über die App, sondern über den Installer:
  `installer\build-installer.ps1` (Inno Setup 6.3+ oder 7) baut den aktuellen
  Stand inklusive `dist\PC-Steuerung-Setup-<version>.exe` (Version aus
  `Desktop App\PcSteuerung.App.csproj`). Update = neue Setup-Datei über die
  vorhandene Installation laufen lassen (gleiche AppId): App/Service/Mini-Agent
  werden beendet, der Datenordner bleibt erhalten, danach startet die App wieder.
  Einen In-App-Updater der Desktop-App gibt es bewusst nicht.
- **Debug/Notfall (alt, bleibt vorerst):** `scripts\start-agent.bat` (Agent + PowerShell-Tray),
  `scripts\start-agent-debug.bat` (sichtbare Konsole + `agent.log` live),
  `scripts\start-tray.bat`. Web-UI: `http://127.0.0.1:47821/`.
- Desktop-Symbol: `scripts\create-desktop-shortcut.ps1` legt „PC Steuerung" auf dem
  Desktop an (Ziel: die Desktop-App, kein PowerShell). Icon: `assets\app.ico` in der
  Desktop-App bzw. `scripts\build-icon.ps1` (rendert `assets\PC Steuerung.ico`).
- **Ablage:** Start-/Notfallskripte in `scripts/` (Agent-Manager greift auf
  `..\PC Agent Rust` zu), Icons in `assets/`, Technik-Doku in `docs/architecture/`
  und `docs/decisions/`, Planung in `docs/planung.md`, offene Web-UI-Punkte in
  `docs/planung-webui.md`, Kachel-Rework-Phasen in `docs/planung-kachel-rework.md`,
  Release-Notizen in `docs/releases/`.
- **Haupt-Port:** Standard ist `47821` (Web-UI `http://127.0.0.1:47821/`).
  Bestehende Installationen ohne `desktop-settings.json` (Datei `credentials.json`,
  `device.json` oder `token.json` vorhanden) behalten `8000`; `PC_AGENT_PORT`
  ueberschreibt den Port. `GET/POST /listener-settings` (nur lokal; POST nur
  `admin` mit CSRF) lesen bzw. setzen `BindAddress`/`MainPort` in
  `desktop-settings.json` – ein Neustart ist fuer die Uebernahme noetig
  (`restart_required` zeigt echte Abweichungen vom laufenden Server). Der
  Haupt-Port darf nicht gleich `PC_AGENT_MINI_PORT` (Default `8001`) sein.
- `PC_AGENT_TOKEN` (Fallback-Schutz, bleibt kompatibel; leer = Open-Modus nur bei localhost).
- `PC_AGENT_BIND` (Default `0.0.0.0`) = Bind-Adresse des Servers: `0.0.0.0` (LAN),
  `127.0.0.1` (nur PC) oder eine eigene gueltige IP. In der Desktop-App unter
  „Bind-Adresse" als Vorlage + Custom waehlbar; Aenderung startet den Service neu.
  `127.0.0.1` deaktiviert den LAN-Zugriff (Handy/Web-UI von fremden Geraeten).
- `PC_AGENT_WEBUI` (Default `1`) = Startwert fuer die Web-UI, solange es noch
  keine `webui.json` gibt (danach gewinnt die Datei). Zur Laufzeit
  `POST /webui?enabled=0|1` (nur `admin` mit CSRF).
- `PC_AGENT_MINI_PORT` (Default `8001`) und `PC_AGENT_MINI_BIND`
  (Default `127.0.0.1`) steuern den Mini-Agenten. Ohne Env gilt `MiniLan` aus
  `desktop-settings.json` (`true` -> `0.0.0.0`). Fuer LAN-Zugriff bewusst
  freigeben; schreibende Remote-Aufrufe brauchen dann eine `admin`-Anmeldung
  aus `credentials.json`.
- `PC_WOL_BROADCAST` (Default `255.255.255.255`) = Broadcast-Ziel für `/wake`
  (gilt für den Haupt- und den Mini-Agenten).
- `PC_AGENT_CORS` (Default leer) = Komma-getrennte Origins, die die Geräteliste im
  Browser lesen dürfen (z. B. `http://192.168.x.x:47821`). Leer = kein CORS; `*`
  gibt es bewusst nicht.
- Tray-Steuerung: `scripts\start-tray.bat` (Web-UI öffnen, Agent starten/stoppen).
  Nur eine Tray-Instanz gleichzeitig (Mutex `Local\PCSteuerungTray`).
- Push-Schutz: `scripts/check-sensitive.sh` (Pre-Push-Hook in `.githooks/`,
  aktivieren mit `scripts/install-hooks.ps1`); GitHub Actions prüft dasselbe.
- **Sicherheit:** Der Agent läuft immer im Echtbetrieb; einen Simulationsmodus gibt es nicht mehr. Aktionen (Herunterfahren, Ruhezustand, Registry, WoL, Auto-Login) sind echt: destruktive Systemaktionen nie auf dem echten PC ohne ausdrückliche Rückfrage; Tests dürfen keine echten Aktionen auslösen. Vor Netzwerkbetrieb und Veröffentlichung die Hinweise in `SECURITY.md` beachten.

## Architektur / Wichtige Fakten

- Endpunkte: `GET /status`, `GET /metrics`, `GET /sensors`, `POST /clean-memory`,
  `POST /shutdown?delay=`, `POST /abort`, `POST /hibernate`,
  `POST /power-plan`, `GET /power-plans`, `POST /power-plan/create`, `POST /wake?mac=&port=`, `GET /auto-logon`, `POST /auto-logon`,
  `POST /auto-logon/setup-task`,
  `GET /events`, `GET /log?lines=`,
  `GET /events/stream` (SSE), `GET /users`, `POST /users`, `DELETE /users/{user}`,
  `GET /routines`, `POST /routines`, `DELETE /routines/{id}`, `POST /routines/{id}/run`,
  `GET /routine-templates`,
  `GET /ping`, `GET /setup-status`, `GET /pairing-info`, `GET /pairing-qr.svg`,
  `POST /setup`, `GET /` (Web-UI-Gerüst),
  `GET /app.css`, `GET /app.js`, `GET /apps`, `GET /apps/data`,
  `GET /listener-settings`, `POST /listener-settings`, `POST /webui?enabled=`,
  `GET /plugins`, `POST /plugins/{id}/start?game=&auto=`, `POST /plugins/{id}/stop`,
  `POST /plugins/{id}/autostart?enabled=1|0`,
  `GET /plugins/{id}/output?lines=`, `GET /plugins/{id}/bundle`,
  `GET /plugins/{id}/events`, `GET /plugins/{id}/data`,
  `GET /plugins/{id}/update`, `POST /plugins/{id}/update`,
  `GET /plugins/{id}/settings`, `POST /plugins/{id}/settings`,
  `GET /plugin-catalog`, `GET /plugin-bundles`, `GET /plugin-bundles/{id}`, `POST /plugin-catalog/refresh`,
  `POST /plugins/{id}/install`, `DELETE /plugins/{id}`,
  `GET /games`, `POST /games/scan`, `GET /games/browse`, `GET /game-config`, `POST /game-config`,
  `GET /installed-apps[?refresh=1]`, `POST /installed-apps/launch`,
  `GET /warnings`, `POST /warnings`.
- **Mini-Agent** (`src/bin/mini-agent.rs`, Port 8001): `GET /mini/ping` (liefert
  `main_running`, `main_port`, `last_stop_seconds`/`last_stop_remote` sowie
  `service` = laeuft als Windows-Dienst),
  `POST /mini/start-main?bind=` (ohne `bind` gilt `BindAddress` aus
  `desktop-settings.json`; `?webui=` nur als ausdruecklicher Override, wird von
  Desktop/Android nicht gesendet; vor dem Login HTTP 409 mit `ok:false`),
  `POST /mini/stop-main`, `POST /wake?mac=&port=` sowie `GET /mini/sensors`
  (nur localhost): fuehrt `pc-sensors.exe` (LibreHardwareMonitor, Quelle
  `sensors-helper/`) als dauerhaften Kindprozess und liefert dessen Luefter- und
  Temperaturwerte fuer `GET /sensors` (Feld `entries`; fehlt der Helfer, bleibt
  `available: false` mit Grund).
  Schreibende Aufrufe von localhost brauchen `X-PC-Steuerung: 1`, entfernte eine
  `admin`-Anmeldung. Der Mini-Agent startet `pc-agent.exe` im Dienstmodus in der
  Benutzersitzung, im Konsolenmodus als Kindprozess, und
  beendet ihn per `taskkill`. `ServiceAutoStart` in `desktop-settings.json`
  laesst ihn einmalig je Anmeldung starten.
- **Plugins / PC-Apps (15.11.2026, PC-Apps seit 27.12.2026):** `src/jsplugins.rs`
  betreibt die Apps mit der eingebetteten Engine **Boa** (reines Rust, kein C-Toolchain
  nötig). In der Bedienung heißen sie **PC-Apps**; Marktplatz, Entdecken, Installieren
  und Entfernen gibt es in Android und Web-UI nicht mehr. Ein Plugin ist ein Ordner im
  Datenordner: `<Datenordner>\plugins\<id>\plugin.json` (Manifest:
  `id`, `name`, `entry`, `permissions`, `interval_ms`, `idle_timeout_s`, `builtin`) plus `main.js`.
  Der Agent startet Apps per Start/Stop oder einmalig beim Start des Hauptdienstes,
  wenn für die App Auto-Start aktiv ist. Jeder Thread bekommt eine eigene
  `boa_engine::Context` und die freigegebenen Host-Funktionen (`pc.log`, `pc.metrics`,
  `pc.status`, `pc.powerPlan`/`setPowerPlan`, `pc.shutdown`/`abort`/`hibernate`,
  `pc.games`/`scanGames`/`gameConfig`, `pc.killProcesses`/`boost`/`cleanMemory`,
  `pc.setStatus`, `pc.now`, `pc.isAdmin`, `pc.settings`) als `pc.*`; Dateien, Netzwerk und Prozesse
  bleiben unzugänglich. Aufrufe sind JSON über die Brücke `__pc_host(name, json)`.
  Einstellungen je Plugin: Manifestfeld `settings` (Felder `text`/`number`/`switch`/`select`,
  max. 20, Validierung beim Laden; ungültige Felder werden verworfen und geloggt),
  Werte in `<Datenordner>\plugins\<id>\settings.json`, Freigabe `settings` für
  `pc.settings()`, Endpunkte `GET/POST /plugins/{id}/settings` (POST nur `admin`,
  `settings.json` ist nicht im Bundle).
  Lebenszyklus: `activate()` beim Start, `tick()` alle `interval_ms`, `stop()` beim
  Beenden; der vorherige Energieplan wird von `game-optimizer` zurückgesetzt. Apps
  laufen bis zum manuellen Stop oder Dienstende; ein automatisches Idle-Beenden gibt
  es nicht mehr (`idle_timeout_s` bleibt nur aus Kompatibilität im Manifest/Paket).
  Verzeichnis: `<Datenordner>\plugins\<id>` (Datenordner hat Vorrang vor `<EXE>\plugins`).
  Feste eingebaute PC-Apps sind `game-optimizer` und `system-monitor` (die früheren
  Steam-Apps `steam-millennium`/`millennium-live` sind entfernt; alte Dateien im
  Datenordner werden nicht automatisch gelöscht). `ensure_builtins` legt fehlende Apps an, aktualisiert ältere
  builtin-Versionen und stellt frühere nicht-builtin-Installationen derselben ID auf
  builtin um; `settings.json`/`data.json` bleiben erhalten. Builtin-Apps sind nicht
  löschbar (`DELETE /plugins/{id}` verweigert das Entfernen).
  **Auto-Start:** `<Datenordner>\pc-apps.json` (`{"version":1,"autostart":{"<id>":true}}`,
  atomar, fehlend/kaputt = alle aus). Standard alle aus; erlaubt nur für JavaScript-Apps
  außer `game-optimizer` (Aktions-App). `GET /plugins` liefert dafür `auto_start` und
  `auto_start_allowed`; `POST /plugins/{id}/autostart?enabled=1|0` (WriteAuth) setzt den
  Wert. Beim Dienststart werden konfigurierte erlaubte Apps einmal gestartet; manuelles
  Stop lässt die Einstellung unverändert und es gibt keinen Watchdog, der nachstartet.
  Pakete sind JSON (`plugin.json` + Dateien). **Plugin-Store** (Phase P1, 20.12.2026;
  nur noch interner Paket-Store ohne Marktplatz-Bedienung):
  `<Datenordner>\plugin-store\plugin-bundles.json` (Index: `catalogVersion` 2, `source` `pc-local`,
  `synced_at`, `plugins[]` mit `sha256`/`file`/`builtin`) plus `<id>.json` je Paket. Die zwei eingebauten
  Pakete (`game-optimizer.json`, `system-monitor.json`) sind per `include_str!` eingebettet (einzige
  Quelle in `SEED_PACKAGES`, auch für `ensure_builtins`) und beim Start (`jsplugins::seed_store`, idempotent,
  aus `main.rs`) geseedet, wenn Paket/Index fehlt, kaputt ist oder die eingebaute Version neuer ist.
  `GET /plugin-catalog`/`GET /plugin-bundles` liefern den Store ohne Netz, `GET /plugin-bundles/{id}` das Paket;
  Install und Update nutzen den Store (SHA-256 und Bundle-ID werden geprüft). `POST /plugin-catalog/refresh`
  (WriteAuth, nur manuell) lädt `CATALOG_URL` nach Prüfung in den Store, bei Fehler unverändert.
  GitHub ist nie Voraussetzung. Ausgabe-Ringpuffer
  300 Zeilen, Ergebniszeilen mit `>` landen zusätzlich im Journal.
- **Steam + Millennium (entfernt):** Die frühere Steam-/Millennium-Integration
  (18.11.–29.11.2026) wurde am 28.12.2026 aus Agent, Web-UI, Android und dem
  eingebauten Paketkatalog entfernt: kein `src/steam.rs`, keine Endpunkte
  `GET /steam`/`GET /downloads`, keine Plugin-Freigabe `steam`, keine
  Steam-Store-Metadaten oder Cover-Abfragen. Die Spiele-Suche (`src/games.rs`)
  liest weiter Steam-, Epic-, GOG- und eigene Ordner (Alt-Migration „Steam“ →
  „Bibliothek“ bleibt). Gespeicherte `download_done`-Routinen bleiben erhalten,
  lösen aber nicht mehr aus; frühere Steam-PC-App-Daten werden nicht
  automatisch gelöscht. Vorlage für neue Pakete: `scripts/new-plugin.ps1`,
  Doku `plugin-catalog/README.md`.
- **Android-UI (18.11.2026):** Start ist ein Kachel-Raster (`HomeScreen`,
  `LazyVerticalGrid` 2 Spalten), jede Kachel öffnet eine Aktionsseite (eigener
  `Route`-State + `BackHandler`, keine Navigation-Bibliothek). `LiveStatus.kt`
  bringt den Foreground-Service `LiveStatusService` (ONGOING-Progress-Notification
  für Shutdown-Countdown mit „Abbrechen“ und Startphase; die frühere
  Steam-Download-Anzeige ist entfernt); der Countdown tickt lokal im Sekundentakt, der Agent wird alle 3 s
  gefragt. Android 16 nutzt `Notification.ProgressStyle` + `setShortCriticalText`
  mit `POST_PROMOTED_NOTIFICATIONS` (Now Bar), ältere Versionen bekommen denselben
  Inhalt als normale Progress-Notification. Texte in
  `res/values/strings_live.xml`. Samsung Now Bar kann die Karte zeigen – abhängig
  von One UI/„Live-Benachrichtigungen“, nicht erzwingbar.
- **Installierte Programme (01.01.2027):** `src/installed.rs` liest die Uninstall-Schluessel
  der Registry (HKLM 64/32-Bit, HKCU), filtert Systemkomponenten/Updates/KB-Eintraege
  und ermittelt je Programm die Startdatei (`DisplayIcon`, sonst Installationsordner).
  `GET /installed-apps` liefert `scanned_at`, `count`, `apps[]` (`id`, `name`, `version`,
  `publisher`, `install_location`, `exe`, `launchable`), 30 s gecacht, `?refresh=1` scannt
  neu. `POST /installed-apps/launch` (`{"id"}`, `WriteAuth`, von localhost mit CSRF)
  startet nur Programme aus dem Scan-Ergebnis (Allowlist, kein freier Pfad) und loggt
  `programm`. Android: Kachel/Seite **Programme** (`Programs.kt`, `Route.InstalledApps`)
  mit Suche, Aktualisieren und Start per Tipp; Eintraege ohne Startdatei zeigen
  "Keine Startdatei".
- **Chat-Kachel (15.12.2026, nur Lesen):** Der Agent liest die DSH-Sitzungen
  (`<DSH_HOME|%USERPROFILE%\\.dsh>\\sessions\\<workspace>\\<id>\\session.v4.jsonl.zstd`,
  zstd ueber `ruzstd`) und liefert `GET /chat/sessions` sowie
  `GET /chat/messages?session=<id>&limit=80` (Auth wie andere GETs, `no-store`,
  Session-ID nur `[A-Za-z0-9_-]`, System-Reminder/reasoning/tool-calls werden
  herausgefiltert). Android-Kachel „Chat“ (`Chat.kt`, `Route.Chat`) pollt alle
  2 s, solange sichtbar; Sitzungswahl per Dropdown, Live-Status „Assistent
  arbeitet“ aus dem `working`-Feld. **Senden:** `POST /chat/send`
  (`{"sessionId","text"}`, `WriteAuth`, max. 8000 Zeichen) ruft die lokale
  DSH-Host-Bruecke `dsh-chat-bridge` auf `http://127.0.0.1:17890/prompt`
  (`DSH_BRIDGE_URL` aenderbar). Die Bruecke liegt in `dsh-chat-bridge/` und ist
  als Host-Bundle `@local/dsh-chat-bridge` im DSH-Profil `desktop` installiert;
  sie nutzt `ctx.sessionController.prompt` (Modus `queue`). Ohne laufende
  Bruecke antwortet `/chat/send` mit 503.
- **Dauerkarte (21.11.2026):** `LiveStatusService` laesst nicht mehr nur
  Download/Countdown/Startphase laufen, sondern zeigt – solange der Agent antwortet
  und nichts anderes ansteht – eine ongoing Statuskarte „<PC> ist an“ (Kategorie
  STATUS, ohne Fortschrittsbalken) mit den Knoepfen „Herunterfahren“
  (`/shutdown?delay=`, Countdown aus `Profile.defaultDelay`, mindestens 10 s, damit
  ein Fehlgriff auf dem Sperrbildschirm abbrechbar bleibt) und „Ruhezustand“
  (`/hibernate`). Abfragetakt im Leerlauf 15 s statt 3 s (Akku). Abschaltbar unter
  Einstellungen → Steuerung (`AppSettings.onlineCard`, SharedPreferences-Key
  `online_card`); aus = der Dienst beendet sich, sobald nichts anzuzeigen ist.
  Ab Android 14 laeuft der Dienst als `specialUse`-Foreground-Dienst (`dataSync`
  haette seit Android 15 ein 6-h-Limit), `BootReceiver` baut die Karte nach
  Neustart/App-Update wieder auf.
- **Desktop App (21.11.2026):** `Desktop App/` ist eine WinForms-App auf .NET 8
  (`PC Steuerung.exe`, Einzeldatei). Ein Fenster + ein Tray-Symbol aus derselben EXE:
  Schließen (X) versteckt nur ins Tray, „Beenden" beendet wirklich. Sichtbare Texte
  sagen konsequent **„Service"** (der Dateiname bleibt `pc-agent.exe`). Status: gelb
  „Service wird gestartet …", grün „Service läuft" (+ Energieplan), grau „Service
  gestoppt", rot bei Fehlern; Abfrage alle 2 s gegen `GET /status`. Ein kombinierter
  Knopf „PC herunterfahren (60 s)" / „Herunterfahren abbrechen (noch N s)" folgt
  `pending_shutdown` (auch wenn der Shutdown von Handy/Web-UI/Routine kommt).
  Aktionen per `POST` mit `X-PC-Steuerung: 1`; Agent-Start per `Process.Start` ohne
  Konsolenfenster (`PC_AGENT_PORT`). Einzelinstanz über Mutex
  `Local\PCSteuerungDesktop` (zweiter Start holt das Fenster nach vorn), Watchdog-Checkbox
  „Service automatisch starten" (pausiert nach manuellem Stopp, gespeichert in
  `%LOCALAPPDATA%\PC Steuerung\desktop-settings.json`). Icons in `assets\` (eingebettet).
- **Mini-Agent + Android (15.12.2026):** Neues Profilfeld `Profile.miniPort`
  (Standard `8001`, leer = aus), Einstellung „Service automatisch starten“
  (`AppSettings.miniAutoStart`, Default an, Bereich Steuerung), Helfer in
  `MiniAgent.kt`. Die App fragt `GET /mini/ping` nur, solange sie sichtbar ist
  (`repeatOnLifecycle(STARTED)`), und startet den Service beim Oeffnen einmalig
  ueber `POST /mini/start-main` (ohne `webui`), wenn er aus ist. „Service
  schliessen“ (`POST /mini/stop-main`, mit Bestaetigung) sperrt den Auto-Start
  bis zum Verlassen/Neuoeffnen der App. Steuerungs-Seite: getrennte Karten
  „PC-Service“ und „Web-UI“ (`POST /webui?enabled=0|1`); `LiveStatusService`
  spricht den Mini-Agenten nie an. Desktop: Checkbox „Mini-Agent im LAN
  erreichbar“ (`DesktopSettings.MiniLan`, startet nur den Mini-Agenten neu),
  Watchdog pausiert nach Fremd-Stopp (`last_stop_remote`); Service-Start
  uebergibt kein `PC_AGENT_WEBUI` mehr.
- **Plugins (alt):** `src/plugins.rs` startet weiter EXE-Hilfsprogramme nur auf
  Anforderung (Manifeste `<EXE>\plugins\*.json` oder `<Datenordner>\plugins\*.json`,
  `bin` + `args`). Das frühere eingebaute `game-optimizer.exe` ist ersatzlos
  entfallen – die Logik liegt jetzt im JavaScript-Plugin.
- **Web-UI (Phase 1+2, 13.11.2026; Phase 3, 14.11.2026; Phase 4, 14.11.2026):** `src/page.html` (Gerüst),
  `src/app.css`, `src/app.js` – per `include_str!` im Binary, ohne Login unter `/`,
  `/app.css`, `/app.js`. **Phase 3:** SSE unter `GET /events/stream` (Rundruf alle 2 s
  als `state`, neue Log-Einträge sofort als `event`; UI fällt bei Fehler auf Polling
  zurück). **Seit 19.12.2026** enthält `state` zusätzlich `sensors` (dieselbe Struktur
  wie `GET /sensors`, in `spawn_blocking` gelesen, bei Fehler `null`); neue
  Plugin-Ausgabezeilen kommen sofort als Event `plugin-output` mit `{id, output}`
  (`push_line` verteilt den Ringpuffer). Die UI nutzt SSE live und schaltet die
  jeweiligen Takt-Fallbacks (Sensoren 5 s, Plugin-Ausgabe 3 s) nur ohne SSE ein;
  einen 20-s-Heartbeat für ältere Agenten gibt es nicht mehr; seit 27.12.2026 gibt es
  keinen Idle-Timeout (Laufzeit seit v0.24.1 entfernt). Geräteliste im Browser
  (localStorage `pcDevices`/`pcActiveDevice`, fremde
  Agenten brauchen `PC_AGENT_CORS`), Rollen `admin`/`viewer` in `credentials.json`
  (`users`-Liste, `WriteAuth` → 403 für viewer; Kachel „Benutzer & Rechte“).
- **Web-UI (23.11.2026, Kachel-Rework gespiegelt):** Tabs Übersicht, **Wake & Login**
  (ADR-002: Status, Vormerken/Aufheben, getrenntes „Jetzt wecken“), **Systemwerte**
  (live aus dem SSE-`state`; `GET /sensors` nur als 5-s-Fallback ohne SSE, nie im
  Hintergrund), **Warnungen** (Regeln lesen,
  bearbeiten mit `POST /warnings`, aktive und ausgelöste Warnungen, Takt 30 s),
  Routinen (Ereignis-Auslöser, Bedingungen, Schritte mit Wartezeit, `next_run`,
  Verlauf, Vorlagen aus `GET /routine-templates`), PC-Apps (Karten mit An/Aus und
  Auto-Start, Detail mit Ausgabe/Einstellungen, Werkzeuge Spiel-Verwaltung mit
  Ausblenden/Kill-Liste/eigenen Spielen; das frühere Steam-Detail ist entfernt), Log, Einstellungen.
  Polling alle 2 s (Live-Modus aus), Status/Plan/Timer/Ereignisse/Verlauf und die
  Game-Kachel (Auswahl, Start, Stop, Scan).
  CPU/RAM kommen aus `GET /metrics` (erste Antwort `cpu_percent: null`, weil zwei
  Stichproben nötig sind). Timer-Ring nutzt `pending_seconds` aus `/status`.
  Darstellung: System/Hell/Dunkel über `data-theme` (localStorage `pcTheme`).
- **Routinen (Phase 4, 14.11.2026):** `src/routines.rs` speichert
  `routines.json` (Auslöser `time` mit `HH:MM` + Wochentagen 1–7 oder `manual`,
  1–3 Aktionen `shutdown`/`hibernate`/`power_plan`). Die Schleife prüft alle 10 s;
  `last_run` wird **vor** dem Ausführen gespeichert, verpasste Zeiten werden nicht
  nachgeholt. `src/actions.rs` bündelt die Aktionsausführung für HTTP und Routinen
  (gleiche Journal-/pending-Werte; Aktionen sind echt). Web-UI-Kachel „Routinen“ mit
  An/Aus, „Jetzt“, Löschen und Formular (nur `admin`); eigener
  `<dialog>`-Bestätigungsdialog statt `window.confirm()`.
- **Routinen (Phase E, 23.11.2026):** Auslöser zusätzlich `event` mit
  `game_stopped`/`download_done`/`idle` (Idle über `GetLastInputInfo`, eine Meldung
  je Phase), Bedingungen `conditions` (Wochentage, laufendes Plugin, aktiver
  Energieplan), Aktionskette mit `wait` (0–300 s vor dem Schritt, `shutdown` bleibt
  letzter Schritt), `history` (letzte 5 Läufe) und berechnetes `next_run`
  (`"YYYY-MM-DD HH:MM"`, leer bei `manual`/`event`). Neue Vorlagen unter
  `GET /routine-templates` (`feierabend`, `nachts-sparen`); `routines.json` schreibt
  `version: 2`, Version 1 bleibt lesbar. `POST /routines/{id}/run` antwortet sofort
  (Kette läuft im eigenen Task) und schreibt in den Verlauf.
- **Warnungen (Phase C, 23.11.2026):** `src/warnings.rs` prueft Schwellen **mit
  Dauer** (`warnings.json`, Takt 30 s, auch bei geschlossener App). Standardregeln:
  CPU > 90 % fuer 30 s, RAM > 90 % fuer 60 s, frei < 10 % auf der knappsten Platte
  fuer 60 s. Messwerte nur, wenn eine Regel sie braucht (`cpu_percent`,
  `ram_percent`, `gpu_percent`, `disk_free_percent`); Auswertung ist eine reine
  Funktion (`evaluate`). `GET /warnings` liefert `rules`/`active`/`triggered`
  (`since_epoch` = Schluessel), `POST /warnings` ersetzt den Regelsatz (nur
  `admin`, max. 20 Regeln, 422 bei Unsinn). Jede ausgeloeste Warnung steht genau
  einmal im Journal (`warnung`). Die Android-App meldet je Ereignis eine eigene
  Benachrichtigung (Kanal „PC Steuerung Warnungen“, IMPORTANCE_HIGH, antippbar);
  `LiveStatusService` fragt `/warnings` alle 30 s, gemeldete Zeitpunkte liegen in
  SharedPreferences `pc_warnings` (Nachlauf hoechstens 5 Meldungen). Meldungen
  setzen den Live-Dienst voraus: mit abgeschalteter Dauerkarte und ohne laufenden
  Download/Countdown laeuft er nicht (bewusst kein zweiter Dauerlauf).
- **Plugin-Idle-Timeout (Phase D2, 23.11.2026; seit 27.12.2026 deaktiviert):**
  Manifest-/Paketfeld `idle_timeout_s` bleibt aus Kompatibilität erhalten, wird beim
  Start aber ignoriert (Laufzeitwert `0`). Laufende PC-Apps werden nicht mehr
  automatisch beendet; sie laufen bis zum manuellen Stop oder Dienstende. Die
  frühere Laufzeitprüfung (`idle_loop`/`last_seen`) ist seit v0.24.1 entfernt.
- **Einschalten per Routine gibt es bewusst nicht:** Der Agent läuft nur, wenn der
  PC an ist; WoL bräuchte ein zweites Gerät oder einen RTC-Wake-Timer.
- **Game Optimization:** JavaScript-Plugin `game-optimizer` (siehe oben), Quelltext
  im eingebetteten Paket `plugin-catalog/game-optimizer.json` (eingebunden über
  `SEED_PACKAGES` in `jsplugins.rs`), Windows-Helfer in
  `src/optimize.rs`. Energieplan -> Hoechstleistung, Kill-Liste schliessen,
  Arbeitsspeicher bereinigen (Working Sets + Standby-Liste, Admin fuer Standby),
  Spiel-Prioritaet; auf `stop` wird der vorherige Energieplan zurueckgesetzt.
  Das alte EXE-Programm `src/bin/game-optimizer.rs` bleibt als Referenz/Notfall,
  wird aber seit v0.24.1 nicht mehr automatisch mitgebaut (`autobins = false` in
  `Cargo.toml`; gebaut werden nur `pc-agent` und `pc-mini-agent`).
  Web-UI-Tab „Game Optimization“. Spiele-Scan (`src/games.rs`) liest Steam, Epic,
  GOG und eigene Ordner. `GET /games` liefert je Spiel `hidden` und mischt manuelle
  Spiele aus `game-config.json` (`hidden`/`custom`) ein; ausgeblendete Eintraege
  bleiben in der Antwort, die Frontends filtern selbst.
- Datenordner: `%LOCALAPPDATA%\PC Steuerung` (per `PC_AGENT_DATA` überschreibbar).
  Dort liegen `credentials.json`, `token.json`, `device.json`, `routines.json`,
  `warnings.json`, `webui.json` (Web-UI-Zustand), `pc-apps.json` (Auto-Start der
  PC-Apps), `desktop-settings.json`
  (Desktop-App/Mini-Agent), `agent.log`, `agent-manager.log`, `mini-agent.log`.
  Alte Daten aus `PC App/` oder neben der EXE werden beim Start einmalig übernommen.
- Logdatei: `agent.log` im Datenordner (Datum/Uhrzeit, Rotation nach `agent.log.1`,
  gitignored).
- Auth: Basic Auth (Benutzername/Passwort, PBKDF2-Hash in `credentials.json`)
  für LAN-Zugriffe; localhost ohne Login. Ersteinrichtung über die Web-UI
  (`POST /setup`, nur localhost). Alter `PC_AGENT_TOKEN`/`X-Token` bleibt als Fallback.
  `credentials.json` ist gitignored – nie committen.
- Status: TCP-Verbindungsprüfung + `GET /status` (kein Ping).
- Aktionen via `std::process::Command` (`shutdown /s /t`, `shutdown /a`,
  `shutdown /h`, `powercfg /setactive`).
- WoL: Die Android-App sendet das Magic Packet direkt per `DatagramSocket`
  (Broadcast-Adresse in den Einstellungen, Default `255.255.255.255`); der Agent
  bietet zusätzlich `/wake` für Web-UI/Tests (`PC_WOL_BROADCAST`). Das Magic
  Packet wird echt gesendet – der PC wacht tatsächlich auf.
- **Wake & Login / Auto-Login (ADR-002, `GET/POST /auto-logon`):** WoL weckt den
  PC nur bis zum Sperrbildschirm, und der Agent laeuft erst **nach** der
  Windows-Anmeldung. Deshalb wird der Login vorher vorgemerkt: `POST /auto-logon`
  (`{"enabled":true,"user":"NAME","password":"..."}`, nur `admin`, Pflicht-
  Kopfzeile `X-Allow-Insecure-Autologon: 1`, sonst 403) schreibt die
  Winlogon-Werte `AutoAdminLogon=1`, `AutoLogonCount=1`, `DefaultUserName` und
  `DefaultPassword` - einmalig: Windows meldet sich beim naechsten Start genau
  einmal selbst an (`AutoLogonCount` zaehlt herunter). `{"enabled":false}` (DISARM)
  setzt `AutoAdminLogon=0` und loescht `AutoLogonCount`/`DefaultPassword`.
  `GET /auto-logon` liefert `{enabled,user,auto_logon_count,task_ready}` und nie
  das Kennwort (`task_ready` = steht der elevated Task bereit?).
  POST /auto-logon nur von localhost.
  Elevation: Der Agent bleibt unelevated und versucht beim Start einmalig den
  Task `\PC Agent WoL` anzulegen (`ONLOGON`, `HIGHEST`, Aktion
  `cmd /c if exist "<Datenordner>\settings\auto-logon.reg" reg import "<...>" && del /f "<...>"`,
  ohne aeussere Quotes um die if-Kette). Fehlen die Adminrechte, richtet
  `POST /auto-logon/setup-task` (nur Loopback, sonst 403; `admin` + CSRF) den
  Task per UAC-Abfrage ein: die Route startet `pc-agent.exe --setup-autologon
  "<Datenordner>"` erhoeht (`ShellExecuteExW`/`runas`, Helfer schreibt echt in
  die Registry, kein HTTP-Server) und antwortet
  `{ok,task_ready,detail}`. Die Web-UI zeigt dafuer im Tab „Wake & Login“ bei
  `task_ready=false` den Knopf „Einmalig als Administrator einrichten“.
  `POST /auto-logon` schreibt die `.reg` (UTF-16 LE mit BOM) und loest on-demand
  `schtasks /run` aus. Die Datei verschwindet nach dem Import bzw. bei Fehlern
  durch den Agenten; der `ONLOGON`-Trigger ist ohne Datei ein No-Op. Die
  Registry-Werte und die `.reg` werden echt geschrieben. Reihenfolge ist Pflicht: vormerken
  (PC laeuft) -> herunterfahren -> wecken; nach dem Wecken ist der Agent erst nach
  der Anmeldung erreichbar. Clients: Web-UI-Tab „Wake & Login“, Android-Seite
  „Wake & Login“ (Kennwort nur auf Wunsch, verschluesselt im Keystore, Speicher
  `autologon`, ein Eintrag je Profil). Details:
  `docs/decisions/ADR-002-windows-auto-logon.md`.
- Plan-/Status-Quelle: `docs/planung.md`.
- Android-Marktplatz (ab v0.6.0; seit 27.12.2026 entfernt, nur noch Historie): Basis (An/Aus, Status,
  Ruhezustand, Energieplan) bleibt immer drin; Zusatz-Features sind Module (`Modules.kt`: Datenmodell, Katalog-Parsing,
  `ModuleStore`, `SUPPORTED_MODULES`). Remote-Katalog:
  `module-catalog/modules.json` im Repo (raw.githubusercontent.com), lokaler Fallback
  bei offline. Installierte Modul-IDs: SharedPreferences `"settings"`,
  Key `installed_modules` (JSON-Array).

## Graphify (Code-Wissensgraph)

- Globaler Skill `graphify` (`~/.agents/skills/graphify`) + CLI `graphify` 0.9.132
  (`uv tool install graphifyy`, `~/.local/bin/graphify.exe`).
- Bei Architektur-, Abhängigkeits- und "wie hängt X mit Y zusammen"-Fragen zuerst
  den Graphen fragen statt Dateien zu greppen: `graphify query "..."`,
  `graphify path A B`, `graphify explain "X"`, `graphify def/callers/callees NAME`,
  `graphify god-nodes`. Für Kleinigkeiten (Symbol/String finden) bleibt `grep`/`read`
  schneller.
- Ergebnis liegt in `graphify-out/` (`graph.json`, `GRAPH_REPORT.md`, `graph.html`).
  Der Graph ist **code-only** (253 Code-Dateien per AST, 0 Tokens); Docs/Bilder sind
  nicht indexiert. `GRAPHIFY_BACKEND=none` erzwingt rein lokales Laufen ohne LLM.
- Nach Code-Änderungen: `graphify update .` – die Hooks in `.githooks/`
  (post-commit, post-checkout, post-merge, post-rewrite) aktualisieren den Graphen
  automatisch.

## Gotchas

- Deutsche UI-Strings/Kommentare (teilweise ASCII-Transliteration, z. B. „Pruefung", „fuer").
- Windows: **GUI jetzt in der Desktop-App** (`Desktop App/`, Fenster + Tray in einer
  EXE). Der Rust-Agent läuft unabhängig davon im Hintergrund; die Web-UI
  (`http://127.0.0.1:47821/`) bleibt als Zweitzugang.
- Das alte PowerShell-Tray (`scripts\tray.ps1`) und `scripts\agent-manager.ps1` bleiben als
  Notfallweg liegen, werden aber nicht mehr automatisch gestartet: die Aufgaben
  `\PC Agent`, `\PC Steuerung Agent`, `\PC Steuerung Tray` sind **deaktiviert**
  (vorher: `install-autostart.ps1 -WithTray`). Mutex dort: `Local\PCSteuerungTray`.
- Agent und Mini-Agent: Der Mini-Agent laeuft dauerhaft als Windows-Dienst
  `pc-mini-agent` (LocalSystem, automatic, ab dem Boot) und startet den Service
  auf Anforderung (Desktop/Android) bzw. einmalig je Anmeldung, wenn
  `ServiceAutoStart` an ist. Die Desktop-App bleibt ohne Autostart; ihr Watchdog
  startet den Service nur, solange sie laeuft, und pausiert nach manuellem oder
  externem Stopp (`last_stop_remote` vom Mini-Agenten). Einen Autostart-Eintrag
  fuer `pc-agent.exe` oder die Desktop-App gibt es bewusst **nicht**.
- Der Task `\PC Agent WoL` (ADR-002) braucht **einmalig Adminrechte** zum Anlegen
  (`HIGHEST`); dafuer gibt es den Knopf in der Web-UI bzw. `POST
  /auto-logon/setup-task` mit UAC-Abfrage. Ohne Task antwortet `POST /auto-logon`
  mit Fehler und schreibt nichts; der Agent loggt den fehlenden Task beim Start.
- Auto-Login (ADR-002): Die `.reg`-Dateien brauchen im Schluesselkopf
  `HKEY_LOCAL_MACHINE\...` (nicht `HKLM\...`, das importiert `reg import` still
  nicht). Fuer Microsoft-Konten gilt: `DefaultUserName` = E-Mail-Adresse des
  Kontos, `DefaultDomainName` = `MicrosoftAccount`, `DefaultPassword` = echtes
  Microsoft-Kontopasswort, **nie** die Windows-Hello-PIN. `POST /auto-logon`
  wartet auf den Import und meldet nur dann `enabled:true`, wenn die Werte
  nachweisbar in der Registry stehen.
- Debug: `scripts\start-agent-debug.bat` startet den Agenten in einer sichtbaren Konsole und
  zeigt `agent.log` live (Zwischeninfos, kein Hardcore-Debugging).
- Credits: genutzte Fremdprojekte/Skills in `CREDITS.md` und im Vault (`Credits`) pflegen.
- Android: minSdk 26, compileSdk/targetSdk 36, Compose BOM `2025.09.00`, Kotlin 2.3.21,
  AGP 8.13.2, JVM-Target 17. Kein Homescreen-Widget mehr (bewusst entfernt).
- Android-Texte liegen in `res/values/strings.xml`; neue UI-Texte dort ergänzen.
- Android-Build: `cd "Android App"` → `gradlew.bat assembleDebug`
  (APK: `app/build/outputs/apk/debug/app-debug.apk`).
- Windows-Installer: `installer\build-installer.ps1` (braucht Inno Setup 6.3+
  oder 7) baut Desktop-App, Rust-Agenten und `dist\PC-Steuerung-Setup-<version>.exe`;
  Installation nach `%LOCALAPPDATA%\Programs\PC Steuerung` mit **einmaliger
  UAC-Bestaetigung** (`PrivilegesRequired=admin`), weil der Dienst
  `pc-mini-agent` registriert wird (LocalSystem, automatic) und
  `HKLM\SOFTWARE\PC Steuerung` geschrieben wird. Upgrade-faehig (gleiche AppId),
  stoppt Dienst per `sc stop` und startet ihn danach neu; Task: Desktop-Symbol.
  Details: `docs/architecture/installer-und-updates.md`.
- Android-Ersteinrichtung: PC-Web-UI zeigt einen QR-Code mit PC-Name/IP/Port und
  optional der WoL-MAC; Android scannt ihn. Der Setup-/Discovery-QR
  (`/pairing-info`, `/pairing-qr.svg`) enthaelt **nie** Zugangsdaten. Fuer den
  „easy login“ gibt es zusaetzlich den Login-QR (Payload-Version 2) ueber
  `POST /pairing-login-qr.svg`: Er enthaelt Benutzer und Passwort **im Klartext**
  (nur auf ausdrueckliche Admin-Anfrage, `no-store`, nicht geloggt/gespeichert)
  und wird in der Web-UI unter Einstellungen -> „Handy-Anmeldung per QR-Code“
  erzeugt; Details und Sicherheitshinweise: `docs/login-qr.md`. Android liest
  Version 1 und 2 und fuellt die Zugangsdaten im Setup bzw. Profil-Import vor.
- WoL: nur zuverlässig mit Ethernet; BIOS/UEFI WoL-Einstellungen nötig.

## Testen

- Agent per `curl` testen (`/status`, `/shutdown?delay=60`, `/abort`, `/power-plan`,
  `/wake?mac=AA:BB:CC:DD:EE:FF&port=9`, `/warnings`, …); Aktionen sind echt.
  Destruktive Systemaktionen nie auf dem echten PC ohne ausdrückliche Rückfrage
  auslösen; Tests nutzen isolierte Datenordner und nur lesende/Validierungsaufrufe.
- **Warnungen (Phase C):** `curl http://127.0.0.1:47821/warnings` zeigt Regeln, aktive
  Warnungen und Verlauf. Regeln ersetzen (nur `admin`):
  `curl -X POST -H "X-PC-Steuerung: 1" -H "Content-Type: application/json" -d "{\"rules\":[{\"id\":\"cpu-high\",\"label\":\"CPU-Last\",\"metric\":\"cpu_percent\",\"op\":\">\",\"threshold\":90,\"duration_s\":30,\"enabled\":true}]}" http://127.0.0.1:47821/warnings`.
  Messwerte werden echt gelesen; `warnings.json` liegt im Datenordner.
- **PC-Apps:** `curl http://127.0.0.1:47821/plugins`,
  `curl -X POST -H "X-PC-Steuerung: 1" http://127.0.0.1:47821/plugins/system-monitor/start`,
  danach `curl "http://127.0.0.1:47821/plugins/system-monitor/output?lines=20"`;
  Auto-Start setzen: `curl -X POST -H "X-PC-Steuerung: 1" "http://127.0.0.1:47821/plugins/system-monitor/autostart?enabled=1"`;
  `GET /plugins/{id}/bundle` liefert das Paket, `DELETE /plugins/{id}` verweigert das
  Entfernen fester eingebauter Apps. `curl http://127.0.0.1:47821/plugin-bundles` zeigt
  den internen Plugin-Store. Eigene Plugins: Ordner im Datenordner anlegen, Manifest
  schreiben, Agent neu starten (das Manifest wird beim Start gelesen, der Code erst
  beim Start des Plugins).
- **CSRF:** schreibende Aufrufe von `localhost` brauchen die Kopfzeile
  `X-PC-Steuerung: 1`, sonst antwortet der Agent mit 403 (Schutz gegen fremde
  Webseiten, weil localhost ohne Login erreichbar ist):
  `curl -X POST -H "X-PC-Steuerung: 1" "http://127.0.0.1:47821/shutdown?delay=60"`.
  Zugriffe aus dem LAN bleiben unverändert (dort greift Basic Auth);
  Tray und Web-UI senden die Kopfzeile selbst.
- **Wake & Login (ADR-002):** `curl http://127.0.0.1:47821/auto-logon` zeigt den
  Status (nie das Kennwort). Vormerken nur mit beiden Kopfzeilen:
  `curl -X POST -H "X-PC-Steuerung: 1" -H "Content-Type: application/json" -H "X-Allow-Insecure-Autologon: 1" -d "{\"enabled\":true,\"user\":\"NAME\",\"password\":\"geheim\"}" http://127.0.0.1:47821/auto-logon`;
  Aufheben mit `{"enabled":false}`. Achtung: Das Vormerken schreibt echt in die
  Registry und ist destruktiv – nur bewusst und mit ausdrücklicher Rückfrage;
  Tests dürfen keine echten Aktionen auslösen. Danach
  `reg query "HKLM\SOFTWARE\Microsoft\Windows NT\CurrentVersion\Winlogon"` und
  `schtasks /query /tn "\PC Agent WoL"` pruefen und mit DISARM aufraeumen.
