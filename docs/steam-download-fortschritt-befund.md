# Steam-Download-Fortschritt: Ursache und Fix

> **Hinweis (29.11.2026):** Der Download-Fortschritt (Prozent/Tempo/Restzeit)
> wurde wieder **entfernt**. Der Steam-Downloader zeigt nur noch, ob geladen
> wird und welches Spiel. Dieses Dokument bleibt als historische Notiz erhalten.

**Datum:** 28.11.2026
**Status:** Historischer Befund; die damalige Prozent-/Tempo-/Restzeit-Anzeige wurde später bewusst entfernt.
**Betroffen:** Agent `%LOCALAPPDATA%\PC Steuerung`, Endpunkt `GET /steam`,
Android-Dauerkarte + `millennium-live`-Plugin

## Problem

Die Prozentanzeige fuer den laufenden Steam-Download blieb auf **0 %** stehen,
obwohl real mehrere GB heruntergeladen wurden. Tempo/Restzeit waren ebenfalls 0.

## Ursache

Steam schreibt die heruntergeladenen Dateien waehrend des Downloads nach

```
steamapps\downloading\<appid>\
```

und verschiebt sie erst beim Abschluss ins Zielverzeichnis. Die Felder
`BytesDownloaded` / `BytesStaged` in `appmanifest_<appid>.acf` bleiben waehrend
dessen auf **0** und werden erst beim Commit aktualisiert.

Der Agent hat ausschliesslich die ACF-Felder gelesen -> 0 %.

### Belege (Beispiel-Rechner)

`<Steam>\steamapps\appmanifest_311210.acf` (Call of Duty Black Ops III):

| Feld | Wert |
|------|------|
| `StateFlags` | 1042 (Update erforderlich + gestartet) |
| `BytesToDownload` | 45 522 071 120 (~45,5 GB) |
| `BytesDownloaded` | **0** |
| `BytesToStage` | 58 179 174 605 (~58,2 GB) |
| `BytesStaged` | **0** |
| `DownloadType` | 1 |

`<Steam>\steamapps\downloading\311210\` enthielt real
**58 177 345 175 Bytes (~55,5 GB)** an Dateien.

Bibliotheken (aus `steamapps\libraryfolders.vdf`, Beispiel):
`C:\Steam`, `D:\SteamLibrary`, `E:\SteamLibrary`.

## Fix (`PC Agent Rust/src/steam.rs`)

1. **`folder_size_recursive(dir)`** (neu, ~Zeile 367): summiert rekursiv alle
   Dateigroessen unter einem Verzeichnis.
2. **`downloading_bytes_in(library, app_id)`** (neu, ~Zeile 389): summiert die
   Dateien in `steamapps\downloading\<appid>\` einer Bibliothek.
3. **`downloads_in()`** (~Zeile 407): `bytes_dl = max(manifest.bytes_downloaded,
   downloading_bytes_in(...))` ueber alle Bibliotheken. Damit ist
   `bytes_downloaded` jetzt der echte Wert, sobald der ACF noch 0 meldet.
4. **`percent`-Feld** (~Zeile 430): nutzt
   `percent(bytes_dl, manifest.bytes_to_download)` statt
   `manifest.percent_combined()`. Grund: `percent_combined()` faellt bei 0 auf
   `percent_staged()` zurueck, das aber ebenfalls 0 ist (siehe Tabelle) -> blieb
   bei 0. Der neue Wert deckt Download UND Staging ab, weil `bytes_dl` bereits
   das Maximum aus ACF und downloading-Ordner ist.

### Erwartetes Ergebnis

`55,5 GB / 45,5 GB` bzw. `55,5 GB / 58,2 GB` -> `percent` kappt bei 100 %
(`percent()` clamped auf 0..100). Anzeige wechselt also von 0 % auf ~95-100 %.

## Bekannte Kleinigkeit

`downloads_in()` hat eine verschachtelte Schleife (innere `for library in
libraries` ueberschattet die aeussere). Funktional korrekt (nimmt Maximum),
aber O(n^2). Bewusst so belassen, um den Fix klein zu halten.

## Offene Schritte

1. `cargo check` in `PC Agent Rust` -> Kompilat pruefen.
2. `cargo test` -> Steam-Tests bestaetigen.
3. Agent mit neuem Binary starten, `curl.exe -s http://127.0.0.1:8000/steam`
   -> `progress_percent` jetzt ungleich 0.
4. Release bauen, Commit, Tag `v0.18.1`, Release anlegen, APK hochladen.

## Nicht von diesem Fix betroffen (pre-existing WIP im Arbeitsbaum)

`app.rs`, `pairing.rs`, `installer/pc-steuerung.iss`, `NetworkDiscovery.kt`,
`register-wol-task.ps1` - nicht committen.