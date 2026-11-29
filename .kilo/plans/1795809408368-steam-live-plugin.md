# Plan: Live Steam/Millennium plugin + fix stalled 0% progress

## Problem
- `GET /steam` and `pc.steam()` return `speed_bps: 0` / `eta_seconds: 0` on the **first** call because the agent computes speed from **two** `BytesDownloaded` measurements over time (`PC Agent Rust/src/steam.rs`, `with_speed()`). Until the second measurement lands, progress reads as stalled/0% and the phone tile shows no speed.
- The existing marketplace plugin `steam-millennium` polls every 2s (`interval_ms: 2000`) and only logs; it does not drive a "really live" read.
- The user wants a Millennium plugin that reads Steam data in a really live way.

## Decisions
1. **Fix the stalled 0% in the agent**, not only in the plugin. Both `GET /steam` and `GET /downloads` (and therefore `pc.steam()` for every plugin + the Android phone) benefit from a warm-up measurement.
2. **Keep the plugin read-only**: Millennium plugin gets data only via `pc.steam()` (the `steam` permission). No filesystem access — that stays in `src/steam.rs`.
3. **Android phone already reads `GET /steam` directly** (`MainActivity.kt:loadSteam()`, `LiveStatus.kt:readDownloads()`). No phone change required for the fix; the phone will automatically show live values once the agent returns them.
4. **Millennium plugin**: create a new marketplace package `millennium-live` (or version-bump `steam-millennium`) with `interval_ms: 1000`, permissions `["log","status","steam"]`, that calls `pc.steam()` each tick, logs only on change, and exposes a fast-read path for the phone UI.

## Plan file
Saved at `.kilo\plans\1795809408368-steam-live-plugin.md` — implementation agent should read this first.

## Tasks (implementation agent)

### Task 1: Warm up the speed measurement on first read
File: `PC Agent Rust/src/steam.rs`

Current behavior: `downloads()` and `status()` call `with_speed()` once; on first call there is no previous sample, so `speed_bps`/`eta_seconds` stay 0.

Change: on the first call for a given app, **prime** `SPEED` with the current `bytes_downloaded` as a sample (no speed yet, but recorded), then do a second read after a short settled gap so the first `GET /steam` already returns real `speed_bps`/`eta_seconds`.

Simplest robust approach that doesn't block the HTTP thread:
- Keep the existing two-measurement math, but when `SPEED` is empty and there are active downloads, store an initial sample for each app immediately (speed 0), then return the list. The **second** call (which the Android phone and UI do within ~1–2 s anyway) will already compute real speed.
- Alternatively add a tiny `tokio::time::sleep` (e.g. 800 ms, above `MIN_SPEED_GAP: 700 ms`) inside `spawn_blocking` before computing speed when no prior sample exists, so the very first response already has real speed.

Recommended: add the short sleep in `spawn_blocking` only when `SPEED` is empty and downloads exist, so the first HTTP response is already live. Subsequent calls stay instant (cache hit).

Also ensure `downloads()` (used by `GET /downloads` and as fallback on the phone) gets the same treatment.

### Task 2: Ensure `GET /downloads` returns headline fields too
File: `PC Agent Rust/src/routes.rs` (`downloads_ep`)

Currently returns `{"downloadments": [...]}`. The Android fallback `parseDownloads()` (MainActivity.kt:363) reads top-level fields from `{"downloadments": ...}` but also expects possible top-level `speed_bps`/`eta_seconds`. Make `downloads_ep` mirror the headline fields of the most-progress download at top level (`speed_bps`, `eta_seconds`, `progress_percent`, `app_name`, `bytes_downloaded`, `bytes_total`) so the fallback path on the phone is fully live too.

### Task 3: Create/replace the Millennium live plugin package
File: `plugin-catalog/millennium-live.json` (new) — or version-bump `plugin-catalog/steam-millennium.json` to v3.

Manifest fields:
- `id`: `millennium-live` (or `steam-millennium` if version-bumping)
- `permissions`: `["log","status","steam"]`
- `interval_ms`: `1000` (fast tick for "really live")
- `idle_timeout_s`: `0` (never auto-stop while downloads run — the game-optimizer precedent; `game-optimizer` has `0` so timeout doesn't fire mid-session)
- `files.main.js`: JS that on each `tick()` calls `pc.steam()`, compares to previous state, and `pc.log()` only on change (detected/running/millennium/downloading/progress/speed/ETA). Avoids Journal spam. On download start/finish emit a `>` result line once.

JS skeleton (adapt from existing `steam-millennium.json` main.js):
```js
var letzt = null;
function tick() {
  var s = pc.steam();
  if (!s || !s.detected) { if (letzt) { pc.log("Steam nicht erkannt");letzt=null;} return; }
  var wechsel = false;
  if (!letzt || letzt.downloading !== s.downloading) { wechsel = true; }
  if (!letzt || letzt.progress_percent !== s.progress_percent) { wechsel = true; }
  if (!letzt || letzt.speed_bps !== s.speed_bps) { wechsel = true; }
  if (wechsel) {
    var zeile = s.app_name + " " + prozent(s.progress_percent) + "%";
    if (s.speed_bps > 0) zeile += " · " + tempo(s.speed_bps) + "/s";
    if (s.eta_seconds > 0) zeile += " · noch " + rest(s.eta_seconds);
    pc.log(zeile);
  }
  zuletzt = s;
}
function activate() { pc.log("Millennium-Live aktiv (pc.steam() alle 1s)"); }
```
Include helper functions `prozent`, `tempo`, `rest` (same as existing package).

### Task 4: Register the new package in `plugins.json`
File: `plugin-catalog/plugins.json`

Add entry:
```json
{"id":"millennium-live","name":"Steam + Millennium (live)","description":"...","version":"1","url":"https://raw.githubusercontent.com/ege16tan/pc-steuerung/main/plugin-catalog/millennium-live.json"}
```

### Task 5: Validate
- `cargo test` in `PC Agent Rust` (existing steam tests + jsplugins tests for `steam-millennium` package must still pass; add a test that first `GET /steam` returns non-zero speed after the warm-up).
- `GET http://127.0.0.1:8000/steam` twice in quick succession → second call shows `speed_bps > 0` when a download is active (or simulate with a temp `appmanifest_*.acf` and two `BytesDownloaded` values).
- Android debug build loads the Steam tile and shows speed/ETA rather than stuck 0%.
- Plugin installs from catalog, `pc.steam()` works, logs only on change.

## Open questions / risks
- The warm-up sleep adds ~800 ms to the **first** `GET /steam`/`GET /downloads` response when Steam has active downloads but no prior sample. Acceptable for a status read; document it.
- If no Steam download is active, nothing changes (returns empty, speed 0 — correct).
- `idle_timeout_s: 0` means the Millennium plugin never auto-stops; user must stop it manually or it runs until agent restart. Matches `game-optimizer` precedent.
- Version-bumping `steam-millennium` vs new `millennium-live` id: recommend new id so existing installs aren't forcibly replaced; user can install both.

## Boundaries (out of scope)
- No filesystem access for the plugin (stays in agent).
- No Android source changes required for the fix.
- No commit/push unless explicitly asked.
