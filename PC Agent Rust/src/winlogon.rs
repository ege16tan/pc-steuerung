//! Wake & Auto-Login (ADR-002).
//!
//! Windows-Auto-Login ueber `HKLM\SOFTWARE\Microsoft\Windows NT\CurrentVersion\Winlogon`
//! als One-Shot mit `AutoLogonCount=1`. Der Agent selbst bleibt unelevated:
//! die Registry-Aenderungen laufen ueber einen einmalig registrierten
//! Aufgabenplanung-Eintrag `\PC Agent WoL` (Logon-Trigger, Highest), der per
//! `schtasks /run` on-demand ausgeloest wird. Beim Import loescht der
//! elevated Task die `.reg`-Datei direkt wieder.
//!
//! Begruendung, Primitiv-Auswahl und Sicherheitsabwaegung: `docs/decisions/ADR-002-windows-auto-logon.md`.

use std::path::{Path, PathBuf};

use crate::app::App;

/// Registry-Schluessel mit den Auto-Login-Werten.
const WINLOGON_KEY: &str =
    r"HKLM\SOFTWARE\Microsoft\Windows NT\CurrentVersion\Winlogon";

/// Name des Aufgabenplanung-Eintrags. Doppelt backslash-quotiert, weil
/// der voll qualifizierte Pfad in `schtasks` so erwartet wird.
pub const TASK_NAME: &str = r"\PC Agent WoL";

/// Pflicht-Bestaetigungskopfzeile fuer `POST /auto-logon`. Wert "1" oder
/// "true". Erzwungen durch das schreibende Backend; nicht konfigurierbar.
pub const ALLOW_HEADER: &str = "x-allow-insecure-autologon";

/// Status-Snapshot fuer `GET /auto-logon`. Passwort wird nie geliefert.
/// `auto_logon_count` ist `None`, wenn Windows den Wert derzeit nicht
/// berichtet (frisch oder nach Dekrement entfernt).
#[derive(Debug, Clone, Default, serde::Serialize)]
pub struct AutoLogonStatus {
    pub enabled: bool,
    #[serde(skip_serializing_if = "String::is_empty")]
    pub user: String,
    pub auto_logon_count: Option<u32>,
    /// Steht der elevated Import-Task bereit? Ohne ihn kann nicht vorgemerkt
    /// werden (Anlegen braucht einmalig Admin-Rechte); die UI warnt damit
    /// vor dem Fehlversuch.
    pub task_ready: bool,
}

/// Pfad zur temporaeren `.reg`-Datei innerhalb des Datenordners.
fn reg_file(app: &App) -> PathBuf {
    app.data_dir.join("settings").join("auto-logon.reg")
}

/// Legt den `settings/`-Unterordner an, falls noch nicht vorhanden.
/// Idempotent.
fn ensure_settings_dir(app: &App) -> std::io::Result<()> {
    let dir = app.data_dir.join("settings");
    if !dir.is_dir() {
        std::fs::create_dir_all(&dir)?;
    }
    Ok(())
}

/// Schreibt eine `.reg`-Datei als UTF-16 LE mit BOM (Windows erwartet
/// genau das und weigert sich sonst, die Datei zu importieren).
fn write_reg_as_utf16(path: &Path, content: &str) -> std::io::Result<()> {
    let mut bytes: Vec<u8> = Vec::with_capacity(content.len() * 2 + 2);
    // UTF-16 LE BOM
    bytes.push(0xFF);
    bytes.push(0xFE);
    for unit in content.encode_utf16() {
        bytes.push((unit & 0xFF) as u8);
        bytes.push((unit >> 8) as u8);
    }
    std::fs::write(path, &bytes)
}

/// Escapt einen Wert fuer eine `.reg`-Datei. Werte stehen innerhalb von
/// `"..."`; `\` und `"` werden mit vorangestelltem `\` escaped. CR/LF
/// wuerden die Zeichenkette im `.reg` beenden und werden auf ` ` gemappt,
/// damit der Import nicht in den falschen Zeilen landet.
pub fn escape_reg_string(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for ch in s.chars() {
        match ch {
            '\\' => out.push_str("\\\\"),
            '"' => out.push_str("\\\""),
            '\r' | '\n' => out.push(' '),
            _ => out.push(ch),
        }
    }
    out
}

/// Liest den aktuellen Wert von `simulate` aus dem Agent-Zustand.
/// Im Simulationsmodus werden alle Schreiboperationen uebersprungen.
fn is_simulating(app: &App) -> bool {
    app.inner.lock().unwrap_or_else(|e| e.into_inner()).simulate
}

/// ARM-Pfad: setzt `AutoAdminLogon=1`, `AutoLogonCount=1`, `DefaultUserName`
/// und `DefaultPassword`. Der Import laeuft ueber den elevated Task; die
/// `.reg`-Datei wird dort direkt danach wieder geloescht.
///
/// Im Simulationsmodus: nur Validierung + Rueckgabe eines leeren Status,
/// kein Schreiben, kein Registry-Effekt. Tests muessen `simulate=true`
/// haben, sonst beruehrt der Test die echte Registry.
pub fn apply_now(
    app: &App,
    user: &str,
    password: &str,
) -> Result<AutoLogonStatus, String> {
    if user.trim().is_empty() {
        return Err("Windows-Benutzername fehlt".to_string());
    }
    if password.is_empty() {
        return Err("Windows-Passwort fehlt".to_string());
    }
    if is_simulating(app) {
        return Ok(AutoLogonStatus {
            enabled: false,
            user: user.to_string(),
            auto_logon_count: None,
            task_ready: task_exists(),
        });
    }
    ensure_settings_dir(app).map_err(|e| format!("settings-Ordner: {e}"))?;
    let path = reg_file(app);
    write_reg_as_utf16(&path, &arm_reg_content(user, password))
        .map_err(|e| format!("schreiben der .reg-Datei: {e}"))?;
    if let Err(e) = run_elevated_import() {
        // Kein Klartext-Passwort auf der Platte lassen, wenn der Import
        // scheitert (Task fehlt, keine Rechte, ...).
        let _ = std::fs::remove_file(&path);
        return Err(format!("elevated Import: {e}"));
    }
    Ok(read_registry())
}

/// DISARM-Pfad: `AutoAdminLogon=0`, `AutoLogonCount=` loeschen,
/// `DefaultPassword=` loeschen (Klartext-Leak verhindern).
/// `DefaultUserName` bleibt stehen (unschadlich und vermeidet ungewollte
/// Folge-Boots, falls jemand AutoLogon wieder aktiviert).
pub fn cancel(app: &App) -> Result<AutoLogonStatus, String> {
    if is_simulating(app) {
        return Ok(AutoLogonStatus::default());
    }
    ensure_settings_dir(app).map_err(|e| format!("settings-Ordner: {e}"))?;
    let path = reg_file(app);
    write_reg_as_utf16(&path, &disarm_reg_content())
        .map_err(|e| format!("schreiben der .reg-Datei: {e}"))?;
    if let Err(e) = run_elevated_import() {
        let _ = std::fs::remove_file(&path);
        return Err(format!("elevated Import: {e}"));
    }
    // Sicherheitsnetz: falls die Loesch-Zeile aus der .reg nicht greift
    // (z. B. weil der Wert in einer anderen Sicht existierte), hier noch
    // einmal explizit loeschen. Exit-Code 1 von `reg delete` heisst "nicht
    // vorhanden" und ist genau das, was wir wollen.
    let _ = delete_value("DefaultPassword");
    Ok(read_registry())
}

/// Inhalt der ARM-`.reg`-Datei: One-Shot-Auto-Login fuer den naechsten Start.
/// Die Werte werden escaped, damit ein Kennwort mit `\` oder `"` den Import
/// nicht zerlegt.
fn arm_reg_content(user: &str, password: &str) -> String {
    format!(
        "Windows Registry Editor Version 5.00\r\n\r\n\
         [{WINLOGON_KEY}]\r\n\
         \"AutoAdminLogon\"=\"1\"\r\n\
         \"AutoLogonCount\"=\"1\"\r\n\
         \"DefaultUserName\"=\"{user}\"\r\n\
         \"DefaultPassword\"=\"{password}\"\r\n",
        user = escape_reg_string(user),
        password = escape_reg_string(password),
    )
}

/// Inhalt der DISARM-`.reg`-Datei. `"<Name>"=-` loescht den Wert;
/// `DefaultUserName` bleibt absichtlich stehen (unschaedlich).
fn disarm_reg_content() -> String {
    format!(
        "Windows Registry Editor Version 5.00\r\n\r\n\
         [{WINLOGON_KEY}]\r\n\
         \"AutoAdminLogon\"=\"0\"\r\n\
         \"AutoLogonCount\"=-\r\n\
         \"DefaultPassword\"=-\r\n"
    )
}

/// Status aus HKLM lesen — kein Schreibzugriff.
pub fn status(_app: &App) -> AutoLogonStatus {
    read_registry()
}

/// Liest die drei relevanten Werte aus der Registry. Fehlende Werte
/// bleiben `false`/leer/`None` statt Fehler — eine jungfraeuliche
/// Registry liefert einfach noch nichts.
fn read_registry() -> AutoLogonStatus {
    let enabled = query_value("AutoAdminLogon")
        .map(|value| value.trim() == "1")
        .unwrap_or(false);
    let user = query_value("DefaultUserName").unwrap_or_default();
    let auto_logon_count = query_value("AutoLogonCount").and_then(|value| {
        let trimmed = value.trim();
        if trimmed.is_empty() {
            None
        } else {
            trimmed.parse::<u32>().ok()
        }
    });
    AutoLogonStatus {
        enabled,
        user,
        auto_logon_count,
        task_ready: task_exists(),
    }
}

/// `reg.exe query <key> /v <name>`, Wert ohne den Header zurueck.
fn query_value(name: &str) -> Option<String> {
    let output = std::process::Command::new("reg.exe")
        .args(["query", WINLOGON_KEY, "/v", name])
        .output()
        .ok()?;
    if !output.status.success() {
        return None;
    }
    let text = String::from_utf8_lossy(&output.stdout);
    for line in text.lines() {
        let trimmed = line.trim_start();
        let prefix = format!("{name}    ");
        let prefix2 = format!("{name} ");
        if trimmed.starts_with(&prefix) || trimmed.starts_with(&prefix2) {
            let rest = trimmed.strip_prefix(&prefix).or_else(|| trimmed.strip_prefix(&prefix2))?;
            let rest = rest.trim_start();
            for kind in ["REG_SZ", "REG_DWORD"] {
                if let Some(value) = rest.strip_prefix(kind) {
                    return Some(value.trim().to_string());
                }
            }
        }
    }
    None
}

/// `reg.exe delete <key> /v <name> /f`. Exit 1 = Wert nicht vorhanden ist OK.
fn delete_value(name: &str) -> Result<(), String> {
    let output = std::process::Command::new("reg.exe")
        .args(["delete", WINLOGON_KEY, "/v", name, "/f"])
        .output()
        .map_err(|e| format!("reg delete '{name}': {e}"))?;
    if output.status.success() {
        return Ok(());
    }
    if output.status.code() == Some(1) {
        return Ok(());
    }
    Err(format!(
        "reg delete '{name}' fehlgeschlagen ({}): {}",
        output.status,
        String::from_utf8_lossy(&output.stderr)
    ))
}

/// Registriert den elevated Task `\PC Agent WoL` einmalig. Idempotent:
/// vorher wird per `schtasks /query` geprueft, ob der Eintrag schon da
/// ist (kein erneutes Anlegen). Im Simulationsmodus uebersprungen.
///
/// Aufgabentext (`/TR`):
///   `cmd.exe /c "if exist "<reg>" reg import "<reg>" && del /f "<reg>""`
/// Die innere `.cmd`-Anweisung laeuft mit `Highest`-Privileg und schreibt
/// damit `HKLM\…\Winlogon`. Die Datei wird direkt nach Import geloescht,
/// damit kein Klartext-Passwort auf Platte liegen bleibt.
pub fn prepare_elevated_import(app: &App) -> Result<(), String> {
    if is_simulating(app) {
        return Ok(());
    }
    if task_exists() {
        return Ok(());
    }
    let reg_path = reg_file(app).to_string_for_command_line();
    // Anfuehrungszeichen im .reg-Pfad (z. B. "PC Steuerung") werden als
    // \" geschrieben; Backslashes bleiben normal.
    let reg_quoted = reg_path.replace('"', "\\\"");
    let task_run = format!(
        "cmd.exe /c \"if exist \\\"{reg}\\\" reg import \\\"{reg}\\\" && del /f \\\"{reg}\\\"\"",
        reg = reg_quoted,
    );
    let principal = current_principal().ok_or_else(|| {
        "Benutzer fuer die Aufgabenplanung konnte nicht ermittelt werden \
         (USERNAME/USERDOMAIN fehlen)"
            .to_string()
    })?;
    let args: Vec<String> = vec![
        "/Create".to_string(),
        "/TN".to_string(),
        TASK_NAME.to_string(),
        "/TR".to_string(),
        task_run,
        "/SC".to_string(),
        "ONLOGON".to_string(),
        "/RU".to_string(),
        principal,
        "/RL".to_string(),
        "HIGHEST".to_string(),
        "/F".to_string(),
    ];
    let output = std::process::Command::new("schtasks.exe")
        .args(&args)
        .output()
        .map_err(|e| format!("schtasks /Create: {e}"))?;
    if !output.status.success() {
        let stderr = String::from_utf8_lossy(&output.stderr);
        // Fehlende Admin-Rechte sind der Normalfall, nicht die Ausnahme:
        // ohne sie laesst sich kein HIGHEST-Task anlegen.
        if stderr.contains("Zugriff verweigert") || stderr.contains("Access is denied") {
            return Err(format!(
                "Keine Admin-Rechte: der Task {} braucht einmalig einen Start des \
                 Service als Administrator.",
                TASK_NAME
            ));
        }
        return Err(format!(
            "schtasks /Create fehlgeschlagen ({}): {stderr}",
            output.status
        ));
    }
    Ok(())
}

/// `schtasks /run` fuer den hinterlegten Task. Laeuft einmalig jetzt,
/// mit den `Highest`-Privilegien des Tasks, und schreibt damit Registry.
fn run_elevated_import() -> Result<(), String> {
    if !task_exists() {
        return Err(format!(
            "Der Task {} fehlt. Den Service (Desktop-App) einmalig als Administrator \
             starten, damit der Agent ihn anlegen kann.",
            TASK_NAME
        ));
    }
    let output = std::process::Command::new("schtasks.exe")
        .args(["/Run", "/TN", TASK_NAME])
        .output()
        .map_err(|e| format!("schtasks /Run: {e}"))?;
    if !output.status.success() {
        return Err(format!(
            "schtasks /Run fehlgeschlagen ({}): {}",
            output.status,
            String::from_utf8_lossy(&output.stderr)
        ));
    }
    Ok(())
}

/// Existiert der Task bereits?
fn task_exists() -> bool {
    let output = match std::process::Command::new("schtasks.exe")
        .args(["/Query", "/TN", TASK_NAME])
        .output()
    {
        Ok(output) => output,
        Err(_) => return false,
    };
    output.status.success()
}

/// `DOMAIN\User` aus Umgebungsvariablen. SYSTEM/Tasks ohne sichtbaren
/// Benutzer erlaubt der Plan nicht (`/RU <user>`); wenn weder `USERNAME`
/// noch `USERDOMAIN` gesetzt sind, ist das ein Hinweis auf einen
/// unueblichen Service-Kontext.
fn current_principal() -> Option<String> {
    let user = std::env::var("USERNAME").ok()?;
    if user.is_empty() {
        return None;
    }
    let domain = std::env::var("USERDOMAIN").unwrap_or_default();
    if domain.is_empty() {
        Some(user)
    } else {
        Some(format!("{domain}\\{user}"))
    }
}

/// Pfad-String fuer die Befehlszeile — exakt das, was die Windows-Shell
/// fuer `cmd.exe` nimmt. Auf Windows ist das einfach `lossy().into_owned()`.
trait ToCommandLine {
    fn to_string_for_command_line(&self) -> String;
}

impl ToCommandLine for PathBuf {
    fn to_string_for_command_line(&self) -> String {
        self.to_string_lossy().into_owned()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn escape_reg_string_einfache_zeichen() {
        assert_eq!(escape_reg_string("alpha"), "alpha");
        assert_eq!(escape_reg_string("a b"), "a b");
        assert_eq!(escape_reg_string("äöüß"), "äöüß");
    }

    #[test]
    fn escape_reg_string_backslash_und_quote() {
        assert_eq!(escape_reg_string("a\\b"), "a\\\\b");
        assert_eq!(escape_reg_string("a\"b"), "a\\\"b");
        assert_eq!(escape_reg_string("C:\\Pfad\\Datei.reg"), "C:\\\\Pfad\\\\Datei.reg");
        assert_eq!(escape_reg_string("a\\b\"c"), "a\\\\b\\\"c");
    }

    #[test]
    fn escape_reg_string_zeilenumbrueche_werden_leiser() {
        // CR/LF wuerden die .reg-Zeile beenden; wir ersetzen sie durch
        // ein Leerzeichen, damit der Import nicht verrutscht.
        assert_eq!(escape_reg_string("a\nb"), "a b");
        assert_eq!(escape_reg_string("a\r\nb"), "a  b");
    }

    #[test]
    fn write_reg_ist_utf16_le_mit_bom() {
        let dir = std::env::temp_dir().join(format!("pcagent-winlogon-test-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join("test.reg");
        write_reg_as_utf16(&path, "Hallo").unwrap();
        let bytes = std::fs::read(&path).unwrap();
        assert_eq!(bytes[0], 0xFF, "erstes Byte muss LE-BOM sein");
        assert_eq!(bytes[1], 0xFE, "zweites Byte muss LE-BOM sein");
        let expected_tail: Vec<u8> = "Hallo"
            .encode_utf16()
            .flat_map(|unit| unit.to_le_bytes())
            .collect();
        assert_eq!(&bytes[2..], expected_tail.as_slice(), "Body muss UTF-16 LE sein");
        std::fs::remove_dir_all(&dir).ok();
    }

    #[test]
    fn arm_reg_setzt_one_shot_werte() {
        let content = arm_reg_content("egeta", "geheim");
        assert!(content.starts_with("Windows Registry Editor Version 5.00\r\n\r\n["));
        assert!(content.contains(WINLOGON_KEY));
        assert!(content.contains("\"AutoAdminLogon\"=\"1\""));
        assert!(content.contains("\"AutoLogonCount\"=\"1\""), "One-Shot ist Pflicht");
        assert!(content.contains("\"DefaultUserName\"=\"egeta\""));
        assert!(content.contains("\"DefaultPassword\"=\"geheim\""));
    }

    #[test]
    fn arm_reg_escapet_benutzer_und_kennwort() {
        let content = arm_reg_content("PC\\egeta", "a\"b\\c");
        assert!(content.contains("\"DefaultUserName\"=\"PC\\\\egeta\""));
        assert!(content.contains("\"DefaultPassword\"=\"a\\\"b\\\\c\""));
        // Genau die escapte Form: ein eingebettetes `"` bleibt maskiert und
        // bricht die Zeile nicht auf (sonst importiert reg.exe Unsinn).
        let line = content
            .lines()
            .find(|l| l.contains("DefaultPassword"))
            .expect("DefaultPassword-Zeile fehlt");
        assert_eq!(line, r#""DefaultPassword"="a\"b\\c""#);
    }

    #[test]
    fn disarm_reg_enthaelt_loeschmarker() {
        let content = disarm_reg_content();
        assert!(content.contains("\"AutoAdminLogon\"=\"0\""));
        assert!(content.contains("\"AutoLogonCount\"=-"));
        assert!(content.contains("\"DefaultPassword\"=-"));
        // Der Schluessel muss aufgeloest sein, nicht als Platzhalter dastehen.
        assert!(content.contains(WINLOGON_KEY));
        assert!(!content.contains("{WINLOGON_KEY}"));
    }
}
