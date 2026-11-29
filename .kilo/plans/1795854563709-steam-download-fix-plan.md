# Steam Download Progress Fix - Implementation Plan

## Summary
The Steam download percentage was stuck at 0% because the agent only read `BytesDownloaded`/`BytesToDownload` from the ACF file, but Steam writes downloaded data to `steamapps\downloading\<appid>\` first and only updates the ACF later. The fix adds logic to read the actual downloaded bytes from the downloading folder.

## Changes Already Implemented (Uncommitted)
**File:** `PC Agent Rust/src/steam.rs`

1. **Added `folder_size_recursive()`** (lines 367-381) - Recursively sums all files in a directory
2. **Added `downloading_bytes_in()`** (lines 389-404) - Sums files in `steamapps\downloading\<appid>\` for a library
3. **Modified `downloads_in()`** (lines 417-426) - Takes max of ACF `bytes_downloaded` and downloading folder bytes
4. **Changed `percent` calculation** (line 430) - Uses combined byte count instead of `percent_combined()`

## Verification Steps (Required Before Release)

### 1. Code Verification
- [ ] Run `cargo check` in `PC Agent Rust/` - verify compilation succeeds
- [ ] Run `cargo test` in `PC Agent Rust/` - verify all existing tests pass
- [ ] Review test coverage - consider adding test for downloading folder logic

### 2. Functional Testing
- [ ] Start the agent (via Desktop App or `scripts\start-agent-debug.bat`)
- [ ] Start a real Steam download (large game/update)
- [ ] Call `curl http://127.0.0.1:8000/steam` and verify:
  - `progress_percent` shows ~95-100% (not 0%)
  - `downloads[].percent` reflects actual progress
  - `bytes_downloaded` matches downloading folder size when ACF is stale
- [ ] Call `curl http://127.0.0.1:8000/downloads` - verify same data
- [ ] Test edge cases:
  - Multiple simultaneous downloads
  - Download paused/resumed
  - Download completing (ACF catches up)

### 3. Test Coverage Gap
The current tests don't cover the downloading folder logic. Consider adding a test that:
- Creates a mock `steamapps/downloading/<appid>/` structure with files
- Sets ACF `BytesDownloaded=0` but folder has data
- Verifies `downloads_in()` returns correct percent from folder

### 4. Build & Release
- [ ] Run Desktop App build: `powershell -ExecutionPolicy Bypass -File "Desktop App\build.ps1"`
- [ ] Build Android release: `cd "Android App" && gradlew.bat assembleRelease` (requires keystore)
- [ ] Create GitHub release v0.18.1 with:
  - `dist\PC Steuerung.exe`
  - `app-release.apk` (must be named exactly this for in-app updater)
- [ ] Tag: `v0.18.1`

## Files to Commit (Only the Fix)
```
PC Agent Rust/src/steam.rs
```

## Files NOT to Commit (Pre-existing WIP)
```
PC Agent Rust/src/app.rs
PC Agent Rust/src/pairing.rs
installer/pc-steuerung.iss
Android App/app/src/main/java/com/example/pcsteuerung/NetworkDiscovery.kt
docs/steam-download-fortschritt-befund.md
scripts/register-wol-task.ps1
.kilo/plans/*.md
```

## Risk Assessment
- **Low risk**: Changes are localized to steam.rs, read-only filesystem access
- **No breaking changes**: API response structure unchanged, only values corrected
- **Performance**: Minimal overhead (directory walk only for active downloads)

## Rollback Plan
If issues arise: `git restore PC Agent Rust/src/steam.rs` and rebuild.