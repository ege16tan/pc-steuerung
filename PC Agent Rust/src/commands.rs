//! Ausfuehrung der Windows-Befehle (shutdown/powercfg) und Erkennung des
//! aktiven Energieplans.

use std::path::Path;
use std::process::{Command, Stdio};
use std::sync::{Mutex, OnceLock};
use std::time::{Duration, Instant};

#[cfg(windows)]
use std::os::windows::process::CommandExt;

/// Energieplan-GUIDs (wie Windows-Standard, Werte vom Python-Agent).
pub const PLANS: [(&str, &str); 3] = [
    ("high", "8c5e7fda-e8bf-4a96-9a85-a6e23a8c635c"),
    ("balanced", "381b4222-f694-41f0-9685-ff5bb260df2e"),
    ("saver", "a1841308-3541-4fab-bc81-f71556f20b4a"),
];

/// Windows-Schalter, damit kein Konsolenfenster aufblinkt.
const CREATE_NO_WINDOW: u32 = 0x0800_0000;

/// Fuehrt einen Befehl aus.
/// Rueckgabe (Rueckgabecode, Ausgabe), wie Python `_run`.
pub fn run(cmd: &[&str]) -> (i32, String) {
    let mut command = Command::new(cmd[0]);
    command.args(&cmd[1..]);
    command.stdout(Stdio::piped());
    command.stderr(Stdio::piped());
    #[cfg(windows)]
    command.creation_flags(CREATE_NO_WINDOW);
    match command.output() {
        Ok(output) => {
            // decoding Paritaet: Python encoding="utf-8", errors="replace".
            let mut text = String::from_utf8_lossy(&output.stdout).into_owned();
            text.push_str(&String::from_utf8_lossy(&output.stderr));
            let code = output.status.code().unwrap_or(-1);
            (code, text.trim().to_string())
        }
        Err(error) => (-1, format!("Befehl nicht gefunden: {error}")),
    }
}

/// Erkennung des aktiven Plans aus der powercfg-Ausgabe:
/// GUID-Vergleich auf kleingeschriebener Ausgabe (wie Python out.lower()).
pub fn detect_active_plan(output: &str) -> String {
    let lowered = output.to_lowercase();
    for (name, guid) in PLANS {
        if lowered.contains(guid) {
            return name.to_string();
        }
    }
    "anderer".to_string()
}

/// Gueltigkeitsdauer des Energieplan-Caches.
const ACTIVE_PLAN_TTL: Duration = Duration::from_secs(5);
/// Kuerzere Dauer fuer Fehlerfaelle (powercfg nicht verfuegbar).
const ACTIVE_PLAN_ERROR_TTL: Duration = Duration::from_secs(1);

/// Globaler Cache: (Ablaufzeitpunkt, Plan).
fn active_plan_cache() -> &'static Mutex<Option<(Instant, String)>> {
    static CACHE: OnceLock<Mutex<Option<(Instant, String)>>> = OnceLock::new();
    CACHE.get_or_init(|| Mutex::new(None))
}

/// Aktiver Energieplan mit kurzem Cache (5 s), damit `/status`, SSE-Rundruf,
/// Routinen und Plugins nicht bei jedem Aufruf `powercfg` starten.
/// Nach einem Planwechsel `invalidate_active_plan_cache()` aufrufen.
pub fn detect_active_plan_cached() -> String {
    {
        let guard = active_plan_cache().lock().unwrap_or_else(|e| e.into_inner());
        if let Some((expires, plan)) = guard.as_ref() {
            if Instant::now() < *expires {
                return plan.clone();
            }
        }
    }
    let (code, out) = run(&["powercfg", "/getactivescheme"]);
    let (plan, ttl) = if code != 0 {
        ("unbekannt".to_string(), ACTIVE_PLAN_ERROR_TTL)
    } else {
        (detect_active_plan(&out), ACTIVE_PLAN_TTL)
    };
    let mut guard = active_plan_cache().lock().unwrap_or_else(|e| e.into_inner());
    *guard = Some((Instant::now() + ttl, plan.clone()));
    plan
}

/// Leert den Energieplan-Cache (nach `powercfg /setactive`).
pub fn invalidate_active_plan_cache() {
    let mut guard = active_plan_cache().lock().unwrap_or_else(|e| e.into_inner());
    *guard = None;
}

/// Wirksamer Haupt-Port aus `desktop-settings.json` (gemeinsame Regel fuer
/// Haupt-Agent, Mini-Agent, Listener-Einstellungen und Desktop-App):
/// gueltiger `MainPort` (> 0) gewinnt; sonst 8000, wenn die Datei existiert
/// oder eine Altinstallation vorliegt (credentials/device/token), sonst 47821.
pub fn persisted_main_port(data_dir: &Path) -> u16 {
    let settings_path = data_dir.join("desktop-settings.json");
    let legacy_install = ["credentials.json", "device.json", "token.json"]
        .iter()
        .any(|name| data_dir.join(name).exists());
    match std::fs::read_to_string(&settings_path) {
        Ok(text) => serde_json::from_str::<serde_json::Value>(&text)
            .ok()
            .and_then(|value| value.get("MainPort").and_then(serde_json::Value::as_u64))
            .and_then(|port| u16::try_from(port).ok())
            .filter(|port| *port > 0)
            .unwrap_or(8000),
        Err(_) if legacy_install || settings_path.exists() => 8000,
        Err(_) => 47821,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn detect_active_plan_durch_unterschiedliche_formate() {
        // Typisches echtes powercfg /getactivescheme-Ergebnis:
        let german = "GUID zur Verwaltung von Energieschemata: 381B4222-f694-41f0-9685-ff5bb260df2e (Ausbalanciert)";
        assert_eq!(detect_active_plan(german), "balanced");

        let high = "Energieschema-GUID: 8C5E7FDA-E8BF-4A96-9A85-A6E23A8C635C (Hoechstleistung)";
        assert_eq!(detect_active_plan(high), "high");

        let saver = "a1841308-3541-4fab-bc81-f71556f20b4a (Energiesparen)";
        assert_eq!(detect_active_plan(saver), "saver");

        assert_eq!(detect_active_plan("Nichts Relevantes"), "anderer");
    }

    #[test]
    fn persisted_main_port_folgt_legacy_regel() {
        let dir = std::env::temp_dir().join(format!("pc-agent-port-test-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        // Frische Installation: neuer Port.
        assert_eq!(persisted_main_port(&dir), 47821);
        // Altinstallation nur mit Token: alter Port.
        std::fs::write(dir.join("token.json"), "{}").unwrap();
        assert_eq!(persisted_main_port(&dir), 8000);
        // Gueltiger Wert in der Datei gewinnt.
        std::fs::write(dir.join("desktop-settings.json"), "{\"MainPort\":47821}").unwrap();
        assert_eq!(persisted_main_port(&dir), 47821);
        // Ungueltiger/fehlender Wert bei vorhandener Datei: alter Port.
        std::fs::write(dir.join("desktop-settings.json"), "{\"MainPort\":0}").unwrap();
        assert_eq!(persisted_main_port(&dir), 8000);
        std::fs::write(dir.join("desktop-settings.json"), "kaputt").unwrap();
        assert_eq!(persisted_main_port(&dir), 8000);
        let _ = std::fs::remove_dir_all(&dir);
    }
}
