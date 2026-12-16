# Plan: Desktop-App Auto-Updater (GitHub Releases)

## Goal

Add a background update check to the WinForms Desktop App (`Desktop App/`): on every startup, query the latest GitHub release; if a newer version exists, show an "Update installieren" button; clicking it downloads the new exe, replaces the running exe, and restarts the app.

## Decisions

- **Source:** `https://api.github.com/repos/ege16tan/pc-steuerung/releases/latest` (same as Android `AppUpdater.kt`).
- **Asset name:** `PC Steuerung.exe` (the published single-file exe). Match case-insensitively; also accept `PC-Steuerung.exe`.
- **Version compare:** strip leading `v`, split on `.`, compare numeric parts (reuse Android `compareVersions` logic). Installed version = `Assembly.GetExecutingAssembly().GetName().Version` (from csproj `<Version>`).
- **Install method:** raw-exe self-update via a helper `.bat` (no installer dependency). Download new exe to `%TEMP%\pc-steuerung-update.exe`; on click, write a bat that waits ~2 s for the process to exit, copies the new exe over `Environment.ProcessPath`, launches it, then self-deletes. Start bat with `UseShellExecute=true`, hidden window; then exit the app.
- **UI:** a single button `_btnUpdate` (hidden by default), placed in `BuildToolsPanel`. Show only when an update is available; text `Update installieren (vX.Y.Z)`. Show download progress in `_statusDetail` or a small label.
- **Trigger:** fire-and-forget check in `InitializeAsync()` (after `PollAsync`), so startup isn't blocked. Re-check not needed during runtime; button stays visible once found.
- **Prerequisite:** sync desktop version in csproj to the release tag version (currently 0.17.0 vs. Android 0.20.0) so the comparison is meaningful. Same for agent/installer if desired (out of scope for this plan, but note).

## Affected files

- New: `Desktop App/Updater.cs` — `GithubRelease` model + `GithubReleases` static (latest, isNewer, download with progress + SHA-256 verify).
- `Desktop App/MainForm.cs` — add `_btnUpdate`, wire click handler `OnUpdateClick`, call check in `InitializeAsync`, show/hide button in `UpdateControls`.
- `Desktop App/PcSteuerung.App.csproj` — bump `<Version>` (prerequisite).
- Optional: `Desktop App/DesktopSettings.cs` — not needed (no persisted update state).

## Steps

1. Bump `<Version>` in csproj to the target release (e.g. 0.20.0).
2. Create `Updater.cs` with:
   - `GithubRelease` (Tag, Notes, DownloadUrl, Sha256).
   - `GithubReleases.Latest()` → HTTP GET with `Accept: application/vnd.github+json`, `User-Agent`, parse assets, pick matching name.
   - `GithubReleases.IsNewer(remote, installed)`.
   - `GithubReleases.Download(release, targetPath, onProgress)` → stream to file, SHA-256 verify.
   - `GithubReleases.InstallAndRestart(downloadedFile)` → write bat, launch, exit.
3. In `MainForm`: add `_btnUpdate`, hidden initially; in `InitializeAsync` run check in `Task.Run`, on success set `_updateRelease` and `_updateAvailable`, call `UpdateControls` via `BeginInvoke`.
4. `UpdateControls`: set `_btnUpdate.Visible = _updateAvailable`; text includes remote tag.
5. `OnUpdateClick`: disable button, download with progress, then `InstallAndRestart`, then `ExitApp()`.
6. Handle errors with `Warn(...)` / status label; never crash.

## Risks / failure modes

- Network failure / no internet: check fails silently (log to status detail), no button.
- Asset missing in release: `Latest()` throws; catch and show "Kein Update-Paket gefunden."
- Replacing running exe: bat must wait for process exit; use `timeout /t 2` then `copy /y` then `start`. If copy fails (file locked), retry a couple of times.
- Version parsing: tags like `v0.20.0` and `0.20.0` both handled.
- Self-contained vs framework-dependent: downloaded exe must match the installed flavor; assume the release publishes the framework-dependent `PC Steuerung.exe` (document convention). If mismatched, .NET runtime errors on start — document that releases must publish the same flavor.
- UAC/permissions: app installs per-user under `%LOCALAPPDATA%`, so overwriting own exe needs no elevation. If installed elsewhere (e.g. Program Files), copy may fail — catch and warn.
- Progress reporting across threads: marshal UI updates via `BeginInvoke`/`IProgress<T>`.

## Validation

- Build: `powershell -ExecutionPolicy Bypass -File "Desktop App\build.ps1"`.
- Unit-ish manual: run app, verify background check completes (status detail shows result or "kein Update"), button appears only when remote > installed.
- Test install path with a local fake "newer" exe placed in %TEMP% (skip network) — verify bat replaces and restarts.
- Verify no crash when offline.

## Out of scope

- Auto-install without user click.
- Delta/patch updates.
- Updating the Rust agent or installer (separate).
- SHA-256 enforcement when release asset has no digest (skip verify, warn).
