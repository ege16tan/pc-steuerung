# PC Steuerung

Steuerung eines Windows-PCs vom Android-Handy: Wake-on-LAN, Herunterfahren, Ruhezustand, Energieplan und Status.

[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)
[![Rust](https://img.shields.io/badge/agent-Rust-orange)](PC%20Agent%20Rust)
[![.NET 8](https://img.shields.io/badge/desktop-.NET%208-512BD4)](Desktop%20App)
[![Kotlin](https://img.shields.io/badge/android-Kotlin-7F52FF)](Android%20App)

## Komponenten

- **PC Agent Rust** – Windows-Agent als einzelne EXE (HTTP-API, Port 8000)
- **Desktop App** – WinForms-App (.NET 8): Fenster + Tray-Symbol, startet/stoppt den Agenten
- **Android App** – Kotlin/Jetpack Compose-Client für das Handy
- **Mini-Agent** – Windows-Dienst (Port 8001) für Autostart vor der Anmeldung

## Features

- Wake-on-LAN, Herunterfahren/Abbrechen, Ruhezustand
- Energieplan umschalten, Status & Sensoren
- Web-UI (abschaltbar), Routinen, Warnungen
- PC-Apps (JavaScript-Plugins), Steam-Download-Anzeige
- Auto-Login (Wake & Login, ADR-002)

## Schnellstart

1. Desktop-App bauen: `powershell -ExecutionPolicy Bypass -File "Desktop App\build.ps1"`
2. `dist\PC Steuerung.exe` starten
3. Web-UI: `http://127.0.0.1:8000/`
4. Android-APK: `cd "Android App" && gradlew.bat assembleDebug`

## Dokumentation

Einstieg: [`docs/README.md`](docs/README.md) · Planung: [`docs/planung.md`](docs/planung.md) · Sicherheit: [`SECURITY.md`](SECURITY.md)

## Lizenz

MIT – siehe [LICENSE](LICENSE).
