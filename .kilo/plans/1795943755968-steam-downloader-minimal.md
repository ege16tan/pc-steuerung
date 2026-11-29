# Steam-Downloader auf „nur Name + lädt" reduzieren

## Ziel
Der Steam-Downloader zeigt **nur** noch: „Steam lädt `<Spielename>` herunter".
Kein Fortschritt, kein Tempo, keine Restzeit, keine Bytes, kein Staging. Die
Steuerungs-/Millennium-/Start-Endpunkte in `steam.rs` bleiben unverändert
funktionstüchtig; das Marktplatz-Plugin `steam-millennium` wird auf den neuen
Datenstand angepasst.

## Entscheidungen (mit dem Nutzer geklärt)
- Anzeige: **nur `downloading` + `name`** (kein `percent`/`speed`/`eta`/Bytes/Staging).
- Entfernt werden die Anzeigefelder aus Agent-JSON, Web-UI und Android.
  **Bleibt:** Control-/Millennium-/Launch-Endpunkte und `pc.steam()`-Grundfunktion.
- `plugin-catalog/steam-millennium.json` wird **mitgezogen** (Tempo/ETA/Prozent-Code raus).
- Mehrere Downloads: Name des ersten Downloads; bei >1 stattdessen Anzahl
  (bereits vorhandene Plural-/Count-Strings wiederverwenden).

## Betroffene Bausteine
- Agent: `PC Agent Rust/src/steam.rs` (Datenmodell + Speed-Maschinerie),
  `routes.rs`/`jsplugins.rs` (nur Durchreiche, kein Feldbezug → i. d. R. keine Änderung).
- Web-UI: `PC Agent Rust/src/app.js` (`renderSteam`, `steamDownloadRow`, `renderSteamDetail`),
  ggf. `page.html` (nur Labels, Struktur bleibt).
- Android: `LiveStatus.kt` (`LiveDownload`, `parseLiveDownloads`, `notificationDownload`,
  Helfer), `MainActivity.kt` (`SteamDownload`/`SteamStatus`/`parseSteam`/`parseDownloads`,
  Home-Kachel `steamStatus`, `SteamDetails`/Download-Zeile), `res/values/strings.xml`,
  `res/values/strings_live.xml`.
- Plugin: `plugin-catalog/steam-millennium.json` (+ `plugins.json`-Katalogeintrag,
  `plugin-catalog/README.md` nur falls Versionshinweis).
- Doku: `docs/architecture/steam-plugin-und-kacheln.md` (Vertrags-JSON),
  `docs/steam-download-fortschritt-befund.md`, `AGENTS.md` (Steam-Bullet).

## Aufgaben (geordnet)

### 1) Agent `steam.rs`
- `SteamDownload` reduzieren auf `app_id`, `name` (Felder `percent`,
  `percent_staged`, `bytes_*`, `speed_bps`, `eta_seconds` entfernen).
- `SteamStatus` reduzieren auf `detected`, `steam_path`, `millennium`, `running`,
  `downloading`, `app_id`, `app_name`, `downloads` (Felder `progress_percent`,
  `bytes_downloaded`, `bytes_total`, `speed_bps`, `eta_seconds` entfernen).
- `AppManifest` auf die noch genutzten Felder beschneiden (`app_id`, `name`,
  `state_flags`); nicht mehr genutzte Felder (`bytes_*`, `size_on_disk`,
  `last_updated`) + deren `parse_acf`-Zuweisungen entfernen.
- Speed-Maschinerie komplett löschen: `SpeedSample`, `SPEED`, `MIN_SPEED_GAP`,
  `PRIME_GAP`, `eta_seconds`, `with_speed`, `with_speed_primed`,
  `downloads_in_aktuell`, `reset_speed`.
- `downloads_in` vereinfachen: nur noch laufende Apps mit `app_id`+`name`;
  `downloading_bytes_in`/`folder_size_recursive` (nur für Bytes) entfernen.
- `status()` vereinfachen: `primary` = erster Download; `app_id`/`app_name` daraus;
  `downloading = !list.is_empty()`; Rest leer.
- `downloads()` (für `GET /downloads`) = direkt `downloads_in(...)`, kein Priming.
- Tests in `steam.rs` anpassen: Staging-/Tempo-/Prozent-Tests entfernen bzw. auf
  `name`/`state_flags`/`downloading` umstellen; `stateflags_erkennen_laufende_downloads`,
  `acf_wird_gelesen` (nur `app_id`/`name`/`state_flags`/`downloading`),
  `vdf_liest_bibliothekspfade`, `registry_zeile_liefert_den_pfad`,
  `downloads_finden_nur_laufende_apps`, `millennium_wird_erkannt` behalten.
- **Nicht** anfassen: `millennium_*`, `steam_pause/resume/set_priority/
  set_bandwidth_limit`, `steam_launch_game`, `steam_launch_with_millennium`,
  `steam_download_control`, `copy_dir_all`.

### 2) Web-UI `app.js`
- `renderSteam`: nur noch „Steam lädt `<app_name>`" bzw. „Kein Download aktiv"
  (+ „· Steam läuft" beibehalten); Fortschrittsbalken/Tempo/Restzeit raus.
- `steamDownloadRow` + `renderSteamDetail`: Zeile nur `name` (Fallback „Download"),
  `steamStateLine` ohne Tempo/Restzeit; Prozent/Meter/Staging raus.
- Kachel-`stateText` (Bereich `kindText`/`name`/`stateText`): `downloading` →
  `app_name` (bei >1 `downloads.length + ' Download(s)'`), sonst `bereit`.
- Neu genutzte Helfer (`rateText`/`fmtTime`/`num1`) nur entfernen, falls danach
  nirgends mehr verwendet (Build auf Warnungen prüfen).

### 3) Android
- `LiveStatus.kt`:
  - `LiveDownload` auf `name` reduzieren; `isFinished` entfernen.
  - `parseLiveDownloads`/`liveDownloadsFrom`: nur `name`/`app_name` lesen;
    Einzeldownload-Fallback nutzt `downloading` + `app_name` (ohne Bytes/Prozent).
  - `notificationDownload`: Titel = „PC lädt `<name>`" (blank → `live_title_download_plain`),
    bei >1 `live_title_download_many`; **kein** `permille`/`shortCritical`/Text.
  - Helfer `overallPercent`, `overallEta`, `speedText`, `etaText`, `sizesText`
    entfernen (nur hier genutzt).
  - Aufrufer `running = downloads.filter{!isFinished}` → `running = downloads`.
- `MainActivity.kt`:
  - `SteamDownload` auf `appId`+`name`; `SteamStatus` auf `detected`,
    `millennium`, `running`, `downloading`, `appName`, `downloads`.
  - `parseDownloadArray`/`parseSteam`/`parseDownloads` entsprechend (nur `name`).
  - Home-Kachel `steamStatus`: `downloading && appName` → `appName`; sonst
    `downloads.size` (Count-String); übrige Zweige bleiben.
  - `SteamDetails`: Speed/ETA-Zeile entfernen; Download-Zeile nur `name`
    (Fortschritt/Details/Staging raus).
  - `etaLabel` entfernen, falls ungenutzt.
- `strings.xml`: nicht mehr genutzte Steam-Strings entfernen
  (`steam_speed`, `steam_of`, `steam_progress_speed`, `steam_staged`,
  `steam_eta_*`, `steam_progress`, `tile_steam_download_count` nur behalten wenn
  weiter genutzt). `strings_live.xml`: `live_sizes`, `live_short_percent`,
  `live_short_seconds`, `live_eta_*` entfernen.

### 4) Plugin `steam-millennium.json`
- `main.js` auf `name`+`downloading` umstellen: `tempoText`/`restText`/`prozentText`
  und deren Nutzung entfernen; Statuszeile/Log nur mit Name bzw. Anzahl.
- `version` auf `3` setzen, `description` anpassen („… laufende Downloads (nur Lesen)").
- `plugins.json`-Katalogeintrag (Version/Beschreibung) mitziehen.

### 5) Doku
- `docs/architecture/steam-plugin-und-kacheln.md`: Vertrags-JSON + Abschnitte 2/8/9
  auf `name`+`downloading` reduzieren; Hinweis „Tempo/Restzeit/Prozent entfernt".
- `docs/steam-download-fortschritt-befund.md`: Kopfnote „vereinfacht auf Name".
- `AGENTS.md`: Steam-Bullet von `percent_staged`/Tempo/Restzeit auf `name`+`downloading`
  kürzen (Control/Millennium-Erwähnung bleibt).

## Risiken
- `fmtBytes`/`fmtPercent`/`num1`/`rateText`/`fmtTime` könnten nach dem Entfernen
  woanders noch genutzt werden → erst nach Grep-Analyse löschen, sonst Compiler-/Lint-Warnung.
- `jsplugins.rs`-PRELUDE/`routes.rs` könnten Feldnamen referenzieren → vor dem
  Entfernen prüfen; falls ja, nur die Feldzugriffe anpassen, Endpunkte behalten.
- Plugin-`pc.steam()`-Konsumenten: nur `steam-millennium` im Repo; nach Update konsistent.

## Validierung
- Agent: `cargo test` (im Ordner `PC Agent Rust`) grün; `cargo build --release` ohne Warnungen.
- Web-UI: `GET /steam` liefert `downloading`+`app_name`+`downloads[{app_id,name}]`;
  `renderSteam`/`renderSteamDetail` zeigen nur Name; keine JS-Fehler in Konsole.
- Android: `cd "Android App"` → `gradlew.bat assembleDebug` grün; Live-Karte zeigt
  „PC lädt <Name>", Kachel zeigt Name/Anzahl; `lint` ohne neue Fehler.
- Plugin: `steam-millennium` starten, Ausgabe zeigt Name/Anzahl ohne Tempo/Restzeit;
  `GET /plugins/steam-millennium/output` prüfen.
- Live-Test gegen echten Agenten mit aktivem Download (Name erscheint korrekt).

## Out of Scope
- Control-/Millennium-/Launch-Endpunkte und deren Verhalten (bleiben unverändert).
- Speed-/ETA-/Fortschrittslogik wird nicht ersetzt, sondern entfernt.