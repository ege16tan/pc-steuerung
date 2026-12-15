# ADR-002: Auto-Login nach Wake-on-LAN (Winlogon, One-Shot)

- **Datum:** 2026-11-29
- **Status:** umgesetzt, Tests gruen, Release vorbereitet (v0.20.0)
- **Betroffen:** `PC Agent Rust/` (`winlogon.rs`, `routes.rs`, `page.html`, `app.js`),
  `Android App/`, `AGENTS.md`, `SECURITY.md`

## Kontext

Wake-on-LAN weckt den PC nur bis zum Windows-Sperrbildschirm. Der bisherige
Sonderweg (`POST /unlock` setzt ein Flag, der Agent prueft es beim Start mit
`--check-wol-flag` und laesst den Desktop entsperrt) konnte das nicht leisten:
der Agent laeuft erst, wenn sich bereits ein Benutzer angemeldet hat. Vor der
Anmeldung gibt es keinen Prozess, der etwas entsperren koennte. Ein Flag, das
der Agent nach dem Login liest, ist ausserdem nur ein Zeitfenster, keine
Anmeldung - nach einem Neustart bleibt der Sperrbildschirm.

Gebraucht wird: nach dem Wecken kommt der PC ohne Handeingabe bis zum Desktop,
ohne dauerhaftes Auto-Login und ohne dauerhaft gespeichertes Klartext-Kennwort.
Das Kennwort darf nur kurzzeitig und nur mit ausdruecklicher Bestaetigung ueber
das LAN gehen.

Der Ablauf ist durch die Physik vorgegeben: **vormerken, solange der PC laeuft**
-> herunterfahren -> wecken -> Windows meldet sich einmalig selbst an. Nach
einem kalten WoL-Start ist der Agent erst erreichbar, wenn Windows schon
angemeldet ist; ein nachtraegliches "jetzt aber" gibt es nicht.

## Entscheidung

1. **Windows-Bordmittel statt eigenem Login-Code.** Auto-Login ueber
   `HKLM\SOFTWARE\Microsoft\Windows NT\CurrentVersion\Winlogon`:
   `AutoAdminLogon=1`, `AutoLogonCount=1`, `DefaultUserName`, `DefaultPassword`.
   Windows zaehlt `AutoLogonCount` bei jeder automatischen Anmeldung herunter;
   nach dem einen Start ist wieder der Sperrbildschirm dran.
2. **Vormerken (ARM) statt nachtraeglich entsperren.** `POST /auto-logon` mit
   `{"enabled":true,"user":"...","password":"..."}` schreibt die Werte, solange
   der PC laeuft. Die Clients (Web-UI-Tab "Wake & Login", Android-Seite
   "Wake & Login") stellen "Vormerken" und "Jetzt wecken (WoL)" bewusst als
   zwei getrennte Schritte dar.
3. **Elevation ueber einen schmalen Task, nicht ueber einen Dienst.** Beim
   Agentstart wird einmalig (idempotent) der Task `\PC Agent WoL` angelegt:
   Trigger `ONLOGON`, `HIGHEST`, Aktion
   `cmd.exe /c if exist "<Datenordner>\settings\auto-logon.reg" reg import "<...>" && del /f "<...>"`.
   Der Agent bleibt unelevated und loest den Import nur on-demand mit
   `schtasks /run` aus. Die `.reg` wird als UTF-16 LE mit BOM geschrieben und
   direkt nach dem Import geloescht; scheitert der Import, loescht der Agent
   sie selbst. Der `ONLOGON`-Trigger ist ein bewusst inaktiver Notanker: ohne
   Datei passiert durch `if exist` nichts.
4. **Aufheben (DISARM)** setzt `AutoAdminLogon=0` und loescht `AutoLogonCount`
   sowie `DefaultPassword` (`"Name"=-`, zusaetzlich `reg delete` als
   Sicherheitsnetz). `DefaultUserName` bleibt stehen - unschaedlich und
   verhindert ueberraschende Folge-Boots, falls jemand Auto-Login spaeter
   wieder einschaltet.
5. **API:** `GET /auto-logon` liefert `{enabled, user, auto_logon_count,
   task_ready}` - nie das Kennwort; `task_ready` sagt der UI vorab, ob der
   elevated Task existiert. `POST /auto-logon` verlangt `admin` (`WriteAuth`) **und** die
   Kopfzeile `X-Allow-Insecure-Autologon: 1` (sonst 403). Im Simulationsmodus
   wird nichts geschrieben. Jede Aenderung landet als `autologon` im Journal.
6. **Clients:** Status, Benutzer/Kennwort, Schalter "Klartext ueber das LAN
   erlauben", "Vormerken", "Vormerkung aufheben", getrennt "Jetzt wecken". Die
   Android-App merkt sich das Kennwort nur auf Wunsch - verschluesselt im
   Android-Keystore (eigener Speicher `autologon`, ein Eintrag je Profil) - und
   loescht es beim Aufheben und beim Abwaehlen des Schalters.

## Alternativen

- **`/unlock`-Flag weiterbauen:** wirkungslos. Vor der Anmeldung laeuft kein
  Agent; das Flag kann nur nach dem Login wirken und ist damit kein Auto-Login.
- **Dauerhaftes Auto-Login** (`netplwiz`, Sysinternals Autologon): bequem, aber
  das Kennwort steht dauerhaft im Klartext in der Registry und jeder Neustart
  landet ungefragt auf dem Desktop - verworfen.
- **Credential Provider / eigene Winlogon-DLL:** maechtiger, aber Code im
  Logon-Pfad braucht Signatur und birgt Absturzrisiko (kein Login mehr) - fuer
  einen Heim-PC unverhaeltnismaessig.
- **Windows-Dienst, der den Boot beobachtet:** laeuft vor dem Login und koennte
  als SYSTEM schreiben, oeffnet aber einen dauerhaften Angriffsweg (Dienst +
  IPC) fuer einen Einmal-Vorgang - verworfen.
- **RDP/Remote-Unlock:** braucht einen zweiten Zugangsweg und aendert die
  Sitzungsart; loest das Problem nicht fuer den normalen Start.

## Folgen

- **Klartext im LAN:** Das Kennwort geht unverschluesselt per HTTP an den
  Agenten (TLS ist erst Phase 2, siehe `SECURITY.md`). Nur im vertrauenswuerdigen
  Heimnetz, nur auf einem allein genutzten PC, nur mit gesetztem Haekchen.
- **Kurzzeitig auf der Platte:** Die `.reg` mit `DefaultPassword` liegt fuer
  Sekunden im Datenordner und wird nach dem Import geloescht; bei Fehlern
  loescht der Agent sie ebenfalls. Bleibt der PC zwischen Schreiben und Import
  stehen (Absturz), raeumt der naechste Agentstart bzw. der `ONLOGON`-Task auf.
- **Einmalig Admin-Rechte:** Ein Task mit `HIGHEST` laesst sich nur mit
  Admin-Rechten anlegen. Ohne Task antwortet ARM mit einer klaren Fehlermeldung
  und schreibt nichts; der Agent protokolliert den fehlenden Task beim Start.
- **Kein Diebstahlschutz:** Wer den PC stiehlt und startet, bekommt fuer genau
  einen Boot den Desktop, wenn ARM gesetzt war. Danach ist der Zustand wieder
  normal. BitLocker/Secure Boot ersetzen das nicht; wer das nicht will, hebt
  die Vormerkung nach dem Wecken am laufenden PC wieder auf.
- **Kein Autostart durch diesen Task:** Der Task startet den Agenten nicht und
  ist kein Dienst. Der seit 15.12.2026 bestehende Service-Autostart laeuft
  unabhaengig davon ueber den Mini-Agenten (ADR-001-Nachtrag 2026-12-15).
- **`/unlock`, `--check-wol-flag` und `wol_flag.json` entfallen.** `AGENTS.md`
  und `SECURITY.md` beschreiben jetzt den neuen Weg.

## Ablauf

```
PC laeuft          Agent (unelevated)                  Task \PC Agent WoL (HIGHEST)
   |  POST /auto-logon  |                                        |
   |------------------>| schreibt settings\auto-logon.reg       |
   |                   | schtasks /run ------------------------>|
   |                   |                                        | reg import + del
   |  {ok, enabled}    |                                        |
   |<------------------|                                        |
   |  herunterfahren / WoL                                     |
   v                                                           v
Windows bootet -> Winlogon liest AutoAdminLogon=1, Count=1 -> Anmeldung
             -> Count 0 -> naechster Start wieder Sperrbildschirm
```

## Tests

- `cargo test --bin pc-agent`: `.reg`-Format (UTF-16-BOM, One-Shot-Werte,
  Escaping von `\`/`"`), DISARM-Marker.
- `cargo test --test http_endpoints`: `GET /auto-logon` liefert keinen
  Kennwort-Schluessel und meldet `task_ready`, `POST` ohne Kopfzeile 403,
  `POST` im Simulationsmodus schreibt keine `.reg`.
- Android (`AutoLogonTest`): Parser (inkl. `task_ready`), Body, Kopfzeilenname,
  Profilfelder.
- Von Hand: ARM im Simulationsmodus (UI zeigt Hinweis), ARM im Echt-Modus mit
  anschliessendem `reg query` und `schtasks /query`, dann DISARM.
