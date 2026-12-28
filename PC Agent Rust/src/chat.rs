//! Zugriff auf die DSH-Chatsitzungen: Lesen von der Platte und Senden an die
//! DSH-Host-Bruecke (`POST <DSH_BRIDGE_URL>/prompt`).
//!
//! DSH legt Sitzungen unter `<DSH_HOME>/sessions/<workspace>/<session-id>/`
//! als `session.v4.jsonl.zstd` ab. Hier wird nur gelesen und extrahiert, was
//! die Chat-Kachel braucht: Liste, Titel, sichtbare Textnachrichten. Es wird
//! nie in Sitzungsdateien geschrieben und nie Chat-Inhalt geloggt. Gesendet
//! wird ueber `curl.exe` an die lokale Bruecke; auch dort wird nichts geloggt.

use std::fs::File;
use std::io::{Cursor, Read, Write};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::thread;
use std::time::UNIX_EPOCH;

use ruzstd::decoding::errors::{FrameDecoderError, ReadFrameHeaderError};
use ruzstd::decoding::{FrameDecoder, StreamingDecoder};
use serde::Serialize;
use serde_json::Value;

const SESSION_FILE: &str = "session.v4.jsonl.zstd";
const MAX_LIST: usize = 30;
const TITLE_READ_LIMIT: usize = 15;
const MAX_SESSION_ID_LEN: usize = 128;
const MAX_DECOMPRESSED_BYTES: u64 = 64 * 1024 * 1024;
const MAX_COMPRESSED_BYTES: u64 = 128 * 1024 * 1024;

/// Obergrenze fuer den Nachrichtentext (Zeichen, nicht Bytes).
pub const MAX_TEXT_CHARS: usize = 8000;
/// Standardadresse der DSH-Host-Bruecke, ueberschreibbar per `DSH_BRIDGE_URL`.
pub const DEFAULT_BRIDGE_URL: &str = "http://127.0.0.1:17890";
/// Maximale Laenge eines Bridge-Fehlerdetails in der Antwort.
const MAX_BRIDGE_DETAIL_CHARS: usize = 300;

/// Standard fuer `limit` bei `GET /chat/messages`.
pub const DEFAULT_LIMIT: usize = 80;
/// Obergrenze fuer `limit`.
pub const MAX_LIMIT: usize = 200;

#[derive(Debug, Clone, Serialize, PartialEq, Eq)]
pub struct SessionSummary {
    pub id: String,
    pub workspace: String,
    pub updated_at: u64,
    pub title: String,
}

#[derive(Debug, Clone, Serialize, PartialEq, Eq)]
pub struct SessionInfo {
    pub id: String,
    pub workspace: String,
    pub cwd: String,
    pub title: String,
    pub updated_at: u64,
}

#[derive(Debug, Clone, Serialize, PartialEq, Eq)]
pub struct ChatMessage {
    pub role: String,
    pub text: String,
    pub time: i64,
    pub seq: i64,
}

#[derive(Debug, Clone, Serialize, PartialEq, Eq)]
pub struct SessionMessages {
    pub session: SessionInfo,
    pub messages: Vec<ChatMessage>,
    pub total: usize,
    pub working: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SessionHeader {
    pub cwd: String,
}

/// Fehlerarten der Lese-API. Die Texte sind absichtlich allgemein und
/// enthalten weder Pfade noch Datei- oder Chat-Inhalte.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ChatError {
    NotFound,
    Read,
}

impl ChatError {
    pub fn detail(self) -> &'static str {
        match self {
            ChatError::NotFound => "Sitzung nicht gefunden",
            ChatError::Read => "Sitzung konnte nicht gelesen werden",
        }
    }
}

/// Sitzungs-ID: nur ASCII-Buchstaben, Ziffern, `_` und `-`, max. 128 Zeichen.
pub fn is_valid_session_id(id: &str) -> bool {
    !id.is_empty()
        && id.len() <= MAX_SESSION_ID_LEN
        && id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

/// `limit` auf 1..=200 klemmen (0 wird zu 1, zu grosse Werte zu 200).
pub fn clamp_limit(limit: usize) -> usize {
    limit.clamp(1, MAX_LIMIT)
}

/// Wurzelordner der DSH-Sitzungen: `$DSH_HOME/sessions`, sonst
/// `%USERPROFILE%\.dsh\sessions` (Windows) bzw. `$HOME/.dsh/sessions`.
pub fn sessions_root() -> PathBuf {
    if let Some(home) = std::env::var_os("DSH_HOME").filter(|value| !value.is_empty()) {
        return PathBuf::from(home).join("sessions");
    }
    let user_home = if cfg!(windows) {
        std::env::var_os("USERPROFILE").or_else(|| std::env::var_os("HOME"))
    } else {
        std::env::var_os("HOME").or_else(|| std::env::var_os("USERPROFILE"))
    };
    user_home
        .map(PathBuf::from)
        .unwrap_or_default()
        .join(".dsh")
        .join("sessions")
}

/// Sitzungsliste aus dem Standardordner (max. 30, neueste zuerst).
pub fn list_sessions() -> Vec<SessionSummary> {
    list_sessions_in(&sessions_root())
}

struct FoundSession {
    summary: SessionSummary,
    path: PathBuf,
}

/// Liest die Sitzungsordner unter `root` (dem `sessions`-Ordner) und liefert
/// die neuesten 30 Sitzungen nach Datei-mtime absteigend. Titel werden nur
/// fuer die neuesten 15 gelesen; alle anderen behalten einen leeren Titel.
pub fn list_sessions_in(root: &Path) -> Vec<SessionSummary> {
    let mut found: Vec<FoundSession> = Vec::new();
    let Ok(workspaces) = std::fs::read_dir(root) else {
        return Vec::new();
    };
    for workspace_entry in workspaces.flatten() {
        if !workspace_entry.file_type().map(|t| t.is_dir()).unwrap_or(false) {
            continue;
        }
        let workspace = workspace_entry.file_name().to_string_lossy().into_owned();
        let Ok(sessions) = std::fs::read_dir(workspace_entry.path()) else {
            continue;
        };
        for session_entry in sessions.flatten() {
            if !session_entry.file_type().map(|t| t.is_dir()).unwrap_or(false) {
                continue;
            }
            let id = session_entry.file_name().to_string_lossy().into_owned();
            if !is_valid_session_id(&id) {
                continue;
            }
            let path = session_entry.path().join(SESSION_FILE);
            let Ok(metadata) = std::fs::metadata(&path) else {
                continue;
            };
            if !metadata.is_file() {
                continue;
            }
            let updated_at = metadata
                .modified()
                .ok()
                .and_then(|modified| modified.duration_since(UNIX_EPOCH).ok())
                .map(|duration| u64::try_from(duration.as_millis()).unwrap_or(u64::MAX))
                .unwrap_or(0);
            found.push(FoundSession {
                summary: SessionSummary {
                    id,
                    workspace: workspace.clone(),
                    updated_at,
                    title: String::new(),
                },
                path,
            });
        }
    }
    found.sort_by(|a, b| {
        b.summary
            .updated_at
            .cmp(&a.summary.updated_at)
            .then_with(|| a.summary.id.cmp(&b.summary.id))
    });
    found.truncate(MAX_LIST);
    for (index, session) in found.iter_mut().enumerate() {
        if index >= TITLE_READ_LIMIT {
            break;
        }
        if let Ok(text) = read_session_text(&session.path) {
            session.summary.title = extract_title(&text);
        }
    }
    found.into_iter().map(|session| session.summary).collect()
}

/// Nachrichten einer Sitzung aus dem Standardordner.
pub fn session_messages(id: &str, limit: usize) -> Result<SessionMessages, ChatError> {
    session_messages_in(&sessions_root(), id, limit)
}

/// Nachrichten einer Sitzung unter `root` (dem `sessions`-Ordner). Die Datei
/// wird ausschliesslich ueber die gescannten Sitzungsordner aufgeloest; die
/// uebergebene ID wird nie als Pfad verwendet.
pub fn session_messages_in(
    root: &Path,
    id: &str,
    limit: usize,
) -> Result<SessionMessages, ChatError> {
    if !is_valid_session_id(id) {
        return Err(ChatError::NotFound);
    }
    let limit = clamp_limit(limit);
    let mut best: Option<(u64, String, PathBuf)> = None;
    if let Ok(workspaces) = std::fs::read_dir(root) {
        for workspace_entry in workspaces.flatten() {
            if !workspace_entry.file_type().map(|t| t.is_dir()).unwrap_or(false) {
                continue;
            }
            let workspace = workspace_entry.file_name().to_string_lossy().into_owned();
            let Ok(sessions) = std::fs::read_dir(workspace_entry.path()) else {
                continue;
            };
            for session_entry in sessions.flatten() {
                if !session_entry.file_type().map(|t| t.is_dir()).unwrap_or(false) {
                    continue;
                }
                if session_entry.file_name().to_str() != Some(id) {
                    continue;
                }
                let path = session_entry.path().join(SESSION_FILE);
                let Ok(metadata) = std::fs::metadata(&path) else {
                    continue;
                };
                if !metadata.is_file() {
                    continue;
                }
                let updated_at = metadata
                    .modified()
                    .ok()
                    .and_then(|modified| modified.duration_since(UNIX_EPOCH).ok())
                    .map(|duration| u64::try_from(duration.as_millis()).unwrap_or(u64::MAX))
                    .unwrap_or(0);
                // Bei doppelter ID in mehreren Workspaces gewinnt die neueste Datei.
                let replace = match &best {
                    Some((current, _, _)) => updated_at > *current,
                    None => true,
                };
                if replace {
                    best = Some((updated_at, workspace.clone(), path));
                }
            }
        }
    }
    let Some((updated_at, workspace, path)) = best else {
        return Err(ChatError::NotFound);
    };
    let text = read_session_text(&path)?;
    let header = parse_session_header(&text).ok_or(ChatError::Read)?;
    let title = extract_title(&text);
    let mut messages = extract_messages(&text);
    let working = extract_working(&text);
    let total = messages.len();
    if messages.len() > limit {
        messages.drain(0..total - limit);
    }
    Ok(SessionMessages {
        session: SessionInfo {
            id: id.to_string(),
            workspace,
            cwd: header.cwd,
            title,
            updated_at,
        },
        messages,
        total,
        working,
    })
}

/// Liest und dekomprimiert eine Sitzungsdatei mit Groessenlimit.
///
/// DSH haengt jeden Ereignis-Block als eigenes zstd-Frame an; die Datei ist
/// also eine Folge vieler Frames. `StreamingDecoder` liest nur ein Frame,
/// deshalb wird hier Frame fuer Frame dekomprimiert (inkl. skippbarer Frames).
fn read_session_text(path: &Path) -> Result<String, ChatError> {
    let file = File::open(path).map_err(|_| ChatError::Read)?;
    let mut compressed = Vec::new();
    file.take(MAX_COMPRESSED_BYTES + 1)
        .read_to_end(&mut compressed)
        .map_err(|_| ChatError::Read)?;
    if compressed.len() as u64 > MAX_COMPRESSED_BYTES {
        return Err(ChatError::Read);
    }
    let total = compressed.len() as u64;
    let mut cursor = Cursor::new(compressed.as_slice());
    let mut decoder = FrameDecoder::new();
    let mut output = Vec::new();
    while cursor.position() < total {
        let frame_start = cursor.position();
        let mut stream = match StreamingDecoder::new_with_decoder(&mut cursor, &mut decoder) {
            Ok(stream) => stream,
            Err(FrameDecoderError::ReadFrameHeaderError(ReadFrameHeaderError::SkipFrame {
                length,
                ..
            })) => {
                // Der Header (8 Bytes) ist bereits gelesen; Nutzdaten ueberspringen.
                let next = cursor
                    .position()
                    .checked_add(u64::from(length))
                    .filter(|next| *next <= total)
                    .ok_or(ChatError::Read)?;
                cursor.set_position(next);
                continue;
            }
            Err(_) => return Err(ChatError::Read),
        };
        let room = MAX_DECOMPRESSED_BYTES.saturating_sub(output.len() as u64);
        (&mut stream)
            .take(room + 1)
            .read_to_end(&mut output)
            .map_err(|_| ChatError::Read)?;
        if output.len() as u64 > MAX_DECOMPRESSED_BYTES {
            return Err(ChatError::Read);
        }
        if cursor.position() <= frame_start {
            return Err(ChatError::Read);
        }
    }
    String::from_utf8(output).map_err(|_| ChatError::Read)
}

/// Entfernt `<system-reminder>...</system-reminder>`-Bloecke (nicht-greedy)
/// und trimmt den Rest. Unvollstaendige Bloecke bleiben unveraendert.
pub fn strip_system_reminders(input: &str) -> String {
    const OPEN: &str = "<system-reminder>";
    const CLOSE: &str = "</system-reminder>";
    let mut output = String::with_capacity(input.len());
    let mut rest = input;
    while let Some(start) = rest.find(OPEN) {
        output.push_str(&rest[..start]);
        let after_open = &rest[start + OPEN.len()..];
        match after_open.find(CLOSE) {
            Some(end) => rest = &after_open[end + CLOSE.len()..],
            None => {
                // Kein schliessendes Tag: den Rest unveraendert ausgeben.
                output.push_str(&rest[start..]);
                rest = "";
                break;
            }
        }
    }
    output.push_str(rest);
    output.trim().to_string()
}

fn parse_line(line: &str) -> Option<Value> {
    let trimmed = line.trim();
    if trimmed.is_empty() {
        return None;
    }
    serde_json::from_str::<Value>(trimmed).ok()
}

/// Kopftzeile (`type: "session"`) mit `cwd`; eine vorhandene `id` muss ein
/// String sein. Die erste nicht-leere Zeile muss eine gueltige
/// Sitzungskopfzeile sein, sonst `None`.
pub fn parse_session_header(text: &str) -> Option<SessionHeader> {
    let first = text.lines().find(|line| !line.trim().is_empty())?;
    let value = parse_line(first.trim_start_matches('\u{feff}'))?;
    if value.get("type").and_then(Value::as_str) != Some("session") {
        return None;
    }
    value.get("id").and_then(Value::as_str)?;
    Some(SessionHeader {
        cwd: value
            .get("cwd")
            .and_then(Value::as_str)
            .unwrap_or_default()
            .to_string(),
    })
}

fn title_from_value(value: &Value) -> Option<String> {
    if value.get("type").and_then(Value::as_str) != Some("session/title") {
        return None;
    }
    value
        .get("data")?
        .get("title")?
        .as_str()
        .map(|title| title.trim().to_string())
}

/// Titel aus dem letzten `session/title`-Ereignis; leer, wenn keins existiert.
pub fn extract_title(text: &str) -> String {
    let mut title = String::new();
    for line in text.lines() {
        if !line.contains("session/title") {
            continue;
        }
        if let Some(value) = parse_line(line) {
            if let Some(found) = title_from_value(&value) {
                title = found;
            }
        }
    }
    title
}

/// Textbloecke aus `content` (Array oder toleranter String-Fallback).
fn content_text_blocks(content: Option<&Value>, strip_reminders: bool) -> String {
    let mut parts: Vec<String> = Vec::new();
    let mut push = |raw: &str| {
        let cleaned = if strip_reminders {
            strip_system_reminders(raw)
        } else {
            raw.trim().to_string()
        };
        if !cleaned.is_empty() {
            parts.push(cleaned);
        }
    };
    match content {
        Some(Value::Array(blocks)) => {
            for block in blocks {
                if block.get("type").and_then(Value::as_str) != Some("text") {
                    continue;
                }
                if let Some(raw) = block.get("text").and_then(Value::as_str) {
                    push(raw);
                }
            }
        }
        Some(Value::String(raw)) => push(raw),
        _ => {}
    }
    parts.join("\n").trim().to_string()
}

/// Extrahiert sichtbare Nachrichten aus dem JSONL-Text:
/// `user/message` (ohne System-Reminder) und `assistant/message` (nur
/// `text`-Bloecke; `reasoning`/`tool-call` werden ignoriert). Andre Ereignisse,
/// leere Zeilen und ungueltige JSON-Zeilen werden uebersprungen.
pub fn extract_messages(text: &str) -> Vec<ChatMessage> {
    let mut messages = Vec::new();
    for line in text.lines() {
        if !line.contains("user/message") && !line.contains("assistant/message") {
            continue;
        }
        let Some(value) = parse_line(line) else {
            continue;
        };
        let event_type = value.get("type").and_then(Value::as_str).unwrap_or("");
        let (role, content, strip_reminders) = match event_type {
            "user/message" => (
                "user",
                value.get("data").and_then(|data| data.get("content")),
                true,
            ),
            "assistant/message" => (
                "assistant",
                value
                    .get("data")
                    .and_then(|data| data.get("message"))
                    .and_then(|message| message.get("content")),
                false,
            ),
            _ => continue,
        };
        let body = content_text_blocks(content, strip_reminders);
        if body.is_empty() {
            continue;
        }
        let time = value.get("time").and_then(Value::as_i64).unwrap_or(0);
        let seq = value.get("seq").and_then(Value::as_i64).unwrap_or(0);
        messages.push(ChatMessage {
            role: role.to_string(),
            text: body,
            time,
            seq,
        });
    }
    messages
}

/// Laufender Turn? `true`, wenn ein `turn/start` gesehen wurde und kein
/// spaeteres `turn/end` folgt. Alte Sitzungen ohne Turn-Events ergeben `false`.
pub fn extract_working(text: &str) -> bool {
    let mut working = false;
    for line in text.lines() {
        if !line.contains("turn/start") && !line.contains("turn/end") {
            continue;
        }
        let Some(value) = parse_line(line) else {
            continue;
        };
        match value.get("type").and_then(Value::as_str) {
            Some("turn/start") => working = true,
            Some("turn/end") => working = false,
            _ => {}
        }
    }
    working
}

// ---------------- Senden an die DSH-Host-Bruecke ----------------

/// Prueft die Eingaben fuer `POST /chat/send`. `text` wird nur fuer die
/// Leer-Pruefung getrimmt; gesendet und gezaehlt wird der Originaltext.
pub fn validate_send(session_id: &str, text: &str) -> Result<(), &'static str> {
    if !is_valid_session_id(session_id) {
        return Err("Ungueltige Sitzungs-ID");
    }
    if text.trim().is_empty() {
        return Err("Nachricht darf nicht leer sein");
    }
    if text.chars().count() > MAX_TEXT_CHARS {
        return Err("Nachricht ist zu lang (max. 8000 Zeichen)");
    }
    Ok(())
}

/// Fehler beim Senden an die Bruecke. `Unreachable` steht fuer Verbindungs-,
/// Zeit- oder Startfehler (503), `Bridge` fuer eine Fehlerantwort der Bruecke
/// mit bereits bereinigtem, gekuerztem Detail (502).
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SendError {
    Unreachable,
    Bridge(String),
}

/// Ziel-URL der Bruecke: `$DSH_BRIDGE_URL` (Default `http://127.0.0.1:17890`)
/// plus `/prompt`. Ein abschliessender Schraegstrich der Basis wird entfernt.
pub fn bridge_prompt_url() -> String {
    let base = std::env::var("DSH_BRIDGE_URL")
        .ok()
        .map(|value| value.trim().trim_end_matches('/').to_string())
        .filter(|value| !value.is_empty())
        .unwrap_or_else(|| DEFAULT_BRIDGE_URL.to_string());
    format!("{base}/prompt")
}

/// Sendet `{sessionId, text}` per `curl.exe` an die Bruecke. Blockierend,
/// deshalb im Aufrufer ueber `spawn_blocking`. Der Body geht ueber stdin, damit
/// weder Nachricht noch Sitzungs-ID in der Prozessliste auftauchen.
pub fn send_prompt(session_id: &str, text: &str) -> Result<(), SendError> {
    let payload = serde_json::json!({ "sessionId": session_id, "text": text }).to_string();
    let url = bridge_prompt_url();
    let mut child = Command::new("curl.exe")
        .args([
            "-sS",
            "--max-time",
            "20",
            "--fail-with-body",
            "-X",
            "POST",
            "-H",
            "Content-Type: application/json",
            "--data-binary",
            "@-",
        ])
        .arg(&url)
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .map_err(|_| SendError::Unreachable)?;
    // Body in einem eigenen Thread schreiben, damit stdin nie volllaeuft,
    // waehrend `wait_with_output` stdout und stderr parallel leert.
    let mut stdin = child.stdin.take();
    let writer = thread::spawn(move || {
        if let Some(mut pipe) = stdin.take() {
            // Schreibfehler (z. B. Bruecke sofort weg) ergeben sich aus dem Exit-Code.
            let _ = pipe.write_all(payload.as_bytes());
            let _ = pipe.flush();
        }
    });
    let output = child.wait_with_output();
    let _ = writer.join();
    match output {
        Ok(output) => classify_curl_result(
            output.status.code(),
            &String::from_utf8_lossy(&output.stdout),
            &String::from_utf8_lossy(&output.stderr),
        ),
        Err(_) => Err(SendError::Unreachable),
    }
}

/// Wertet Exit-Code und Ausgabe von `curl.exe` aus. `0` = angenommen,
/// `22` (`--fail-with-body`) = HTTP-Fehlerantwort der Bruecke, alles andere
/// (keine Verbindung, Timeout, Startfehler) = nicht erreichbar.
pub fn classify_curl_result(
    exit_code: Option<i32>,
    stdout: &str,
    stderr: &str,
) -> Result<(), SendError> {
    match exit_code {
        Some(0) => Ok(()),
        Some(22) => Err(SendError::Bridge(bridge_error_detail(stdout, stderr))),
        _ => Err(SendError::Unreachable),
    }
}

/// Extrahiert aus einer Bruecken-Fehlerantwort ein kurzes, einzeiliges Detail
/// (max. 300 Zeichen): `detail` aus JSON, sonst der Rohtext, sonst ein
/// allgemeiner Text. Steuerzeichen werden zu Leerzeichen.
pub fn bridge_error_detail(stdout: &str, stderr: &str) -> String {
    let raw = stdout.trim();
    let detail = if raw.is_empty() {
        String::new()
    } else if let Ok(value) = serde_json::from_str::<Value>(raw) {
        match value.get("detail") {
            Some(Value::String(text)) => text.clone(),
            Some(Value::Null) | None => raw.to_string(),
            Some(other) => other.to_string(),
        }
    } else {
        raw.to_string()
    };
    let cleaned = squash_control(&detail);
    if !cleaned.is_empty() {
        return cleaned.chars().take(MAX_BRIDGE_DETAIL_CHARS).collect();
    }
    let fallback = squash_control(stderr.trim());
    if fallback.is_empty() {
        "Chat-Bruecke hat die Nachricht abgelehnt".to_string()
    } else {
        fallback.chars().take(MAX_BRIDGE_DETAIL_CHARS).collect()
    }
}

/// Steuerzeichen zu Leerzeichen, Folgen von Leerraum zu einem Leerzeichen.
fn squash_control(input: &str) -> String {
    input
        .chars()
        .map(|c| if c.is_control() { ' ' } else { c })
        .collect::<String>()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;
    use std::time::{Duration, SystemTime};

    fn write_session(root: &Path, workspace: &str, id: &str, text: &str) -> PathBuf {
        let dir = root.join(workspace).join(id);
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join(SESSION_FILE);
        // Wie DSH: mehrere aneinandergehaengte zstd-Frames, einer je Zeile.
        let mut compressed = Vec::new();
        for chunk in text.split_inclusive('\n') {
            compressed.extend(ruzstd::encoding::compress_to_vec(
                Cursor::new(chunk.as_bytes()),
                ruzstd::encoding::CompressionLevel::Fastest,
            ));
        }
        std::fs::write(&path, compressed).unwrap();
        path
    }

    fn sample_log() -> String {
        [
            r#"{"type":"session","version":4,"id":"session-abc","createdAt":1,"cwd":"D:\\Goodnight my pc"}"#,
            r#"{"type":"user/message","seq":1,"time":1000,"data":{"content":[{"type":"text","text":"<system-reminder>intern</system-reminder>"}]}}"#,
            r#"{"type":"user/message","seq":2,"time":1001,"data":{"content":[{"type":"text","text":"Hallo <system-reminder>a\nb</system-reminder> Welt"}]}}"#,
            r#"{"type":"assistant/message","seq":3,"time":1002,"data":{"message":{"role":"assistant","content":[{"type":"reasoning","text":"geheim"},{"type":"tool-call","name":"x"}]}}}"#,
            r#"{"type":"assistant/message","seq":4,"time":1003,"data":{"message":{"role":"assistant","content":[{"type":"reasoning","text":"denken"},{"type":"text","text":"Antwort eins"},{"type":"tool-call","name":"read"},{"type":"text","text":"Antwort zwei"}]}}}"#,
            r#"{"type":"tool/call","seq":5,"time":1004,"data":{"name":"x"}}"#,
            r#"{"type":"session/title","seq":6,"time":1005,"data":{"title":"Mein Titel"}}"#,
            r#"{"type":"user/message","seq":7,"time":1006,"data":{"content":[{"type":"text","text":"   "}]}}"#,
            "kein json",
            "",
        ]
        .join("\n")
    }

    #[test]
    fn system_reminder_werden_nicht_greedy_entfernt() {
        assert_eq!(
            strip_system_reminders("Hallo <system-reminder>a\nb</system-reminder> Welt"),
            "Hallo  Welt"
        );
        assert_eq!(
            strip_system_reminders("<system-reminder>a</system-reminder>Text<system-reminder>b</system-reminder>"),
            "Text"
        );
        assert_eq!(strip_system_reminders("<system-reminder>offen"), "<system-reminder>offen");
        assert_eq!(strip_system_reminders("  nur Text  "), "nur Text");
    }

    #[test]
    fn working_leaf_turn_start_bis_turn_end() {
        let offen = [
            r#"{"type":"session","version":4,"id":"s1","cwd":"D:\\x"}"#,
            r#"{"type":"turn/start","seq":1}"#,
            r#"{"type":"user/message","seq":2,"time":1,"data":{"content":[{"type":"text","text":"Hallo"}]}}"#,
        ]
        .join("\n");
        assert!(extract_working(&offen));

        let beendet = format!("{offen}\n{}\n", r#"{"type":"turn/end","seq":3}"#);
        assert!(!extract_working(&beendet));

        let wieder_offen = format!("{beendet}{}\n", r#"{"type":"turn/start","seq":4}"#);
        assert!(extract_working(&wieder_offen));

        let ohne_turn = sample_log();
        assert!(!extract_working(&ohne_turn));
    }

    #[test]
    fn extrahiert_user_und_assistant_ohne_reasoning_und_tool_call() {
        let messages = extract_messages(&sample_log());
        assert_eq!(messages.len(), 2);
        assert_eq!(messages[0].role, "user");
        assert_eq!(messages[0].text, "Hallo  Welt");
        assert_eq!(messages[0].seq, 2);
        assert_eq!(messages[0].time, 1001);
        assert_eq!(messages[1].role, "assistant");
        assert_eq!(messages[1].text, "Antwort eins\nAntwort zwei");
        assert_eq!(messages[1].seq, 4);
        assert!(messages.iter().all(|m| !m.text.contains("geheim") && !m.text.contains("denken")));
    }

    #[test]
    fn kopfzeile_und_titel_werden_gelesen() {
        let header = parse_session_header(&sample_log()).unwrap();
        assert_eq!(header.cwd, "D:\\Goodnight my pc");
        assert!(parse_session_header("{\"type\":\"session\",\"cwd\":\"x\"}").is_none());
        assert_eq!(extract_title(&sample_log()), "Mein Titel");
        assert_eq!(extract_title("{\"type\":\"session\"}\nkein json"), "");
        assert!(parse_session_header("kein json").is_none());
        assert!(parse_session_header("{\"type\":\"user/message\"}").is_none());
    }

    #[test]
    fn letzter_titel_gewinnt_und_leere_zeilen_stoeren_nicht() {
        let text = [
            "",
            r#"{"type":"session/title","seq":1,"data":{"title":"Alt"}}"#,
            "kaputt",
            r#"{"type":"session/title","seq":2,"data":{"title":"Neu"}}"#,
        ]
        .join("\n");
        assert_eq!(extract_title(&text), "Neu");
        assert!(extract_messages(&text).is_empty());
    }

    #[test]
    fn session_id_validierung_lehnt_traversal_ab() {
        assert!(is_valid_session_id("session-1475822a-d652-45b8-9c88-b56113dc6773"));
        assert!(is_valid_session_id("abc_DEF-123"));
        assert!(!is_valid_session_id(""));
        assert!(!is_valid_session_id("../secret"));
        assert!(!is_valid_session_id("..\\secret"));
        assert!(!is_valid_session_id("a/b"));
        assert!(!is_valid_session_id("a\\b"));
        assert!(!is_valid_session_id("a.b"));
        assert!(!is_valid_session_id("id mit leerzeichen"));
        assert!(!is_valid_session_id(&"a".repeat(129)));
        assert!(is_valid_session_id(&"a".repeat(128)));
    }

    #[test]
    fn limit_wird_auf_1_bis_200_geklemmt() {
        assert_eq!(clamp_limit(0), 1);
        assert_eq!(clamp_limit(1), 1);
        assert_eq!(clamp_limit(80), 80);
        assert_eq!(clamp_limit(200), 200);
        assert_eq!(clamp_limit(201), 200);
        assert_eq!(clamp_limit(usize::MAX), 200);
    }

    #[test]
    fn limit_liefert_die_letzten_nachrichten_und_total() {
        let mut lines = vec![
            r#"{"type":"session","version":4,"id":"s1","cwd":"D:\\x"}"#.to_string(),
            r#"{"type":"session/title","seq":1,"data":{"title":"T"}}"#.to_string(),
        ];
        for index in 0..5 {
            lines.push(format!(
                r#"{{"type":"user/message","seq":{},"time":{},"data":{{"content":[{{"type":"text","text":"N{}"}}]}}}}"#,
                index + 2,
                1000 + index,
                index
            ));
        }
        let messages = extract_messages(&lines.join("\n"));
        assert_eq!(messages.len(), 5);
        let last_two: Vec<_> = messages[3..].to_vec();
        assert_eq!(last_two[0].text, "N3");
        assert_eq!(last_two[1].text, "N4");
    }

    #[test]
    fn liest_komprimierte_sitzungen_sortiert_und_begrenzt() {
        let root = std::env::temp_dir().join(format!("pc-agent-chat-test-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&root);
        let base = SystemTime::now() - Duration::from_secs(1000);
        for index in 0..32u64 {
            let id = format!("session-{index:02}");
            let message = format!(
                r#"{{"type":"user/message","seq":1,"time":{index},"data":{{"content":[{{"type":"text","text":"Nachricht {index}"}}]}}}}"#
            );
            let text = format!(
                "{}\n{}\n",
                r#"{"type":"session","version":4,"id":"x","cwd":"D:\\work"}"#,
                message
            );
            let path = write_session(&root, "ws-a", &id, &text);
            let mtime = base + Duration::from_secs(index);
            File::options()
                .write(true)
                .open(&path)
                .unwrap()
                .set_modified(mtime)
                .unwrap();
        }
        let listed = list_sessions_in(&root);
        assert_eq!(listed.len(), 30);
        assert_eq!(listed[0].id, "session-31");
        assert_eq!(listed[0].workspace, "ws-a");
        assert_eq!(listed[0].title, "");
        assert!(listed.windows(2).all(|w| w[0].updated_at >= w[1].updated_at));
        assert!(listed.iter().skip(15).all(|s| s.title.is_empty()));

        let detail = session_messages_in(&root, "session-03", 80).unwrap();
        assert_eq!(detail.session.id, "session-03");
        assert_eq!(detail.session.workspace, "ws-a");
        assert_eq!(detail.session.cwd, "D:\\work");
        assert_eq!(detail.session.title, "");
        assert_eq!(detail.total, 1);
        assert_eq!(detail.messages[0].text, "Nachricht 3");

        // Titel nur in einer Sitzung: neueste 15 lesen den Titel.
        let with_title = format!(
            "{}\n{}\n{}\n",
            r#"{"type":"session","version":4,"id":"session-t","cwd":"D:\\work"}"#,
            r#"{"type":"session/title","seq":1,"data":{"title":"Titel T"}}"#,
            r#"{"type":"user/message","seq":2,"time":5,"data":{"content":[{"type":"text","text":"Hallo"}]}}"#
        );
        let title_path = write_session(&root, "ws-b", "session-t", &with_title);
        File::options()
            .write(true)
            .open(&title_path)
            .unwrap()
            .set_modified(base + Duration::from_secs(500))
            .unwrap();
        let listed = list_sessions_in(&root);
        assert_eq!(listed[0].id, "session-t");
        assert_eq!(listed[0].title, "Titel T");
        let detail = session_messages_in(&root, "session-t", 1).unwrap();
        assert_eq!(detail.session.title, "Titel T");
        assert_eq!(detail.total, 1);
        assert_eq!(detail.messages[0].text, "Hallo");

        let _ = std::fs::remove_dir_all(&root);
    }

    #[test]
    fn unbekannte_und_traversal_ids_sind_not_found() {
        let root = std::env::temp_dir().join(format!("pc-agent-chat-404-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&root);
        write_session(&root, "ws", "session-ok", r#"{"type":"session","id":"session-ok","cwd":"C:\\"}"#);
        // Datei ausserhalb des erwarteten Sitzungsordners darf nicht erreichbar sein.
        std::fs::create_dir_all(&root).unwrap();
        std::fs::write(root.join("secret.jsonl.zstd"), b"geheim").unwrap();
        for id in ["../secret", "..\\secret", "ws/../ws/session-ok", "", "session-fehlt"] {
            assert_eq!(session_messages_in(&root, id, 80).unwrap_err(), ChatError::NotFound);
        }
        assert_eq!(ChatError::NotFound.detail(), "Sitzung nicht gefunden");
        assert_eq!(ChatError::Read.detail(), "Sitzung konnte nicht gelesen werden");
        assert!(list_sessions_in(&root.join("gibt-es-nicht")).is_empty());
        let _ = std::fs::remove_dir_all(&root);
    }

    #[test]
    fn kaputte_datei_und_falscher_kopf_ergeben_read_fehler() {
        let root = std::env::temp_dir().join(format!("pc-agent-chat-bad-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&root);
        let dir = root.join("ws").join("session-bad");
        std::fs::create_dir_all(&dir).unwrap();
        std::fs::write(dir.join(SESSION_FILE), b"das ist kein zstd").unwrap();
        assert_eq!(session_messages_in(&root, "session-bad", 80).unwrap_err(), ChatError::Read);

        write_session(&root, "ws", "session-ohne-kopf", "{\"type\":\"user/message\"}\n");
        assert_eq!(session_messages_in(&root, "session-ohne-kopf", 80).unwrap_err(), ChatError::Read);
        // Liste bleibt bei kaputten Dateien stabil (Titel leer).
        assert_eq!(list_sessions_in(&root).len(), 2);
        let _ = std::fs::remove_dir_all(&root);
    }

    #[test]
    fn mehrere_frames_und_skippbare_frames_werden_gelesen() {
        let root = std::env::temp_dir().join(format!("pc-agent-chat-frames-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&root);
        let dir = root.join("ws").join("session-frames");
        std::fs::create_dir_all(&dir).unwrap();
        let lines = [
            "{\"type\":\"session\",\"version\":4,\"id\":\"session-frames\",\"cwd\":\"D:\\\\x\"}\n",
            "{\"type\":\"session/title\",\"seq\":1,\"data\":{\"title\":\"Frames\"}}\n",
            "{\"type\":\"user/message\",\"seq\":2,\"time\":7,\"data\":{\"content\":[{\"type\":\"text\",\"text\":\"Erste\"}]}}\n",
            "{\"type\":\"assistant/message\",\"seq\":3,\"time\":8,\"data\":{\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"Zweite\"}]}}}\n",
        ];
        let mut bytes = Vec::new();
        for (index, line) in lines.iter().enumerate() {
            if index == 2 {
                // Skippbarer Frame (Magic 0x184D2A50, Laenge 3, Nutzdaten "abc").
                bytes.extend([0x50, 0x2A, 0x4D, 0x18, 3, 0, 0, 0, b'a', b'b', b'c']);
            }
            bytes.extend(ruzstd::encoding::compress_to_vec(
                Cursor::new(line.as_bytes()),
                ruzstd::encoding::CompressionLevel::Fastest,
            ));
        }
        std::fs::write(dir.join(SESSION_FILE), bytes).unwrap();
        let detail = session_messages_in(&root, "session-frames", 80).unwrap();
        assert_eq!(detail.session.title, "Frames");
        assert_eq!(detail.session.cwd, "D:\\x");
        assert_eq!(detail.total, 2);
        assert_eq!(detail.messages[0].text, "Erste");
        assert_eq!(detail.messages[1].text, "Zweite");
        let _ = std::fs::remove_dir_all(&root);
    }

    // ---------------- Senden: Validierung und Antwortauswertung ----------------

    #[test]
    fn send_validierung_prueft_id_text_und_laenge() {
        assert!(validate_send("session-abc_123", "Hallo").is_ok());
        // Originaltext mit Rand-Leerzeichen bleibt gueltig (nicht getrimmt).
        assert!(validate_send("session-abc", "  Hallo\nWelt  ").is_ok());
        // Genau 8000 Zeichen sind erlaubt, 8001 nicht (Zeichen, nicht Bytes).
        assert!(validate_send("s1", &"a".repeat(MAX_TEXT_CHARS)).is_ok());
        assert!(validate_send("s1", &"ü".repeat(MAX_TEXT_CHARS)).is_ok());
        assert!(validate_send("s1", &"a".repeat(MAX_TEXT_CHARS + 1)).is_err());
        // Auch ein Rand-Leerzeichen zaehlt zur gesendeten Laenge.
        let mut zu_lang = "a".repeat(MAX_TEXT_CHARS);
        zu_lang.push(' ');
        assert!(validate_send("s1", &zu_lang).is_err());

        for id in ["", "../x", "a b", "a/b", &"a".repeat(129)] {
            assert!(validate_send(id, "Hallo").is_err());
        }
        for text in ["", "   ", "\n\t\r\n"] {
            assert!(validate_send("s1", text).is_err());
        }
    }

    #[test]
    fn send_antworten_werden_klassifiziert() {
        assert_eq!(classify_curl_result(Some(0), "{\"ok\":true}", ""), Ok(()));
        assert_eq!(
            classify_curl_result(
                Some(22),
                "{\"detail\":\"Unbekannte Sitzung\"}",
                "curl: (22) ..."
            ),
            Err(SendError::Bridge("Unbekannte Sitzung".to_string()))
        );
        // Verbindung weg, Timeout, abgebrochen oder kein Exit-Code: nicht erreichbar.
        for code in [Some(7), Some(28), Some(3), None] {
            assert_eq!(
                classify_curl_result(code, "", "curl: (7) Failed to connect"),
                Err(SendError::Unreachable)
            );
        }
        // 22 ohne Body faellt auf stderr bzw. einen allgemeinen Text zurueck.
        assert_eq!(
            classify_curl_result(Some(22), "", ""),
            Err(SendError::Bridge(
                "Chat-Bruecke hat die Nachricht abgelehnt".to_string()
            ))
        );
    }

    #[test]
    fn send_fehlerdetail_wird_bereinigt_und_gekuerzt() {
        assert_eq!(
            bridge_error_detail("{\"detail\":\"  Zeile1\\nZeile2  \"}", ""),
            "Zeile1 Zeile2"
        );
        assert_eq!(bridge_error_detail("kein json", ""), "kein json");
        assert_eq!(bridge_error_detail("{\"error\":\"x\"}", ""), "{\"error\":\"x\"}");
        assert_eq!(bridge_error_detail("{\"detail\":42}", ""), "42");
        assert_eq!(bridge_error_detail("", "curl: (22) Fehler"), "curl: (22) Fehler");
        let lang = format!("{{\"detail\":\"{}\"}}", "x".repeat(500));
        let detail = bridge_error_detail(&lang, "");
        assert_eq!(detail.chars().count(), MAX_BRIDGE_DETAIL_CHARS);
    }
}
