# Plugin-Katalog

Hier liegen die Pakete fuer die PC-Apps des PC-Agenten. Ein Paket ist **eine
JSON-Datei** mit Manifest und Quelltext – kein ZIP, keine zusaetzliche Crate.
Eingebaut und ausgeliefert werden zwei Pakete: `game-optimizer.json` und
`system-monitor.json`. Der fruehere Markt+ ist entfernt; `plugins.json` ist der
alte Katalogindex und nur noch Test-Fixture.

## Aufbau eines Pakets

Datei: `plugin-catalog/<id>.json`

```json
{
  "id": "mein-plugin",
  "name": "Mein Plugin",
  "description": "Was das Plugin macht (ein Satz).",
  "version": "1",
  "entry": "main.js",
  "permissions": ["log", "status"],
  "interval_ms": 2000,
  "idle_timeout_s": 300,
  "files": {
    "main.js": "\n// Code hier\nfunction tick() { pc.log(\"hallo\"); }\n"
  }
}
```

| Feld           | Bedeutung                                                        |
| -------------- | ---------------------------------------------------------------- |
| `id`           | Kleingeschrieben, ohne Pfad (`a-z`, `0-9`, `-`, `_`, `.`).       |
| `name`         | Anzeigename der PC-App.                                          |
| `description`  | Kurzbeschreibung.                                                |
| `version`      | Text, z. B. `1`. Wird beim Installieren ins Manifest uebernommen.|
| `entry`        | Einstiegsdatei, Standard `main.js` (muss in `files` stehen).     |
| `permissions`  | Freigegebene Host-Funktionen, siehe unten.                       |
| `interval_ms`  | Takt fuer `tick()`; `0` = kein Takt.                             |
| `idle_timeout_s`| Kompatibilitaetsfeld: wird beim Start ignoriert (Laufzeitwert `0`); Apps laufen bis zum manuellen Stop oder Dienstende. Ohne Angabe gelten 300 s als Manifest-Default. |
| `settings`     | Optionales Einstellungs-Schema, siehe unten. Ohne den Block gibt es keine Einstellungen. |
| `files`        | Dateiname -> Inhalt (alles, was das Plugin braucht).             |

Neue Plugins bestehen also **nur aus Manifest und `files`** – der Agent legt
daraus den Ordner `<Datenordner>\plugins\<id>` mit `plugin.json` und den
Dateien an. Es gibt keinen Installer und keine EXE.

## Rechte (`permissions`)

| Recht     | Funktionen im Plugin                                  |
| --------- | ----------------------------------------------------- |
| `log`     | `pc.log(text)` (Zeilen mit `>` landen im Journal)     |
| `status`  | `pc.status()`, `pc.events()`, `pc.gameConfig()`       |
| `metrics` | `pc.metrics()` (CPU/RAM)                              |
| `power`   | `pc.powerPlan()`, `pc.setPowerPlan()`, `pc.shutdown()`, `pc.abort()`, `pc.hibernate()` |
| `games`   | `pc.games()`, `pc.scanGames()`                        |
| `process` | `pc.killProcesses()`, `pc.boost()`, `pc.cleanMemory()`, `pc.isAdmin()` |
| `settings`| `pc.settings()` (die eigenen Einstellungen als Objekt)  |
| `data`    | `pc.data()`, `pc.dataSet(werte)` (eigene `data.json`, max. 64 KiB) |
| `emit`    | `pc.emit(name, payload)` (strukturiertes Ereignis fuer Routinen) |

Ohne passendes Recht wirft der Aufruf einen Fehler. Zusaetzlich gibt es immer
`pc.setStatus(text)` und `pc.now()`. Ausnahme: `pc.settings()` ohne Freigabe
`settings` liefert ein **leeres Objekt** statt eines Fehlers.
`settings.json` und `data.json` sind Laufzeitdaten des Nutzers und werden
nicht ueber `GET /plugins/<id>/bundle` exportiert.

## Einstellungen (`settings`)

Ein Plugin darf Felder beschreiben, die die App einstellen kann. Das Schema
steht im Manifest/Paket, die Werte liegen im Plugin-Ordner in `settings.json`
(flaches Objekt `{"key": wert}`) – diese Datei gehoert dem Nutzer, sie wird
**nicht** mit `GET /plugins/<id>/bundle` exportiert und beim Deinstallieren
mit geloescht.

```json
"settings": [
  {"key": "refresh_s", "label": "Aktualisierung (s)", "type": "number", "default": 5, "min": 1, "max": 600},
  {"key": "mode", "label": "Modus", "type": "select", "default": "auto", "options": ["auto", "manuell"]},
  {"key": "notify", "label": "Benachrichtigen", "type": "switch", "default": true},
  {"key": "name", "label": "Name", "type": "text", "default": ""}
]
```

| Feld      | Bedeutung                                                        |
| --------- | ---------------------------------------------------------------- |
| `key`     | Schluessel in `settings.json` und `pc.settings()`; `[a-z0-9_]+`, eindeutig, hoechstens 20 Felder. |
| `label`   | Beschriftung in der Oberflaeche, darf nicht leer sein.           |
| `type`    | `text`, `number`, `switch` oder `select`.                        |
| `default` | Standardwert; fehlt er, gilt `""`, `min`/`0`, `false` bzw. die erste Option. |
| `min`/`max`| Nur bei `number` erlaubt.                                       |
| `options` | Nur bei `select`, mindestens eine Option.                        |

Ungueltige Felder (unbekannter Typ, doppelter Key, `select` ohne Option,
`min`/`max` bei `text`, Standardwert ausserhalb der Grenzen) werden
**verworfen**, nicht das ganze Plugin: der Agent schreibt den Grund beim
Laden ins Journal. Manifeste ohne `settings` verhalten sich wie bisher.

Der Code liest die Werte so:

```js
function tick() {
  var settings = pc.settings();          // {} ohne Freigabe "settings"
  pc.log("Aktualisierung: " + settings.refresh_s + " s, Modus " + settings.mode);
}
```

Endpunkte (Agent): `GET /plugins/<id>/settings` liefert
`{"schema": [...], "values": {...}}`, `POST /plugins/<id>/settings` mit
`{"values": {...}}` prueft und speichert (nur `admin`; 400 bei unbekanntem
Key, 422 bei ungueltigem Wert, 404 bei unbekanntem Plugin).

## Eintrag in `plugins.json`

`plugins.json` gehoert zum frueheren Markt+ (entfernt) und wird nur noch in Tests
eingebunden. Fuer `POST /plugin-catalog/refresh` gilt weiter: Ein Paket wird
ueber diesen Index gefunden, mit `url` (HTTPS) und `sha256`:

```json
{
  "id": "mein-plugin",
  "name": "Mein Plugin",
  "description": "Was das Plugin macht (ein Satz).",
  "version": "1",
  "url": "https://raw.githubusercontent.com/ege16tan/pc-steuerung/main/plugin-catalog/mein-plugin.json",
  "sha256": "64 STELLEN HEX, GROSS- ODER KLEINSCHREIBUNG"
}
```

Das Feld `url` ist fuer den Refresh Pflicht (HTTPS). Bestehende Eintraege nicht umbenennen: die `id` ist der
Schluessel fuer Installation und Deinstallation.

`url` muss mit `https://` beginnen. `sha256` ist **Pflicht**: der Agent laedt
nur ueber HTTPS (auch bei Weiterleitungen) und installiert ein Paket bzw.
aktualisiert es nur, wenn der SHA-256-Hash der heruntergeladenen Datei mit
`sha256` uebereinstimmt. Fehlt der Hash oder passt er nicht, bricht die
Installation mit einer Fehlermeldung ab, bevor etwas geschrieben wird. Nach
jeder Aenderung an `plugin-catalog/<id>.json` muss der Hash in `plugins.json`
neu berechnet werden:

```powershell
.\scripts\new-plugin.ps1 -Id "mein-plugin" -UpdateHash
```

## Wie der Agent laedt (Plugin-Store)

Der Agent arbeitet lokal: `<Datenordner>\plugin-store\` enthaelt den Index
`plugin-bundles.json` (Metadaten, SHA-256, Dateiname je Paket) und je Paket
`<id>.json`. Die zwei eingebauten Pakete (`game-optimizer.json`,
`system-monitor.json`) sind per `include_str!` eingebettet (einzige Quelle in
`SEED_PACKAGES`) und beim Start geseedet (`jsplugins::seed_store`), wenn Paket
oder Index fehlt, kaputt ist oder das eingebaute Paket neuer ist. Ohne Internet
funktionieren die festen PC-Apps und die Installation aus dem Store.

1. `GET /plugin-catalog` (gleich `GET /plugin-bundles`) liest nur den Store, ohne
   Code und ohne Netz. `GET /plugin-bundles/<id>` liefert das gespeicherte Paket.
2. `POST /plugins/<id>/install` installiert aus dem Store. Die SHA-256 der
   Paketdatei muss zum Index passen, die `id` im Paket muss stimmen. Fehlt der
   Eintrag, antwortet der Agent mit 400 „steht nicht im Store“. Start danach per
   `POST /plugins/<id>/start`.
3. `POST /plugins/<id>/update` nutzt den Store-Index. Der alte Ordner wird als
   `<dir>.bak` gesichert und bei Fehler zurueckgespielt.
4. `POST /plugin-catalog/refresh` (Schreib-Recht, nur manuell, kein Auto-Refresh)
   laedt `CATALOG_URL` ueber `curl.exe` (nur HTTPS, `--max-time 20`) und neuere
   Pakete. Jedes Paket wird gegen den Feed-Hash und die ID geprueft, erst danach
   geschrieben. Schlaegt ein Schritt fehl, bleibt der Store unveraendert.

## Neues Paket anlegen

Nicht von Hand kopieren, sondern:

```powershell
.\scripts\new-plugin.ps1 -Id "mein-plugin" -Name "Mein Plugin" `
  -Description "Was es macht." -Permissions "log","status" -IntervalMs 2000
```

Das Skript legt `plugin-catalog/<id>.json` mit einem leeren `main.js`-Geruest
an und traegt den Eintrag inklusive `sha256` in `plugins.json` ein. Doppelte
IDs werden abgelehnt; bestehende Eintraege bleiben erhalten. Nach dem Fuellen
von `main.js` den Hash mit `-UpdateHash` neu setzen.
