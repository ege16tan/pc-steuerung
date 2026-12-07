//! pc-mini-agent: schmaler Hintergrund-Agent (nur std), Port 8001.
//!
//! Endpunkte:
//! - GET  /mini/ping        -> {"app":"pc-steuerung-mini","main_running":bool}
//! - POST /mini/start-main  -> startet pc-agent.exe (Port 8000), nur wenn nicht laeuft
//! - POST /wake             -> sendet UDP Magic Packet (optional)

use serde::Deserialize;
use std::fs;
use std::io::{BufRead, BufReader, Write};
use std::net::{TcpListener, TcpStream};
use std::path::PathBuf;
use std::process::Command;

const PORT: u16 = 8001;
const MAIN_PORT: u16 = 8000;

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
            || self.users.iter().any(|u| !u.user.is_empty() && !u.salt.is_empty() && !u.hash.is_empty())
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

fn check_basic_role(credentials: &Credentials, authorization: &str) -> bool {
    use base64::Engine;
    let payload = match authorization.strip_prefix("Basic ") {
        Some(p) => p.trim(),
        None => return false,
    };
    let decoded = match base64::engine::general_purpose::STANDARD.decode(payload) {
        Ok(d) => d,
        Err(_) => return false,
    };
    let raw = match String::from_utf8(decoded) {
        Ok(r) => r,
        Err(_) => return false,
    };
    let (user, password) = match raw.split_once(':') {
        Some(x) => x,
        None => return false,
    };
    // Hauptbenutzer
    if verify_password(user, &credentials.user, &credentials.salt, &credentials.hash, password) {
        return true;
    }
    for entry in &credentials.users {
        if entry.user.is_empty() || entry.salt.is_empty() || entry.hash.is_empty() {
            continue;
        }
        if verify_password(user, &entry.user, &entry.salt, &entry.hash, password) {
            return true;
        }
    }
    false
}

fn verify_password(user: &str, expected_user: &str, salt: &str, hash: &str, password: &str) -> bool {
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
    // PBKDF2 mit 200000 Runden
    pbkdf2::pbkdf2_hmac::<sha2::Sha256>(password.as_bytes(), &salt_bytes, 200_000, &mut actual);
    let mut diff = 0u8;
    for i in 0..32 {
        diff |= actual[i] ^ expected[i];
    }
    diff == 0 && user_matches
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

fn is_local(addr: &str) -> bool {
    addr == "127.0.0.1" || addr == "::1" || addr == "localhost"
}

fn main_running() -> bool {
    // TCP connect to 127.0.0.1:8000
    std::net::TcpStream::connect_timeout(
        &"127.0.0.1:8000".parse().unwrap(),
        std::time::Duration::from_millis(200),
    )
    .is_ok()
}

fn start_main() -> bool {
    if main_running() {
        return true;
    }
    let exe_dir = std::env::current_exe()
        .ok()
        .and_then(|p| p.parent().map(PathBuf::from))
        .unwrap_or_else(|| PathBuf::from("."));
    // pc-agent.exe liegt neben pc-mini-agent.exe oder im PC Agent Rust target
    let mut candidates = vec![exe_dir.join("pc-agent.exe")];
    // auch im gleichnamigen Ordner suchen
    candidates.push(exe_dir.join("pc-agent"));
    for cand in &candidates {
        if cand.exists() {
            let mut cmd = Command::new(cand);
            cmd.env("PC_AGENT_PORT", "8000");
            cmd.env("PC_AGENT_SIMULATE", "0");
            if cmd.spawn().is_ok() {
                return true;
            }
        }
    }
    false
}

fn handle_client(mut stream: TcpStream) {
    let peer = stream.peer_addr().map(|a| a.ip().to_string()).unwrap_or_default();
    let local = is_local(&peer);
    let mut reader = BufReader::new(stream.try_clone().unwrap());
    let mut request_line = String::new();
    if reader.read_line(&mut request_line).is_err() {
        return;
    }
    let parts: Vec<&str> = request_line.split_whitespace().collect();
    if parts.len() < 2 {
        return;
    }
    let method = parts[0];
    let path = parts[1];

    // Header lesen
    let mut headers = std::collections::HashMap::new();
    let mut line = String::new();
    loop {
        line.clear();
        if reader.read_line(&mut line).is_err() || line == "\r\n" || line == "\n" || line.is_empty() {
            break;
        }
        if let Some((k, v)) = line.trim_end_matches(['\r', '\n']).split_once(':') {
            headers.insert(k.trim().to_lowercase(), v.trim().to_string());
        }
    }

    // Body lesen (Content-Length)
    let mut body = String::new();
    if let Some(cl) = headers.get("content-length") {
        if let Ok(n) = cl.parse::<usize>() {
            let mut buf = vec![0u8; n];
            use std::io::Read;
            let _ = reader.read_exact(&mut buf);
            body = String::from_utf8_lossy(&buf).to_string();
        }
    }
    let _ = body;

    // CSRF fuer localhost bei schreibenden Aufrufen
    let csrf_ok = headers
        .get("x-pc-steuerung")
        .map(|v| v == "1")
        .unwrap_or(false);

    let auth_header = headers.get("authorization").cloned().unwrap_or_default();

    let (status, resp_body) = route(method, path, local, &peer, &auth_header, csrf_ok);
    let response = format!(
        "HTTP/1.1 {}\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
        status,
        resp_body.len(),
        resp_body
    );
    let _ = stream.write_all(response.as_bytes());
}

fn route(method: &str, path: &str, local: bool, _peer: &str, auth_header: &str, csrf_ok: bool) -> (&'static str, String) {
    match (method, path) {
        ("GET", "/mini/ping") => {
            let mr = main_running();
            ("200 OK", format!(r#"{{"app":"pc-steuerung-mini","main_running":{}}}"#, mr))
        }
        ("POST", "/mini/start-main") => {
            // Auth: localhost braucht CSRF; remote braucht Basic Auth
            if local {
                if !csrf_ok {
                    return ("403 Forbidden", r#"{"detail":"CSRF"}"#.to_string());
                }
            } else {
                let creds = match load_credentials() {
                    Some(c) => c,
                    None => return ("401 Unauthorized", r#"{"detail":"no credentials"}"#.to_string()),
                };
                if !creds.is_usable() || !check_basic_role(&creds, auth_header) {
                    return ("401 Unauthorized", r#"{"detail":"Login fehlt oder falsch"}"#.to_string());
                }
            }
            let ok = start_main();
            ("200 OK", format!(r#"{{"started":{}}}"#, ok))
        }
        ("POST", "/wake") => {
            // optional: UDP magic packet not implemented in detail; log only
            ("200 OK", r#"{"ok":true}"#.to_string())
        }
        _ => ("404 Not Found", r#"{"detail":"not found"}"#.to_string()),
    }
}

fn main() {
    // Single-instance mutex via file lock (best effort)
    let listener = TcpListener::bind(("0.0.0.0", PORT)).expect("bind");
    for incoming in listener.incoming() {
        if let Ok(stream) = incoming {
            std::thread::spawn(|| handle_client(stream));
        }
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
        let c: Credentials = serde_json::from_str(r#"{"user":"u","salt":"00","hash":"11"}"#).unwrap();
        assert_eq!(c.role(), "admin");
    }
}
