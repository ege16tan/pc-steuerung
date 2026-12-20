# PC-Steuerung per Handy: Übersicht

**Ziel:** Eine Android-App, mit der man den PC im Heimnetz einschalten, herunterfahren, in den Ruhezustand versetzen und den Energieplan ändern kann. Dazu eine Statusanzeige, ein Bestätigungsdialog vor dem Herunterfahren und ein Timer.

**Geltungsbereich:** Nur lokal im Heimnetz. Kein Zugriff von unterwegs, kein Port im Router, kein VPN.

---

## 1. Entschieden

### Funktionen
| Funktion | Umsetzung |
|---|---|
| Einschalten | Wake on LAN: Magic Packet per UDP-Broadcast, direkt vom Handy |
| Herunterfahren | Agent-Endpunkt `POST /shutdown` (mit Verzögerung) |
| Abbrechen | Agent-Endpunkt `POST /abort` (`shutdown /a`) |
| Ruhezustand | Agent-Endpunkt `POST /hibernate` |
| Energieplan wechseln | Agent-Endpunkt `POST /power-plan` (`powercfg /setactive`) |
| Status | Agent-Endpunkt `GET /status`: Online-Zustand und aktiver Plan |

### Energiepläne (GUIDs, sprachunabhängig)
- Höchstleistung: `8c5e7fda-e8bf-4a96-9a85-a6e23a8c635c`
- Ausbalanciert: `381b4222-f694-41f0-9685-ff5bb260df2e`
- Energiesparmodus: `a1841308-3541-4fab-bc81-f71556f20b4a`

### PC vorbereiten
- **BIOS/UEFI:** "Wake on LAN" bzw. "Power On by PCI-E" aktivieren.
- **Netzwerkkarte** (Geräte-Manager): Energieverwaltung "Gerät kann den Computer aus dem Ruhezustand aktivieren" an, Erweitert: "Wake on Magic Packet" an.
- **Schnellstart ausschalten:** Systemsteuerung → Energieoptionen → "Auswählen, was die Ein/Aus-Tasten tun" → Schnellstart deaktivieren. **Nicht** `powercfg /h off` verwenden, das schaltet auch den Ruhezustand ab.
- **Ethernet:** WoL funktioniert zuverlässig nur über Kabel, nicht über WLAN.
- **Router:** Feste IP per DHCP-Reservierung für den PC.

### Agent auf dem PC
- **Rust**, eine einzelne EXE in `PC Agent Rust/` (keine Python-Installation).
- Basic Auth mit Benutzername/Passwort (PBKDF2-Hash in `credentials.json`);
  localhost ohne Login. Alter Token-Schutz über `X-Token` bleibt als Fallback.
- Datenordner: `%LOCALAPPDATA%\PC Steuerung`.
- **Firewall:** Port 8000 nur für `LocalSubnet` erlaubt.
- **Autostart:** Die alten Aufgaben (`\PC Agent`, `\PC Steuerung Agent`,
  `\PC Steuerung Tray`) bleiben deaktiviert; die Desktop-App startet manuell.
  Dauerlaeufer ist der Mini-Agent (`pc-mini-agent.exe`) als Windows-Dienst
  `pc-mini-agent` (LocalSystem, Starttyp automatic, `--service`, ab dem Boot/vor
  der Anmeldung). Der Installer braucht einmalig UAC (`PrivilegesRequired=admin`),
  registriert den Dienst, richtet `HKLM\SOFTWARE\PC Steuerung` ein und entfernt
  den alten HKCU-Run `PCMiniAgent` (HKCU nur noch Dev-/Portable-Fallback ohne
  Dienst). Der Dienst startet den Service beim Anmelden einmalig
  (`ServiceAutoStart`) oder auf Anforderung von Desktop/Android (siehe
  ADR-001-Nachtrag 2026-12-15 und `docs/architecture/mini-agent-android.md`).
- Eingebaute Tools, die aufgerufen werden: `shutdown`, `powercfg`.

### Android-App
- **Kotlin + Jetpack Compose + Material 3**
- **Netzwerk:** HTTP-Aufrufe an den Agenten (Basic Auth)
- **Speicher:** SharedPreferences für Profile (IP, Port, Login, MAC)
- **WoL:** `DatagramSocket` aus der Java-Standardbibliothek, keine extra Bibliothek
- **Berechtigungen:** `INTERNET`, `ACCESS_WIFI_STATE`
- **Entwicklung:** Android Studio (VS Code geht, ist aber aufwendiger)

### Statusanzeige (drei Zustände)
Kein Ping, da Windows Ping oft blockiert. Stattdessen Verbindungsversuch auf Port 8000 und Abfrage von `/status`.

| Zustand | Bedeutung | Mögliche Aktion |
|---|---|---|
| Grün | PC an, Agent läuft | Herunterfahren, Ruhezustand, Energieplan |
| Gelb | PC an, Agent antwortet nicht | Hinweis, Agent neu starten |
| Grau | PC aus | Einschalten (WoL) |

---

## 2. Historische Wunschliste (Status aktualisiert)

| Feature | Status |
|---|---|
| Statusanzeige mit drei Zuständen | Umgesetzt; inzwischen um Start-/Fehlerzustände ergänzt |
| Android-Widget für Ein/Aus | **Verworfen** (v0.9.5 entfernt, war nie gewollt) |
| Bestätigungsdialog vor Herunterfahren | Umgesetzt |
| Timer "in X Stunden herunterfahren" | Umgesetzt; Countdown wird vom Agenten verwaltet |
| Abbrechen (`/abort`) | Umgesetzt im Agenten |
| PWA-Weboberfläche auf dem PC | Verworfen |
| Zugriff von unterwegs (VPN/Tailscale) | Verschoben, nicht nötig für den Heimnetz-Betrieb |

---

## 3. Testplan

1. **WoL testen** mit einer fertigen App aus dem Play Store, bevor eigener Code entsteht.
2. **Agent starten** und mit `curl` prüfen: `/status`, `/abort`.
3. **Herunterfahren testen** mit `/shutdown?delay=60`, danach mit `/abort` abbrechen.
4. **Energieplan testen** mit `/power-plan`, danach `powercfg /getactivescheme` prüfen.
5. **Ruhezustand testen** mit `/hibernate`, vorher `powercfg /a` prüfen, ob "Ruhezustand" aufgeführt ist.
6. **Android-App** bauen und gegen den Agenten testen.

---

## 4. Einmalige PC-Einrichtung

Die folgenden Punkte sind keine offenen Entwicklungsaufgaben, sondern eine
Checkliste für die Einrichtung auf einem konkreten PC. Sie hängen vom Gerät und
Heimnetz ab.

- [ ] Windows-Version des PCs
- [ ] PC per Ethernet verbunden?
- [ ] Rust-Agent gebaut bzw. Installer installiert
- [ ] Feste IP im Router vergeben
- [ ] MAC-Adresse der Netzwerkkarte ermittelt
- [ ] Broadcast-Adresse des Heimnetzes festgelegt (z. B. `192.168.1.255`)
- [ ] WoL mit fertiger App getestet
- [x] Autostart über Aufgabenplanung: bewusst deaktiviert; stattdessen Mini-Agent als Windows-Dienst `pc-mini-agent` (LocalSystem, automatic, ab dem Boot; Installation mit einmaligem UAC; HKCU-Run nur Dev-/Portable-Fallback; startet den Service beim Anmelden, `ServiceAutoStart`)
- [ ] Energiepläne auf dem PC geprüft (`powercfg /list`), falls ein Plan fehlt
- [x] Android-App: Ein/Aus, Status, Energieplan, Bestätigungsdialog
- [x] Timer und Countdown umgesetzt
- [x] Routinen statt Zeitplan (Auslöser + Aktionen, PC bleibt wach/entsperrt,
      umgesetzt v0.14.0)
- [x] Name und Design der App festgelegt: PC Steuerung

---

## 5. Bekannte Einschränkungen

- **WLAN:** WoL meist unzuverlässig, Ethernet nutzen.
- **Laptops:** WoL aus dem Ausschaltzustand oft unzuverlässig, je nach Hersteller.
- **Energiesparmodus der Netzwerkkarte** kann WoL aus dem Standby verhindern.
- **Energieplan ändern:** `powercfg` braucht teils Admin-Rechte. Dann den Dienst als Admin starten.
- **OEM-Geräte:** Manche Hersteller entfernen den Energiesparmodus. Dann schlägt der Wechsel fehl.
- **Android 12+:** Hintergrund-Einschränkungen. Aufrufe aus dem Vordergrund sind meist unkritisch.
- **Code:** Die Beispiele sind noch nicht getestet.
- **Lokal only:** Außerhalb des WLANs ist die App nicht nutzbar. Das ist bewusst so gewählt.

---

## 6. Änderungsverlauf

- Korrektur: Der Schnellstart wird in den Energieoptionen deaktiviert, nicht über `powercfg /h off`, da sonst der Ruhezustand wegfällt.
- Statusprüfung über Port-Verbindung und `/status`, statt Ping.

---

## 7. Spiel-Optimierung (Plugin, 13.11.2026)

**Entscheidung:** Die Spiel-Optimierung ist ein **Plugin**, kein fester Button-Zustand.
Der Agent startet `game-optimizer.exe` nur auf Anforderung (Web-UI/App) und beendet
es danach wieder – nichts läuft dauerhaft im Hintergrund. Die Main-App gibt das
Signal, das Plugin arbeitet.

**Ablauf:**

1. **Web-UI-Tab „Game Optimization“**: Spiele scannen (Steam, Epic, GOG, eigene
   Ordner), Profil pflegen (Kill-Liste, Suchordner, Automatik), Spiel wählen und
   „Optimieren“ – oder „Automatisch optimieren“ (Agent erkennt das laufende Spiel).
2. **Plugin**: Energieplan → Höchstleistung, Kill-Liste schließen, Arbeitsspeicher
   bereinigen, Spiel-Priorität hoch.
3. **Beenden**: `stop` setzt den vorherigen Energieplan zurück. Beendete Apps
   werden bewusst nicht neu gestartet.

**Arbeitsspeicher:** nachgebaut nach dem Vorbild *Mem Reduct* (Henry++, GPL-3.0):
`EmptyWorkingSet` für die Working Sets und
`NtSetSystemInformation(SystemMemoryListInformation, MemoryPurgeStandbyList)` für
die Standby-Liste. **Kein Code übernommen** (Lizenz), Credits in `CREDITS.md`.
Die Standby-Bereinigung braucht Administratorrechte; ohne Admin wird nur getrimmt.

**Endpunkte:** `GET /plugins`, `POST /plugins/{id}/start?game=&auto=`,
`POST /plugins/{id}/stop`, `GET /plugins/{id}/output`, `GET /games`,
`POST /games/scan`, `GET /game-config`, `POST /game-config`.

**Offen:** Kill-Liste je Spiel (statt global), Spiel-Erkennung über Prozesspfad
statt Dateiname, optionaler Auto-Rücklauf nach X Minuten.

---

## 8. Web-Oberfläche Phase 1 (13.11.2026, Historie)

Die Vorlage `docs/architecture/webui-konzept.html` wird als dunkles Dashboard umgesetzt, aufgeteilt
in `page.html` (Gerüst), `app.css` und `app.js` – alle drei per `include_str!` im Binary.

**Damals entschieden:** ein Gerät (keine Geräte-Sidebar), keine Benutzer/Rollen, Polling alle
2 s mit Pause bei verstecktem Tab, nur dunkel (Farben als CSS-Variablen), Labels ab
12 px, Status mit Text und Symbol, CSRF-Kopfzeile `X-PC-Steuerung: 1` für localhost.

**Enthalten:** Status und Steuerung, Energieplan, Timer (Ring nur mit im Browser
gemerkter Gesamtdauer), Ereignisse, Verlauf (`/log`), Ersteinrichtung mit QR,
Game-Kachel mit Spielauswahl/Start/Stop/Scan, Fehlerzustand bei 401/Timeout.

**Noch offen (Phase 2):** `GET /metrics` für CPU/RAM (bis dahin zeigt die Kachel `–`),
`pending_seconds` in `/status`, Wake-Fallback-MAC, SSE, mehrere PCs, Rollen/Rechte.

---

## 9. Web-Oberfläche Phase 2 (13.11.2026, Historie)

- **`GET /metrics`** – `cpu_percent` (eine Nachkommastelle), `cpu_cores`, `ram_used_mb`,
  `ram_total_mb`, `ram_percent`, `uptime_s`. CPU aus zwei `GetSystemTimes`-Stichproben
  (die erste Antwort ist `null`), RAM über `GlobalMemoryStatusEx`, Laufzeit über
  `GetTickCount64` – alles in `src/metrics.rs`, ohne neue Crate.
- **`/status` erweitert** – `pending_seconds` (Gesamtdauer), `device_name`,
  `wol_enabled`. Dadurch zeigt der Timer-Ring auch nach einem Neuladen den Fortschritt.
- **`POST /wake` ohne `mac`** – nutzt die eingerichtete MAC aus `device.json`;
  ohne Wake-on-LAN antwortet der Agent mit 422.
- **Darstellung** – System/Hell/Dunkel über `data-theme` (Palette in CSS-Variablen,
  Auswahl in `localStorage` unter `pcTheme`), Umschalter in der Kopfzeile.
- **UI** – echte CPU-/RAM-Kacheln mit Sparkline (letzte 30 Messungen im Browser),
  Wake-Knopf ohne MAC-Eingabe.

**Damals offen:** SSE, mehrere PCs (CORS), Rollen/Rechte – inzwischen umgesetzt.



## 10. Web-Oberfläche Phase 4: Routinen (14.11.2026, Historie)

**Ziel:** Auslöser + Aktionen im Agenten statt eines externen Zeitplans, dazu
ein eigener Bestätigungsdialog (letzter offener Punkt aus dem Phase-3-Konzept).

**Damals entschieden:**

- **Auslöser:** Uhrzeit (`HH:MM`, optional Wochentage Mo–So) oder „nur manuell“.
  Ereignis-Auslöser wurden später ergänzt (Spiel beendet, Download fertig, Idle).
- **Aktionen:** Herunterfahren (Verzögerung), Ruhezustand, Energieplan; bis zu
  drei je Routine, höchstens 20 Routinen.
- **Einschalten entfällt:** Der Agent läuft nur bei eingeschaltetem PC; WoL
  bräuchte ein zweites Gerät oder einen RTC-Wake-Timer.
- **Verpasste Zeiten werden nicht nachgeholt** (kein Überraschungs-Shutdown
  nach dem Aufwachen).
- **Rechte:** `admin` verwaltet/startet, `viewer` liest nur.
- **Aktionsschicht:** Routinen nutzen dieselbe Aktionsschicht (`src/actions.rs`)
  wie HTTP-Aufrufe; Aktionen sind echt. Der frühere Simulationsmodus wurde
  vollständig entfernt.

**Technik:**

- `src/routines.rs`: Modell (`routines.json`), Validierung, `parse_time`,
  `matches_day`, `is_due`, `next_run`, Ausführung, Schleife alle 10 s.
  `last_run` (Minute) wird **vor** der Aktion gespeichert und verhindert
  Doppelauslösung auch nach einem Neustart.
- `src/actions.rs`: `perform_shutdown`/`perform_hibernate`/`perform_power_plan`
  – von HTTP-Handlern und Routinen gemeinsam genutzt.
- Endpunkte: `GET /routines`, `POST /routines` (Upsert), `DELETE /routines/{id}`,
  `POST /routines/{id}/run`; `GET` liefert zusätzlich `next_run`/`next_in`.
- Web-UI: Kachel „Routinen“ (Liste, An/Aus, „Jetzt“, Löschen, Formular) und
  `<dialog>`-Bestätigung statt `window.confirm()` für alle destruktiven Aktionen.

**Verifiziert:** `cargo test` 56 grün (9 neue Routine-Tests, 1 Aktions-Test);
`node --check` sauber; Live-Test auf Port 8123: Routine feuert in der aktuellen
Minute innerhalb von 10 s, `last_run` gesetzt, `next_in` zeigt den Folgetag,
manueller Lauf, 422 bei ungültiger Zeit, 200/404 beim Löschen, 403 ohne
CSRF-Kopfzeile.

**Damals offen:** Ereignis-Auslöser und Routinen in der Android-App. Beide Punkte wurden später umgesetzt.

---

- Verbindung nur im Heimnetz, VPN aus dem Plan entfernt.
- Weboberfläche auf dem PC verworfen.


## Aktueller Dokumentationsstand (02.12.2026)

Diese Planungsdatei enthält weiterhin historische Spezifikationen. Die aktuellen Betriebs- und Entwicklungsangaben stehen in AGENTS.md, ROADMAP.md und docs/planung-webui.md. Historische Web-UI-Phasen sind in docs/architecture/webui-konzept.md beschrieben.
