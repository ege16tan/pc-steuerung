//! Ausfuehrung der Windows-Befehle (shutdown/powercfg) und Erkennung des
//! aktiven Energieplans.

use std::path::Path;
use std::process::{Command, Stdio};
use std::sync::{Mutex, OnceLock};
use std::time::{Duration, Instant};

use serde::Serialize;

#[cfg(windows)]
use std::os::windows::process::CommandExt;

/// Energieplan-GUIDs (wie Windows-Standard, Werte vom Python-Agent).
pub const PLANS: [(&str, &str); 3] = [
    ("high", "8c5e7fda-e8bf-4a96-9a85-a6e23a8c635c"),
    ("balanced", "381b4222-f694-41f0-9685-ff5bb260df2e"),
    ("saver", "a1841308-3541-4fab-bc81-f71556f20b4a"),
];

/// Ein Eintrag aus `powercfg /list` (fuer `GET /power-plans` und die UIs).
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct PowerPlanInfo {
    /// GUID des Plans (klein geschrieben).
    pub guid: String,
    /// Anzeigename von Windows.
    pub name: String,
    /// `high`/`balanced`/`saver` fuer die eingebauten Plaene, sonst leer.
    pub key: String,
    /// Wahr, wenn dieser Plan gerade aktiv ist.
    pub active: bool,
    /// Wahr, wenn es kein eingebauter Plan ist (eigener Plan).
    pub custom: bool,
}

/// Antwort von `GET /power-plans`.
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct PowerPlansSnapshot {
    /// Aktiver Plan wie in `/status.power_plan` (`high`/`balanced`/`saver` oder GUID).
    pub active: String,
    /// Anzeigename des aktiven Plans.
    pub active_name: String,
    pub plans: Vec<PowerPlanInfo>,
}

/// Windows-Schalter, damit kein Konsolenfenster aufblinkt.
const CREATE_NO_WINDOW: u32 = 0x0800_0000;

/// Fuehrt einen Befehl aus und liefert (Rueckgabecode, rohe Ausgabe).
fn run_raw(cmd: &[&str]) -> (i32, Vec<u8>) {
    let mut command = Command::new(cmd[0]);
    command.args(&cmd[1..]);
    command.stdout(Stdio::piped());
    command.stderr(Stdio::piped());
    #[cfg(windows)]
    command.creation_flags(CREATE_NO_WINDOW);
    match command.output() {
        Ok(output) => {
            let mut bytes = output.stdout;
            bytes.extend_from_slice(&output.stderr);
            let code = output.status.code().unwrap_or(-1);
            (code, bytes)
        }
        Err(error) => (-1, format!("Befehl nicht gefunden: {error}").into_bytes()),
    }
}

/// Fuehrt einen Befehl aus.
/// Rueckgabe (Rueckgabecode, Ausgabe), wie Python `_run`.
pub fn run(cmd: &[&str]) -> (i32, String) {
    let (code, bytes) = run_raw(cmd);
    // decoding Paritaet: Python encoding="utf-8", errors="replace".
    (code, String::from_utf8_lossy(&bytes).trim().to_string())
}

/// Dekodiert die powercfg-Ausgabe: Windows-Konsolenprogramme schreiben in der
/// OEM-Codepage (z. B. CP850), nicht in UTF-8. Dadurch bleiben Umlaute in
/// eigenen Energieplan-Namen erhalten.
#[cfg(windows)]
fn decode_oem(bytes: &[u8]) -> String {
    use windows_sys::Win32::Globalization::MultiByteToWideChar;
    if bytes.is_empty() {
        return String::new();
    }
    // CP_OEMCP = 1; ohne Flag (0).
    let needed = unsafe {
        MultiByteToWideChar(1, 0, bytes.as_ptr(), bytes.len() as i32, std::ptr::null_mut(), 0)
    };
    if needed <= 0 {
        return String::from_utf8_lossy(bytes).into_owned();
    }
    let mut wide = vec![0u16; needed as usize];
    let written = unsafe {
        MultiByteToWideChar(
            1,
            0,
            bytes.as_ptr(),
            bytes.len() as i32,
            wide.as_mut_ptr(),
            needed,
        )
    };
    if written <= 0 {
        return String::from_utf8_lossy(bytes).into_owned();
    }
    String::from_utf16_lossy(&wide[..written as usize])
}

#[cfg(not(windows))]
fn decode_oem(bytes: &[u8]) -> String {
    String::from_utf8_lossy(bytes).into_owned()
}

/// powercfg mit OEM-Dekodierung ausfuehren (fuer korrekte Umlaute in Namen).
pub fn run_powercfg(args: &[&str]) -> (i32, String) {
    let mut cmd: Vec<&str> = Vec::with_capacity(args.len() + 1);
    cmd.push("powercfg");
    cmd.extend_from_slice(args);
    let (code, bytes) = run_raw(&cmd);
    (code, decode_oem(&bytes).trim().to_string())
}

/// Sucht die erste GUID (8-4-4-4-12 Hex-Ziffern) in einem Text.
fn find_guid(text: &str) -> Option<(usize, usize)> {
    let bytes = text.as_bytes();
    if bytes.len() < 36 {
        return None;
    }
    let looks_like_guid = |part: &[u8]| {
        part.len() == 36
            && part.iter().enumerate().all(|(index, byte)| {
                if matches!(index, 8 | 13 | 18 | 23) {
                    *byte == b'-'
                } else {
                    byte.is_ascii_hexdigit()
                }
            })
    };
    (0..=bytes.len() - 36)
        .find(|start| looks_like_guid(&bytes[*start..*start + 36]))
        .map(|start| (start, start + 36))
}

/// Erste GUID aus einer powercfg-Ausgabe (klein geschrieben).
pub fn extract_guid(text: &str) -> Option<String> {
    find_guid(text).map(|(start, end)| text[start..end].to_ascii_lowercase())
}

/// Schluessel (`high`/`balanced`/`saver`) fuer eine GUID, sonst leer.
pub fn plan_key_for_guid(guid: &str) -> &'static str {
    PLANS
        .iter()
        .find(|(_, known)| known.eq_ignore_ascii_case(guid))
        .map(|(key, _)| *key)
        .unwrap_or("")
}

/// Eingebauter Name als Rueckfall, falls Windows keinen Namen liefert.
fn builtin_name(key: &str) -> Option<&'static str> {
    match key {
        "high" => Some("Höchstleistung"),
        "balanced" => Some("Ausbalanciert"),
        "saver" => Some("Energiesparen"),
        _ => None,
    }
}

/// Name in Klammern hinter einer GUID (z. B. `(Ausbalanciert)`).
fn name_after_guid(rest: &str, key: &str) -> String {
    let text = rest.trim_end().trim_end_matches('*').trim_end();
    let name = match (text.find('('), text.rfind(')')) {
        (Some(open), Some(close)) if close > open => text[open + 1..close].trim().to_string(),
        _ => String::new(),
    };
    if !name.is_empty() {
        return name;
    }
    builtin_name(key).unwrap_or("Eigener Plan").to_string()
}

/// Liest `powercfg /list` (deutsch/englisch): GUID, Name, Schluessel, aktiv.
pub fn parse_power_plans(output: &str) -> Vec<PowerPlanInfo> {
    let mut plans: Vec<PowerPlanInfo> = Vec::new();
    for line in output.lines() {
        let Some((start, end)) = find_guid(line) else {
            continue;
        };
        let guid = line[start..end].to_ascii_lowercase();
        if plans.iter().any(|existing| existing.guid == guid) {
            continue;
        }
        let rest = &line[end..];
        let active = rest.trim_end().ends_with('*');
        let key = plan_key_for_guid(&guid);
        let name = name_after_guid(rest, key);
        plans.push(PowerPlanInfo {
            guid,
            name,
            key: key.to_string(),
            active,
            custom: key.is_empty(),
        });
    }
    plans
}

/// Aktiver Plan aus `powercfg /getactivescheme`: (Schluessel oder GUID, Name).
/// Ohne GUID im Text: `("anderer", "")`.
pub fn parse_active_plan_info(output: &str) -> (String, String) {
    let Some((start, end)) = find_guid(output) else {
        return ("anderer".to_string(), String::new());
    };
    let guid = output[start..end].to_ascii_lowercase();
    let key = plan_key_for_guid(&guid);
    let name = name_after_guid(&output[end..], key);
    let id = if key.is_empty() {
        guid
    } else {
        key.to_string()
    };
    (id, name)
}

/// Erkennung des aktiven Plans aus der powercfg-Ausgabe:
/// eingebaute Plaene als Schluessel, eigene Plaene als GUID.
#[cfg(test)]
pub fn detect_active_plan(output: &str) -> String {
    parse_active_plan_info(output).0
}

/// Gueltigkeitsdauer des Energieplan-Caches.
const ACTIVE_PLAN_TTL: Duration = Duration::from_secs(5);
/// Kuerzere Dauer fuer Fehlerfaelle (powercfg nicht verfuegbar).
const ACTIVE_PLAN_ERROR_TTL: Duration = Duration::from_secs(1);

/// Globaler Cache: (Ablaufzeitpunkt, Plan, Name).
fn active_plan_cache() -> &'static Mutex<Option<(Instant, String, String)>> {
    static CACHE: OnceLock<Mutex<Option<(Instant, String, String)>>> = OnceLock::new();
    CACHE.get_or_init(|| Mutex::new(None))
}

/// Aktiver Energieplan (Schluessel oder GUID) und Anzeigename mit kurzem
/// Cache (5 s), damit `/status`, SSE-Rundruf, Routinen und Plugins nicht bei
/// jedem Aufruf `powercfg` starten. Nach einem Planwechsel
/// `invalidate_active_plan_cache()` aufrufen.
pub fn detect_active_plan_info_cached() -> (String, String) {
    {
        let guard = active_plan_cache().lock().unwrap_or_else(|e| e.into_inner());
        if let Some((expires, plan, name)) = guard.as_ref() {
            if Instant::now() < *expires {
                return (plan.clone(), name.clone());
            }
        }
    }
    let (code, out) = run_powercfg(&["/getactivescheme"]);
    let (plan, name, ttl) = if code != 0 {
        ("unbekannt".to_string(), String::new(), ACTIVE_PLAN_ERROR_TTL)
    } else {
        let (plan, name) = parse_active_plan_info(&out);
        (plan, name, ACTIVE_PLAN_TTL)
    };
    let mut guard = active_plan_cache().lock().unwrap_or_else(|e| e.into_inner());
    *guard = Some((Instant::now() + ttl, plan.clone(), name.clone()));
    (plan, name)
}

/// Aktiver Energieplan mit kurzem Cache (nur Schluessel/GUID).
pub fn detect_active_plan_cached() -> String {
    detect_active_plan_info_cached().0
}

/// Leert den Energieplan-Cache (nach `powercfg /setactive`).
pub fn invalidate_active_plan_cache() {
    let mut guard = active_plan_cache().lock().unwrap_or_else(|e| e.into_inner());
    *guard = None;
}

/// Aktive Plan-GUID direkt aus `powercfg /getactivescheme` (fuer Kopien).
pub fn active_plan_guid() -> Option<String> {
    let (code, out) = run_powercfg(&["/getactivescheme"]);
    if code != 0 {
        return None;
    }
    extract_guid(&out)
}

/// Schluessel (`high`/`balanced`/`saver`) oder GUID zu einer Plan-GUID aufloesen.
pub fn resolve_plan_guid(name: &str) -> Option<String> {
    let trimmed = name.trim();
    if let Some((_, guid)) = PLANS.iter().find(|(key, _)| *key == trimmed) {
        return Some((*guid).to_string());
    }
    if trimmed.len() == 36 && find_guid(trimmed) == Some((0, 36)) {
        return Some(trimmed.to_ascii_lowercase());
    }
    None
}

/// Prueft und trimmt den Namen fuer einen eigenen Energieplan.
pub fn validate_plan_name(name: &str) -> Result<String, String> {
    let trimmed = name.trim();
    if trimmed.is_empty() {
        return Err("Bitte einen Namen angeben.".to_string());
    }
    if trimmed.chars().count() > 60 {
        return Err("Name ist zu lang (maximal 60 Zeichen).".to_string());
    }
    if trimmed.chars().any(|character| character.is_control()) {
        return Err("Name enthaelt ungueltige Zeichen.".to_string());
    }
    Ok(trimmed.to_string())
}

/// Alle Energieplaene von Windows inklusive aktivem Plan.
pub fn power_plans_snapshot() -> Result<PowerPlansSnapshot, String> {
    let (code, out) = run_powercfg(&["/list"]);
    if code != 0 {
        return Err(if out.is_empty() {
            "powercfg fehlgeschlagen".to_string()
        } else {
            out
        });
    }
    let mut plans = parse_power_plans(&out);
    if plans.is_empty() {
        return Err("Keine Energieplaene gefunden".to_string());
    }

    let (code, active_out) = run_powercfg(&["/getactivescheme"]);
    let parsed = if code == 0 {
        let (id, name) = parse_active_plan_info(&active_out);
        if id != "anderer" && id != "unbekannt" {
            Some((id, name))
        } else {
            None
        }
    } else {
        None
    };

    let (active, active_name) = match parsed {
        Some((id, name)) => {
            let is_builtin = PLANS.iter().any(|(key, _)| *key == id);
            for plan in &mut plans {
                plan.active = if is_builtin {
                    plan.key == id
                } else {
                    plan.guid == id
                };
            }
            (id, name)
        }
        None => {
            let marked = plans.iter().find(|plan| plan.active);
            match marked {
                Some(plan) => (
                    if plan.key.is_empty() {
                        plan.guid.clone()
                    } else {
                        plan.key.clone()
                    },
                    plan.name.clone(),
                ),
                None => (String::new(), String::new()),
            }
        }
    };

    Ok(PowerPlansSnapshot {
        active,
        active_name,
        plans,
    })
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
    fn eigener_plan_wird_als_guid_erkannt() {
        let custom = "GUID des Energieschemas: 11111111-2222-3333-4444-555555555555  (Mein Plan) *";
        assert_eq!(
            detect_active_plan(custom),
            "11111111-2222-3333-4444-555555555555"
        );
        let (id, name) = parse_active_plan_info(custom);
        assert_eq!(id, "11111111-2222-3333-4444-555555555555");
        assert_eq!(name, "Mein Plan");
    }

    #[test]
    fn parse_power_plans_liest_eingebaute_und_eigene() {
        let output = "Bestehende Energieschemen (* Aktiv)\r\n\
-----------------------------------\r\n\
GUID des Energieschemas: 381b4222-f694-41f0-9685-ff5bb260df2e  (Ausbalanciert)\r\n\
GUID des Energieschemas: 8c5e7fda-e8bf-4a96-9a85-a6e23a8c635c  (Höchstleistung) *\r\n\
GUID des Energieschemas: 11111111-2222-3333-4444-555555555555  (Mein Plan)\r\n";
        let plans = parse_power_plans(output);
        assert_eq!(plans.len(), 3);
        assert_eq!(plans[0].key, "balanced");
        assert!(!plans[0].custom);
        assert!(!plans[0].active);
        assert_eq!(plans[1].key, "high");
        assert!(plans[1].active);
        assert_eq!(plans[1].guid, "8c5e7fda-e8bf-4a96-9a85-a6e23a8c635c");
        assert_eq!(plans[2].name, "Mein Plan");
        assert_eq!(plans[2].key, "");
        assert!(plans[2].custom);
        assert!(!plans[2].active);
    }

    #[test]
    fn parse_power_plans_liest_englische_ausgabe() {
        let output = "Existing Power Schemes (* Active)\n\
-----------------------------------\n\
Power Scheme GUID: 381b4222-f694-41f0-9685-ff5bb260df2e  (Balanced) *\n\
Power Scheme GUID: 22222222-2222-3333-4444-555555555555  (Gaming (Custom))\n";
        let plans = parse_power_plans(output);
        assert_eq!(plans.len(), 2);
        assert_eq!(plans[0].key, "balanced");
        assert!(plans[0].active);
        assert_eq!(plans[1].name, "Gaming (Custom)");
        assert!(plans[1].custom);
    }

    #[test]
    fn plan_guid_aufloesen_und_namen_pruefen() {
        assert_eq!(
            resolve_plan_guid("high").as_deref(),
            Some("8c5e7fda-e8bf-4a96-9a85-a6e23a8c635c")
        );
        let custom = "11111111-2222-3333-4444-555555555555";
        assert_eq!(resolve_plan_guid(custom).as_deref(), Some(custom));
        assert_eq!(
            resolve_plan_guid("11111111-2222-3333-4444-555555555555").as_deref(),
            Some(custom)
        );
        assert_eq!(resolve_plan_guid("turbo"), None);
        assert_eq!(resolve_plan_guid(""), None);
        assert_eq!(resolve_plan_guid("hoechstleistung"), None);

        assert_eq!(validate_plan_name("  Zocken  ").unwrap(), "Zocken");
        assert!(validate_plan_name("   ").is_err());
        assert!(validate_plan_name("Zeile\nzwei").is_err());
        assert!(validate_plan_name(&"x".repeat(61)).is_err());
        assert!(validate_plan_name(&"x".repeat(60)).is_ok());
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
