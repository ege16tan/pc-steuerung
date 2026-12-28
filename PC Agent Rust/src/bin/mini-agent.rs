//! pc-mini-agent: schlanker, dauerhaft laufender Hintergrund-Agent.
//!
//! Er startet den grossen Agenten (`pc-agent.exe`, Standardport 47821) nur auf
//! Anforderung und bleibt selbst erreichbar, wenn der Service aus ist.
//!
//! Standard: bindet nur an `127.0.0.1:8001` (per `PC_AGENT_MINI_BIND` /
//! `PC_AGENT_MINI_PORT` aenderbar), damit ihn nur der eigene PC bzw. die
//! Desktop-App erreicht.
//!
//! Endpunkte:
//! - `GET  /mini/ping`        -> `{"app":"pc-steuerung-mini","main_running":bool,...}`
//! - `GET  /mini/sensors`     -> Luefter/Temperaturen als JSON (nur localhost);
//!   fuehrt `pc-sensors.exe` (LibreHardwareMonitor) als dauerhaften Kindprozess
//!   und liefert dessen letzte Zeile (max. 15 s alt).
//! - `POST /mini/start-main`  -> startet pc-agent.exe (konfigurierter Port); optional
//!   `?bind=0.0.0.0` (ohne `bind` gilt `BindAddress` aus `desktop-settings.json`)
//! - `POST /mini/stop-main`   -> beendet pc-agent.exe
//! - `POST /wake?mac=...`     -> sendet ein UDP-Magic-Packet
//!
//! Die Web-UI hat ihren eigenen, gespeicherten Zustand (`webui.json` des
//! Agenten). Service-Start/Stop fasst sie deshalb nicht an; `?webui=` bleibt
//! nur als ausdruecklicher Override.
//!
//! Betriebsarten:
//! - `pc-mini-agent.exe --service`: Windows-Dienst `pc-mini-agent` (LocalSystem,
//!   Starttyp automatic). Laeuft ab dem Boot und vor der Benutzeranmeldung;
//!   `GET /mini/ping` und `POST /wake` funktionieren dann bereits. `pc-agent.exe`
//!   wird erst in der interaktiven Benutzersitzung des angemeldeten Benutzers
//!   gestartet (`WTSQueryUserToken` + `CreateProcessAsUserW`); vor dem Login
//!   antwortet `POST /mini/start-main` mit HTTP 409 und startet nichts.
//!   Datenordner (`DataDir`) und Benutzer (`User`) stehen unter
//!   `HKLM\SOFTWARE\PC Steuerung`; `MiniLan` aus `desktop-settings.json` wird
//!   beobachtet und aendert den Listener ohne Neustart.
//! - Ohne `--service`: bisheriger Konsolen-/Benutzerprozess (Entwicklung,
//!   Notfall, Portable). Ist `ServiceAutoStart` in `desktop-settings.json`
//!   gesetzt, startet er beim eigenen Start einmalig pc-agent.exe.
//!
//! Schreibende Aufrufe von localhost brauchen `X-PC-Steuerung: 1`, entfernte
//! Aufrufe eine Anmeldung mit Rolle `admin`.

use serde::Deserialize;
use std::collections::HashMap;
use std::fs;
use std::io::{BufRead, BufReader, Read, Write};
use std::net::{IpAddr, SocketAddr, TcpListener, TcpStream};
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::{Mutex, OnceLock};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

/// Dienstmodus (`--service`): pc-agent wird in der Benutzersitzung gestartet
/// statt als Kindprozess des Mini-Agenten.
static SERVICE_MODE: AtomicBool = AtomicBool::new(false);

/// Im Dienstmodus der konfigurierte Datenordner (`HKLM\SOFTWARE\PC Steuerung`),
/// damit Log, Einstellungen und Zugangsdaten auch als SYSTEM stimmen.
static DATA_DIR_OVERRIDE: OnceLock<PathBuf> = OnceLock::new();

#[cfg(windows)]
static SERVICE_STOP_FLAG: AtomicBool = AtomicBool::new(false);

#[cfg(windows)]
static SERVICE_STATUS_HANDLE: std::sync::atomic::AtomicPtr<std::ffi::c_void> =
    std::sync::atomic::AtomicPtr::new(std::ptr::null_mut());

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum RunMode {
    Console,
    Service,
}

/// `--service` startet den SCM-Dispatcher; alles andere bleibt der bisherige
/// Konsolen-/Benutzerprozess (Entwicklung, Notfall, Portable).
fn parse_run_mode(args: impl IntoIterator<Item = String>) -> RunMode {
    if args.into_iter().any(|arg| arg == "--service") {
        RunMode::Service
    } else {
        RunMode::Console
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
struct ServiceConfig {
    data_dir: PathBuf,
    user: String,
}

/// Liest die maschinenweite Dienstkonfiguration (`HKLM\SOFTWARE\PC Steuerung`:
/// `DataDir`, `User`). Der Datenordner muss absolut sein; der Benutzer ist
/// informativ, gestartet wird in der Sitzung des tatsaechlich angemeldeten
/// Benutzers.
fn parse_service_config(
    data_dir: Option<&str>,
    user: Option<&str>,
) -> Result<ServiceConfig, String> {
    let raw_dir = data_dir
        .map(str::trim)
        .filter(|value| !value.is_empty())
        .ok_or_else(|| {
            "Dienstkonfiguration: DataDir fehlt (HKLM\\SOFTWARE\\PC Steuerung).".to_string()
        })?;
    let dir = PathBuf::from(raw_dir);
    if !dir.is_absolute() {
        return Err(format!(
            "Dienstkonfiguration: DataDir '{raw_dir}' ist nicht absolut."
        ));
    }
    let user = user.map(str::trim).unwrap_or_default().to_string();
    Ok(ServiceConfig { data_dir: dir, user })
}

/// Erkennt eine neue interaktive Anmeldung: `update` liefert genau einmal
/// `true`, wenn aus "keine Sitzung" oder einer anderen Sitzung eine aktive
/// Benutzersitzung wird. Ein Logoff setzt zurueck.
#[derive(Debug, Default)]
struct LogonTracker {
    active: Option<u32>,
}

impl LogonTracker {
    fn update(&mut self, session_id: Option<u32>) -> bool {
        let new_logon = match session_id {
            Some(id) => self.active != Some(id),
            None => false,
        };
        self.active = session_id;
        new_logon
    }
}

/// Ausschnitt aus `desktop-settings.json` der Desktop-App (C# schreibt
/// PascalCase-Namen). Fehlende oder kaputte Datei -> Defaults.
#[derive(Deserialize, Clone, Default, Debug, PartialEq)]
#[serde(default)]
struct DesktopSettingsFile {
    #[serde(rename = "MainPort")]
    main_port: Option<u16>,
    #[serde(rename = "BindAddress")]
    bind_address: String,
    #[serde(rename = "MiniLan")]
    mini_lan: bool,
    #[serde(rename = "ServiceAutoStart")]
    service_auto_start: bool,
}

fn parse_desktop_settings(text: &str) -> DesktopSettingsFile {
    serde_json::from_str(text).unwrap_or_default()
}

fn desktop_settings() -> DesktopSettingsFile {
    fs::read_to_string(data_dir().join("desktop-settings.json"))
        .map(|text| parse_desktop_settings(&text))
        .unwrap_or_default()
}

/// Letzter `stop-main`: (Unix-Sekunden, war der Aufruf remote?). Die
/// Desktop-App erkennt daran einen Fremd-Stopp (z. B. vom Handy) und laesst
/// ihren Watchdog pausieren, statt den Service sofort neu zu starten.
static LAST_STOP: Mutex<Option<(u64, bool)>> = Mutex::new(None);

fn now_unix() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

fn record_stop(remote: bool) {
    if let Ok(mut guard) = LAST_STOP.lock() {
        *guard = Some((now_unix(), remote));
    }
}

/// JSON-Felder fuer `/mini/ping`: Alter des letzten Stopps (oder `null`) und
/// ob er remote ausgeloest wurde.
fn last_stop_fields() -> (String, bool) {
    let value = LAST_STOP.lock().ok().and_then(|guard| *guard);
    match value {
        Some((at, remote)) => (now_unix().saturating_sub(at).to_string(), remote),
        None => ("null".to_string(), false),
    }
}

const PORT: u16 = 8001;
const NEW_MAIN_PORT: u16 = 47821;
/// So lange darf das `/mini/ping`-Ergebnis (`main_running`) gecacht werden.
const MAIN_PING_CACHE: Duration = Duration::from_secs(1);
const MAX_BODY: usize = 64 * 1024;
/// Obergrenzen fuer Kopfzeilen (Schutz gegen langsame/riesige Header).
const MAX_HEADER_LINES: usize = 64;
const MAX_HEADER_BYTES: usize = 16 * 1024;
/// Obergrenze fuer die Request-Zeile (schon beim Lesen, nicht erst danach).
const MAX_REQUEST_LINE_BYTES: usize = 8 * 1024;
/// Gleichzeitige Verbindungen; jede bekommt einen eigenen Thread.
const MAX_CONNECTIONS: usize = 64;
/// Remote-Basic-Auth: so viele Fehlversuche je IP, dann kurze Sperre.
const AUTH_MAX_FAILURES: u32 = 5;
const AUTH_LOCK: Duration = Duration::from_secs(30);
const CSRF_HEADER: &str = "x-pc-steuerung";

#[derive(Deserialize, Clone, Default)]
struct Credentials {
    #[serde(default)]
    user: String,
    #[serde(default)]
    salt: String,
    #[serde(default)]
    hash: String,
    #[serde(default = "default_role")]
    role: String,
    #[serde(default)]
    users: Vec<UserEntry>,
}

fn default_role() -> String {
    "admin".to_string()
}

#[derive(Deserialize, Clone, Default)]
struct UserEntry {
    #[serde(default)]
    user: String,
    #[serde(default)]
    salt: String,
    #[serde(default)]
    hash: String,
    #[serde(default = "default_role")]
    role: String,
}

impl Credentials {
    fn role(&self) -> &str {
        if self.role.is_empty() {
            "admin"
        } else {
            &self.role
        }
    }

    fn is_usable(&self) -> bool {
        (!self.user.is_empty() && !self.salt.is_empty() && !self.hash.is_empty())
            || self
                .users
                .iter()
                .any(|u| !u.user.is_empty() && !u.salt.is_empty() && !u.hash.is_empty())
    }
}

fn hex_decode(value: &str) -> Option<Vec<u8>> {
    if !value.len().is_multiple_of(2) {
        return None;
    }
    let mut out = Vec::with_capacity(value.len() / 2);
    let bytes = value.as_bytes();
    for pair in bytes.chunks(2) {
        let hi = hex_digit(pair[0])?;
        let lo = hex_digit(pair[1])?;
        out.push(hi * 16 + lo);
    }
    Some(out)
}

fn hex_digit(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}

/// Prueft Basic Auth und liefert die Rolle des passenden Benutzers.
fn check_basic_role(credentials: &Credentials, authorization: &str) -> Option<String> {
    use base64::Engine;
    let payload = authorization.strip_prefix("Basic ")?.trim();
    let decoded = base64::engine::general_purpose::STANDARD
        .decode(payload)
        .ok()?;
    let raw = String::from_utf8(decoded).ok()?;
    let (user, password) = raw.split_once(':')?;

    if verify_password(
        user,
        &credentials.user,
        &credentials.salt,
        &credentials.hash,
        password,
    ) {
        return Some(credentials.role().to_string());
    }
    for entry in &credentials.users {
        if entry.user.is_empty() || entry.salt.is_empty() || entry.hash.is_empty() {
            continue;
        }
        if verify_password(user, &entry.user, &entry.salt, &entry.hash, password) {
            return Some(if entry.role.is_empty() {
                "admin".to_string()
            } else {
                entry.role.clone()
            });
        }
    }
    None
}

fn verify_password(
    user: &str,
    expected_user: &str,
    salt: &str,
    hash: &str,
    password: &str,
) -> bool {
    let user_matches = !expected_user.is_empty() && user == expected_user;
    let (salt_bytes, expected) = if user_matches {
        match (hex_decode(salt), hex_decode(hash)) {
            (Some(s), Some(e)) if e.len() == 32 => (s, e),
            _ => return false,
        }
    } else {
        (vec![0u8; 16], vec![0u8; 32])
    };
    let mut actual = [0u8; 32];
    // PBKDF2 mit 200000 Runden (wie der Haupt-Agent).
    pbkdf2::pbkdf2_hmac::<sha2::Sha256>(password.as_bytes(), &salt_bytes, 200_000, &mut actual);
    let mut diff = 0u8;
    for (a, b) in actual.iter().zip(expected.iter()) {
        diff |= a ^ b;
    }
    diff == 0 && user_matches
}

fn is_admin(role: &str) -> bool {
    role.eq_ignore_ascii_case("admin")
}

fn data_dir() -> PathBuf {
    if let Some(dir) = DATA_DIR_OVERRIDE.get() {
        return dir.clone();
    }
    if let Some(custom) = std::env::var_os("PC_AGENT_DATA") {
        let p = PathBuf::from(custom);
        if p.is_absolute() {
            return p;
        }
    }
    std::env::var_os("LOCALAPPDATA")
        .map(PathBuf::from)
        .map(|l| l.join("PC Steuerung"))
        .unwrap_or_else(|| PathBuf::from("."))
}

fn load_credentials() -> Option<Credentials> {
    let path = data_dir().join("credentials.json");
    let text = fs::read_to_string(path).ok()?;
    serde_json::from_str(&text).ok()
}

/// Best-effort-Log in `<Datenordner>\mini-agent.log`.
fn log(message: &str) {
    let stamp = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0);
    let line = format!("[{stamp}] {message}\n");
    let dir = data_dir();
    let _ = fs::create_dir_all(&dir);
    if let Ok(mut file) = fs::OpenOptions::new()
        .create(true)
        .append(true)
        .open(dir.join("mini-agent.log"))
    {
        let _ = file.write_all(line.as_bytes());
    }
    eprintln!("{line}");
}

fn is_local(addr: &str) -> bool {
    addr == "localhost"
        || addr
            .parse::<IpAddr>()
            .map(|ip| ip.is_loopback())
            .unwrap_or(false)
}

fn main_port() -> u16 {
    let path = data_dir().join("desktop-settings.json");
    let legacy_install = ["credentials.json", "device.json", "token.json"]
        .iter()
        .any(|name| data_dir().join(name).exists());
    resolve_main_port(path.exists(), legacy_install, &desktop_settings())
}

fn resolve_main_port(settings_exist: bool, legacy_install: bool, settings: &DesktopSettingsFile) -> u16 {
    settings.main_port.filter(|port| *port > 0).unwrap_or(if settings_exist || legacy_install { 8000 } else { NEW_MAIN_PORT })
}

fn main_running() -> bool {
    main_running_with_port(main_port())
}

fn main_running_with_port(port: u16) -> bool {
    // Eine offene TCP-Verbindung allein kann ein fremder Dienst sein. Den
    // Agenten nur bei passender Statusantwort als laufend behandeln.
    if let Ok(mut stream) = TcpStream::connect_timeout(
        &SocketAddr::from(([127, 0, 0, 1], port)),
        Duration::from_millis(250),
    ) {
        let _ = stream.set_read_timeout(Some(Duration::from_millis(250)));
        if stream.write_all(b"GET /status HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n").is_ok() {
            let mut response = String::new();
            if stream.read_to_string(&mut response).is_ok() && is_main_response(&response) {
                return true;
            }
        }
    }
    process_exists("pc-agent.exe")
}

fn is_main_response(response: &str) -> bool {
    response.starts_with("HTTP/1.1 200")
        && response.contains("\"pending_shutdown\"")
        && response.contains("\"device_name\"")
}

/// Kurzer Cache fuer den teuren Ping-Check (TCP /status bzw. tasklist).
/// `/mini/start-main` und `/mini/stop-main` nutzen weiter den ungecachten
/// Check und leeren den Cache nach Erfolg.
static MAIN_RUNNING_CACHE: Mutex<Option<(Instant, u16, bool)>> = Mutex::new(None);

fn main_running_cached(port: u16) -> bool {
    if let Ok(guard) = MAIN_RUNNING_CACHE.lock() {
        if let Some((at, cached_port, running)) = *guard {
            if cached_port == port && at.elapsed() < MAIN_PING_CACHE {
                return running;
            }
        }
    }
    let running = main_running_with_port(port);
    if let Ok(mut guard) = MAIN_RUNNING_CACHE.lock() {
        *guard = Some((Instant::now(), port, running));
    }
    running
}

fn invalidate_main_running_cache() {
    if let Ok(mut guard) = MAIN_RUNNING_CACHE.lock() {
        *guard = None;
    }
}

#[cfg(windows)]
fn process_exists(image: &str) -> bool {
    use std::os::windows::process::CommandExt;
    const CREATE_NO_WINDOW: u32 = 0x0800_0000;
    let filter = format!("IMAGENAME eq {image}");
    Command::new("tasklist")
        .args(["/FI", &filter, "/NH", "/FO", "CSV"])
        .creation_flags(CREATE_NO_WINDOW)
        .output()
        .map(|out| {
            String::from_utf8_lossy(&out.stdout)
                .to_ascii_lowercase()
                .contains(&image.to_ascii_lowercase())
        })
        .unwrap_or(false)
}

#[cfg(not(windows))]
fn process_exists(_image: &str) -> bool {
    false
}

fn mini_port() -> u16 {
    std::env::var("PC_AGENT_MINI_PORT")
        .ok()
        .and_then(|value| value.trim().parse::<u16>().ok())
        .filter(|port| *port != 0)
        .unwrap_or(PORT)
}

/// Bind-Adresse des Mini-Agenten: Env `PC_AGENT_MINI_BIND` hat Vorrang, sonst
/// entscheidet `MiniLan` aus `desktop-settings.json` (Standard nur localhost).
fn resolve_mini_bind(env_value: Option<&str>, settings: &DesktopSettingsFile) -> String {
    if let Some(value) = env_value {
        let trimmed = value.trim();
        if !trimmed.is_empty() {
            return if trimmed.eq_ignore_ascii_case("localhost")
                || trimmed.parse::<IpAddr>().is_ok()
            {
                trimmed.to_string()
            } else {
                log(&format!(
                    "Ungueltige PC_AGENT_MINI_BIND '{trimmed}', nutze 127.0.0.1"
                ));
                "127.0.0.1".to_string()
            };
        }
    }
    if settings.mini_lan {
        "0.0.0.0".to_string()
    } else {
        "127.0.0.1".to_string()
    }
}

/// Bind-Adresse des Mini-Agenten (Standard nur localhost).
fn mini_bind() -> String {
    let env_value = std::env::var("PC_AGENT_MINI_BIND").ok();
    resolve_mini_bind(env_value.as_deref(), &desktop_settings())
}

/// Bind-Adresse im Dienstmodus: allein `MiniLan` aus `desktop-settings.json`
/// (der Dienst laeuft als SYSTEM; `PC_AGENT_MINI_BIND` gilt nur im Konsolenmodus).
fn service_bind(settings: &DesktopSettingsFile) -> String {
    if settings.mini_lan {
        "0.0.0.0".to_string()
    } else {
        "127.0.0.1".to_string()
    }
}

/// Bind-Aufloesung je Betriebsart (testbar): Dienst ignoriert Env-Overrides,
/// damit die Checkbox der Desktop-App ohne Adminrechte wirksam ist.
#[cfg(test)]
fn resolve_mini_bind_for_mode(
    service_mode: bool,
    env_value: Option<&str>,
    settings: &DesktopSettingsFile,
) -> String {
    if service_mode {
        service_bind(settings)
    } else {
        resolve_mini_bind(env_value, settings)
    }
}

/// Fuehrt Umgebungsvariablen zusammen: Overrides ersetzen vorhandene Eintraege
/// ohne Ruecksicht auf Gross-/Kleinschreibung; Ergebnis ist nach Namen sortiert
/// (wie von Windows fuer Umgebungsbloecke erwartet).
fn merge_environment(
    base: Vec<(String, String)>,
    overrides: &[(String, String)],
) -> Vec<(String, String)> {
    let mut merged: Vec<(String, String)> = Vec::with_capacity(base.len() + overrides.len());
    for (key, value) in base {
        match overrides
            .iter()
            .find(|(override_key, _)| override_key.eq_ignore_ascii_case(&key))
        {
            Some((_, override_value)) => merged.push((key, override_value.clone())),
            None => merged.push((key, value)),
        }
    }
    for (key, value) in overrides {
        if !merged
            .iter()
            .any(|(existing, _)| existing.eq_ignore_ascii_case(key))
        {
            merged.push((key.clone(), value.clone()));
        }
    }
    merged.sort_by_key(|(key, _)| key.to_ascii_uppercase());
    merged
}

/// Baut einen UTF-16-Umgebungsblock (`K=V\0...\0\0`) fuer CreateProcessAsUserW.
fn build_environment_block(pairs: &[(String, String)]) -> Vec<u16> {
    let mut block = Vec::new();
    for (key, value) in pairs {
        block.extend(format!("{key}={value}").encode_utf16());
        block.push(0);
    }
    if block.is_empty() {
        block.push(0);
    }
    block.push(0);
    block
}

/// Liest einen Umgebungsblock (fuer Tests und als Gegenstueck zu
/// `build_environment_block`); Eintraege ohne Namen (`=C:=...`) werden ignoriert.
#[cfg(test)]
fn parse_environment_block(block: &[u16]) -> Vec<(String, String)> {
    let mut pairs = Vec::new();
    let mut start = 0usize;
    while start < block.len() {
        if block[start] == 0 {
            break;
        }
        let mut end = start;
        while end < block.len() && block[end] != 0 {
            end += 1;
        }
        let entry = String::from_utf16_lossy(&block[start..end]);
        if let Some((key, value)) = entry.split_once('=') {
            if !key.is_empty() {
                pairs.push((key.to_string(), value.to_string()));
            }
        }
        start = end + 1;
    }
    pairs
}

/// `pc-agent.exe` nutzt den Datenordner des Benutzers (`%LOCALAPPDATA%\PC Steuerung`).
/// Weicht der konfigurierte Dienst-Datenordner davon ab, wird er als
/// `PC_AGENT_DATA` mitgegeben, damit Mini-Agent und Agent dieselben Dateien sehen.
fn agent_data_override(configured: &Path, user_local_appdata: Option<&str>) -> Option<String> {
    let expected = user_local_appdata
        .map(str::trim)
        .filter(|value| !value.is_empty())
        .map(|local| Path::new(local).join("PC Steuerung"));
    match expected {
        Some(expected)
            if configured
                .as_os_str()
                .eq_ignore_ascii_case(expected.as_os_str()) =>
        {
            None
        }
        _ => Some(configured.to_string_lossy().into_owned()),
    }
}

/// Dekodiert `%XX` (und `+` als Leerzeichen) in Query-Werten; ohne externe
/// Crate, kaputte Sequenzen bleiben unveraendert.
fn url_decode(value: &str) -> String {
    let bytes = value.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut index = 0usize;
    while index < bytes.len() {
        match bytes[index] {
            b'%' if index + 2 < bytes.len() => {
                match (hex_digit(bytes[index + 1]), hex_digit(bytes[index + 2])) {
                    (Some(hi), Some(lo)) => {
                        out.push(hi * 16 + lo);
                        index += 3;
                    }
                    _ => {
                        out.push(bytes[index]);
                        index += 1;
                    }
                }
            }
            b'+' => {
                out.push(b' ');
                index += 1;
            }
            byte => {
                out.push(byte);
                index += 1;
            }
        }
    }
    String::from_utf8_lossy(&out).into_owned()
}

/// Wie der Haupt-Agent: gueltige IP oder `localhost`, sonst Standard.
/// Query-Werte kommen URL-kodiert an (Desktop sendet `bind=%3A%3A1` fuer `::1`).
/// Ungueltige Werte fallen bewusst auf Loopback zurueck, nie auf `0.0.0.0`.
fn parse_bind(value: &str) -> String {
    let decoded = url_decode(value);
    let trimmed = decoded.trim();
    if trimmed.eq_ignore_ascii_case("localhost") || trimmed.parse::<IpAddr>().is_ok() {
        trimmed.to_string()
    } else {
        "127.0.0.1".to_string()
    }
}

fn parse_enabled(value: &str) -> Option<bool> {
    match value.trim().to_ascii_lowercase().as_str() {
        "1" | "true" | "yes" | "on" => Some(true),
        "0" | "false" | "no" | "off" => Some(false),
        _ => None,
    }
}

fn main_exe() -> Option<PathBuf> {
    let exe_dir = std::env::current_exe()
        .ok()
        .and_then(|p| p.parent().map(PathBuf::from))
        .unwrap_or_else(|| PathBuf::from("."));
    let candidates = [exe_dir.join("pc-agent.exe"), exe_dir.join("pc-agent")];
    candidates.into_iter().find(|path| path.exists())
}

#[derive(Debug, Clone, PartialEq, Eq)]
enum StartError {
    /// Vor der Windows-Anmeldung gibt es keine interaktive Benutzersitzung -> HTTP 409.
    NoUserSession(String),
    Other(String),
}

impl StartError {
    fn detail(&self) -> &str {
        match self {
            StartError::NoUserSession(detail) | StartError::Other(detail) => detail,
        }
    }
}

fn start_main(bind: Option<&str>, webui: Option<bool>) -> Result<bool, StartError> {
    if main_running() {
        return Ok(false);
    }
    let Some(exe) = main_exe() else {
        return Err(StartError::Other(
            "pc-agent.exe wurde neben pc-mini-agent.exe nicht gefunden.".to_string(),
        ));
    };

    let port = main_port();
    let mut overrides: Vec<(String, String)> =
        vec![("PC_AGENT_PORT".to_string(), port.to_string())];
    // Bind-Adresse: Parameter hat Vorrang, sonst die Einstellung der
    // Desktop-App, sonst der Agent-Default (0.0.0.0).
    let bind_setting = bind
        .map(|value| value.trim().to_string())
        .filter(|value| !value.is_empty())
        .or_else(|| {
            let from_settings = desktop_settings().bind_address;
            if from_settings.trim().is_empty() {
                None
            } else {
                Some(from_settings)
            }
        });
    if let Some(bind) = bind_setting.as_deref() {
        overrides.push(("PC_AGENT_BIND".to_string(), parse_bind(bind)));
    }
    // Web-UI: Der Agent liest seinen eigenen, gespeicherten Zustand
    // (`webui.json`). Service-Start/-Stop schaltet die Web-UI deshalb nicht um;
    // `?webui=` bleibt nur ein ausdruecklicher Override.
    if let Some(webui) = webui {
        overrides.push((
            "PC_AGENT_WEBUI".to_string(),
            if webui { "1" } else { "0" }.to_string(),
        ));
    }

    if SERVICE_MODE.load(Ordering::SeqCst) {
        return launch_in_user_session(&exe, &overrides);
    }

    let mut cmd = Command::new(&exe);
    for (key, value) in &overrides {
        cmd.env(key, value);
    }
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        cmd.creation_flags(CREATE_NO_WINDOW);
    }
    cmd.spawn()
        .map(|_| true)
        .map_err(|error| {
            StartError::Other(format!("pc-agent.exe konnte nicht starten: {error}"))
        })
}

#[cfg(not(windows))]
fn launch_in_user_session(
    _exe: &Path,
    _overrides: &[(String, String)],
) -> Result<bool, StartError> {
    Err(StartError::Other(
        "Der Dienstmodus wird nur unter Windows unterstuetzt.".to_string(),
    ))
}

/// Startet `pc-agent.exe` als angemeldeten Benutzer in dessen interaktiver
/// Sitzung (`winsta0\default`), mit Benutzer-Umgebung und ohne Konsolenfenster.
#[cfg(windows)]
fn launch_in_user_session(
    exe: &Path,
    overrides: &[(String, String)],
) -> Result<bool, StartError> {
    use std::ffi::c_void;
    use windows_sys::Win32::Foundation::{CloseHandle, HANDLE};
    use windows_sys::Win32::System::Environment::{CreateEnvironmentBlock, DestroyEnvironmentBlock};
    use windows_sys::Win32::System::RemoteDesktop::WTSQueryUserToken;
    use windows_sys::Win32::System::Threading::{
        CreateProcessAsUserW, CREATE_NO_WINDOW, CREATE_UNICODE_ENVIRONMENT, PROCESS_INFORMATION,
        STARTUPINFOW,
    };

    let no_user = || {
        StartError::NoUserSession(
            "Kein angemeldeter Benutzer: pc-agent.exe kann erst nach der Windows-Anmeldung gestartet werden."
                .to_string(),
        )
    };
    let Some(session_id) = active_console_session() else {
        return Err(no_user());
    };

    unsafe {
        let mut token: HANDLE = std::ptr::null_mut();
        if WTSQueryUserToken(session_id, &mut token) == 0 {
            return Err(no_user());
        }

        // Benutzer-Umgebung (LOCALAPPDATA, USERPROFILE, HKCU-Hive usw.) holen,
        // in einen eigenen Block mit unseren Overrides umbauen und den
        // Originalblock sofort wieder freigeben.
        let mut user_env: *mut c_void = std::ptr::null_mut();
        let env_ok = CreateEnvironmentBlock(&mut user_env, token, 0) != 0;
        let base_pairs = if env_ok && !user_env.is_null() {
            read_environment_block(user_env)
        } else {
            Vec::new()
        };
        if env_ok && !user_env.is_null() {
            DestroyEnvironmentBlock(user_env);
        }

        let mut all_overrides: Vec<(String, String)> = overrides.to_vec();
        let local_appdata = base_pairs
            .iter()
            .find(|(key, _)| key.eq_ignore_ascii_case("LOCALAPPDATA"))
            .map(|(_, value)| value.as_str());
        if let Some(data_dir) = DATA_DIR_OVERRIDE.get() {
            if let Some(value) = agent_data_override(data_dir, local_appdata) {
                all_overrides.push(("PC_AGENT_DATA".to_string(), value));
            }
        }
        let merged = merge_environment(base_pairs, &all_overrides);
        let mut env_block = build_environment_block(&merged);

        let wide = |text: &str| -> Vec<u16> {
            text.encode_utf16().chain(std::iter::once(0)).collect()
        };
        let exe_text = exe.to_string_lossy();
        let app_name = wide(&exe_text);
        let mut cmd_line = wide(&format!("\"{exe_text}\""));
        let work_dir = wide(&exe.parent().unwrap_or_else(|| Path::new(".")).to_string_lossy());
        let desktop = wide("winsta0\\default");

        let mut startup: STARTUPINFOW = std::mem::zeroed();
        startup.cb = std::mem::size_of::<STARTUPINFOW>() as u32;
        startup.lpDesktop = desktop.as_ptr() as *mut u16;
        let mut process: PROCESS_INFORMATION = std::mem::zeroed();

        let created = CreateProcessAsUserW(
            token,
            app_name.as_ptr(),
            cmd_line.as_mut_ptr(),
            std::ptr::null(),
            std::ptr::null(),
            0,
            CREATE_NO_WINDOW | CREATE_UNICODE_ENVIRONMENT,
            env_block.as_mut_ptr() as *const c_void,
            work_dir.as_ptr(),
            &startup,
            &mut process,
        );
        let last_error = if created == 0 {
            Some(std::io::Error::last_os_error())
        } else {
            None
        };
        if created != 0 {
            CloseHandle(process.hThread);
            CloseHandle(process.hProcess);
        }
        CloseHandle(token);
        match last_error {
            Some(error) => Err(StartError::Other(format!(
                "pc-agent.exe konnte nicht in der Benutzersitzung gestartet werden: {error}"
            ))),
            None => Ok(true),
        }
    }
}

/// Liest einen von `CreateEnvironmentBlock` gelieferten UTF-16-Block.
#[cfg(windows)]
unsafe fn read_environment_block(block: *const std::ffi::c_void) -> Vec<(String, String)> {
    let mut pairs = Vec::new();
    let mut cursor = block as *const u16;
    loop {
        if *cursor == 0 {
            break;
        }
        let mut len = 0usize;
        while *cursor.add(len) != 0 {
            len += 1;
        }
        let entry = String::from_utf16_lossy(std::slice::from_raw_parts(cursor, len));
        if let Some((key, value)) = entry.split_once('=') {
            if !key.is_empty() {
                pairs.push((key.to_string(), value.to_string()));
            }
        }
        cursor = cursor.add(len + 1);
    }
    pairs
}

/// Aktive Konsolensitzung mit angemeldetem Benutzer (vor dem Login `None`).
#[cfg(windows)]
fn active_console_session() -> Option<u32> {
    use windows_sys::Win32::Foundation::CloseHandle;
    use windows_sys::Win32::System::RemoteDesktop::{
        WTSGetActiveConsoleSessionId, WTSQueryUserToken,
    };
    let session_id = unsafe { WTSGetActiveConsoleSessionId() };
    if session_id == u32::MAX || session_id == 0 {
        return None;
    }
    unsafe {
        let mut token: *mut std::ffi::c_void = std::ptr::null_mut();
        if WTSQueryUserToken(session_id, &mut token) == 0 {
            return None;
        }
        CloseHandle(token);
    }
    Some(session_id)
}

/// Liest einen REG_SZ-Wert unter `HKLM\SOFTWARE\PC Steuerung`.
#[cfg(windows)]
fn read_registry_value(name: &str) -> Option<String> {
    use windows_sys::Win32::System::Registry::{
        RegCloseKey, RegOpenKeyExW, RegQueryValueExW, HKEY, HKEY_LOCAL_MACHINE, KEY_READ,
        KEY_WOW64_64KEY, REG_SZ,
    };
    let subkey: Vec<u16> = "SOFTWARE\\PC Steuerung"
        .encode_utf16()
        .chain(std::iter::once(0))
        .collect();
    let value_name: Vec<u16> = name.encode_utf16().chain(std::iter::once(0)).collect();
    unsafe {
        let mut key: HKEY = std::ptr::null_mut();
        if RegOpenKeyExW(
            HKEY_LOCAL_MACHINE,
            subkey.as_ptr(),
            0,
            KEY_READ | KEY_WOW64_64KEY,
            &mut key,
        ) != 0
        {
            return None;
        }
        let mut kind: u32 = 0;
        let mut size: u32 = 0;
        let mut status = RegQueryValueExW(
            key,
            value_name.as_ptr(),
            std::ptr::null(),
            &mut kind,
            std::ptr::null_mut(),
            &mut size,
        );
        if status != 0 || kind != REG_SZ || size == 0 || size > 64 * 1024 {
            RegCloseKey(key);
            return None;
        }
        let mut buffer = vec![0u8; size as usize];
        status = RegQueryValueExW(
            key,
            value_name.as_ptr(),
            std::ptr::null(),
            &mut kind,
            buffer.as_mut_ptr(),
            &mut size,
        );
        RegCloseKey(key);
        if status != 0 || kind != REG_SZ {
            return None;
        }
        let words: Vec<u16> = buffer
            .as_chunks::<2>()
            .0
            .iter()
            .map(|pair| u16::from_le_bytes(*pair))
            .collect();
        let len = words
            .iter()
            .position(|&word| word == 0)
            .unwrap_or(words.len());
        Some(String::from_utf16_lossy(&words[..len]))
    }
}

fn load_service_config() -> Result<ServiceConfig, String> {
    #[cfg(windows)]
    {
        parse_service_config(
            read_registry_value("DataDir").as_deref(),
            read_registry_value("User").as_deref(),
        )
    }
    #[cfg(not(windows))]
    {
        Err("Der Dienstmodus wird nur unter Windows unterstuetzt.".to_string())
    }
}

fn stop_main() -> Result<bool, String> {
    if !main_running() {
        return Ok(false);
    }
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        let status = Command::new("taskkill")
            .args(["/IM", "pc-agent.exe", "/F"])
            .creation_flags(CREATE_NO_WINDOW)
            .status()
            .map_err(|error| format!("taskkill fehlgeschlagen: {error}"))?;
        if status.success() {
            Ok(true)
        } else {
            Err("pc-agent.exe liess sich nicht beenden.".to_string())
        }
    }
    #[cfg(not(windows))]
    {
        Err("stop-main wird nur unter Windows unterstuetzt.".to_string())
    }
}

/// Sendet ein Magic Packet an `255.255.255.255:<port>` (oder `PC_WOL_BROADCAST`).
fn send_magic_packet(mac: &str, port: u16) -> Result<(), String> {
    let parts: Vec<&str> = mac.split([':', '-']).collect();
    if parts.len() != 6 {
        return Err("MAC muss aus sechs Hex-Gruppen bestehen.".to_string());
    }
    let mut target = [0u8; 6];
    for (index, part) in parts.iter().enumerate() {
        target[index] = u8::from_str_radix(part, 16)
            .map_err(|_| format!("Ungueltiges MAC-Byte '{part}'."))?;
    }
    let mut packet = vec![0xFFu8; 6];
    for _ in 0..16 {
        packet.extend_from_slice(&target);
    }
    let broadcast = std::env::var("PC_WOL_BROADCAST")
        .ok()
        .and_then(|value| value.trim().parse::<IpAddr>().ok())
        .unwrap_or(IpAddr::from([255, 255, 255, 255]));
    let socket = std::net::UdpSocket::bind(("0.0.0.0", 0))
        .map_err(|error| format!("UDP-Socket: {error}"))?;
    socket
        .set_broadcast(true)
        .map_err(|error| format!("Broadcast aktivieren: {error}"))?;
    socket
        .send_to(&packet, SocketAddr::new(broadcast, port))
        .map_err(|error| format!("Magic Packet senden: {error}"))?;
    Ok(())
}

// ---------------- Sensorhelfer (Luefter/Temperaturen) ----------------

/// Sensorhelfer neben dem Mini-Agenten (gibt JSON-Zeilen von LibreHardwareMonitor aus).
const SENSOR_HELPER: &str = "pc-sensors.exe";
/// So alt darf die letzte Zeile des Sensorhelfers hoechstens sein.
const SENSOR_CACHE_FRESH: Duration = Duration::from_secs(15);
/// Zeit, die der erste Aufruf auf den Start des Helfers wartet.
const SENSOR_FIRST_WAIT: Duration = Duration::from_millis(2500);
/// Mehr Zeichen nimmt der Mini-Agent vom Helfer nicht an.
const SENSOR_LINE_LIMIT: usize = 64 * 1024;

struct SensorHelper {
    child: Option<Child>,
    latest: Option<(String, Instant)>,
    last_error: Option<String>,
}

fn sensor_helper() -> &'static Mutex<SensorHelper> {
    static HELPER: OnceLock<Mutex<SensorHelper>> = OnceLock::new();
    HELPER.get_or_init(|| {
        Mutex::new(SensorHelper {
            child: None,
            latest: None,
            last_error: None,
        })
    })
}

/// Pfad einer Datei neben `pc-mini-agent.exe` (mit und ohne `.exe`).
fn helper_exe(name: &str) -> Option<PathBuf> {
    let exe_dir = std::env::current_exe()
        .ok()
        .and_then(|p| p.parent().map(PathBuf::from))
        .unwrap_or_else(|| PathBuf::from("."));
    let candidates = [
        exe_dir.join(name),
        exe_dir.join(name.trim_end_matches(".exe")),
    ];
    candidates.into_iter().find(|path| path.exists())
}

/// Startet `pc-sensors.exe` einmalig als dauerhaften Kindprozess und liest
/// dessen JSON-Zeilen in den Zwischenspeicher. Der Helfer oeffnet LHM nur einmal
/// und aktualisiert alle 2 s; so kostet eine Abfrage keine Prozessstarts.
fn ensure_sensor_helper(guard: &mut SensorHelper, exe: &Path) -> Result<(), String> {
    if let Some(child) = guard.child.as_mut() {
        match child.try_wait() {
            Ok(None) => return Ok(()),
            _ => guard.child = None,
        }
    }
    let mut command = Command::new(exe);
    command
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped());
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        command.creation_flags(CREATE_NO_WINDOW);
    }
    let mut child = command
        .spawn()
        .map_err(|error| format!("Sensorhelfer nicht startbar: {error}"))?;
    if let Some(stdout) = child.stdout.take() {
        let _ = std::thread::Builder::new()
            .name("sensor-helper-out".to_string())
            .spawn(move || {
                for line in BufReader::new(stdout).lines().map_while(Result::ok) {
                    let trimmed = line.trim();
                    if trimmed.len() >= 2
                        && trimmed.len() <= SENSOR_LINE_LIMIT
                        && trimmed.starts_with('{')
                    {
                        let mut state = sensor_helper().lock().unwrap_or_else(|e| e.into_inner());
                        state.latest = Some((trimmed.to_string(), Instant::now()));
                        state.last_error = None;
                    }
                }
                let mut state = sensor_helper().lock().unwrap_or_else(|e| e.into_inner());
                if let Some(child) = state.child.as_mut() {
                    if matches!(child.try_wait(), Ok(Some(_))) {
                        state.child = None;
                    }
                }
                log("Sensorhelfer beendet");
            });
    }
    if let Some(stderr) = child.stderr.take() {
        let _ = std::thread::Builder::new()
            .name("sensor-helper-err".to_string())
            .spawn(move || {
                for line in BufReader::new(stderr).lines().map_while(Result::ok) {
                    let detail = line.trim().chars().take(200).collect::<String>();
                    if !detail.is_empty() {
                        let mut state = sensor_helper().lock().unwrap_or_else(|e| e.into_inner());
                        state.last_error = Some(format!("Sensorhelfer: {detail}"));
                        log(&format!("Sensorhelfer-Fehler: {detail}"));
                    }
                }
            });
    }
    guard.child = Some(child);
    guard.last_error = None;
    log(&format!("Sensorhelfer gestartet: {}", exe.display()));
    Ok(())
}

/// Beendet den Sensorhelfer (z. B. beim Stoppen des Dienstes).
fn stop_sensor_helper() {
    let mut guard = sensor_helper().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(mut child) = guard.child.take() {
        let _ = child.kill();
        let _ = child.wait();
    }
    guard.latest = None;
}

fn sensors_status_error(detail: &str) -> (&'static str, String) {
    (
        "503 Service Unavailable",
        serde_json::json!({ "detail": detail }).to_string(),
    )
}

/// Liefert die letzte frische Helferzeile oder wartet beim ersten Aufruf kurz
/// auf den Start (LHM braucht ~1 s).
fn sensors_response() -> (&'static str, String) {
    let Some(helper) = helper_exe(SENSOR_HELPER) else {
        return sensors_status_error("Sensorhelfer pc-sensors.exe fehlt neben pc-mini-agent.exe");
    };
    let deadline = Instant::now() + SENSOR_FIRST_WAIT;
    loop {
        let mut error: Option<String> = None;
        {
            let mut guard = sensor_helper().lock().unwrap_or_else(|e| e.into_inner());
            if let Some((body, at)) = guard.latest.as_ref() {
                if at.elapsed() < SENSOR_CACHE_FRESH {
                    return ("200 OK", body.clone());
                }
            }
            if let Err(err) = ensure_sensor_helper(&mut guard, &helper) {
                error = Some(err);
            }
            if let Some((body, at)) = guard.latest.as_ref() {
                if at.elapsed() < SENSOR_CACHE_FRESH {
                    return ("200 OK", body.clone());
                }
            }
            if error.is_none() {
                error = guard.last_error.clone();
                if error.is_none() && guard.child.is_none() {
                    error = Some("Sensorhelfer liefert keine Werte".to_string());
                }
            }
        }
        if let Some(detail) = error {
            return sensors_status_error(&detail);
        }
        if Instant::now() >= deadline {
            return sensors_status_error("Sensorwerte werden noch ermittelt");
        }
        std::thread::sleep(Duration::from_millis(25));
    }
}

fn handle_client(mut stream: TcpStream) {
    let _ = stream.set_read_timeout(Some(Duration::from_secs(5)));
    let peer_ip = stream.peer_addr().ok().map(|a| a.ip());
    let peer = peer_ip.map(|ip| ip.to_string()).unwrap_or_default();
    let local = is_local(&peer);
    let Ok(reader_stream) = stream.try_clone() else {
        return;
    };
    let mut reader = BufReader::new(reader_stream);
    // Schon beim Lesen begrenzen: zu lange Zeilen kosten hoechstens das Limit.
    let request_line = match read_line_limited(&mut reader, MAX_REQUEST_LINE_BYTES) {
        Ok(Some(line)) => line,
        _ => return,
    };
    if request_line.is_empty() {
        return;
    }
    let parts: Vec<&str> = request_line.split_whitespace().collect();
    if parts.len() < 2 {
        return;
    }
    let method = parts[0].to_string();
    let raw_target = parts[1];
    let (path, query) = match raw_target.split_once('?') {
        Some((path, query)) => (path, parse_query(query)),
        None => (raw_target, HashMap::new()),
    };

    let mut headers = HashMap::new();
    let mut header_lines = 0usize;
    let mut header_bytes = 0usize;
    loop {
        let remaining = MAX_HEADER_BYTES.saturating_sub(header_bytes);
        if remaining == 0 {
            return;
        }
        let line = match read_line_limited(&mut reader, remaining) {
            Ok(Some(line)) => line,
            // Zu lange/ungueltige Kopfzeile oder Lesefehler: ohne Antwort schliessen.
            _ => return,
        };
        if line == "\r\n" || line == "\n" || line.is_empty() {
            break;
        }
        header_lines += 1;
        header_bytes = header_bytes.saturating_add(line.len());
        if header_lines > MAX_HEADER_LINES || header_bytes > MAX_HEADER_BYTES {
            // Zu viele/zu grosse Kopfzeilen: Verbindung ohne Antwort schliessen.
            return;
        }
        if let Some((key, value)) = line.trim_end_matches(['\r', '\n']).split_once(':') {
            headers.insert(key.trim().to_lowercase(), value.trim().to_string());
        }
    }

    // Body wird nicht ausgewertet, aber begrenzt gelesen, damit der Client
    // nicht auf eine geschlossene Verbindung wartet.
    if let Some(length) = headers
        .get("content-length")
        .and_then(|value| value.parse::<usize>().ok())
    {
        let mut buffer = vec![0u8; length.min(MAX_BODY)];
        let _ = reader.read_exact(&mut buffer);
    }

    let csrf_ok = headers
        .get(CSRF_HEADER)
        .map(|value| value == "1")
        .unwrap_or(false);
    let auth_header = headers
        .get("authorization")
        .cloned()
        .unwrap_or_default();

    let (status, body) = route(&method, path, local, &auth_header, csrf_ok, &query, peer_ip);
    let response = format!(
        "HTTP/1.1 {status}\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
        body.len(),
        body
    );
    let _ = stream.write_all(response.as_bytes());
}

fn parse_query(query: &str) -> HashMap<String, String> {
    let mut out = HashMap::new();
    for pair in query.split('&') {
        let (key, value) = match pair.split_once('=') {
            Some((key, value)) => (key, value),
            None => (pair, ""),
        };
        let key = url_decode(key);
        if !key.is_empty() {
            out.insert(key, url_decode(value));
        }
    }
    out
}

/// Fehlversuche je IP (fuer Remote-Basic-Auth). Lokale Aufrufe sind befreit.
fn auth_failures() -> &'static Mutex<HashMap<IpAddr, (u32, Instant)>> {
    static AUTH_FAILURES: OnceLock<Mutex<HashMap<IpAddr, (u32, Instant)>>> = OnceLock::new();
    AUTH_FAILURES.get_or_init(|| Mutex::new(HashMap::new()))
}

/// Ist die IP nach zu vielen Fehlversuchen gerade gesperrt?
fn auth_blocked(failures: &HashMap<IpAddr, (u32, Instant)>, ip: IpAddr, now: Instant) -> bool {
    failures.get(&ip).is_some_and(|(count, last)| {
        *count >= AUTH_MAX_FAILURES && now.saturating_duration_since(*last) < AUTH_LOCK
    })
}

/// Zaehlt einen Fehlversuch; nach Ablauf der Sperre beginnt der Zaehler neu.
fn record_auth_failure(failures: &mut HashMap<IpAddr, (u32, Instant)>, ip: IpAddr, now: Instant) {
    let entry = failures.entry(ip).or_insert((0, now));
    if now.saturating_duration_since(entry.1) >= AUTH_LOCK {
        *entry = (0, now);
    }
    entry.0 = entry.0.saturating_add(1);
    entry.1 = now;
    // ponytail: einfache Map ohne Ablauf-Job; alte Eintraege fliegen bei
    // Gelegenheit raus, wenn die Map ungewoehnlich gross wird.
    if failures.len() > 1024 {
        failures.retain(|_, (_, last)| now.saturating_duration_since(*last) < AUTH_LOCK);
    }
}

/// Schreibende Aufrufe: localhost braucht CSRF, remote eine Admin-Anmeldung.
/// Remote gilt zusaetzlich ein einfaches Rate-Limit je IP gegen PBKDF2-Bruteforce.
fn authorized(local: bool, csrf_ok: bool, auth_header: &str, peer: Option<IpAddr>) -> bool {
    if local {
        return csrf_ok;
    }
    let Some(ip) = peer else {
        return false;
    };
    let now = Instant::now();
    {
        let mut failures = auth_failures().lock().unwrap_or_else(|e| e.into_inner());
        if auth_blocked(&failures, ip, now) {
            return false;
        }
        // Versuch VOR dem teuren PBKDF2 zaehlen, damit parallele Anfragen das
        // Limit nicht umgehen koennen; bei Erfolg wird der Eintrag geloescht.
        record_auth_failure(&mut failures, ip, now);
    }
    let ok = load_credentials()
        .filter(Credentials::is_usable)
        .and_then(|credentials| check_basic_role(&credentials, auth_header))
        .map(|role| is_admin(&role))
        .unwrap_or(false);
    if ok {
        let mut failures = auth_failures().lock().unwrap_or_else(|e| e.into_inner());
        failures.remove(&ip);
    }
    ok
}

/// Gleichzeitige Verbindungen begrenzen; der Guard gibt den Platz beim Drop frei.
static ACTIVE_CONNECTIONS: AtomicUsize = AtomicUsize::new(0);

struct ConnectionGuard;

impl Drop for ConnectionGuard {
    fn drop(&mut self) {
        ACTIVE_CONNECTIONS.fetch_sub(1, Ordering::SeqCst);
    }
}

fn acquire_connection() -> Option<ConnectionGuard> {
    let mut current = ACTIVE_CONNECTIONS.load(Ordering::SeqCst);
    loop {
        if current >= MAX_CONNECTIONS {
            return None;
        }
        match ACTIVE_CONNECTIONS.compare_exchange(
            current,
            current + 1,
            Ordering::SeqCst,
            Ordering::SeqCst,
        ) {
            Ok(_) => return Some(ConnectionGuard),
            Err(actual) => current = actual,
        }
    }
}

fn reject_busy(mut stream: TcpStream) {
    const BODY: &str = r#"{"detail":"zu viele gleichzeitige Verbindungen"}"#;
    let response = format!(
        "HTTP/1.1 503 Service Unavailable\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
        BODY.len(),
        BODY
    );
    let _ = stream.set_write_timeout(Some(Duration::from_secs(1)));
    let _ = stream.write_all(response.as_bytes());
}

/// Startet einen Verbindungs-Thread, sofern das Verbindungslimit es erlaubt.
fn spawn_client(stream: TcpStream) {
    let Some(guard) = acquire_connection() else {
        reject_busy(stream);
        return;
    };
    let _ = std::thread::Builder::new()
        .name("mini-http".to_string())
        .spawn(move || {
            let _guard = guard;
            handle_client(stream);
        });
}

/// Liest eine Zeile bis `\n`, hoechstens `max` Bytes. `Ok(None)` = Zeile zu
/// lang oder kein gueltiges UTF-8 (Aufrufer schliesst die Verbindung),
/// `Ok(Some(""))` = EOF.
fn read_line_limited<R: BufRead>(reader: &mut R, max: usize) -> std::io::Result<Option<String>> {
    let mut buffer = Vec::new();
    {
        let mut limited = Read::take(&mut *reader, max as u64 + 1);
        limited.read_until(b'\n', &mut buffer)?;
    }
    if buffer.is_empty() {
        return Ok(Some(String::new()));
    }
    if buffer.len() > max {
        return Ok(None);
    }
    Ok(String::from_utf8(buffer).ok())
}

fn route(
    method: &str,
    path: &str,
    local: bool,
    auth_header: &str,
    csrf_ok: bool,
    query: &HashMap<String, String>,
    peer: Option<IpAddr>,
) -> (&'static str, String) {
    match (method, path) {
        ("GET", "/mini/ping") => {
            let (last_stop_seconds, last_stop_remote) = last_stop_fields();
            let port = main_port();
            let body = format!(
                r#"{{"app":"pc-steuerung-mini","version":"{}","main_running":{},"main_port":{},"last_stop_seconds":{},"last_stop_remote":{},"service":{}}}"#,
                env!("CARGO_PKG_VERSION"),
                main_running_cached(port),
                port,
                last_stop_seconds,
                last_stop_remote,
                SERVICE_MODE.load(Ordering::SeqCst)
            );
            ("200 OK", body)
        }
        ("GET", "/mini/sensors") => {
            if !local {
                return (
                    "403 Forbidden",
                    r#"{"detail":"nur lokal erlaubt"}"#.to_string(),
                );
            }
            sensors_response()
        }
        ("POST", "/mini/start-main") => {
            if !authorized(local, csrf_ok, auth_header, peer) {
                return ("403 Forbidden", r#"{"detail":"nicht erlaubt"}"#.to_string());
            }
            let bind = query.get("bind").map(String::as_str);
            let webui = query.get("webui").and_then(|value| parse_enabled(value));
            match start_main(bind, webui) {
                Ok(started) => {
                    invalidate_main_running_cache();
                    log(&format!("start-main: gestartet={started}"));
                    (
                        "200 OK",
                        format!(
                            r#"{{"ok":true,"started":{started},"already_running":{}}}"#,
                            !started
                        ),
                    )
                }
                Err(StartError::NoUserSession(detail)) => (
                    "409 Conflict",
                    serde_json::json!({
                        "ok": false,
                        "started": false,
                        "detail": detail
                    })
                    .to_string(),
                ),
                Err(StartError::Other(error)) => (
                    "500 Internal Server Error",
                    serde_json::json!({ "detail": error }).to_string(),
                ),
            }
        }
        ("POST", "/mini/stop-main") => {
            if !authorized(local, csrf_ok, auth_header, peer) {
                return ("403 Forbidden", r#"{"detail":"nicht erlaubt"}"#.to_string());
            }
            match stop_main() {
                Ok(stopped) => {
                    if stopped {
                        record_stop(!local);
                    }
                    invalidate_main_running_cache();
                    log(&format!(
                        "stop-main: beendet={stopped} remote={}",
                        !local
                    ));
                    ("200 OK", format!(r#"{{"ok":true,"stopped":{stopped}}}"#))
                }
                Err(error) => (
                    "500 Internal Server Error",
                    serde_json::json!({ "detail": error }).to_string(),
                ),
            }
        }
        ("POST", "/wake") => {
            if !authorized(local, csrf_ok, auth_header, peer) {
                return ("403 Forbidden", r#"{"detail":"nicht erlaubt"}"#.to_string());
            }
            let Some(mac) = query.get("mac") else {
                return ("400 Bad Request", r#"{"detail":"mac fehlt"}"#.to_string());
            };
            let port = query
                .get("port")
                .and_then(|value| value.parse::<u16>().ok())
                .unwrap_or(9);
            match send_magic_packet(mac, port) {
                Ok(()) => {
                    log(&format!("wake: {mac} port={port}"));
                    (
                        "200 OK",
                        serde_json::json!({ "ok": true, "mac": mac, "port": port }).to_string(),
                    )
                }
                Err(error) => (
                    "400 Bad Request",
                    serde_json::json!({ "detail": error }).to_string(),
                ),
            }
        }
        _ => ("404 Not Found", r#"{"detail":"not found"}"#.to_string()),
    }
}

/// Meldet den Dienststatus an den SCM (Start-, Stop-Pending, Running, Stopped).
#[cfg(windows)]
fn report_service_status(state: u32, controls: u32, checkpoint: u32, wait_hint: u32) {
    use windows_sys::Win32::System::Services::{
        SetServiceStatus, SERVICE_STATUS, SERVICE_WIN32_OWN_PROCESS,
    };
    let handle = SERVICE_STATUS_HANDLE.load(Ordering::SeqCst);
    if handle.is_null() {
        return;
    }
    let status = SERVICE_STATUS {
        dwServiceType: SERVICE_WIN32_OWN_PROCESS,
        dwCurrentState: state,
        dwControlsAccepted: controls,
        dwWin32ExitCode: 0,
        dwServiceSpecificExitCode: 0,
        dwCheckPoint: checkpoint,
        dwWaitHint: wait_hint,
    };
    unsafe {
        SetServiceStatus(handle, &status);
    }
}

/// SCM-Anbindung des Dienstes `pc-mini-agent` (nur Windows).
#[cfg(windows)]
mod service {
    use super::*;
    use std::ffi::c_void;
    use windows_sys::Win32::System::Services::*;

    const SERVICE_NAME: &str = "pc-mini-agent";
    const SERVICE_DISPLAY_NAME: &str = "PC Steuerung Mini-Agent";

    unsafe extern "system" fn control_handler(
        control: u32,
        _event_type: u32,
        _event_data: *mut c_void,
        _context: *mut c_void,
    ) -> u32 {
        match control {
            SERVICE_CONTROL_STOP | SERVICE_CONTROL_SHUTDOWN => {
                SERVICE_STOP_FLAG.store(true, Ordering::SeqCst);
                0
            }
            _ => 0,
        }
    }

    unsafe extern "system" fn service_main(_argc: u32, _argv: *mut *mut u16) {
        let name: Vec<u16> = SERVICE_NAME
            .encode_utf16()
            .chain(std::iter::once(0))
            .collect();
        let handle = RegisterServiceCtrlHandlerExW(
            name.as_ptr(),
            Some(control_handler),
            std::ptr::null(),
        );
        if handle.is_null() {
            return;
        }
        SERVICE_STATUS_HANDLE.store(handle, Ordering::SeqCst);
        SERVICE_STOP_FLAG.store(false, Ordering::SeqCst);
        report_service_status(SERVICE_START_PENDING, 0, 1, 5000);

        match load_service_config() {
            Ok(config) => {
                let _ = DATA_DIR_OVERRIDE.set(config.data_dir.clone());
                SERVICE_MODE.store(true, Ordering::SeqCst);
                log(&format!(
                    "Mini-Agent-Dienst startet (Anzeigename '{SERVICE_DISPLAY_NAME}', Datenordner {}, konfigurierter Benutzer '{}')",
                    config.data_dir.display(),
                    config.user
                ));
            }
            Err(error) => {
                // Kein konfigurierter Datenordner: Ersatz-Log unter ProgramData,
                // damit der Fehler nicht im Nirwana verschwindet.
                let fallback = std::env::var_os("PROGRAMDATA")
                    .map(PathBuf::from)
                    .unwrap_or_else(|| PathBuf::from("."))
                    .join("PC Steuerung");
                let _ = DATA_DIR_OVERRIDE.set(fallback);
                log(&format!("Mini-Agent-Dienst kann nicht starten: {error}"));
                report_service_status(SERVICE_STOPPED, 0, 0, 0);
                return;
            }
        }

        report_service_status(
            SERVICE_RUNNING,
            SERVICE_ACCEPT_STOP | SERVICE_ACCEPT_SHUTDOWN,
            0,
            0,
        );
        run_service_worker();
        report_service_status(SERVICE_STOPPED, 0, 0, 0);
    }

    /// Blockiert bis der Dienst beendet wird; `StartServiceCtrlDispatcherW`
    /// liefert hierher zurueck, sobald der SCM den Dienst stoppt.
    pub fn run() {
        let name: Vec<u16> = SERVICE_NAME
            .encode_utf16()
            .chain(std::iter::once(0))
            .collect();
        let table = [
            SERVICE_TABLE_ENTRYW {
                lpServiceName: name.as_ptr() as *mut u16,
                lpServiceProc: Some(service_main),
            },
            SERVICE_TABLE_ENTRYW {
                lpServiceName: std::ptr::null_mut(),
                lpServiceProc: None,
            },
        ];
        unsafe {
            StartServiceCtrlDispatcherW(table.as_ptr());
        }
    }
}

/// Dienstschleife: beobachtet `desktop-settings.json` (MiniLan -> Rebind),
/// nimmt HTTP-Verbindungen an und startet pc-agent bei neuer Anmeldung einmalig.
#[cfg(windows)]
fn run_service_worker() {
    use windows_sys::Win32::System::Services::SERVICE_STOP_PENDING;

    let port = PORT;
    let mut listener: Option<TcpListener> = None;
    let mut bound_bind: Option<String> = None;
    let mut settings_stamp: Option<Option<SystemTime>> = None;
    let mut settings = DesktopSettingsFile::default();
    let mut last_bind_error: Option<String> = None;
    let mut logon = LogonTracker::default();
    let mut settings_retry_at: Option<Instant> = None;
    let mut session_checked_at: Option<Instant> = None;
    let mut cached_session: Option<u32> = None;

    while !SERVICE_STOP_FLAG.load(Ordering::SeqCst) {
        // Einstellungen beobachten (mtime): die Desktop-App schreibt als
        // normaler Benutzer, der Dienst uebernimmt ohne Neustart.
        let path = data_dir().join("desktop-settings.json");
        let mtime = fs::metadata(&path)
            .and_then(|meta| meta.modified())
            .ok();
        let retry_due = settings_retry_at
            .map(|at| Instant::now() >= at)
            .unwrap_or(true);
        if settings_stamp != Some(mtime) && retry_due {
            // Halb geschriebene/kurzzeitig gesperrte Datei nicht als Defaults
            // deuten: bei Lesefehler bleibt der letzte gueltige Stand. Der
            // mtime-Stempel wird erst NACH erfolgreichem Lesen uebernommen,
            // damit es (hoechstens 1x pro Sekunde) erneut versucht wird.
            match fs::read_to_string(&path) {
                Ok(text) => {
                    if let Ok(parsed) = serde_json::from_str::<DesktopSettingsFile>(&text) {
                        settings = parsed;
                        settings_stamp = Some(mtime);
                        settings_retry_at = None;
                    } else {
                        settings_retry_at = Some(Instant::now() + Duration::from_secs(1));
                    }
                }
                Err(_) if !path.exists() => {
                    settings = DesktopSettingsFile::default();
                    settings_stamp = Some(mtime);
                    settings_retry_at = None;
                }
                Err(_) => {
                    settings_retry_at = Some(Instant::now() + Duration::from_secs(1));
                }
            }
        }

        // Listener passend zu MiniLan binden; bei Wechsel alten Listener droppen.
        let desired = service_bind(&settings);
        if bound_bind.as_deref() != Some(desired.as_str()) {
            listener = None;
            bound_bind = None;
            match TcpListener::bind((desired.as_str(), port)) {
                Ok(bound) => {
                    let _ = bound.set_nonblocking(true);
                    log(&format!(
                        "Mini-Agent-Dienst laeuft auf http://{desired}:{port}"
                    ));
                    listener = Some(bound);
                    bound_bind = Some(desired);
                    last_bind_error = None;
                }
                Err(error) => {
                    let message = format!(
                        "Mini-Agent-Dienst konnte {desired}:{port} nicht binden ({error})"
                    );
                    if last_bind_error.as_deref() != Some(message.as_str()) {
                        log(&message);
                        last_bind_error = Some(message);
                    }
                }
            }
        }

        if let Some(bound) = listener.as_ref() {
            loop {
                match bound.accept() {
                    Ok((stream, _)) => {
                        let _ = stream.set_nonblocking(false);
                        spawn_client(stream);
                    }
                    Err(error) if error.kind() == std::io::ErrorKind::WouldBlock => break,
                    Err(_) => break,
                }
            }
        }

        // Anmeldung beobachten: genau einmal je neu angemeldeter Sitzung.
        // `active_console_session` fragt das Benutzer-Token ab
        // (WTSQueryUserToken); deshalb hoechstens einmal pro Sekunde pruefen.
        if session_checked_at
            .map(|at| at.elapsed() >= Duration::from_secs(1))
            .unwrap_or(true)
        {
            cached_session = active_console_session();
            session_checked_at = Some(Instant::now());
        }
        match cached_session {
            Some(session_id) => {
                if logon.update(Some(session_id)) && settings.service_auto_start {
                    match start_main(None, None) {
                        Ok(started) => log(&format!(
                            "Autostart (Sitzung {session_id}): Service {}",
                            if started { "gestartet" } else { "lief bereits" }
                        )),
                        Err(error) => log(&format!(
                            "Autostart (Sitzung {session_id}) nicht moeglich: {}",
                            error.detail()
                        )),
                    }
                }
            }
            None => {
                logon.update(None);
            }
        }

        // 100 ms statt 25 ms: deutlich weniger Wakeups; HTTP-Anfragen warten
        // hoechstens 100 ms auf Annahme.
        std::thread::sleep(Duration::from_millis(100));
    }
    report_service_status(SERVICE_STOP_PENDING, 0, 1, 5000);
    stop_sensor_helper();
    drop(listener);
    log("Mini-Agent-Dienst gestoppt");
}

/// Bisheriger Konsolen-/Benutzerprozess (Entwicklung, Notfall, Portable).
fn run_console() {
    let port = mini_port();
    let bind = mini_bind();
    let listener = match TcpListener::bind((bind.as_str(), port)) {
        Ok(listener) => listener,
        Err(error) => {
            // Port belegt = ein Mini-Agent laeuft bereits. Kein harter Fehler.
            log(&format!(
                "Mini-Agent konnte {bind}:{port} nicht binden ({error}); laeuft bereits?"
            ));
            return;
        }
    };
    log(&format!("Mini-Agent laeuft auf http://{bind}:{port}"));
    // Service-Autostart bei der Windows-Anmeldung: einmalig beim eigenen Start,
    // nicht periodisch. Ein bewusst gestoppter Service bleibt so gestoppt.
    if desktop_settings().service_auto_start {
        match start_main(None, None) {
            Ok(started) => log(&format!(
                "Autostart: Service {}",
                if started { "gestartet" } else { "lief bereits" }
            )),
            Err(error) => log(&format!("Autostart fehlgeschlagen: {}", error.detail())),
        }
    }
    for stream in listener.incoming().flatten() {
        spawn_client(stream);
    }
}

fn main() {
    match parse_run_mode(std::env::args().skip(1)) {
        RunMode::Service => {
            #[cfg(windows)]
            {
                service::run();
            }
            #[cfg(not(windows))]
            {
                log("Der Dienstmodus (--service) wird nur unter Windows unterstuetzt.");
            }
        }
        RunMode::Console => run_console(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hex_decode_works() {
        assert_eq!(hex_decode("00ff"), Some(vec![0, 255]));
        assert_eq!(hex_decode("abc"), None);
    }

    #[test]
    fn credentials_default_role() {
        let c: Credentials =
            serde_json::from_str(r#"{"user":"u","salt":"00","hash":"11"}"#).unwrap();
        assert_eq!(c.role(), "admin");
    }

    #[test]
    fn only_admin_is_allowed() {
        assert!(is_admin("admin"));
        assert!(is_admin("ADMIN"));
        assert!(!is_admin("viewer"));
        assert!(!is_admin(""));
    }

    #[test]
    fn bind_query_is_validated() {
        assert_eq!(parse_bind("127.0.0.1"), "127.0.0.1");
        assert_eq!(parse_bind("localhost"), "localhost");
        // Desktop sendet IPv6-Loopback URL-kodiert; ungueltig faellt nie auf 0.0.0.0.
        assert_eq!(parse_bind("%3A%3A1"), "::1");
        assert_eq!(parse_bind("kaputt"), "127.0.0.1");
        let query = parse_query("bind=%3A%3A1&webui=0");
        assert_eq!(query.get("bind").map(String::as_str), Some("::1"));
        assert_eq!(query.get("webui").map(String::as_str), Some("0"));
        assert_eq!(parse_enabled("false"), Some(false));
        assert_eq!(parse_enabled("1"), Some(true));
        assert_eq!(parse_enabled("vielleicht"), None);
    }

    #[test]
    fn lesen_begrenzt_zeilen_auf_das_limit() {
        // Request-Zeile laenger als das Limit -> None, ohne weiterzulesen.
        let mut reader = BufReader::new(&b"GET / HTTP/1.1\r\n"[..]);
        assert_eq!(read_line_limited(&mut reader, 8).unwrap(), None);

        let mut reader = BufReader::new(&b"GET / HTTP/1.1\r\nrest"[..]);
        let line = read_line_limited(&mut reader, 16).unwrap().unwrap();
        assert_eq!(line, "GET / HTTP/1.1\r\n");

        // EOF und ungueltiges UTF-8.
        let mut reader = BufReader::new(&b""[..]);
        assert_eq!(read_line_limited(&mut reader, 16).unwrap().as_deref(), Some(""));
        let mut reader = BufReader::new(&b"\xff\xfe\r\n"[..]);
        assert_eq!(read_line_limited(&mut reader, 16).unwrap(), None);
    }

    #[test]
    fn auth_rate_limit_sperrt_nach_fuenf_fehlversuchen_kurz() {
        let ip: IpAddr = "192.168.1.50".parse().unwrap();
        let other: IpAddr = "192.168.1.51".parse().unwrap();
        let start = Instant::now();
        let mut failures = HashMap::new();
        for _ in 0..AUTH_MAX_FAILURES {
            assert!(!auth_blocked(&failures, ip, start));
            record_auth_failure(&mut failures, ip, start);
        }
        assert!(auth_blocked(&failures, ip, start));
        assert!(!auth_blocked(&failures, other, start));
        assert!(auth_blocked(&failures, ip, start + Duration::from_secs(29)));
        assert!(!auth_blocked(&failures, ip, start + Duration::from_secs(30)));
        // Nach Ablauf beginnt der Zaehler neu: ein Fehlversuch sperrt nicht sofort.
        record_auth_failure(&mut failures, ip, start + Duration::from_secs(30));
        assert!(!auth_blocked(&failures, ip, start + Duration::from_secs(30)));
        assert_eq!(failures.get(&ip).map(|(count, _)| *count), Some(1));
    }

    #[test]
    fn desktop_settings_werden_gelesen() {
        let settings = parse_desktop_settings(
            r#"{"AutoStart":true,"MiniAgentAutoStart":true,"WebUiEnabled":true,"BindAddress":"192.168.1.50","MiniLan":true,"ServiceAutoStart":true,"MainPort":47821}"#,
        );
        assert_eq!(settings.main_port, Some(47821));
        assert_eq!(settings.bind_address, "192.168.1.50");
        assert!(settings.mini_lan);
        assert!(settings.service_auto_start);

        // Kaputte/leere Datei -> Defaults (nur localhost, kein Autostart).
        let broken = parse_desktop_settings("kein json");
        assert!(!broken.mini_lan);
        assert!(!broken.service_auto_start);
        assert!(broken.bind_address.is_empty());
        assert_eq!(resolve_main_port(false, false, &broken), 47821);
        assert_eq!(resolve_main_port(false, true, &broken), 8000);
        assert_eq!(resolve_main_port(true, false, &broken), 8000);
        assert_eq!(resolve_main_port(true, false, &settings), 47821);
    }

    #[test]
    fn mini_port_probe_ignores_unrelated_listener() {
        assert!(is_main_response("HTTP/1.1 200 OK\r\n\r\n{\"pending_shutdown\":0,\"device_name\":\"PC\"}"));
        assert!(!is_main_response("HTTP/1.1 200 OK\r\n\r\n{\"app\":\"pc-steuerung-mini\"}"));
        assert!(!is_main_response("HTTP/1.1 404 Not Found\r\n\r\n{}"));
    }

    #[test]
    fn mini_bind_nutzt_env_dann_lan_schalter() {
        let local = DesktopSettingsFile::default();
        let lan = DesktopSettingsFile {
            mini_lan: true,
            ..Default::default()
        };
        assert_eq!(resolve_mini_bind(None, &local), "127.0.0.1");
        assert_eq!(resolve_mini_bind(None, &lan), "0.0.0.0");
        // Env hat Vorrang vor dem LAN-Schalter.
        assert_eq!(resolve_mini_bind(Some("127.0.0.1"), &lan), "127.0.0.1");
        assert_eq!(resolve_mini_bind(Some("kaputt"), &lan), "127.0.0.1");
    }

    #[test]
    fn magic_packet_rejects_bad_mac() {
        assert!(send_magic_packet("AA:BB:CC", 9).is_err());
        assert!(send_magic_packet("AA:BB:CC:DD:EE:ZZ", 9).is_err());
    }

    #[test]
    fn sensors_endpunkt_ist_nur_lokal() {
        let (status, _) = route(
            "GET",
            "/mini/sensors",
            false,
            "",
            false,
            &HashMap::new(),
            Some("192.168.1.50".parse().unwrap()),
        );
        assert_eq!(status, "403 Forbidden");
    }

    #[test]
    fn sensors_endpunkt_ohne_helfer_meldet_503() {
        // Neben der Test-EXE liegt kein pc-sensors.exe: ehrlich 503 statt Absturz.
        if helper_exe(SENSOR_HELPER).is_some() {
            return;
        }
        let (status, body) = route(
            "GET",
            "/mini/sensors",
            true,
            "",
            false,
            &HashMap::new(),
            Some("127.0.0.1".parse().unwrap()),
        );
        assert_eq!(status, "503 Service Unavailable");
        assert!(body.contains("pc-sensors.exe"));
    }

    #[test]
    fn run_mode_erkennt_service_schalter() {
        assert_eq!(parse_run_mode(Vec::<String>::new()), RunMode::Console);
        assert_eq!(
            parse_run_mode(["--service".to_string()]),
            RunMode::Service
        );
        assert_eq!(
            parse_run_mode(["--service".to_string(), "--foo".to_string()]),
            RunMode::Service
        );
        assert_eq!(
            parse_run_mode(["--servicex".to_string()]),
            RunMode::Console
        );
    }

    #[test]
    fn service_config_braucht_absoluten_datenordner() {
        let config = parse_service_config(
            Some(r"C:\Users\egeta\AppData\Local\PC Steuerung"),
            Some(r"PC-01\egeta"),
        )
        .unwrap();
        assert_eq!(
            config.data_dir,
            PathBuf::from(r"C:\Users\egeta\AppData\Local\PC Steuerung")
        );
        assert_eq!(config.user, r"PC-01\egeta");

        assert!(parse_service_config(None, Some("u")).is_err());
        assert!(parse_service_config(Some("   "), Some("u")).is_err());
        assert!(parse_service_config(Some(r"relativ\PC Steuerung"), Some("u")).is_err());

        // Benutzer ist optional (Start nutzt die aktive Sitzung).
        let without_user = parse_service_config(Some(r"C:\data"), None).unwrap();
        assert_eq!(without_user.user, "");
    }

    #[test]
    fn logon_tracker_meldet_neue_anmeldung_genau_einmal() {
        let mut tracker = LogonTracker::default();
        assert!(!tracker.update(None));
        // Vor dem Login: keine Sitzung.
        assert!(!tracker.update(None));
        // Erste Anmeldung in Sitzung 1.
        assert!(tracker.update(Some(1)));
        assert!(!tracker.update(Some(1)));
        assert!(!tracker.update(Some(1)));
        // Logoff, dann neue Anmeldung.
        assert!(!tracker.update(None));
        assert!(tracker.update(Some(1)));
        assert!(!tracker.update(Some(1)));
        // Benutzerwechsel (andere Sitzung).
        assert!(tracker.update(Some(2)));
        assert!(!tracker.update(Some(2)));
    }

    #[test]
    fn service_bind_ignoriert_env_und_folgt_minilan() {
        let local = DesktopSettingsFile::default();
        let lan = DesktopSettingsFile {
            mini_lan: true,
            ..Default::default()
        };
        assert_eq!(service_bind(&local), "127.0.0.1");
        assert_eq!(service_bind(&lan), "0.0.0.0");
        // Im Dienstmodus gewinnt MiniLan, im Konsolenmodus weiter der Env-Override.
        assert_eq!(
            resolve_mini_bind_for_mode(true, Some("0.0.0.0"), &local),
            "127.0.0.1"
        );
        assert_eq!(
            resolve_mini_bind_for_mode(true, Some("127.0.0.1"), &lan),
            "0.0.0.0"
        );
        assert_eq!(
            resolve_mini_bind_for_mode(false, Some("127.0.0.1"), &lan),
            "127.0.0.1"
        );
    }

    #[test]
    fn loopback_erkennt_ipv4_und_ipv6() {
        assert!(is_local("127.0.0.1"));
        assert!(is_local("::1"));
        assert!(is_local("localhost"));
        assert!(is_local("127.0.0.2"));
        assert!(!is_local("192.168.1.20"));
        assert!(!is_local("::ffff:192.168.1.20"));
        assert!(!is_local(""));
    }

    #[test]
    fn umgebungsblock_merge_und_roundtrip() {
        let base = vec![
            ("LOCALAPPDATA".to_string(), r"C:\Users\u\AppData\Local".to_string()),
            ("PATH".to_string(), r"C:\Windows".to_string()),
        ];
        let overrides = vec![
            ("localappdata".to_string(), r"C:\Anders".to_string()),
            ("PC_AGENT_PORT".to_string(), "47821".to_string()),
        ];
        let merged = merge_environment(base, &overrides);
        assert_eq!(
            merged
                .iter()
                .find(|(key, _)| key.eq_ignore_ascii_case("LOCALAPPDATA"))
                .map(|(_, value)| value.as_str()),
            Some(r"C:\Anders")
        );
        assert_eq!(
            merged
                .iter()
                .filter(|(key, _)| key.eq_ignore_ascii_case("localappdata"))
                .count(),
            1
        );
        assert!(merged
            .windows(2)
            .all(|pair| pair[0].0.to_ascii_uppercase() <= pair[1].0.to_ascii_uppercase()));

        let block = build_environment_block(&merged);
        assert_eq!(block.last(), Some(&0));
        assert_eq!(block[block.len() - 2], 0);
        let parsed = parse_environment_block(&block);
        assert_eq!(parsed, merged);

        // Leerer Block bleibt gueltig (nur doppelte Null).
        assert_eq!(build_environment_block(&[]), vec![0, 0]);
    }

    #[test]
    fn agent_data_override_nur_bei_abweichendem_pfad() {
        let configured = Path::new(r"C:\Users\egeta\AppData\Local\PC Steuerung");
        assert_eq!(
            agent_data_override(configured, Some(r"C:\Users\egeta\AppData\Local")),
            None
        );
        // Gross-/Kleinschreibung egal.
        assert_eq!(
            agent_data_override(configured, Some(r"c:\users\EGETA\appdata\local")),
            None
        );
        // Anderer Benutzer oder eigenes Verzeichnis -> PC_AGENT_DATA mitgeben.
        assert_eq!(
            agent_data_override(configured, Some(r"C:\Users\anderer\AppData\Local")).as_deref(),
            Some(r"C:\Users\egeta\AppData\Local\PC Steuerung")
        );
        assert_eq!(
            agent_data_override(configured, None).as_deref(),
            Some(r"C:\Users\egeta\AppData\Local\PC Steuerung")
        );
    }
}
