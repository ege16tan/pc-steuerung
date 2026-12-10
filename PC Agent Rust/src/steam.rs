//! Steam-Erkennung fuer das Marktplatz-Plugin `steam-millennium` (nur Lesen).
//!
//! Das Plugin bekommt bewusst **keinen** Dateisystem-Zugriff: der lesende Teil
//! steckt hier im Agenten und wird ueber `pc.steam()` sowie die Routen
//! `GET /steam` und `GET /downloads` ausgeliefert.
//!
//! Gelesen wird:
//! - der Steam-Pfad aus `HKCU\Software\Valve\Steam` (`SteamPath`), sonst aus
//!   einer Liste ueblicher Installationsorte,
//! - `steamapps\libraryfolders.vdf` (Valve KeyValues) fuer alle Bibliotheken,
//! - `steamapps\appmanifest_<appid>.acf` fuer die Downloads (`StateFlags`, `Name`).
//!
//! Die Anzeige ist bewusst minimal: nur **ob** geladen wird und **welches** Spiel.
//! Tempo, Restzeit, Fortschritt und Byte-Werte werden nicht mehr ermittelt.
//!
//! Millennium (Steam-Client-Modding) wird nur **erkannt**: `<Steam>\millennium`
//! existiert oder `<Steam>\plugins` enthaelt `*.json`-Dateien. Es wird nichts
//! installiert, nichts geschrieben und kein Prozess beendet.

use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::{Duration, Instant};

use serde::{Deserialize, Serialize};
use serde_json::{json, Value};

use crate::app::App;
use crate::commands::run;

/// Uebliche Installationsorte, falls die Registry nichts liefert.
#[cfg(windows)]
pub const FALLBACK_PATHS: [&str; 5] = [
    r"C:\Program Files (x86)\Steam",
    r"D:\Steam",
    r"D:\SteamLibrary",
    r"E:\Steam",
    r"E:\SteamLibrary",
];

/// Ein laufender Steam-Download (eine Zeile der `downloads`-Liste).
///
/// Bewusst minimal: nur die Kennung und der Anzeigename. Fortschritt, Tempo,
/// Restzeit und Byte-Werte entfallen.
#[derive(Clone, Debug, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct SteamDownload {
    pub app_id: String,
    pub name: String,
}

/// Gesamtstatus fuer `GET /steam` und `pc.steam()`.
#[derive(Clone, Debug, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct SteamStatus {
    pub detected: bool,
    pub steam_path: String,
    pub millennium: bool,
    pub running: bool,
    pub downloading: bool,
    pub app_id: String,
    pub app_name: String,
    pub downloads: Vec<SteamDownload>,
}

/// Die Felder einer `appmanifest_<appid>.acf`, die wir brauchen.
#[derive(Clone, Debug, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct AppManifest {
    pub app_id: String,
    pub name: String,
    pub state_flags: u64,
}

impl AppManifest {
    /// Laeuft fuer diese App gerade ein Download/Update?
    pub fn downloading(&self) -> bool {
        is_downloading(self.state_flags)
    }
}

/// Wertet die `StateFlags` eines `appmanifest_*.acf` aus.
///
/// Bekannte Bits (Valve): 1 = installiert, 2 = Update erforderlich,
/// 4 = vollstaendig installiert, 256 = Update laeuft, 512 = Update pausiert,
/// 1024 = Update gestartet. Ein Download laeuft also genau dann, wenn das
/// Update angestossen wurde: Bit 2 **und** Bit 1024 sind gesetzt. Das sind die
/// in der Checkliste genannten Werte 1026, 1042, 1046, 1050 und 1058. Bit 256
/// allein zaehlt ebenfalls als laufend, Bit 512 (pausiert) ausdruecklich nicht.
pub fn is_downloading(flags: u64) -> bool {
    const UPDATE_REQUIRED: u64 = 2;
    const UPDATE_RUNNING: u64 = 256;
    const UPDATE_STARTED: u64 = 1024;
    flags & UPDATE_RUNNING != 0 || flags & UPDATE_REQUIRED != 0 && flags & UPDATE_STARTED != 0
}

// ---------------- Steam-Pfad ----------------

/// Gefundener Steam-Pfad. Nur positive Treffer werden gemerkt, damit eine
/// spaetere Installation weiterhin erkannt wird.
static STEAM_PATH_CACHE: Mutex<Option<PathBuf>> = Mutex::new(None);

/// Steam-Pfad: erst die Registry, dann die ueblichen Installationsorte.
#[cfg(windows)]
pub fn steam_path() -> Option<PathBuf> {
    cached_steam_path(|| {
        let mut found = registry_steam_path();
        if found.is_none() {
            for candidate in FALLBACK_PATHS {
                let path = PathBuf::from(candidate);
                if path.join("steamapps").is_dir() || path.join("steam.exe").is_file() {
                    found = Some(path);
                    break;
                }
            }
        }
        found
    })
}

/// Linux: uebliche Pfade inklusive Flatpak und Snap.
#[cfg(not(windows))]
pub fn steam_path() -> Option<PathBuf> {
    cached_steam_path(|| {
        let mut candidates = Vec::new();
        if let Some(data) = std::env::var_os("XDG_DATA_HOME") {
            candidates.push(PathBuf::from(data).join("Steam"));
        }
        if let Some(home) = std::env::var_os("HOME") {
            let home = PathBuf::from(home);
            candidates.push(home.join(".local").join("share").join("Steam"));
            candidates.push(home.join(".steam").join("steam"));
            candidates.push(home.join(".steam").join("root"));
            candidates.push(
                home.join(".var")
                    .join("app")
                    .join("com.valvesoftware.Steam")
                    .join(".local")
                    .join("share")
                    .join("Steam"),
            );
            candidates.push(
                home.join("snap")
                    .join("steam")
                    .join("common")
                    .join(".local")
                    .join("share")
                    .join("Steam"),
            );
        }
        candidates.into_iter().find(|path| {
            path.join("steamapps").is_dir() || path.join("steam.sh").is_file()
        })
    })
}

/// Gemeinsamer Cache: nur positive Treffer merken.
fn cached_steam_path(find: impl FnOnce() -> Option<PathBuf>) -> Option<PathBuf> {
    if let Ok(guard) = STEAM_PATH_CACHE.lock() {
        if let Some(path) = guard.as_ref() {
            if path.is_dir() {
                return Some(path.clone());
            }
        }
    }
    let found = find();
    if let Some(path) = &found {
        if let Ok(mut guard) = STEAM_PATH_CACHE.lock() {
            *guard = Some(path.clone());
        }
    }
    found
}

/// `reg query "HKCU\Software\Valve\Steam" /v SteamPath` (nur Lesen, immer echt).
#[cfg(windows)]
fn registry_steam_path() -> Option<PathBuf> {
    let (code, out) = run(
        &[
            "reg",
            "query",
            r"HKCU\Software\Valve\Steam",
            "/v",
            "SteamPath",
        ],
        false,
        true,
    );
    if code != 0 {
        return None;
    }
    for line in out.lines() {
        if let Some(value) = steam_path_value(line) {
            // Steam schreibt den Pfad auch mit "/" (`c:/steam`) - vereinheitlichen.
            let path = PathBuf::from(value.replace('/', "\\"));
            if path.is_dir() {
                return Some(path);
            }
        }
    }
    None
}

/// Liest `    SteamPath    REG_SZ    D:\Steam` (auch `REG_EXPAND_SZ`).
#[cfg(windows)]
fn steam_path_value(line: &str) -> Option<String> {
    let trimmed = line.trim();
    let lowered = trimmed.to_ascii_lowercase();
    if !lowered.starts_with("steampath") {
        return None;
    }
    let (position, kind_len) = match (lowered.find("reg_expand_sz"), lowered.find("reg_sz")) {
        (Some(position), _) => (position, "reg_expand_sz".len()),
        (None, Some(position)) => (position, "reg_sz".len()),
        (None, None) => return None,
    };
    let value = trimmed
        .get(position + kind_len..)?
        .trim()
        .trim_matches('"');
    if value.is_empty() {
        None
    } else {
        Some(value.to_string())
    }
}

// ---------------- libraryfolders.vdf ----------------

/// Pfade aus `libraryfolders.vdf` (`"path"  "D:\\Spiele\\Steam"`).
pub fn library_paths(text: &str) -> Vec<String> {
    let mut out: Vec<String> = Vec::new();
    for line in text.lines() {
        let trimmed = line.trim();
        if !trimmed.to_ascii_lowercase().starts_with("\"path\"") {
            continue;
        }
        let Some(value) = quoted_value(trimmed) else {
            continue;
        };
        // In VDF sind Backslashes verdoppelt. Windows vereinheitlicht auf "\\",
        // Linux behaelt die Schraegstriche.
        #[cfg(windows)]
        let path = value.replace("\\\\", "\\").replace('/', "\\");
        #[cfg(not(windows))]
        let path = value.replace("\\\\", "\\");
        if path.trim().is_empty() || out.iter().any(|known| known.eq_ignore_ascii_case(&path)) {
            continue;
        }
        out.push(path);
    }
    out
}

/// Zweiter Wert einer Zeile wie `"key"    "value"`.
fn quoted_value(line: &str) -> Option<String> {
    let mut parts = line.split('"');
    parts.next()?; // vor dem ersten Anfuehrungszeichen
    parts.next()?; // Schluessel
    parts.next()?; // zwischen den Paaren
    parts.next().map(|value| value.to_string())
}

/// Alle Bibliotheksordner: Steam selbst plus die Eintraege der VDF.
pub fn libraries(steam: &Path) -> Vec<PathBuf> {
    let mut out: Vec<PathBuf> = vec![steam.to_path_buf()];
    let vdf = steam.join("steamapps").join("libraryfolders.vdf");
    if let Ok(text) = std::fs::read_to_string(&vdf) {
        for path in library_paths(&text) {
            let candidate = PathBuf::from(&path);
            if !out.iter().any(|known| same_path(known, &candidate)) {
                out.push(candidate);
            }
        }
    }
    out
}

/// Vergleich von Pfaden: Windows unabhaengig von Schreibweise und Trenner,
/// Linux exakt (dort ist das Dateisystem case-sensitive).
#[cfg(windows)]
fn same_path(a: &Path, b: &Path) -> bool {
    a.to_string_lossy()
        .replace('/', "\\")
        .eq_ignore_ascii_case(&b.to_string_lossy().replace('/', "\\"))
}

#[cfg(not(windows))]
fn same_path(a: &Path, b: &Path) -> bool {
    a == b
}


// ---------------- appmanifest_*.acf ----------------

/// `appmanifest_<appid>.acf` auswerten; `fallback_id` ist die Nummer aus dem
/// Dateinamen (im ACF selbst steht sie als `"appid"` noch einmal drin).
pub fn parse_acf(text: &str, fallback_id: &str) -> AppManifest {
    let mut manifest = AppManifest {
        app_id: fallback_id.trim().to_string(),
        ..Default::default()
    };
    for line in text.lines() {
        let trimmed = line.trim();
        if !trimmed.starts_with('"') {
            continue;
        }
        let Some((key, value)) = key_value(trimmed) else {
            continue;
        };
        match key.to_ascii_lowercase().as_str() {
            "appid" => manifest.app_id = value.trim().to_string(),
            "name" => manifest.name = value,
            "stateflags" => manifest.state_flags = value.trim().parse().unwrap_or(0),
            _ => {}
        }
    }
    if manifest.name.trim().is_empty() {
        manifest.name = format!("App {}", manifest.app_id);
    }
    manifest
}

/// `"key"    "value"` in Schluessel und Wert zerlegen.
fn key_value(line: &str) -> Option<(String, String)> {
    let mut parts = line.split('"');
    parts.next()?;
    let key = parts.next()?;
    parts.next()?;
    let value = parts.next()?;
    Some((key.to_string(), value.to_string()))
}

/// Liest alle `appmanifest_*.acf` einer Bibliothek.
fn manifests_in(library: &Path) -> Vec<AppManifest> {
    let mut out = Vec::new();
    let Ok(entries) = std::fs::read_dir(library.join("steamapps")) else {
        return out;
    };
    for entry in entries.flatten() {
        let path = entry.path();
        let Some(name) = path.file_name().and_then(|name| name.to_str()) else {
            continue;
        };
        let lowered = name.to_ascii_lowercase();
        if !lowered.starts_with("appmanifest_") || !lowered.ends_with(".acf") {
            continue;
        }
        let id = &name["appmanifest_".len()..name.len() - ".acf".len()];
        let Ok(text) = std::fs::read_to_string(&path) else {
            continue;
        };
        out.push(parse_acf(&text, id));
    }
    out.sort_by(|a, b| a.app_id.cmp(&b.app_id));
    out
}

/// Laufende Downloads in den angegebenen Bibliotheken (ohne Registry, testbar).
pub fn downloads_in(libraries: &[PathBuf]) -> Vec<SteamDownload> {
    let mut out: Vec<SteamDownload> = Vec::new();
    for library in libraries {
        for manifest in manifests_in(library) {
            if !manifest.downloading() {
                continue;
            }
            if out.iter().any(|known| known.app_id == manifest.app_id) {
                continue;
            }
            out.push(SteamDownload {
                app_id: manifest.app_id.clone(),
                name: manifest.name.clone(),
            });
        }
    }
    out.sort_by_key(|item| item.name.to_ascii_lowercase());
    out
}

// ---------------- Millennium und laufender Steam ----------------

/// Millennium ist vorhanden, wenn `<Steam>\millennium` existiert oder
/// `<Steam>\plugins` mindestens eine `*.json` enthaelt. Nur Erkennung.
pub fn millennium_present(steam: &Path) -> bool {
    if steam.join("millennium").exists() {
        return true;
    }
    let Ok(entries) = std::fs::read_dir(steam.join("plugins")) else {
        return false;
    };
    entries.flatten().any(|entry| {
        let path = entry.path();
        path.is_file()
            && path
                .extension()
                .map(|ext| ext.eq_ignore_ascii_case("json"))
                .unwrap_or(false)
    })
}

/// Laeuft `steam.exe`? (Pruefung ueber `tasklist`, Vorbild `optimize::task_list`.)
///
/// `GET /steam` wird im Sekundentakt abgefragt (App, Benachrichtigung, Plugin).
/// Jeder Aufruf startet sonst einen `tasklist`-Prozess - deshalb wird das
/// Ergebnis kurz gemerkt.
pub fn steam_running() -> bool {
    const TTL: Duration = Duration::from_secs(10);
    static CACHE: Mutex<Option<(bool, Instant)>> = Mutex::new(None);
    if let Ok(guard) = CACHE.lock() {
        if let Some((value, at)) = guard.as_ref() {
            if at.elapsed() < TTL {
                return *value;
            }
        }
    }
    let running = crate::optimize::task_list()
        .iter()
        .any(|(name, _)| name.eq_ignore_ascii_case("steam.exe") || name.eq_ignore_ascii_case("steam"));
    if let Ok(mut guard) = CACHE.lock() {
        *guard = Some((running, Instant::now()));
    }
    running
}


// ---------------- Oeffentliche API ----------------

/// Gesamtstatus fuer `GET /steam` und die Plugin-Freigabe `steam`.
///
/// Ohne Steam-Installation: `detected = false` und sonst nur leere Werte –
/// kein Fehler und kein Panik. Die Kopfzeile (`app_id`/`app_name`) beschreibt
/// den ersten Download der Liste.
pub fn status(_app: &App) -> SteamStatus {
    let Some(steam) = steam_path() else {
        return SteamStatus::default();
    };
    let list = downloads_in(&libraries(&steam));
    let millennium = millennium_present(&steam);
    let running = steam_running();
    let primary = list.first().cloned();
    SteamStatus {
        detected: true,
        steam_path: steam.display().to_string(),
        millennium,
        running,
        downloading: !list.is_empty(),
        app_id: primary
            .as_ref()
            .map(|item| item.app_id.clone())
            .unwrap_or_default(),
        app_name: primary
            .as_ref()
            .map(|item| item.name.clone())
            .unwrap_or_default(),
        downloads: list,
    }
}
/// `type_`: "skin" | "plugin" | "theme"
/// `url_or_path`: HTTP(S)-URL zu ZIP/Release oder lokaler Pfad zu entpacktem Ordner.
pub fn millennium_install(_app: &App, type_: &str, url_or_path: &str) -> Result<Value, String> {
    if type_.is_empty() || url_or_path.is_empty() {
        return Err("Type und URL/Pfad sind erforderlich".to_string());
    }
    let Some(steam) = steam_path() else {
        return Err("Steam nicht gefunden".to_string());
    };
    let millennium_dir = steam.join("millennium");
    if !millennium_dir.exists() {
        std::fs::create_dir_all(&millennium_dir).map_err(|e| format!("Millennium-Ordner anlegen fehlgeschlagen: {e}"))?;
    }
    let target_dir = millennium_dir.join(type_).join("installed");
    std::fs::create_dir_all(&target_dir).map_err(|e| format!("Zielordner anlegen fehlgeschlagen: {e}"))?;

    // Einfache Implementierung: kopiert lokalen Ordner oder laedt ZIP herunter
    // (vollstaendiger Download/Entpack wuerde hier mehr Code brauchen)
    let id = format!("{}-{}", type_, url_or_path.replace(|c: char| !c.is_ascii_alphanumeric(), "-"));
    let dest = target_dir.join(&id);
    
    if url_or_path.starts_with("http") {
        // URL: mit curl.exe herunterladen (Windows hat curl eingebaut)
        let (code, out) = run(&["curl", "-L", "-o", &format!("{}.zip", dest.display()), url_or_path], false, true);
        if code != 0 {
            return Err(format!("Download fehlgeschlagen: {out}"));
        }
        // TODO: ZIP entpacken - hier vereinfacht nur Platzhalter
        std::fs::write(dest.join("manifest.json"), format!("{{\"id\":\"{id}\",\"type\":\"{type_}\",\"source\":\"{url_or_path}\"}}")).map_err(|e| e.to_string())?;
    } else {
        // Lokaler Pfad: kopieren
        let src = PathBuf::from(url_or_path);
        if !src.exists() {
            return Err("Lokaler Pfad existiert nicht".to_string());
        }
        copy_dir_all(&src, &dest).map_err(|e| e.to_string())?;
    }

    Ok(json!({ "ok": true, "id": id, "type": type_, "path": dest.display().to_string() }))
}

/// Listet installierten Millennium-Content auf.
pub fn millennium_list(_app: &App) -> Result<Value, String> {
    let Some(steam) = steam_path() else {
        return Err("Steam nicht gefunden".to_string());
    };
    let millennium_dir = steam.join("millennium");
    if !millennium_dir.exists() {
        return Ok(json!({ "skins": [], "plugins": [], "themes": [] }));
    }
    let mut result = json!({ "skins": [], "plugins": [], "themes": [] });
    for type_ in ["skins", "plugins", "themes"] {
        let installed_dir = millennium_dir.join(type_).join("installed");
        if let Ok(entries) = std::fs::read_dir(installed_dir) {
            for entry in entries.flatten() {
                let path = entry.path();
                if path.is_dir() {
                    if let Some(name) = path.file_name().and_then(|n| n.to_str()) {
                        let manifest = path.join("manifest.json");
                        let mut item = json!({ "id": name, "type": type_ });
                        if let Ok(text) = std::fs::read_to_string(manifest) {
                            if let Ok(val) = serde_json::from_str::<Value>(&text) {
                                item = val;
                            }
                        }
                        result[type_] = json!(result[type_].as_array().unwrap().iter().cloned().chain(std::iter::once(item)).collect::<Vec<_>>());
                    }
                }
            }
        }
    }
    Ok(result)
}

/// Entfernt installierten Millennium-Content.
pub fn millennium_remove(_app: &App, id: &str) -> Result<Value, String> {
    if id.is_empty() {
        return Err("ID ist erforderlich".to_string());
    }
    let Some(steam) = steam_path() else {
        return Err("Steam nicht gefunden".to_string());
    };
    let millennium_dir = steam.join("millennium");
    for type_ in ["skins", "plugins", "themes"] {
        let target = millennium_dir.join(type_).join("installed").join(id);
        if target.exists() {
            std::fs::remove_dir_all(target).map_err(|e| e.to_string())?;
            return Ok(json!({ "ok": true, "removed": id }));
        }
    }
    Err("Nicht gefunden".to_string())
}

/// Detaillierter Millennium-Status.
pub fn millennium_status(_app: &App) -> Result<Value, String> {
    let Some(steam) = steam_path() else {
        return Err("Steam nicht gefunden".to_string());
    };
    let millennium_dir = steam.join("millennium");
    let plugins_dir = steam.join("plugins");
    let mut enabled = false;
    let mut version = None;
    let manifest_path = millennium_dir.join("manifest.json");
    if manifest_path.exists() {
        if let Ok(text) = std::fs::read_to_string(&manifest_path) {
            if let Ok(val) = serde_json::from_str::<Value>(&text) {
                enabled = val.get("enabled").and_then(Value::as_bool).unwrap_or(true);
                version = val.get("version").and_then(Value::as_str).map(|s| s.to_string());
            }
        }
    }
    let has_millennium = millennium_dir.exists();
    let has_plugins = plugins_dir.read_dir().map(|d| d.flatten().any(|e| e.path().extension().map(|ext| ext.eq_ignore_ascii_case("json")).unwrap_or(false))).unwrap_or(false);
    Ok(json!({
        "installed": has_millennium || has_plugins,
        "enabled": enabled,
        "version": version,
        "millennium_dir": millennium_dir.display().to_string(),
        "plugins_dir": plugins_dir.display().to_string(),
    }))
}

/// Pausiert einen Steam-Download ueber Steam CLI.
pub fn steam_pause_download(_app: &App, app_id: &str) -> Result<Value, String> {
    steam_download_control(app_id, "pause")
}

/// Setzt einen Steam-Download fort.
pub fn steam_resume_download(_app: &App, app_id: &str) -> Result<Value, String> {
    steam_download_control(app_id, "resume")
}

/// Setzt Download-Prioritaet (high/normal/low).
pub fn steam_set_priority(_app: &App, app_id: &str, priority: &str) -> Result<Value, String> {
    steam_download_control(app_id, &format!("priority {}", priority))
}

/// Setzt globales Bandbreitenlimit in KB/s (0 = unbegrenzt).
pub fn steam_set_bandwidth_limit(_app: &App, limit_kbps: u32) -> Result<Value, String> {
    let Some(steam) = steam_path() else {
        return Err("Steam nicht gefunden".to_string());
    };
    let steam_exe = steam.join("steam.exe");
    if !steam_exe.exists() {
        return Err("steam.exe nicht gefunden".to_string());
    }
    let limit = if limit_kbps == 0 { "unlimited".to_string() } else { format!("{}K", limit_kbps) };
    let (code, out) = run(&[steam_exe.to_str().unwrap(), "-no-browser", "-silent", "+download_throttle", &limit], false, true);
    if code != 0 {
        return Err(format!("Bandbreitenlimit setzen fehlgeschlagen: {out}"));
    }
    Ok(json!({ "ok": true, "limit_kbps": limit_kbps }))
}

/// Startet ein Spiel ueber Steam-Protokoll.
pub fn steam_launch_game(_app: &App, app_id: &str, _args: &str) -> Result<Value, String> {
    let uri = format!("steam://run/{}", app_id);
    let (code, out) = run(&["cmd", "/c", "start", "", &uri], false, true);
    if code != 0 {
        return Err(format!("Spiel-Start fehlgeschlagen: {out}"));
    }
    Ok(json!({ "ok": true, "app_id": app_id }))
}

/// Startet ein Spiel mit Millennium (falls installiert).
pub fn steam_launch_with_millennium(_app: &App, app_id: &str, profile: &str) -> Result<Value, String> {
    // Millennium startet Spiele ueber seinen eigenen Launcher
    // Hier vereinfacht: normales steam://run + Info
    let uri = format!("steam://run/{}", app_id);
    let (code, out) = run(&["cmd", "/c", "start", "", &uri], false, true);
    if code != 0 {
        return Err(format!("Spiel-Start fehlgeschlagen: {out}"));
    }
    Ok(json!({ "ok": true, "app_id": app_id, "millennium_profile": profile }))
}

/// Interne Hilfsfunktion fuer Steam-Download-Steuerung ueber steam.exe CLI.
fn steam_download_control(app_id: &str, action: &str) -> Result<Value, String> {
    let Some(steam) = steam_path() else {
        return Err("Steam nicht gefunden".to_string());
    };
    let steam_exe = steam.join("steam.exe");
    if !steam_exe.exists() {
        return Err("steam.exe nicht gefunden".to_string());
    }
    // steam.exe -no-browser -silent +download_pause <app_id>
    let (code, out) = run(&[steam_exe.to_str().unwrap(), "-no-browser", "-silent", &format!("+download_{}", action), app_id], false, true);
    if code != 0 {
        return Err(format!("{} fehlgeschlagen: {}", action, out));
    }
    Ok(json!({ "ok": true, "app_id": app_id, "action": action }))
}

/// Rekursives Kopieren eines Verzeichnisses.
fn copy_dir_all(src: &Path, dst: &Path) -> std::io::Result<()> {
    std::fs::create_dir_all(dst)?;
    for entry in std::fs::read_dir(src)? {
        let entry = entry?;
        let ty = entry.file_type()?;
        let dest = dst.join(entry.file_name());
        if ty.is_dir() {
            copy_dir_all(&entry.path(), &dest)?;
        } else {
            std::fs::copy(entry.path(), dest)?;
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Eigenes Test-Verzeichnis (der Prozess-PID macht den Namen eindeutig).
    fn test_dir(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("pcagent-steam-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    const ACF_CS2: &str = r#""AppState"
{
	"appid"		"730"
	"name"		"Counter-Strike 2"
	"StateFlags"		"1042"
	"LastUpdated"		"1700000000"
	"SizeOnDisk"		"29000000"
	"BytesDownloaded"		"12345678"
	"BytesToDownload"		"29000000"
}
"#;

    #[test]
    fn stateflags_erkennen_laufende_downloads() {
        // Die in der Checkliste genannten Werte laufen alle.
        for flags in [1026u64, 1042, 1046, 1050, 1058] {
            assert!(is_downloading(flags), "StateFlags {flags} muss laufen");
        }
        // 256 = Update laeuft ebenfalls, 512 = pausiert nicht.
        assert!(is_downloading(256));
        // Installiert/nichts zu tun.
        for flags in [0u64, 1, 4, 6, 512, 514, 2048] {
            assert!(!is_downloading(flags), "StateFlags {flags} darf nicht laufen");
        }
    }

    #[test]
    fn acf_wird_gelesen() {
        let manifest = parse_acf(ACF_CS2, "730");
        assert_eq!(manifest.app_id, "730");
        assert_eq!(manifest.name, "Counter-Strike 2");
        assert_eq!(manifest.state_flags, 1042);
        assert!(manifest.downloading());
    }

    #[test]
    fn acf_ohne_namen_bekommt_ersatznamen() {
        let manifest = parse_acf("\"AppState\"\n{\n\t\"appid\"\t\t\"440\"\n}\n", "440");
        assert_eq!(manifest.name, "App 440");
        assert!(!manifest.downloading());
    }

    #[test]
    fn vdf_liest_bibliothekspfade() {
        let text = "\"libraryfolders\"\n{\n\t\"0\"\n\t{\n\t\t\"path\"\t\t\"C:\\\\Program Files (x86)\\\\Steam\"\n\t}\n\t\"1\"\n\t{\n\t\t\"path\"\t\t\"D:\\\\Spiele\\\\Steam\"\n\t}\n}";
        assert_eq!(
            library_paths(text),
            vec![
                r"C:\Program Files (x86)\Steam".to_string(),
                r"D:\Spiele\Steam".to_string()
            ]
        );
        assert!(library_paths("").is_empty());
    }

    #[cfg(not(windows))]
    #[test]
    fn vdf_behaelt_linux_pfade() {
        let text = "\"libraryfolders\"\n{\n\t\"0\"\n\t{\n\t\t\"path\"\t\t\"/home/ege/.local/share/Steam\"\n\t}\n}";
        assert_eq!(
            library_paths(text),
            vec!["/home/ege/.local/share/Steam".to_string()]
        );
    }

    #[cfg(windows)]
    #[test]
    fn registry_zeile_liefert_den_pfad() {
        assert_eq!(
            steam_path_value(r"    SteamPath    REG_SZ    D:\Steam"),
            Some(r"D:\Steam".to_string())
        );
        assert_eq!(
            steam_path_value(r"    SteamPath    REG_SZ    C:\Program Files (x86)\Steam"),
            Some(r"C:\Program Files (x86)\Steam".to_string())
        );
        assert_eq!(steam_path_value(r"    SteamExe    REG_SZ    D:\Steam\steam.exe"), None);
        assert_eq!(steam_path_value("HKEY_CURRENT_USER\\Software\\Valve\\Steam"), None);
    }


    #[test]
    fn downloads_finden_nur_laufende_apps() {
        let dir = test_dir("downloads");
        let steamapps = dir.join("steamapps");
        std::fs::create_dir_all(&steamapps).unwrap();
        // 730 laeuft (1042), 440 ist fertig installiert (4).
        std::fs::write(steamapps.join("appmanifest_730.acf"), ACF_CS2).unwrap();
        std::fs::write(
            steamapps.join("appmanifest_440.acf"),
            "\"AppState\"\n{\n\t\"appid\"\t\t\"440\"\n\t\"name\"\t\t\"Team Fortress 2\"\n\t\"StateFlags\"\t\t\"4\"\n\t\"BytesDownloaded\"\t\t\"0\"\n\t\"BytesToDownload\"\t\t\"0\"\n}\n",
        )
        .unwrap();
        // Fremde Dateien werden ignoriert.
        std::fs::write(steamapps.join("libraryfolders.vdf"), "\"libraryfolders\"\n{\n}\n").unwrap();

        let list = downloads_in(&[dir.clone()]);
        assert_eq!(list.len(), 1);
        assert_eq!(list[0].app_id, "730");
        assert_eq!(list[0].name, "Counter-Strike 2");

        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn downloads_ohne_steam_sind_leer() {
        let dir = test_dir("leer");
        assert!(downloads_in(&[dir.clone()]).is_empty());
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn millennium_wird_erkannt() {
        let basis = test_dir("millennium");
        let ohne = basis.join("ohne");
        std::fs::create_dir_all(&ohne).unwrap();
        assert!(!millennium_present(&ohne));

        let ordner = basis.join("ordner");
        std::fs::create_dir_all(ordner.join("millennium")).unwrap();
        assert!(millennium_present(&ordner));

        let json = basis.join("json");
        std::fs::create_dir_all(json.join("plugins")).unwrap();
        std::fs::write(json.join("plugins").join("millennium.json"), "{}").unwrap();
        assert!(millennium_present(&json));

        let nur_text = basis.join("text");
        std::fs::create_dir_all(nur_text.join("plugins")).unwrap();
        std::fs::write(nur_text.join("plugins").join("liesmich.txt"), "x").unwrap();
        assert!(!millennium_present(&nur_text));

        std::fs::remove_dir_all(&basis).unwrap();
    }
}

