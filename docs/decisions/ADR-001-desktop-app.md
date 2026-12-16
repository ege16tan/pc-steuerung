# ADR-001: Desktop-App (Fenster + Tray in einer EXE), kein Autostart

- **Datum:** 2026-11-21
- **Status:** umgesetzt (uncommitted), Release offen
- **Betroffen:** `Desktop App/`, `scripts/`, `installer/`, `Android App/` (Dauerkarte)

## Kontext

Der Rust-Agent war über `.bat`-Dateien, ein PowerShell-Tray und drei Aufgaben in der
Aufgabenplanung angebunden (`\PC Agent` mit Altlast auf `PC App\start.bat`,
`\PC Steuerung Agent`, `\PC Steuerung Tray`). Beim Anmelden erschienen dadurch zwei
Konsolenfenster, es existierten mehrere Startpfade (`.bat`, Tray, Autostart), und die
Bedienung war auf PowerShell-Menüs verteilt.

## Entscheidung

1. **Eine EXE** (WinForms, .NET 8, Ziel `dist\PC Steuerung.exe`) zeigt Fenster **und**
   Tray-Symbol und steuert den Agenten per HTTP (`/status`, `/shutdown?delay=`,
   `/abort`, `/hibernate`) mit der Kopfzeile `X-PC-Steuerung: 1`.
2. **Sichtbare Texte sagen „Service"**; der technische Name `pc-agent.exe` und die API
   bleiben unverändert.
3. **Kein Autostart.** Start über das Desktop-Symbol; die drei PowerShell-Aufgaben sind
   deaktiviert. Der Watchdog in der App startet den Dienst, solange die App läuft
   (pausiert nach manuellem Stopp).
4. **Ein kombinierter Knopf** für Herunterfahren/Abbrechen, gesteuert über
   `pending_shutdown` aus `/status`.
5. **Ablage:** Start-/Notfallskripte nach `scripts/`, Icons nach `assets/`, technische
   Doku nach `docs/architecture/` und `docs/decisions/`.

## Alternativen

- **Fenster direkt in Rust** (z. B. `eframe`): eigenes GUI-Toolkit und zweiter Stack für
  ein Fenster mit acht Knöpfen – verworfen, zu viel Fläche für den Nutzen.
- **Weiter PowerShell-Tray**: Konsolenfenster, zwei Startpfade, kein echtes
  Fenster-Verhalten (X versteckt nicht, keine Einzelinstanz) – verworfen.
- **Windows-Dienst für den Agenten**: bräuchte Admin-Rechte und hätte keinen Tray/
  kein Fenster im Benutzerkontext – für einen Heimnetz-PC unpassend.

## Folgen

- Die App braucht die **.NET 8 Desktop-Runtime** (framework-abhängig, 0,26 MB);
  `build.ps1 -SelfContained` erzeugt eine EXE ohne Runtime-Abhängigkeit.
- Der Agent bleibt unabhängig startbar (Debug-Skript, Web-UI, später Handy/WoL).
- `.bat`/`tray.ps1` bleiben als Notfallweg. Der Installer (`installer\pc-steuerung.iss`)
  ist auf die neue Ablage umgestellt, installiert aber weiterhin den `.bat`-Weg.

## Nachtrag 2026-12-07: Mini-Agent mit opt-in-Autostart

Die Entscheidung „kein Autostart" gilt weiterhin fuer **App und grossen Agenten**.
Fuer den Wunsch „Mini-Agent laeuft immer, startet den Service auf Anforderung" gilt:

- `pc-mini-agent.exe` ist ein eigenes, schlankes Binary (Port 8001, standardmaessig
  nur `127.0.0.1`) und startet `pc-agent.exe` erst, wenn die Desktop-App es ueber
  `POST /mini/start-main` verlangt.
- Der Autostart ist **opt-in** und liegt als HKCU-Run-Eintrag
  (`PCMiniAgent`) im Benutzerprofil, nicht in der Aufgabenplanung und nicht in
  `HKLM`. Kein Admin noetig; die Checkbox in der App ist standardmaessig aus.
- Der Installer legt keinen Autostart an. Er installiert nur beide EXEs.
- Die Web-UI ist zusaetzlich getrennt vom Service schaltbar
  (`PC_AGENT_WEBUI`, `POST /webui`); das war nicht Teil des urspruenglichen ADR,
  aendert aber die Grundentscheidung nicht.

## Nachtrag 2026-12-15: Service-Autostart ueber den Mini-Agenten, Web-UI dauerhaft getrennt

Die Entscheidung „kein Autostart" gilt weiterhin fuer die **Desktop-App**
(`PC Steuerung.exe`). Fuer den **Service** (`pc-agent.exe`) gibt es jetzt einen
Autostart ueber den Mini-Agenten:

- Der Mini-Agent-Autostart (`PCMiniAgent`, HKCU-Run) ist standardmaessig **an**.
- Neues Feld `ServiceAutoStart` in `desktop-settings.json` (Checkbox „Service mit
  Windows starten", Standard an): Der Mini-Agent startet beim eigenen Anmelden
  einmalig `pc-agent.exe` im Echtbetrieb mit der gespeicherten Bind-Adresse.
  Ein bewusst gestoppter Service bleibt gestoppt (kein periodisches Nachstarten).
- Der Mini-Agent bleibt der einzige Start-/Stopp-Weg fuer das Handy (optional im
  LAN per Checkbox „Mini-Agent im LAN erreichbar"); Android spricht ihn nur im
  Vordergrund an.
- Der Web-UI-Zustand liegt dauerhaft in `webui.json` und wird nur von
  `POST /webui` geaendert. Service-Start/-Stop (Desktop, Mini, Android) schaltet
  die Web-UI nicht mehr um; `PC_AGENT_WEBUI` ist nur noch Startwert, solange die
  Datei fehlt.
- Details: `docs/architecture/mini-agent-android.md`.

## Nachtrag 2026-12-16: Mini-Agent als Windows-Dienst (vor dem Login)

Der Mini-Agent startet nicht mehr erst bei der Windows-Anmeldung, sondern laeuft
als Windows-Dienst `pc-mini-agent` (Anzeigename „PC Steuerung Mini-Agent“,
Starttyp `automatic`, Konto `LocalSystem`) ab dem Boot. Damit sind
`GET /mini/ping` und `POST /wake` (WoL) schon vor der Benutzeranmeldung
erreichbar; `POST /mini/start-main` liefert ohne angemeldeten Benutzer HTTP 409
und startet nichts.

- Die Entscheidung „pc-agent.exe nie als SYSTEM/Session 0“ bleibt: Der Dienst
  startet `pc-agent.exe` per `WTSQueryUserToken` + `CreateProcessAsUserW` in der
  interaktiven Sitzung des angemeldeten Benutzers (`winsta0\default`,
  `CREATE_NO_WINDOW`, Benutzer-Umgebungsblock mit dessen `LOCALAPPDATA`/HKCU).
  Autostart (einmalig je Anmeldung) gilt weiter nur bei `ServiceAutoStart`.
- Der Installer braucht dafuer einmalig Adminrechte (UAC), registriert den
  Dienst und hinterlegt Datenordner/Benutzer unter `HKLM\SOFTWARE\PC Steuerung`;
  der alte HKCU-Run-Eintrag `PCMiniAgent` wird entfernt. Ohne installierten
  Dienst bleibt der Benutzerprozess-Weg (Dev/Portable) als Fallback.
- `MiniLan` wird vom Dienst aus `desktop-settings.json` beobachtet und per
  Rebind des Listeners uebernommen – die Desktop-App beendet den Dienst dafuer
  nicht mehr. Details: `docs/architecture/mini-agent-android.md`,
  `docs/architecture/installer-und-updates.md`.
