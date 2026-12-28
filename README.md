# PC Steuerung

Steuerung eines Windows-PCs vom Android-Handy: Wake-on-LAN, Herunterfahren, Ruhezustand, Energieplan, Status.

[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

## Komponenten

- **PC Agent Rust** – Windows-Agent (HTTP-API, Port 47821; Altinstallationen ohne `desktop-settings.json` nutzen weiter 8000)
- **Desktop App** – WinForms (.NET 8): Fenster + Tray, startet/stoppt den Agenten
- **Android App** – Kotlin/Jetpack Compose-Client
- **Mini-Agent** – Windows-Dienst (Port 8001) für Autostart

## Schnellstart

- Desktop-App: `powershell -ExecutionPolicy Bypass -File "Desktop App\build.ps1"` → `dist\PC Steuerung.exe`
- Web-UI: `http://127.0.0.1:47821/`
- Android: `cd "Android App" && gradlew.bat assembleDebug`

## Docs

[`docs/README.md`](docs/README.md) · [`SECURITY.md`](SECURITY.md) · [`ROADMAP.md`](ROADMAP.md)

## Lizenz

MIT – siehe [LICENSE](LICENSE).
