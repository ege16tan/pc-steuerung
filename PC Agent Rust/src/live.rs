//! Live-Updates per Server-Sent Events (SSE) und die CORS-Allowlist fuer die
//! Geraeteliste im Browser (Phase 3).
//!
//! Alle Clients haengen an **einem** Rundruf: die Schleife in [`run_loop`] baut
//! alle zwei Sekunden einen Stand (Status, Messwerte, Ereignisse) und schickt
//! ihn an alle offenen Verbindungen. Ereignisse werden zusaetzlich sofort beim
//! Entstehen verteilt (siehe `journal::log_event`), damit die Liste live wirkt.
//!
//! CORS ist **opt-in**: ohne `PC_AGENT_CORS` antwortet der Agent wie bisher ohne
//! CORS-Kopfzeilen. Erlaubt sind nur exakte Origins (`http://host:port`); ein
//! pauschales `*` gibt es bewusst nicht, weil Anmeldungen mitgeschickt werden.

use std::time::Duration;

use serde_json::Value;
use tokio::sync::broadcast;

use crate::app::Event;
use crate::routes::SharedApp;

/// Abstand der Status-Rundrufe.
pub const STATE_INTERVAL: Duration = Duration::from_secs(2);
/// Puffer fuer kurzzeitig langsame Clients.
const CHANNEL_CAPACITY: usize = 64;
/// So viele Ereignisse haengen am Rundruf (der Ringpuffer hat 50).
const STATE_EVENTS: usize = 20;

/// Eine Rundruf-Nachricht: ein kompletter Stand, ein einzelnes Ereignis oder
/// die aktuelle Ausgabe eines Plugins (Ringpuffer, max. `OUTPUT_MAX` Zeilen).
#[derive(Clone, Debug)]
pub enum LiveMessage {
    State(Value),
    Event(Event),
    PluginOutput { id: String, output: String },
}

/// Sender fuer Live-Updates plus die CORS-Allowlist.
pub struct LiveHub {
    tx: broadcast::Sender<LiveMessage>,
    origins: Vec<String>,
}

impl LiveHub {
    pub fn new(origins: Vec<String>) -> LiveHub {
        let (tx, _) = broadcast::channel(CHANNEL_CAPACITY);
        LiveHub { tx, origins }
    }

    /// Neue Verbindung fuer `/events/stream`.
    pub fn subscribe(&self) -> broadcast::Receiver<LiveMessage> {
        self.tx.subscribe()
    }

    /// Nachricht an alle offenen Verbindungen (ohne Empfaenger: verpufft).
    pub fn publish(&self, message: LiveMessage) {
        let _ = self.tx.send(message);
    }

    /// Anzahl offener SSE-Verbindungen (steuert die Rundruf-Schleife).
    pub fn receiver_count(&self) -> usize {
        self.tx.receiver_count()
    }

    /// Ist diese Origin freigeschaltet? Vergleich ohne Gross-/Kleinschreibung
    /// und ohne abschliessenden Schraegstrich.
    pub fn origin_allowed(&self, origin: &str) -> bool {
        let Some(origin) = normalize_origin(origin) else {
            return false;
        };
        self.origins.iter().any(|allowed| allowed == &origin)
    }

    /// Freigegebene Origins (fuer `/status`, damit die UI es erklaeren kann).
    pub fn origins(&self) -> &[String] {
        &self.origins
    }
}

/// `http://host:port` bzw. `https://host`, ohne Slash am Ende, klein geschrieben.
fn normalize_origin(value: &str) -> Option<String> {
    let value = value.trim().trim_end_matches('/');
    if value.is_empty() {
        return None;
    }
    let lower = value.to_ascii_lowercase();
    if lower.starts_with("http://") || lower.starts_with("https://") {
        Some(lower)
    } else {
        None
    }
}

/// `PC_AGENT_CORS` (Komma-getrennt) in eine Allowlist uebersetzen.
/// Leere/ungueltige Eintraege werden still uebergangen.
pub fn parse_origins(raw: &str) -> Vec<String> {
    let mut origins = Vec::new();
    for part in raw.split(',') {
        let Some(origin) = normalize_origin(part) else {
            continue;
        };
        if !origins.contains(&origin) {
            origins.push(origin);
        }
    }
    origins
}

/// Allowlist aus der Umgebung.
pub fn cors_origins_from_env() -> Vec<String> {
    parse_origins(&std::env::var("PC_AGENT_CORS").unwrap_or_default())
}

/// Kompletter Stand fuer die Rundruf-Nachricht.
///
/// Die Sensorwerte kommen aus derselben Quelle wie `GET /sensors`. Lesen
/// blockiert (Datentraeger, `nvidia-smi`), laeuft deshalb in `spawn_blocking`.
/// Scheitert der Blocking-Task, bleibt `"sensors": null`; der uebrige Stand
/// wird trotzdem gesendet.
pub async fn state_message(app: &SharedApp) -> LiveMessage {
    let status = crate::routes::status_payload(app).await;
    let metrics = crate::metrics::read(&app.metrics);
    let events = {
        let guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
        guard.events.iter().take(STATE_EVENTS).cloned().collect::<Vec<_>>()
    };
    let worker = std::sync::Arc::clone(app);
    let sensors = match tokio::task::spawn_blocking(move || {
        crate::sensors::read(&worker.sensors, worker.as_ref())
    })
    .await
    {
        Ok(sensors) => serde_json::to_value(&sensors).unwrap_or(Value::Null),
        Err(_) => Value::Null,
    };
    LiveMessage::State(build_state(status, metrics, events, sensors))
}

/// Baut das `state`-JSON des SSE-Stroms. `status`, `metrics` und `events`
/// bleiben unveraendert; `sensors` hat dieselbe Struktur wie `GET /sensors`
/// (oder `null`, wenn die Sensor-Lesung fehlgeschlagen ist).
fn build_state(
    status: Value,
    metrics: crate::metrics::Metrics,
    events: Vec<Event>,
    sensors: Value,
) -> Value {
    serde_json::json!({
        "status": status,
        "metrics": metrics,
        "events": events,
        "sensors": sensors,
    })
}

/// Hintergrund-Schleife: alle zwei Sekunden ein Rundruf, aber nur solange
/// mindestens eine SSE-Verbindung offen ist (sonst kein `powercfg` im Leerlauf).
pub async fn run_loop(app: SharedApp) {
    let mut ticker = tokio::time::interval(STATE_INTERVAL);
    ticker.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);
    loop {
        ticker.tick().await;
        if app.live.receiver_count() == 0 {
            continue;
        }
        let message = state_message(&app).await;
        app.live.publish(message);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn origins_werden_normalisiert() {
        assert_eq!(
            parse_origins("http://192.168.1.5:8000/"),
            vec!["http://192.168.1.5:8000".to_string()]
        );
        assert_eq!(
            parse_origins("HTTP://PC.LOCAL:8000, https://hub.example"),
            vec![
                "http://pc.local:8000".to_string(),
                "https://hub.example".to_string()
            ]
        );
        // Dubletten und Unsinn fliegen raus, leere Eingabe = kein CORS.
        assert_eq!(
            parse_origins("http://a:1, http://A:1 , kaputt,  , ftp://x"),
            vec!["http://a:1".to_string()]
        );
        assert!(parse_origins("").is_empty());
        assert!(parse_origins("192.168.1.5:8000").is_empty());
    }

    #[test]
    fn allowlist_prueft_exakt() {
        let hub = LiveHub::new(parse_origins("http://192.168.1.5:8000"));
        assert!(hub.origin_allowed("http://192.168.1.5:8000"));
        assert!(hub.origin_allowed("HTTP://192.168.1.5:8000/"));
        // Andere Ports/Hosts sind nicht erlaubt, `*` nie.
        assert!(!hub.origin_allowed("http://192.168.1.5:8001"));
        assert!(!hub.origin_allowed("http://evil.example"));
        assert!(!hub.origin_allowed("*"));
        assert!(!hub.origin_allowed(""));
        assert_eq!(hub.receiver_count(), 0);
    }

    #[test]
    fn state_vertrag_enthaelt_sensors() {
        use crate::sensors::{Cpu, Gpu, Network, Ram, Sensors, SensorValues};

        let sensors = Sensors {
            cpu: Cpu {
                available: false,
                percent: None,
                cores: 8,
                reason: Some("Test".to_string()),
            },
            ram: Ram {
                available: false,
                used_mb: None,
                total_mb: None,
                percent: None,
                reason: Some("Test".to_string()),
            },
            gpu: Gpu::unavailable("Test"),
            network: Network::unavailable("Test"),
            disks: Vec::new(),
            fans: SensorValues::unavailable("Test"),
            temperatures: SensorValues::unavailable("Test"),
        };
        let sensors_json = serde_json::to_value(&sensors).expect("Sensors serialisierbar");
        for key in ["cpu", "ram", "gpu", "network", "disks", "fans", "temperatures"] {
            assert!(
                sensors_json.get(key).is_some(),
                "Sensorfeld '{key}' fehlt: {sensors_json}"
            );
        }

        let event = Event {
            time: "2026-12-19 00:00:00".to_string(),
            action: "test".to_string(),
            detail: "Test".to_string(),
            ok: true,
        };
        let state = build_state(
            serde_json::json!({ "ok": true }),
            crate::metrics::Metrics::default(),
            vec![event],
            sensors_json,
        );
        for key in ["status", "metrics", "events", "sensors"] {
            assert!(state.get(key).is_some(), "state-Feld '{key}' fehlt: {state}");
        }
        for key in ["cpu", "ram", "gpu", "network", "disks", "fans", "temperatures"] {
            assert!(
                state["sensors"].get(key).is_some(),
                "sensors.{key} fehlt im state: {state}"
            );
        }

        // Fehlgeschlagener Blocking-Task: sensors ist null, der Rest bleibt gueltig.
        let without_sensors = build_state(
            serde_json::json!({ "ok": true }),
            crate::metrics::Metrics::default(),
            Vec::new(),
            Value::Null,
        );
        assert_eq!(without_sensors.get("sensors"), Some(&Value::Null));
        for key in ["status", "metrics", "events"] {
            assert!(
                without_sensors.get(key).is_some(),
                "state-Feld '{key}' fehlt: {without_sensors}"
            );
        }
    }
}

