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

- **Einmalig Adminrechte (UAC)** (`PrivilegesRequired=admin`), weil der
  Mini-Agent als Windows-Dienst registriert wird. Der Installationsordner bleibt
  `%LOCALAPPDATA%\Programs\PC Steuerung` (gleiche AppId, bestehende
  Per-User-Installationen werden aktualisiert).
- Dateien: `PC Steuerung.exe`, `pc-agent.exe`, `pc-mini-agent.exe`, Icon.
- **Tasks** (standardmaessig angehakt, `checkedonce`):
  - Desktop-Symbol anlegen
- **Windows-Dienst `pc-mini-agent`** (Anzeigename „PC Steuerung Mini-Agent“,
  Starttyp `automatic`, Konto `LocalSystem`): registriert mit
  `sc create pc-mini-agent binPath= "\"<app>\pc-mini-agent.exe\" --service" ...`
  (bei vorhandenem Dienst `sc config`), Beschreibung gesetzt, danach
  `sc start pc-mini-agent`. Der Dienst laeuft ab dem Boot/vor dem Login.
- **Dienstkonfiguration** unter `HKLM\SOFTWARE\PC Steuerung`: `DataDir`
  (`{localappdata}\PC Steuerung` des installierenden Benutzers), `User`
  (`DOMAIN\User`) und `InstallDir` (`{app}`). `uninsdeletekey`/`uninsdeletevalue`
  entfernen sie beim Deinstallieren.
- **Migration:** Der alte HKCU-Run-Eintrag `PCMiniAgent` wird entfernt (in
  `ssPostInstall` und bei der Deinstallation); der Task `miniAutostart` entfaellt.
- Nach der Installation startet die Desktop-App (im stillen Modus nicht).
- **Daten bleiben beim Update erhalten**: `%LOCALAPPDATA%\PC Steuerung`
  (Zugangsdaten, Einstellungen, `webui.json`, `desktop-settings.json`, Routinen,
  Warnungen, Plugins, Logs) wird beim Update nie angefasst. Bei der Deinstallation
  fragt das Setup nach und loescht den Datenordner nur nach ausdruecklicher
  Bestaetigung (Default Nein; siehe Deinstallation).

## Update-Ablauf

1. Neue Setup-Datei starten (gleiche `AppId` = Inno-Upgrade).
2. `InitializeSetup` liest die installierte Version aus der Uninstall-Registry:
   - aelter -> `UpdateMode`, im Ready-Memo steht „Vorhandene Version X wird auf Y
     aktualisiert; Einstellungen bleiben erhalten“.
   - gleich -> Hinweis auf Reparatur/Aktualisierung der Dateien.
   - neuer -> Rueckfrage, ob die aeltere Version installiert werden soll (Default Nein).
3. `PrepareToInstall` beendet `PC Steuerung.exe` und `pc-agent.exe` (taskkill,
   mit Wartezeit) und stoppt den Mini-Agent-Dienst sauber mit
   `sc stop pc-mini-agent` + Warten auf das Prozessende (nie taskkill auf den
   Dienst). Schlaegt das fehl, bricht die Installation mit Hinweis ab. War kein
   Dienst registriert (alte Version/Portable), wird der Benutzerprozess
   `pc-mini-agent.exe` wie bisher beendet.
4. Inno deinstalliert die alte Version still und kopiert die neuen Dateien.
   Die alte Deinstallation entfernt Dienst/HKCU-Run/HKLM-Konfiguration; danach
   schreibt das Setup `HKLM\SOFTWARE\PC Steuerung` neu, entfernt den alten
   HKCU-Run-Eintrag und registriert/startet den Dienst in `ssPostInstall`.
5. Nach der Installation startet die Desktop-App wieder (Haken auf der letzten
   Seite); sie sichert Mini-Agent/Service per Watchdog ab.

## Deinstallation

- Beendet App und `pc-agent.exe`, stoppt den Dienst `pc-mini-agent`
  (`sc stop` + warten), loescht ihn (`sc delete pc-mini-agent`) und beendet
  einen evtl. verbliebenen Benutzerprozess. Entfernt den HKCU-Run-Eintrag
  `PCMiniAgent` und die Konfiguration `HKLM\SOFTWARE\PC Steuerung`.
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
- `sc`-Befehle von Hand: `sc query pc-mini-agent`, `sc stop pc-mini-agent`,
  `sc start pc-mini-agent`. Der Dienstname ist `pc-mini-agent`, der
  Anzeigename „PC Steuerung Mini-Agent“.
