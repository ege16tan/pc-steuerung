# Plan: Konfigurierbare Bind-Adresse (Vorlagen + Custom) mit Auto-Neustart

## Ziel

Der Nutzer kann in der Desktop-App die Bind-Adresse des Agenten waehlen:
Vorlagen `0.0.0.0` (LAN, Default) und `127.0.0.1` (nur PC) plus Freitextfeld
(Custom-IP). Die Aenderung wird gespeichert, der laufende Service automatisch
neu gestartet. Wenn Android den Agenten danach noch erreicht, bekommt es einen
kleinen Hinweis „IP geaendert" mit den Knopen „Schliessen" / „Aendern".

## Wichtiger Befund (kein Widerspruch zum Code)

- Der Agent bindet **bereits** an `0.0.0.0:<port>` (`PC Agent Rust/src/main.rs:272`).
  Es gibt **keine** Localhost-Bindung, die entfernt werden muesste.
- Port und Bind sind aktuell fest: Desktop-App setzt nur `PC_AGENT_PORT`
  (`Desktop App/AgentController.cs:128`, `Port = 8000` in Zeile 18).
- Neue, zusaetzliche Moeglichkeit: Bind-Adresse konfigurierbar machen.

## Entscheidungen (binding)

| # | Entscheidung | Begruendung |
|---|--------------|-------------|
| B1 | Vorlagen `0.0.0.0` + `127.0.0.1` + Custom-Freitext, Default `0.0.0.0` | Nutzerwunsch; Default = bisheriges Verhalten (LAN) |
| B2 | Env-Variable `PC_AGENT_BIND` als Uebergabe Desktop-App -> Agent | Konsistent zu `PC_AGENT_PORT`/`PC_AGENT_SIMULATE` |
| B3 | Agent liest `PC_AGENT_BIND` beim Start, Default `0.0.0.0`, Validierung | Bind nur beim Start moeglich; Default = kompatibel |
| B4 | Aenderung = Soft-Change mit Auto-Neustart des Service | Nutzerwunsch; Bind gilt erst nach Neustart |
| B5 | Android-Hinweis nur, wenn Agent danach erreichbar ist | Bei `127.0.0.1` ist Android-LAN-Zugriff tot -> kein Hinweis moeglich |
| B6 | Ungueltige Custom-IP -> kein Speichern, Fehlermeldung in der UI | Verhindert Startfehler des Agenten |

## Aenderungen

### 1) Agent: `PC_AGENT_BIND` lesen und binden
`PC Agent Rust/src/main.rs`
- `main()`: nach der Port-Logik (ab Zeile 55) `bind_host` aus
  `std::env::var("PC_AGENT_BIND")` lesen, trimmen, Default `"0.0.0.0"`.
- Validierung: nur erlauben, wenn `bind_host.parse::<std::net::IpAddr>()` ok ist
  oder `"localhost"`; sonst Default `0.0.0.0` + Logzeile.
- Zeile 272: `TcpListener::bind((bind_host.as_str(), port))`.
- Startmeldung (Zeile 275-278) auf `http://{bind_host}:{port}` anpassen.
- Doku-Kommentar (Zeile 12-14) um `PC_AGENT_BIND` ergaenzen.

### 2) Agent: Bind-Adresse in `/status` und `/pairing-info` melden
`PC Agent Rust/src/routes.rs`
- `status_payload` (ab Zeile 567): `"bind_address": <host>` ergaenzen
  (Quelle: neue `App`-Konstante, siehe unten).
`PC Agent Rust/src/app.rs`
- `App` um Feld `pub bind_host: String` erweitern; im `App::new`-Aufruf aus
  `main.rs` mitgeben (Parameter ergaenzen, Default `0.0.0.0`).
- `App::new`-Signature + alle Aufrufer (u. a. Tests in `routines.rs`,
  `jsplugins.rs`, `tests/http_endpoints.rs`) um den Parameter erweitern bzw.
  mit Default `0.0.0.0` befuellen.

### 3) Desktop-App: Einstellung + UI + Auto-Neustart
`Desktop App/DesktopSettings.cs`
- Neues Feld `public string BindAddress { get; set; } = "0.0.0.0";`
  (Default = bisher). Laden/Save unveraendert (JSON enthaelt es automatisch).
`Desktop App/AgentController.cs`
- `Start()` (ab Zeile 121): `info.Environment["PC_AGENT_BIND"] = <bind>`
  setzen. Quelle: `DesktopSettings.BindAddress` (Ctor-Parameter oder Uebergabe).
- `Port`-Konstante bleibt; unveraendert.
`Desktop App/MainForm.cs`
- UI-Elemente ergaenzen: `ComboBox` (Vorlagen `0.0.0.0`, `127.0.0.1`,
  `Eigene ...`) + `TextBox` fuer Custom-IP + Speichern-Knopf.
- Beim Speichern: Custom-Wert mit `IPAddress.TryParse` pruefen (B6); bei Fehler
  Meldung, kein Speichern. Sonst `_settings.BindAddress = ...; _settings.Save();`
- Auto-Neustart (B4): war der Service aktiv, `_agent.Stop()` dann `_agent.Start()`
  mit neuer Bind; Statusanzeige aktualisieren.
- Bestehende `_settings`-Nutzung (AutoStart, Zeilen 124-130) unveraendert.

### 4) Android: Hinweis „IP geaendert" (nur wenn erreichbar)
`Android App/.../Core.kt`
- `parseStatus` (ab Zeile 116): optionales `bind_address` lesen und in
  `AgentState` (Models.kt) aufnehmen.
`Android App/.../MainActivity.kt`
- Beim Pollen: merken des zuletzt gesehenen `bind_address` (SharedPreferences,
  Key `bind_address`). Aendert er sich, `Snackbar` mit Text „IP geaendert" +
  Aktionen „Schliessen" / „Aendern" (Aendern -> Profil-/Verbindungsscreen).
- `strings.xml`: neue Texte ergaenzen.
- **Einschraenkung (B5):** Haelt der Agent nach der Bind-Aenderung auf
  `127.0.0.1`, erreicht Android ihn nicht mehr -> kein Hinweis. Nur bei
  `0.0.0.0` oder erreichbarer LAN-IP.

### 5) Doku
- `AGENTS.md`: `PC_AGENT_BIND` (Default `0.0.0.0`) neben `PC_AGENT_PORT`
  dokumentieren; Desktop-App-Abschnitt um Bind-Einstellung erweitern.
- `SECURITY.md`/`Readme.md`: Hinweis, dass `127.0.0.1` den LAN-Zugriff (Handy)
  deaktiviert.

## Validierung

1. `cd "PC Agent Rust"` -> `cargo test` (inkl. `tests/http_endpoints.rs`; die
   Tests setzen `PC_AGENT_BIND` nicht -> Default `0.0.0.0`, muessen gruen bleiben).
2. `cargo build --release`.
3. Desktop-App bauen:
   `powershell -ExecutionPolicy Bypass -File "Desktop App\build.ps1"`
   -> `dist\PC Steuerung.exe`.
4. Manuell:
   - Bind auf `127.0.0.1` stellen -> Service startet neu; `curl http://127.0.0.1:8000/status`
     antwortet, `bind_address` = `127.0.0.1`; von anderem Geraet nicht erreichbar.
   - Zurueck auf `0.0.0.0` -> LAN-Zugriff wieder da; Android-Hinweis erscheint,
     sofern erreichbar.
   - Ungueltige Custom-IP -> Speichern wird abgelehnt (Fehlermeldung).
5. Android: `cd "Android App"` -> `gradlew.bat assembleDebug`.

## Risiko / Grenzen

- Bind-Wechsel auf `127.0.0.1` kappt Android/WoL-LAN-Flow bewusst (B5).
- Auto-Neustart unterbrueckt kurz den Dienst (Status wird kurz rot/gelb).
- `App::new`-Signatur aendern -> mehrere Test-Aufrufer anpassen (mechanisch).

## Out of Scope

- „Wie der Service funktioniert" (separater Plan, folgt laut Nutzer spaeter).
- Aenderung des Ports (bleibt 8000).