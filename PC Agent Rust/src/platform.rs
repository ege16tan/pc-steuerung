//! Kleine Plattform-Schicht fuer die wenigen Stellen, an denen sich Windows
//! und Linux unterscheiden.
//!
//! Bewusst klein gehalten: Windows-Verhalten bleibt unveraendert, Linux
//! bekommt eigene Implementierungen. Nicht unterstuetzte Funktionen melden
//! das spaeter in ihren jeweiligen Modulen, statt hier still falsche Werte
//! zu liefern.

use std::path::{Path, PathBuf};

/// Ergebnis einer Systemaktion: Rueckgabecode und Ausgabe (wie `commands::run`).
pub type ActionOutput = (i32, String);

/// Herunterfahren planen. Rueckgabe zusaetzlich die tatsaechlich wirksame
/// Verzoegerung: Windows kann Sekunden, Linux nur Minuten (aufgerundet).
#[cfg(windows)]
pub fn shutdown(delay: u32, simulate: bool) -> (i32, String, u32) {
    let delay_text = delay.to_string();
    let (code, out) = crate::commands::run(&["shutdown", "/s", "/t", &delay_text], simulate, false);
    (code, out, delay)
}

#[cfg(not(windows))]
pub fn shutdown(delay: u32, simulate: bool) -> (i32, String, u32) {
    if delay == 0 {
        let (code, out) = crate::commands::run(&["systemctl", "poweroff"], simulate, false);
        return (code, out, 0);
    }
    // `shutdown -h +N` rechnet in Minuten; aufrunden, damit nicht zu frueh
    // heruntergefahren wird. Der Status zeigt die wirksame Verzoegerung.
    let minutes = delay.div_ceil(60);
    let spec = format!("+{minutes}");
    let (code, out) = crate::commands::run(&["shutdown", "-h", &spec], simulate, false);
    (code, out, minutes * 60)
}

/// Laufenden Shutdown abbrechen.
#[cfg(windows)]
pub fn abort_shutdown(simulate: bool) -> ActionOutput {
    crate::commands::run(&["shutdown", "/a"], simulate, false)
}

#[cfg(not(windows))]
pub fn abort_shutdown(simulate: bool) -> ActionOutput {
    crate::commands::run(&["shutdown", "-c"], simulate, false)
}

/// Ruhezustand (Hibernate).
#[cfg(windows)]
pub fn hibernate(simulate: bool) -> ActionOutput {
    crate::commands::run(&["shutdown", "/h"], simulate, false)
}

#[cfg(not(windows))]
pub fn hibernate(simulate: bool) -> ActionOutput {
    crate::commands::run(&["systemctl", "hibernate"], simulate, false)
}

/// Bekannter Plan-Name (`high`/`balanced`/`saver`)?
pub fn plan_known(name: &str) -> bool {
    matches!(plan_profile(name), Some(_))
}

/// Linux-Profilname fuer `powerprofilesctl` (None = unbekannter Plan).
#[cfg(not(windows))]
fn plan_profile(name: &str) -> Option<&'static str> {
    match name {
        "high" => Some("performance"),
        "balanced" => Some("balanced"),
        "saver" => Some("power-saver"),
        _ => None,
    }
}

/// Windows nutzt die GUIDs; `plan_profile` dient nur der gemeinsamen Pruefung.
#[cfg(windows)]
fn plan_profile(name: &str) -> Option<&'static str> {
    match name {
        "high" | "balanced" | "saver" => Some(name),
        _ => None,
    }
}

/// Energieplan wechseln; `None` = unbekannter Plan.
#[cfg(windows)]
pub fn set_power_plan(name: &str, simulate: bool) -> Option<ActionOutput> {
    let guid = crate::commands::PLANS
        .iter()
        .find(|(key, _)| *key == name)
        .map(|(_, guid)| *guid)?;
    Some(crate::commands::run(&["powercfg", "/setactive", guid], simulate, false))
}

#[cfg(not(windows))]
pub fn set_power_plan(name: &str, simulate: bool) -> Option<ActionOutput> {
    let profile = plan_profile(name)?;
    Some(crate::commands::run(&["powerprofilesctl", "set", profile], simulate, false))
}

/// Aktiven Energieplan lesen (immer echt, nur Lesen). Die Ausgabe ist bereits
/// auf `high`/`balanced`/`saver`/`anderer` normalisiert.
#[cfg(windows)]
pub fn active_power_plan(simulate: bool) -> ActionOutput {
    let (code, out) = crate::commands::run(&["powercfg", "/getactivescheme"], simulate, true);
    if code != 0 {
        return (code, "unbekannt".to_string());
    }
    (code, crate::commands::detect_active_plan(&out))
}

#[cfg(not(windows))]
pub fn active_power_plan(_simulate: bool) -> ActionOutput {
    // Nur Lesen, daher auch im Simulationsmodus echt.
    let (code, out) = crate::commands::run(&["powerprofilesctl", "get"], false, true);
    if code != 0 {
        return (code, "unbekannt".to_string());
    }
    (code, plan_from_profile(&out))
}

/// Ordnet die Ausgabe von `powerprofilesctl get` einem Plan-Namen zu.
#[cfg(not(windows))]
pub fn plan_from_profile(output: &str) -> String {
    match output.trim() {
        "performance" => "high",
        "balanced" => "balanced",
        "power-saver" => "saver",
        _ => "anderer",
    }
    .to_string()
}

/// Was kann diese Plattform? Wird in `/status` angezeigt, damit Clients
/// "nicht unterstuetzt" erkennen koennen, statt auf Fehler zu warten.
pub fn capabilities() -> serde_json::Value {
    serde_json::json!({
        "shutdown": true,
        "abort": true,
        "hibernate": hibernate_available(),
        "power_plan": power_plan_available(),
        "processes": true,
        "idle": idle_available(),
        "metrics": true,
    })
}

/// Ist ein Befehl im `PATH` vorhanden? (Linux, ohne zusaetzliche Crate.)
#[cfg(not(windows))]
fn command_in_path(name: &str) -> bool {
    std::env::var_os("PATH")
        .map(|paths| {
            std::env::split_paths(&paths).any(|dir| {
                let candidate = dir.join(name);
                candidate.is_file()
            })
        })
        .unwrap_or(false)
}

#[cfg(windows)]
fn power_plan_available() -> bool {
    true
}

#[cfg(not(windows))]
fn power_plan_available() -> bool {
    command_in_path("powerprofilesctl")
}

#[cfg(windows)]
fn idle_available() -> bool {
    true
}

#[cfg(not(windows))]
fn idle_available() -> bool {
    std::env::var("XDG_SESSION_ID")
        .map(|session| !session.trim().is_empty())
        .unwrap_or(false)
        && command_in_path("loginctl")
}

#[cfg(windows)]
fn hibernate_available() -> bool {
    true
}

#[cfg(not(windows))]
fn hibernate_available() -> bool {
    std::fs::read_to_string("/sys/power/state")
        .map(|states| states.split_whitespace().any(|state| state == "disk"))
        .unwrap_or(false)
}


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

    #[cfg(not(windows))]
    #[test]
    fn profile_werden_uebersetzt() {
        assert_eq!(plan_from_profile("performance\n"), "high");
        assert_eq!(plan_from_profile("balanced"), "balanced");
        assert_eq!(plan_from_profile("power-saver"), "saver");
        assert_eq!(plan_from_profile("unbekannt"), "anderer");
    }

    #[cfg(not(windows))]
    #[test]
    fn shutdown_rundet_auf_minuten() {
        // Simulation: es wird nichts ausgefuehrt, nur der Befehl geprueft.
        let (code, out, effective) = shutdown(10, true);
        assert_eq!(code, 0);
        assert_eq!(effective, 60);
        assert!(out.contains("shutdown -h +1"), "{out}");
        let (_, _, effective) = shutdown(61, true);
        assert_eq!(effective, 120);
    }

    #[test]
    fn datenordner_haengt_am_benutzerprofil() {
        // Der EXE-Ordner ist nur der Notfall, wenn es kein Home gibt.
        let dir = default_data_dir(Path::new("/tmp/fallback"));
        assert!(!dir.as_os_str().is_empty());
    }
}
