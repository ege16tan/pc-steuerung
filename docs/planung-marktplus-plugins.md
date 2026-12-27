# Markt+ & Plugins – Offline-Architektur (Arbeitsplan)

> **Historisch seit 27.12.2026:** Markt+ und der Plugin-Marktplatz wurden aus
> Android und Web-UI entfernt. Die vier eingebauten Plugins sind jetzt feste,
> nicht löschbare PC-Apps mit An/Aus- und Auto-Start (siehe `AGENTS.md`).

Stand: **2026-12-20** · Status: **P1–P3 umgesetzt und getestet (nicht deployed); P3-Geräte-Check, Offline-Test am Handy und P4 offen** – Details in [`../TODO.md`](../TODO.md)
Letzte Analyse: Claude-Review (`claude-marktplus`) + Code-Prüfung im Repo.

Kurzfassung: **PC ist die Quelle, Android ist ein schlauer Cache, GitHub ist nur
eine optionale Update-Quelle.** Der Kern (Steuerung, Timer, Verlauf, Routinen)
bleibt unverändert; Markt+ wird ehrlicher und offline-fähiger.

---

## 0. Wie man auf die Todo zugreift (für neue Sessions)

Die **persistente Todo liegt in Microsoft To Do**:

- **App:** unter Windows „Microsoft To Do“ öffnen (Startmenü) bzw. im Browser
  <https://to-do.office.com/tasks> → linke Seitenleiste → Liste
  **„PC Steuerung“** → Aufgaben mit dem Präfix **„Markt+“**.
- Dort liegen alle Arbeitspakete aus diesem Plan (P0–P4 + Verifikation), z. B.
  „Markt+ P1a: PC-Plugin-Store plugin-store mit Index und Paketdateien anlegen“.
  Die vorhandene ältere Aufgabe „Markt+ mit besserem Plugin-System“ bleibt
  zusätzlich in der Liste stehen.
- [`../TODO.md`](../TODO.md) im Repo-Root ist der **lokale Spiegel** derselben
  Aufgaben mit Checkboxen (`[ ]` / `[x]`), damit neue Agenten-Sessions die Liste
  ohne UI-Zugriff lesen und pflegen können.
- Dieser Plan (`docs/planung-marktplus-plugins.md`) beschreibt Hintergründe,
  Architektur, Datenformate, Fallstricke und Abnahmekriterien.

### Ablauf in einer neuen Session

1. [`../AGENTS.md`](../AGENTS.md) lesen (Projektregeln, Builds, Sicherheitsregeln).
2. [`../TODO.md`](../TODO.md) lesen (Spiegel der MS-To-Do-Liste „PC Steuerung“,
   Aufgaben mit Präfix „Markt+“) – dort stehen die offenen Arbeitspakete.
3. Diesen Plan lesen (mindestens Abschnitte 1–5 und die Phase, die bearbeitet wird).
4. `git status` prüfen: Es gibt **uncommittete Änderungen aus vorherigen Aufgaben**
   (Game-Cover/Metadaten, RAM-Benachrichtigung, Prozess-Übersicht `/apps`, diverse
   Fixes). Diese nicht zurücksetzen oder überschreiben.
5. Die offenen Punkte aus `TODO.md` in das Session-Tool `todo_write` übernehmen
   (Spiegel für die Oberfläche; das Tool ist **nur session-lokal**).
6. Phase für Phase arbeiten. Nach jedem erledigten Punkt:
   - die Aufgabe in **Microsoft To Do** (Liste „PC Steuerung“) abhaken,
   - im lokalen Spiegel `TODO.md` `[ ]` → `[x]` setzen,
   - Ergebnis/Abweichungen kurz im Statuskopf oder unter „Notizen“ ergänzen,
   - Tests/Builds laut Abschnitt 6 ausführen.
7. Am Ende: offene Punkte in `TODO.md` stehen lassen, Übergabe notieren
   (was ist deployed? was ist nur gebaut? welche Entscheidung ist noch offen?).

### Zugriff auf die Dateien

- **Microsoft To Do:** App „Microsoft To Do“ → Liste **„PC Steuerung“** →
  Aufgaben mit Präfix „Markt+“ (alternativ <https://to-do.office.com/tasks>
  mit demselben Microsoft-Konto). Neue Agenten-Sessions können die App per
  Computer-Use öffnen, müssen es aber nicht: `TODO.md` reicht zum Lesen.
- Agent-Tools: `read`/`edit`/`apply_patch` mit `TODO.md` bzw.
  `docs/planung-marktplus-plugins.md`.
- Shell: `Get-Content .\TODO.md`, `Get-Content .\docs\planung-marktplus-plugins.md`.
- Editor/VS Code: Datei direkt öffnen; die Checkboxen sind normale Markdown-Tasks.

> `todo_write` ist ein Session-Werkzeug und überlebt eine neue Session nicht.
> Deshalb sind **Microsoft To Do (Liste „PC Steuerung“)** und der lokale Spiegel
> `TODO.md` die dauerhaften Listen; neue Sessions spiegeln sie nur.

### Prompt-Vorschlag für die neue Session

> Lies `AGENTS.md`, `TODO.md` und `docs/planung-marktplus-plugins.md`. Die
> persistenten Aufgaben stehen in Microsoft To Do in der Liste „PC Steuerung“
> (Präfix „Markt+“); `TODO.md` ist der lokale Spiegel. Übernimm die offenen Punkte
> in `todo_write` und arbeite Phase P1 ab. Beachte die offenen Entscheidungen in
> Abschnitt 7. Nichts deployen, was nicht getestet ist; destruktive Aktionen
> (Shutdown/RAM-Clean/Plugin-Kill) nicht ungefragt auf dem echten PC ausführen.

---

## 1. Ziel

1. **Markt+ neu überarbeiten:** klare Trennung zwischen Core, Android-Modulen und
   PC-Plugins; ehrliche Status-Anzeige; offline nutzbarer Katalog; mehr Komfort
   (Rechte, Größe, Cache-/Update-Status, Filter) ohne den Kern zu brechen.
2. **Plugins liegen auf dem PC:** Pakete und Index im PC-Datenordner, eingebaute
   Pakete direkt mitgeliefert. GitHub wird nur noch für optionale Aktualisierungen
   neuer Katalogeinträge gebraucht – nicht für den laufenden Betrieb.
3. **Android cached:** Katalog, Plugin-Liste, Pakete, Routinen und Vorlagen werden
   je Profil lokal gespeichert. Ohne PC/GitHub zeigt Android den letzten bekannten
   Stand klar als offline markiert; Kern-Funktionen und bereits eingerichtete
   Routinen auf dem PC laufen weiter.
4. **Routinen bleiben Core:** Sie laufen auf dem PC-Agenten (`routines.json`, Takt
   10 s) und brauchen **kein GitHub**. Android ist Bedienoberfläche + Cache. Echte
   PC-Aktionen (Shutdown, Ruhezustand, Energieplan) brauchen den PC; Android kann
   sie nicht allein ausführen.

### Nicht-Ziele (bewusst)

- Kein Ausführen von PC-JavaScript-Plugins auf Android (die Plugins nutzen die
  Boa-Engine und `pc.*`-Host-Funktionen des Rust-Agenten).
- Keine `local_runner`-Routinen auf Android in P1–P3 (nur optional P4, siehe unten).
- Kein Zwang zu GitHub im Offline-Betrieb; keine automatischen Hintergrund-Downloads
  ohne Nutzeraktion.

---

## 2. Ist-Analyse (Stand 2026-12-20)

| Bereich | Heute | Problem für Offline/Cache |
|---|---|---|
| **Markt+ (Android)** | Katalog aus `module-catalog/modules.json` per HTTPS von GitHub raw; lokaler Fallback = 2 fest einprogrammierte Module (`timer`, `log`). Installiert-Status + Versionen in SharedPreferences (`installed_modules`, `module_versions`). | Module laden **keinen Code**; Features sind in der App kompiliert (`SUPPORTED_MODULES`, `MODULE_TIMER`, `MODULE_LOG`). Remote-Katalog wird nicht persistiert → offline fehlen neue Katalogeinträge. |
| **PC-Plugins** | JavaScript-Bundles (JSON: Manifest + `files{}`) im Datenordner `%LOCALAPPDATA%\PC Steuerung\plugins\<id>`. Katalog `plugin-catalog/plugins.json` (GitHub raw + `include_str!`-Fallback im Agenten). Installation/Update per `curl` von GitHub mit Pflicht-SHA-256. | Katalog/Install/Update hängen an GitHub. Eingebettete Bundles sind nur Metadaten-Fallback; Pakete selbst liegen nicht lokal vor. |
| **Android-Plugin-Ansicht** | `GET /plugins` und `GET /plugin-catalog` vom PC-Agenten; nur im Speicher (`plugins`, `pluginCatalog`), kein Datei-Cache. | Ohne PC-Verbindung nach App-Neustart leer; keine Offline-Anzeige. |
| **Routinen** | `routines.json` im PC-Datenordner; Scheduler im Rust-Agenten (`routines.rs`, alle 10 s); Android liest/schreibt nur per HTTP (`GET/POST/DELETE /routines`, `/routine-templates`). | **Laufen auf dem PC weiter, auch ohne Android/GitHub.** Android hat keinen Cache → ohne PC keine Anzeige/Bearbeitung. Plugin-abhängige Bedingungen brauchen das jeweilige Plugin auf dem PC (lokal installiert, nicht GitHub). |

Wichtige Korrektur zum Claude-Review: „Ohne PC-Verbindung funktionieren Routinen
nicht“ gilt nur für die **Android-Bedienung**. Der PC-Agent führt fällige Routinen
weiter aus, solange der PC läuft. Plugin-Pakete werden nur beim Installieren/
Aktualisieren von GitHub geladen; installierte Plugins laufen lokal.

---

## 3. Zielarchitektur

### 3.1 PC = Autorität & lokaler Plugin-Store

Neuer Store im Datenordner:

```
%LOCALAPPDATA%\PC Steuerung\plugin-store\
  plugin-bundles.json        # Index: Metadaten + SHA-256 + Dateiname
  game-optimizer.json        # Paket = bestehendes Bundle-Format (id, version, entry, permissions, ..., files{})
  system-monitor.json
  steam-millennium.json
  millennium-live.json
  ...
```

- **Seed:** Die eingebauten Pakete werden vom Agenten/Installer mitgeliefert
  (`include_str!` oder `plugin-catalog/*.json` beim Build eingebettet) und beim
  ersten Start in den Store geschrieben, falls dort noch nichts liegt. Damit
  funktionieren Basis-Plugins ohne Internet.
- **Indexformat** (Erweiterung des bestehenden Katalogformats, tolerant lesen):

```json
{
  "catalogVersion": 2,
  "source": "pc-local",
  "plugins": [
    {
      "id": "game-optimizer",
      "name": "Game Optimization",
      "description": "…",
      "version": "3",
      "file": "game-optimizer.json",
      "sha256": "…64 Hex…",
      "permissions": ["log", "status", "metrics", "power", "games", "process"],
      "builtin": true
    }
  ]
}
```

- **GitHub nur optional:** `plugin-catalog/plugins.json` bleibt als Remote-Feed
  bestehen. Ein Refresh (z. B. `POST /plugin-catalog/refresh` oder Aktion in der
  UI) lädt den Feed und neue Pakete nach SHA-256-Prüfung in den lokalen Store.
  Schlägt das fehl, bleibt der lokale Store unverändert. Kein Stillstand ohne Netz.
- Installierte Plugins bleiben wie bisher in `plugins\<id>` (Manifest + Dateien,
  `settings.json`/`data.json` bleiben Nutzerdaten). `install`/`update` schreiben
  zuerst aus dem Store; GitHub wird nur bei fehlendem Paket als optionale Quelle
  versucht (oder gar nicht, wenn ein Refresh-Schalter aus ist).
- Bestehende Endpunkte bleiben kompatibel:
  - `GET /plugin-catalog` liefert zusätzlich `available`, `update_available`,
    `sha256`, `size`, `permissions`, `bundled`, `source` (alte Felder bleiben).
  - `POST /plugins/{id}/install` / `POST /plugins/{id}/update` nutzen den Store.
- **Neue Endpunkte (Vorschlag):**
  - `GET /plugin-bundles` → lokaler Index (Metadaten + Status, ohne Code).
  - `GET /plugin-bundles/{id}` → Paket-JSON aus dem Store (auch wenn nicht
    installiert), für Android-Cache.
  - `POST /plugin-bundles/import` (P4, admin/WriteAuth): Android lädt ein
    gecachtes Paket hoch; Agent prüft ID/Version/SHA-256 und legt es im Store ab.
    Kein automatisches Starten; danach kann der Nutzer es installieren.
- Sicherheit: nur HTTPS für Remote-Downloads, SHA-256 Pflicht, Bundle-ID muss zur
  Katalog-ID passen, Größenlimit (z. B. 1 MiB pro Bundle), Pfade nur sichere
  Dateinamen; Rechte stehen im Manifest und werden in der UI angezeigt.

### 3.2 Android = Cache je Profil

- App-privater Ordner, z. B.
  `filesDir/plugin-cache/<profileId>/` (Profile-ID aus `ProfileStore`):
  - `plugin-catalog.json` (letzter PC-Katalog + `fetchedAt`)
  - `plugins.json` (letzte `GET /plugins`-Liste)
  - `bundles/<id>-<version>.json` (SHA-geprüfte Pakete, optional/P2)
  - `routines.json`, `routine-templates.json`
  - `modules-catalog.json` (Remote-Modulkatalog, bisher nicht persistiert)
- SharedPreferences nur für kleine Metadaten (z. B. Profil-Zuordnung,
  `fetchedAt`); große Inhalte als Dateien.
- **Ladereihenfolge:** Speicher → Disk-Cache (sofort anzeigen, „Offline · Stand …“)
  → PC-Agent aktualisiert (bei Erfolg Cache atomar schreiben) → lokaler
  eingebauter Fallback (bei Modulen `defaultCatalog()`; bei Plugins ggf.
  mitgelieferter Index).
- **Fehler/Toleranz:** kaputtes JSON → Cache ignorieren, kein Crash; alte Agenten
  ohne neue Felder → alte Felder weiter parsen. Pro Paket gilt SHA-256; alte
  Versionen beim Update aufbewahren/aufräumen.
- **Routinen-Cache:** `GET /routines` + `GET /routine-templates` cachen;
  Routinen-Seite zeigt zuerst Cache, dann Netz. Offline: Anzeige mit Hinweis
  „PC nicht erreichbar – nur zuletzt bekannter Stand; Ausführen/Ändern braucht
  den PC“. Schreibaktionen offline nicht vortäuschen (kein Queue im MVP;
  optional später).
- Plugin-Install/Update auf Android bleibt Steuerung des PC-Agenten (HTTP POST);
  Android führt keine JS-Plugins aus. Der Paket-Cache dient Offline-Wissen und
  (P4) Upload, nicht lokaler Ausführung.

### 3.3 Markt+ Neuaufbau (Android)

Der Kern bleibt: **Basis** (An/Aus, Status, Ruhezustand, Energieplan) und
kompilierte Module (`timer`, `log`) funktionieren immer offline. Markt+ macht den
Unterschied transparent:

- **Bereiche/Tabs (Vorschlag):**
  1. **Core / Basis** – immer dabei, nicht deinstallierbar, Herkunft „App“.
  2. **Android-Module** – kompiliert, Installation = Freischalten per Flag;
     Katalog aus Cache/Fallback, deutlich als „in der App enthalten“ markiert.
  3. **PC-Plugins** – echte Pakete (Markt+ für den Agenten): installiert /
     verfügbar / Update / offline gecacht; Rechte, Größe, Version, Quelle
     (PC-Store / GitHub / Cache).
  4. **Routinen** – bleiben eigene Kachel/Seite; Markt+ kann auf Vorlagen/
     Erweiterungen verweisen (z. B. Plugins, die Routine-Events liefern).
- **Klare Labels:** „Lokal verfügbar (offline)“, „Nur mit PC-Verbindung“,
  „Update über PC/GitHub“, „Quelle: PC-Store“, „Zuletzt synchronisiert: …“.
- **Mehr Markt+ Features (Backlog, nach P1–P3):** Suche/Filter, Icons/Kategorien,
  Rechte-Übersicht, Detailseite mit Beschreibung/Größe/Hash/Version, Cache
  verwalten/leeren, „Installiert“-Filter, optional Favoriten. Keine erfundenen
  Downloads: Module bleiben ehrlich als bereits enthalten beschriftet.
- **ID-Namensräume:** Android-Module und PC-Plugins nicht vermischen
  (z. B. Anzeige-Typ `module` vs. `plugin`; IDs bleiben in ihrem jeweiligen
  Katalog). Ein Modul „routines“ gibt es nicht – Routinen sind Core.

### 3.4 Routinen (Core bleibt)

- Ausführung bleibt im PC-Agenten (`routines.json`, Scheduler, History) – auch
  ohne Android und ohne Internet.
- Android cached Liste/Vorlagen für Anzeige und schnellere UI; Schreib-/Run-
  Aktionen brauchen PC-Verbindung und zeigen sonst klaren Fehler.
- Plugin-Bedingungen (`conditions.plugin`, Plugin-Events/Data) funktionieren mit
  lokal installierten PC-Plugins ohne GitHub.
- Optional P4: „lokale Android-Routinen“ nur für Aktionen, die das Handy selbst
  kann (z. B. lokale Erinnerung/Benachrichtigung zu Zeit/Idle); echte PC-Aktionen
  brauchen weiterhin den PC. Nicht im MVP.

---

## 4. Datenformate & Verträge (Vorschlag, beim Umsetzen finalisieren)

### `GET /plugin-bundles` (neu, Auth lesen)

```json
{
  "catalogVersion": 2,
  "source": "pc-local",
  "synced_at": "2026-12-20 17:00:00",
  "plugins": [
    {
      "id": "game-optimizer",
      "name": "Game Optimization",
      "description": "…",
      "version": "3",
      "sha256": "…",
      "size": 3924,
      "permissions": ["log", "status", "metrics", "power", "games", "process"],
      "installed": true,
      "installed_version": "3",
      "update_available": false,
      "available": true,
      "bundled": true
    }
  ]
}
```

### `GET /plugin-bundles/{id}` (neu, Auth lesen)

Liefert das Paket-JSON (Bundle-Format mit `files`), das Android cachen und im
P4-Fall wieder hochladen kann. 404 mit klarer Meldung, wenn nicht im Store.

### `GET /plugin-catalog` (bestehend, erweitert)

Kompatibel bleiben: `plugins[]` mit `id`, `name`, `description`, `version`,
`installed`, `kind`; zusätzliche Metadaten (siehe oben) sind optional und
tolerant zu lesen.

### Android-Cache-Dateien (Vorschlag)

```
filesDir/plugin-cache/<profileId>/plugin-catalog.json
filesDir/plugin-cache/<profileId>/plugins.json
filesDir/plugin-cache/<profileId>/bundles/<id>-<version>.json
filesDir/plugin-cache/<profileId>/routines.json
filesDir/plugin-cache/<profileId>/routine-templates.json
filesDir/module-cache.json
```

Jede Datei enthält `{ "fetchedAt": <epoch_ms>, "data": … }` oder eine
vergleichbare Hülle; Parser müssen alte/fehlende Hüllen tolerieren.

---

## 5. Phasen & Abnahmekriterien

Detailed checklist lives in [`../TODO.md`](../TODO.md). Hier die Reihenfolge und
Definition of Done:

### P0 – Entscheidungen (kurz, vor P2/P4)
- [ ] Routinen bleiben PC-seitig + Android-Cache? (Empfehlung: ja; sonst P4
      „lokale Android-Routinen“ nur für lokale Aktionen planen)
- [ ] Sollen Plugin-Pakete komplett auf Android gecacht und per Upload auf den
      PC übertragbar sein? (Empfehlung: ja, Cache + P4-Import)
- [ ] GitHub-Refresh: manuell in der UI oder automatisch bei Verbindung?
      (Empfehlung: manuell/optional, kein Zwang)
- [ ] Welche zusätzlichen Markt+-Features sind gewünscht? (Backlog in 3.3)

### P1 – PC-Plugin-Store + Offline-Endpunkte
- [ ] Store-Ordner + Index + Paket-Seed aus eingebetteten Bundles.
- [ ] `plugin-store`-Modul/Funktionen im Agenten (laden, schreiben, Hash prüfen,
      Index aktualisieren, kaputte Dateien tolerieren).
- [ ] `GET /plugin-bundles`, `GET /plugin-bundles/{id}`; `GET /plugin-catalog`
      auf Store umstellen und Felder erweitern.
- [ ] Install/Update aus Store zuerst; GitHub nur optionale Auffrischung;
      bestehende Tests + neue Tests für Offline/Store/Hash.
- **DoD:** Agent startet ohne Internet; `GET /plugin-bundles` liefert die
  eingebauten Pakete; Installation eines eingebauten Pakets klappt ohne GitHub;
  manipuliertes Paket/ falscher Hash wird abgelehnt; alte Endpunkte kompatibel.

### P2 – Android-Cache
- [ ] Cache-Helfer (Datei + SharedPreferences) in `Plugins.kt` / neuer Datei
      `PluginCache.kt`; Unit-Tests für Serialisierung/ Kaputtheit/Profiltrennung.
- [ ] Plugin-Katalog + Plugin-Liste beim Start aus Cache, dann PC-Refresh.
- [ ] Paket-Cache (`GET /plugin-bundles/{id}`) inkl. SHA-256-Prüfung und
      Größenlimit; alte Versionen aufräumen.
- [ ] Routinen + Vorlagen cachen; Routinen-Seite zeigt Cache + Offline-Hinweis.
- [ ] Module-Catalog (GitHub) persistieren; Fallback bleibt.
- **DoD:** App-Neustart ohne PC/GitHub zeigt letzten Katalog, letzte Plugins und
  Routinen mit Offline-Hinweis; online aktualisiert sich der Cache; kein Crash
  bei kaputtem Cache.

### P3 – Markt+ UI neu
- [ ] Markt+-Seite mit Bereichen Core / Android-Module / PC-Plugins / Cache-
      Status; ehrliche Herkunfts- und Offline-Labels.
- [ ] Detailansicht/Zeilen mit Version, Größe, Rechten, Installiert/Update/
      Cache-Status; Install/Update weiter über PC-Agent.
- [ ] Verweise auf Prozess-Übersicht/Plugin-Details (bestehende Seiten) ohne
      Doppelung; bestehende Routinen-Seite bleibt erreichbar.
- **DoD:** Screenshots/Headless-Check der neuen UI; installierte Module und
  Plugins klar unterscheidbar; offline keine falschen „Installieren“-Aktionen.

### P4 – Optional / später
- [ ] `POST /plugin-bundles/import` (Android-Cache → PC-Store) inkl. Auth,
      Größenlimit, Hash-Prüfung; UI: „Auf PC übertragen“ wenn online.
- [ ] Signierter Index / `minAgentVersion`, Kompatibilitätswarnungen bei alten
      APK-/Agent-Versionen.
- [ ] Lokale Android-Routinen nur für lokale Aktionen (falls P0 das will).
- [ ] Weitere Markt+-Komfortfeatures aus Backlog 3.3.

---

## 6. Verifikation & Build (Erinnerung)

- Rust: `cd "PC Agent Rust"` → `cargo test --quiet`, `cargo build --release --quiet`.
- Android: `cd "Android App"` → `gradlew.bat testDebugUnitTest` und
  `gradlew.bat assembleDebug` (bzw. `-PdebugWithReleaseKey=true` für Update über
  die Release-Installation). Kein `assembleRelease` ohne Keystore-Prüfung.
- Web-UI-Assets: `node --check "PC Agent Rust/src/app.js"` (und bei Änderungen an
  `apps.html` den Script-Block extrahieren und mit `node --check` prüfen).
- Deploy nur nach erfolgreichen Tests; Agent-Backup anlegen, Dienst sauber
  stoppen/starten (Desktop-Watchdog kurz pausieren), danach `/status`, `/apps`,
  `/plugin-bundles` lesend prüfen.
- **Keine destruktiven Aktionen** (Shutdown, RAM-Clean, Prozesse killen,
  Plugin-Start mit echtem Optimieren) ohne ausdrückliche Rückfrage auf dem echten PC.

### Aktueller Arbeitsstand (nicht verlieren)

Uncommittete Änderungen aus den vorherigen Aufgaben (Stand 2026-12-20) betreffen
u. a.: Android-Spielcover/Metadaten (`GameCover.kt`, `GameMetadata.kt`, `Games.kt`,
`MainActivity.kt`, `strings.xml`), RAM-Bereinigung/Benachrichtigung
(`MainActivity.kt`, `app.rs`, `routes.rs`, `jsplugins.rs`, `Desktop App/`),
Web-UI-Prozess-Übersicht (`apps.rs`, `apps.html`, `app.js`, `page.html`),
Plugin-Katalog v3 (`plugin-catalog/`) und weitere Fixes. Vor Beginn
`git status`/`git diff --stat` prüfen; nichts davon zurücksetzen.

---

## 7. Risiken & offene Entscheidungen

| Risiko | Auswirkung | Gegenmaßnahme |
|---|---|---|
| Versionskonflikte (alte APK/alter Agent) | Felder fehlen, UI zeigt Unsinn | tolerante Parser (`optJSON*`/`serde default`), `minAgentVersion` (P4), alte Felder beibehalten |
| Veralteter Android-Cache | Nutzer sieht alte Plugins/Routinen | `fetchedAt` anzeigen, „Aktualisieren“-Button, online automatisch aktualisieren |
| Doppelte IDs Modul/Plugin | falsche Installation | getrennte Listen/Typen, keine Vermischung |
| Sicherheit | manipulierte Pakete | HTTPS-Pflicht, SHA-256-Pflicht, Größenlimits, Rechteanzeige, kein Auto-Start |
| Speicher/Dateien | Cache wächst | nur Metadaten + aktuelle Pakete cachen, alte Versionen aufräumen |
| Erwartung „Android führt Plugins/Routinen allein aus“ | Enttäuschung | klare Labels „PC erforderlich“; P4 nur für echte lokale Aktionen |

**Vor Umsetzung von P2/P4 mit dem Nutzer klären:** Routinen PC-seitig lassen
(Empfehlung) oder lokal auf Android? Paket-Cache komplett + Upload? GitHub-Refresh
manuell? Welche Markt+-Zusatzfeatures zuerst?
