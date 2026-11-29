# Sicherheit

> **Entwicklungsversion:** Dieses Projekt befindet sich in Entwicklung. Das
> Repository ist öffentlich, der Agent läuft standardmäßig im **Simulationsmodus**.
> Es ist **nicht** für eine öffentliche Bereitstellung oder den Zugriff aus dem
> Internet ausgelegt.

## Vor einer Veröffentlichung (z. B. GitHub public)

- [ ] **Zugangsdaten einrichten** (Benutzername/Passwort in der Web-Oberfläche)
- [ ] `PC_AGENT_SIMULATE=0` nur bewusst und nach Tests setzen
- [ ] **Wake & Login (ADR-002) prüfen:** bleibt optional, Simulation unverändert
      Default, kein Kennwort in Logs/Repo, Task `\PC Agent WoL` nur auf Wunsch
- [ ] **Firewall** auf `LocalSubnet` beschränken, **kein** Port-Forwarding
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
- [ ] Pre-Push-Check aktiv (`scripts/install-hooks.ps1`)
- [ ] `AGENTS.md`/Doku auf sensible Angaben prüfen
- [ ] README/Repo-Beschreibung auf den Entwicklungsstand hinweisen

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
lässt sich die Regel auf ein einzelnes Gerät (die Handy-IP) eingrenzen. Im
Simulationsmodus sind echte Aktionen ohnehin deaktiviert.

## Wake & Login (Auto-Login, ADR-002)

Der One-Shot-Auto-Login ist die heikelste Funktion im Projekt: er nimmt den
Sperrbildschirm nach dem Wecken bewusst weg. Deshalb gilt:

- **Nur eigenes Geraet, eigenes Heimnetz.** Das Windows-Kennwort geht im
  **Klartext** per HTTP an den Agenten. Wer im LAN mitliest (offenes WLAN,
  kompromittierter Router, Proxy), liest es mit. TLS ist erst Phase 2 - bis
  dahin das Haekchen „Klartext ueber das LAN erlauben“ nur auf einem Geraet
  setzen, das du selbst kontrollierst.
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
- **Rollen und CSRF.** Vormerken/Aufheben nur `admin` (`WriteAuth`) **und** nur
  mit der Kopfzeile `X-Allow-Insecure-Autologon: 1`; `viewer` und fremde
  Webseiten bleiben aussen vor. `GET /auto-logon` gibt das Kennwort nie zurueck,
  das Journal speichert nur Benutzer und Ergebnis.

## Melden von Sicherheitsproblemen

Da es sich um ein privates Entwicklungsprojekt handelt, bitte **keine
öffentlichen Issues** mit Sicherheitsdetails erstellen. Kontakt: Repository-Inhaber.

## Sicherheitsmodell (Kurzfassung)

- **Basic Auth** (PBKDF2-Hash) für LAN-Zugriffe; localhost ohne Login
- Nur für das **eigene Heimnetz** gedacht
- **Kein** Internet-Zugriff, kein VPN, kein Port-Forwarding
- Simulationsmodus schützt vor versehentlichen echten Aktionen
- **Wake & Login** (ADR-002) ist optional, einmalig und nur für `admin` mit
  zusätzlicher Kopfzeile; das Windows-Kennwort geht im Klartext durchs LAN
  (TLS = Phase 2), die `.reg` wird nach dem Import gelöscht
- Der Pre-Push-Hook und die GitHub Action blockieren Zugangsdaten, Secrets
  und Build-Artefakte
