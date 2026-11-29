# Sicherheit

> **Entwicklungsversion:** Dieses Projekt befindet sich in Entwicklung. Das
> Repository ist öffentlich, der Agent läuft standardmäßig im **Simulationsmodus**.
> Es ist **nicht** für eine öffentliche Bereitstellung oder den Zugriff aus dem
> Internet ausgelegt.

## Vor einer Veröffentlichung (z. B. GitHub public)

- [ ] **Zugangsdaten einrichten** (Benutzername/Passwort in der Web-Oberfläche)
- [ ] `PC_AGENT_SIMULATE=0` nur bewusst und nach Tests setzen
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

## Melden von Sicherheitsproblemen

Da es sich um ein privates Entwicklungsprojekt handelt, bitte **keine
öffentlichen Issues** mit Sicherheitsdetails erstellen. Kontakt: Repository-Inhaber.

## Sicherheitsmodell (Kurzfassung)

- **Basic Auth** (PBKDF2-Hash) für LAN-Zugriffe; localhost ohne Login
- Nur für das **eigene Heimnetz** gedacht
- **Kein** Internet-Zugriff, kein VPN, kein Port-Forwarding
- Simulationsmodus schützt vor versehentlichen echten Aktionen
- Der Pre-Push-Hook und die GitHub Action blockieren Zugangsdaten, Secrets
  und Build-Artefakte
