# Installer und Updates (Inno Setup)

Windows-Updates laufen ueber den Installer, nicht ueber einen In-App-Updater der
Desktop-App. Android hat weiterhin seinen eigenen In-App-Updater (`AppUpdater.kt`,
sucht das Asset `app-release.apk`).

## Bauen

```powershell
powershell -ExecutionPolicy Bypass -File installer\build-installer.ps1
```

- Braucht **Inno Setup 6.3+ oder 7** (`ISCC.exe`; der Build findet es im PATH
  oder unter `%LOCALAPPDATA%\Programs\Inno Setup 6|7` bzw. `Program Files`).
- Liest die Version aus `Desktop App\PcSteuerung.App.csproj` (`<Version>`) und
  gibt sie als `/DAppVersion=...` an `pc-steuerung.iss` weiter.
- Baut Desktop-App (`Desktop App\build.ps1`), die Rust-Binaries
  (`cargo build --release --bins`, Kopie nach `dist\`) und dann
  `dist\PC-Steuerung-Setup-<version>.exe`.

## Was der Installer macht

- **Pro Benutzer**, keine Admin-Rechte: `%LOCALAPPDATA%\Programs\PC Steuerung`.
- Dateien: `PC Steuerung.exe`, `pc-agent.exe`, `pc-mini-agent.exe`, Icon.
- **Tasks** (standardmaessig angehakt, `checkedonce`):
  - Desktop-Symbol anlegen
  - Mini-Agent mit Windows starten (HKCU-Run `PCMiniAgent`)
- Nach der Installation startet die Desktop-App (im stillen Modus nicht).
- **Daten bleiben aussen vor**: `%LOCALAPPDATA%\PC Steuerung` (Zugangsdaten,
  Einstellungen, `webui.json`, `desktop-settings.json`, Routinen, Warnungen,
  Plugins, Logs) wird weder beim Update noch bei der Deinstallation angefasst.

## Update-Ablauf

1. Neue Setup-Datei starten (gleiche `AppId` = Inno-Upgrade).
2. `InitializeSetup` liest die installierte Version aus der Uninstall-Registry:
   - aelter -> `UpdateMode`, im Ready-Memo steht „Vorhandene Version X wird auf Y
     aktualisiert; Einstellungen bleiben erhalten“.
   - gleich -> Hinweis auf Reparatur/Aktualisierung der Dateien.
   - neuer -> Rueckfrage, ob die aeltere Version installiert werden soll (Default Nein).
3. `PrepareToInstall` beendet `PC Steuerung.exe`, `pc-agent.exe` und
   `pc-mini-agent.exe` (taskkill, mit Wartezeit); schlaegt das fehl, bricht die
   Installation mit Hinweis ab.
4. Inno deinstalliert die alte Version still und kopiert die neuen Dateien.
   Der Autostart-Eintrag (`PCMiniAgent`) wird dabei entfernt und durch den Task
   erneut gesetzt.
5. Nach der Installation startet die Desktop-App wieder (Haken auf der letzten
   Seite); sie sichert Mini-Agent/Service per Watchdog ab.

## Deinstallation

- Beendet App, Service und Mini-Agent (`CurUninstallStepChanged`), entfernt den
  HKCU-Run-Eintrag `PCMiniAgent`.
- Fragt danach, ob der Datenordner `%LOCALAPPDATA%\PC Steuerung` geloescht werden
  soll; Default ist **Nein**. Bei stiller Deinstallation (`/VERYSILENT`) wird die
  Frage nicht gestellt und die Daten bleiben erhalten (`SuppressibleMsgBox` mit
  `IDNO`).

## Hinweise

- Der Pre-Push-Hook/CI prueft weiterhin auf Secrets; Installer und Builds liegen
  unter `dist\` (gitignored).
- Ein stiller Update-Lauf (`PC-Steuerung-Setup-X.exe /VERYSILENT`) beendet die
  Prozesse, installiert und startet die App **nicht** neu (`skipifsilent`);
  beim naechsten Anmelden uebernimmt der Mini-Agent den Service wieder.
