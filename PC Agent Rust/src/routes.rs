//! HTTP-Endpunkte des Agenten:
//! GET /, GET /app.css, GET /app.js, GET /apps (HTML) und GET /apps/data,
//! GET /setup-status, POST /setup, GET /network-adapters, POST /device-setup,
//! GET /listener-settings und POST /listener-settings (nur lokal),
//! GET /status, GET /metrics, GET /sensors (CPU, RAM, GPU, Netzwerk, Datentraeger),
//! POST /clean-memory, GET/POST /warnings (Schwellen mit Dauer, Phase C),
//! POST /shutdown, POST /abort, POST /hibernate, POST /power-plan,
//! POST /wake, POST /ping, GET /events, GET /events/stream, GET /log,
//! POST /webui?enabled=0|1,
//! GET /auto-logon, POST /auto-logon, POST /auto-logon/setup-task (nur lokal, ADR-002),
//! GET /plugins, POST /plugins/{id}/install, DELETE /plugins/{id},
//! POST /plugins/{id}/start, POST /plugins/{id}/stop, POST /plugins/{id}/autostart,
//! GET /plugins/{id}/output, GET /plugins/{id}/events, GET /plugins/{id}/data,
//! GET /plugins/{id}/bundle, GET/POST /plugins/{id}/update,
//! GET/POST /plugins/{id}/settings (Einstellungen aus dem Manifest, Phase G4),
//! GET /plugin-catalog, POST /plugin-catalog/refresh,
//! GET /plugin-bundles, GET /plugin-bundles/{id}, POST /plugin-bundles/{id}/import,
//! GET /games, POST /games/scan, POST /games/browse, GET/POST /game-config,
//! GET /installed-apps, POST /installed-apps/launch (installierte Programme),
//! GET /chat/sessions, GET /chat/messages, POST /chat/send (DSH-Chats),
//! GET/POST /users, DELETE /users/{user},
//! GET/POST /routines, DELETE /routines/{id}, POST /routines/{id}/run,
//! GET /routine-templates (fertige Vorlagen, Phase E5),
//! GET /pairing-info, GET /pairing-qr.svg,
//! POST /pairing-login-qr.svg (Login-QR mit optionalen Zugangsdaten, admin).

use std::convert::Infallible;
use std::sync::Arc;
use std::time::Duration;

use axum::extract::{ConnectInfo, Path, Query, State};
use axum::extract::rejection::JsonRejection;
use axum::http::header::{
    ACCESS_CONTROL_ALLOW_CREDENTIALS, ACCESS_CONTROL_ALLOW_HEADERS, ACCESS_CONTROL_ALLOW_METHODS,
    ACCESS_CONTROL_ALLOW_ORIGIN, ACCESS_CONTROL_MAX_AGE, CACHE_CONTROL, CONTENT_TYPE, ORIGIN, VARY,
};
use axum::http::{HeaderValue, Method, StatusCode};
use axum::response::sse::{Event as SseEvent, KeepAlive, Sse};
use axum::response::{Html, IntoResponse, Json, Response};
use serde::Deserialize;
use serde_json::{json, Value};

use crate::app::{now_epoch, parse_role, remaining_seconds, App, Credentials, DeviceSettings, TokenCredentials, UserEntry};
use crate::auth::{create_credentials, Auth, WriteAuth};
use crate::commands::{detect_active_plan_info_cached, persisted_main_port};
use crate::journal::{log_event, tail_lines};
use crate::live::LiveMessage;
use crate::page::{APPS_PAGE, APP_CSS, APP_JS, PAGE};
use crate::pairing::{lan_ipv4, login_payload_json, network_adapters, payload_json};
use crate::wol::{configured_broadcast, parse_mac, send_wol};

pub type SharedApp = Arc<App>;

fn error_response(status: StatusCode, detail: String) -> Response {
    (status, Json(json!({ "detail": detail }))).into_response()
}

/// 404 wie FastAPI: `{"detail":"Not Found"}` statt leerer Antwort.
pub async fn not_found() -> Response {
    error_response(StatusCode::NOT_FOUND, "Not Found".to_string())
}

/// 405 wie FastAPI: `{"detail":"Method Not Allowed"}`.
pub async fn method_not_allowed() -> Response {
    error_response(
        StatusCode::METHOD_NOT_ALLOWED,
        "Method Not Allowed".to_string(),
    )
}

fn first_query<'a>(query: &'a [(String, String)], name: &str) -> Option<&'a str> {
    // Starlette QueryParams.get liefert bei mehrfachen Schluesseln den letzten Wert.
    query
        .iter()
        .rev()
        .find(|(key, _)| key == name)
        .map(|(_, value)| value.as_str())
}

/// Schnappschuss aus dem Zustands-Mutex (kleine kritische Abschnitte).
struct Snapshot {
    pending_at: Option<f64>,
    pending_seconds: i64,
    has_credentials: bool,
    webui_enabled: bool,
    memory_clean: Option<crate::app::MemoryCleanNotice>,
}

fn snapshot(app: &App) -> Snapshot {
    let guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
    Snapshot {
        pending_at: guard.pending_at,
        pending_seconds: guard.pending_seconds,
        has_credentials: guard.credentials.is_some(),
        webui_enabled: guard.webui_enabled,
        memory_clean: guard.memory_clean.clone(),
    }
}

/// Anzeigename des PCs aus `device.json` (sonst der Windows-Computername).
fn device_name(app: &App) -> String {
    let settings = app.device_settings.lock().unwrap_or_else(|e| e.into_inner());
    if settings.name.trim().is_empty() {
        std::env::var("COMPUTERNAME").unwrap_or_else(|_| "PC".to_string())
    } else {
        settings.name.clone()
    }
}

/// MAC aus den Geraeteeinstellungen – nur wenn Wake-on-LAN aktiviert ist.
fn configured_mac(app: &App) -> Option<String> {
    let settings = app.device_settings.lock().unwrap_or_else(|e| e.into_inner());
    if settings.wol_enabled && !settings.mac.trim().is_empty() {
        Some(settings.mac.trim().to_string())
    } else {
        None
    }
}

/// Requestbody fuer /setup (wie BaseModel SetupRequest im Python-Agent).
#[derive(Debug, Deserialize)]
pub struct SetupRequest {
    #[serde(default = "default_auth_mode")]
    pub auth_mode: String,
    #[serde(default)]
    pub user: String,
    #[serde(default)]
    pub password: String,
}

fn default_auth_mode() -> String { "basic".to_string() }

#[derive(Debug, Deserialize)]
pub struct DeviceSetupRequest {
    pub name: String,
    #[serde(default)]
    pub wol_enabled: bool,
    #[serde(default)]
    pub mac: String,
}

#[derive(Deserialize)]
pub struct ListenerSettingsRequest {
    pub bind_address: String,
    pub port: u16,
}

/// Port des Mini-Agenten (fuer die Kollisionspruefung der Listener-Einstellungen).
/// `PC_AGENT_MINI_PORT` (Default 8001, ungueltig/0 → 8001).
fn mini_agent_port() -> u16 {
    std::env::var("PC_AGENT_MINI_PORT")
        .ok()
        .and_then(|value| value.trim().parse::<u16>().ok())
        .filter(|port| *port > 0)
        .unwrap_or(8001)
}

fn valid_listener_settings(bind: &str, port: u16) -> bool {
    port != 0 && port != mini_agent_port() && bind.parse::<std::net::IpAddr>().is_ok()
}

fn merge_listener_settings(mut value: Value, bind: &str, port: u16) -> Value {
    value["BindAddress"] = json!(bind);
    value["MainPort"] = json!(port);
    value
}

/// GET /listener-settings — gespeicherte Listener-Einstellungen (nur lokal).
/// `restart_required` ist nur dann true, wenn sie vom laufenden Server abweichen.
pub async fn listener_settings_get(
    ConnectInfo(addr): ConnectInfo<std::net::SocketAddr>,
    State(app): State<SharedApp>,
    _auth: Auth,
) -> Response {
    if !addr.ip().is_loopback() {
        return error_response(
            StatusCode::FORBIDDEN,
            "Listener-Einstellungen sind nur lokal am PC verfuegbar.".to_string(),
        );
    }
    let path = app.data_dir.join("desktop-settings.json");
    let value = std::fs::read_to_string(&path)
        .ok()
        .and_then(|text| serde_json::from_str::<Value>(&text).ok())
        .unwrap_or_else(|| json!({}));
    let bind = value
        .get("BindAddress")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|value| !value.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| app.bind_host.clone());
    let port = value
        .get("MainPort")
        .and_then(Value::as_u64)
        .and_then(|value| u16::try_from(value).ok())
        .filter(|value| *value > 0)
        .unwrap_or_else(|| persisted_main_port(&app.data_dir));
    let restart_required = bind != app.bind_host || port != app.port;
    Json(json!({
        "bind_address": bind,
        "port": port,
        "restart_required": restart_required
    }))
    .into_response()
}

/// POST /listener-settings — Bind-Adresse und Port speichern (nur lokal, admin).
/// Die uebrigen Felder der `desktop-settings.json` bleiben erhalten.
pub async fn listener_settings_save(
    ConnectInfo(addr): ConnectInfo<std::net::SocketAddr>,
    State(app): State<SharedApp>,
    _auth: WriteAuth,
    Json(request): Json<ListenerSettingsRequest>,
) -> Response {
    if !addr.ip().is_loopback() {
        return error_response(
            StatusCode::FORBIDDEN,
            "Listener-Einstellungen sind nur lokal am PC verfuegbar.".to_string(),
        );
    }
    let bind = request.bind_address.trim();
    if !valid_listener_settings(bind, request.port) {
        return error_response(
            StatusCode::UNPROCESSABLE_ENTITY,
            format!(
                "Bitte eine gueltige IP-Adresse und einen Port ausser {} angeben.",
                mini_agent_port()
            ),
        );
    }
    let path = app.data_dir.join("desktop-settings.json");
    let mut value = match std::fs::read_to_string(&path) {
        Ok(text) => match serde_json::from_str::<Value>(&text) {
            Ok(value) if value.is_object() => value,
            _ => {
                return error_response(
                    StatusCode::UNPROCESSABLE_ENTITY,
                    "desktop-settings.json ist ungueltig; Datei wurde nicht veraendert.".to_string(),
                );
            }
        },
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => json!({}),
        Err(_) => {
            return error_response(
                StatusCode::INTERNAL_SERVER_ERROR,
                "Einstellungen konnten nicht gelesen werden.".to_string(),
            );
        }
    };
    value = merge_listener_settings(value, bind, request.port);
    let text = match serde_json::to_vec_pretty(&value) {
        Ok(text) => text,
        Err(_) => {
            return error_response(
                StatusCode::INTERNAL_SERVER_ERROR,
                "Einstellungen konnten nicht gespeichert werden.".to_string(),
            );
        }
    };
    let temp = path.with_extension(format!("json.{}.tmp", std::process::id()));
    if std::fs::write(&temp, text)
        .and_then(|_| std::fs::rename(&temp, &path))
        .is_err()
    {
        let _ = std::fs::remove_file(&temp);
        return error_response(
            StatusCode::INTERNAL_SERVER_ERROR,
            "Einstellungen konnten nicht gespeichert werden.".to_string(),
        );
    }
    let restart_required = bind != app.bind_host || request.port != app.port;
    Json(json!({
        "ok": true,
        "bind_address": bind,
        "port": request.port,
        "restart_required": restart_required
    }))
    .into_response()
}

/// Requestbody fuer `POST /pairing-login-qr.svg`: beide Felder sind optional
/// und duerfen leer bleiben (QR-Code ohne Zugangsdaten).
#[derive(Default, Deserialize)]
pub struct PairingLoginQrRequest {
    #[serde(default)]
    pub user: String,
    #[serde(default)]
    pub password: String,
}

/// Pydantic akzeptiert true/false/1/0/yes/no/on/off (Gross-/Kleinschreibung egal).
pub fn parse_query_bool(value: &str) -> Option<bool> {
    match value.to_ascii_lowercase().as_str() {
        "true" | "1" | "yes" | "on" => Some(true),
        "false" | "0" | "no" | "off" => Some(false),
        _ => None,
    }
}

// ---------------- Endpunkte ohne Anmeldung ----------------

/// `true`, solange die Web-UI-Routen (`/`, `/app.css`, `/app.js`) ausgeliefert werden.
/// Der Agent selbst (API, Handy, Desktop) bleibt davon unberuehrt.
fn webui_enabled(app: &App) -> bool {
    app.inner
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .webui_enabled
}

/// Einheitliche Antwort, wenn die Web-UI per `POST /webui?enabled=0` aus ist.
fn webui_disabled() -> Response {
    (
        StatusCode::SERVICE_UNAVAILABLE,
        "Web-UI ist ausgeschaltet. Einschalten mit POST /webui?enabled=1.",
    )
        .into_response()
}

pub async fn index(State(app): State<SharedApp>) -> Response {
    if !webui_enabled(&app) {
        return webui_disabled();
    }
    let mut response = Html(PAGE).into_response();
    response.headers_mut().insert(
        CACHE_CONTROL,
        axum::http::HeaderValue::from_static("no-store"),
    );
    response
}

/// GET /app.css — Stylesheet der Web-Oberfläche (ohne Login, wie `/`).
pub async fn app_css(State(app): State<SharedApp>) -> Response {
    if !webui_enabled(&app) {
        return webui_disabled();
    }
    static_asset(APP_CSS, "text/css; charset=utf-8")
}

/// GET /app.js — Skript der Web-Oberfläche (ohne Login, wie `/`).
pub async fn app_js(State(app): State<SharedApp>) -> Response {
    if !webui_enabled(&app) {
        return webui_disabled();
    }
    static_asset(APP_JS, "application/javascript; charset=utf-8")
}

/// GET /apps — eigene Prozess-Übersicht der Web-UI (HTML, ohne Login wie `/`).
pub async fn apps_page(State(app): State<SharedApp>) -> Response {
    if !webui_enabled(&app) {
        return webui_disabled();
    }
    let mut response = Html(APPS_PAGE).into_response();
    response.headers_mut().insert(
        CACHE_CONTROL,
        axum::http::HeaderValue::from_static("no-store"),
    );
    response
}

/// POST /webui?enabled=0|1 — schaltet nur die Web-UI, nicht den Service.
///
/// Der Agent (API, Handy, Desktop) laeuft weiter; `/`, `/app.css` und `/app.js`
/// liefern dann 503. Vor der Ersteinrichtung ist Abschalten gesperrt, weil die
/// Web-UI die Setup-Seite ist.
pub async fn webui_set(
    State(app): State<SharedApp>,
    _auth: WriteAuth,
    Query(params): Query<Vec<(String, String)>>,
) -> Response {
    let requested = first_query(&params, "enabled")
        .and_then(parse_query_bool)
        .unwrap_or(true);
    if !requested {
        let setup_required = {
            let guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
            guard.credentials.is_none()
        };
        if setup_required {
            return error_response(
                StatusCode::CONFLICT,
                "Web-UI ist die Einrichtungsseite und kann vor der Ersteinrichtung nicht ausgeschaltet werden.".to_string(),
            );
        }
    }
    let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
    guard.webui_enabled = requested;
    // Zustand dauerhaft speichern (`webui.json`): Service-Start/Stop aendert
    // die Web-UI nicht, nur dieser Aufruf.
    let saved = crate::app::save_webui_setting(&app.webui_file, requested).is_ok();
    log_event(
        &app,
        &mut guard,
        "webui",
        if requested { "Web-UI eingeschaltet" } else { "Web-UI ausgeschaltet" },
        saved,
    );
    drop(guard);
    Json(json!({ "webui_enabled": requested })).into_response()
}

fn static_asset(body: &'static str, mime: &'static str) -> Response {
    let mut response = body.into_response();
    response.headers_mut().insert(
        CONTENT_TYPE,
        axum::http::HeaderValue::from_static(mime),
    );
    response.headers_mut().insert(
        CACHE_CONTROL,
        axum::http::HeaderValue::from_static("no-store"),
    );
    response
}

// ---------------- CSRF-Schutz fuer localhost ----------------

/// Kopfzeile, die die Web-Oberflaeche bei jeder schreibenden Anfrage mitschickt.
/// `localhost` verlangt keine Anmeldung – ohne diese Pruefung koennte eine fremde
/// Webseite im Browser `POST /shutdown` an `127.0.0.1` ausloesen.
pub const CSRF_HEADER: &str = "x-pc-steuerung";

fn is_mutating(method: &axum::http::Method) -> bool {
    matches!(
        *method,
        axum::http::Method::POST
            | axum::http::Method::PUT
            | axum::http::Method::PATCH
            | axum::http::Method::DELETE
    )
}

/// Prueft schreibende Anfragen von `localhost` auf die CSRF-Kopfzeile.
/// Zugriffe aus dem LAN bleiben unveraendert (dort greift Basic Auth).
pub async fn csrf_guard(
    ConnectInfo(addr): ConnectInfo<std::net::SocketAddr>,
    request: axum::extract::Request,
    next: axum::middleware::Next,
) -> Response {
    if is_mutating(request.method()) && addr.ip().is_loopback() {
        let ok = request
            .headers()
            .get(CSRF_HEADER)
            .and_then(|value| value.to_str().ok())
            .map(|text| text == "1" || text.eq_ignore_ascii_case("true"))
            .unwrap_or(false);
        if !ok {
            return error_response(
                StatusCode::FORBIDDEN,
                format!("CSRF-Schutz: Kopfzeile '{CSRF_HEADER}: 1' fehlt"),
            );
        }
    }
    next.run(request).await
}

/// Nur Loopback: fuer Endpunkte, die eine lokale UAC-Abfrage ausloesen
/// duerfen (`POST /auto-logon/setup-task`) oder Windows-Anmeldedaten schreiben
/// (`POST /auto-logon`). Laueft als `route_layer` vor den Extractor-Pruefungen,
/// damit LAN-Aufrufe immer 403 erhalten.
pub async fn loopback_guard(
    ConnectInfo(addr): ConnectInfo<std::net::SocketAddr>,
    request: axum::extract::Request,
    next: axum::middleware::Next,
) -> Response {
    if !addr.ip().is_loopback() {
        return (
            StatusCode::FORBIDDEN,
            Json(json!({
                "ok": false,
                "detail": "Auto-Login-Schreibzugriffe sind nur lokal am PC (localhost) moeglich.",
            })),
        )
            .into_response();
    }
    next.run(request).await
}

// ---------------- CORS fuer die Geraeteliste (opt-in) ----------------

/// Antwortet auf Preflight (`OPTIONS`) und setzt CORS-Kopfzeilen, aber nur fuer
/// Origins aus `PC_AGENT_CORS`. Ohne Allowlist verhaelt sich der Agent wie
/// bisher (keine CORS-Kopfzeilen, fremde Seiten koennen nichts lesen).
pub async fn cors_guard(
    State(app): State<SharedApp>,
    request: axum::extract::Request,
    next: axum::middleware::Next,
) -> Response {
    let origin = request
        .headers()
        .get(ORIGIN)
        .and_then(|value| value.to_str().ok())
        .map(|value| value.to_string());
    let allowed = origin
        .as_ref()
        .map(|value| app.live.origin_allowed(value))
        .unwrap_or(false);

    if request.method() == Method::OPTIONS && allowed {
        let mut response = StatusCode::NO_CONTENT.into_response();
        if let Some(origin) = origin {
            apply_cors_headers(&origin, response.headers_mut());
        }
        return response;
    }

    let mut response = next.run(request).await;
    if allowed {
        if let Some(origin) = origin {
            apply_cors_headers(&origin, response.headers_mut());
        }
    }
    response
}

/// Kopfzeilen fuer genau diese Origin. `*` waere falsch, weil Anmeldedaten
/// mitgeschickt werden duerfen (`Allow-Credentials`).
fn apply_cors_headers(origin: &str, headers: &mut axum::http::HeaderMap) {
    let Ok(origin) = HeaderValue::from_str(origin) else {
        return;
    };
    headers.insert(ACCESS_CONTROL_ALLOW_ORIGIN, origin);
    headers.insert(ACCESS_CONTROL_ALLOW_CREDENTIALS, HeaderValue::from_static("true"));
    headers.insert(VARY, HeaderValue::from_static("Origin"));
    headers.insert(
        ACCESS_CONTROL_ALLOW_METHODS,
        HeaderValue::from_static("GET, POST, DELETE, OPTIONS"),
    );
    headers.insert(
        ACCESS_CONTROL_ALLOW_HEADERS,
        HeaderValue::from_static("authorization, content-type, x-pc-steuerung, x-token"),
    );
    headers.insert(ACCESS_CONTROL_MAX_AGE, HeaderValue::from_static("600"));
}

// ---------------- Live-Updates (Server-Sent Events) ----------------

/// GET /events/stream — haelt die Verbindung offen und schickt `state` alle 2 s
/// sowie `event` sofort bei neuen Ereignissen. Die Anmeldung gilt wie ueberall.
pub async fn events_stream(State(app): State<SharedApp>, _auth: Auth) -> Response {
    // Der erste Stand kommt aus dem Rundruf (`live::run_loop`, Takt 2 s);
    // ein sofortiges Publish hier wuerde bei jedem Verbinden die Sensoren
    // doppelt lesen und an alle bestehenden Clients einen Doppel-State senden.
    let receiver = app.live.subscribe();

    let stream = futures_util::stream::unfold(receiver, |mut receiver| async move {
        loop {
            match receiver.recv().await {
                Ok(message) => return Some((Ok::<_, Infallible>(sse_event(message)), receiver)),
                // Abgehaengt (langsamer Client): weiterlesen statt abbrechen.
                Err(tokio::sync::broadcast::error::RecvError::Lagged(_)) => continue,
                Err(tokio::sync::broadcast::error::RecvError::Closed) => return None,
            }
        }
    });

    let keep_alive = KeepAlive::new()
        .interval(Duration::from_secs(15))
        .text("keep-alive");
    let mut response = Sse::new(stream).keep_alive(keep_alive).into_response();
    response.headers_mut().insert(
        CACHE_CONTROL,
        HeaderValue::from_static("no-store"),
    );
    // Zwischenspeicher (Proxy) sollen den Strom nicht puffern.
    response.headers_mut().insert(
        "x-accel-buffering",
        HeaderValue::from_static("no"),
    );
    response
}

/// Rundruf-Nachricht in ein SSE-Ereignis uebersetzen.
fn sse_event(message: LiveMessage) -> SseEvent {
    match message {
        LiveMessage::State(value) => SseEvent::default()
            .event("state")
            .json_data(value)
            .unwrap_or_else(|_| SseEvent::default().event("state").data("{}")),
        LiveMessage::Event(event) => SseEvent::default()
            .event("event")
            .json_data(event)
            .unwrap_or_else(|_| SseEvent::default().event("event").data("{}")),
        LiveMessage::PluginOutput { id, output } => SseEvent::default()
            .event("plugin-output")
            .json_data(json!({ "id": id, "output": output }))
            .unwrap_or_else(|_| SseEvent::default().event("plugin-output").data("{}")),
    }
}

pub async fn setup_status(State(app): State<SharedApp>) -> Response {
    let required = {
        let guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
        guard.credentials.is_none() && guard.token_credentials.is_none() && app.token.is_empty()
    };
    Json(json!({ "required": required })).into_response()
}

/// GET /pairing-info — QR-Inhalt ohne Geheimnisse fuer das Handy.
pub async fn pairing_info(State(app): State<SharedApp>) -> Response {
    let Some(host) = lan_ipv4() else {
        return Json(json!({
            "ready": false,
            "message": "Keine LAN-IPv4-Adresse erkannt."
        }))
        .into_response();
    };
    let name = device_name(&app);
    let wol_enabled = {
        let settings = app.device_settings.lock().unwrap_or_else(|e| e.into_inner());
        settings.wol_enabled
    };
    let mac = configured_mac(&app);
    let payload = payload_json(&host, app.port, &name, mac.as_deref());
    Json(json!({
        "ready": true,
        "host": host,
        "port": app.port,
        "name": name,
        "wol_enabled": wol_enabled,
        "mac": mac,
        "payload": payload,
    }))
    .into_response()
}

/// GET /pairing-qr.svg — QR-Code als SVG; enthaelt nur Name, IP und Port.
pub async fn pairing_qr(State(app): State<SharedApp>) -> Response {
    let Some(host) = lan_ipv4() else {
        return error_response(
            StatusCode::SERVICE_UNAVAILABLE,
            "Keine LAN-IPv4-Adresse erkannt".to_string(),
        );
    };
    let name = device_name(&app);
    let mac = configured_mac(&app);
    let payload = payload_json(&host, app.port, &name, mac.as_deref());
    let Ok(code) = qrcode::QrCode::new(payload.as_bytes()) else {
        return error_response(
            StatusCode::INTERNAL_SERVER_ERROR,
            "QR-Code konnte nicht erstellt werden".to_string(),
        );
    };
    let svg = code
        .render::<qrcode::render::svg::Color>()
        .min_dimensions(256, 256)
        .build();
    let mut response = svg.into_response();
    response.headers_mut().insert(
        CONTENT_TYPE,
        axum::http::HeaderValue::from_static("image/svg+xml; charset=utf-8"),
    );
    response.headers_mut().insert(
        CACHE_CONTROL,
        axum::http::HeaderValue::from_static("no-store"),
    );
    response
}

/// POST /pairing-login-qr.svg — Login-QR (Payload-Version 2) mit optional
/// Benutzername und Passwort. Der QR-Code ist ein SVG-Bild und enthaelt die
/// Zugangsdaten im Klartext (deshalb `no-store` und nur fuer Admins).
///
/// Zugriff ueber `WriteAuth`: von localhost (zusaetzlich verlangt der
/// `csrf_guard` die Kopfzeile `X-PC-Steuerung: 1`) oder aus dem LAN mit
/// Admin-Basic-Auth. `viewer` erhalten 403. Das Passwort wird ausschliesslich
/// in den QR-Payload geschrieben – nie gespeichert, geloggt oder in einer
/// JSON-Antwort zurueckgegeben.
pub async fn pairing_login_qr(
    State(app): State<SharedApp>,
    _auth: WriteAuth,
    Json(body): Json<PairingLoginQrRequest>,
) -> Response {
    let Some(host) = lan_ipv4() else {
        return error_response(
            StatusCode::SERVICE_UNAVAILABLE,
            "Keine LAN-IPv4-Adresse erkannt".to_string(),
        );
    };
    let user = body.user.trim();
    let password = body.password.trim();
    if user.chars().count() > 128 || password.chars().count() > 256 {
        return error_response(
            StatusCode::BAD_REQUEST,
            "Benutzername (max. 128) oder Passwort (max. 256 Zeichen) ist zu lang".to_string(),
        );
    }
    let name = device_name(&app);
    let mac = configured_mac(&app);
    let payload = login_payload_json(
        &host,
        app.port,
        &name,
        mac.as_deref(),
        user,
        password,
    );
    let Ok(code) = qrcode::QrCode::new(payload.as_bytes()) else {
        return error_response(
            StatusCode::UNPROCESSABLE_ENTITY,
            "Zu viele Daten fuer einen QR-Code".to_string(),
        );
    };
    let svg = code
        .render::<qrcode::render::svg::Color>()
        .min_dimensions(256, 256)
        .build();
    let mut response = svg.into_response();
    response.headers_mut().insert(
        CONTENT_TYPE,
        HeaderValue::from_static("image/svg+xml; charset=utf-8"),
    );
    response.headers_mut().insert(
        CACHE_CONTROL,
        HeaderValue::from_static("no-store"),
    );
    response
}

/// GET /network-adapters — Suche ist nur lokal im PC-Websetup verfügbar.
pub async fn network_adapters_ep(
    ConnectInfo(addr): ConnectInfo<std::net::SocketAddr>,
) -> Response {
    if !addr.ip().is_loopback() {
        return error_response(StatusCode::FORBIDDEN, "Nur lokal verfuegbar".to_string());
    }
    Json(network_adapters()).into_response()
}

/// POST /device-setup — speichert Name und optionale WoL-MAC, nur localhost.
pub async fn device_setup(
    State(app): State<SharedApp>,
    ConnectInfo(addr): ConnectInfo<std::net::SocketAddr>,
    body: Json<DeviceSetupRequest>,
) -> Response {
    if !addr.ip().is_loopback() {
        return error_response(StatusCode::FORBIDDEN, "Einrichtung nur lokal moeglich".to_string());
    }
    let name = body.name.trim();
    if name.is_empty() || name.chars().count() > 64 {
        return error_response(StatusCode::BAD_REQUEST, "PC-Name muss 1 bis 64 Zeichen haben".to_string());
    }
    let mac = if body.wol_enabled {
        let Some(bytes) = parse_mac(&body.mac) else {
            return error_response(StatusCode::BAD_REQUEST, "MAC-Adresse ungueltig".to_string());
        };
        Some(bytes.iter().map(|byte| format!("{byte:02X}")).collect::<Vec<_>>().join(":"))
    } else { None };
    let settings = DeviceSettings { name: name.to_string(), wol_enabled: mac.is_some(), mac: mac.unwrap_or_default() };
    let Ok(serial) = serde_json::to_string_pretty(&settings) else {
        return error_response(StatusCode::INTERNAL_SERVER_ERROR, "Setup konnte nicht serialisiert werden".to_string());
    };
    if let Err(error) = std::fs::write(&app.device_file, serial) {
        return error_response(StatusCode::INTERNAL_SERVER_ERROR, format!("Setup konnte nicht gespeichert werden: {error}"));
    }
    *app.device_settings.lock().unwrap_or_else(|e| e.into_inner()) = settings.clone();
    Json(json!({"ok": true, "name": settings.name, "wol_enabled": settings.wol_enabled, "mac": settings.mac})).into_response()
}

/// POST /setup — Einrichtung nur am PC (localhost), wie im Python-Agent.
/// Reihenfolge wie dort: 403 (falscher Ort) -> 409 (schon eingerichtet)
/// -> 400 (Benutzername) -> 400 (Passwort) -> Schreiben -> Log.
pub async fn setup(
    State(app): State<SharedApp>,
    ConnectInfo(addr): ConnectInfo<std::net::SocketAddr>,
    body: Json<SetupRequest>,
) -> Response {
    let host = addr.ip().to_string();
    let local = host == "127.0.0.1" || host == "::1" || host == "localhost";
    if !local {
        return error_response(
            StatusCode::FORBIDDEN,
            "Einrichtung nur am PC (localhost) moeglich".to_string(),
        );
    }
    // Schon eingerichtet? (wie Python: 409)
    {
        let guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
        if guard.credentials.is_some() || guard.token_credentials.is_some() || !app.token.is_empty() {
            return error_response(
                StatusCode::CONFLICT,
                "Zugangsdaten sind bereits eingerichtet".to_string(),
            );
        }
    }
    if body.auth_mode == "token" {
        let mut bytes = [0u8; 32];
        if let Err(error) = getrandom::getrandom(&mut bytes) {
            return error_response(StatusCode::INTERNAL_SERVER_ERROR, format!("Token konnte nicht erzeugt werden: {error}"));
        }
        let token = bytes.iter().map(|byte| format!("{byte:02x}")).collect::<String>();
        let hashed = match create_credentials("token", &token) {
            Ok(credentials) => TokenCredentials { salt: credentials.salt, hash: credentials.hash },
            Err(detail) => return error_response(StatusCode::INTERNAL_SERVER_ERROR, detail),
        };
        let Ok(serial) = serde_json::to_string_pretty(&hashed) else {
            return error_response(StatusCode::INTERNAL_SERVER_ERROR, "Token konnte nicht gespeichert werden".to_string());
        };
        if let Err(error) = std::fs::write(&app.token_file, serial) {
            return error_response(StatusCode::INTERNAL_SERVER_ERROR, format!("Token konnte nicht gespeichert werden: {error}"));
        }
        let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
        guard.token_credentials = Some(hashed);
        log_event(&app, &mut guard, "setup", "Token-Zugang eingerichtet", true);
        return Json(json!({"ok": true, "auth_mode": "token", "token": token})).into_response();
    }
    if body.auth_mode != "basic" {
        return error_response(StatusCode::BAD_REQUEST, "Anmeldeart muss basic oder token sein".to_string());
    }
    let user = body.user.trim().to_string();
    // Einheitlich getrimmt wie Login-QR (`pairing::login_payload_json`) und
    // Android-QR-Parser, damit ein Passwort mit Rand-Leerzeichen im QR nutzbar bleibt.
    let password = body.password.trim().to_string();
    if user.is_empty() {
        return error_response(StatusCode::BAD_REQUEST, "Benutzername fehlt".to_string());
    }
    if password.chars().count() < 8 {
        return error_response(
            StatusCode::BAD_REQUEST,
            "Passwort muss mindestens 8 Zeichen haben".to_string(),
        );
    }
    let credentials = match create_credentials(&user, &password) {
        Ok(credentials) => credentials,
        Err(detail) => return error_response(StatusCode::INTERNAL_SERVER_ERROR, detail),
    };
    let serial = match serde_json::to_string_pretty(&credentials) {
        Ok(serial) => serial,
        Err(error) => {
            return error_response(
                StatusCode::INTERNAL_SERVER_ERROR,
                format!("Speichern fehlgeschlagen: {error}"),
            )
        }
    };
    if let Err(error) = std::fs::write(&app.creds_file, serial) {
        return error_response(
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("Speichern fehlgeschlagen: {error}"),
        );
    }
    let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
    log_event(
        &app,
        &mut guard,
        "setup",
        &format!("Zugangsdaten fuer {user} eingerichtet"),
        true,
    );
    guard.credentials = Some(credentials);
    Json(json!({ "ok": true, "user": user })).into_response()
}

// ---------------- Endpunkte mit Anmeldung (Auth) ----------------

/// Baut den Status (ohne Rollenangabe) – genutzt von `GET /status` und vom
/// Live-Rundruf (`/events/stream`).
pub async fn status_payload(app: &SharedApp) -> serde_json::Value {
    let snap = snapshot(app);
    let seconds = remaining_seconds(snap.pending_at, now_epoch());
    let (power_plan, power_plan_name) = tokio::task::spawn_blocking(detect_active_plan_info_cached)
        .await
        .unwrap_or_else(|_| ("unbekannt".to_string(), String::new()));
    let host = std::env::var("COMPUTERNAME").unwrap_or_else(|_| "?".to_string());
    let name = device_name(app);
    let wol = configured_mac(app).is_some();
    json!({
        "online": true,
        "host": host,
        "device_name": name,
        "power_plan": power_plan,
        "power_plan_name": power_plan_name,
        "pending_shutdown": seconds,
        "pending_seconds": snap.pending_seconds,
        "bind_address": app.bind_host,
        "webui_enabled": snap.webui_enabled,
        "wol_enabled": wol,
        "setup_required": !snap.has_credentials,
        "cors_origins": app.live.origins(),
        "memory_clean": snap.memory_clean,
    })
}

/// GET /status — inklusive echt gelesenem Energieplan und Rolle des Aufrufers.
pub async fn status_ep(State(app): State<SharedApp>, auth: Auth) -> Response {
    let mut value = status_payload(&app).await;
    value["role"] = json!(auth.role);
    Json(value).into_response()
}

/// GET /metrics — CPU-Auslastung, Arbeitsspeicher und Laufzeit.
/// Die erste Anfrage liefert `cpu_percent: null` (zwei Stichproben noetig).
pub async fn metrics_ep(State(app): State<SharedApp>, _auth: Auth) -> Response {
    Json(crate::metrics::read(&app.metrics)).into_response()
}

/// GET /sensors — erweiterte Messwerte: CPU, RAM, GPU, Netzwerk, Datentraeger.
///
/// Datentraeger, Schnittstellen-Zaehler und `nvidia-smi` sind blockierend,
/// deshalb laufen sie in einem eigenen Thread (`spawn_blocking`). Luefter und
/// Temperaturen kommen vom Sensorhelfer ueber den lokalen Mini-Agenten; fehlt
/// er, bleibt es bei `available: false` mit Begruendung.
pub async fn sensors_ep(State(app): State<SharedApp>, _auth: Auth) -> Response {
    let worker = Arc::clone(&app);
    match tokio::task::spawn_blocking(move || {
        crate::sensors::read(&worker.sensors, worker.as_ref())
    })
    .await
    {
        Ok(sensors) => Json(sensors).into_response(),
        Err(error) => error_response(
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("Messwerte konnten nicht gelesen werden: {error}"),
        ),
    }
}

/// POST /clean-memory — fuehrt alle Memory-Clean-Operationen aus (wie Mem Reduct).
///
/// Operationen: Working Sets trimmen, System-File-Cache leeren, Modified Page List
/// flushen, Standby List leeren (Admin), Standby Priority-0 List leeren (Admin),
/// Registry Cache leeren (Win 8.1+), Memory Combine (Win 10+), Volume Cache flushen.
/// Braucht Admin-Rechte fuer Standby-bezogene Operationen.
pub async fn clean_memory_ep(State(app): State<SharedApp>, _auth: WriteAuth) -> Response {
    // Metrik VOR dem Bereinigen lesen
    let before = crate::metrics::read(&app.metrics);
    let result = tokio::time::timeout(
        std::time::Duration::from_secs(15),
        tokio::task::spawn_blocking(move || {
            crate::optimize::clean_memory_full()
        })
    )
    .await
    .ok()
    .and_then(|r| r.ok())
    .unwrap_or((0, false, false, false, false, false, false, false, false));
    let (trimmed, system_cache, modified, standby, standby_prio0, registry, combined, volume, admin) = result;
    // Metrik NACH dem Bereinigen lesen
    let after = crate::metrics::read(&app.metrics);
    let freed_mb = before.ram_used_mb.saturating_sub(after.ram_used_mb);
    crate::app::record_memory_clean(&app, before.ram_used_mb, after.ram_used_mb, trimmed, admin);
    {
        let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
        log_event(
            &app,
            &mut guard,
            "plugin",
            &format!(
                "RAM bereinigt: {} freigegeben ({} -> {} belegt)",
                format_memory_mb(freed_mb),
                format_memory_mb(before.ram_used_mb),
                format_memory_mb(after.ram_used_mb),
            ),
            true,
        );
    }
    Json(json!({
        "admin": admin,
        "trimmed": trimmed,
        "system_cache": system_cache,
        "modified": modified,
        "standby": standby,
        "standby_prio0": standby_prio0,
        "registry": registry,
        "combined": combined,
        "volume": volume,
        "used_mb": after.ram_used_mb,
        "free_mb": after.ram_total_mb.saturating_sub(after.ram_used_mb),
        "before_used_mb": before.ram_used_mb,
        "before_free_mb": before.ram_total_mb.saturating_sub(before.ram_used_mb),
        "freed_mb": freed_mb,
    })).into_response()
}

/// RAM-Menge fuer Meldungen: unter 1 GB in MB, sonst in GB mit Komma.
fn format_memory_mb(mb: u64) -> String {
    if mb >= 1024 {
        format!("{:.1} GB", mb as f64 / 1024.0).replace('.', ",")
    } else {
        format!("{mb} MB")
    }
}

/// GET /warnings — Warnregeln, aktive Warnungen und ausgeloeste Ereignisse
/// (Phase C). Geprueft wird im Agenten (alle 30 s), auch bei geschlossener App;
/// die Android-App zeigt nur an und schickt je Ereignis eine Benachrichtigung.
pub async fn warnings_ep(State(app): State<SharedApp>, _auth: Auth) -> Response {
    Json(crate::warnings::describe(&app)).into_response()
}

/// Body fuer `POST /warnings`: der komplette Regelsatz (wie `/game-config`).
#[derive(Debug, Deserialize)]
pub struct WarningsRequest {
    #[serde(default)]
    pub rules: Vec<crate::warnings::WarningRule>,
}

/// POST /warnings — Regeln ersetzen (nur `admin`); 422 bei ungueltigen Regeln.
pub async fn warnings_save(
    State(app): State<SharedApp>,
    _auth: WriteAuth,
    Json(body): Json<WarningsRequest>,
) -> Response {
    match crate::warnings::save(&app, body.rules) {
        Ok(rules) => {
            let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
            log_event(
                &app,
                &mut guard,
                "warnungen",
                &format!("{} Regeln gespeichert", rules.len()),
                true,
            );
            Json(json!({ "ok": true, "rules": rules })).into_response()
        }
        Err(message) => error_response(StatusCode::UNPROCESSABLE_ENTITY, message),
    }
}

/// Validierung wie FastAPI: fehlend -> 0, sonst 0..=86400, alles uebige -> Fehler.
pub fn parse_delay(query: &[(String, String)]) -> Result<u32, String> {
    match first_query(query, "delay") {
        None => Ok(0),
        Some(raw) => {
            let value: u32 = raw
                .parse()
                .map_err(|_| "Ungueltiger delay-Wert".to_string())?;
            if value > 86400 {
                Err("Ungueltiger delay-Wert".to_string())
            } else {
                Ok(value)
            }
        }
    }
}

/// POST /shutdown?delay= — Herunterfahren planen.
pub async fn shutdown_ep(
    State(app): State<SharedApp>,
    Query(query): Query<Vec<(String, String)>>,
    _auth: WriteAuth,
) -> Response {
    let delay = match parse_delay(&query) {
        Ok(delay) => delay,
        Err(message) => return error_response(StatusCode::UNPROCESSABLE_ENTITY, message),
    };
    match crate::actions::perform_shutdown(&app, delay).await {
        Ok(detail) => Json(json!({ "ok": true, "detail": detail })).into_response(),
        Err(detail) => error_response(StatusCode::INTERNAL_SERVER_ERROR, detail),
    }
}

/// POST /abort — laufendes Herunterfahren abbrechen. `pending` wird nur bei
/// Erfolg (`shutdown /a` Code 0) zurueckgesetzt; bei Fehler gibt es 500 mit
/// `detail`, damit die Anzeige nicht faelschlich "kein Herunterfahren" zeigt.
pub async fn abort_ep(State(app): State<SharedApp>, _auth: WriteAuth) -> Response {
    let worker = Arc::clone(&app);
    let result = tokio::task::spawn_blocking(move || crate::actions::abort_sync(worker.as_ref()))
        .await
        .unwrap_or_else(|_| Err("Abbruch fehlgeschlagen".to_string()));
    match result {
        Ok(detail) => Json(json!({ "ok": true, "detail": detail })).into_response(),
        Err(detail) => error_response(StatusCode::INTERNAL_SERVER_ERROR, detail),
    }
}

/// POST /hibernate — Windows in den Ruhezustand versetzen.
pub async fn hibernate_ep(State(app): State<SharedApp>, _auth: WriteAuth) -> Response {
    match crate::actions::perform_hibernate(&app).await {
        Ok(detail) => Json(json!({ "ok": true, "detail": detail })).into_response(),
        Err(detail) => error_response(StatusCode::INTERNAL_SERVER_ERROR, detail),
    }
}

/// POST /power-plan?name=high|balanced|saver — Energieplan waehlen.
pub async fn power_plan_ep(
    State(app): State<SharedApp>,
    Query(query): Query<Vec<(String, String)>>,
    _auth: WriteAuth,
) -> Response {
    let name = match first_query(&query, "name") {
        Some(name) => name.to_string(),
        None => return error_response(StatusCode::UNPROCESSABLE_ENTITY, "Name fehlt".to_string()),
    };
    if crate::commands::resolve_plan_guid(&name).is_none() {
        return error_response(
            StatusCode::UNPROCESSABLE_ENTITY,
            "Ungueltiger Energieplan".to_string(),
        );
    }
    match crate::actions::perform_power_plan(&app, &name).await {
        Ok(detail) => Json(json!({ "ok": true, "plan": name, "detail": detail })).into_response(),
        Err(detail) => error_response(StatusCode::INTERNAL_SERVER_ERROR, detail),
    }
}

/// GET /power-plans — alle Energieplaene von Windows inklusive eigener Plaene.
pub async fn power_plans_ep(_auth: Auth) -> Response {
    match tokio::task::spawn_blocking(crate::commands::power_plans_snapshot).await {
        Ok(Ok(snapshot)) => Json(snapshot).into_response(),
        Ok(Err(detail)) => error_response(StatusCode::INTERNAL_SERVER_ERROR, detail),
        Err(_) => error_response(
            StatusCode::INTERNAL_SERVER_ERROR,
            "Energieplaene konnten nicht gelesen werden".to_string(),
        ),
    }
}

/// Body fuer `POST /power-plan/create`.
#[derive(Debug, Deserialize)]
pub struct CreatePowerPlanRequest {
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub base: String,
}

/// POST /power-plan/create — eigenen Energieplan als Kopie eines Basisplans anlegen.
pub async fn power_plan_create_ep(
    State(app): State<SharedApp>,
    _auth: WriteAuth,
    Json(body): Json<CreatePowerPlanRequest>,
) -> Response {
    let name = match crate::commands::validate_plan_name(&body.name) {
        Ok(name) => name,
        Err(message) => return error_response(StatusCode::UNPROCESSABLE_ENTITY, message),
    };
    let base = body.base.trim().to_string();
    if !base.is_empty() && crate::commands::resolve_plan_guid(&base).is_none() {
        return error_response(
            StatusCode::UNPROCESSABLE_ENTITY,
            "Ungueltiger Basisplan".to_string(),
        );
    }
    let worker = Arc::clone(&app);
    let result = tokio::task::spawn_blocking(move || {
        crate::actions::create_power_plan_sync(worker.as_ref(), &name, &base)
    })
    .await;
    match result {
        Ok(Ok(plan)) => Json(json!({
            "ok": true,
            "detail": format!("Energieplan '{}' erstellt", plan.name),
            "plan": plan,
        }))
        .into_response(),
        Ok(Err(detail)) => error_response(StatusCode::INTERNAL_SERVER_ERROR, detail),
        Err(_) => error_response(
            StatusCode::INTERNAL_SERVER_ERROR,
            "Energieplan konnte nicht erstellt werden".to_string(),
        ),
    }
}

/// Port-Pruefung wie FastAPI: fehlend -> 9, sonst 1..=65535, alles uebige -> 422.
pub fn parse_port(query: &[(String, String)]) -> Result<u16, String> {
    match first_query(query, "port") {
        None => Ok(9),
        Some(raw) => {
            let port: u16 = raw
                .parse()
                .map_err(|_| "Ungueltiger Port".to_string())?;
            if port < 1 {
                Err("Ungueltiger Port".to_string())
            } else {
                Ok(port)
            }
        }
    }
}

/// POST /wake?mac=&port= — Magic Packet senden (MAC wird sauber geprueft).
pub async fn wake_ep(
    State(app): State<SharedApp>,
    Query(query): Query<Vec<(String, String)>>,
    _auth: WriteAuth,
) -> Response {
    let mac = match first_query(&query, "mac") {
        Some(mac) => mac.to_string(),
        // Ohne Angabe die eingerichtete MAC verwenden (Web-UI, Tray).
        None => match configured_mac(&app) {
            Some(mac) => mac,
            None => {
                return error_response(
                    StatusCode::UNPROCESSABLE_ENTITY,
                    "MAC fehlt und Wake-on-LAN ist nicht eingerichtet".to_string(),
                )
            }
        },
    };
    let port = match parse_port(&query) {
        Ok(port) => port,
        Err(message) => return error_response(StatusCode::UNPROCESSABLE_ENTITY, message),
    };
    let detail = format!("Magic Packet an {mac} (Port {port})");
    let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
    let Some(mac_bytes) = parse_mac(&mac) else {
        // Unlesbare MAC: sauber Fehler melden, statt unkontrolliert abzubrechen.
        log_event(&app, &mut guard, "wake", &detail, false);
        return error_response(StatusCode::INTERNAL_SERVER_ERROR, "Wake fehlgeschlagen".to_string());
    };
    drop(guard);
    let broadcast = configured_broadcast();
    let ok = tokio::task::spawn_blocking(move || send_wol(&mac_bytes, port, &broadcast))
        .await
        .unwrap_or(false);
    let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
    log_event(&app, &mut guard, "wake", &detail, ok);
    if !ok {
        return error_response(
            StatusCode::INTERNAL_SERVER_ERROR,
            "Wake fehlgeschlagen".to_string(),
        );
    }
    Json(json!({ "ok": true, "mac": mac, "port": port })).into_response()
}

/// POST /ping — Verbindungstest vom Handy.
pub async fn ping_ep(State(app): State<SharedApp>, _auth: Auth) -> Response {
    let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
    log_event(&app, &mut guard, "ping", "Verbindungstest vom Handy", true);
    Json(json!({ "ok": true, "detail": "Verbindung steht" })).into_response()
}

/// GET /events — Ringpuffer, neueste zuerst (wie Python list(deque)).
pub async fn events_ep(State(app): State<SharedApp>, _auth: Auth) -> Response {
    let events = {
        let guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
        guard.events.iter().cloned().collect::<Vec<_>>()
    };
    Json(json!({ "events": events })).into_response()
}

/// Validierung wie FastAPI: fehlend -> 200, sonst 1..=1000, alles uebige -> 422.
pub fn parse_lines(query: &[(String, String)]) -> Result<usize, String> {
    match first_query(query, "lines") {
        None => Ok(200),
        Some(raw) => {
            let value: usize = raw
                .parse()
                .map_err(|_| "Ungueltiger lines-Wert".to_string())?;
            if (1..=1000).contains(&value) {
                Ok(value)
            } else {
                Err("Ungueltiger lines-Wert".to_string())
            }
        }
    }
}

/// GET /log?lines= — letzte Zeilen der Logdatei als reinen Text.
pub async fn log_ep(
    State(app): State<SharedApp>,
    Query(query): Query<Vec<(String, String)>>,
    _auth: Auth,
) -> Response {
    let lines = match parse_lines(&query) {
        Ok(lines) => lines,
        Err(message) => return error_response(StatusCode::UNPROCESSABLE_ENTITY, message),
    };
    if !app.log_file.exists() {
        // Paritaet: fehlende Datei -> leerer Text (kein Fehler).
        return String::from("").into_response();
    }
    let file = app.log_file.clone();
    match tokio::task::spawn_blocking(move || tail_lines(&file, lines)).await {
        Ok(Ok(text)) => text.into_response(),
        Ok(Err(error)) => error_response(
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("Log konnte nicht gelesen werden: {error}"),
        ),
        Err(error) => error_response(
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("Log konnte nicht gelesen werden: {error}"),
        ),
    }
}

// ---------------- Plugins und Spiel-Optimierung ----------------

/// GET /plugins — alle bekannten Plugins mit Laufzeitstatus.
pub async fn plugins_ep(State(app): State<SharedApp>, _auth: Auth) -> Response {
    let mut list = crate::plugins::describe(&app);
    list.extend(crate::jsplugins::describe(&app));
    list.sort_by_key(|entry| {
        entry
            .get("name")
            .and_then(|name| name.as_str())
            .unwrap_or_default()
            .to_lowercase()
    });
    Json(json!({ "plugins": list })).into_response()
}

/// Installiert das JavaScript-Plugin mit dieser ID, sonst None.
fn js_manifest(app: &App, id: &str) -> Option<crate::jsplugins::Manifest> {
    crate::jsplugins::manifests(app)
        .into_iter()
        .find(|manifest| manifest.id == id)
}

/// POST /plugins/{id}/install — Plugin aus dem Katalog nachladen.
pub async fn plugin_install(
    State(app): State<SharedApp>,
    Path(id): Path<String>,
    _auth: WriteAuth,
) -> Response {
    let worker = Arc::clone(&app);
    let wanted = id.clone();
    let result = tokio::task::spawn_blocking(move || crate::jsplugins::install_from_store(&worker, &wanted))
        .await
        .unwrap_or_else(|error| Err(format!("Abbruch: {error}")));
    match result {
        Ok(manifest) => {
            let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
            log_event(
                &app,
                &mut guard,
                "plugin",
                &format!("{} installiert", manifest.name),
                true,
            );
            Json(json!({
                "ok": true,
                "id": manifest.id,
                "name": manifest.name,
                "version": manifest.version,
            }))
            .into_response()
        }
        Err(message) => {
            let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
            log_event(&app, &mut guard, "plugin", &message, false);
            error_response(StatusCode::BAD_REQUEST, message)
        }
    }
}

/// DELETE /plugins/{id} — installiertes Plugin entfernen.
pub async fn plugin_delete(
    State(app): State<SharedApp>,
    Path(id): Path<String>,
    _auth: WriteAuth,
) -> Response {
    let worker = Arc::clone(&app);
    let wanted = id.clone();
    // `uninstall` stoppt ein laufendes Plugin (bis 3 s Wartezeit) -> nicht im Async-Worker.
    let result = tokio::task::spawn_blocking(move || crate::jsplugins::uninstall(&worker, &wanted))
        .await
        .unwrap_or_else(|error| Err(format!("Abbruch: {error}")));
    match result {
        Ok(()) => {
            let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
            log_event(&app, &mut guard, "plugin", &format!("{id} entfernt"), true);
            Json(json!({ "ok": true, "id": id })).into_response()
        }
        Err(message) => {
            let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
            log_event(&app, &mut guard, "plugin", &message, false);
            error_response(StatusCode::BAD_REQUEST, message)
        }
    }
}

/// GET /plugins/{id}/bundle — installiertes Plugin als Paket (JSON).
///
/// Damit kann ein Plugin vom PC in den Katalog uebernommen oder auf ein
/// anderes Geraet uebertragen werden.
pub async fn plugin_bundle(
    State(app): State<SharedApp>,
    Path(id): Path<String>,
    _auth: Auth,
) -> Response {
    match crate::jsplugins::bundle_of(&app, &id) {
        Ok(bundle) => Json(bundle).into_response(),
        Err(message) => error_response(StatusCode::NOT_FOUND, message),
    }
}

/// GET /plugins/{id}/settings — Schema und aktuelle Werte (Phase G4).
///
/// Lesen darf jeder Angemeldete (auch `viewer`); das Manifest und die Werte
/// sind keine Geheimnisse.
pub async fn plugin_settings_get(
    State(app): State<SharedApp>,
    Path(id): Path<String>,
    _auth: Auth,
) -> Response {
    match crate::jsplugins::describe_settings(&app, &id) {
        Ok(value) => Json(value).into_response(),
        Err(message) => error_response(StatusCode::NOT_FOUND, message),
    }
}

/// Body fuer `POST /plugins/{id}/settings`.
#[derive(Debug, Deserialize)]
pub struct PluginSettingsRequest {
    #[serde(default)]
    pub values: serde_json::Map<String, Value>,
}

/// POST /plugins/{id}/settings — Werte pruefen und speichern (nur `admin`).
///
/// Unbekannter Schluessel -> 400, ungueltiger Wert -> 422, unbekanntes
/// Plugin -> 404. Die Antwort enthaelt immer den vollstaendigen Satz.
pub async fn plugin_settings_set(
    State(app): State<SharedApp>,
    Path(id): Path<String>,
    _auth: WriteAuth,
    Json(body): Json<PluginSettingsRequest>,
) -> Response {
    match crate::jsplugins::save_values(&app, &id, &body.values) {
        Ok(values) => {
            let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
            log_event(
                &app,
                &mut guard,
                "plugin",
                &format!("{id}: Einstellungen gespeichert"),
                true,
            );
            Json(json!({ "ok": true, "values": values })).into_response()
        }
        Err(problem) => {
            let status = match problem {
                crate::jsplugins::SettingsProblem::NotFound(_) => StatusCode::NOT_FOUND,
                crate::jsplugins::SettingsProblem::UnknownKey(_) => StatusCode::BAD_REQUEST,
                crate::jsplugins::SettingsProblem::Invalid(_) => StatusCode::UNPROCESSABLE_ENTITY,
            };
            error_response(status, problem.message().to_string())
        }
    }
}

/// GET /plugin-catalog und GET /plugin-bundles — Marktplatz aus dem lokalen
/// Plugin-Store (ohne Code, ohne Netz).
pub async fn plugin_catalog_ep(State(app): State<SharedApp>, _auth: Auth) -> Response {
    Json(crate::jsplugins::store_listing(&app)).into_response()
}

/// GET /plugin-bundles/{id} — Paket-JSON aus dem lokalen Store, exakt wie gespeichert.
pub async fn plugin_bundle_store(
    State(app): State<SharedApp>,
    Path(id): Path<String>,
    _auth: Auth,
) -> Response {
    let Some(entry) = crate::jsplugins::index_entry(&app, &id) else {
        return error_response(StatusCode::NOT_FOUND, format!("Paket '{id}' ist nicht im Store"));
    };
    match crate::jsplugins::read_package(&app, &entry) {
        Ok(text) => ([(axum::http::header::CONTENT_TYPE, "application/json")], text).into_response(),
        Err(message) => error_response(StatusCode::INTERNAL_SERVER_ERROR, message),
    }
}

/// POST /plugin-bundles/{id}/import — Plugin-Paket in den lokalen Store
/// importieren (z. B. vom Android-Cache), ohne es zu installieren.
pub async fn plugin_bundle_import(
    State(app): State<SharedApp>,
    Path(id): Path<String>,
    _auth: WriteAuth,
    Json(payload): Json<Value>,
) -> Response {
    let text = match serde_json::to_string(&payload) {
        Ok(text) => text,
        Err(error) => {
            return error_response(
                StatusCode::BAD_REQUEST,
                format!("Paket konnte nicht serialisiert werden: {error}"),
            )
        }
    };
    let text_len = text.len();
    let worker = Arc::clone(&app);
    let wanted = id.clone();
    let result = tokio::task::spawn_blocking(move || {
        crate::jsplugins::import_bundle(&worker, &wanted, &text)
    })
    .await
    .unwrap_or_else(|error| Err(format!("Abbruch: {error}")));
    match result {
        Ok(entry) => {
            let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
            log_event(
                &app,
                &mut guard,
                "plugin",
                &format!("{} in Store importiert", entry.id),
                true,
            );
            Json(json!({
                "ok": true,
                "id": entry.id,
                "name": entry.name,
                "version": entry.version,
                "sha256": entry.sha256,
                "size": text_len,
            }))
            .into_response()
        }
        Err(message) => {
            let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
            log_event(&app, &mut guard, "plugin", &message, false);
            error_response(StatusCode::BAD_REQUEST, message)
        }
    }
}

/// POST /plugin-catalog/refresh — GitHub-Feed manuell in den Store holen (nur WriteAuth).
pub async fn plugin_catalog_refresh(State(app): State<SharedApp>, _auth: WriteAuth) -> Response {
    let worker = Arc::clone(&app);
    let result = tokio::task::spawn_blocking(move || crate::jsplugins::refresh_store(&worker))
        .await
        .unwrap_or_else(|error| Err(format!("Abbruch: {error}")));
    let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
    match result {
        Ok(value) => {
            let text = value["message"].as_str().unwrap_or("Plugin-Store aktualisiert").to_string();
            log_event(&app, &mut guard, "plugin", &text, true);
            Json(value).into_response()
        }
        Err(message) => {
            log_event(&app, &mut guard, "plugin", &message, false);
            error_response(StatusCode::BAD_GATEWAY, message)
        }
    }
}

/// POST /plugins/{id}/start?game=&auto= — Plugin starten (nur auf Knopfdruck).
///
/// `auto=1` bedeutet: der Agent erkennt selbst das laufende Spiel aus der
/// gescannten Liste. Es gibt bewusst **keinen** Hintergrund-Waechter, der
/// 24/7 lauscht – gestartet wird nur, was angefordert wird.
pub async fn plugin_start(
    State(app): State<SharedApp>,
    Path(id): Path<String>,
    Query(query): Query<Vec<(String, String)>>,
    _auth: WriteAuth,
) -> Response {
    let auto = first_query(&query, "auto")
        .and_then(parse_query_bool)
        .unwrap_or(false);
    let mut game = first_query(&query, "game").map(|value| value.to_string());

    if game.is_none() && auto {
        let (games, _) = crate::games::cached(&app);
        match crate::games::find_running(&games) {
            Some(found) => game = Some(found.exe),
            None => {
                let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
                log_event(
                    &app,
                    &mut guard,
                    "game-mode",
                    "kein laufendes Spiel erkannt",
                    false,
                );
                return error_response(
                    StatusCode::CONFLICT,
                    "Kein laufendes Spiel erkannt. Erst Spiele scannen oder eines aus der Liste waehlen."
                        .to_string(),
                );
            }
        }
    }

    let confirmed = if id == "game-optimizer" {
        match first_query(&query, "confirmed").and_then(|value| serde_json::from_str::<Vec<String>>(value).ok()) {
            Some(names) if names == crate::games::load_config(&app).kill_list => Some(names),
            _ => return error_response(StatusCode::CONFLICT, "Prozessliste fehlt oder hat sich geändert. Bitte erneut bestätigen.".to_string()),
        }
    } else { None };

    // JavaScript-Plugin? Dann laeuft es im Agenten, nicht als EXE.
    if js_manifest(&app, &id).is_some() {
        return match crate::jsplugins::start_confirmed(&app, &id, game, auto, confirmed) {
            Ok(value) => Json(value).into_response(),
            Err(message) => {
                let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
                log_event(&app, &mut guard, "plugin", &message, false);
                error_response(StatusCode::BAD_REQUEST, message)
            }
        };
    }

    if id == "game-optimizer" {
        return error_response(StatusCode::CONFLICT, "Der alte Optimierer unterstützt keine Prozessbestätigung.".to_string());
    }

    match crate::plugins::start(&app, &id, game, auto) {
        Ok(value) => Json(value).into_response(),
        Err(message) => {
            let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
            log_event(&app, &mut guard, "plugin", &message, false);
            error_response(StatusCode::BAD_REQUEST, message)
        }
    }
}

/// POST /plugins/{id}/stop — Plugin sauber beenden (Energieplan wird zurueckgesetzt).
pub async fn plugin_stop(
    State(app): State<SharedApp>,
    Path(id): Path<String>,
    _auth: WriteAuth,
) -> Response {
    if js_manifest(&app, &id).is_some() {
        let worker = Arc::clone(&app);
        let wanted = id.clone();
        let result = tokio::task::spawn_blocking(move || crate::jsplugins::stop(&worker, &wanted))
            .await
            .unwrap_or_else(|_| Err("Abbruch fehlgeschlagen".to_string()));
        return match result {
            Ok(detail) => Json(json!({ "ok": true, "id": id, "detail": detail })).into_response(),
            Err(message) => error_response(StatusCode::CONFLICT, message),
        };
    }

    let run = match crate::plugins::take_run(&app, &id) {
        Ok(run) => run,
        Err(message) => return error_response(StatusCode::CONFLICT, message),
    };
    let detail = tokio::task::spawn_blocking(move || crate::plugins::stop_run(run))
        .await
        .unwrap_or_else(|_| "Abbruch fehlgeschlagen".to_string());
    let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
    log_event(&app, &mut guard, "plugin", &format!("{id} {detail}"), true);
    Json(json!({ "ok": true, "id": id, "detail": detail })).into_response()
}

/// POST /plugins/{id}/autostart?enabled=1|0 — Auto-Start einer JavaScript-App
/// setzen (nur `admin`, CSRF/Auth wie Start/Stop). `game-optimizer` und
/// unbekannte/EXE-Apps werden abgelehnt. Manuelles Start/Stop aendert diese
/// Einstellung nicht; sie greift nur einmal beim Dienststart.
pub async fn plugin_autostart(
    State(app): State<SharedApp>,
    Path(id): Path<String>,
    Query(query): Query<Vec<(String, String)>>,
    _auth: WriteAuth,
) -> Response {
    let enabled = match first_query(&query, "enabled").and_then(parse_query_bool) {
        Some(enabled) => enabled,
        None => {
            return error_response(
                StatusCode::BAD_REQUEST,
                "enabled muss 1/0 oder true/false sein".to_string(),
            )
        }
    };
    match crate::jsplugins::set_autostart(&app, &id, enabled) {
        Ok(auto_start) => {
            let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
            log_event(
                &app,
                &mut guard,
                "plugin",
                &format!("{id}: Auto-Start {}", if auto_start { "an" } else { "aus" }),
                true,
            );
            Json(json!({ "ok": true, "id": id, "auto_start": auto_start })).into_response()
        }
        Err(message) => error_response(StatusCode::BAD_REQUEST, message),
    }
}

/// GET /plugins/{id}/output?lines= — Ausgabe des Plugins als reiner Text.
pub async fn plugin_output(
    State(app): State<SharedApp>,
    Path(id): Path<String>,
    Query(query): Query<Vec<(String, String)>>,
    _auth: Auth,
) -> Response {
    let lines = match parse_lines(&query) {
        Ok(lines) => lines,
        Err(message) => return error_response(StatusCode::UNPROCESSABLE_ENTITY, message),
    };
    if js_manifest(&app, &id).is_some() {
        return crate::jsplugins::output(&app, &id, lines).into_response();
    }
    crate::plugins::output(&app, &id, lines).into_response()
}

/// GET /plugins/{id}/data — freie Daten des Plugins (`data.json`, Phase M1).
pub async fn plugin_data(
    State(app): State<SharedApp>,
    Path(id): Path<String>,
    _auth: Auth,
) -> Response {
    Json(crate::jsplugins::load_data(&app, &id)).into_response()
}

/// GET /plugins/{id}/events — strukturierte Ereignisse des Plugins (Phase M1).
pub async fn plugin_events(
    State(app): State<SharedApp>,
    Path(id): Path<String>,
    _auth: Auth,
) -> Response {
    Json(crate::jsplugins::plugin_events(&app, &id)).into_response()
}

/// GET /plugins/{id}/update — prüft, ob eine neuere Version im Katalog
/// verfuegbar ist (Phase M2).
pub async fn plugin_update_check(
    State(app): State<SharedApp>,
    Path(id): Path<String>,
    _auth: Auth,
) -> Response {
    let worker = Arc::clone(&app);
    let wanted = id.clone();
    // Katalog/Download laufen ueber curl (bis 20 s) -> nicht im Async-Worker.
    let result = tokio::task::spawn_blocking(move || {
        crate::jsplugins::plugin_update_available(&worker, &wanted)
    })
    .await
    .unwrap_or_else(|error| Err(format!("Abbruch: {error}")));
    match result {
        Ok(value) => Json(value).into_response(),
        Err(message) => error_response(StatusCode::NOT_FOUND, message),
    }
}

/// POST /plugins/{id}/update — installiert eine neuere Version aus dem Katalog
/// mit Backup des alten Plugin-Ordners (Phase M2).
pub async fn plugin_update(
    State(app): State<SharedApp>,
    Path(id): Path<String>,
    _auth: WriteAuth,
) -> Response {
    let worker = Arc::clone(&app);
    let wanted = id.clone();
    let result = tokio::task::spawn_blocking(move || crate::jsplugins::plugin_update(&worker, &wanted))
        .await
        .unwrap_or_else(|error| Err(format!("Abbruch: {error}")));
    match result {
        Ok(manifest) => {
            let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
            log_event(
                &app,
                &mut guard,
                "plugin",
                &format!("{} auf v{} aktualisiert", manifest.name, manifest.version),
                true,
            );
            Json(json!({
                "ok": true,
                "id": manifest.id,
                "version": manifest.version,
            }))
            .into_response()
        }
        Err(message) => {
            let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
            log_event(&app, &mut guard, "plugin", &message, false);
            error_response(StatusCode::BAD_REQUEST, message)
        }
    }
}

/// GET /games — zuletzt gescannte Spiele (aus `games.json`) plus die manuell
/// hinzugefuegten, jeweils inkl. `running` und `hidden`.
///
/// Die Konfiguration wird nur gelesen (`games::load_config`), der Endpunkt
/// braucht deshalb weiterhin keine Schreibrechte. Ausgeblendete Spiele bleiben
/// in der Antwort – die App filtert selbst.
pub async fn games_ep(State(app): State<SharedApp>, _auth: Auth) -> Response {
    let worker = Arc::clone(&app);
    let (scanned, scanned_at, config, running) = tokio::task::spawn_blocking(move || {
        let (scanned, scanned_at) = crate::games::cached(&worker);
        let config = crate::games::load_config(&worker);
        let running = crate::games::running_exes();
        (scanned, scanned_at, config, running)
    })
    .await
    .unwrap_or_default();
    let entries = crate::games::merge_games(&scanned, &config);
    let list: Vec<serde_json::Value> = entries
        .iter()
        .map(|entry| {
            let game = &entry.game;
            let is_running = crate::games::file_name(&game.exe)
                .map(|name| running.contains(&name.to_ascii_lowercase()))
                .unwrap_or(false);
            json!({
                "name": game.name,
                "exe": game.exe,
                "source": game.source,
                "appid": game.appid.unwrap_or(0),
                "running": is_running,
                "hidden": entry.hidden,
            })
        })
        .collect();
    Json(json!({ "scanned_at": scanned_at, "games": list })).into_response()
}

/// GET /apps/data — lokaler PC-Scan fuer die Web-UI: laufende Apps (inkl.
/// Risiko-Einstufung und Einzelprozessen) und Autostart-Eintraege.
/// Braucht nur Leserecht (`Auth`), aendert nichts.
pub async fn apps_ep(State(app): State<SharedApp>, _auth: Auth) -> Response {
    let worker = Arc::clone(&app);
    let result = tokio::task::spawn_blocking(move || {
        let (games, _) = crate::games::cached(&worker);
        let game_processes: std::collections::HashSet<String> = games
            .iter()
            .filter_map(|game| {
                std::path::Path::new(&game.exe)
                    .file_name()
                    .map(|name| name.to_string_lossy().to_ascii_lowercase())
            })
            .collect();
        (
            crate::apps::running_apps(&game_processes),
            crate::apps::autostart_entries(),
        )
    })
    .await;
    match result {
        Ok((running, autostart)) => Json(json!({
            "scanned_at": chrono::Local::now().format("%Y-%m-%d %H:%M:%S").to_string(),
            "running": running,
            "autostart": autostart,
        }))
        .into_response(),
        Err(error) => error_response(
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("App-Scan fehlgeschlagen: {error}"),
        ),
    }
}

/// Requestbody fuer `POST /installed-apps/launch`.
#[derive(Deserialize)]
pub struct InstalledAppLaunchRequest {
    #[serde(default)]
    pub id: String,
}

/// GET /installed-apps — installierte Programme des PCs (dieselbe Quelle wie
/// die App-Liste in den Windows-Einstellungen: Registry-Uninstall-Schluessel).
/// `?refresh=1` umgeht den kurzen Scan-Cache. Nur Lesen.
pub async fn installed_apps_ep(
    State(_app): State<SharedApp>,
    Query(params): Query<Vec<(String, String)>>,
    _auth: Auth,
) -> Response {
    let refresh = first_query(&params, "refresh")
        .and_then(parse_query_bool)
        .unwrap_or(false);
    match tokio::task::spawn_blocking(move || crate::installed::list(refresh)).await {
        Ok(apps) => Json(json!({
            "scanned_at": chrono::Local::now().format("%Y-%m-%d %H:%M:%S").to_string(),
            "count": apps.len(),
            "apps": apps,
        }))
        .into_response(),
        Err(error) => error_response(
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("Programm-Scan fehlgeschlagen: {error}"),
        ),
    }
}

/// POST /installed-apps/launch — ein Programm aus der zuletzt gescannten Liste
/// auf dem PC starten. Nur Kennungen aus dem Scan-Ergebnis sind erlaubt (kein
/// frei waehlbarer Pfad). Braucht Schreibrechte (`admin`).
pub async fn installed_app_launch(
    State(app): State<SharedApp>,
    _auth: WriteAuth,
    Json(body): Json<InstalledAppLaunchRequest>,
) -> Response {
    let id = body.id.trim().to_string();
    if id.is_empty() {
        return error_response(StatusCode::UNPROCESSABLE_ENTITY, "Kennung fehlt.".to_string());
    }
    let result = tokio::task::spawn_blocking(move || crate::installed::launch(&id)).await;
    match result {
        Ok(Ok(program)) => {
            let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
            log_event(
                &app,
                &mut guard,
                "programm",
                &format!("{} gestartet", program.name),
                true,
            );
            Json(json!({"ok": true, "name": program.name, "exe": program.exe})).into_response()
        }
        Ok(Err(crate::installed::LaunchError::NotFound)) => error_response(
            StatusCode::NOT_FOUND,
            "Programm nicht gefunden. Bitte die Liste aktualisieren.".to_string(),
        ),
        Ok(Err(crate::installed::LaunchError::NotLaunchable)) => error_response(
            StatusCode::UNPROCESSABLE_ENTITY,
            "Für dieses Programm ist keine Startdatei bekannt.".to_string(),
        ),
        Ok(Err(crate::installed::LaunchError::Failed(detail))) => {
            let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
            log_event(
                &app,
                &mut guard,
                "programm",
                &format!("Start fehlgeschlagen: {detail}"),
                false,
            );
            error_response(StatusCode::INTERNAL_SERVER_ERROR, detail)
        }
        Err(error) => error_response(
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("Start fehlgeschlagen: {error}"),
        ),
    }
}

/// POST /games/browse — Ordner und EXE-Dateien innerhalb konfigurierter Spielordner.
pub async fn games_browse(
    State(app): State<SharedApp>,
    _auth: WriteAuth,
    Json(request): Json<GamesBrowseRequest>,
) -> Response {
    match tokio::task::spawn_blocking(move || {
        let roots: Vec<_> = crate::games::load_config(&app)
            .scan_paths
            .into_iter()
            .filter(|root| crate::games::browse_root(std::path::Path::new(root)))
            .collect();
        let (entries, truncated) = if let Some(root) = request.root {
            if !roots.contains(&root) {
                return error_response(StatusCode::FORBIDDEN, "Spielordner ist nicht freigegeben.".to_string());
            }
            match crate::games::browse_files(std::path::Path::new(&root), std::path::Path::new(&request.path)) {
                Ok(result) => result,
                Err(_) => return error_response(StatusCode::BAD_REQUEST, "Ordner kann nicht geöffnet werden.".to_string()),
            }
        } else {
            (Vec::new(), false)
        };
        Json(json!({ "roots": roots, "entries": entries, "truncated": truncated })).into_response()
    }).await {
        Ok(response) => response,
        Err(_) => error_response(StatusCode::INTERNAL_SERVER_ERROR, "Ordnerabfrage fehlgeschlagen.".to_string()),
    }
}

#[derive(serde::Deserialize)]
pub struct GamesBrowseRequest {
    root: Option<String>,
    #[serde(default)]
    path: String,
}

/// POST /games/scan — Spiele suchen (Epic, GOG, eigene Ordner).
pub async fn games_scan_ep(State(app): State<SharedApp>, _auth: WriteAuth) -> Response {
    let worker = Arc::clone(&app);
    let result = tokio::task::spawn_blocking(move || crate::games::scan_and_store(&worker)).await;
    match result {
        Ok(games) => {
            let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
            log_event(
                &app,
                &mut guard,
                "games-scan",
                &format!("{} Spiele gefunden", games.len()),
                true,
            );
            Json(json!({ "ok": true, "count": games.len(), "games": games })).into_response()
        }
        Err(error) => error_response(
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("Scan fehlgeschlagen: {error}"),
        ),
    }
}

/// GET /game-config — Einstellungen der Spiel-Optimierung.
pub async fn game_config_get(State(app): State<SharedApp>, _auth: Auth) -> Response {
    Json(crate::games::load_config(&app)).into_response()
}

/// POST /game-config — Kill-Liste, eigene Suchordner, Automatik, ausgeblendete
/// und manuell hinzugefuegte Spiele speichern.
pub async fn game_config_set(
    State(app): State<SharedApp>,
    _auth: WriteAuth,
    Json(mut config): Json<crate::games::GameConfig>,
) -> Response {
    // Manuelle Spiele ohne Quelle eindeutig markieren, damit die App sie erkennt.
    crate::games::fill_custom_source(&mut config);
    match crate::games::save_config(&app, &config) {
        Ok(()) => {
            let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
            log_event(
                &app,
                &mut guard,
                "game-config",
                &format!(
                    "{} Apps, {} Ordner, automatisch {}, {} ausgeblendet, {} manuell",
                    config.kill_list.len(),
                    config.scan_paths.len(),
                    if config.auto { "an" } else { "aus" },
                    config.hidden.len(),
                    config.custom.len()
                ),
                true,
            );
            Json(json!({ "ok": true })).into_response()
        }
        Err(message) => error_response(
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("Speichern fehlgeschlagen: {message}"),
        ),
    }
}

// ---------------- DSH-Chats (Lesen und Senden) ----------------

/// JSON-Antwort mit `Cache-Control: no-store` (Chat-Inhalte nie cachen).
fn chat_json<T: serde::Serialize>(status: StatusCode, body: &T) -> Response {
    let mut response = (status, Json(body)).into_response();
    response
        .headers_mut()
        .insert(CACHE_CONTROL, HeaderValue::from_static("no-store"));
    response
}

/// Fehlerantwort der Chat-Endpunkte, ebenfalls ohne Caching.
fn chat_error(status: StatusCode, detail: impl Into<String>) -> Response {
    let detail = detail.into();
    chat_json(status, &json!({ "detail": detail }))
}

/// `limit` fuer `/chat/messages`: Standard 80, Zahlenwerte auf 1..=200 klemmen.
fn parse_chat_limit(query: &[(String, String)]) -> usize {
    match first_query(query, "limit").and_then(|value| value.trim().parse::<i128>().ok()) {
        Some(value) => value.clamp(1, crate::chat::MAX_LIMIT as i128) as usize,
        None => crate::chat::DEFAULT_LIMIT,
    }
}

/// GET /chat/sessions — die neuesten DSH-Sitzungen (max. 30, neueste zuerst).
/// Nur lesen; Datei-I/O laeuft in `spawn_blocking`.
pub async fn chat_sessions_ep(_auth: Auth) -> Response {
    match tokio::task::spawn_blocking(crate::chat::list_sessions).await {
        Ok(sessions) => chat_json(StatusCode::OK, &json!({ "sessions": sessions })),
        Err(_) => chat_error(
            StatusCode::INTERNAL_SERVER_ERROR,
            "Sitzungen konnten nicht gelesen werden",
        ),
    }
}

/// GET /chat/messages?session=<id>&limit=<n> — sichtbare Nachrichten einer
/// DSH-Sitzung. Unbekannte/ungueltige IDs ergeben 404, kaputte Dateien 500;
/// Fehlerdetails enthalten nie Pfade oder Inhalte.
pub async fn chat_messages_ep(
    _auth: Auth,
    Query(params): Query<Vec<(String, String)>>,
) -> Response {
    let id = first_query(&params, "session").unwrap_or("").to_string();
    let limit = parse_chat_limit(&params);
    match tokio::task::spawn_blocking(move || crate::chat::session_messages(&id, limit)).await {
        Ok(Ok(body)) => chat_json(StatusCode::OK, &body),
        Ok(Err(crate::chat::ChatError::NotFound)) => {
            chat_error(StatusCode::NOT_FOUND, crate::chat::ChatError::NotFound.detail())
        }
        Ok(Err(crate::chat::ChatError::Read)) | Err(_) => chat_error(
            StatusCode::INTERNAL_SERVER_ERROR,
            crate::chat::ChatError::Read.detail(),
        ),
    }
}

/// Body fuer `POST /chat/send`.
#[derive(Debug, Deserialize)]
pub struct ChatSendRequest {
    #[serde(rename = "sessionId", default)]
    pub session_id: String,
    #[serde(default)]
    pub text: String,
}

/// POST /chat/send — sendet `{sessionId, text}` an die DSH-Host-Bruecke
/// (`DSH_BRIDGE_URL`, Default `http://127.0.0.1:17890`). Nur `admin`
/// (`WriteAuth`); ungueltige Eingaben 400, Bridge-Fehlerantwort 502,
/// nicht erreichbare Bruecke 503. Nachrichteninhalte werden nie geloggt.
pub async fn chat_send_ep(
    _auth: WriteAuth,
    payload: Result<Json<ChatSendRequest>, JsonRejection>,
) -> Response {
    let Json(body) = match payload {
        Ok(body) => body,
        Err(_) => return chat_error(StatusCode::BAD_REQUEST, "Ungueltiger JSON-Body"),
    };
    if let Err(detail) = crate::chat::validate_send(&body.session_id, &body.text) {
        return chat_error(StatusCode::BAD_REQUEST, detail);
    }
    match tokio::task::spawn_blocking(move || {
        crate::chat::send_prompt(&body.session_id, &body.text)
    })
    .await
    {
        Ok(Ok(())) => chat_json(StatusCode::OK, &json!({ "ok": true })),
        Ok(Err(crate::chat::SendError::Bridge(detail))) => {
            chat_error(StatusCode::BAD_GATEWAY, detail)
        }
        Ok(Err(crate::chat::SendError::Unreachable)) | Err(_) => chat_error(
            StatusCode::SERVICE_UNAVAILABLE,
            "Chat-Bruecke nicht erreichbar. Laeuft DSH mit der Chat-Bruecke?",
        ),
    }
}

// ---------------- Benutzer und Rollen (Phase 3) ----------------

/// Body fuer `POST /users`.
#[derive(Debug, Deserialize)]
pub struct NewUserRequest {
    #[serde(default)]
    pub user: String,
    #[serde(default)]
    pub password: String,
    #[serde(default)]
    pub role: String,
}

/// Schreibt `credentials.json` neu (Rollen und Benutzerliste inklusive).
fn save_credentials_file(app: &App, credentials: &Credentials) -> Result<(), String> {
    let serial = serde_json::to_string_pretty(credentials)
        .map_err(|error| format!("Serialisieren fehlgeschlagen: {error}"))?;
    std::fs::write(&app.creds_file, serial)
        .map_err(|error| format!("Speichern fehlgeschlagen: {error}"))
}

/// GET /users — Hauptbenutzer und weitere Benutzer mit Rolle (ohne Hashes).
/// Nur Administratoren; `viewer` bekommt 403.
pub async fn users_ep(State(app): State<SharedApp>, auth: Auth) -> Response {
    if !auth.is_admin() {
        return error_response(
            StatusCode::FORBIDDEN,
            "Benutzerverwaltung nur fuer Administratoren".to_string(),
        );
    }
    let guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
    let Some(credentials) = guard.credentials.as_ref() else {
        return Json(json!({
            "primary": serde_json::Value::Null,
            "users": [],
            "cors_origins": app.live.origins(),
        }))
        .into_response();
    };
    let users = credentials
        .users
        .iter()
        .filter(|entry| entry.is_usable())
        .map(|entry| json!({ "user": entry.user, "role": entry.role() }))
        .collect::<Vec<_>>();
    let primary = if credentials.is_usable() {
        json!({ "user": credentials.user, "role": credentials.role() })
    } else {
        serde_json::Value::Null
    };
    Json(json!({
        "primary": primary,
        "users": users,
        "cors_origins": app.live.origins(),
    }))
    .into_response()
}

/// POST /users — Benutzer anlegen oder (gleicher Name) Passwort/Rolle ersetzen.
/// Der Hauptbenutzer bleibt unveraendert; nur Administratoren duerfen das.
pub async fn user_add(
    State(app): State<SharedApp>,
    auth: WriteAuth,
    Json(body): Json<NewUserRequest>,
) -> Response {
    if !auth.0.is_admin() {
        return error_response(
            StatusCode::FORBIDDEN,
            "Nur Administratoren duerfen Benutzer verwalten".to_string(),
        );
    }
    let user = body.user.trim().to_string();
    let password = body.password.clone();
    if user.is_empty() || user.chars().count() > 64 {
        return error_response(
            StatusCode::BAD_REQUEST,
            "Benutzername muss 1 bis 64 Zeichen haben".to_string(),
        );
    }
    if password.chars().count() < 8 {
        return error_response(
            StatusCode::BAD_REQUEST,
            "Passwort muss mindestens 8 Zeichen haben".to_string(),
        );
    }
    let role = parse_role(&body.role);
    let created = match create_credentials(&user, &password) {
        Ok(credentials) => credentials,
        Err(detail) => return error_response(StatusCode::INTERNAL_SERVER_ERROR, detail),
    };

    let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
    let Some(mut credentials) = guard.credentials.clone() else {
        return error_response(
            StatusCode::CONFLICT,
            "Noch keine Zugangsdaten eingerichtet".to_string(),
        );
    };
    if user == credentials.user {
        return error_response(
            StatusCode::CONFLICT,
            "Der Hauptbenutzer kann hier nicht geaendert werden".to_string(),
        );
    }
    let entry = UserEntry {
        user: user.clone(),
        salt: created.salt,
        hash: created.hash,
        role: role.to_string(),
    };
    match credentials.users.iter_mut().find(|existing| existing.user == user) {
        Some(existing) => *existing = entry,
        None => credentials.users.push(entry),
    }
    if let Err(error) = save_credentials_file(&app, &credentials) {
        return error_response(StatusCode::INTERNAL_SERVER_ERROR, error);
    }
    guard.credentials = Some(credentials);
    log_event(
        &app,
        &mut guard,
        "benutzer",
        &format!("{user} als {role} gespeichert"),
        true,
    );
    Json(json!({ "ok": true, "user": user, "role": role })).into_response()
}

/// DELETE /users/{user} — weiteren Benutzer entfernen (Hauptbenutzer bleibt).
pub async fn user_delete(
    State(app): State<SharedApp>,
    Path(user): Path<String>,
    auth: WriteAuth,
) -> Response {
    if !auth.0.is_admin() {
        return error_response(
            StatusCode::FORBIDDEN,
            "Nur Administratoren duerfen Benutzer verwalten".to_string(),
        );
    }
    let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
    let Some(mut credentials) = guard.credentials.clone() else {
        return error_response(
            StatusCode::NOT_FOUND,
            "Keine Benutzer eingerichtet".to_string(),
        );
    };
    if user == credentials.user {
        return error_response(
            StatusCode::CONFLICT,
            "Der Hauptbenutzer kann nicht geloescht werden".to_string(),
        );
    }
    let before = credentials.users.len();
    credentials.users.retain(|entry| entry.user != user);
    if credentials.users.len() == before {
        return error_response(
            StatusCode::NOT_FOUND,
            format!("Benutzer '{user}' nicht gefunden"),
        );
    }
    if let Err(error) = save_credentials_file(&app, &credentials) {
        return error_response(StatusCode::INTERNAL_SERVER_ERROR, error);
    }
    guard.credentials = Some(credentials);
    log_event(
        &app,
        &mut guard,
        "benutzer",
        &format!("{user} entfernt"),
        true,
    );
    Json(json!({ "ok": true, "removed": user })).into_response()
}

// ---------------- Wake & Auto-Login (ADR-002) ----------------

/// Body fuer `POST /auto-logon`. Das Windows-Passwort wird im Klartext
/// erwartet (HKLM\Winlogon verlangt das) und liegt nach dem Import nur
/// transient in einer temporaeren `.reg`-Datei. Der Aufruf verlangt die
/// zusaetzliche Bestaetigungskopfzeile `X-Allow-Insecure-Autologon: 1`,
/// damit das Frontend die Risiken explizit gemacht hat.
#[derive(Debug, Deserialize)]
pub struct AutoLogonRequest {
    /// `true` = ARM (One-Shot-Registry setzen), `false` = DISARM.
    #[serde(default)]
    pub enabled: bool,
    /// Windows-Benutzername. Pflicht fuer ARM.
    #[serde(default)]
    pub user: String,
    /// Windows-Passwort im Klartext. Pflicht fuer ARM. Wird ausschliesslich
    /// fuer den `reg.exe import` benutzt und sofort wieder vergessen — der
    /// Agent speichert **kein** Klartext, `credentials.json` enthaelt nur
    /// PBKDF2-Hashes fuer den Agent-Login (siehe `auth::create_credentials`).
    #[serde(default)]
    pub password: String,
}

/// GET /auto-logon — Status aus HKLM lesen. Ohne Klartext-Passwort. Auch
/// fuer `viewer` lesbar, weil der Inhalt keinen Geheimnis-Anteil hat.
pub async fn auto_logon_ep(State(app): State<SharedApp>, _auth: Auth) -> Response {
    let status = crate::winlogon::status(&app);
    Json(json!({
        "enabled": status.enabled,
        "user": status.user,
        "auto_logon_count": status.auto_logon_count,
        // Steht der elevated Import-Task? Ohne ihn kann ARM nicht wirken.
        "task_ready": status.task_ready,
    }))
    .into_response()
}

/// POST /auto-logon — ARM oder DISARM. Hintergruende zu `.reg` und Task
/// siehe `winlogon` und `docs/decisions/ADR-002-windows-auto-logon.md`.
pub async fn auto_logon_set(
    State(app): State<SharedApp>,
    WriteAuth(_auth): WriteAuth,
    headers: axum::http::HeaderMap,
    Json(body): Json<AutoLogonRequest>,
) -> Response {
    let allowed = headers
        .get(crate::winlogon::ALLOW_HEADER)
        .and_then(|value| value.to_str().ok())
        .map(|value| value == "1" || value.eq_ignore_ascii_case("true"))
        .unwrap_or(false);
    if !allowed {
        return error_response(
            StatusCode::FORBIDDEN,
            format!(
                "Auto-Login verlangt die Bestaetigung '{}: 1' \
                 (Windows-Passwort wird per HTTP im Klartext uebertragen; nur von localhost)",
                crate::winlogon::ALLOW_HEADER
            ),
        );
    }
    // `apply_now`/`cancel` warten bis zu 8 s auf Registry/Task (reg.exe,
    // schtasks.exe) -> in den Blocking-Pool auslagern, nicht im Async-Worker.
    let worker = Arc::clone(&app);
    let enabled = body.enabled;
    let user = body.user;
    let password = body.password;
    let result = tokio::task::spawn_blocking(move || {
        if enabled {
            crate::winlogon::apply_now(&worker, &user, &password)
        } else {
            crate::winlogon::cancel(&worker)
        }
    })
    .await
    .unwrap_or_else(|error| Err(format!("Abbruch: {error}")));
    let (ok, detail) = match &result {
        Ok(status) => (
            true,
            format!("AutoLogon: armed={} user={}", status.enabled, status.user),
        ),
        Err(error) => (false, format!("AutoLogon: {error}")),
    };
    {
        let mut inner = app.inner.lock().unwrap_or_else(|e| e.into_inner());
        log_event(&app, &mut inner, "autologon", &detail, ok);
    }
    match result {
        Ok(status) => Json(json!({
            "ok": true,
            "enabled": status.enabled,
            "user": status.user,
            "auto_logon_count": status.auto_logon_count,
            "task_ready": status.task_ready,
        }))
        .into_response(),
        Err(error) => error_response(StatusCode::INTERNAL_SERVER_ERROR, error),
    }
}

/// POST /auto-logon/setup-task — einmalige Einrichtung des elevated Tasks
/// `\PC Agent WoL` aus der Web-UI heraus. Nur Loopback (sonst 403),
/// zusaetzlich `WriteAuth` (admin) und CSRF `X-PC-Steuerung: 1`.
///
/// Startet `pc-agent.exe --setup-autologon "<Datenordner>"` per UAC
/// (`ShellExecuteExW`, Verb `runas`), wartet im Blocking-Pool auf das Ende
/// (Zeitlimit `winlogon::SETUP_TIMEOUT`) und prueft danach `task_exists()`.
/// Antwort ist immer JSON `{ok, task_ready, detail}` mit HTTP 200; nur
/// Auth-/CSRF-/Loopback-Fehler sind 401/403.
pub async fn auto_logon_setup_task(
    State(app): State<SharedApp>,
    WriteAuth(_auth): WriteAuth,
) -> Response {
    let respond = |ok: bool, task_ready: bool, detail: String| -> Response {
        Json(json!({
            "ok": ok,
            "task_ready": task_ready,
            "detail": detail,
        }))
        .into_response()
    };
    if crate::winlogon::task_ready() {
        return respond(
            true,
            true,
            format!(
                "Der Task {} ist bereits eingerichtet.",
                crate::winlogon::TASK_NAME
            ),
        );
    }
    let data_dir = app.data_dir.clone();
    let joined = tokio::task::spawn_blocking(move || {
        crate::winlogon::setup_task_via_uac(&data_dir)
    })
    .await;
    let (ok, detail) = match joined {
        Ok(Ok(())) => {
            if crate::winlogon::task_ready() {
                (
                    true,
                    format!(
                        "Der Task {} wurde angelegt. Auto-Login kann jetzt vorgemerkt werden.",
                        crate::winlogon::TASK_NAME
                    ),
                )
            } else {
                (
                    false,
                    format!(
                        "Die Einrichtung wurde beendet, aber der Task {} ist weiterhin nicht \
                         sichtbar. Bitte Status neu lesen.",
                        crate::winlogon::TASK_NAME
                    ),
                )
            }
        }
        Ok(Err(error)) => (false, error),
        Err(error) => (false, format!("Einrichtung abgebrochen (interner Fehler): {error}")),
    };
    let ready = crate::winlogon::task_ready();
    {
        let mut inner = app.inner.lock().unwrap_or_else(|e| e.into_inner());
        log_event(
            &app,
            &mut inner,
            "autologon",
            &format!("AutoLogon-Einrichtung: {detail}"),
            ok,
        );
    }
    respond(ok, ready, detail)
}

// ---------------- Routinen (Phase 4, Phase E) ----------------

/// Bekannte JavaScript-Plugin-IDs (fuer die Bedingung `conditions.plugin`).
fn known_plugins(app: &App) -> Vec<String> {
    crate::jsplugins::manifests(app)
        .into_iter()
        .map(|manifest| manifest.id)
        .collect()
}

/// GET /routine-templates — zwei fertige Vorlagen (nur lesen fuer viewer).
pub async fn routine_templates(_auth: Auth) -> Response {
    Json(json!({ "templates": crate::routines::templates() })).into_response()
}

/// GET /routines — alle Routinen inklusive naechstem Lauf (nur lesen fuer viewer).
pub async fn routines_ep(State(app): State<SharedApp>, _auth: Auth) -> Response {
    let now = chrono::Local::now().naive_local();
    let guard = app.routines.lock().unwrap_or_else(|e| e.into_inner());
    let routines = guard
        .routines
        .iter()
        .map(|routine| {
            let mut value = serde_json::to_value(routine).unwrap_or_else(|_| json!({}));
            // Phase E4: `next_run` als `YYYY-MM-DD HH:MM`, leer ohne festen Lauf.
            value["next_run"] = json!(crate::routines::next_run_text(routine, &now));
            match crate::routines::next_run(routine, &now) {
                Some(next) => {
                    value["next_in"] = json!((next - now).num_seconds().max(0));
                }
                None => {
                    value["next_in"] = serde_json::Value::Null;
                }
            }
            value
        })
        .collect::<Vec<_>>();
    Json(json!({
        "now": now.format("%Y-%m-%dT%H:%M:%S").to_string(),
        "routines": routines,
    }))
    .into_response()
}

/// POST /routines — Routine anlegen oder ersetzen (nur Administratoren).
pub async fn routine_save(
    State(app): State<SharedApp>,
    _auth: WriteAuth,
    Json(mut routine): Json<crate::routines::Routine>,
) -> Response {
    if routine.id.trim().is_empty() {
        routine.id = crate::routines::new_id();
    }
    crate::routines::normalize(&mut routine);
    if let Err(message) = crate::routines::validate(&routine, &known_plugins(&app)) {
        return error_response(StatusCode::UNPROCESSABLE_ENTITY, message);
    }

    let mut guard = app.routines.lock().unwrap_or_else(|e| e.into_inner());
    // Snapshot vor der Mutation: scheitert das Speichern, bleibt der
    // In-Memory-Zustand konsistent zur Datei.
    let before = guard.routines.clone();
    match guard.routines.iter_mut().find(|entry| entry.id == routine.id) {
        Some(existing) => {
            // `last_run` und Verlauf bleiben erhalten: ein erneutes Speichern
            // soll die Routine nicht in derselben Minute ausloesen und die
            // Historie nicht verlieren.
            routine.last_run = existing.last_run.clone();
            routine.history = existing.history.clone();
            *existing = routine.clone();
        }
        None => {
            if guard.routines.len() >= crate::routines::MAX_ROUTINES {
                return error_response(
                    StatusCode::UNPROCESSABLE_ENTITY,
                    format!("Hoechstens {} Routinen sind erlaubt", crate::routines::MAX_ROUTINES),
                );
            }
            routine.last_run.clear();
            routine.history.clear();
            guard.routines.push(routine.clone());
        }
    }
    let snapshot = guard.routines.clone();
    drop(guard);

    if let Err(error) = crate::routines::save(&app.routines_file, &snapshot) {
        let mut guard = app.routines.lock().unwrap_or_else(|e| e.into_inner());
        guard.routines = before;
        return error_response(
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("Speichern fehlgeschlagen: {error}"),
        );
    }
    let mut inner = app.inner.lock().unwrap_or_else(|e| e.into_inner());
    log_event(
        &app,
        &mut inner,
        "routine",
        &format!("{} gespeichert", routine.name),
        true,
    );
    Json(json!({ "ok": true, "routine": routine })).into_response()
}

/// DELETE /routines/{id} — Routine entfernen.
pub async fn routine_delete(
    State(app): State<SharedApp>,
    Path(id): Path<String>,
    _auth: WriteAuth,
) -> Response {
    let mut guard = app.routines.lock().unwrap_or_else(|e| e.into_inner());
    let before = guard.routines.len();
    guard.routines.retain(|routine| routine.id != id);
    if guard.routines.len() == before {
        return error_response(StatusCode::NOT_FOUND, format!("Routine '{id}' nicht gefunden"));
    }
    let snapshot = guard.routines.clone();
    drop(guard);

    if let Err(error) = crate::routines::save(&app.routines_file, &snapshot) {
        return error_response(
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("Speichern fehlgeschlagen: {error}"),
        );
    }
    let mut inner = app.inner.lock().unwrap_or_else(|e| e.into_inner());
    log_event(
        &app,
        &mut inner,
        "routine",
        &format!("{id} entfernt"),
        true,
    );
    Json(json!({ "ok": true, "removed": id })).into_response()
}

/// POST /routines/{id}/run — Routine sofort ausfuehren (auch wenn sie aus ist).
///
/// Schreibt in den Verlauf, setzt aber kein `last_run` – sonst faellt der
/// geplante Lauf aus. Die Aktionskette laeuft in einem eigenen Task.
pub async fn routine_run(
    State(app): State<SharedApp>,
    Path(id): Path<String>,
    _auth: WriteAuth,
) -> Response {
    let routine = {
        let guard = app.routines.lock().unwrap_or_else(|e| e.into_inner());
        guard.routines.iter().find(|routine| routine.id == id).cloned()
    };
    let Some(routine) = routine else {
        return error_response(StatusCode::NOT_FOUND, format!("Routine '{id}' nicht gefunden"));
    };
    match crate::routines::run_now(&app, &routine) {
        Ok(detail) => Json(json!({ "ok": true, "detail": detail })).into_response(),
        Err(detail) => error_response(StatusCode::INTERNAL_SERVER_ERROR, detail),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn listener_settings_validate_and_keep_other_values() {
        assert!(valid_listener_settings("192.168.1.20", 47821));
        assert!(!valid_listener_settings("not-an-ip", 47821));
        assert!(!valid_listener_settings("127.0.0.1", 8001));
        assert!(!valid_listener_settings("127.0.0.1", 0));
        let merged = merge_listener_settings(json!({"MiniLan":true,"ServiceAutoStart":false}), "127.0.0.1", 47821);
        assert_eq!(merged["MiniLan"], true);
        assert_eq!(merged["ServiceAutoStart"], false);
        assert_eq!(merged["MainPort"], 47821);
    }

    fn pairs(list: &[(&str, &str)]) -> Vec<(String, String)> {
        list.iter()
            .map(|(k, v)| (k.to_string(), v.to_string()))
            .collect()
    }

    #[test]
    fn delay_wie_fastapi_validiert() {
        // fehlend -> 0 (Python: Query(0, ge=..))
        assert_eq!(parse_delay(&pairs(&[])), Ok(0));
        assert_eq!(parse_delay(&pairs(&[("delay", "60")])), Ok(60));
        assert_eq!(parse_delay(&pairs(&[("delay", "0")])), Ok(0));
        assert_eq!(parse_delay(&pairs(&[("delay", "86400")])), Ok(86400));
        // oberhalb 86400/0-Fehler:
        assert!(parse_delay(&pairs(&[("delay", "86401")])).is_err());
        assert!(parse_delay(&pairs(&[("delay", "abc")])).is_err());
        assert!(parse_delay(&pairs(&[("delay", "-5")])).is_err());
    }

    #[test]
    fn port_wie_fastapi_validiert() {
        // fehlend -> Standard 9
        assert_eq!(parse_port(&pairs(&[])), Ok(9));
        assert_eq!(parse_port(&pairs(&[("port", "7")])), Ok(7));
        assert!(parse_port(&pairs(&[("port", "0")])).is_err());
        assert!(parse_port(&pairs(&[("port", "99999")])).is_err());
        assert!(parse_port(&pairs(&[("port", "abc")])).is_err());
    }

    #[test]
    fn lines_wie_fastapi_validiert() {
        assert_eq!(parse_lines(&pairs(&[])), Ok(200));
        assert_eq!(parse_lines(&pairs(&[("lines", "1")])), Ok(1));
        assert_eq!(parse_lines(&pairs(&[("lines", "1000")])), Ok(1000));
        assert!(parse_lines(&pairs(&[("lines", "0")])).is_err());
        assert!(parse_lines(&pairs(&[("lines", "1001")])).is_err());
        assert!(parse_lines(&pairs(&[("lines", "abc")])).is_err());
    }

    #[test]
    fn csrf_gilt_nur_fuer_schreibende_methoden() {
        use axum::http::Method;
        assert!(is_mutating(&Method::POST));
        assert!(is_mutating(&Method::PUT));
        assert!(is_mutating(&Method::PATCH));
        assert!(is_mutating(&Method::DELETE));
        assert!(!is_mutating(&Method::GET));
        assert!(!is_mutating(&Method::HEAD));
        assert!(!is_mutating(&Method::OPTIONS));
    }

    #[test]
    fn bool_werte_wie_pydantic() {
        assert_eq!(parse_query_bool("true"), Some(true));
        assert_eq!(parse_query_bool("TRUE"), Some(true));
        assert_eq!(parse_query_bool("1"), Some(true));
        assert_eq!(parse_query_bool("yes"), Some(true));
        assert_eq!(parse_query_bool("on"), Some(true));
        assert_eq!(parse_query_bool("false"), Some(false));
        assert_eq!(parse_query_bool("0"), Some(false));
        assert_eq!(parse_query_bool("Off"), Some(false));
        assert_eq!(parse_query_bool("vielleicht"), None);
        assert_eq!(parse_query_bool(""), None);
    }

    #[test]
    fn login_qr_request_erlaubt_fehlende_und_leere_felder() {
        let empty: PairingLoginQrRequest = serde_json::from_str("{}").unwrap();
        assert!(empty.user.is_empty());
        assert!(empty.password.is_empty());
        let blank: PairingLoginQrRequest =
            serde_json::from_str(r#"{"user":"","password":""}"#).unwrap();
        assert!(blank.user.is_empty());
        assert!(blank.password.is_empty());
        let filled: PairingLoginQrRequest =
            serde_json::from_str(r#"{"user":"admin","password":"Geheim123!"}"#).unwrap();
        assert_eq!(filled.user, "admin");
        assert_eq!(filled.password, "Geheim123!");
    }

    #[test]
    fn chat_limit_default_und_klemme() {
        assert_eq!(parse_chat_limit(&pairs(&[])), 80);
        assert_eq!(parse_chat_limit(&pairs(&[("limit", "50")])), 50);
        assert_eq!(parse_chat_limit(&pairs(&[("limit", "0")])), 1);
        assert_eq!(parse_chat_limit(&pairs(&[("limit", "-7")])), 1);
        assert_eq!(parse_chat_limit(&pairs(&[("limit", "200")])), 200);
        assert_eq!(parse_chat_limit(&pairs(&[("limit", "999")])), 200);
        assert_eq!(parse_chat_limit(&pairs(&[("limit", "abc")])), 80);
        assert_eq!(parse_chat_limit(&pairs(&[("limit", "")])), 80);
        // Bei doppeltem Schluessel gewinnt wie bei QueryParams der letzte Wert.
        assert_eq!(
            parse_chat_limit(&pairs(&[("limit", "5"), ("limit", "60")])),
            60
        );
    }
}
