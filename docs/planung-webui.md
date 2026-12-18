# Web-UI: Phasen und offene Punkte

Stand: 02.12.2026 · **Arbeitsliste** (die älteren Phasenlisten in
`docs/architecture/webui-konzept.md` §6–§11 und `docs/planung.md` §8–§10 bleiben als
Historie stehen und sind abgeschlossen).

Dateien der Web-UI: `PC Agent Rust/src/page.html`, `src/app.css`, `src/app.js`
(per `include_str!` im Binary, Routen `/`, `/app.css`, `/app.js`).
Prüfbefehle: `node --check "PC Agent Rust/src/app.js"`, `cargo build --release`,
danach `dist\pc-agent.exe` ersetzen und Service neu starten.

## Erledigt

- [x] **Phase 1–4** (13./14.11.2026): Layout/Kacheln, `/metrics`, `pending_seconds`,
      Hell/System, SSE (`GET /events/stream`), Rollen `admin`/`viewer`, Geräteliste
      über `PC_AGENT_CORS`, Routinen, eigener `<dialog>`-Bestätigungsdialog.
- [x] **Phase 5 – Kachel-Rework gespiegelt** (23.11.2026, Commit `80822ec`):
  - [x] Tab **Systemwerte** (`GET /sensors`, Takt 5 s nur bei offenem Tab, „Nicht
        verfügbar" mit Begründung statt Fantasiewerten)
  - [x] Tab **Warnungen** (`GET /warnings` lesen, Regelsatz per `POST /warnings`
        bearbeiten, aktive und ausgelöste Warnungen, Takt 30 s)
  - [x] **Plugins** als Kachelraster, Detailansicht mit Ausgabe (3 s, nur offen),
        Start/Stop/Entfernen, **Einstellungen aus dem Manifest-Schema**
        (`GET/POST /plugins/{id}/settings`), Steam-Detail, Spiel-Verwaltung
        (Ausblenden/Einblenden, eigene Spiele, Kill-Liste)
  - [x] **Routinen** mit Ereignis-Auslösern, Bedingungen, Schrittkette samt
        Wartezeit, `next_run`, Verlauf, Vorlagen (`GET /routine-templates`)

## Erledigt – Phase W1: Plugin-Katalog

Die Web-UI zeigt installierte Plugins und den Marktplatz.

- [x] Kachel/Abschnitt „Marktplatz" im Plugins-Tab: `GET /plugin-catalog`
      (Einträge mit `id`, `name`, `description`, `version`)
- [x] „Installieren" → `POST /plugins/{id}/install` (nur `admin`), danach Liste neu
      laden; Fehlertext aus `detail` anzeigen
- [x] „Entfernen" gibt es schon in der Detailansicht (`DELETE /plugins/{id}`) –
      im Katalog installierte Einträge als „installiert" markieren
- [x] Abnahme: Installation und Entfernen aktualisieren die Ansicht.
- [x] Offline-Fallback mit Katalogeinträgen ergänzen; aktuell ist der eingebettete Fallback leer.
      Erledigt 19.12.2026: `DEFAULT_CATALOG` bettet `plugin-catalog/plugins.json` per
      `include_str!` ein (4 Einträge: game-optimizer, system-monitor,
      steam-millennium, millennium-live); Test
      `eingebetteter_katalog_fallback_enthaelt_alle_eintraege`. Ohne Netz werden die
      Einträge angezeigt; die Installation selbst braucht weiterhin Internet.

## Erledigt – Phase W2: Log wie in der Android-App (Phase F)

Ursprünglicher Stand vor der Filter- und Suchimplementierung.

- [x] Filter-Chips: Steuerung, Routine, Plugin, Warnung, Fehler (`ok === false`)
- [x] Suchfeld über Aktion + Text
- [x] Zeitgruppen „Heute / Gestern / Älter"
- [x] Fehler hervorheben (Farbe + Text „Fehler"), Leerzustand je Filter
- [x] „Exportieren" als Textdatei (`Blob` + `URL.createObjectURL`, Dateiname
      `verlauf-YYYY-MM-DD.txt`, gefilterter Inhalt)
- [x] Aufbewahrung: Auswahl der geladenen Logzeilen (200/500/1000,
      `GET /log?lines=`), gespeichert in `localStorage`
- [x] Kein Hintergrund-Takt (nur bei offenem Log-Tab), `document.hidden` beachten

## Erledigt – Phase W3: Spiele- und Plugin-Feinschliff

- [x] Eigene **Suchordner** (`scan_paths`) im Spiele-Detail hinzufügen/entfernen
      (Teil von `POST /game-config`)
- [x] Anzeige, ob ein Plugin per Idle-Timeout gestoppt wurde (`idle_timeout_s`,
      letzte Ausgabezeile/Status reicht)
- [x] „Automatisch"/`auto`-Schalter der Spiel-Optimierung sichtbar machen
      (`game-config.auto`)

## Erledigt – Phase W4: Feinschliff, Barrierefreiheit, Bilder

- [x] Sichtprüfung Handy (≤ 520 px) / Tablet / Desktop 1440 px, Abstände der neuen
      Kacheln (Systemwerte, Warnungen, Plugin-Detail) – erledigt 18.12.2026:
      Befunde B1–B5 aus `reports/ui-review-2026-12-16/` behoben (`<main>`-Container,
      umbrechende Energieplan-Knöpfe inkl. passender Titelgröße, nicht mehr
      gestreckter Plugin-Chip, Punkt+Text in aktiven Warnzeilen auf dem Handy,
      einzeilige wischbare Tab-Leiste); neu geprüft in 25 Zuständen, Belege unter
      `reports/ui-review-2026-12-19/`.
- [x] `aria`-Attribute für neue Schalter (`role="switch"` geprüft), Fokus-Reihenfolge,
      Kontrast der Statusfarben – erledigt 18.12.2026: Warnregel-Schalter mit
      regelbezogenem `aria-label` und Fokus-Wiederherstellung nach dem Neuaufbau;
      Plugin-Einstellungs-Schalter per `label for` verknüpft; einheitliche
      `:focus-visible`-Ringe; Pfeiltasten/Pos1/Ende in der Tab-Leiste; `button.go`,
      `button.stop` und Light-Theme `--amb`/`--grn` kontrastreich (≥ 4,5:1, Werte
      nachgerechnet). Nachtrag 19.12.2026: Auch der Nichttext-Kontrast der
      `.switch`-Schalter ist behoben (eigene Theme-Variablen `--switch-off`,
      `--switch-on`, `--switch-knob`; Track/Knopf und Track/Karte jeweils ≥ 3:1,
      Minimum 3,36:1) und `.checkline`-Checkboxen sind 18 × 18 px mit
      `accent-color: var(--teal)`. Finaler Lauf mit 25 Screenshots, 0 JS-Ausnahmen,
      Tastatur-/Fokusprüfung und 215 grünen Rust-Tests: `reports/ui-final-2026-12-19/`.
- [x] Screenshots fürs README (Übersicht, Systemwerte, Warnungen, Plugin-Detail) –
      erledigt 19.12.2026: acht aktuelle Aufnahmen (Desktop/Tablet/Handy, dunkel/hell)
      liegen unter `docs/screenshots/` und sind in `Readme.md` eingebunden; Vorlage
      waren die 25 Aufnahmen aus `reports/ui-review-2026-12-19/` nach den B1–B5-Fixes.
- [x] Fußzeile der Web-UI aktualisieren, falls sie weiterhin eine alte Phase nennt.
      Erledigt 18.12.2026: Fußzeile lautet jetzt schlicht „PC Steuerung · Dashboard“.

## Erledigt – Phase W5: Live statt Polling

- [x] Sensoren über SSE mitliefern (`state`-Ereignis um `sensors` erweitern) statt
      5-s-Polling – erledigt 18.12.2026: `live::state_message` liest die Sensoren
      in `spawn_blocking` und hängt `sensors` (wie `GET /sensors`, bei Fehler
      `null`) an den `state`-Rundruf; die UI übernimmt sie live, `GET /sensors`
      bleibt Fallback im 5-s-Takt nur ohne SSE.
- [x] Plugin-Ausgabe per SSE statt 3-s-Polling (gleiche Bedingung) –
      erledigt 18.12.2026: `LiveMessage::PluginOutput` → SSE-Event `plugin-output`
      mit `{id, output}`; `push_line` verteilt die Pufferausgabe. Die UI hört darauf,
      nur bei offener Detailansicht; der 3-s-Takt bleibt Fallback ohne SSE. Ein
      20-s-Präsenz-Heartbeat (`GET .../output?lines=1`) hält den Idle-Timeout (D2)
      am Leben, solange die Ansicht sichtbar ist.

## Erledigt – technische Kleinigkeiten

- [x] `warnings.rs`: UI und Backend-Grenze gegentesten; das Backend begrenzt auf 3600 s.
      Erledigt 18.12.2026: UI prüft jetzt ebenfalls gegen `WARN_DURATION_MAX_S = 3600`
      (vorher fälschlich 86400), Unit-Test für 3600/3601 und HTTP-Test
      `warnings_dauer_grenze_am_endpunkt` (422 bei 3601 s, 200 bei 3600 s).
- [x] `.pluginRow` in `app.css` ist ungenutzt (aufräumen oder wiederverwenden) –
      am 18.12.2026 geprüft: in `app.css` und im übrigen `PC Agent Rust` nicht
      mehr auffindbar (0 Treffer), nichts zu entfernen.

## Nicht geplant (bewusst)

- Eigener Hub für mehrere Agenten (Geräteliste bleibt Browser-localStorage + CORS)
- Login-Formular im Browser (Basic Auth bleibt)
- Build-Kette/Framework (reines HTML/CSS/JS, `include_str!`)
