//! pc-mini-agent: schlanker, dauerhaft laufender Hintergrund-Agent.
//!
//! Er startet den grossen Agenten (`pc-agent.exe`, Port 8000) nur auf
//! Anforderung und bleibt selbst erreichbar, wenn der Service aus ist.
//!
//! Standard: bindet nur an `127.0.0.1:8001` (per `PC_AGENT_MINI_BIND` /
//! `PC_AGENT_MINI_PORT` aenderbar), damit ihn nur der eigene PC bzw. die
//! Desktop-App erreicht.
//!
//! Endpunkte:
//! - `GET  /mini/ping`        -> `{"app":"pc-steuerung-mini","main_running":bool,...}`
//! - `POST /mini/start-main`  -> startet pc-agent.exe (Port 8000); optional
//!   `?bind=0.0.0.0` (ohne `bind` gilt `BindAddress` aus `desktop-settings.json`)
//! - `POST /mini/stop-main`   -> beendet pc-agent.exe
//! - `POST /wake?mac=...`     -> sendet ein UDP-Magic-Packet
//!
//! Die Web-UI hat ihren eigenen, gespeicherten Zustand (`webui.json` des
//! Agenten). Service-Start/Stop fasst sie deshalb nicht an; `?webui=` bleibt
//! nur als ausdruecklicher Override.
//!
//! Autostart: Ist `ServiceAutoStart` in `desktop-settings.json` gesetzt,
//! startet der Mini-Agent beim eigenen Start (Windows-Anmeldung) einmalig
//! pc-agent.exe. Danach gilt wieder: nur auf Anforderung.
//!
//! Schreibende Aufrufe von localhost brauchen `X-PC-Steuerung: 1`, entfernte
//! Aufrufe eine Anmeldung mit Rolle `admin`.

use serde::Deserialize;
use std::collections::HashMap;
use std::fs;
use std::io::{BufRead, BufReader, Read, Write};
use std::net::{IpAddr, SocketAddr, TcpListener, TcpStream};
use std::path::PathBuf;
use std::process::Command;
use std::sync::Mutex;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

/// Ausschnitt aus `desktop-settings.json` der Desktop-App (C# schreibt
/// PascalCase-Namen). Fehlende oder kaputte Datei -> Defaults.
#[derive(Deserialize, Clone, Default, Debug, PartialEq)]
#[serde(default)]
struct DesktopSettingsFile {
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
const MAIN_PORT: u16 = 8000;
const MAX_BODY: usize = 64 * 1024;
/// Obergrenzen fuer Kopfzeilen (Schutz gegen langsame/riesige Header).
const MAX_HEADER_LINES: usize = 64;
const MAX_HEADER_BYTES: usize = 16 * 1024;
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
    addr == "127.0.0.1" || addr == "::1" || addr == "localhost"
}

fn main_running() -> bool {
    // Zuerst der schnelle Port-Test (Standardfall 127.0.0.1:8000). Ist der
    // Agent an eine eigene LAN-IP gebunden, antwortet localhost nicht; dann
    // entscheidet die Prozessliste, damit kein zweiter Agent gestartet wird.
    if TcpStream::connect_timeout(
        &SocketAddr::from(([127, 0, 0, 1], MAIN_PORT)),
        Duration::from_millis(250),
    )
    .is_ok()
    {
        return true;
    }
    process_exists("pc-agent.exe")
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

/// Wie der Haupt-Agent: gueltige IP oder `localhost`, sonst Standard.
fn parse_bind(value: &str) -> String {
    let trimmed = value.trim();
    if trimmed.eq_ignore_ascii_case("localhost") || trimmed.parse::<IpAddr>().is_ok() {
        trimmed.to_string()
    } else {
        "0.0.0.0".to_string()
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

fn start_main(bind: Option<&str>, webui: Option<bool>) -> Result<bool, String> {
    if main_running() {
        return Ok(false);
    }
    let Some(exe) = main_exe() else {
        return Err("pc-agent.exe wurde neben pc-mini-agent.exe nicht gefunden.".to_string());
    };

    let mut cmd = Command::new(exe);
    cmd.env("PC_AGENT_PORT", MAIN_PORT.to_string());
    cmd.env("PC_AGENT_SIMULATE", "0");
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
        cmd.env("PC_AGENT_BIND", parse_bind(bind));
    }
    // Web-UI: Der Agent liest seinen eigenen, gespeicherten Zustand
    // (`webui.json`). Service-Start/-Stop schaltet die Web-UI deshalb nicht um;
    // `?webui=` bleibt nur ein ausdruecklicher Override.
    if let Some(webui) = webui {
        cmd.env("PC_AGENT_WEBUI", if webui { "1" } else { "0" });
    }
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        cmd.creation_flags(CREATE_NO_WINDOW);
    }
    cmd.spawn()
        .map(|_| true)
        .map_err(|error| format!("pc-agent.exe konnte nicht starten: {error}"))
}

fn stop_main() -> Result<bool, String> {
    if !main_running() {
        return Ok(false);
    }
    #[cfg(windows)]
    {
        let status = Command::new("taskkill")
            .args(["/IM", "pc-agent.exe", "/F"])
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

fn handle_client(mut stream: TcpStream) {
    let _ = stream.set_read_timeout(Some(Duration::from_secs(5)));
    let peer = stream
        .peer_addr()
        .map(|a| a.ip().to_string())
        .unwrap_or_default();
    let local = is_local(&peer);
    let Ok(reader_stream) = stream.try_clone() else {
        return;
    };
    let mut reader = BufReader::new(reader_stream);
    let mut request_line = String::new();
    if reader.read_line(&mut request_line).is_err() {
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
    let mut line = String::new();
    let mut header_lines = 0usize;
    let mut header_bytes = 0usize;
    loop {
        line.clear();
        if reader.read_line(&mut line).is_err()
            || line == "\r\n"
            || line == "\n"
            || line.is_empty()
        {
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

    let (status, body) = route(&method, path, local, &auth_header, csrf_ok, &query);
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
        if !key.is_empty() {
            out.insert(key.to_string(), value.to_string());
        }
    }
    out
}

/// Schreibende Aufrufe: localhost braucht CSRF, remote eine Admin-Anmeldung.
fn authorized(local: bool, csrf_ok: bool, auth_header: &str) -> bool {
    if local {
        return csrf_ok;
    }
    let Some(credentials) = load_credentials() else {
        return false;
    };
    if !credentials.is_usable() {
        return false;
    }
    check_basic_role(&credentials, auth_header)
        .map(|role| is_admin(&role))
        .unwrap_or(false)
}

fn route(
    method: &str,
    path: &str,
    local: bool,
    auth_header: &str,
    csrf_ok: bool,
    query: &HashMap<String, String>,
) -> (&'static str, String) {
    match (method, path) {
        ("GET", "/mini/ping") => {
            let (last_stop_seconds, last_stop_remote) = last_stop_fields();
            let body = format!(
                r#"{{"app":"pc-steuerung-mini","version":"{}","main_running":{},"main_port":{},"last_stop_seconds":{},"last_stop_remote":{}}}"#,
                env!("CARGO_PKG_VERSION"),
                main_running(),
                MAIN_PORT,
                last_stop_seconds,
                last_stop_remote
            );
            ("200 OK", body)
        }
        ("POST", "/mini/start-main") => {
            if !authorized(local, csrf_ok, auth_header) {
                return ("403 Forbidden", r#"{"detail":"nicht erlaubt"}"#.to_string());
            }
            let bind = query.get("bind").map(String::as_str);
            let webui = query.get("webui").and_then(|value| parse_enabled(value));
            match start_main(bind, webui) {
                Ok(started) => {
                    log(&format!("start-main: gestartet={started}"));
                    (
                        "200 OK",
                        format!(
                            r#"{{"ok":true,"started":{started},"already_running":{}}}"#,
                            !started
                        ),
                    )
                }
                Err(error) => (
                    "500 Internal Server Error",
                    serde_json::json!({ "detail": error }).to_string(),
                ),
            }
        }
        ("POST", "/mini/stop-main") => {
            if !authorized(local, csrf_ok, auth_header) {
                return ("403 Forbidden", r#"{"detail":"nicht erlaubt"}"#.to_string());
            }
            match stop_main() {
                Ok(stopped) => {
                    if stopped {
                        record_stop(!local);
                    }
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
            if !authorized(local, csrf_ok, auth_header) {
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

fn main() {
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
            Err(error) => log(&format!("Autostart fehlgeschlagen: {error}")),
        }
    }
    for stream in listener.incoming().flatten() {
        std::thread::spawn(move || handle_client(stream));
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
        assert_eq!(parse_bind("kaputt"), "0.0.0.0");
        assert_eq!(parse_enabled("false"), Some(false));
        assert_eq!(parse_enabled("1"), Some(true));
        assert_eq!(parse_enabled("vielleicht"), None);
    }

    #[test]
    fn desktop_settings_werden_gelesen() {
        let settings = parse_desktop_settings(
            r#"{"AutoStart":true,"MiniAgentAutoStart":true,"WebUiEnabled":true,"BindAddress":"192.168.1.50","MiniLan":true,"ServiceAutoStart":true}"#,
        );
        assert_eq!(settings.bind_address, "192.168.1.50");
        assert!(settings.mini_lan);
        assert!(settings.service_auto_start);

        // Kaputte/leere Datei -> Defaults (nur localhost, kein Autostart).
        let broken = parse_desktop_settings("kein json");
        assert!(!broken.mini_lan);
        assert!(!broken.service_auto_start);
        assert!(broken.bind_address.is_empty());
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
}
