# docs/ – technische Dokumentation

Hier steht, was für **Code, Build und Betrieb** verbindlich ist. Ideen, Recherche und
Planung liegen im Obsidian-Vault (Vault-Ordner `PC Steuerung`), damit es keine zwei
widersprüchlichen Doku-Stände gibt.

| Pfad | Inhalt |
|---|---|
| `architecture/steam-plugin-und-kacheln.md` | Steam-/Millennium-Erkennung, Plugin-System, Kachel-UI |
| `architecture/webui-konzept.md` (+ `.html`) | Abgleich Web-UI-Konzept und gelieferte Vorlage (Phasen 1–4, Historie) |
| `planung-kachel-rework.md` | Checkliste der Kachel-Rework-Phasen A–G (Android/Agent) |
| `planung-webui.md` | **aktuelle** Web-UI-Checkliste: erledigt + offene Phasen W1–W5 |
| `decisions/ADR-001-desktop-app.md` | Entscheidung: Desktop-App (Fenster + Tray), kein Autostart |
| `decisions/ADR-002-windows-auto-logon.md` | Entscheidung: One-Shot-Auto-Login nach Wake-on-LAN (Winlogon, Task `\PC Agent WoL`) |
| `planung.md` | große Planung/Spezifikation (Status-Quelle im Repo) |
| `releases/` | Release-Notizen je Version |
| `projektstruktur.md` | Vorschlag zur Projekt-/Vault-Struktur (nicht verbindlich) |

Einstieg von außen:

- `../AGENTS.md` – Regeln, Befehle, Gotchas (Einstiegspunkt für Coding-Agents)
- `../Readme.md` – Einstieg für Menschen
- `../ROADMAP.md`, `../SECURITY.md`, `../CREDITS.md`
- `../Desktop App/` – WinForms-App, Bauen mit `build.ps1`
