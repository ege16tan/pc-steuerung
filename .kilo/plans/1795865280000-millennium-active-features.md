# Millennium Plugin Active Features - Implementation Plan

## Goal
Extend the Steam + Millennium plugin with active Millennium management:
1. **Install/update Millennium** skins/plugins/themes in Steam
2. **Download control** - pause/resume/prioritize Steam downloads
3. **Game launch** - launch games with Millennium injected

## Architecture
- New host functions in `src/jsplugins.rs` exposed as `pc.millennium.*` and `pc.steam.*`
- New permissions: `millennium_install`, `steam_control`
- File system access for Steam/Millennium directories (carefully scoped)

## Host Functions to Add

### Millennium Management
- `pc.millenniumInstall(type, urlOrPath)` - install skin/plugin/theme from URL or local file
- `pc.millenniumList()` - list installed Millennium content
- `pc.millenniumRemove(id)` - remove installed content
- `pc.millenniumStatus()` - detailed Millennium status (version, enabled, etc.)

### Steam Download Control
- `pc.steamPauseDownload(appId)` - pause specific download
- `pc.steamResumeDownload(appId)` - resume specific download
- `pc.steamSetPriority(appId, priority)` - set download priority (high/normal/low)
- `pc.steamSetBandwidthLimit(limitKbps)` - global bandwidth limit

### Game Launch with Millennium
- `pc.steamLaunchGame(appId, args?)` - launch game via Steam protocol
- `pc.steamLaunchWithMillennium(appId, profile?)` - launch with specific Millennium profile

## Implementation Steps

### 1. jsplugins.rs - Add Host Functions
Add to `HOST_FUNCTIONS` map and implement handlers with proper sandboxing.

### 2. Manifest Permissions
New permissions in `PluginManifest`:
- `millennium_install` - read/write Steam/Millennium directories
- `steam_control` - execute Steam CLI commands

### 3. Plugin Update
Update `steam-millennium.json` with new permissions and active features.

### 4. Security
- Validate paths stay within Steam/Millennium directories
- Rate-limit Steam CLI calls
- Log all mutating operations

## Files to Modify
- `PC Agent Rust/src/jsplugins.rs` - host functions
- `PC Agent Rust/src/steam.rs` - add Steam CLI helpers
- `plugin-catalog/steam-millennium.json` - updated manifest + main.js