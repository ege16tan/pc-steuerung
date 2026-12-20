# Sicherheit

> **Vorab-Version:** Der Agent ist nur für ein privates Heimnetz gedacht. Er läuft
> immer im Echtbetrieb; alle Aktionen (Herunterfahren, Ruhezustand, Registry,
> Wake-on-LAN, Auto-Login) wirken echt. Es gibt keine TLS-Verschlüsselung.
> Niemals den Port aus dem Internet erreichbar machen.

## Vor einer Veröffentlichung (z. B. GitHub public)

- [ ] Auf einem sauberen Windows-Benutzerkonto installieren und Ersteinrichtung
      durchführen; keine Standard-Zugangsdaten verwenden.
- [ ] Alle Aktionen (Herunterfahren, Ruhezustand, Registry, WoL, Auto-Login) in
      der eigenen Umgebung bewusst und mit ausdrücklicher Rückfrage prüfen; es
      gibt keinen Simulationsmodus mehr.
- [ ] **Wake & Login (ADR-002) separat prüfen oder für 1.0 deaktivieren:**
      `POST /auto-logon` und die Task-Einrichtung sind nur von localhost erlaubt;
      das Windows-Kennwort wird dabei unverschlüsselt per HTTP (kein TLS) an den
      Agenten auf demselben PC übertragen.
- [ ] **Firewall** auf `LocalSubnet` oder Handy-IP beschränken; keine weitere
      Freigabe und kein Port-Forwarding.
- [x] **Persönliche Daten entfernen** (LAN-IPs, Hostnamen, Pfade, Namen):
      Doku-Beispiele am 29.11.2026 bereinigt (LAN-IPs auf `192.168.x.x`
      verallgemeinert, persönliche `D:\Steam`-Pfade in
      `docs/steam-download-fortschritt-befund.md` durch `<Steam>` ersetzt).
- [x] `credentials.json`, `token.json`, `device.json` und `agent.log` aus
      `%LOCALAPPDATA%\PC Steuerung` sind **nicht** im Repo (gitignored,
      am 29.11.2026 geprüft: nicht getrackt).
- [x] **Git-Historie prüfen** (keine Secrets in alten Commits):
      am 29.11.2026 geprüft – keine echten Secrets gefunden (nur
      öffentliche Katalog-`sha256` und öffentliche Download-URLs).
- [ ] Pre-Push-Check aktivieren (`scripts/install-hooks.ps1`) und vor jedem Push
      `scripts/check-sensitive.sh` ausführen.
- [x] `AGENTS.md`/Doku auf persönliche Angaben geprüft (02.12.2026).
- [ ] README/Repo-Beschreibung auf Version-1.0-Status und Heimnetz-Grenzen prüfen.

### Firewall-Regel (LocalSubnet)

Der Agent lauscht auf Port 8000 (`PC_AGENT_PORT`). Die Windows-Firewall-Regel
darf **nur** das lokale Subnetz zulassen – **kein** Port-Forwarding am Router,
keine Freigabe aus dem Internet. Beispiel (PowerShell, pro Benutzer ohne Admin
nicht möglich – einmalig mit Admin-Rechten):

```powershell
New-NetFirewallRule -DisplayName "PC Steuerung (LAN)" -Direction Inbound `
  -Action Allow -Protocol TCP -LocalPort 8000 -RemoteAddress LocalSubnet
```

`-RemoteAddress LocalSubnet` ist der Kern: nur Geräte im gleichen Heimnetz
(`192.168.x.x` bzw. das konfigurierte Subnetz) erreichen den Agenten. Optional
lässt sich die Regel auf ein einzelnes Gerät (die Handy-IP) eingrenzen. Es gibt
keinen Simulationsmodus als Schutz: Wer zugreifen darf, kann echte Aktionen
auslösen; Authentifizierung, CSRF und Firewall begrenzen den Zugriff.

## Wake & Login (Auto-Login, ADR-002)

Der One-Shot-Auto-Login ist die heikelste Funktion im Projekt: er nimmt den
Sperrbildschirm nach dem Wecken bewusst weg. Deshalb gilt:

- **Nur lokal, aber unverschlüsselt per HTTP.** `POST /auto-logon` ist auf
  Loopback (`127.0.0.1`/`::1`) beschränkt; Aufrufe aus dem LAN beantwortet der
  Agent mit HTTP 403 und JSON `{ok:false, detail}`. Das Windows-Kennwort geht
  dabei im **Klartext** per HTTP (kein TLS) an den Agenten auf demselben PC.
  Die Funktion ist optional; ohne TLS für Version 1.0 separat prüfen oder
  deaktivieren.
- **Einmalig statt dauerhaft.** Gespeichert bleiben nur `AutoAdminLogon=1` und
  `AutoLogonCount=1`; das Kennwort liegt hoechstens bis zum naechsten Start als
  `DefaultPassword` in der Registry. Windows zaehlt den Count herunter, danach
  ist der Sperrbildschirm wieder der Normalfall. Dauerhaftes Auto-Login
  (`netplwiz`, Sysinternals Autologon) ist bewusst **nicht** eingebaut.
- **Kurzlebig auf der Platte.** Die `.reg` liegt unter
  `<Datenordner>\settings\auto-logon.reg` und wird nach dem Import geloescht -
  auch wenn der Import scheitert. Bis dahin ist sie nur so gut geschuetzt wie
  dein Benutzerprofil (ohne BitLocker: nicht geschuetzt).
- **Nach dem Wecken aufraeumen.** Im laufenden Betrieb „Vormerkung aufheben“
  druecken, wenn kein weiterer Auto-Login vorgemerkt bleiben soll; nach dem
  einen Boot ist die Vormerkung ohnehin verbraucht.
- **Kein Diebstahlschutz.** Wer den PC physisch startet, waehrend etwas
  vorgemerkt ist, bekommt einen Desktop. Kein Ersatz fuer BitLocker, Secure
  Boot oder eine Bildschirmsperre.
- **Der Task ist schmal.** `\PC Agent WoL` laeuft mit hoechsten Rechten, aber
  nur als `cmd /c if exist <feste Datei> reg import <feste Datei> && del`. Kein
  Argument aus dem Netz, kein Dienst, kein Autostart des Agenten; Anlegen
  braucht einmalig Admin-Rechte.
- **Einrichtung per UAC nur lokal.** `POST /auto-logon/setup-task` legt den
  Task einmalig an, ist auf Loopback beschraenkt (sonst 403), verlangt
  `admin` (`WriteAuth`) und CSRF `X-PC-Steuerung: 1` und startet
  `pc-agent.exe --setup-autologon "<Datenordner>"` erhoeht ueber
  `ShellExecuteExW` (`runas`). Der Nutzer bestaetigt den UAC-Dialog bewusst;
  bricht er ab, wird nichts angelegt. Der Endpunkt fragt kein Kennwort ab und
  ist wie `POST /auto-logon` nur über Loopback erreichbar.
- **Rollen und CSRF.** Vormerken/Aufheben nur `admin` (`WriteAuth`) **und** nur
  mit der Kopfzeile `X-Allow-Insecure-Autologon: 1`; `viewer` und fremde
  Webseiten bleiben aussen vor. `GET /auto-logon` bleibt wie bisher auch aus dem
  LAN erreichbar (dort Auth), gibt das Kennwort nie zurueck und das Journal
  speichert nur Benutzer und Ergebnis.

## Melden von Sicherheitsproblemen

Da es sich um ein privates Entwicklungsprojekt handelt, bitte **keine
öffentlichen Issues** mit Sicherheitsdetails erstellen. Kontakt: Repository-Inhaber.

## Sicherheitsmodell (Kurzfassung)

- **Basic Auth** (PBKDF2-Hash) für LAN-Zugriffe; localhost ohne Login. HTTP
  verschlüsselt weder Login-Daten noch API-Inhalte.
- **Mini-Agent:** `pc-mini-agent.exe` lauscht standardmäßig nur auf
  `127.0.0.1:8001`. Schreibende Aufrufe (`/mini/start-main`, `/mini/stop-main`,
  `/wake`) von localhost brauchen `X-PC-Steuerung: 1`; für entfernte Aufrufe ist
  eine `admin`-Anmeldung aus `credentials.json` nötig (ohne Zugangsdaten werden
  sie abgelehnt). Die Desktop-Checkbox „Mini-Agent im LAN erreichbar“
  (`DesktopSettings.MiniLan`) bzw. `PC_AGENT_MINI_BIND=0.0.0.0` öffnet ihn
  bewusst im LAN; `GET /mini/ping` ist dann ohne Login lesbar (nur Version,
  `main_running`, Port und Alter/Quelle des letzten Stopps). Der Mini-Agent läuft
  als Windows-Dienst `pc-mini-agent` (LocalSystem, Starttyp automatic,
  `pc-mini-agent.exe --service`) ab dem Boot; der Installer registriert ihn mit
  einmaliger UAC-Bestätigung. Der alte HKCU-Run `PCMiniAgent` wird entfernt und
  bleibt nur Fallback für Dev/Portable ohne Dienst. Bei `ServiceAutoStart`
  startet der Dienst einmalig je Anmeldung `pc-agent.exe` in der angemeldeten
  Benutzersitzung (nie als SYSTEM); vor dem Login antwortet `/mini/start-main`
  mit HTTP 409.
  Die Android-App spricht den Mini-Agenten nur im Vordergrund an
  (`STARTED`) – es gibt keine Hintergrundverbindung.
- **Web-UI-Zustand:** liegt in `<Datenordner>\webui.json`; nur
  `POST /webui?enabled=0|1` (nur `admin` mit CSRF) ändert ihn. Service-Start/Stop
  schaltet die Web-UI nicht um.
- Nur für das **eigene Heimnetz** gedacht
- **Kein** Internet-Zugriff, kein VPN, kein Port-Forwarding
- Ein Simulationsmodus existiert nicht mehr; jede Aktion wirkt echt. Vorsicht
  bei destruktiven Systemaktionen (Herunterfahren, Ruhezustand, Registry, WoL,
  Auto-Login). Authentifizierung, CSRF und Netzwerkbegrenzung bleiben Pflicht.
- **Wake & Login** (ADR-002): `POST /auto-logon` und die Task-Einrichtung
  (`POST /auto-logon/setup-task`) sind nur von localhost erlaubt, Aufrufe aus
  dem LAN bekommen 403. Das Windows-Kennwort geht unverschlüsselt per HTTP
  (kein TLS) lokal an den Agenten auf demselben PC; `GET /auto-logon` liefert es
  nie. Den Task `\PC Agent WoL` richtet man einmalig am PC per UAC in der
  Web-UI ein. Für Version 1.0 separat prüfen oder deaktivieren.
- Der Pre-Push-Hook und die GitHub Action blockieren Zugangsdaten, Secrets
  und Build-Artefakte
