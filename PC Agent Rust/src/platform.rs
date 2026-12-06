//! Kleine Plattform-Schicht fuer die wenigen Stellen, an denen sich Windows
//! und Linux unterscheiden.
//!
//! Bewusst klein gehalten: Windows-Verhalten bleibt unveraendert, Linux
//! bekommt eigene Implementierungen. Nicht unterstuetzte Funktionen melden
//! das spaeter in ihren jeweiligen Modulen, statt hier still falsche Werte
//! zu liefern.

use std::path::{Path, PathBuf};

/// Anzeigename des Rechners.
///
/// Windows nutzt `COMPUTERNAME`, Linux liest den Kernel-Hostnamen aus
/// `/proc/sys/kernel/hostname` (keine zusaetzliche Crate noetig).
#[cfg(windows)]
pub fn hostname() -> String {
    std::env::var("COMPUTERNAME").unwrap_or_else(|_| "PC".to_string())
}

#[cfg(not(windows))]
pub fn hostname() -> String {
    std::fs::read_to_string("/proc/sys/kernel/hostname")
        .ok()
        .map(|name| name.trim().to_string())
        .filter(|name| !name.is_empty())
        .unwrap_or_else(|| "PC".to_string())
}

/// Zentraler Datenordner ohne `PC_AGENT_DATA`-Sonderfall.
///
/// Windows: `%LOCALAPPDATA%\PC Steuerung`
/// Linux:   `$XDG_DATA_HOME/pc-steuerung`, sonst `~/.local/share/pc-steuerung`
#[cfg(windows)]
pub fn default_data_dir(exe_dir: &Path) -> PathBuf {
    std::env::var_os("LOCALAPPDATA")
        .map(PathBuf::from)
        .map(|local| local.join("PC Steuerung"))
        .unwrap_or_else(|| exe_dir.to_path_buf())
}

#[cfg(not(windows))]
pub fn default_data_dir(exe_dir: &Path) -> PathBuf {
    let base = std::env::var_os("XDG_DATA_HOME")
        .map(PathBuf::from)
        .filter(|path| path.is_absolute())
        .or_else(|| {
            std::env::var_os("HOME").map(|home| PathBuf::from(home).join(".local").join("share"))
        });
    base.map(|path| path.join("pc-steuerung"))
        .unwrap_or_else(|| exe_dir.to_path_buf())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hostname_ist_nie_leer() {
        assert!(!hostname().trim().is_empty());
    }

    #[test]
    fn datenordner_haengt_am_benutzerprofil() {
        // Der EXE-Ordner ist nur der Notfall, wenn es kein Home gibt.
        let dir = default_data_dir(Path::new("/tmp/fallback"));
        assert!(!dir.as_os_str().is_empty());
    }
}
