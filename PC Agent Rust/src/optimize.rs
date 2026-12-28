//! Windows-Helfer fuer die Spiel-Optimierung.
//!
//! Vorher eigenstandiger Code im Plugin-Programm `src/bin/game-optimizer.rs`.
//! Jetzt eine Bibliothek, damit sie das JavaScript-Plugin `game-optimizer`
//! (siehe `jsplugins.rs`) und das alte EXE-Plugin gleichermassen nutzen koennen.
//!
//! Bewusst ohne zusaetzliche Crate: ein paar Aufrufe aus kernel32, psapi,
//! ntdll und shell32 reichen fuer Working-Set-Trimming und Standby-Bereinigung.
//!
//! Memory-Clean-Operationen basieren auf Mem Reduct (Henry++, GPL-3.0):
//! - Working Set trimmen (EmptyWorkingSet)
//! - System-File-Cache leeren (SystemFileCacheInformationEx)
//! - Modified Page List flushen (MemoryFlushModifiedList)
//! - Standby List leeren (MemoryPurgeStandbyList) - braucht Admin
//! - Standby Priority-0 List leeren (MemoryPurgeLowPriorityStandbyList) - braucht Admin
//! - Registry Cache leeren (SystemRegistryReconciliationInformation) - Win 8.1+
//! - Memory Combine (SystemCombinePhysicalMemoryInformation) - Win 10+
//! - Volume Cache flushen

use std::path::Path;

/// Aktiver Energieplan als Name (`high`/`balanced`/`saver`/`anderer`).
///
/// Nutzt den gemeinsamen, kurz gecachten `powercfg`-Abruf aus `commands.rs`,
/// damit nicht jeder Aufruf einen eigenen Prozess startet.
pub fn active_plan_name() -> Option<String> {
    let plan = crate::commands::detect_active_plan_cached();
    if plan == "unbekannt" {
        None
    } else {
        Some(plan)
    }
}

/// Laufende Prozesse als (Name, PID) ueber die native Toolhelp-API.
///
/// Bewusst ohne `tasklist.exe`: Der externe Befehl kann auf belasteten
/// Systemen (z. B. waehrend eines laufenden Spiels) minutenlang haengen und
/// blockiert dann `/games`, die Routinen-Pruefung und das RAM-Bereinigen.
#[cfg(windows)]
pub fn task_list() -> Vec<(String, u32)> {
    let snapshot = unsafe { win::CreateToolhelp32Snapshot(win::TH32CS_SNAPPROCESS, 0) };
    if snapshot.is_null() || snapshot as isize == -1 {
        return Vec::new();
    }
    let mut out = Vec::new();
    let mut entry: win::ProcessEntry32W = unsafe { std::mem::zeroed() };
    entry.dw_size = std::mem::size_of::<win::ProcessEntry32W>() as u32;
    let mut ok = unsafe { win::Process32FirstW(snapshot, &mut entry) };
    while ok != 0 {
        let len = entry
            .sz_exe_file
            .iter()
            .position(|&ch| ch == 0)
            .unwrap_or(entry.sz_exe_file.len());
        let name = String::from_utf16_lossy(&entry.sz_exe_file[..len]);
        if !name.is_empty() {
            out.push((name, entry.th32_process_id));
        }
        ok = unsafe { win::Process32NextW(snapshot, &mut entry) };
    }
    unsafe {
        win::CloseHandle(snapshot);
    }
    out
}

#[cfg(not(windows))]
pub fn task_list() -> Vec<(String, u32)> {
    Vec::new()
}

/// Findet den Prozess zu einer EXE (ueber den Dateinamen).
pub fn find_process(exe: &str) -> Option<(String, u32)> {
    let wanted = Path::new(exe).file_name()?.to_string_lossy().to_lowercase();
    task_list()
        .into_iter()
        .find(|(name, _)| name.to_lowercase() == wanted)
}

/// Vergleichbarer Prozessname: getrimmt, kleingeschrieben, ohne `.exe`.
fn normalize_stem(name: &str) -> String {
    let lower = name.trim().to_lowercase();
    lower
        .strip_suffix(".exe")
        .unwrap_or(lower.as_str())
        .to_string()
}

/// Beendet alle Prozesse mit diesem Namen nativ ueber `TerminateProcess`.
/// Der Name darf mit oder ohne `.exe` angegeben werden.
#[cfg(windows)]
pub fn kill_by_name(name: &str) -> bool {
    let wanted = name.trim();
    if wanted.is_empty() {
        return false;
    }
    let wanted_stem = normalize_stem(wanted);
    let mut killed = false;
    for (process, pid) in task_list() {
        if pid <= 4 {
            continue;
        }
        let stem = normalize_stem(&process);
        if stem != wanted_stem {
            continue;
        }
        let handle = unsafe { win::OpenProcess(win::PROCESS_TERMINATE, 0, pid) };
        if handle.is_null() {
            continue;
        }
        let ok = unsafe { win::TerminateProcess(handle, 1) } != 0;
        unsafe {
            win::CloseHandle(handle);
        }
        if ok {
            killed = true;
        }
    }
    killed
}

#[cfg(not(windows))]
pub fn kill_by_name(_name: &str) -> bool {
    false
}

/// Blockliste: kritische Systemprozesse dürfen niemals über die Kill-Liste
/// beendet werden (Fußschuss-Schutz).
const KILL_BLOCKLIST: &[&str] = &[
    "explorer.exe",
    "winlogon.exe",
    "csrss.exe",
    "smss.exe",
    "wininit.exe",
    "services.exe",
    "lsass.exe",
];

/// Prueft, ob ein Name (mit oder ohne `.exe`, Schreibweise egal) auf der
/// Blockliste steht.
fn is_kill_blocked(name: &str) -> bool {
    let stem = normalize_stem(name);
    KILL_BLOCKLIST
        .iter()
        .any(|blocked| normalize_stem(blocked) == stem)
}

/// Beendet Prozesse; das Spiel selbst bleibt verschont.
pub fn kill_list(entries: &[String], keep_exe: Option<&str>) -> Vec<String> {
    let keep = keep_exe
        .and_then(|exe| Path::new(exe).file_name())
        .map(|name| normalize_stem(&name.to_string_lossy()));
    let mut killed = Vec::new();
    for entry in entries {
        let name = entry.trim();
        if name.is_empty() {
            continue;
        }
        let stem = normalize_stem(name);
        if is_kill_blocked(name) {
            continue;
        }
        if keep.as_deref() == Some(stem.as_str()) {
            continue;
        }
        if kill_by_name(name) {
            killed.push(name.to_string());
        }
    }
    killed
}

#[cfg(windows)]
mod win {
    use std::ffi::c_void;

    pub type Handle = *mut c_void;

    #[repr(C)]
    pub struct ProcessEntry32W {
        pub dw_size: u32,
        pub cnt_usage: u32,
        pub th32_process_id: u32,
        pub th32_default_heap_id: usize,
        pub th32_module_id: u32,
        pub cnt_threads: u32,
        pub th32_parent_process_id: u32,
        pub pc_pri_class_base: i32,
        pub dw_flags: u32,
        pub sz_exe_file: [u16; 260],
    }

    pub const TH32CS_SNAPPROCESS: u32 = 0x0000_0002;
    pub const PROCESS_TERMINATE: u32 = 0x0001;

    #[link(name = "kernel32")]
    extern "system" {
        pub fn OpenProcess(desired_access: u32, inherit_handle: i32, process_id: u32) -> Handle;
        pub fn CloseHandle(handle: Handle) -> i32;
        pub fn SetPriorityClass(process: Handle, priority_class: u32) -> i32;
        pub fn TerminateProcess(process: Handle, exit_code: u32) -> i32;
        pub fn CreateToolhelp32Snapshot(flags: u32, process_id: u32) -> Handle;
        pub fn Process32FirstW(snapshot: Handle, entry: *mut ProcessEntry32W) -> i32;
        pub fn Process32NextW(snapshot: Handle, entry: *mut ProcessEntry32W) -> i32;
    }

    #[link(name = "psapi")]
    extern "system" {
        pub fn EmptyWorkingSet(process: Handle) -> i32;
    }

    #[link(name = "ntdll")]
    extern "system" {
        pub fn NtSetSystemInformation(info_class: u32, info: *mut c_void, length: u32) -> i32;
    }

    #[link(name = "shell32")]
    extern "system" {
        pub fn IsUserAnAdmin() -> i32;
    }

    pub const PROCESS_QUERY_INFORMATION: u32 = 0x0400;
    pub const PROCESS_SET_QUOTA: u32 = 0x0100;
    pub const PROCESS_SET_INFORMATION: u32 = 0x0200;
    pub const HIGH_PRIORITY_CLASS: u32 = 0x0080;
    /// `SYSTEM_INFORMATION_CLASS::SystemMemoryListInformation`.
    pub const SYSTEM_MEMORY_LIST_INFORMATION: u32 = 0x50;
    /// `SYSTEM_MEMORY_LIST_COMMAND::MemoryFlushModifiedList`.
    pub const MEMORY_FLUSH_MODIFIED_LIST: u32 = 3;
    /// `SYSTEM_MEMORY_LIST_COMMAND::MemoryPurgeStandbyList`.
    pub const MEMORY_PURGE_STANDBY_LIST: u32 = 4;
    /// `SYSTEM_MEMORY_LIST_COMMAND::MemoryPurgeLowPriorityStandbyList`.
    pub const MEMORY_PURGE_LOW_PRIORITY_STANDBY_LIST: u32 = 5;
    /// `SYSTEM_INFORMATION_CLASS::SystemFileCacheInformationEx`.
    pub const SYSTEM_FILE_CACHE_INFORMATION_EX: u32 = 0x51;
    /// `SYSTEM_INFORMATION_CLASS::SystemRegistryReconciliationInformation`.
    pub const SYSTEM_REGISTRY_RECONCILIATION_INFORMATION: u32 = 0x5C;
    /// `SYSTEM_INFORMATION_CLASS::SystemCombinePhysicalMemoryInformation`.
    pub const SYSTEM_COMBINE_PHYSICAL_MEMORY_INFORMATION: u32 = 0x5F;
}

#[cfg(windows)]
#[repr(C)]
struct SystemFileCacheInformationEx {
    current_size: usize,
    peak_size: usize,
    page_fault_count: usize,
    minimum_working_set: usize,
    maximum_working_set: usize,
    current_size_including_transition_in_pages: usize,
    peak_size_including_transition_in_pages: usize,
    transition_re_purpose_count: usize,
    flags: usize,
}

#[cfg(windows)]
#[repr(C)]
struct MemoryCombineInformationEx {
    unused: [u64; 4],
}

#[cfg(windows)]
pub fn is_admin() -> bool {
    unsafe { win::IsUserAnAdmin() != 0 }
}

#[cfg(not(windows))]
pub fn is_admin() -> bool {
    false
}

#[cfg(windows)]
fn trim_process(pid: u32) -> bool {
    let access = win::PROCESS_QUERY_INFORMATION | win::PROCESS_SET_QUOTA;
    let handle = unsafe { win::OpenProcess(access, 0, pid) };
    if handle.is_null() {
        return false;
    }
    let ok = unsafe { win::EmptyWorkingSet(handle) } != 0;
    unsafe {
        win::CloseHandle(handle);
    }
    ok
}

/// Working Sets aller zugaenglichen Prozesse trimmen; Rueckgabe: Anzahl Erfolge.
#[cfg(windows)]
pub fn trim_all_processes() -> usize {
    let mut count = 0;
    for (_, pid) in task_list() {
        if pid <= 4 {
            // Idle (0) und System (4) bleiben unberuehrt.
            continue;
        }
        if trim_process(pid) {
            count += 1;
        }
    }
    count
}

#[cfg(not(windows))]
pub fn trim_all_processes() -> usize {
    0
}

/// System-File-Cache leeren (Minimum/Maximum Working Set auf MAXSIZE_T setzen).
#[cfg(windows)]
pub fn purge_system_file_cache() -> bool {
    let mut info = SystemFileCacheInformationEx {
        current_size: 0,
        peak_size: 0,
        page_fault_count: 0,
        minimum_working_set: usize::MAX,
        maximum_working_set: usize::MAX,
        current_size_including_transition_in_pages: 0,
        peak_size_including_transition_in_pages: 0,
        transition_re_purpose_count: 0,
        flags: 0,
    };
    let status = unsafe {
        win::NtSetSystemInformation(
            win::SYSTEM_FILE_CACHE_INFORMATION_EX,
            &mut info as *mut _ as *mut std::ffi::c_void,
            std::mem::size_of::<SystemFileCacheInformationEx>() as u32,
        )
    };
    status >= 0
}

#[cfg(not(windows))]
pub fn purge_system_file_cache() -> bool {
    false
}

/// Modified Page List flushen.
#[cfg(windows)]
pub fn flush_modified_list() -> bool {
    let mut command: u32 = win::MEMORY_FLUSH_MODIFIED_LIST;
    let status = unsafe {
        win::NtSetSystemInformation(
            win::SYSTEM_MEMORY_LIST_INFORMATION,
            &mut command as *mut u32 as *mut std::ffi::c_void,
            std::mem::size_of::<u32>() as u32,
        )
    };
    status >= 0
}

#[cfg(not(windows))]
pub fn flush_modified_list() -> bool {
    false
}

/// Standby-Liste leeren (benoetigt Administratorrechte).
#[cfg(windows)]
pub fn purge_standby() -> bool {
    let mut command: u32 = win::MEMORY_PURGE_STANDBY_LIST;
    let status = unsafe {
        win::NtSetSystemInformation(
            win::SYSTEM_MEMORY_LIST_INFORMATION,
            &mut command as *mut u32 as *mut std::ffi::c_void,
            std::mem::size_of::<u32>() as u32,
        )
    };
    status >= 0
}

#[cfg(not(windows))]
pub fn purge_standby() -> bool {
    false
}

/// Standby Priority-0 Liste leeren (benoetigt Administratorrechte).
#[cfg(windows)]
pub fn purge_standby_priority0() -> bool {
    let mut command: u32 = win::MEMORY_PURGE_LOW_PRIORITY_STANDBY_LIST;
    let status = unsafe {
        win::NtSetSystemInformation(
            win::SYSTEM_MEMORY_LIST_INFORMATION,
            &mut command as *mut u32 as *mut std::ffi::c_void,
            std::mem::size_of::<u32>() as u32,
        )
    };
    status >= 0
}

#[cfg(not(windows))]
pub fn purge_standby_priority0() -> bool {
    false
}

/// Registry Cache leeren (Windows 8.1+).
#[cfg(windows)]
pub fn purge_registry_cache() -> bool {
    let status = unsafe {
        win::NtSetSystemInformation(
            win::SYSTEM_REGISTRY_RECONCILIATION_INFORMATION,
            std::ptr::null_mut(),
            0,
        )
    };
    status >= 0
}

#[cfg(not(windows))]
pub fn purge_registry_cache() -> bool {
    false
}

/// Memory Combine (Windows 10+).
#[cfg(windows)]
pub fn combine_memory() -> bool {
    let mut info = MemoryCombineInformationEx { unused: [0; 4] };
    let status = unsafe {
        win::NtSetSystemInformation(
            win::SYSTEM_COMBINE_PHYSICAL_MEMORY_INFORMATION,
            &mut info as *mut _ as *mut std::ffi::c_void,
            std::mem::size_of::<MemoryCombineInformationEx>() as u32,
        )
    };
    status >= 0
}

#[cfg(not(windows))]
pub fn combine_memory() -> bool {
    false
}

/// Volumen-Cache flushen (Dateisystem-Caches auf feste Laufwerke).
#[cfg(windows)]
pub fn flush_volume_cache() -> bool {
    use std::fs::File;

    let mut any_ok = false;
    for letter in b'C'..=b'Z' {
        let path = format!("{}:\\", letter as char);
        if let Ok(metadata) = std::fs::metadata(&path) {
            if metadata.file_type().is_dir() {
                if let Ok(file) = File::open(&path) {
                    if file.sync_all().is_ok() {
                        any_ok = true;
                    }
                }
            }
        }
    }
    any_ok
}

#[cfg(not(windows))]
pub fn flush_volume_cache() -> bool {
    false
}

/// Setzt die Prozessprioritaet auf "hoch".
#[cfg(windows)]
pub fn boost_priority(pid: u32) -> bool {
    let handle = unsafe { win::OpenProcess(win::PROCESS_SET_INFORMATION, 0, pid) };
    if handle.is_null() {
        return false;
    }
    let ok = unsafe { win::SetPriorityClass(handle, win::HIGH_PRIORITY_CLASS) } != 0;
    unsafe {
        win::CloseHandle(handle);
    }
    ok
}

#[cfg(not(windows))]
pub fn boost_priority(_pid: u32) -> bool {
    false
}

/// Fuehrt alle Memory-Clean-Operationen aus (wie Mem Reduct).
/// Liefert zurueck: (trimmed, system_cache_purged, modified_flushed, standby_purged,
/// standby_prio0_purged, registry_purged, combined, volume_flushed, admin)
#[cfg(windows)]
pub fn clean_memory_full() -> (usize, bool, bool, bool, bool, bool, bool, bool, bool) {
    let admin = is_admin();
    let trimmed = trim_all_processes();
    let system_cache = purge_system_file_cache();
    let modified = flush_modified_list();
    let (standby, standby_prio0, registry, combined) = if admin {
        (
            purge_standby(),
            purge_standby_priority0(),
            purge_registry_cache(),
            combine_memory(),
        )
    } else {
        (false, false, false, false)
    };
    let volume = flush_volume_cache();
    (trimmed, system_cache, modified, standby, standby_prio0, registry, combined, volume, admin)
}

#[cfg(not(windows))]
pub fn clean_memory_full() -> (usize, bool, bool, bool, bool, bool, bool, bool, bool) {
    (0, false, false, false, false, false, false, false, false)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn unbekannte_exe_hat_keinen_prozess() {
        assert!(find_process(r"C:\Nirgendwo\gibtesnicht.exe").is_none());
    }

    #[cfg(windows)]
    #[test]
    fn task_list_enthaelt_den_eigenen_prozess() {
        let list = task_list();
        assert!(!list.is_empty());
        let own_pid = std::process::id();
        assert!(
            list.iter().any(|(name, pid)| *pid == own_pid && !name.is_empty()),
            "eigener Prozess muss in der nativen Prozessliste stehen"
        );
    }

    #[test]
    fn kill_liste_laesst_das_spiel_leben() {
        let entries = vec!["".to_string(), "  ".to_string()];
        assert!(kill_list(&entries, Some("game.exe")).is_empty());
    }

    #[test]
    fn normalisierter_stem_ignoriert_exe_und_schreibweise() {
        assert_eq!(normalize_stem("  Explorer.EXE "), "explorer");
        assert_eq!(normalize_stem("game"), "game");
    }

    #[test]
    fn blockliste_und_keep_vergleichen_ohne_exe_endung() {
        assert!(is_kill_blocked("explorer"));
        assert!(is_kill_blocked("EXPLORER.EXE"));
        assert!(is_kill_blocked("lsass"));
        assert!(!is_kill_blocked("notepad"));
        // Blockierte und geschuetzte Namen werden nie an kill_by_name gereicht.
        let entries = vec![
            "explorer".to_string(),
            "LSASS".to_string(),
            "game".to_string(),
        ];
        assert!(kill_list(&entries, Some("C:\\Spiele\\Game.exe")).is_empty());
    }
}
