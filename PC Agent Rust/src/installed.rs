//! Installierte Programme des PCs (wie die App-Liste in den Windows-Einstellungen
//! bzw. BCUninstaller) und ihr Remote-Start.
//!
//! Gelesen werden nur die Uninstall-Schluessel der Registry (HKLM 64/32-Bit und
//! HKCU). Gestartet wird ausschliesslich ein Programm aus diesem Scan-Ergebnis
//! (Allowlist), nie ein frei uebergebener Pfad. Nur Lesen der Registry; der
//! Start selbst ist eine echte Aktion.

use std::path::{Path, PathBuf};
use std::sync::{Mutex, OnceLock};
use std::time::{Duration, Instant};

use serde::Serialize;

/// So lange bleibt ein Scan-Ergebnis fuer `GET /installed-apps` gueltig.
const CACHE_TTL: Duration = Duration::from_secs(30);

/// Ein installiertes Programm auf dem PC.
#[derive(Clone, Debug, Serialize, PartialEq)]
pub struct InstalledApp {
    /// Stabile Kennung (Hash aus Registry-Pfad und Unterschluessel).
    pub id: String,
    pub name: String,
    pub version: String,
    pub publisher: String,
    pub install_location: String,
    /// Ermittelte Startdatei; leer = nicht startbar.
    pub exe: String,
    pub launchable: bool,
}

/// Fehler beim Start eines Programms.
#[derive(Debug, PartialEq)]
pub enum LaunchError {
    /// Keine Kennung oder Programm nicht (mehr) in der Liste.
    NotFound,
    /// Programm ist bekannt, hat aber keine startbare EXE.
    NotLaunchable,
    /// Windows hat den Start abgelehnt.
    Failed(String),
}

type Cache = Mutex<Option<(Instant, Vec<InstalledApp>)>>;

fn cache() -> &'static Cache {
    static CACHE: OnceLock<Cache> = OnceLock::new();
    CACHE.get_or_init(|| Mutex::new(None))
}

/// Installierte Programme, alphabetisch. `refresh = false` nutzt den Cache
/// (hoechstens [`CACHE_TTL`] alt).
pub fn list(refresh: bool) -> Vec<InstalledApp> {
    let mut guard = cache().lock().unwrap_or_else(|e| e.into_inner());
    if !refresh {
        if let Some((at, apps)) = guard.as_ref() {
            if at.elapsed() < CACHE_TTL {
                return apps.clone();
            }
        }
    }
    let apps = scan();
    *guard = Some((Instant::now(), apps.clone()));
    apps
}

/// Ein Programm aus dem Scan-Ergebnis starten (nur erkannte EXE-Dateien).
pub fn launch(id: &str) -> Result<InstalledApp, LaunchError> {
    let id = id.trim();
    if id.is_empty() {
        return Err(LaunchError::NotFound);
    }
    let apps = list(false);
    let app = apps
        .into_iter()
        .find(|app| app.id == id)
        .ok_or(LaunchError::NotFound)?;
    if !app.launchable || app.exe.is_empty() {
        return Err(LaunchError::NotLaunchable);
    }
    let exe = PathBuf::from(&app.exe);
    if !exe.is_file() {
        return Err(LaunchError::Failed(format!(
            "Startdatei fehlt: {}",
            app.exe
        )));
    }
    let mut command = std::process::Command::new(&exe);
    if !app.install_location.is_empty() && Path::new(&app.install_location).is_dir() {
        command.current_dir(&app.install_location);
    }
    command
        .stdin(std::process::Stdio::null())
        .stdout(std::process::Stdio::null())
        .stderr(std::process::Stdio::null());
    match command.spawn() {
        Ok(_child) => Ok(app),
        Err(error) => Err(LaunchError::Failed(format!(
            "Start fehlgeschlagen: {error}"
        ))),
    }
}

/// Pairt einen Scan durch (Windows: Registry; sonst leer).
pub fn scan() -> Vec<InstalledApp> {
    #[cfg(windows)]
    {
        win::scan()
    }
    #[cfg(not(windows))]
    {
        Vec::new()
    }
}

// ---------------- gemeinsame Hilfen (plattformunabhaengig, testbar) ----------------

/// `%VAR%` durch die Umgebung ersetzen; unbekannte Variablen bleiben stehen.
fn expand_env(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    let mut rest = text;
    while let Some(start) = rest.find('%') {
        out.push_str(&rest[..start]);
        let after = &rest[start + 1..];
        match after.find('%') {
            Some(end) if end > 0 => {
                let name = &after[..end];
                match std::env::var(name) {
                    Ok(value) => out.push_str(&value),
                    Err(_) => {
                        out.push('%');
                        out.push_str(name);
                        out.push('%');
                    }
                }
                rest = &after[end + 1..];
            }
            _ => {
                out.push('%');
                rest = after;
                return finish_expand(out, rest);
            }
        }
    }
    finish_expand(out, rest)
}

fn finish_expand(mut out: String, rest: &str) -> String {
    out.push_str(rest);
    out
}

/// Vergleichsform eines Namens: klein, nur Buchstaben und Ziffern.
fn normalize(text: &str) -> String {
    text.chars()
        .filter(|c| c.is_alphanumeric())
        .flat_map(|c| c.to_lowercase())
        .collect()
}

/// FNV-1a (64 Bit) fuer eine kurze, stabile Kennung.
fn fnv1a(text: &str) -> u64 {
    let mut hash: u64 = 0xcbf2_9ce4_8422_2325;
    for byte in text.as_bytes() {
        hash ^= u64::from(*byte);
        hash = hash.wrapping_mul(0x0000_0100_0000_01b3);
    }
    hash
}

fn app_id(key_path: &str) -> String {
    format!("app-{:016x}", fnv1a(&key_path.to_ascii_lowercase()))
}

/// Startdatei aus `DisplayIcon` lesen: `"C:\Pfad\App.exe",0` -> `C:\Pfad\App.exe`.
fn exe_from_display_icon(raw: &str) -> Option<PathBuf> {
    let expanded = expand_env(raw.trim());
    let without_index = expanded.split(',').next().unwrap_or("").trim();
    let path = without_index
        .trim_matches('"')
        .trim()
        .trim_end_matches("@")
        .trim();
    let lower = path.to_ascii_lowercase();
    if !(lower.ends_with(".exe") || lower.ends_with(".com")) {
        return None;
    }
    let candidate = PathBuf::from(path);
    if candidate.is_file() {
        Some(candidate)
    } else {
        None
    }
}

/// Programmdateien, die nie die eigentliche App sind.
const NOISE_EXES: &[&str] = &[
    "unins", "uninstall", "setup", "update", "updater", "crash", "helper", "vcredist",
    "dxsetup", "install", "repair", "remove", "report",
];

/// Startdatei im Installationsordner suchen (nur eine Ebene, kein Rekursieren).
fn exe_in_dir(dir: &Path, name: &str, reg_name: &str) -> Option<PathBuf> {
    let entries = std::fs::read_dir(dir).ok()?;
    let mut exes: Vec<PathBuf> = Vec::new();
    for entry in entries.flatten() {
        let path = entry.path();
        if !path.is_file() {
            continue;
        }
        let is_exe = path
            .extension()
            .and_then(|ext| ext.to_str())
            .map(|ext| ext.eq_ignore_ascii_case("exe"))
            .unwrap_or(false);
        if !is_exe {
            continue;
        }
        let stem = path
            .file_stem()
            .and_then(|stem| stem.to_str())
            .unwrap_or("")
            .to_ascii_lowercase();
        if NOISE_EXES.iter().any(|noise| stem.contains(noise)) {
            continue;
        }
        exes.push(path);
    }
    if exes.is_empty() {
        return None;
    }
    let wanted: Vec<String> = [normalize(name), normalize(reg_name), normalize(
        dir.file_name().and_then(|part| part.to_str()).unwrap_or(""),
    )]
    .into_iter()
    .filter(|value| value.len() >= 3)
    .collect();
    for wanted in &wanted {
        for exe in &exes {
            let stem = normalize(exe.file_stem().and_then(|part| part.to_str()).unwrap_or(""));
            if stem.len() >= 3 && (stem == *wanted || wanted.contains(&stem) || stem.contains(wanted)) {
                return Some(exe.clone());
            }
        }
    }
    if exes.len() == 1 {
        return exes.into_iter().next();
    }
    None
}

/// Startdatei eines Eintrags bestimmen: zuerst `DisplayIcon`, dann der
/// Installationsordner.
fn resolve_exe(display_icon: &str, install_location: &str, name: &str, reg_name: &str) -> Option<PathBuf> {
    if let Some(exe) = exe_from_display_icon(display_icon) {
        return Some(exe);
    }
    let dir_text = expand_env(install_location.trim()).trim_matches('"').trim().to_string();
    if dir_text.is_empty() {
        return None;
    }
    let dir = PathBuf::from(dir_text);
    if !dir.is_dir() {
        return None;
    }
    exe_in_dir(&dir, name, reg_name)
}

/// Windows-Uninstall-Eintrag: Anzeige-Daten aus der Registry.
#[derive(Default)]
struct RawEntry {
    name: String,
    version: String,
    publisher: String,
    install_location: String,
    display_icon: String,
    uninstall_string: String,
    system_component: bool,
    parent_key: bool,
    release_type: String,
}

/// Eintrag behalten? (System-Komponenten, Updates und KB-Eintraege fallen weg.)
fn keep_entry(entry: &RawEntry) -> bool {
    let name = entry.name.trim();
    if name.is_empty() || entry.system_component || entry.parent_key {
        return false;
    }
    let release = entry.release_type.to_ascii_lowercase();
    if release.contains("update") || release.contains("hotfix") || release.contains("security") {
        return false;
    }
    let lower = name.to_ascii_lowercase();
    if lower.starts_with("kb") && lower[2..].chars().all(|c| c.is_ascii_digit()) && lower.len() > 2 {
        return false;
    }
    // Eintraege ohne Uninstall-Befehl und ohne Installationsort sind meist
    // Reste oder reine Komponenten.
    if entry.uninstall_string.trim().is_empty() && entry.install_location.trim().is_empty() {
        return false;
    }
    true
}

/// Roh-Eintraege in die fertige Liste umwandeln (Duplikate zusammenfassen).
fn build_list(raw: Vec<(String, RawEntry)>) -> Vec<InstalledApp> {
    let mut by_name: std::collections::HashMap<String, InstalledApp> = std::collections::HashMap::new();
    for (key_path, entry) in raw {
        if !keep_entry(&entry) {
            continue;
        }
        let name = entry.name.trim().to_string();
        let install_location = expand_env(entry.install_location.trim())
            .trim_matches('"')
            .trim()
            .to_string();
        let exe = resolve_exe(&entry.display_icon, &install_location, &name, key_path.rsplit('\\').next().unwrap_or(""))
            .map(|path| path.to_string_lossy().to_string())
            .unwrap_or_default();
        let app = InstalledApp {
            id: app_id(&key_path),
            name: name.clone(),
            version: entry.version.trim().to_string(),
            publisher: entry.publisher.trim().to_string(),
            install_location,
            launchable: !exe.is_empty(),
            exe,
        };
        let dedupe = name.to_lowercase();
        match by_name.get(&dedupe) {
            Some(existing) if existing.launchable || !app.launchable => {}
            _ => {
                by_name.insert(dedupe, app);
            }
        }
    }
    let mut apps: Vec<InstalledApp> = by_name.into_values().collect();
    apps.sort_by(|a, b| a.name.to_lowercase().cmp(&b.name.to_lowercase()).then(a.name.cmp(&b.name)));
    apps
}

#[cfg(windows)]
mod win {
    use super::*;
    use std::ffi::c_void;

    type Hkey = *mut c_void;

    const KEY_READ: u32 = 0x20019;
    const KEY_WOW64_64KEY: u32 = 0x0100;
    const REG_SZ: u32 = 1;
    const REG_EXPAND_SZ: u32 = 2;
    const REG_DWORD: u32 = 4;
    const HKEY_CURRENT_USER: Hkey = 0x8000_0001usize as Hkey;
    const HKEY_LOCAL_MACHINE: Hkey = 0x8000_0002usize as Hkey;

    #[link(name = "advapi32")]
    extern "system" {
        fn RegOpenKeyExW(
            hkey: Hkey,
            subkey: *const u16,
            options: u32,
            sam: u32,
            result: *mut Hkey,
        ) -> i32;
        fn RegEnumKeyExW(
            hkey: Hkey,
            index: u32,
            name: *mut u16,
            name_len: *mut u32,
            reserved: *mut u32,
            class: *mut u16,
            class_len: *mut u32,
            last_write: *mut c_void,
        ) -> i32;
        fn RegQueryValueExW(
            hkey: Hkey,
            value_name: *const u16,
            reserved: *mut u32,
            kind: *mut u32,
            data: *mut u8,
            data_len: *mut u32,
        ) -> i32;
        fn RegCloseKey(hkey: Hkey) -> i32;
    }

    fn wide(text: &str) -> Vec<u16> {
        text.encode_utf16().chain(std::iter::once(0)).collect()
    }

    fn open_key(root: Hkey, path: &str, view: u32) -> Option<Hkey> {
        let subkey = wide(path);
        let mut key: Hkey = std::ptr::null_mut();
        let status = unsafe { RegOpenKeyExW(root, subkey.as_ptr(), 0, KEY_READ | view, &mut key) };
        if status == 0 && !key.is_null() {
            Some(key)
        } else {
            None
        }
    }

    fn close_key(key: Hkey) {
        if !key.is_null() {
            unsafe {
                RegCloseKey(key);
            }
        }
    }

    fn subkeys(key: Hkey) -> Vec<String> {
        let mut out = Vec::new();
        let mut index = 0u32;
        loop {
            let mut name = [0u16; 512];
            let mut name_len = name.len() as u32;
            let status = unsafe {
                RegEnumKeyExW(
                    key,
                    index,
                    name.as_mut_ptr(),
                    &mut name_len,
                    std::ptr::null_mut(),
                    std::ptr::null_mut(),
                    std::ptr::null_mut(),
                    std::ptr::null_mut(),
                )
            };
            if status != 0 {
                break;
            }
            out.push(String::from_utf16_lossy(&name[..name_len as usize]));
            index += 1;
            if index > 4096 {
                break;
            }
        }
        out
    }

    fn query_string(key: Hkey, value_name: &str) -> String {
        let name = wide(value_name);
        let mut kind = 0u32;
        let mut size = 0u32;
        let status = unsafe {
            RegQueryValueExW(
                key,
                name.as_ptr(),
                std::ptr::null_mut(),
                &mut kind,
                std::ptr::null_mut(),
                &mut size,
            )
        };
        if status != 0 || size == 0 || size > 256 * 1024 {
            return String::new();
        }
        if kind != REG_SZ && kind != REG_EXPAND_SZ {
            return String::new();
        }
        let mut buffer = vec![0u8; size as usize];
        let status = unsafe {
            RegQueryValueExW(
                key,
                name.as_ptr(),
                std::ptr::null_mut(),
                &mut kind,
                buffer.as_mut_ptr(),
                &mut size,
            )
        };
        if status != 0 {
            return String::new();
        }
        buffer.truncate(size as usize);
        let units: Vec<u16> = buffer
            .as_chunks::<2>()
            .0
            .iter()
            .map(|pair| u16::from_le_bytes(*pair))
            .collect();
        let end = units.iter().position(|&unit| unit == 0).unwrap_or(units.len());
        String::from_utf16_lossy(&units[..end]).trim().to_string()
    }

    fn query_dword(key: Hkey, value_name: &str) -> Option<u32> {
        let name = wide(value_name);
        let mut kind = 0u32;
        let mut data: [u8; 4] = [0; 4];
        let mut size = data.len() as u32;
        let status = unsafe {
            RegQueryValueExW(
                key,
                name.as_ptr(),
                std::ptr::null_mut(),
                &mut kind,
                data.as_mut_ptr(),
                &mut size,
            )
        };
        if status == 0 && kind == REG_DWORD && size == 4 {
            Some(u32::from_le_bytes(data))
        } else {
            None
        }
    }

    fn read_entry(key: Hkey) -> RawEntry {
        let system_component = query_dword(key, "SystemComponent").unwrap_or(0) == 1
            || query_string(key, "SystemComponent") == "1";
        RawEntry {
            name: query_string(key, "DisplayName"),
            version: query_string(key, "DisplayVersion"),
            publisher: query_string(key, "Publisher"),
            install_location: query_string(key, "InstallLocation"),
            display_icon: query_string(key, "DisplayIcon"),
            uninstall_string: query_string(key, "UninstallString"),
            system_component,
            parent_key: !query_string(key, "ParentKeyName").is_empty(),
            release_type: query_string(key, "ReleaseType"),
        }
    }

    fn scan_root(root: Hkey, path: &str, view: u32, root_label: &str, out: &mut Vec<(String, RawEntry)>) {
        let Some(key) = open_key(root, path, view) else {
            return;
        };
        for sub in subkeys(key) {
            let Some(child) = open_key(key, &sub, view) else {
                continue;
            };
            let entry = read_entry(child);
            close_key(child);
            // Schluesselpfad fuer die Kennung: Ansicht/Architektur bleibt aussen vor.
            out.push((format!("{root_label}\\{sub}"), entry));
        }
        close_key(key);
    }

    pub fn scan() -> Vec<InstalledApp> {
        let mut raw: Vec<(String, RawEntry)> = Vec::new();
        let base = "SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Uninstall";
        scan_root(HKEY_LOCAL_MACHINE, base, KEY_WOW64_64KEY, "hklm64", &mut raw);
        // 32-Bit-Sicht liegt unter WOW6432Node; zusaetzlich mit 32-Bit-Zugriff
        // lesen, falls der Zweig gespiegelt ist.
        scan_root(
            HKEY_LOCAL_MACHINE,
            "SOFTWARE\\WOW6432Node\\Microsoft\\Windows\\CurrentVersion\\Uninstall",
            KEY_WOW64_64KEY,
            "hklm32",
            &mut raw,
        );
        scan_root(HKEY_CURRENT_USER, base, KEY_WOW64_64KEY, "hkcu", &mut raw);
        build_list(raw)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn display_icon_wird_zu_exe_pfad() {
        let exe = std::env::current_exe().unwrap();
        let text = exe.to_string_lossy().to_string();
        assert_eq!(exe_from_display_icon(&format!("\"{text}\",0")), Some(exe.clone()));
        assert_eq!(exe_from_display_icon(&text), Some(exe));
        assert_eq!(exe_from_display_icon("C:\\Pfad\\icon.ico"), None);
        assert_eq!(exe_from_display_icon("C:\\gibt\\es\\nicht.exe"), None);
    }

    #[test]
    fn umgebungsvariablen_werden_ersetzt() {
        assert_eq!(expand_env("kein_prozent"), "kein_prozent");
        assert_eq!(expand_env("%GIBT_ES_SICHER_NICHT%\\app"), "%GIBT_ES_SICHER_NICHT%\\app");
        std::env::set_var("PC_TEST_INSTALLED_VAR", "C:\\Test");
        assert_eq!(expand_env("%PC_TEST_INSTALLED_VAR%\\App"), "C:\\Test\\App");
    }

    #[test]
    fn kennung_ist_stabil_und_normalisiert() {
        assert_eq!(app_id("HKLM\\Foo"), app_id("hklm\\foo"));
        assert_ne!(app_id("HKLM\\Foo"), app_id("HKLM\\Bar"));
    }

    #[test]
    fn updates_und_systemkomponenten_werden_verworfen() {
        let mut entry = RawEntry {
            name: "Test App".to_string(),
            uninstall_string: "MsiExec.exe /X{1}".to_string(),
            ..Default::default()
        };
        assert!(keep_entry(&entry));
        entry.system_component = true;
        assert!(!keep_entry(&entry));
        entry.system_component = false;
        entry.release_type = "Security Update".to_string();
        assert!(!keep_entry(&entry));
        entry.release_type.clear();
        entry.name = "KB5031234".to_string();
        assert!(!keep_entry(&entry));
        entry.name = String::new();
        assert!(!keep_entry(&entry));
    }

    #[test]
    fn liste_entdoppelt_namen_bevorzugt_startbar() {
        let raw = vec![
            (
                "hklm64\\A".to_string(),
                RawEntry {
                    name: "Doppelt".to_string(),
                    uninstall_string: "x".to_string(),
                    ..Default::default()
                },
            ),
            (
                "hkcu\\B".to_string(),
                RawEntry {
                    name: "doppelt".to_string(),
                    uninstall_string: "x".to_string(),
                    ..Default::default()
                },
            ),
        ];
        let list = build_list(raw);
        assert_eq!(list.len(), 1);
        assert_eq!(list[0].name, "Doppelt");
        assert!(!list[0].launchable);
    }

    #[test]
    fn unbekannte_kennung_ist_nicht_gefunden() {
        assert_eq!(launch(""), Err(LaunchError::NotFound));
        assert_eq!(launch("app-gibtesnicht"), Err(LaunchError::NotFound));
    }
}
