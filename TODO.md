# TODO – Markt+ & Plugins offline-fähig machen

**Lokaler Spiegel der persistenten Todo in Microsoft To Do** (Liste
**„PC Steuerung“**, Aufgaben mit Präfix **„Markt+“**). Stand: 2026-12-20.
Details, Architektur, Datenformate und Abnahmekriterien:
[`docs/planung-marktplus-plugins.md`](docs/planung-marktplus-plugins.md).

> **Abgelöst am 27.12.2026:** Markt+ und der Plugin-Marktplatz sind aus Android
> und Web-UI entfernt. Die vorhandenen Plugins sind jetzt feste, nicht löschbare
> **PC-Apps** mit An/Aus- und Auto-Start-Schalter; siehe `AGENTS.md`. Die offenen
> Marktplatz-Punkte (Import, signierter Index, Komfort) entfallen; diese Datei
> bleibt als historischer Plan liegen.

## Zugriff / Arbeitsweise

- Diese Datei ist der lokale Spiegel: offene Punkte `[ ]`, erledigte `[x]`.
- In Microsoft To Do (Windows-App „Microsoft To Do“ → Liste „PC Steuerung“ oder
  <https://to-do.office.com/tasks>) liegen dieselben Aufgaben mit Präfix „Markt+“;
  dort abhaken und hier im Spiegel nachziehen.
- Neue Session: `AGENTS.md` lesen → diese Datei lesen → Detailplan lesen →
  `git status` prüfen → offene Punkte in `todo_write` spiegeln → Phase für Phase
  abarbeiten → hier abhaken und Notizen ergänzen.
- `todo_write` ist nur session-lokal; **diese Datei bleibt**.
- Uncommittete Änderungen aus vorherigen Aufgaben nicht zurücksetzen
  (Spielcover, RAM-Benachrichtigung, Prozess-Übersicht, Plugin-Katalog v3 u. a.).

## Leitentscheidung (Vorschlag, vor P2/P4 bestätigen)

- **PC = Quelle & lokaler Plugin-Store; Android = Cache je Profil; GitHub = nur
  optionale Update-Quelle.**
- Routinen bleiben **Core auf dem PC** (`routines.json`, Scheduler im Agenten)
  und laufen ohne Android/GitHub weiter. Android cached sie für Anzeige/Editor;
  echte PC-Aktionen brauchen weiterhin den PC.
- Android führt **keine** PC-JavaScript-Plugins aus; es cached Katalog/Pakete/
  Metadaten und kann Pakete (P4) auf den PC hochladen.

## Offene Entscheidungen (P0)

- [x] Routinen PC-seitig lassen + Android-Cache (Empfehlung: ja) oder lokale
      Android-Routinen nur für lokale Aktionen (P4)?
- [x] Plugin-Pakete komplett auf Android cachen und per Upload auf den PC
      übertragbar machen (Empfehlung: ja)?
- [x] GitHub-Refresh manuell/optional (Empfehlung) oder automatisch bei Verbindung?
- [x] Welche zusätzlichen Markt+-Features sind zuerst gewünscht (Backlog 3.3 im
      Detailplan)?
      Entscheidung 2026-12-20: Empfehlungen übernommen (Routinen PC-seitig,
      Paket-Cache ja, GitHub-Refresh nur manuell, Zusatzfeatures später/P4).

## P1 – PC-Plugin-Store + Offline-Endpunkte

- [x] **P1a:** Lokalen Store `%LOCALAPPDATA%\PC Steuerung\plugin-store\` anlegen:
      `plugin-bundles.json` + `<id>.json`-Pakete; Hash-/Größenprüfung; kaputte
      Dateien tolerieren.
- [x] **P1b:** Eingebaute Bundles (`game-optimizer`, `system-monitor`,
      `steam-millennium`, `millennium-live` bzw. alle Katalogpakete) beim Build
      einbetten und beim ersten Start in den Store schreiben (Offline-Seed).
- [x] **P1c:** Agent-Endpunkte ergänzen: `GET /plugin-bundles` (Index inkl.
      Status/Rechten/SHA/Size) und `GET /plugin-bundles/{id}` (Paket); bestehendes
      `GET /plugin-catalog` auf lokalen Store umstellen und kompatibel erweitern.
- [x] **P1d:** `POST /plugins/{id}/install` und Update nutzen zuerst den lokalen
      Store; GitHub nur optionale Auffrischung. Ältere Endpunkte/Antwortfelder
      bleiben kompatibel. Tests für Offline-Install, Hash-Fehler, Store-Refresh.
- [x] **P1e:** Doku aktualisieren (`AGENTS.md`, `plugin-catalog/README.md`,
      ggf. `docs/README.md`) und deployed/verifiziert notieren.
      Doku aktualisiert; Stand getestet, aber **nicht deployed** (Dienst auf
      Port 8000 läuft noch mit der alten EXE).

## P2 – Android-Cache

- [x] **P2a:** Cache-Helfer (app-privater Ordner je Profil + SharedPreferences-
      Metadaten) für Plugin-Katalog, Plugin-Liste, Pakete und Module-Katalog;
      robuste Parser + Unit-Tests.
- [x] **P2b:** Beim Start zuerst Cache anzeigen, dann PC-Agent abfragen und Cache
      aktualisieren; offline klarer Hinweis „Zuletzt bekannter Stand: …“.
- [x] **P2c:** Paket-Cache mit SHA-256-Prüfung, Größenlimit, Aufräumen alter
      Versionen; optional Abruf über `GET /plugin-bundles/{id}`.
- [x] **P2d:** Routinen und Vorlagen cachen; Routinen-Seite zeigt Cache zuerst,
      offline Hinweis und keine vorgetäuschten Schreib-/Run-Aktionen.
- [x] **P2e:** Tests für kaputten Cache, Profiltrennung, Offline/Online-Wechsel.
      (18 PluginCache-Tests; Gerätetest im Flugmodus steht noch aus.)

## P3 – Markt+ UI neu aufbauen

- [x] **P3a:** Markt+-Seite in klare Bereiche: Core/Basis, Android-Module,
      PC-Plugins, Cache-/Offline-Status; ehrliche Herkunfts-Labels.
- [x] **P3b:** Plugin-Zeilen/Details mit Version, Größe, Rechten, installiert /
      Update verfügbar / offline gecacht; Install/Update weiter über PC-Agent.
- [x] **P3c:** Bestehende Seiten (Routinen, Plugins, Prozess-Übersicht) verlinken
      ohne Doppelung; Module klar als „in der App enthalten“ kennzeichnen.
      (Android hat keine Prozess-Übersicht; nur Routinen + Plugins verlinkt.)
- [ ] **P3d:** UI-Check (Screenshots/Headless) und Android-Build/Tests.
      Build/Tests grün (7 MarketPlugins-Tests); Screenshot am Gerät offen
      (kein Emulator/Gerät verbunden).

## P4 – Optional / später

- [ ] `POST /plugin-bundles/import` (admin, Größenlimit, ID/Version/SHA-Prüfung):
      gecachtes Android-Paket auf den PC übertragen; UI-Aktion „Auf PC übertragen“.
- [ ] Signierter Index / `minAgentVersion` + Kompatibilitätswarnungen.
- [ ] Lokale Android-Routinen nur für lokale Aktionen (nur falls P0 das will).
- [ ] Weitere Markt+-Komfortfeatures: Suche/Filter, Icons/Kategorien, Cache
      verwalten/leeren, Favoriten, Detailseite mit Hash/Größe.

## Verifikation vor Abschluss

- [x] Rust: `cd "PC Agent Rust"` → `cargo test --quiet` und `cargo build --release --quiet`.
- [x] Android: `cd "Android App"` → `gradlew.bat testDebugUnitTest` und
      `gradlew.bat assembleDebug` (ggf. `-PdebugWithReleaseKey=true`).
- [x] Neue/geänderte Web-Assets mit `node --check` prüfen.
      (keine Web-Assets geändert; `node --check app.js` trotzdem grün.)
- [ ] Offline-Testlauf: Agent ohne Internet starten, Store/Index lesen, Installation
      eines eingebauten Plugins; Android mit Flugmodus/ohne PC aus Cache öffnen.
      Rust-Teil erledigt (Release-EXE mit temporärem Datenordner auf Port 18399:
      Seed 4 Pakete, Katalog, Paket-Hash, 404, Offline-Install system-monitor).
      Android-Teil am Gerät offen.
- [ ] Deploy nur nach Tests, mit Backup; destruktive Aktionen nicht ungefragt
      auf dem echten PC ausführen.

## Notizen / Übergabe

- 2026-12-20: Analyse mit Claude (`claude-marktplus`) + Code-Prüfung abgeschlossen;
  Detailplan und diese Todo erstellt. **Noch keine Implementierung begonnen.**
- Offene Punkte aus P0 zuerst mit dem Nutzer klären; P1 ist davon unabhängig
  startbar (lokal Store + Seed + Endpunkte).
- 2026-12-20 (Umsetzung): P1, P2, P3 mit Claude umgesetzt.
  - Rust: `plugin-store` mit Seed, `/plugin-bundles`, `/plugin-bundles/{id}`,
    `/plugin-catalog` (Store, catalogVersion 2), `POST /plugin-catalog/refresh`;
    Install/Update aus dem Store. `cargo test` 202 + 16 + 15 + 4 grün,
    `cargo build --release` grün. Release-Smoke-Test auf Port 18399 mit
    temporärem Datenordner grün (danach beendet, echter Dienst unberührt).
  - Android: `PluginCache.kt` (je Profil, atomar, SHA-256, 1 MiB-Limit),
    Cache-first für Plugins/Katalog/Routinen/Vorlagen/Modulkatalog,
    Offline-Hinweise + gesperrte Schreibaktionen; Markt+ mit vier Bereichen,
    PC-Plugin-Zeilen mit Version/Größe/Rechten/Quelle/Status.
    `testDebugUnitTest` (u. a. 18 PluginCache-, 7 MarketPlugins-Tests) und
    `assembleDebug` grün.
  - Integration: `store_listing` liefert `source` je Plugin nachgezogen.
  - Offen: Deploy auf den laufenden Dienst, Sichtprüfung/Flugmodus-Test auf
    einem echten Android-Gerät, P4 (Import-Upload, signierter Index, lokale
    Routinen, Komfortfeatures).
  - Bekannte Risiken: Refresh schreibt Pakete vor dem Index (Abbruch dazwischen
    lässt den Index veraltet); Refresh/Install ohne Sperre; 1-MiB-Limit nur für
    Netz-Downloads; sehr schneller Profilwechsel in Android theoretisch mit
    altem Cache-Stand möglich; installierte Plugins ohne Katalogeintrag
    erscheinen nicht in Markt+, nur auf der Plugins-Seite.
