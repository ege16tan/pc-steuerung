//! PC-Agent in Rust: schaltet einen Windows-PC im Heimnetz.
//!
//! Start:   pc-agent.exe   (oder `cargo run --release`)
//! Zusage:
//!          - Zugangsdaten in der Web-Oberflaeche (http://localhost:47821/)
//!            beim ersten Start einrichten (nur am PC moeglich).
//!          - Lokale Zugriffe (PC selbst) brauchen keinen Login.
//!          - PC_AGENT_TOKEN  (Fallback-Schutz, bleibt kompatibel)
//!          - PC_WOL_Broadcast: Umgebungsvariable PC_WOL_BROADCAST fuer /wake.
//!          - PC_AGENT_PORT (optional, Standard 47821; alte Einstellungen ohne
//!            MainPort bleiben auf 8000) fuer Tests/Parallellauf.
//!          - PC_AGENT_BIND (optional, Standard 0.0.0.0) fuer die Bind-Adresse:
//!            0.0.0.0 = LAN, 127.0.0.1 = nur PC, oder eine eigene gueltige IP.
//!          - PC_AGENT_WEBUI (optional, Standard 1): 0 startet mit ausgeschalteter
//!            Web-UI (nur `/`, `/app.css`, `/app.js`; die API laeuft weiter).
//!            Zur Laufzeit: POST /webui?enabled=0|1 (nur admin).
//!          - PC_AGENT_CORS (optional): Origins fuer die Geraeteliste im
//!            Browser, komma-getrennt; leer = kein CORS.
//!          - Rollen: admin (alles) und viewer (nur lesen) in credentials.json.
//!          - Routinen (Phase 4): Uhrzeit/manuel in routines.json, Aktionen
//!            Herunterfahren/Ruhezustand/Energieplan.

mod app;
mod actions;
mod apps;
mod auth;
mod chat;
mod commands;
mod games;
mod installed;
mod journal;
mod jsplugins;
mod live;
mod metrics;
mod optimize;
mod page;
mod pairing;
mod plugins;
mod routines;
mod routes;
mod sensors;
mod warnings;
mod winlogon;
mod wol;

use std::net::SocketAddr;
use std::path::{Path, PathBuf};

use routes::SharedApp;

fn main() {
    // Einmaliger Admin-Helfer (ADR-002): `pc-agent.exe --setup-autologon [Datenordner]`.
    // Legt nur den Task `\PC Agent WoL` an (erhoeht ueber UAC), startet keinen
    // HTTP-Server und initialisiert keine Plugins/Routinen. Der Helfer schreibt
    // unabhaengig vom laufenden Agenten direkt in die Registry.
    let mut helper_args = std::env::args().skip(1);
    while let Some(arg) = helper_args.next() {
        if arg == winlogon::SETUP_ARG {
            let data_override = helper_args.next().map(PathBuf::from);
            std::process::exit(run_autologon_setup_helper(data_override));
        }
    }

    let token = std::env::var("PC_AGENT_TOKEN").unwrap_or_default();
    // Zugangsdaten, Token, Geraeteeinstellungen und Log liegen zentral unter
    // %LOCALAPPDATA%\PC Steuerung. `PC_AGENT_DATA` erlaubt einen eigenen Ordner.
    let exe_dir = std::env::current_exe()
        .ok()
        .and_then(|path| path.parent().map(PathBuf::from))
        .unwrap_or_else(|| PathBuf::from("."));
    let data_dir = app_data_dir(&exe_dir);
    let port = std::env::var("PC_AGENT_PORT")
        .ok()
        .and_then(|value| value.parse::<u16>().ok())
        .filter(|value| *value > 0)
        .unwrap_or_else(|| commands::persisted_main_port(&data_dir));
    if let Err(error) = std::fs::create_dir_all(&data_dir) {
        eprintln!("Warnung: Datenordner konnte nicht erstellt werden: {error}");
    }
    migrate_legacy_data(&exe_dir, &data_dir);
    let shared: SharedApp = std::sync::Arc::new(app::App::new(token.clone(), &data_dir, port));
    // Spiel-Optimierung: Standardprofil einmal anlegen, damit Plugin und
    // Web-Oberflaeche dieselbe Kill-Liste sehen.
    games::ensure_config(shared.as_ref());
    // JavaScript-Plugins beim ersten Start in den Datenordner schreiben.
    jsplugins::ensure_builtins(shared.as_ref());
    // Lokaler Plugin-Store: eingebaute Pakete offline bereitstellen (idempotent).
    if let Err(error) = jsplugins::seed_store(shared.as_ref()) {
        eprintln!("Warnung: Plugin-Store konnte nicht eingerichtet werden: {error}");
    }
    // Verworfene Einstellungsfelder aus den Manifesten ins Journal (Phase G4).
    jsplugins::report_all_schema_problems(&shared);
    // Warnregeln (Phase C): Standardregeln einmal anlegen.
    warnings::ensure_config(shared.as_ref());

    let credentials_missing = {
        let guard = shared.inner.lock().unwrap_or_else(|e| e.into_inner());
        guard.credentials.is_none()
    };
    if credentials_missing && token.is_empty() {
        println!("Hinweis: Noch keine Zugangsdaten eingerichtet.");
        println!("Beim ersten Start die Web-Oberflaeche oeffnen: http://localhost:{port}/");
    }

    // Wake & Auto-Login (ADR-002): den elevated Import-Task einmalig
    // registrieren, falls er noch fehlt.
    if let Err(error) = winlogon::prepare_elevated_import(shared.as_ref()) {
        eprintln!("Hinweis: elevated Task fuer AutoLogon-Import: {error}");
    }
    // Auto-Start konfigurierter PC-Apps genau einmal beim Dienststart.
    jsplugins::autostart(&shared);

    let runtime = tokio::runtime::Builder::new_multi_thread()
        .enable_all()
        .build()
        .expect("Tokio-Laufzeitumgebung");
    runtime.block_on(run_server(shared, port));
}

/// Helfer-Modus `--setup-autologon`: Datenordner bestimmen, Task idempotent
/// anlegen (bestehende Logik in `winlogon::prepare_elevated_import`), klare
/// Meldung auf stdout/stderr, Exit-Code 0 bei Erfolg, sonst 1.
/// Kein HTTP-Server, kein Port, keine Plugins/Routinen, keine Fenster.
fn run_autologon_setup_helper(data_dir_override: Option<PathBuf>) -> i32 {
    let exe_dir = std::env::current_exe()
        .ok()
        .and_then(|path| path.parent().map(PathBuf::from))
        .unwrap_or_else(|| PathBuf::from("."));
    let data_dir = data_dir_override.unwrap_or_else(|| app_data_dir(&exe_dir));
    if let Err(error) = std::fs::create_dir_all(&data_dir) {
        eprintln!(
            "Auto-Login-Einrichtung fehlgeschlagen: Datenordner {} nicht anlegbar: {error}",
            data_dir.display()
        );
        return 1;
    }
    let app = app::App::new(String::new(), &data_dir, 0);
    match winlogon::prepare_elevated_import(&app) {
        Ok(()) => {
            println!(
                "Auto-Login-Einrichtung abgeschlossen: Task {} ist bereit (Datenordner: {}).",
                winlogon::TASK_NAME,
                data_dir.display()
            );
            0
        }
        Err(error) => {
            eprintln!("Auto-Login-Einrichtung fehlgeschlagen: {error}");
            1
        }
    }
}

/// Zentraler Datenordner: `%LOCALAPPDATA%\PC Steuerung`.
/// `PC_AGENT_DATA` (absolut oder relativ zur EXE) hat Vorrang.
fn app_data_dir(exe_dir: &Path) -> PathBuf {
    if let Some(custom) = std::env::var_os("PC_AGENT_DATA") {
        let path = PathBuf::from(custom);
        return if path.is_absolute() {
            path
        } else {
            exe_dir.join(path)
        };
    }
    std::env::var_os("LOCALAPPDATA")
        .map(PathBuf::from)
        .map(|local| local.join("PC Steuerung"))
        .unwrap_or_else(|| exe_dir.to_path_buf())
}

/// Uebernimmt Daten aus alten Ablageorten (`PC App/`, neben der EXE) einmalig.
/// Vorhandene Ziele werden nur ersetzt, wenn die Quelle neuer ist; das Log
/// bleibt erhalten, sobald es am neuen Ort existiert.
fn migrate_legacy_data(exe_dir: &Path, data_dir: &Path) {
    let mut sources: Vec<PathBuf> = exe_dir
        .ancestors()
        .map(|base| base.join("PC App"))
        .collect();
    sources.push(exe_dir.to_path_buf());

    for name in ["credentials.json", "token.json", "device.json", "agent.log"] {
        let destination = data_dir.join(name);
        if name == "agent.log" && destination.is_file() {
            continue;
        }
        let newest = sources
            .iter()
            .map(|dir| dir.join(name))
            .filter(|path| path.is_file() && path != &destination)
            .filter_map(|path| {
                let modified = std::fs::metadata(&path).and_then(|m| m.modified()).ok()?;
                Some((modified, path))
            })
            .max_by_key(|(modified, _)| *modified);
        let Some((source_time, source)) = newest else {
            continue;
        };
        let should_copy = if destination.is_file() {
            let target_time = std::fs::metadata(&destination)
                .and_then(|m| m.modified())
                .ok();
            matches!(target_time, Some(target) if source_time > target)
        } else {
            true
        };
        if should_copy {
            let _ = std::fs::copy(source, &destination);
        }
    }
}

async fn run_server(shared: SharedApp, port: u16) {
    // Zweite Referenz fuer den Live-Rundruf und die CORS-Schicht.
    let app = shared.clone();
    // Bind-Adresse vor dem Move in den Routinen-Loop sichern.
    let bind_host = app.bind_host.clone();
    let router = axum::Router::new()
        .route("/", axum::routing::get(routes::index))
        .route("/app.css", axum::routing::get(routes::app_css))
        .route("/app.js", axum::routing::get(routes::app_js))
        .route("/setup-status", axum::routing::get(routes::setup_status))
        .route("/network-adapters", axum::routing::get(routes::network_adapters_ep))
        .route("/device-setup", axum::routing::post(routes::device_setup))
        .route("/pairing-info", axum::routing::get(routes::pairing_info))
        .route("/pairing-qr.svg", axum::routing::get(routes::pairing_qr))
        // Login-QR (Version 2, optional mit Zugangsdaten): nur localhost mit
        // CSRF-Header oder LAN mit Admin-Basic-Auth (WriteAuth im Handler).
        .route(
            "/pairing-login-qr.svg",
            axum::routing::post(routes::pairing_login_qr),
        )
        .route("/setup", axum::routing::post(routes::setup))
        .route("/webui", axum::routing::post(routes::webui_set))
        .route("/listener-settings", axum::routing::get(routes::listener_settings_get).post(routes::listener_settings_save))
        .route("/status", axum::routing::get(routes::status_ep))
        .route("/metrics", axum::routing::get(routes::metrics_ep))
        .route("/sensors", axum::routing::get(routes::sensors_ep))
        .route("/clean-memory", axum::routing::post(routes::clean_memory_ep))
        .route(
            "/warnings",
            axum::routing::get(routes::warnings_ep).post(routes::warnings_save),
        )
        .route("/shutdown", axum::routing::post(routes::shutdown_ep))
        .route("/abort", axum::routing::post(routes::abort_ep))
        .route("/hibernate", axum::routing::post(routes::hibernate_ep))
        .route("/power-plan", axum::routing::post(routes::power_plan_ep))
        .route("/power-plan/create", axum::routing::post(routes::power_plan_create_ep))
        .route("/power-plans", axum::routing::get(routes::power_plans_ep))
        .route("/wake", axum::routing::post(routes::wake_ep))
        // Wake & Auto-Login (ADR-002): Status lesen, ARM/DISARM setzen.
        // Schreibender Zugriff nur von Loopback (sonst 403) und nur mit
        // `X-Allow-Insecure-Autologon: 1`; Lesen bleibt fuer LAN offen.
        .route(
            "/auto-logon",
            axum::routing::get(routes::auto_logon_ep).merge(
                axum::routing::post(routes::auto_logon_set)
                    .route_layer(axum::middleware::from_fn(routes::loopback_guard)),
            ),
        )
        // Einmalige Einrichtung des elevated Tasks per UAC: nur Loopback,
        // zusaetzlich WriteAuth (admin) und CSRF (csrf_guard).
        .route(
            "/auto-logon/setup-task",
            axum::routing::post(routes::auto_logon_setup_task)
                .route_layer(axum::middleware::from_fn(routes::loopback_guard)),
        )
        .route("/ping", axum::routing::get(routes::ping_ep).post(routes::ping_ep))
        .route("/events", axum::routing::get(routes::events_ep))
        .route("/events/stream", axum::routing::get(routes::events_stream))
        .route("/log", axum::routing::get(routes::log_ep))
        .route(
            "/users",
            axum::routing::get(routes::users_ep).post(routes::user_add),
        )
        .route("/users/{user}", axum::routing::delete(routes::user_delete))
        .route(
            "/routines",
            axum::routing::get(routes::routines_ep).post(routes::routine_save),
        )
        .route("/routines/{id}", axum::routing::delete(routes::routine_delete))
        .route("/routines/{id}/run", axum::routing::post(routes::routine_run))
        // Vorlagen fuer neue Routinen (Phase E5, nur Lesen).
        .route("/routine-templates", axum::routing::get(routes::routine_templates))
        .route("/plugins", axum::routing::get(routes::plugins_ep))
        .route("/plugin-catalog", axum::routing::get(routes::plugin_catalog_ep))
        .route("/plugin-catalog/refresh", axum::routing::post(routes::plugin_catalog_refresh))
        .route("/plugin-bundles", axum::routing::get(routes::plugin_catalog_ep))
        .route("/plugin-bundles/{id}", axum::routing::get(routes::plugin_bundle_store))
        .route(
            "/plugin-bundles/{id}/import",
            axum::routing::post(routes::plugin_bundle_import),
        )
        .route("/plugins/{id}/install", axum::routing::post(routes::plugin_install))
        .route("/plugins/{id}", axum::routing::delete(routes::plugin_delete))
        .route("/plugins/{id}/start", axum::routing::post(routes::plugin_start))
        .route("/plugins/{id}/stop", axum::routing::post(routes::plugin_stop))
        .route("/plugins/{id}/autostart", axum::routing::post(routes::plugin_autostart))
        .route("/plugins/{id}/output", axum::routing::get(routes::plugin_output))
        // Strukturierte Ereignisse eines Plugins (Phase M1).
        .route("/plugins/{id}/events", axum::routing::get(routes::plugin_events))
        // Freie Daten eines Plugins (Phase M1, Android-Detailansicht).
        .route("/plugins/{id}/data", axum::routing::get(routes::plugin_data))
        // Plugin-Update-Check (Phase M2).
        .route(
            "/plugins/{id}/update",
            axum::routing::get(routes::plugin_update_check)
                .post(routes::plugin_update),
        )
        .route("/plugins/{id}/bundle", axum::routing::get(routes::plugin_bundle))
        // Einstellungen aus dem Manifest (Phase G4).
        .route(
            "/plugins/{id}/settings",
            axum::routing::get(routes::plugin_settings_get)
                .post(routes::plugin_settings_set),
        )
        .route("/games", axum::routing::get(routes::games_ep))
        .route("/games/scan", axum::routing::post(routes::games_scan_ep))
        .route("/games/browse", axum::routing::post(routes::games_browse))
        // Prozess-Übersicht (HTML) + lokaler App-Scanner (JSON, nur Lesen).
        .route("/apps", axum::routing::get(routes::apps_page))
        .route("/apps/data", axum::routing::get(routes::apps_ep))
        // Installierte Programme (wie die App-Liste in Windows) + Remote-Start.
        .route("/installed-apps", axum::routing::get(routes::installed_apps_ep))
        .route("/installed-apps/launch", axum::routing::post(routes::installed_app_launch))
        .route(
            "/game-config",
            axum::routing::get(routes::game_config_get).post(routes::game_config_set),
        )
        // DSH-Chats: Sitzungsliste und sichtbare Nachrichten (lesen),
        // Nachricht an die DSH-Host-Bruecke senden (admin, WriteAuth).
        .route("/chat/sessions", axum::routing::get(routes::chat_sessions_ep))
        .route("/chat/messages", axum::routing::get(routes::chat_messages_ep))
        .route("/chat/send", axum::routing::post(routes::chat_send_ep))
        .fallback(routes::not_found)
        .method_not_allowed_fallback(routes::method_not_allowed)
        // CSRF: schreibende Anfragen von localhost brauchen die Kopfzeile
        // `X-PC-Steuerung: 1` (die Web-Oberfläche sendet sie immer).
        .layer(axum::middleware::from_fn(routes::csrf_guard))
        // CORS: nur fuer Origins aus PC_AGENT_CORS (Geraeteliste im Browser).
        // Aeußerste Schicht, damit auch Preflight (OPTIONS) hier ankommt.
        .layer(axum::middleware::from_fn_with_state(
            app.clone(),
            routes::cors_guard,
        ))
        .with_state(shared);

    // Live-Rundruf fuer `/events/stream` (schickt nur, wenn jemand zuhoert).
    tokio::spawn(crate::live::run_loop(app.clone()));
    // Warnregeln: Schwellen mit Dauer, alle 30 s (Phase C).
    tokio::spawn(crate::warnings::run_loop(app.clone()));
    // Routinen: prueft alle 10 s, ob eine Uhrzeit-Routine faellig ist.
    tokio::spawn(crate::routines::run_loop(app));

    // Bindung an 0.0.0.0:<konfigurierter Port>, damit das Handy im LAN zugreifen kann;
    // die Windows-Firewall fragt beim ersten Start einmalig nach.
    // `PC_AGENT_BIND` (Default 0.0.0.0) erlaubt 127.0.0.1 (nur PC) oder eine
    // eigene IP; ungueltige Werte fallen intern auf 0.0.0.0 zurueck.
    let listener = tokio::net::TcpListener::bind((bind_host.as_str(), port))
        .await
        .expect("Port binden");
    println!("PC-Agent laeuft auf http://{bind_host}:{port}");
    axum::serve(
        listener,
        router.into_make_service_with_connect_info::<SocketAddr>(),
    )
    .await
    .expect("HTTP-Server laufen lassen");
}
