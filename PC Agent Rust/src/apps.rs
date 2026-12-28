//! Lokaler PC-Scanner fuer die Web-UI: laufende Apps und Autostart.
//!
//! Nur lesend, ohne Hilfsprogramme wie `tasklist` oder PowerShell. Laufende
//! Apps kommen aus einem Toolhelp-Snapshot (Name, PID, RAM, Fenstertitel) und
//! werden auf die eigene Windows-Sitzung gefiltert und nach Risiko eingestuft
//! (empfohlen / mittel / riskant). Autostart kommt aus den Registry-Run-Schluesseln (HKCU/HKLM,
//! 32-Bit) und den Startup-Ordnern; der Aktiv/Deaktiviert-Stand aus
//! `Explorer\StartupApproved`.

use serde::Serialize;
use std::collections::{HashMap, HashSet};
use std::path::PathBuf;

/// Windows-Systemprozesse, die in der App-Liste nur Rauschen waeren.
const SYSTEM_PROCESSES: &[&str] = &[
    "Idle",
    "System",
    "Registry",
    "Memory Compression",
    "smss",
    "csrss",
    "wininit",
    "services",
    "lsass",
    "winlogon",
    "fontdrvhost",
    "dwm",
    "svchost",
    "spoolsv",
    "sihost",
    "taskhostw",
    "ctfmon",
    "conhost",
    "dllhost",
    "RuntimeBroker",
    "Widgets",
    "SearchHost",
    "StartMenuExperienceHost",
    "ShellExperienceHost",
    "TextInputHost",
    "ApplicationFrameHost",
    "LockApp",
    "SecurityHealthService",
    "SecurityHealthSystray",
    "MsMpEng",
    "NisSrv",
    "backgroundTaskHost",
    "WmiPrvSE",
    "explorer",
    "SystemSettings",
    "UserOOBEBroker",
    "ShellHost",
    "sppsvc",
    "unsecapp",
    "WUDFHost",
    "audiodg",
    "Taskmgr",
    "SecurityHealthHost",
    "SgrmBroker",
    "VSSVC",
    "TrustedInstaller",
    "smartscreen",
    "SearchIndexer",
    "SearchProtocolHost",
    "SearchFilterHost",
];

/// Muster fuer typische Hintergrund-Apps, die man beim Spielen schliessen kann.
const RECOMMENDED_PATTERNS: &[&str] = &[
    "discord", "spotify", "chrome", "firefox", "msedge", "opera", "brave",
    "vivaldi", "chromium", "telegram", "whatsapp", "slack", "teams", "skype",
    "zoom", "signal", "viber", "messenger", "thunderbird", "outlook", "itunes",
    "amazon music", "tidal", "deezer", "vlc", "foobar", "dropbox", "onedrive",
    "googledrive", "icloud", "nextcloud", "syncthing", "winword", "excel",
    "powerpnt", "onenote", "acrobat", "bitwarden",
];

/// Muster fuer System-, Sicherheits-, Anti-Cheat- und Geraete-/Audio-Software.
const RISKY_PATTERNS: &[&str] = &[
    "defender", "security", "msmpeng", "nissrv", "avast", "avg", "eset",
    "norton", "kaspersky", "malwarebytes", "bitdefender", "mcafee", "sophos",
    "crowdstrike", "sentinel", "easyanticheat", "battleye", "beclient",
    "vanguard", "vgc", "riotclientservices", "faceit", "esea", "anticheat",
    "realtek", "rtkaudio", "nahimic", "audiodg", "synapse", "razer", "lghub",
    "logitech", "steelseries", "corsair", "icue", "mchose", "armoury",
    "msi afterburner", "msiafterburner", "rivatuner", "rtss", "nvidia",
    "nvcontainer", "nvdisplay", "radeon", "igfx", "killer", "dragoncenter",
    "aura", "gigabyte", "aorus", "fancontrol", "openrgb", "signalrgb",
    "wallpaper", "wallpaper32", "wallpaper64", "voicemod", "touchpad",
    "trackpad", "antivirus", "audio",
];

/// Detail eines einzelnen Prozesses einer App (fuer den Aufklapp-Pfeil).
#[derive(Clone, Debug, Serialize, PartialEq)]
pub struct ProcessDetail {
    pub pid: u32,
    pub ram_mb: u64,
    pub title: String,
    pub exe: String,
}

/// Eine laufende App (alle Prozesse gleichen Namens zusammengefasst).
#[derive(Clone, Debug, Serialize, PartialEq)]
pub struct RunningApp {
    pub name: String,
    pub pids: Vec<u32>,
    pub ram_mb: u64,
    pub titles: Vec<String>,
    /// `recommended`, `medium` oder `risky`.
    pub risk: String,
    /// Kurze Begruendung der Einstufung fuer die Anzeige.
    pub reason: String,
    pub processes: Vec<ProcessDetail>,
}

/// Ein Autostart-Eintrag (Registry Run/RunOnce oder Startup-Ordner).
#[derive(Clone, Debug, Serialize, PartialEq)]
pub struct AutostartEntry {
    pub name: String,
    pub command: String,
    pub location: String,
    pub enabled: bool,
    /// Prozessname (EXE) aus dem Startbefehl, falls erkennbar – so kann der
    /// Eintrag direkt in die Kill-Liste der Spiel-Optimierung uebernommen werden.
    pub process: String,
}

fn is_system_process(name: &str) -> bool {
    SYSTEM_PROCESSES
        .iter()
        .any(|blocked| blocked.eq_ignore_ascii_case(name))
}

/// Risiko-Rang fuer Sortierung: empfohlen -> mittel -> riskant.
pub fn risk_rank(risk: &str) -> u8 {
    match risk {
        "recommended" => 0,
        "medium" => 1,
        _ => 2,
    }
}

fn matches_any(lower: &str, patterns: &[&str]) -> bool {
    patterns.iter().any(|pattern| lower.contains(pattern))
}

/// Risiko-Einstufung mit kurzer Begruendung. Reine Funktion, damit die
/// Heuristik testbar bleibt.
pub fn classify_app(name: &str, is_game: bool) -> (&'static str, &'static str) {
    if is_game {
        return ("risky", "Laufendes Spiel – nicht schließen.");
    }
    if is_system_process(name) {
        return ("risky", "Windows-Systemprozess – nicht schließen.");
    }
    let lower = name.to_ascii_lowercase();
    if lower.contains("webview") {
        return (
            "medium",
            "WebView-Runtime – wird evtl. von anderen Apps benötigt.",
        );
    }
    if matches_any(&lower, RISKY_PATTERNS) {
        return (
            "risky",
            "Sicherheits-, Anti-Cheat- oder Geräte-Software – besser nicht schließen.",
        );
    }
    if matches_any(&lower, RECOMMENDED_PATTERNS) {
        return (
            "recommended",
            "Typische Hintergrund-App (Chat, Browser, Media, Office) – sicher schließen.",
        );
    }
    ("medium", "Tool, Launcher oder unbekannte App – prüfen, ob sie zum Spielen nötig ist.")
}

fn display_process_name(exe_name: &str) -> String {
    if exe_name.len() > 4 && exe_name[exe_name.len() - 4..].eq_ignore_ascii_case(".exe") {
        exe_name[..exe_name.len() - 4].to_string()
    } else {
        exe_name.to_string()
    }
}

/// Laufende Apps der eigenen Windows-Sitzung, gruppiert nach Prozessname.
pub fn running_apps(game_processes: &HashSet<String>) -> Vec<RunningApp> {
    #[cfg(windows)]
    {
        win::running_apps(game_processes)
    }
    #[cfg(not(windows))]
    {
        Vec::new()
    }
}

/// Autostart-Eintraege (Registry + Startup-Ordner), alphabetisch sortiert.
pub fn autostart_entries() -> Vec<AutostartEntry> {
    #[cfg(windows)]
    {
        win::autostart_entries()
    }
    #[cfg(not(windows))]
    {
        Vec::new()
    }
}

/// `StartupApproved`-Binaerwert: erstes Byte 0x02 oder 0x06 bedeutet aktiv.
fn approved_active(data: &[u8]) -> bool {
    matches!(data.first(), Some(0x02) | Some(0x06))
}

/// EXE-Dateiname aus einem Registry-Startbefehl lesen (`"C:\...\App.exe" --x`).
fn exe_from_command(command: &str) -> String {
    let trimmed = command.trim();
    let token = if let Some(rest) = trimmed.strip_prefix('"') {
        rest.split('"').next().unwrap_or("")
    } else {
        trimmed.split_whitespace().next().unwrap_or("")
    };
    let file = token.rsplit(['\\', '/']).next().unwrap_or(token);
    if file.to_ascii_lowercase().ends_with(".exe") {
        file.to_string()
    } else {
        String::new()
    }
}

#[cfg(windows)]
mod win {
    use super::*;
    use std::ffi::c_void;

    type Handle = *mut c_void;
    type Hkey = *mut c_void;

    const KEY_READ: u32 = 0x20019;
    const REG_SZ: u32 = 1;
    const REG_EXPAND_SZ: u32 = 2;
    const HKEY_CURRENT_USER: Hkey = 0x8000_0001usize as Hkey;
    const HKEY_LOCAL_MACHINE: Hkey = 0x8000_0002usize as Hkey;

    const PROCESS_QUERY_INFORMATION: u32 = 0x0400;
    const PROCESS_VM_READ: u32 = 0x0010;
    const PROCESS_QUERY_LIMITED_INFORMATION: u32 = 0x1000;

    #[repr(C)]
    struct ProcessMemoryCountersEx {
        cb: u32,
        page_fault_count: u32,
        peak_working_set_size: usize,
        working_set_size: usize,
        quota_peak_paged_pool_usage: usize,
        quota_paged_pool_usage: usize,
        quota_peak_non_paged_pool_usage: usize,
        quota_non_paged_pool_usage: usize,
        pagefile_usage: usize,
        peak_pagefile_usage: usize,
        private_usage: usize,
    }

    #[link(name = "kernel32")]
    extern "system" {
        fn OpenProcess(desired_access: u32, inherit_handle: i32, process_id: u32) -> Handle;
        fn CloseHandle(handle: Handle) -> i32;
        fn ProcessIdToSessionId(process_id: u32, session_id: *mut u32) -> i32;
        fn QueryFullProcessImageNameW(
            process: Handle,
            flags: u32,
            exe_name: *mut u16,
            size: *mut u32,
        ) -> i32;
        fn EnumWindows(callback: Option<unsafe extern "system" fn(isize, isize) -> i32>, lparam: isize) -> i32;
        fn IsWindowVisible(hwnd: isize) -> i32;
        fn GetWindowTextLengthW(hwnd: isize) -> i32;
        fn GetWindowTextW(hwnd: isize, text: *mut u16, max_count: i32) -> i32;
        fn GetWindowThreadProcessId(hwnd: isize, process_id: *mut u32) -> u32;
    }

    #[link(name = "psapi")]
    extern "system" {
        fn GetProcessMemoryInfo(
            process: Handle,
            counters: *mut ProcessMemoryCountersEx,
            cb: u32,
        ) -> i32;
    }

    #[link(name = "advapi32")]
    extern "system" {
        fn RegOpenKeyExW(
            hkey: Hkey,
            subkey: *const u16,
            options: u32,
            sam: u32,
            result: *mut Hkey,
        ) -> i32;
        fn RegEnumValueW(
            hkey: Hkey,
            index: u32,
            value_name: *mut u16,
            value_name_len: *mut u32,
            reserved: *mut u32,
            kind: *mut u32,
            data: *mut u8,
            data_len: *mut u32,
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

    fn open_key(root: Hkey, path: &str) -> Option<Hkey> {
        let subkey = wide(path);
        let mut key: Hkey = std::ptr::null_mut();
        let status = unsafe { RegOpenKeyExW(root, subkey.as_ptr(), 0, KEY_READ, &mut key) };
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

    fn query_bytes(key: Hkey, value_name: &str) -> Option<Vec<u8>> {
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
        if status != 0 || size == 0 || size > 1024 * 1024 {
            return None;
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
            return None;
        }
        buffer.truncate(size as usize);
        Some(buffer)
    }
    fn enum_values(key: Hkey) -> Vec<(String, Vec<u8>, u32)> {
        let mut out = Vec::new();
        let mut index = 0u32;
        // Ein Puffer fuer alle Werte; kopiert wird nur die tatsaechliche Groesse.
        let mut buffer = vec![0u8; 32 * 1024];
        loop {
            let mut name_buffer = [0u16; 512];
            let mut name_len = name_buffer.len() as u32;
            let mut data_len = buffer.len() as u32;
            let mut kind = 0u32;
            let status = unsafe {
                RegEnumValueW(
                    key,
                    index,
                    name_buffer.as_mut_ptr(),
                    &mut name_len,
                    std::ptr::null_mut(),
                    &mut kind,
                    buffer.as_mut_ptr(),
                    &mut data_len,
                )
            };
            if status != 0 {
                break;
            }
            let end = name_buffer
                .iter()
                .position(|&ch| ch == 0)
                .unwrap_or((name_len as usize).min(name_buffer.len()));
            let name = String::from_utf16_lossy(&name_buffer[..end]);
            let used = (data_len as usize).min(buffer.len());
            if !name.is_empty() {
                out.push((name, buffer[..used].to_vec(), kind));
            }
            index += 1;
            if index > 4096 {
                break;
            }
        }
        out
    }

    fn reg_string(data: &[u8]) -> String {
        let units: Vec<u16> = data
            .as_chunks::<2>()
            .0
            .iter()
            .map(|pair| u16::from_le_bytes(*pair))
            .collect();
        let end = units.iter().position(|&unit| unit == 0).unwrap_or(units.len());
        String::from_utf16_lossy(&units[..end]).trim().to_string()
    }

    fn process_memory_mb(pid: u32) -> u64 {
        let handle = unsafe {
            OpenProcess(PROCESS_QUERY_INFORMATION | PROCESS_VM_READ, 0, pid)
        };
        if handle.is_null() {
            return 0;
        }
        let mut counters: ProcessMemoryCountersEx = unsafe { std::mem::zeroed() };
        counters.cb = std::mem::size_of::<ProcessMemoryCountersEx>() as u32;
        let ok = unsafe { GetProcessMemoryInfo(handle, &mut counters, counters.cb) } != 0;
        unsafe {
            CloseHandle(handle);
        }
        if ok {
            (counters.working_set_size as u64) / (1024 * 1024)
        } else {
            0
        }
    }

    fn session_of(pid: u32) -> Option<u32> {
        let mut session = 0u32;
        if unsafe { ProcessIdToSessionId(pid, &mut session) } != 0 {
            Some(session)
        } else {
            None
        }
    }

    fn process_path(pid: u32) -> String {
        let handle = unsafe { OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, 0, pid) };
        if handle.is_null() {
            return String::new();
        }
        let mut buffer = vec![0u16; 1024];
        let mut size = buffer.len() as u32;
        let ok = unsafe {
            QueryFullProcessImageNameW(handle, 0, buffer.as_mut_ptr(), &mut size)
        } != 0;
        unsafe {
            CloseHandle(handle);
        }
        if ok && size > 0 {
            String::from_utf16_lossy(&buffer[..size as usize])
        } else {
            String::new()
        }
    }

    unsafe extern "system" fn enum_window_callback(hwnd: isize, lparam: isize) -> i32 {
        if lparam == 0 || IsWindowVisible(hwnd) == 0 {
            return 1;
        }
        let length = GetWindowTextLengthW(hwnd);
        if length <= 0 {
            return 1;
        }
        let mut buffer = vec![0u16; (length + 1) as usize];
        let copied = GetWindowTextW(hwnd, buffer.as_mut_ptr(), buffer.len() as i32);
        if copied <= 0 {
            return 1;
        }
        let mut pid = 0u32;
        GetWindowThreadProcessId(hwnd, &mut pid);
        if pid == 0 {
            return 1;
        }
        let title = String::from_utf16_lossy(&buffer[..copied as usize])
            .trim()
            .to_string();
        if title.is_empty() {
            return 1;
        }
        let titles = &mut *(lparam as *mut HashMap<u32, Vec<String>>);
        let list = titles.entry(pid).or_default();
        if !list.contains(&title) && list.len() < 4 {
            list.push(title);
        }
        1
    }

    fn window_titles() -> HashMap<u32, Vec<String>> {
        let mut titles: HashMap<u32, Vec<String>> = HashMap::new();
        unsafe {
            EnumWindows(
                Some(enum_window_callback),
                &mut titles as *mut HashMap<u32, Vec<String>> as isize,
            );
        }
        titles
    }

    pub fn running_apps(game_processes: &HashSet<String>) -> Vec<RunningApp> {
        let own_pid = std::process::id();
        let own_session = session_of(own_pid);
        let titles_by_pid = window_titles();
        let mut groups: HashMap<String, RunningApp> = HashMap::new();
        for (exe_name, pid) in crate::optimize::task_list() {
            if pid == own_pid {
                continue;
            }
            if let Some(session) = own_session {
                if session_of(pid) != Some(session) {
                    continue;
                }
            }
            let display = display_process_name(&exe_name);
            if display.is_empty() {
                continue;
            }
            let key = display.to_ascii_lowercase();
            let ram_mb = process_memory_mb(pid);
            let titles = titles_by_pid.get(&pid).cloned().unwrap_or_default();
            let exe = process_path(pid);
            let entry = groups.entry(key).or_insert_with(|| RunningApp {
                name: display.clone(),
                pids: Vec::new(),
                ram_mb: 0,
                titles: Vec::new(),
                risk: String::new(),
                reason: String::new(),
                processes: Vec::new(),
            });
            entry.pids.push(pid);
            entry.ram_mb += ram_mb;
            for title in &titles {
                if entry.titles.len() < 4 && !entry.titles.contains(title) {
                    entry.titles.push(title.clone());
                }
            }
            entry.processes.push(ProcessDetail {
                pid,
                ram_mb,
                title: titles.join(" | "),
                exe,
            });
        }
        let mut out: Vec<RunningApp> = groups.into_values().collect();
        for app in &mut out {
            app.pids.sort_unstable();
            app.pids.dedup();
            app.processes.sort_by(|a, b| {
                b.ram_mb.cmp(&a.ram_mb).then_with(|| a.pid.cmp(&b.pid))
            });
            let exe_name = format!("{}.exe", app.name.to_ascii_lowercase());
            let is_game = game_processes.contains(&exe_name)
                || app.processes.iter().any(|process| {
                    let file = process.exe.rsplit(['\\', '/']).next().unwrap_or("");
                    game_processes.contains(&file.to_ascii_lowercase())
                });
            let (risk, reason) = classify_app(&app.name, is_game);
            app.risk = risk.to_string();
            app.reason = reason.to_string();
        }
        out.sort_by(|a, b| {
            risk_rank(&a.risk)
                .cmp(&risk_rank(&b.risk))
                .then_with(|| a.name.to_ascii_lowercase().cmp(&b.name.to_ascii_lowercase()))
        });
        out
    }

    fn entry_enabled(approved_key: Option<Hkey>, name: &str) -> bool {
        let Some(key) = approved_key else {
            return true;
        };
        match query_bytes(key, name) {
            Some(data) => approved_active(&data),
            None => true,
        }
    }

    fn read_run_key(
        root: Hkey,
        path: &str,
        location: &str,
        approved_root: Option<Hkey>,
        approved_path: Option<&str>,
        out: &mut Vec<AutostartEntry>,
    ) {
        let Some(run_key) = open_key(root, path) else {
            return;
        };
        let approved_key = match (approved_root, approved_path) {
            (Some(approved_root), Some(approved_path)) => open_key(approved_root, approved_path),
            _ => None,
        };
        for (name, data, kind) in enum_values(run_key) {
            if kind != REG_SZ && kind != REG_EXPAND_SZ {
                continue;
            }
            let command = reg_string(&data);
            if command.is_empty() {
                continue;
            }
            out.push(AutostartEntry {
                enabled: entry_enabled(approved_key, &name),
                process: exe_from_command(&command),
                name,
                command,
                location: location.to_string(),
            });
        }
        close_key(run_key);
        if let Some(key) = approved_key {
            close_key(key);
        }
    }

    fn read_startup_folder(
        folder: PathBuf,
        location: &str,
        approved_root: Hkey,
        approved_path: &str,
        out: &mut Vec<AutostartEntry>,
    ) {
        let Ok(entries) = std::fs::read_dir(&folder) else {
            return;
        };
        let approved_key = open_key(approved_root, approved_path);
        for entry in entries.flatten() {
            let path = entry.path();
            if !path.is_file() {
                continue;
            }
            let file_name = entry.file_name().to_string_lossy().to_string();
            if file_name.eq_ignore_ascii_case("desktop.ini") {
                continue;
            }
            let stem = path
                .file_stem()
                .map(|value| value.to_string_lossy().to_string())
                .unwrap_or_else(|| file_name.clone());
            let approved = approved_key.and_then(|key| {
                query_bytes(key, &file_name).or_else(|| query_bytes(key, &stem))
            });
            let enabled = approved.as_deref().map(approved_active).unwrap_or(true);
            out.push(AutostartEntry {
                name: stem,
                command: path.to_string_lossy().to_string(),
                location: location.to_string(),
                enabled,
                process: String::new(),
            });
        }
        if let Some(key) = approved_key {
            close_key(key);
        }
    }

    pub fn autostart_entries() -> Vec<AutostartEntry> {
        let mut out = Vec::new();
        let approved_run = r"Software\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved\Run";
        let approved_run32 = r"Software\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved\Run32";
        let approved_folder =
            r"Software\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved\StartupFolder";

        read_run_key(
            HKEY_CURRENT_USER,
            r"Software\Microsoft\Windows\CurrentVersion\Run",
            "Benutzer (HKCU Run)",
            Some(HKEY_CURRENT_USER),
            Some(approved_run),
            &mut out,
        );
        read_run_key(
            HKEY_CURRENT_USER,
            r"Software\Microsoft\Windows\CurrentVersion\RunOnce",
            "Benutzer (HKCU RunOnce)",
            None,
            None,
            &mut out,
        );
        read_run_key(
            HKEY_LOCAL_MACHINE,
            r"Software\Microsoft\Windows\CurrentVersion\Run",
            "System (HKLM Run)",
            Some(HKEY_LOCAL_MACHINE),
            Some(approved_run),
            &mut out,
        );
        read_run_key(
            HKEY_LOCAL_MACHINE,
            r"Software\Microsoft\Windows\CurrentVersion\RunOnce",
            "System (HKLM RunOnce)",
            None,
            None,
            &mut out,
        );
        read_run_key(
            HKEY_LOCAL_MACHINE,
            r"Software\WOW6432Node\Microsoft\Windows\CurrentVersion\Run",
            "System 32-Bit (HKLM Run)",
            Some(HKEY_LOCAL_MACHINE),
            Some(approved_run32),
            &mut out,
        );

        if let Ok(appdata) = std::env::var("APPDATA") {
            read_startup_folder(
                PathBuf::from(appdata)
                    .join(r"Microsoft\Windows\Start Menu\Programs\Startup"),
                "Benutzer-Startup-Ordner",
                HKEY_CURRENT_USER,
                approved_folder,
                &mut out,
            );
        }
        if let Ok(program_data) = std::env::var("ProgramData") {
            read_startup_folder(
                PathBuf::from(program_data)
                    .join(r"Microsoft\Windows\Start Menu\Programs\Startup"),
                "Alle Benutzer (Startup-Ordner)",
                HKEY_LOCAL_MACHINE,
                approved_folder,
                &mut out,
            );
        }

        out.sort_by(|a, b| {
            a.name
                .to_ascii_lowercase()
                .cmp(&b.name.to_ascii_lowercase())
                .then_with(|| a.location.cmp(&b.location))
        });
        out
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn startup_approved_binary_wird_gedeutet() {
        assert!(approved_active(&[0x02, 0, 0, 0]));
        assert!(approved_active(&[0x06, 0, 0, 0]));
        assert!(!approved_active(&[0x03, 0, 0, 0]));
        assert!(!approved_active(&[]));
    }

    #[test]
    fn prozessnamen_werden_ohne_exe_angezeigt() {
        assert_eq!(display_process_name("Discord.exe"), "Discord");
        assert_eq!(display_process_name("steamwebhelper.EXE"), "steamwebhelper");
        assert_eq!(display_process_name("ohne"), "ohne");
        assert!(is_system_process("svchost"));
        assert!(!is_system_process("Discord"));
    }

    #[test]
    fn exe_aus_startbefehl_wird_erkannt() {
        assert_eq!(exe_from_command(r#""C:\Apps\Discord.exe" --start-minimized"#), "Discord.exe");
        assert_eq!(exe_from_command(r"C:\Apps\Steam.exe -silent"), "Steam.exe");
        assert_eq!(exe_from_command("rundll32.exe shell32.dll,Test"), "rundll32.exe");
        assert_eq!(exe_from_command("C:\\Apps\\Start.bat"), "");
        assert_eq!(exe_from_command(""), "");
    }

    #[test]
    fn risiko_einstufung_ordnet_bekannte_apps_ein() {
        assert_eq!(classify_app("Discord", false).0, "recommended");
        assert_eq!(classify_app("chrome", false).0, "recommended");
        assert_eq!(classify_app("svchost", false).0, "risky");
        assert_eq!(classify_app("MsMpEng", false).0, "risky");
        assert_eq!(classify_app("EasyAntiCheat", false).0, "risky");
        assert_eq!(classify_app("msedgewebview2", false).0, "medium");
        assert_eq!(classify_app("irgendeinTool", false).0, "medium");
        assert_eq!(classify_app("Spiel", true).0, "risky");
        assert!(risk_rank("recommended") < risk_rank("medium"));
        assert!(risk_rank("medium") < risk_rank("risky"));
    }

    #[cfg(windows)]
    #[test]
    fn app_scan_liefert_brauchbare_listen() {
        let running = running_apps(&HashSet::new());
        assert!(!running.is_empty(), "laufende Apps duerfen nicht leer sein");
        let mut last_rank = 0u8;
        for app in &running {
            assert!(!app.name.is_empty());
            assert!(!app.pids.is_empty());
            assert!(app.titles.len() <= 4);
            assert!(matches!(app.risk.as_str(), "recommended" | "medium" | "risky"));
            assert!(!app.reason.is_empty());
            assert_eq!(app.processes.len(), app.pids.len());
            assert!(app.processes.iter().all(|process| process.pid > 0));
            let rank = risk_rank(&app.risk);
            assert!(rank >= last_rank, "Sortierung: empfohlen -> mittel -> riskant");
            last_rank = rank;
        }
        // Der Autostart-Scan darf nicht panicken; Eintraege sind optional.
        let autostart = autostart_entries();
        for entry in &autostart {
            assert!(!entry.name.is_empty());
            assert!(!entry.command.is_empty());
            assert!(!entry.location.is_empty());
            assert!(entry.process.is_empty() || entry.process.to_ascii_lowercase().ends_with(".exe"));
        }
    }
}
