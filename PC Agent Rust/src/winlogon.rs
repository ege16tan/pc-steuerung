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
use std::time::{Duration, Instant};

use crate::app::App;

/// Registry-Schluessel mit den Auto-Login-Werten.
const WINLOGON_KEY: &str =
    r"HKLM\SOFTWARE\Microsoft\Windows NT\CurrentVersion\Winlogon";

/// Derselbe Schluessel in der Schreibweise, die eine `.reg`-Datei verlangt:
/// `reg import` akzeptiert **nur** die langen Wurzelnamen (`HKEY_LOCAL_MACHINE`),
/// nicht die Abkuerzung `HKLM` (die funktioniert nur fuer `reg query`/`reg add`
/// auf der Kommandozeile). Mit `HKLM` im Dateikopf importiert `reg import`
/// still gar nichts und liefert trotzdem Exit-Code 0.
const WINLOGON_KEY_REG: &str =
    r"HKEY_LOCAL_MACHINE\SOFTWARE\Microsoft\Windows NT\CurrentVersion\Winlogon";

/// Wartezeit, bis der elevated Task die `.reg` importiert hat. `schtasks /Run`
/// kehrt zurueck, bevor `reg import` fertig ist; ohne Warten liefert der
/// Status faelschlich `armed=false`.
const IMPORT_TIMEOUT: Duration = Duration::from_secs(8);

/// Name des Aufgabenplanung-Eintrags. Doppelt backslash-quotiert, weil
/// der voll qualifizierte Pfad in `schtasks` so erwartet wird.
pub const TASK_NAME: &str = r"\PC Agent WoL";

/// Pflicht-Bestaetigungskopfzeile fuer `POST /auto-logon`. Wert "1" oder
/// "true". Erzwungen durch das schreibende Backend; nicht konfigurierbar.
pub const ALLOW_HEADER: &str = "x-allow-insecure-autologon";

/// Argument, mit dem `pc-agent.exe` als einmaliger Admin-Helfer startet
/// (legt nur den Task `\PC Agent WoL` an, kein HTTP-Server, keine Fenster).
/// Optional folgt der Datenordner als zweites Argument; ohne ihn gilt
/// derselbe Default wie im Normalfall (`%LOCALAPPDATA%\PC Steuerung` bzw.
/// `PC_AGENT_DATA`).
pub const SETUP_ARG: &str = "--setup-autologon";

/// Zeitlimit fuer den UAC-Helfer (Warten auf Exit in `spawn_blocking`).
pub const SETUP_TIMEOUT: Duration = Duration::from_secs(90);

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

/// Kommandozeile des geplanten Tasks (`/TR`). Bewusst **ohne** aeussere
/// Anfuehrungszeichen um die `if`-Kette: `cmd.exe /c` strippt fuehrende und
/// schliessende Quotes und wuerde die Kette bei Leerzeichen im Pfad zerlegen.
/// Die Pfade selbst stehen in Quotes, damit `PC Steuerung` ein Argument bleibt.
pub fn task_run_command(reg_path: &str) -> String {
    format!(
        "cmd.exe /c if exist \"{reg}\" reg import \"{reg}\" && del /f \"{reg}\"",
        reg = reg_path
    )
}

/// Argumentliste fuer `schtasks.exe /Create`. Reine Funktion, damit der
/// Task-Befehl (inkl. Quoting bei Leerzeichen im Datenordner) testbar ist.
pub fn task_create_args(reg_path: &str, principal: &str) -> Vec<String> {
    vec![
        "/Create".to_string(),
        "/TN".to_string(),
        TASK_NAME.to_string(),
        "/TR".to_string(),
        task_run_command(reg_path),
        "/SC".to_string(),
        "ONLOGON".to_string(),
        "/RU".to_string(),
        principal.to_string(),
        "/RL".to_string(),
        "HIGHEST".to_string(),
        "/F".to_string(),
    ]
}

/// Parameter fuer den elevated Helfer: `--setup-autologon "<Datenordner>"`.
/// Der Datenordner wird explizit uebergeben, damit der Task auch dann auf den
/// Ordner des aufrufenden Benutzers zeigt, wenn UAC mit einem anderen
/// Admin-Konto bestaetigt wird.
pub fn helper_params(data_dir: &Path) -> String {
    let raw = data_dir.to_string_lossy();
    let trimmed = raw.trim_end_matches('\\');
    let escaped = trimmed.replace('"', "\\\"");
    format!("{SETUP_ARG} \"{escaped}\"")
}

/// Existiert der Task `\PC Agent WoL`? (read-only, fuer Status/Route)
pub fn task_ready() -> bool {
    task_exists()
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
    // Auf das Ende des Imports warten und das Ergebnis pruefen, statt blind
    // den (noch alten) Registry-Stand zu melden.
    let mut status = read_registry();
    let deadline = Instant::now() + IMPORT_TIMEOUT;
    while !(status.enabled && !status.user.is_empty() && status.auto_logon_count.unwrap_or(0) > 0) {
        if Instant::now() >= deadline {
            // Kein Klartext-Kennwort fuer einen spaeteren ONLOGON-Lauf liegen
            // lassen, wenn der Import nicht nachweisbar geklappt hat.
            let _ = std::fs::remove_file(&path);
            return Err(format!(
                "Die Auto-Login-Werte wurden nicht in die Registry uebernommen \
                 (Task {} lief nicht oder der Import wurde abgelehnt).",
                TASK_NAME
            ));
        }
        std::thread::sleep(Duration::from_millis(120));
        status = read_registry();
    }
    Ok(status)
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
    // Wie beim Vormerken: auf den Import warten und pruefen, ob wirklich
    // aufgeraeumt wurde (sonst bliebe das Klartext-Kennwort in HKLM stehen).
    let deadline = Instant::now() + IMPORT_TIMEOUT;
    loop {
        let status = read_registry();
        if !status.enabled
            && status.auto_logon_count.is_none()
            && query_value("DefaultPassword").is_none()
        {
            return Ok(status);
        }
        if Instant::now() >= deadline {
            // Sicherheitsnetz: falls die Loesch-Zeile aus der .reg nicht greift,
            // hier noch einmal explizit loeschen (braucht Adminrechte; schlaegt
            // das fehl, ist das ein echter Fehler und wird gemeldet).
            let _ = delete_value("DefaultPassword");
            let status = read_registry();
            if !status.enabled
                && status.auto_logon_count.is_none()
                && query_value("DefaultPassword").is_none()
            {
                return Ok(status);
            }
            return Err(format!(
                "Die Auto-Login-Werte konnten nicht vollstaendig entfernt werden \
                 (Task {}). Bitte Status pruefen und erneut aufheben.",
                TASK_NAME
            ));
        }
        std::thread::sleep(Duration::from_millis(120));
    }
}

/// Inhalt der ARM-`.reg`-Datei: One-Shot-Auto-Login fuer den naechsten Start.
/// Die Werte werden escaped, damit ein Kennwort mit `\` oder `"` den Import
/// nicht zerlegt.
fn arm_reg_content(user: &str, password: &str) -> String {
    // Microsoft-Konten werden mit der E-Mail-Adresse und der Domaene
    // "MicrosoftAccount" angemeldet; bei normalen Benutzernamen bleibt die
    // Domaene leer (Windows nimmt den Standard).
    let domain_line = if user.contains('@') {
        "\"DefaultDomainName\"=\"MicrosoftAccount\"\r\n"
    } else {
        "\"DefaultDomainName\"=-\r\n"
    };
    format!(
        "Windows Registry Editor Version 5.00\r\n\r\n\
         [{WINLOGON_KEY_REG}]\r\n\
         \"AutoAdminLogon\"=\"1\"\r\n\
         \"AutoLogonCount\"=\"1\"\r\n\
         \"DefaultUserName\"=\"{user}\"\r\n\
         \"DefaultPassword\"=\"{password}\"\r\n\
         {domain_line}",
        user = escape_reg_string(user),
        password = escape_reg_string(password),
    )
}

/// Inhalt der DISARM-`.reg`-Datei. `"<Name>"=-` loescht den Wert;
/// `DefaultUserName` bleibt absichtlich stehen (unschaedlich).
fn disarm_reg_content() -> String {
    format!(
        "Windows Registry Editor Version 5.00\r\n\r\n\
         [{WINLOGON_KEY_REG}]\r\n\
         \"AutoAdminLogon\"=\"0\"\r\n\
         \"AutoLogonCount\"=-\r\n\
         \"DefaultPassword\"=-\r\n\
         \"DefaultDomainName\"=-\r\n"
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
    if reg_path.contains('"') || reg_path.contains('\r') || reg_path.contains('\n') {
        return Err("Datenordner enthaelt unzulaessige Zeichen (\\\", Zeilenumbruch)".to_string());
    }
    let principal = current_principal().ok_or_else(|| {
        "Benutzer fuer die Aufgabenplanung konnte nicht ermittelt werden \
         (USERNAME/USERDOMAIN fehlen)"
            .to_string()
    })?;
    let args = task_create_args(&reg_path, &principal);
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
                "Keine Admin-Rechte: der Task {} braucht einmalig eine Bestaetigung \
                 der UAC-Abfrage (Einrichtung in der Web-UI unter Wake & Login).",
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
            "Der Task {} fehlt. In der Web-UI unter Wake & Login einmalig als \
             Administrator einrichten.",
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

/// Oeffnet per UAC (`ShellExecuteExW` mit Verb `runas`) den Helfer-Modus
/// derselben EXE und wartet (blockierend, hoechstens `SETUP_TIMEOUT`) auf
/// dessen Ende. Muss aus einem `spawn_blocking`-Task aufgerufen werden.
/// Fehlertexte sind deutsch und fuer die Web-UI bestimmt.
pub fn setup_task_via_uac(data_dir: &Path) -> Result<(), String> {
    let exe = std::env::current_exe()
        .map_err(|e| format!("Pfad der laufenden EXE nicht ermittelbar: {e}"))?;
    let params = helper_params(data_dir);
    platform::run_elevated_and_wait(&exe, &params, SETUP_TIMEOUT)
}

#[cfg(windows)]
mod platform {
    use std::ffi::c_void;
    use std::os::windows::ffi::OsStrExt;
    use std::path::Path;
    use std::time::Duration;

    const SEE_MASK_NOCLOSEPROCESS: u32 = 0x0000_0040;
    const SEE_MASK_FLAG_NO_UI: u32 = 0x0000_0400;
    const SW_HIDE: i32 = 0;
    const ERROR_CANCELLED: i32 = 1223;
    const WAIT_OBJECT_0: u32 = 0;
    const WAIT_TIMEOUT: u32 = 258;
    const WAIT_FAILED: u32 = 0xFFFF_FFFF;

    #[repr(C)]
    struct ShellExecuteInfoW {
        cb_size: u32,
        f_mask: u32,
        hwnd: *mut c_void,
        lp_verb: *const u16,
        lp_file: *const u16,
        lp_parameters: *const u16,
        lp_directory: *const u16,
        n_show: i32,
        h_inst_app: *mut c_void,
        lp_id_list: *mut c_void,
        lp_class: *const u16,
        hkey_class: *mut c_void,
        dw_hot_key: u32,
        h_icon_or_monitor: *mut c_void,
        h_process: *mut c_void,
    }

    #[link(name = "shell32")]
    extern "system" {
        fn ShellExecuteExW(info: *mut ShellExecuteInfoW) -> i32;
    }

    #[link(name = "kernel32")]
    extern "system" {
        fn WaitForSingleObject(handle: *mut c_void, milliseconds: u32) -> u32;
        fn GetExitCodeProcess(process: *mut c_void, exit_code: *mut u32) -> i32;
        fn CloseHandle(handle: *mut c_void) -> i32;
    }

    fn wide(text: &str) -> Vec<u16> {
        std::ffi::OsStr::new(text)
            .encode_wide()
            .chain(std::iter::once(0))
            .collect()
    }

    pub fn run_elevated_and_wait(
        exe: &Path,
        params: &str,
        timeout: Duration,
    ) -> Result<(), String> {
        let verb = wide("runas");
        let file = wide(&exe.to_string_lossy());
        let parameters = wide(params);
        let mut info = ShellExecuteInfoW {
            cb_size: std::mem::size_of::<ShellExecuteInfoW>() as u32,
            f_mask: SEE_MASK_NOCLOSEPROCESS | SEE_MASK_FLAG_NO_UI,
            hwnd: std::ptr::null_mut(),
            lp_verb: verb.as_ptr(),
            lp_file: file.as_ptr(),
            lp_parameters: parameters.as_ptr(),
            lp_directory: std::ptr::null(),
            n_show: SW_HIDE,
            h_inst_app: std::ptr::null_mut(),
            lp_id_list: std::ptr::null_mut(),
            lp_class: std::ptr::null(),
            hkey_class: std::ptr::null_mut(),
            dw_hot_key: 0,
            h_icon_or_monitor: std::ptr::null_mut(),
            h_process: std::ptr::null_mut(),
        };
        // Sicher: struct ist vollstaendig initialisiert und nur waehrend des
        // Aufrufs gueltig; die Strings leben bis nach dem Aufruf.
        let started = unsafe { ShellExecuteExW(&mut info) };
        if started == 0 {
            let error = std::io::Error::last_os_error();
            let code = error.raw_os_error().unwrap_or(0);
            if code == ERROR_CANCELLED {
                return Err(
                    "Die UAC-Abfrage wurde abgebrochen. Ohne Bestaetigung durch einen \
                     Administrator kann der Task \\PC Agent WoL nicht angelegt werden."
                        .to_string(),
                );
            }
            return Err(format!(
                "UAC-Start der Administrator-Einrichtung fehlgeschlagen (Windows-Fehler {code}): {error}"
            ));
        }
        if info.h_process.is_null() {
            return Err("UAC-Helfer gestartet, aber kein Prozess-Handle erhalten".to_string());
        }
        let timeout_ms = timeout.as_millis().min(u32::MAX as u128) as u32;
        let waited = unsafe { WaitForSingleObject(info.h_process, timeout_ms) };
        let result = match waited {
            WAIT_OBJECT_0 => {
                let mut code: u32 = 1;
                let ok = unsafe { GetExitCodeProcess(info.h_process, &mut code) };
                if ok == 0 {
                    Err("Exit-Code der Administrator-Einrichtung nicht lesbar".to_string())
                } else if code == 0 {
                    Ok(())
                } else {
                    Err(format!(
                        "Die Administrator-Einrichtung wurde mit Exit-Code {code} beendet \
                         (kein Task angelegt). Haengt noch ein UAC-Fenster?"
                    ))
                }
            }
            WAIT_TIMEOUT => Err(format!(
                "Zeitlimit ({} s) beim Warten auf die Administrator-Einrichtung \
                 ueberschritten. Der Task \\PC Agent WoL ist eventuell noch nicht angelegt; \
                 bitte Status neu lesen.",
                timeout.as_secs()
            )),
            WAIT_FAILED => Err("Warten auf die Administrator-Einrichtung fehlgeschlagen".to_string()),
            other => Err(format!(
                "Warten auf die Administrator-Einrichtung unerwartet beendet (Code {other})"
            )),
        };
        unsafe { CloseHandle(info.h_process) };
        result
    }
}

#[cfg(not(windows))]
mod platform {
    use std::path::Path;
    use std::time::Duration;

    pub fn run_elevated_and_wait(
        _exe: &Path,
        _params: &str,
        _timeout: Duration,
    ) -> Result<(), String> {
        Err("Die UAC-Einrichtung ist nur unter Windows verfuegbar".to_string())
    }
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
        assert!(content.contains(WINLOGON_KEY_REG));
        assert!(content.contains("\"AutoAdminLogon\"=\"1\""));
        assert!(content.contains("\"AutoLogonCount\"=\"1\""), "One-Shot ist Pflicht");
        assert!(content.contains("\"DefaultUserName\"=\"egeta\""));
        assert!(content.contains("\"DefaultPassword\"=\"geheim\""));
        assert!(content.contains("\"DefaultDomainName\"=-"));
    }

    #[test]
    fn reg_datei_nutzt_langen_wurzelschluessel_statt_hklm_abkuerzung() {
        // Regression: `reg import` akzeptiert in der .reg-Datei nur
        // HKEY_LOCAL_MACHINE; mit "[HKLM\...]" importiert es still gar nichts
        // (Exit-Code 0) und Auto-Login schlug fehl, ohne dass ein Fehler ankam.
        for content in [arm_reg_content("egeta", "geheim"), disarm_reg_content()] {
            assert!(content.contains("[HKEY_LOCAL_MACHINE\\SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion\\Winlogon]"));
            assert!(!content.contains("[HKLM\\"), "HKLM-Abkuerzung darf nicht im .reg-Kopf stehen");
        }
        // Fuer reg.exe auf der Kommandozeile bleibt die kurze Form richtig.
        assert!(WINLOGON_KEY.starts_with("HKLM\\"));
    }

    #[test]
    fn microsoft_konto_bekommt_microsoftaccount_als_domaene() {
        let content = arm_reg_content("egetanriverdi1@hotmail.com", "geheim");
        assert!(content.contains("\"DefaultUserName\"=\"egetanriverdi1@hotmail.com\""));
        assert!(content.contains("\"DefaultDomainName\"=\"MicrosoftAccount\""));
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
        assert!(content.contains("\"DefaultDomainName\"=-"));
        // Der Schluessel muss aufgeloest sein, nicht als Platzhalter dastehen.
        assert!(content.contains(WINLOGON_KEY_REG));
        assert!(!content.contains("{WINLOGON_KEY}"));
    }

    #[test]
    fn task_befehl_quotet_leerzeichen_ohne_aeussere_quotes() {
        let reg = r"C:\Users\egeta\AppData\Local\PC Steuerung\settings\auto-logon.reg";
        let command = task_run_command(reg);
        assert_eq!(
            command,
            r#"cmd.exe /c if exist "C:\Users\egeta\AppData\Local\PC Steuerung\settings\auto-logon.reg" reg import "C:\Users\egeta\AppData\Local\PC Steuerung\settings\auto-logon.reg" && del /f "C:\Users\egeta\AppData\Local\PC Steuerung\settings\auto-logon.reg""#
        );
        assert!(!command.contains("\\\""), "cmd.exe kennt kein \\\"-Escaping");
        assert!(
            !command.starts_with("cmd.exe /c \""),
            "keine aeusseren Quotes um die if-Kette (cmd /c strippt sie)"
        );
        assert_eq!(command.matches("if exist \"").count(), 1);
        assert_eq!(command.matches(" && del /f \"").count(), 1);
    }

    #[test]
    fn task_create_args_setzen_onlogon_highest_und_ein_tr_argument() {
        let reg = r"C:\Users\egeta\AppData\Local\PC Steuerung\settings\auto-logon.reg";
        let args = task_create_args(reg, r"PC\egeta");
        assert_eq!(args[0], "/Create");
        let tn = args.iter().position(|a| a == "/TN").unwrap();
        assert_eq!(args[tn + 1], TASK_NAME);
        let tr = args.iter().position(|a| a == "/TR").unwrap();
        assert_eq!(args[tr + 1], task_run_command(reg));
        let sc = args.iter().position(|a| a == "/SC").unwrap();
        assert_eq!(args[sc + 1], "ONLOGON");
        let ru = args.iter().position(|a| a == "/RU").unwrap();
        assert_eq!(args[ru + 1], r"PC\egeta");
        let rl = args.iter().position(|a| a == "/RL").unwrap();
        assert_eq!(args[rl + 1], "HIGHEST");
        assert!(args.iter().any(|a| a == "/F"));
    }

    #[test]
    fn helper_params_uebergibt_datenordner_mit_leerzeichen_gequotet() {
        let dir = PathBuf::from(r"C:\Users\egeta\AppData\Local\PC Steuerung");
        assert_eq!(
            helper_params(&dir),
            r#"--setup-autologon "C:\Users\egeta\AppData\Local\PC Steuerung""#
        );
        // Ein abschliessender Backslash darf das schliessende Quote nicht escapen.
        let trailing = PathBuf::from(r"C:\Daten\PC Steuerung\");
        assert_eq!(
            helper_params(&trailing),
            r#"--setup-autologon "C:\Daten\PC Steuerung""#
        );
    }
}
