# ADR-002: Auto-Login nach Wake-on-LAN (Winlogon, One-Shot)

- **Datum:** 2026-11-29
- **Status:** umgesetzt, Tests gruen, Release vorbereitet (v0.20.0)

> **Stand: Phase 0 – LAN gesperrt:** `POST /auto-logon` nur von localhost.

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
Das Kennwort darf nur kurzzeitig und nur mit ausdruecklicher Bestaetigung an den
Agenten auf demselben PC gehen; `POST /auto-logon` ist auf Loopback
(`127.0.0.1`/`::1`) beschraenkt, Aufrufe aus dem LAN lehnt der Agent mit 403 ab.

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
3. **Elevation ueber einen schmalen Task, nicht ueber einen Dienst.** Der Agent
   versucht beim Start einmalig (idempotent), den Task `\PC Agent WoL` anzulegen:
   Trigger `ONLOGON`, `HIGHEST`, Aktion
   `cmd.exe /c if exist "<Datenordner>\settings\auto-logon.reg" reg import "<...>" && del /f "<...>"`
   (bewusst **ohne** aeussere Anfuehrungszeichen um die `if`-Kette: `cmd.exe /c`
   strippt fuehrende/schliessende Quotes und wuerde den Pfad mit Leerzeichen
   zerlegen; die Pfade selbst stehen in Quotes). Der Agent laeuft unelevated,
   deshalb scheitert `schtasks /Create /RL HIGHEST` im Normalfall mit
   „Zugriff verweigert“ und der Task fehlt. Fuer diesen Fall gibt es den
   Einrichtungsweg per UAC (Punkt 7).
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
   elevated Task existiert. `GET /auto-logon` bleibt wie bisher auch aus dem LAN
   erreichbar (dort Auth). `POST /auto-logon` ist nur von Loopback
   (`127.0.0.1`/`::1`) erlaubt; Aufrufe aus dem LAN beantwortet der Agent mit
   HTTP 403 und JSON `{ok:false, detail}`. Zusaetzlich verlangt er `admin`
   (`WriteAuth`) **und** die Kopfzeile `X-Allow-Insecure-Autologon: 1` (sonst
   403). Jede Aenderung wirkt echt und landet als `autologon` im Journal.
6. **Clients:** Status, Benutzer/Kennwort, Schalter "Klartext per HTTP (ohne
   TLS) erlauben", "Vormerken", "Vormerkung aufheben", getrennt "Jetzt wecken".
   Vormerken geht nur direkt am PC ueber localhost; Aufrufe aus dem LAN lehnt
   der Agent mit 403 ab. Die Android-App merkt sich das Kennwort nur auf Wunsch
   - verschluesselt im Android-Keystore (eigener Speicher `autologon`, ein
   Eintrag je Profil) - und loescht es beim Aufheben und beim Abwaehlen des
   Schalters.
7. **Einmalige Einrichtung aus der Web-UI per UAC (Nachtrag).** Fehlt der Task
   (`GET /auto-logon` liefert `task_ready:false`), zeigt der Tab „Wake & Login“
   fuer `admin` den Knopf „Einmalig als Administrator einrichten“ (viewer sehen
   nur den Hinweis). Nach einem eigenen `<dialog>`-Bestaetigungsdialog (Hinweis
   auf den folgenden UAC-Dialog) ruft die Web-UI
   `POST /auto-logon/setup-task` auf:
   - **Zugriff:** nur Loopback (`ConnectInfo`, sonst 403), zusaetzlich
     `WriteAuth` (Rolle `admin`, sonst 401/403) und CSRF `X-PC-Steuerung: 1`.
   - **Helfer-Modus im selben Binary:** `pc-agent.exe --setup-autologon
     "<Datenordner>"` (genau dieser eine Modusname; der Datenordner wird als
     optionales zweites Argument uebergeben, damit der Task auch bei
     UAC-Bestaetigung mit einem anderen Admin-Konto auf den Datenordner des
     aufrufenden Benutzers zeigt; ohne Argument gilt `PC_AGENT_DATA` bzw.
     `%LOCALAPPDATA%\PC Steuerung`). Der Helfer legt nur den Task ueber
     `winlogon::prepare_elevated_import` an (idempotent, `task_exists` ->
     Erfolg), gibt eine Meldung aus und endet mit Exit-Code 0 bei Erfolg,
     sonst 1. Kein HTTP-Server, kein Port 8000, keine Plugins/Routinen, keine
     Fenster. Er legt den Task immer im Echtbetrieb an.
   - **Start und Warten:** Der Agent startet den Helfer erhoeht ueber
     `ShellExecuteExW` mit Verb `runas` auf die eigene EXE und wartet im
     `spawn_blocking`-Pool per `WaitForSingleObject` (Zeitlimit 90 s) auf das
     Ende; danach prueft er `task_exists()`.
   - **Antwort:** immer JSON `{"ok":bool,"task_ready":bool,"detail":"..."}`
     mit HTTP 200; nur Auth-/CSRF-/Loopback-Fehler sind 401/403. Ist der Task
     bereits da, antwortet der Endpunkt idempotent `ok:true`.
   - **Abbruch/Fehler:** Bricht der Nutzer die UAC-Abfrage ab
     (`ERROR_CANCELLED`), liefert der Endpunkt `ok:false`, `task_ready:false`
     und einen deutschen `detail`-Text; die Web-UI zeigt ihn sichtbar an.
     Ebenso bei Zeitueberschreitung, fehlenden Rechten oder Exit-Code != 0.
   - **Kennwort-Hinweis:** Fuer den Auto-Login gilt das echte
     Windows-/Microsoft-Kontokennwort, **nicht** die Windows-Hello-PIN. Das
     Kennwort wird bei der Einrichtung des Tasks nicht abgefragt oder
     uebertragen.
   - **Korrektur 16.12.2026 (wirksam seit dem ersten echten Test):**
     - Die `.reg`-Dateien schrieben `[HKLM\...\Winlogon]`. `reg import`
       akzeptiert aber **nur** den langen Wurzelnamen `HKEY_LOCAL_MACHINE`;
       die `HKLM`-Abkuerzung funktioniert nur bei `reg query`/`reg add` auf der
       Kommandozeile. Mit `HKLM` importierte der Task still nichts (Exit-Code 0,
       Datei wurde geloescht) - Auto-Login konnte so nie greifen. Die
       `.reg`-Inhalte nutzen jetzt `HKEY_LOCAL_MACHINE`, ein Regressionstest
       haelt das fest.
     - `apply_now`/`cancel` warten nach `schtasks /Run` (bis 8 s), bis der
       Registry-Stand tatsaechlich passt; vorher meldete der Agent
       `armed=false` trotz erfolgreichem Import. Schlaegt der Import nicht
       nachweisbar an, antwortet ARM mit Fehler und loescht die `.reg`.
     - Microsoft-Konten: Enthaelt der Benutzername ein `@`, wird zusaetzlich
       `DefaultDomainName=MicrosoftAccount` geschrieben. Fuer Microsoft-Konten
       gehoert dort die **E-Mail-Adresse** des Kontos hin und das
       Microsoft-Kontopasswort (nicht die PIN); der lokale Kurzname `egeta`
       funktioniert dafuer nicht zuverlaessig.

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

- **Klartext lokal per HTTP:** Das Kennwort geht unverschluesselt per HTTP
  (kein TLS, siehe `SECURITY.md`) an den Agenten auf demselben PC.
  `POST /auto-logon` ist nur von localhost erlaubt; Aufrufe aus dem LAN lehnt
  der Agent mit 403 ab. Nur auf einem allein genutzten PC und nur mit
  gesetztem Haekchen.
- **Kurzzeitig auf der Platte:** Die `.reg` mit `DefaultPassword` liegt fuer
  Sekunden im Datenordner und wird nach dem Import geloescht; bei Fehlern
  loescht der Agent sie ebenfalls. Bleibt der PC zwischen Schreiben und Import
  stehen (Absturz), raeumt der naechste Agentstart bzw. der `ONLOGON`-Task auf.
- **Einmalig Admin-Rechte:** Ein Task mit `HIGHEST` laesst sich nur mit
  Admin-Rechten anlegen. Dafuer bestaetigt der Nutzer einmalig den UAC-Dialog
  der Web-UI-Einrichtung (`POST /auto-logon/setup-task`); ohne Task antwortet
  ARM mit einer klaren Fehlermeldung und schreibt nichts; der Agent
  protokolliert den fehlenden Task beim Start.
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
  Escaping von `\`/`"`, langer Wurzelschluessel `HKEY_LOCAL_MACHINE`,
  DISARM-Marker) sowie Task-Kommandozeile (Quoting bei Leerzeichen im
  Datenordner, keine aeusseren Quotes, kein `\"`-Escaping),
  `schtasks /Create`-Argumente (`ONLOGON`, `HIGHEST`, `/TN`, ein `/TR`-Argument)
  und Helfer-Parameter (`--setup-autologon "<Datenordner>"`).
- `cargo test --test http_endpoints`: `GET /auto-logon` liefert keinen
  Kennwort-Schluessel und meldet `task_ready`; `GET` von LAN bleibt erreichbar
  (dort Auth, 401 ohne Login); `POST` ohne Bestaetigungskopfzeile 403 ohne
  `.reg`; `POST` von LAN 403 mit JSON `ok:false` und `detail`, ohne `.reg`;
  `POST` von Loopback passiert den Guard bis zum Json-Extractor (400 bei
  kaputtem JSON, kein Loopback-403); `POST /auto-logon/setup-task` ohne
  CSRF-Kopfzeile 403.
- Android (`AutoLogonTest`): Parser (inkl. `task_ready`), Body,
  Kopfzeilenname, Profilfelder.
- Ein echter ARM-/WoL-Durchlauf ist nicht automatisiert und destruktiv: er
  schreibt die Registry, loest den Import-Task aus und meldet Windows beim
  naechsten Start einmalig selbst an. Tests duerfen das nicht ausloesen; ein
  manueller Test nur bewusst mit anschliessendem `reg query`, `schtasks /query`
  und DISARM.
