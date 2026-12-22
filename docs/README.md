# Dokumentation

Dieser Ordner enthält die technische Dokumentation des Projekts. Für den schnellen Einstieg:

1. [`../Readme.md`](../Readme.md) – Projektüberblick, Funktionen und Schnellstart.
2. [`../AGENTS.md`](../AGENTS.md) – verbindliche Projektregeln und Befehle.
3. [`../ROADMAP.md`](../ROADMAP.md) – erledigte und geplante Arbeiten.
4. [`../SECURITY.md`](../SECURITY.md) – Sicherheitsmodell und Betriebshinweise.

## Aktuelle Arbeitsdokumente

| Datei | Zweck |
|---|---|
| [`planung-webui.md`](planung-webui.md) | Offene Web-UI-Prüfungen und optionale Verbesserungen |
| [`planung-marktplus-plugins.md`](planung-marktplus-plugins.md) | Markt+/Plugins offline-fähig machen: Analyse, Zielarchitektur, Phasen; aktive Todo in [`../TODO.md`](../TODO.md) |
| [`planung.md`](planung.md) | Ursprüngliche Produktspezifikation; ältere Phasen sind Historie |
| [`planung-kachel-rework.md`](planung-kachel-rework.md) | Abgeschlossene Umsetzung des Kachel-Reworks |
| [`STATUS.md`](STATUS.md) | Geprüfter Funktions-, Versions- und Dokumentationsstand |

## Technische Referenz und Entscheidungen

| Pfad | Inhalt |
|---|---|
| [`architecture/steam-plugin-und-kacheln.md`](architecture/steam-plugin-und-kacheln.md) | Abgeschlossene technische Checkliste; Steam zeigt aktuell nur Ladezustand und Spielname |
| [`architecture/webui-konzept.md`](architecture/webui-konzept.md) | Historischer Entwurf und Abgleich der Web-UI-Phasen 1–4 |
| [`architecture/mini-agent-android.md`](architecture/mini-agent-android.md) | Mini-Agent, Service-Autostart, Android-Anbindung, Web-UI getrennt |
| [`architecture/installer-und-updates.md`](architecture/installer-und-updates.md) | Updatefähiger Inno-Setup-Installer (Upgrade, Prozesse stoppen, Daten erhalten) |
| [`decisions/ADR-001-desktop-app.md`](decisions/ADR-001-desktop-app.md) | Desktop-App mit Fenster und Tray; Service-Autostart über Mini-Agent (Nachtrag 2026-12-15) |
| [`decisions/ADR-002-windows-auto-logon.md`](decisions/ADR-002-windows-auto-logon.md) | One-Shot-Auto-Login nach Wake-on-LAN |
| [`integration-home-assistant-tasker.md`](integration-home-assistant-tasker.md) | Home Assistant und Tasker über die vorhandene HTTP-API anbinden; kopierfertiges [HA-Paket](integration/home-assistant-package.yaml) |
| [`projektstruktur.md`](projektstruktur.md) | Vorschlag zur Projekt- und Vault-Struktur; nicht verbindlich |

## Release-Notizen und Befunde

`releases/` enthält versionsbezogene historische Notizen. Sie dokumentieren jeweils den Stand zum Zeitpunkt des Releases und beschreiben nicht zwingend das aktuelle Verhalten.

[`steam-download-fortschritt-befund.md`](steam-download-fortschritt-befund.md) hält den früheren Steam-Fortschrittsfehler und dessen zwischenzeitliche Lösung fest; Fortschritts-, Tempo- und Restzeitanzeige wurden später bewusst entfernt.

Außerhalb dieses Ordners:

- [`../PC Agent Rust/README.md`](../PC%20Agent%20Rust/README.md) – Agent, API, Start und Build.
- [`../plugin-catalog/README.md`](../plugin-catalog/README.md) – Plugin-Pakete und Katalog.
- [`../CREDITS.md`](../CREDITS.md) – verwendete Projekte und Bibliotheken.
