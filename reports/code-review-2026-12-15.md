# Code-Review "PC Steuerung" – 15.12.2026

Basis: Branch `feat/chat-live-review-polish` (HEAD `82512af`), Arbeitsbaum bis auf bekannte untracked Ordner sauber.
Read-only-Review: keine Builds, keine Tests ausgefuehrt, keine Dateien ausser diesem Bericht geaendert.
Zeilenangaben beziehen sich auf den aktuellen Stand; `Datei:Zeile` ist relativ zum Repo-Root.

## 1. Kurzuebersicht (Architektur)

- Rust-Agent (`PC Agent Rust/src/`): ein axum-1-Router in `main.rs:176-277`, Auth/CSRF/CORS als Extractor bzw. Layer, Geteilter Zustand in `Arc<App>` mit Mutex-Feldern.
- Aktionen laufen zentral ueber `actions.rs` (Simulation/Journal/pending), Hintergrundaufgaben als Tokio-Tasks: Live-SSE, Warnungen, Plugin-Idle, Routinen, Plugins als eigene OS-Threads (Boa).
- Datenordner `%LOCALAPPDATA%\PC Steuerung` (`main.rs:115-128`): `credentials.json`, `routines.json`, `warnings.json`, `webui.json`, `plugins/<id>/…`, Logs.
- Web-UI ist eingebettetes HTML/CSS/JS (`page.html`, `app.css`, `app.js`, ca. 4000 Zeilen JS) ohne Framework, Polling/SSE; Desktop-App (.NET 8 WinForms) ist Start/Stop-Konsole fuer Agent + Mini-Agent.
- Android-App (Kotlin/Compose, minSdk 26, target 36): Home-Kacheln, Profilverwaltung (Keystore-verschluesselt), Foreground-Service `LiveStatusService` fuer Dauerkarte/Countdown/Downloads/Warnungen, neue Read-only-Chat-Kachel (`Chat.kt`) gegen `/chat/*`.
- Mini-Agent (`src/bin/mini-agent.rs`): eigener kleiner TCP/HTTP-Server auf Port 8001, startet/stoppt `pc-agent.exe`, Wake-Pakete.

## 2. Was ist gut (konkret)

1. **Auth-Grundlagen**: PBKDF2-SHA256 mit 200k Runden, konstanter Zeitvergleich, Dummy-Hash fuer unbekannte Benutzer (keine User-Enumeration), Login-Limiter 5 Versuche/60 s pro IP (`auth.rs:83-105`, `app.rs:134-172`). `WriteAuth` trennt `viewer` sauber von `admin`.
2. **CSRF + CORS**: schreibende Loopback-Aufrufe brauchen `X-PC-Steuerung` (`routes.rs:282-302`), CORS nur per Allowlist mit exakter Origin und `Vary: Origin`, kein `*` (`routes.rs:309-359`, `live.rs:78-104`).
3. **Chat-Lesepfad sauber gehaertet**: Session-ID strikt `[A-Za-z0-9_-]`, ID wird nie direkt als Pfad verwendet, Groessenlimits 64 MiB dekomprimiert / 128 MiB komprimiert, `spawn_blocking`, `no-store`, Fehler ohne Pfade, Tests inkl. Traversal (`chat.rs:21-23,87-93,202-209,283-329`, `routes.rs:1570-1621`).
4. **Plugin-Pfadpruefung**: `safe_component` fuer ID/Entry/Dateinamen, Bundle-Pruefung vor dem Schreiben, optionale SHA-256-Pruefung, Katalog-ID muss zur Paket-ID passen (`jsplugins.rs:137-154,459-473,1234-1245`).
5. **Plugin-Schema/Validierung**: Manifest `settings` wird tolerant gelesen, Felder einzeln validiert und verworfen statt das Plugin unbrauchbar zu machen (`jsplugins.rs:156-169,811-937`), umfangreiche Unit-Tests.
6. **Android-Datenhaltung**: Profile AES-256-GCM im Android-Keystore, Format versioniert, alte Klartextbestaende werden migriert (`Crypto.kt:32-106`, `ProfileStore.kt:35-50`); APK-Update prueft GitHub-SHA-256, wenn vorhanden, und signiert bleibt es ueber die Android-Signaturpruefung (`AppUpdater.kt:132-140`).
7. **Android-Robustheit**: Parser nutzen `opt*`/`runCatching`, Netzarbeit in `Dispatchers.IO`, PendingIntents `FLAG_IMMUTABLE`, Benachrichtigungen je Warnung mit eigenem Kanal (`Chat.kt:124-212`, `LiveStatus.kt:365-385,816-817`).
8. **Zentrale Aktionsausfuehrung**: HTTP, Routinen und Plugins teilen `actions.rs` (Simulation, Journal, pending), Windows-Befehle laufen in `spawn_blocking`; Journal-/Routinen-/Warnungslogik ist grossenteils als reine Funktionen getestet.

## 3. Was ist schlecht / Risiken

**Kein P0 gefunden** (keine unauthentifizierte Remote-Codeausfuehrung ohne Vorbedingung). Die schwersten Punkte sind P1.

### P1 – hoch

1. **`PC Agent Rust/src/auth.rs:249-256` – Open-Modus auch fuer LAN vor der Einrichtung.**
   Sind weder `credentials.json` noch `token.json` noch `PC_AGENT_TOKEN` gesetzt, liefert `Auth::from_request_parts` fuer *jede* nicht-lokale IP `Ok(Auth::admin())`; `csrf_guard` greift nur bei Loopback (`routes.rs:287`). Bis zur Ersteinrichtung kann jedes LAN-Geraet schreiben (`/mode?simulate=false`, `/shutdown`, `/plugins/...`). Das widerspricht `AGENTS.md:73` („leer = Open-Modus nur bei localhost“).
   *Fix:* Fuer nicht-lokale Clients ohne konfigurierte Credentials/Token `401` liefern (Open-Modus nur fuer Loopback); Setup-Status/Pairing bleiben ohne Auth.

2. **`PC Agent Rust/src/steam.rs:431-450` – Command-Injection ueber `app_id` in `cmd /c`.**
   `steam_launch_game` und `steam_launch_with_millennium` bauen `steam://run/{app_id}` und rufen `cmd /c start "" <uri>` auf; `app_id` kommt ungeprueft aus dem Plugin-Host-Call (`jsplugins.rs:1830-1839`, Prelude `1615-1616`). Ein Wert wie `x&calc` (Plugin mit `steam_control`) fuehrt beliebige Befehle als angemeldeter Benutzer aus; `cmd /c` ist hier ohnehin unnoetig. `steam_set_priority` (`steam.rs:409-411`) reicht `priority` ungeprueft an steam.exe weiter.
   *Fix:* `app_id` strikt auf Ziffern (1–10 Stellen) und `priority` auf `high|normal|low` validieren; Spielstart ueber `steam.exe -applaunch <id>` oder `ShellExecute` ohne `cmd.exe`.

3. **`PC Agent Rust/src/jsplugins.rs:528-540` – Deinstallieren stoppt kein laufendes Plugin.**
   `uninstall` loescht Ordner, Output und Status, entfernt aber `state.runs` nicht und signalisiert dem Plugin-Thread nicht. Der Thread laeuft mit allen Host-Rechten weiter; `plugin_stop` findet das Manifest nicht mehr und routet auf den EXE-Pfad → Konflikt (`routes.rs:1304-1318`). Neuinstallation + Start scheitert an „laeuft bereits“; bis zum Agent-Neustart bleibt das Plugin nicht stoepbar.
   *Fix:* Vor dem Entfernen `stop(app, id)` aufrufen (bzw. bei „beendet sich nicht“ Loeschen verweigern) und `runs`/`events` mit aufraeumen.

### P2 – mittel

4. **`PC Agent Rust/src/jsplugins.rs:1714-1728` vs. `1844-1852` – Rechtepruefung fuer `dataSet` fehlt.**
   Die Permission-Tabelle listet `"data" => Some("data")`, aber `"dataSet"` und `"setStatus"` fehlen und fallen auf `_ => None` (keine Freigabe noetig). Jedes Plugin kann damit `pc.dataSet()` schreiben, obwohl `data` nicht freigegeben ist (`AGENTS.md` verlangt Pruefung neuer Rechte in `host_call`).
   *Fix:* `"data" | "dataSet" => Some("data")` ergaenzen; fuer `setStatus` bewusst entscheiden und dokumentieren.

5. **`PC Agent Rust/src/auth.rs:233` (mit `220,235`) – PBKDF2 blockiert Tokio-Worker.**
   `check_basic_role` rechnet pro LAN-Request 200k PBKDF2-Runden (plus je weiterem Benutzer) synchron im Async-Extractor. Web-UI/Android pollen `/status` alle 2–3 s; mehrere LAN-Clients oder ein paralleler Login blockieren die Worker. Zusaetzlich verletzen `.lock().expect("Login-Sperre")` (Z. 220/235) die Projektregel `unwrap_or_else(|e| e.into_inner())`; ein vergifteter Mutex wuerde den Handler panisch machen.
   *Fix:* Passwortpruefung in `spawn_blocking` (oder verifizierte Credentials kurz cachen) und `.expect` durch `unwrap_or_else` ersetzen.

6. **`PC Agent Rust/src/jsplugins.rs:1392-1437` (analog `plugins.rs:219-283`) – Start-Race erlaubt doppelte Plugins.**
   `runs.contains_key` wird unter Sperre geprueft, die Sperre dann freigegeben; Thread/Prozess startet, und erst danach wird `runs.insert` unter neuer Sperre ausgefuehrt. Zwei parallele Start-Requests fuehren zu zwei Threads/Prozessen, wobei der zweite Eintrag den ersten ueberschreibt; der erste ist ueber die API nicht mehr stoppbar.
   *Fix:* Reservierung (Platzhalter-Eintrag) unter derselben Sperre vor dem Spawn, bei Spawn-Fehler zuruecknehmen.

7. **`PC Agent Rust/src/jsplugins.rs:1682-1704` – Boa hat kein Ausfuehrungslimit.**
   Endlosschleife in `activate()`/`tick()` blockiert den Plugin-Thread dauerhaft; `stop` meldet nach 3 s „beendet sich nicht“, entfernt den Lauf aber aus `runs`, sodass ein zweiter Start moeglich wird (immer mehr haengende Threads). Die 500-ms-Warnung greift erst nach Rueckkehr von `tick()`.
   *Fix:* Boa-Interrupt/`RuntimeLimits` (Zeit- oder Instruktionslimit je Aufruf) setzen und einen nicht beendeten Lauf als „laeuft noch“ markiert lassen.

8. **`PC Agent Rust/src/chat.rs:183-190` + `routes.rs:1593-1601` + `Android …/Chat.kt:261-303` – teures Polling.**
   Jeder `/chat/sessions`-Aufruf dekomprimiert die 15 neuesten Sitzungsdateien (je bis zu 64 MiB) nur fuer Titel; `/chat/messages` dekomprimiert die ganze Sitzung erneut. Die Android-Kachel fragt beides alle 2 s ab, solange sie sichtbar ist → hohe CPU-/Plattenlast und Akkuverbrauch, blockiert `spawn_blocking`-Threads.
   *Fix:* Titel/Liste per mtime cachen und nur bei Aenderung neu lesen; Android `/chat/sessions` seltener (z. B. alle 15–30 s) oder nur bei Aenderung abfragen, `/chat/messages` inkrementell ueber Dateigroesse/Offset lesen.

9. **`Android App/…/ProfileStore.kt:48,129-131` – korrupter Store laesst App/Dienst abstuerzen.**
   `decode()` ruft `JSONArray(raw)` ohne `runCatching`; `load()` faengt nichts ab. Aufrufer ohne Schutz: `MainActivity.kt:521-522` (Composition), `LiveStatus.kt:127`, `BootReceiver.kt:27`. Ein beschaedigter Klartext- oder entschluesselter Bestand (z. B. nach Backup-/Keystore-Wechsel) wirft `JSONException` und beendet App, Service oder Boot-Receiver.
   *Fix:* `decode` in `runCatching { … }.getOrDefault(emptyList())` kapseln und bei Fehler `emptyList()` liefern.

10. **`PC Agent Rust/src/routes.rs:890-904` vs. `actions.rs:163-180` – `/abort` verwirft pending auch bei Fehler.**
    `abort_ep` setzt `pending_at`/`pending_seconds` immer auf 0, auch wenn `shutdown /a` mit Code ≠ 0 scheitert; `actions::abort_sync` loescht nur bei Erfolg. Ein fehlgeschlagener Abbruch (z. B. Rechteproblem) zeigt danach „kein Herunterfahren geplant“, obwohl Windows weiter herunterfaehrt; zudem HTTP 200 mit `ok:false`.
    *Fix:* Gleiche Semantik wie `abort_sync` nutzen (pending nur bei `code == 0` loeschen) und bei Fehler 500/409 mit `detail` liefern.

11. **`PC Agent Rust/src/jsplugins.rs:1187-1193,1234-1240` – Plugin-Download ohne Transport-/Integritaetsschutz.**
    `download` akzeptiert `http://`-URLs, und die SHA-256-Pruefung ist optional (`if let Some(expected)`). Katalog kommt von `raw.githubusercontent.com/.../main/...` (`jsplugins.rs:82-83`); installierter JS-Code erhaelt Host-Rechte bis `power`/`steam_control`. Ein HTTP-Katalogeintrag oder fehlender Hash erlaubt Manipulation ohne Pruefung.
    *Fix:* Nur `https://` zulassen und `sha256` im Katalog verpflichtend machen (Eintrag ohne Hash ablehnen); Katalog-Branch pinnen.

12. **`PC Agent Rust/src/auth.rs:207,300-308` + `routes.rs:287` – kein Host-Header-Schutz gegen DNS-Rebinding.**
    Loopback wird nur anhand der Quell-IP als vertrauenswuerdig behandelt; ein Angreifer-Domainname, der auf 127.0.0.1 aufloest, kann vom Browser als same-origin auf `http://127.0.0.1:8000` zugreifen, GET-Daten (`/status`, `/log`, `/plugins`…) lesen und wegen same-origin auch den CSRF-Header bei POSTs setzen. (Praxisrisiko browserabhaengig – als Risiko markiert.)
    *Fix:* Bei Loopback-Anfragen zusaetzlich `Host` auf `127.0.0.1[:port]`, `localhost[:port]`, `[::1][:port]` pruefen und sonst 403.

13. **`PC Agent Rust/src/routes.rs:1370-1379` – `GET /plugins/{id}/update` blockiert den Async-Handler.**
    `plugin_update_available` → `catalog` → `download` ruft `curl` mit `--max-time 20` synchron auf (`jsplugins.rs:1254-1266,1148-1160,1193`); andere Katalogrouten nutzen dafuer `spawn_blocking` (`routes.rs:1218,1096`). Bis zu 20 s kann ein Tokio-Worker haengen.
    *Fix:* `plugin_update_available` ebenfalls in `spawn_blocking` ausfuehren.

14. **`Desktop App/MainForm.cs:217` + `AgentController.cs:88-102` – ungueltige gespeicherte Bind-Adresse crasht die App beim Start.**
    `SetServiceHost(_settings.BindAddress)` baut im Konstruktor `new Uri("http://<wert>:8000/")` ohne try/catch; die Einstellung wird beim Laden nicht validiert (`MainForm.cs:428`). Eine manuell/alt gesetzte kaputte `BindAddress` in `desktop-settings.json` wirft `UriFormatException` und beendet die App vor dem Fenster.
    *Fix:* `BuildServiceBase` mit `Uri.TryCreate` + Fallback `127.0.0.1` implementieren (oder beim Laden validieren).

### P3 – klein

15. **`PC Agent Rust/src/jsplugins.rs:500-512` – `bundle_of` exportiert `data.json`.** Ausgeschlossen werden nur `plugin.json` und `settings.json`; Laufzeitdaten des Plugins (`DATA_FILE = "data.json"`, Z. 64) landen im Bundle und sind fuer jeden `Auth`-Nutzer (auch `viewer`) unter `GET /plugins/{id}/bundle` abrufbar. *Fix:* `|| name == DATA_FILE` ergaenzen.

16. **`PC Agent Rust/src/pairing.rs:68-71` + `routes.rs:503` + `routes.rs:632-633` + `Android …/Core.kt:49` – Passwoerter mit Rand-Leerzeichen.** `/setup` speichert das Passwort ungetrimmt, Login-QR und Android-QR-Parser trimmen es; ein gueltiges Setup-Passwort mit fuehrendem/abschliessendem Leerzeichen fuehrt zu einem QR, der nicht funktioniert. *Fix:* Einheitlich nicht trimmen (nur auf leer pruefen) oder das Setup-Passwort ebenfalls trimmen und dokumentieren.

17. **`PC Agent Rust/src/jsplugins.rs:1191,1207-1212` – teilbare Temp-Datei fuer Downloads.** Dateiname `pc-plugin-<60 Zeichen>.tmp` in `%TEMP%` ist vorhersagbar und kollidiert bei URLs mit gleichem Praefix; parallele Downloads (Katalog/Update) ueberschreiben sich gegenseitig. *Fix:* Eindeutigen Namen (PID + Zufall) verwenden oder direkt in den Speicher streamen.

18. **`PC Agent Rust/src/routes.rs:1958-1978` – `routine_save` ohne Rollback.** Scheitert `routines::save`, bleibt die bereits mutierte Routine in `guard.routines` in Erinnerung, obwohl die Datei nicht geschrieben wurde (anders als `start_run`, `routines.rs:722-728`). *Fix:* Snapshot vor der Mutation halten und bei Schreibfehler zuruecksetzen.

19. **`PC Agent Rust/src/routines.rs:824-834` – `plugin_event`-Bedingung ist „sticky“.** `plugin_event_emitted` prueft nur, ob das Event irgendwann in den letzten 100 Events lag; es wird nie konsumiert. Eine Zeit-Routine mit dieser Bedingung feuert danach bei jedem Termin, ein Event-Trigger mit dieser Bedingung ist praktisch immer wahr. *Fix:* Event mit Zeitstempel/Sequenz versehen und nur fuer ein kurzes Fenster (oder bis zum ersten Treffer) gelten lassen; Semantik dokumentieren.

20. **`PC Agent Rust/src/steam.rs:431,441-450` – `steamLaunchGame`-Argumente und Millennium-Start sind Attrappen.** `_args` wird ignoriert; `steam_launch_with_millennium` macht exakt dasselbe wie der normale Start und meldet nur `millennium_profile` zurueck. Fuehrt zu falschen Erwartungen in Plugins/Katalog. *Fix:* Entweder echte Argumente/Millennium-Anbindung umsetzen oder Funktion aus Prelude/Host-Call entfernen.

21. **`PC Agent Rust/src/auth.rs:220,235`; `sensors.rs:387,517` – `.lock().expect(...)`.** Verstoss gegen die Projektregel; bei Mutex-Poisoning Panik im Request-/Sensorpfad. *Fix:* `unwrap_or_else(|e| e.into_inner())` wie im uebrigen Code.

22. **`PC Agent Rust/src/auth.rs:84` – leeres gespeichertes `user`-Feld passt auf jeden Benutzernamen.** `user_matches = expected_user.is_empty() || user == expected_user`; der Mini-Agent verlangt dagegen `!expected_user.is_empty()` (`mini-agent.rs:206`). Das Passwort muss weiterhin stimmen, ist aber inkonsistent und sollte nicht „match-any“ sein. *Fix:* Leeres `expected_user` als nicht nutzbar behandeln.

23. **`PC Agent Rust/src/jsplugins.rs:277-284,946,1387-1390` – EXE-Ordner-Plugins werden gelistet, aber nicht ausfuehrbar.** `manifests()` liest auch `<EXE>\plugins`, `plugin_dir()`/`start()`/`is_installed()` verwenden aber immer den Datenordner; ein nur in `<EXE>\plugins\<id>` liegendes Plugin erscheint in der Liste und scheitert beim Start mit „Datei fehlt“. *Fix:* Entweder `plugin_dir` mit Fallback auf den EXE-Ordner versehen oder EXE-Manifeste aus `manifests()` entfernen.

24. **`PC Agent Rust/src/bin/mini-agent.rs:424-426` – `taskkill /IM pc-agent.exe /F` beendet auch fremde Instanzen.** Anders als die Desktop-App (`AgentController.cs:420-459`, Pfadabgleich) werden alle gleichnamigen Prozesse getroffen, z. B. ein Entwickler-Agent neben der Installation. *Fix:* PID ueber Parent-/Port-Zuordnung oder Pfadabgleich wie in C# beenden.

25. **`PC Agent Rust/src/bin/mini-agent.rs:608,626,645` – handgebautes JSON ohne Escaping.** `{error}` (enthaelt Windows-Pfade mit `\`) und `{mac}` werden roh in JSON-Strings eingesetzt → ungueltiges JSON bei Backslash/Anfuehrungszeichen. Android parst tolerant, der Vertrag „JSON“ bricht aber. *Fix:* `serde_json::json!` verwenden.

26. **`PC Agent Rust/src/bin/mini-agent.rs:496-510` – unbegrenzte Header-Zeilen.** Header werden bis zur Leerzeile ohne Groessen-/Zeilenlimit gesammelt; jeder LAN-Client (bei `MiniLan`) kann mit langsam vielen Headerzeilen speicher/zeitlich belasten, obwohl pro Verbindung ein Thread entsteht. *Fix:* Maximale Headeranzahl/-groesse (z. B. 64 Zeilen / 16 KiB) und Gesamt-Read-Timeout setzen.

27. **`installer/pc-steuerung.iss:138-163,219-222` – Prozessstopp nur ueber Image-Namen.** `taskkill /F /IM` beendet alle `PC Steuerung.exe`/`pc-agent.exe`/`pc-mini-agent.exe`, auch fremde Kopien; ein laufender Agent wird hart gekillt statt ueber die API gestoppt. *Fix:* Pfadabgleich ueber `wmic`/PowerShell oder den Mini-Agenten `/mini/stop-main` vor dem Ersetzen nutzen; Foreign-Prozesse melden statt killen.

28. **`Android …/LiveStatus.kt:381` – Benachrichtigungs-ID kollidiert.** `WARNING_NOTIFICATION_BASE + (sinceEpoch % 1000)` kann bei zwei Warnungen mit gleichem Rest (z. B. 1000 s Abstand) dieselbe ID liefern; die spaetere ersetzt die fruehere. Zudem waechst `seen_epochs` unbegrenzt. *Fix:* Laufende Nummer/`sinceEpoch`-Hash mit groesserem Modul und alte `seen`-Eintraege beschneiden.

29. **`Android …/Chat.kt:768-779` – Markdown-Links verlieren ihr Ziel.** `[Text](URL)` rendert nur den Linktext, die URL wird verworfen und ist nicht anklickbar; der Nutzer kann Links aus Assistenten-Antworten nicht oeffnen. *Fix:* URL als `LinkAnnotation.Url` (ggf. nur http/https) anhaengen oder mindestens die URL mit anzeigen.

30. **`Desktop App/AgentController.cs:449-453` – `MatchesPath` bei fehlendem `ExePath` = „alles passt“.** Ist `pc-agent.exe` nicht aufloesbar, beendet `Stop()` jeden gleichnamigen Prozess; `Start()` verweigert in dem Fall ohnehin. *Fix:* Bei `expectedPath is null` `false` liefern.

31. **`ROADMAP.md:95` – veralteter Versionsstand.** Dort steht Android/Desktop 0.17.0, Installer-Skript 0.16.0, versionCode 30. Tatsaechlich: Android `versionName = "0.20.0"`, `versionCode = 31` (`Android App/app/build.gradle.kts:22-23`), Desktop `<Version>0.20.0</Version>` (`Desktop App/PcSteuerung.App.csproj:16`), Installer `AppVersion "0.20.0"` (`installer/pc-steuerung.iss:11`), Rust-Agent `0.17.0` (`PC Agent Rust/Cargo.toml:3`). *Fix:* Abschnitt auf den echten Stand aktualisieren oder auf eine einzige Versionsquelle verweisen.

## 4. Toter Code / unnoetige Komplexitaet

- `PC Agent Rust/src/pairing.rs:75-87` – `default_adapter()` ist `#[allow(dead_code)]` und wird nirgends aufgerufen (nur `network_adapters` wird genutzt). Entfernen sicher: **ja** (keine Aufrufer).
- `PC Agent Rust/src/auth.rs:75-78` – `check_basic()` wird nur in Unit-Tests verwendet. Entfernen sicher: **nein**, Tests nutzen sie; besser mit `#[cfg(test)]` markieren.
- `PC Agent Rust/src/steam.rs:431` – Parameter `_args` von `steam_launch_game` wird nie benutzt; `steam_launch_with_millennium` (Z. 441-450) hat keine Millennium-Logik. Entfernen sicher: **nein**, ohne vorher Plugin-Katalog/Prelude (`jsplugins.rs:1615-1616,1830-1839`) und Doku anzupassen; danach ja.
- `PC Agent Rust/src/bin/game-optimizer.rs` (497 Zeilen) – laut Doku nur noch Referenz/Notfall, wird aber von Cargo als zusaetzliches Binary mitgebaut. Entfernen sicher: **nein**, Doku beschreibt es ausdruecklich als Notfallweg; ein `autobins`/`[[bin]]`-Ausschluss waere zu pruefen.
- `PC Agent Rust/src/plugins.rs` – altes EXE-Plugin-System bleibt parallel zum JS-Pluginsystem aktiv (eigene Manifeste, eigener Start/Stop-Pfad). Nicht tot (Routen nutzen es als Fallback), erhoeht aber Komplexitaet und teilt sich das Start-Race (Befund 6). Entfernen sicher: **nein**, erst nach Migration/Doku-Entscheid.
- `Android …/Chat.kt:97-121` – Felder `updatedAt`, `cwd`, `total` werden geparst, aber in der UI nicht verwendet (`total` nur durchgereicht). Kein akuter Schaden; Entfernen sicher: **nein**, solange `ChatTest.kt` den Parservertrag prueft.
- `Desktop App/AgentController.cs:46-58` – zwei `HttpClient`-Instanzen werden nie disposed (Klasse ist nicht `IDisposable`). Kein Leak im engen Sinn (App-Lebensdauer), Entfernen/Dispose sicher: **ja**, geringer Nutzen.

## 5. Empfohlene Reihenfolge fuer die naechsten Fixes

1. `auth.rs:249-256`: LAN-Open-Modus entfernen (nicht-lokal ohne Credentials/Token → 401).
2. `steam.rs:431-450`: `app_id` auf Ziffern validieren und `cmd /c` durch direkten Aufruf ersetzen.
3. `jsplugins.rs:528-540`: `uninstall` stoppt zuerst das laufende Plugin (und raeumt `runs`/`events` auf).
4. `jsplugins.rs:1714-1728`: `dataSet` (und bewusst `setStatus`) in die Permission-Tabelle aufnehmen.
5. `auth.rs:220,235,233` + `sensors.rs:387,517`: `.expect` ersetzen, PBKDF2 in `spawn_blocking` verschieben.
6. `ProfileStore.kt:48,129-131`: `decode` mit `runCatching` absichern.
7. `routes.rs:890-904`: `/abort` loescht pending nur bei Erfolg und liefert bei Fehler keinen 200-Erfolgspfad.
8. `jsplugins.rs:500-512`: `data.json` aus `bundle_of` ausschliessen; zusaetzlich Download nur ueber HTTPS mit Pflicht-SHA-256.
9. `jsplugins.rs:1392-1437`: Start-Reservierung atomar unter einer Sperre (JS und EXE-Pfad).
10. `MainForm.cs:217`/`AgentController.cs:88-102`: `Uri.TryCreate`-Fallback; danach `ROADMAP.md:95` und Pairing-Trim angleichen.

## 6. Offene Fragen / Unsicherheiten

- **DSH-Sitzungsformat (unsicher):** `chat.rs` testet nur synthetische Logs. Ob echte Dateien `time` in Millisekunden liefern (Android `chatTimeText` erwartet ms, `Chat.kt:215`), ob `turn/start`/`turn/end` die richtigen Eventnamen sind und ob `assistant/message` den Text unter `data.message.content` traegt, wurde nicht an einer realen Sitzung geprueft. Bei Abweichung zeigt die Kachel falsche Uhrzeiten bzw. dauerhaft `working=false`.
- **LAN-Open-Modus (Befund 1):** Auswirkung haengt davon ab, ob der Agent vor Abschluss der Ersteinrichtung tatsaechlich im LAN gebunden laeuft (Desktop-Default `0.0.0.0`). Der Code erlaubt es; ob das Setup immer vorher lokal abgeschlossen wird, ist Operating-Annahme.
- **`cmd`-Injection in `steam.rs`:** Ausnutzung setzt ein installiertes Plugin mit `steam_control` voraus (Katalog wird vom Repo-Owner gepflegt). Die Injection ist dennoch real, weil `app_id` aus JS/Strings stammt und nicht validiert wird.
- **DNS-Rebinding (Befund 12):** Mechanismus ist schluessig, praktische Ausnutzbarkeit haengt von Browser (Private Network Access/Port-Sperren) und Netz ab; als Risiko, nicht als bestaetigten Exploit markieren.
- **ProfileStore-Absturz (Befund 9):** Tritt nur bei beschaedigtem/inkompatibel entschluesseltem Store auf; genaue Haeufigkeit unbekannt, Code-Pfad ohne `runCatching` ist aber eindeutig.
- **Keine Laufzeitpruefung:** Da read-only, wurden weder `cargo test`/`cargo build` noch Gradle noch Desktop-Build ausgefuehrt; Aussagen zu Tests beziehen sich auf vorhandenen Testcode, nicht auf aktuelle Testergebnisse.
- **Nicht tief geprueft:** `MainActivity.kt` (ca. 9000 Zeilen) und `app.js` (ca. 4000 Zeilen) nur gezielt per Muster/Sinks geprueft; dort koennen weitere UI-Zustands- oder UX-Fehler stecken, insbesondere in den vielen Compose-Seiten und der Kachel-Animation.
