# Plan: Plugin-System grundlegend verbessern (Rust + Android + Web)

**Ziel:** Das Plugin-System soll von einem "nice-to-have"-Log-Ausgabe-System zu einer echten
Erweiterungsplattform werden, mit der Nutzer und Entwickler den PC-Agenten sinnvoll
erweitern können – ohne den Agenten neu kompilieren zu müssen. Die Verbesserung muss
sowohl auf der Rust-Seite (Agent, Host-API, Sicherheit) als auch auf der Android-Seite
(Marktplatz, Autoren, Konfiguration, Live-Ansicht) spürbar sein.

---

## 1. Ist-Zustand (Basis)

| Bereich | Was existiert | Was fehlt / ist schwach |
|---------|--------------|-------------------------|
| **Rust Host-API** | `pc.log`, `pc.status`, `pc.metrics`, `pc.powerPlan/setPowerPlan`, `pc.shutdown/abort/hibernate`, `pc.games/scanGames/gameConfig`, `pc.steam`, `pc.killProcesses/boost/cleanMemory/isAdmin`, `pc.setStatus`, `pc.now`, `pc.settings` | Kein lokaler Speicher für Plugins, keine Events zwischen Plugins, keine ausgehenden HTTP-Anfragen, keine strukturierten Ausgaben, kein Plugin-zu-Plugin |
| **Plugin-Lebenszyklus** | `activate()` / `tick()` / `stop()`, idle_timeout_s, start/stop per HTTP | Kein Plugin-Update-Check, keine Abhängigkeiten zwischen Plugins, kein "wichtiger" Modus (dauert trotz Idle) |
| **Sandbox** | Kein Dateisystem/Netzwerk/Prozess-Zugriff für JS-Plugins | Berechtigungen sind grob (ganze Gruppen), kein feingrüdiges Allowlisting, keine Ausführungszeit-Limitierung pro tick |
| **Ausgabe** | Ringpuffer 300 Zeilen als reiner Text, `>` Zeilen landen im Journal | Keine strukturierten Ausgaben, keine Metriken-Export, kein Plugin-Event-Stream |
| **Android** | Marktplatz (Katalog, Installieren, Starten, Stoppen, Ausgabe, Einstellungen) | Kein Plugin-Autor/Editor auf dem Handy, keine Live-Grafiken, keine Strukturierte Ausgabe-Ansicht, keine Plugin-Bedingungen für Routinen direkt konfigurierbar |
| **Katalog** | Statische JSON-Dateien auf GitHub, `curl.exe` Download | Keine Signaturprüfung, kein Versions-Update-Check automatisch, kein lokales Entwickler-Plugin |

---

## 2. Verbesserungsvorschläge (Priorisiert)

### P1 – Rust Agent: Erlaubter lokaler Plugin-Speicher (Data Dir)
**Warum:** Plugins können aktuell keine Zustände speichern (außer `settings.json` über die App). Ein Plugin das z. B. "letzten bekannten guten Energieplan" merken will, kann das nicht.

**Was:**
- Jeder Plugin-Ordner bekommt eine `data.json` (oder `state.json`), die nur das Plugin selbst lesen/schreiben darf.
- Neue Host-Funktion: `pc.data()` → liest das JSON-Objekt; `pc.dataSet(obj)` → schreibt es (nur das eigene Plugin, validiert auf max. 64 KB, flache Struktur).
- Kein Dateisystem-Zugriff außerhalb des Plugin-Ordners.

**Android:** Keine Änderung nötig (daten intern im Agent).

---

### P2 – Rust Agent: Strukturierte Plugin-Ausgabe & Event-Stream
**Warum:** `pc.log` produziert reinen Text. Apps können nicht einfach "der Plugin X hat Ereignis Y ausgelöst" auswerten.

**Was:**
- `pc.emit(eventName, payload)` → sendet ein strukturiertes Event an alle Zuhörer (im Agent und über SSE an verbundene Clients).
- `GET /plugins/{id}/events` → liefert die letzten N Events des Plugins als JSON-Array.
- Android: Neue UI-Karte "Plugin-Events" mit live Liste (Filter nach Plugin, Event-Name).

---

### P3 – Rust Agent: Feingründige Berechtigungen & Ausführungs-Limits
**Warum:** Ein Plugin mit `power` darf alles (Shutdown, Hibernate). Ein fehlerhaftes/bösartiges Plugin kann den PC herunterfahren.

**Was:**
- Berechtigungen auf Funktionsebene statt nur Gruppe: z. B. `power:shutdown` statt nur `power`.
- Tick-Zeitlimit: Wenn ein `tick()` länger als 500 ms läuft, wird abgebrochen und geloggt (Boa lässt sich nicht leicht unterbrechen; stattdessen Watchdog-Logik rund um den tick).
- Max. Output-Zeilen pro Plugin bereits 300 – beibehalten, plus `pc.clearLog()`.

---

### P4 – Rust Agent: Plugin-Update-Check & Versionsmanagement
**Warum:** Installierte Plugins werden nie aktualisiert, auch wenn der Katalog eine neuere Version hat.

**Was:**
- `GET /plugins/{id}/update` → prüft Katalog, ob neuere Version verfügbar.
- `POST /plugins/{id}/update` → installiert neuere Version aus Katalog (Backup der alten Dateien).
- Android: Marktplatz zeigt "Update verfügbar" bei Plugins (wie bei Modulen).

---

### P5 – Android: Plugin-Autor / Editor auf dem Handy
**Warum:** Nutzer können Plugins nur installieren, nicht selbst schreiben oder anpassen.

**Was:**
- Neuer Bildschirm "Plugin erstellen" mit Code-Editor (Monaco-ähnlich oder einfaches TextArea mit Syntax-Highlighting).
- Manifest-Editor (ID, Name, Berechtigungen, Intervall, Einstellungen).
- Plugin lokal im Datenordner des Agenten ablegen (über `POST /plugins/{id}/install` mit Inline-Bundle oder direkt Datei schreiben).
- Test-Button: `activate()` / `tick()` einmalig aufrufen und Ausgabe anzeigen.

**Sicherheit:** Nur lokale Plugins (nicht aus dem Katalog) dürfen bearbeitet werden. Katalog-Plugins sind schreibgeschützt.

---

### P6 – Android: Strukturierte Plugin-Ansicht & Live-Grafiken
**Warum:** Die Ausgabe ist reiner Text; man sieht nicht auf einen Blick, ob ein Plugin gesund ist.

**Was:**
- Plugin-Detailseite zeigt: Laufzeit, letzte Output-Zeilen, Events (strukturiert), Data-Zustand (falls P1).
- Bei `pc.metrics()`-nutzenden Plugins: kleine CPU/RAM-Sparkline (aus `pc.metrics()`).
- Farbiger Status-Indikator (grün = läuft, gelb = idle, rot = Fehler).

---

### P7 – Android + Rust: Plugin-Bedingungen für Routinen direkt konfigurierbar
**Warum:** Routinen können bereits auf `plugin` als Bedingung prüfen, aber der Nutzer kann nicht einfach ein Plugin als Bedingung auswählen, das "gesund" oder "eine bestimmte Ausgabe hat" ist.

**Was:**
- Routinen-Bedingung erweitert: Plugin läuft / Plugin hat Event X ausgegeben / Plugin-Data-Wert Y gleich Z.
- Android Routinen-Editor: Dropdown mit installierten Plugins als Bedingung.

---

### P8 – Rust: Webhook / Ausgehende HTTP für Plugins (opt-in)
**Warum:** Plugins sollen an externe Dienste senden können (z. B. Discord, Home Assistant, eigene Server).

**Was:**
- Neue Berechtigung `net:out`.
- `pc.httpFetch(url, {method, body, headers})` → führt erlaubte Anfrage aus (Whitelist der Hosts im Manifest, nur HTTPS, Timeout 10 s, Max 100 KB Antwort).
- Nicht Teil des ersten Releases, aber geplant.

---

## 3. Nicht im ersten Schritt (ausgeschlossen)

- Kein Dateisystem-Zugriff für Plugins (außer eigenem `data.json`).
- Keine ausführbaren Binaries als JS-Plugin (Boa reicht).
- Kein automatisches Starten von Plugins beim Boot (nur auf Anforderung, wie bisher).
- Keine Plugin-zu-Plugin-Code-Freigabe (isolierte Kontexte bleiben).

---

## 4. Meilensteine & Aufgaben

### M1: Rust Basis (Data + Emit + Events)
- [ ] `pc.data()` / `pc.dataSet()` Host-Funktionen + `data.json` pro Plugin
- [ ] `pc.emit(name, payload)` + Event-Ringpuffer pro Plugin
- [ ] `GET /plugins/{id}/events` HTTP-Endpunkt
- [ ] Tick-Watchdog (max. 500 ms) + `pc.clearLog()`
- [ ] `cargo test` grün

### M2: Rust Update-Check
- [ ] `GET /plugins/{id}/update` (Version vergleichen)
- [ ] `POST /plugins/{id}/update` (neu installieren mit Backup)
- [ ] Katalog-Eintrag enthält `version` (bereits da)

### M3: Android Plugin-Autor
- [ ] "Plugin erstellen" Bildschirm (Code + Manifest Editor)
- [ ] Lokales Plugin installieren (Inline-Bundle via `POST /plugins/{id}/install`)
- [ ] Test-Button für `activate()`/`tick()`

### M4: Android Strukturierte Ansicht
- [ ] Plugin-Detail: Events, Data, Status-Indikator
- [ ] Marktplatz: "Update verfügbar" Anzeige für Plugins

### M5: Routinen-Integration
- [ ] Plugin als Routinen-Bedingung (läuft / Event / Data-Wert)
- [ ] Android Routinen-Editor mit Plugin-Dropdown

---

## 5. Android-Build & Release

Der Release-APK baut mit:
```
cd "Android App" && ./gradlew.bat assembleRelease
```
APK: `app/build/outputs/apk/release/app-release.apk`

Release wird mit `gh release upload <tag> app-release.apk --repo ege16tan/pc-steuerung` hochgeladen.

---

## 6. Offene Fragen (zur Entscheidung)

1. Soll `pc.data()` ein flaches Schlüssel-Wert-Objekt sein oder verschachteltes JSON erlauben? (Empfehlung: flach, einfach zu validieren.)
2. Soll `pc.emit()` an alle Plugins senden oder nur an registrierte Zuhörer? (Empfehlung: broadcast an alle, Filter obliegt dem Plugin.)
3. Soll der Android-Editor Syntax-Highlighting bekommen? (Empfehlung: erst ohne, einfacher Texteditor mit Monospace-Font; Highlighting später über Bibliothek.)

---

## 7. Nächster Schritt

Entscheidung welche P1–P8 zuerst umgesetzt werden. Empfohlener Start: **M1** (Data + Emit + Events auf Rust) + **M3** (Android Editor), da das den größten Nutzen bringt mit geringem Risiko.
