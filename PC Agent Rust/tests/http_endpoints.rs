//! Integrationstests fuer die HTTP-Endpunkte des Agenten.
//!
//! Getestet wird die **gebaute** EXE als echter Kindprozess - ohne Mock und ohne
//! zusaetzliche Crate. Der Agent laeuft im Echtbetrieb mit einem eigenen
//! Datenordner unter `std::env::temp_dir()` und einem freien Port aus
//! 18300-18400. Die Tests rufen deshalb nur lesende Endpunkte oder
//! Validierungs-/Auth-Fehler auf; echte Aktionen (Herunterfahren, Ruhezustand,
//! Energieplan, Auto-Login, Speicherbereinigung) werden nie ausgeloest.
//!
//! Voraussetzung: `cargo build` (oder `cargo build --release`) in
//! `PC Agent Rust`. Fehlt die EXE, werden die Tests mit einer klaren Meldung
//! uebersprungen statt fehlzuschlagen - ein reiner `cargo test`-Lauf ohne
//! vorherigen Build bleibt damit gruen.
//!
//! Der HTTP-Client ist handgeschrieben (`std::net::TcpStream`): eine Anfrage je
//! Verbindung mit `Connection: close`. Gelesen wird, bis `Content-Length`
//! erfuellt ist oder die Verbindung endet - kein TLS, kein Chunked-Handling.
//!
//! Jeder Test startet eine eigene Agent-Instanz (frischer Datenordner) und
//! beendet sie ueber `Drop` wieder; dadurch bleiben die Faelle unabhaengig
//! voneinander und es bleibt kein Prozess zurueck.

use std::io::{Read, Write};
use std::net::{IpAddr, Ipv4Addr, SocketAddr, TcpListener, TcpStream, UdpSocket};
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::Mutex;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use serde_json::{json, Value};

/// Dateiname der Agent-EXE.
const EXE_NAME: &str = "pc-agent.exe";
/// Portbereich der Testinstanzen (bewusst weg von 8000).
const PORT_FIRST: u16 = 18300;
const PORT_LAST: u16 = 18400;
/// So lange darf ein Start hoechstens dauern.
const READY_TIMEOUT: Duration = Duration::from_secs(15);
/// Abstand der Bereitschaftspruefung.
const READY_POLL: Duration = Duration::from_millis(100);
/// So oft wird bei einem Port-Konflikt der naechste Port probiert.
const START_ATTEMPTS: usize = 5;
/// Zeitlimit fuer normale Anfragen (Sensoren lesen blockierend).
const IO_TIMEOUT: Duration = Duration::from_secs(20);
/// Zeitlimit fuer die kurze Bereitschaftspruefung.
const PROBE_TIMEOUT: Duration = Duration::from_millis(500);
/// Kopfzeile gegen CSRF (localhost, siehe `routes::csrf_guard`).
const CSRF_HEADER: (&str, &str) = ("X-PC-Steuerung", "1");

/// Startvorgaenge laufen nacheinander, damit zwei Tests nie gleichzeitig
/// denselben Port reservieren. Die Testkoerper selbst laufen danach parallel.
static START_LOCK: Mutex<()> = Mutex::new(());

/// Ports, die in diesem Lauf schon an einen Agenten vergeben wurden.
static USED_PORTS: Mutex<Vec<u16>> = Mutex::new(Vec::new());

/// Eine laufende Agent-Instanz fuer einen Test.
struct Agent {
    child: Option<Child>,
    port: u16,
    data_dir: PathBuf,
}

impl Agent {
    /// Startet die EXE und wartet, bis sie antwortet.
    /// `None` = EXE fehlt (Meldung bereits ausgegeben, Test ueberspringen).
    fn start() -> Option<Agent> {
        let exe = match agent_exe() {
            Some(path) => path,
            None => {
                eprintln!(
                    "UEBERSPRUNGEN: {} nicht gefunden (erwartet unter 'target/debug/' oder \
                     'target/release/'). Bitte zuerst 'cargo build' in 'PC Agent Rust' ausfuehren.",
                    EXE_NAME
                );
                return None;
            }
        };

        // Nur das Starten ist serialisiert (Port waehlen + warten).
        let _guard = START_LOCK
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());

        let mut last_problem = "kein freier Port gefunden".to_string();
        for _ in 0..START_ATTEMPTS {
            let Some(port) = free_port() else {
                break;
            };
            let data_dir = unique_data_dir();
            let mut child = spawn_agent(&exe, port, &data_dir).expect("Agent starten");
            match wait_until_ready(&mut child, port) {
                Ok(()) => {
                    reserve_port(port);
                    return Some(Agent {
                        child: Some(child),
                        port,
                        data_dir,
                    });
                }
                Err(problem) => {
                    // Prozess sauber beenden, bevor der naechste Port probiert wird.
                    let _ = child.kill();
                    let _ = child.wait();
                    remove_dir(&data_dir);
                    last_problem = format!(
                        "Port {port}: {problem} (Log: {})",
                        data_dir.join("agent.log").display()
                    );
                }
            }
        }
        panic!("Agent liess sich nicht starten: {last_problem}");
    }

    /// GET ohne weitere Kopfzeilen.
    fn get(&self, path: &str) -> HttpResponse {
        request(self.port, "GET", path, &[], None, IO_TIMEOUT)
            .unwrap_or_else(|error| panic!("GET {path} fehlgeschlagen: {error}"))
    }

    /// POST mit CSRF-Kopfzeile (localhost braucht sie, siehe `csrf_guard`).
    fn post(&self, path: &str, body: Option<&str>) -> HttpResponse {
        self.post_with(path, body, true)
    }

    /// POST ohne CSRF-Kopfzeile - fuer den 403-Fall.
    fn post_without_csrf(&self, path: &str, body: Option<&str>) -> HttpResponse {
        self.post_with(path, body, false)
    }

    fn post_with(&self, path: &str, body: Option<&str>, csrf: bool) -> HttpResponse {
        let mut headers: Vec<(&str, &str)> = Vec::new();
        if csrf {
            headers.push(CSRF_HEADER);
        }
        if body.is_some() {
            headers.push(("Content-Type", "application/json"));
        }
        request(self.port, "POST", path, &headers, body, IO_TIMEOUT)
            .unwrap_or_else(|error| panic!("POST {path} fehlgeschlagen: {error}"))
    }
}

impl Drop for Agent {
    /// Beendet den Kindprozess auch bei einem Testfehler (kein Prozess-Leak).
    fn drop(&mut self) {
        if let Some(mut child) = self.child.take() {
            let _ = child.kill();
            let _ = child.wait();
        }
        remove_dir(&self.data_dir);
    }
}

/// Sucht die gebaute EXE: `target/debug` vor `target/release`.
fn agent_exe() -> Option<PathBuf> {
    let manifest = PathBuf::from(env!("CARGO_MANIFEST_DIR"));
    ["debug", "release"]
        .iter()
        .map(|profile| manifest.join("target").join(profile).join(EXE_NAME))
        .find(|candidate| candidate.is_file())
}

/// Erster Port aus dem Testbereich, der sich binden laesst.
///
/// Geprueft wird bewusst auf `0.0.0.0` (so bindet auch der Agent) und **nicht**
/// auf `127.0.0.1`: Windows laesst eine zweite, genauere Bindung auf denselben
/// Port zu, wenn der Wildcard-Port schon belegt ist. Mit einer 127.0.0.1-Probe
/// wuerden zwei Tests denselben Port bekommen und sich einen Agenten teilen.
fn free_port() -> Option<u16> {
    let used = used_ports();
    (PORT_FIRST..=PORT_LAST).find(|port| {
        !used.contains(port) && TcpListener::bind(("0.0.0.0", *port)).is_ok()
    })
}

/// Ports, die in diesem Lauf schon an einen Agenten vergeben wurden. Der
/// Bereich ist gross genug; freigegeben wird nichts.
fn used_ports() -> Vec<u16> {
    USED_PORTS
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
        .clone()
}

/// Haelt einen vergebenen Port fest (Aufruf unter `START_LOCK`).
fn reserve_port(port: u16) {
    USED_PORTS
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
        .push(port);
}

/// Eindeutiger Datenordner je Lauf und Test.
fn unique_data_dir() -> PathBuf {
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|value| value.as_nanos())
        .unwrap_or_default();
    std::env::temp_dir().join(format!("pc-agent-http-{}-{}", std::process::id(), nanos))
}

/// Startet den Agenten ohne Konsolenfenster und mit isoliertem Datenordner.
fn spawn_agent(exe: &Path, port: u16, data_dir: &Path) -> std::io::Result<Child> {
    Command::new(exe)
        .env("PC_AGENT_DATA", data_dir)
        .env("PC_AGENT_PORT", port.to_string())
        // Nichts aus der Umgebung des Testlaufs uebernehmen.
        .env_remove("PC_AGENT_TOKEN")
        .env_remove("PC_AGENT_CORS")
        .env_remove("PC_WOL_BROADCAST")
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .spawn()
}

/// Wartet aktiv (Poll alle 100 ms, hoechstens 15 s) auf die erste Antwort.
fn wait_until_ready(child: &mut Child, port: u16) -> Result<(), String> {
    let deadline = Instant::now() + READY_TIMEOUT;
    let mut last = "keine Antwort".to_string();
    while Instant::now() < deadline {
        if let Ok(Some(status)) = child.try_wait() {
            return Err(format!("Prozess vorzeitig beendet ({status})"));
        }
        match probe_ready(port) {
            Ok(()) => {
                // Nachpruefung: lebt unser Prozess noch? Antwortet ein fremder
                // Server, war der Port belegt und der naechste ist dran.
                return match child.try_wait() {
                    Ok(None) => Ok(()),
                    Ok(Some(status)) => {
                        Err(format!("Prozess nach der ersten Antwort beendet ({status})"))
                    }
                    Err(error) => Err(format!("Prozessstatus nicht lesbar: {error}")),
                };
            }
            Err(problem) => last = problem,
        }
        std::thread::sleep(READY_POLL);
    }
    Err(format!(
        "keine Antwort binnen {} s ({last})",
        READY_TIMEOUT.as_secs()
    ))
}

/// `GET /ping` ist im Agenten nur als `POST` registriert - erreichbar ist der
/// Server deshalb bei **200 oder 405**. Jede andere Antwort gilt als
/// "noch nicht bereit".
fn probe_ready(port: u16) -> Result<(), String> {
    let response = request(port, "GET", "/ping", &[], None, PROBE_TIMEOUT)?;
    if response.status == 200 || response.status == 405 {
        Ok(())
    } else {
        Err(format!("GET /ping antwortet {}", response.status))
    }
}

/// Entfernt den Test-Datenordner; unter Windows sind Dateien kurz gesperrt,
/// deshalb hoechstens fuenf Versuche.
fn remove_dir(path: &Path) {
    for _ in 0..5 {
        if !path.exists() || std::fs::remove_dir_all(path).is_ok() {
            return;
        }
        std::thread::sleep(Duration::from_millis(100));
    }
}

// ---------------- Handgeschriebener HTTP-Client ----------------

/// Eine gelesene Antwort: Statuszeile, Kopfzeilen, Body als Text.
struct HttpResponse {
    status: u16,
    headers: Vec<(String, String)>,
    body: String,
}

impl HttpResponse {
    /// Erste Kopfzeile mit diesem Namen (Name wird kleingeschrieben verglichen).
    fn header(&self, name: &str) -> Option<&str> {
        self.headers
            .iter()
            .find(|(key, _)| key == name)
            .map(|(_, value)| value.as_str())
    }

    /// Body als JSON; bei Unsinn eine verstaendliche Meldung.
    fn json(&self) -> Value {
        serde_json::from_str(&self.body)
            .unwrap_or_else(|error| panic!("Antwort ist kein JSON ({error}): {}", self.preview()))
    }

    /// Kurzfassung fuer Fehlermeldungen (Rumpf kann HTML sein).
    fn preview(&self) -> String {
        let text = self.body.trim();
        let short: String = text.chars().take(300).collect();
        format!("Status {}, Body: {short}", self.status)
    }
}

/// Schickt eine Anfrage und liest die Antwort bis zum Verbindungsende.
///
/// Eine Verbindung je Anfrage (`Connection: close`), damit kein
/// Chunked-/Keep-Alive-Zustand verwaltet werden muss.
fn request(
    port: u16,
    method: &str,
    path: &str,
    headers: &[(&str, &str)],
    body: Option<&str>,
    timeout: Duration,
) -> Result<HttpResponse, String> {
    let address: SocketAddr = format!("127.0.0.1:{port}")
        .parse()
        .map_err(|error| format!("Adresse ungueltig: {error}"))?;
    request_to(address, method, path, headers, body, timeout)
}

/// Wie `request`, aber an eine explizite Zieladresse (z. B. die LAN-IP des
/// eigenen Rechners, damit der Agent die Anfrage als nicht-lokal einordnet).
fn request_to(
    address: SocketAddr,
    method: &str,
    path: &str,
    headers: &[(&str, &str)],
    body: Option<&str>,
    timeout: Duration,
) -> Result<HttpResponse, String> {
    let mut stream = TcpStream::connect_timeout(&address, timeout)
        .map_err(|error| format!("Verbindung zu {address} fehlgeschlagen: {error}"))?;
    stream
        .set_read_timeout(Some(timeout))
        .map_err(|error| format!("Zeitlimit nicht setzbar: {error}"))?;
    stream
        .set_write_timeout(Some(timeout))
        .map_err(|error| format!("Zeitlimit nicht setzbar: {error}"))?;

    let mut text = format!("{method} {path} HTTP/1.1\r\nHost: {address}\r\nConnection: close\r\n");
    for (name, value) in headers {
        text.push_str(&format!("{name}: {value}\r\n"));
    }
    if let Some(body) = body {
        text.push_str(&format!("Content-Length: {}\r\n", body.len()));
    }
    text.push_str("\r\n");
    if let Some(body) = body {
        text.push_str(body);
    }

    stream
        .write_all(text.as_bytes())
        .map_err(|error| format!("Anfrage nicht sendbar: {error}"))?;
    let raw = read_response(&mut stream)?;
    parse_response(&raw)
}

/// Lokale, nicht-loopback IPv4-Adresse fuer einen echten LAN-Aufruf an den
/// eigenen Agenten. UDP-connect sendet keine Pakete, waehlt nur die Route.
fn lan_ipv4() -> Option<Ipv4Addr> {
    ["192.0.2.1:80", "8.8.8.8:53"].iter().find_map(|target| {
        let socket = UdpSocket::bind("0.0.0.0:0").ok()?;
        socket.connect(target).ok()?;
        match socket.local_addr().ok()?.ip() {
            IpAddr::V4(ip) if !ip.is_loopback() => Some(ip),
            _ => None,
        }
    })
}

/// Liest bis zum Verbindungsende oder bis die Antwort laut `Content-Length`
/// vollstaendig ist.
///
/// Windows meldet beim Schliessen der Verbindung machmal einen Reset
/// (`os error 10054`), obwohl die Antwort schon komplett angekommen ist. Eine
/// vollstaendige Antwort zaehlt deshalb auch dann.
fn read_response(stream: &mut TcpStream) -> Result<Vec<u8>, String> {
    let mut raw = Vec::new();
    let mut chunk = [0u8; 4096];
    loop {
        match stream.read(&mut chunk) {
            Ok(0) => return Ok(raw),
            Ok(read) => {
                raw.extend_from_slice(&chunk[..read]);
                if response_complete(&raw) {
                    return Ok(raw);
                }
            }
            Err(error) => {
                if response_complete(&raw) {
                    return Ok(raw);
                }
                return Err(format!("Antwort nicht lesbar: {error}"));
            }
        }
    }
}

/// Ist die Antwort vollstaendig? Grundlage ist `Content-Length`; ohne diese
/// Kopfzeile gilt weiter "bis zum Verbindungsende" (kein Chunked-Handling).
fn response_complete(raw: &[u8]) -> bool {
    let Some(split) = find_bytes(raw, b"\r\n\r\n") else {
        return false;
    };
    let head = String::from_utf8_lossy(&raw[..split]).to_ascii_lowercase();
    let length = head
        .lines()
        .filter_map(|line| line.strip_prefix("content-length:"))
        .filter_map(|value| value.trim().parse::<usize>().ok())
        .next();
    matches!(length, Some(length) if raw.len() >= split + 4 + length)
}

/// Position einer Bytefolge (fuer die Kopfzeilen-Grenze).
fn find_bytes(haystack: &[u8], needle: &[u8]) -> Option<usize> {
    haystack
        .windows(needle.len())
        .position(|window| window == needle)
}

/// Zerlegt eine HTTP/1.1-Antwort in Status, Kopfzeilen und Body.
fn parse_response(raw: &[u8]) -> Result<HttpResponse, String> {
    let text = String::from_utf8_lossy(raw).to_string();
    let Some(split) = text.find("\r\n\r\n") else {
        return Err(format!("Antwort ohne Kopfzeilen: {text:?}"));
    };
    let head = &text[..split];
    let body = text[split + 4..].to_string();

    let mut lines = head.split("\r\n");
    let status_line = lines.next().unwrap_or_default();
    let status = status_line
        .split_whitespace()
        .nth(1)
        .and_then(|code| code.parse::<u16>().ok())
        .ok_or_else(|| format!("Statuszeile unlesbar: {status_line:?}"))?;
    let headers = lines
        .filter_map(|line| {
            let (name, value) = line.split_once(':')?;
            Some((name.trim().to_ascii_lowercase(), value.trim().to_string()))
        })
        .collect();
    Ok(HttpResponse {
        status,
        headers,
        body,
    })
}

/// Prueft den Statuscode und zeigt bei Fehlschlag die ganze Antwort.
fn expect_status(response: &HttpResponse, expected: u16, what: &str) {
    assert_eq!(
        response.status,
        expected,
        "{what}: erwartet {expected}, bekommen {}",
        response.preview()
    );
}

// ---------------- Faelle ----------------

/// 1) GET /status: online, Energieplan, kein Simulationsfeld mehr.
#[test]
fn status_zeigt_echtbetrieb_ohne_simulationsfeld() {
    // `None` = EXE fehlt, Meldung kam bereits aus `Agent::start`.
    let Some(agent) = Agent::start() else { return };

    let response = agent.get("/status");
    expect_status(&response, 200, "GET /status");
    assert!(
        response
            .header("content-type")
            .unwrap_or_default()
            .contains("application/json"),
        "GET /status muss JSON liefern, Kopfzeilen: {:?}",
        response.headers
    );

    let body = response.json();
    assert_eq!(
        body["online"],
        json!(true),
        "online fehlt oder ist falsch: {body}"
    );
    assert!(
        body.get("simulate").is_none(),
        "der Status darf kein simulate-Feld mehr liefern: {body}"
    );
    assert!(
        body["power_plan"].is_string(),
        "power_plan fehlt oder ist kein Text: {body}"
    );
}

/// 2) GET /metrics: CPU (erste Antwort darf null sein), RAM, Kerne.
#[test]
fn metrics_liefert_werte() {
    let Some(agent) = Agent::start() else { return };

    let response = agent.get("/metrics");
    expect_status(&response, 200, "GET /metrics");
    let body = response.json();

    assert!(
        body.get("cpu_percent").is_some(),
        "cpu_percent fehlt (darf null sein): {body}"
    );
    assert!(
        body["ram_percent"].as_f64().is_some(),
        "ram_percent fehlt oder ist keine Zahl: {body}"
    );
    assert!(
        body["cpu_cores"].as_u64().unwrap_or(0) > 0,
        "cpu_cores muss groesser als 0 sein: {body}"
    );

    // Zweite Stichprobe: ein Prozentwert ist dann erwartbar. Der Test bleibt
    // tolerant, weil die Messung von der Umgebung abhaengt.
    std::thread::sleep(Duration::from_millis(300));
    let second = agent.get("/metrics").json();
    if let Some(percent) = second["cpu_percent"].as_f64() {
        assert!(
            (0.0..=100.0).contains(&percent),
            "cpu_percent ausserhalb 0..=100: {second}"
        );
    }
}

/// 3) GET /sensors: alle sieben Bloecke; fehlende Werte mit `reason`.
#[test]
fn sensors_hat_alle_bloecke() {
    let Some(agent) = Agent::start() else { return };

    let response = agent.get("/sensors");
    expect_status(&response, 200, "GET /sensors");
    let body = response.json();

    for key in ["cpu", "ram", "gpu", "network", "fans", "temperatures"] {
        let block = body
            .get(key)
            .unwrap_or_else(|| panic!("Block '{key}' fehlt: {body}"));
        let available = block["available"].as_bool().unwrap_or_else(|| {
            panic!("'{key}.available' fehlt oder ist kein Wahrheitswert: {block}")
        });
        if !available {
            let reason = block["reason"].as_str().unwrap_or_default();
            assert!(
                !reason.trim().is_empty(),
                "'{key}' ist nicht verfuegbar, nennt aber keinen Grund: {block}"
            );
        }
    }
    assert!(
        body["disks"].is_array(),
        "disks muss eine Liste sein (darf leer sein): {body}"
    );
}

/// 4) GET /warnings: Regeln, aktive Warnungen, Verlauf, Takt.
#[test]
fn warnings_hat_regeln_und_takt() {
    let Some(agent) = Agent::start() else { return };

    let response = agent.get("/warnings");
    expect_status(&response, 200, "GET /warnings");
    let body = response.json();

    for key in ["rules", "active", "triggered"] {
        assert!(
            body[key].is_array(),
            "'{key}' fehlt oder ist keine Liste: {body}"
        );
    }
    assert!(
        body["interval_s"].as_u64().unwrap_or(0) > 0,
        "interval_s fehlt oder ist 0: {body}"
    );
}

/// 5) POST /warnings: ohne CSRF-Kopfzeile 403, mit Kopfzeile gespeichert.
#[test]
fn warnings_schreiben_braucht_csrf_kopfzeile() {
    let Some(agent) = Agent::start() else { return };

    let before = agent.get("/warnings").json();
    let original = before["rules"].clone();
    assert!(
        original.is_array(),
        "Regelsatz fehlt vor dem Speichern: {before}"
    );

    let rules = json!({
        "rules": [{
            "id": "test-cpu",
            "label": "Testlast",
            "metric": "cpu_percent",
            "op": ">",
            "threshold": 75.0,
            "duration_s": 5,
            "enabled": true
        }]
    });
    let body = rules.to_string();

    // Ohne Kopfzeile: der CSRF-Schutz greift bei localhost.
    let denied = agent.post_without_csrf("/warnings", Some(&body));
    expect_status(&denied, 403, "POST /warnings ohne X-PC-Steuerung");

    // Mit Kopfzeile: gespeichert und im naechsten GET sichtbar.
    let saved = agent.post("/warnings", Some(&body));
    expect_status(&saved, 200, "POST /warnings mit X-PC-Steuerung");
    assert_eq!(saved.json()["ok"], json!(true), "Antwort ohne ok");

    let after = agent.get("/warnings").json();
    let ids: Vec<&str> = after["rules"]
        .as_array()
        .map(|rules| rules.iter().filter_map(|rule| rule["id"].as_str()).collect())
        .unwrap_or_default();
    assert_eq!(
        ids,
        vec!["test-cpu"],
        "gespeicherte Regel nicht sichtbar: {after}"
    );

    // Aufraeumen: den vorherigen Regelsatz zurueckschreiben.
    let restore = json!({ "rules": original }).to_string();
    let restored = agent.post("/warnings", Some(&restore));
    expect_status(&restored, 200, "POST /warnings (zuruecksetzen)");
}

/// 5b) POST /warnings: Dauer-Grenze des Agenten (3600 s ok, 3601 s -> 422).
#[test]
fn warnings_dauer_grenze_am_endpunkt() {
    let Some(agent) = Agent::start() else { return };

    let before = agent.get("/warnings").json();
    let original = before["rules"].clone();
    assert!(
        original.is_array(),
        "Regelsatz fehlt vor dem Speichern: {before}"
    );

    let draft = |duration_s: u64| {
        json!({
            "rules": [{
                "id": "test-dauer",
                "label": "Testdauer",
                "metric": "cpu_percent",
                "op": ">",
                "threshold": 75.0,
                "duration_s": duration_s,
                "enabled": true
            }]
        })
        .to_string()
    };

    let too_long = agent.post("/warnings", Some(&draft(3601)));
    expect_status(&too_long, 422, "POST /warnings mit duration_s 3601");
    let unchanged = agent.get("/warnings").json();
    assert_eq!(
        unchanged["rules"], original,
        "zu lange Dauer darf den Regelsatz nicht aendern: {unchanged}"
    );

    let at_limit = agent.post("/warnings", Some(&draft(3600)));
    expect_status(&at_limit, 200, "POST /warnings mit duration_s 3600");
    let after = agent.get("/warnings").json();
    assert_eq!(
        after["rules"][0]["duration_s"],
        json!(3600),
        "Grenze 3600 s nicht gespeichert: {after}"
    );

    // Aufraeumen: den vorherigen Regelsatz zurueckschreiben.
    let restore = json!({ "rules": original }).to_string();
    let restored = agent.post("/warnings", Some(&restore));
    expect_status(&restored, 200, "POST /warnings (zuruecksetzen)");
}

/// 6) Abgeschalteter Simulations-Endpunkt und ungueltige Shutdown-Parameter
///    werden abgewiesen, ohne eine echte Aktion auszuloesen.
#[test]
fn modus_endpunkt_entfernt_und_shutdown_validiert() {
    let Some(agent) = Agent::start() else { return };

    let mode = agent.post("/mode?simulate=true", None);
    expect_status(&mode, 404, "POST /mode (Endpunkt entfernt)");

    let invalid = agent.post("/shutdown?delay=keine-zahl", None);
    expect_status(&invalid, 422, "POST /shutdown mit ungueltigem delay");

    let too_long = agent.post("/shutdown?delay=86401", None);
    expect_status(&too_long, 422, "POST /shutdown mit zu grossem delay");

    let status = agent.get("/status").json();
    let pending = status["pending_shutdown"].as_f64().unwrap_or(-1.0);
    assert_eq!(pending, 0.0, "ungueltige Anfragen duerfen nichts planen: {status}");
}

#[test]
fn dateiauswahl_braucht_csrf_und_freigegebenen_ordner() {
    let Some(agent) = Agent::start() else { return };
    let root = agent.data_dir.join("Spiele");
    std::fs::create_dir(&root).unwrap();
    std::fs::write(root.join("Spiel.exe"), []).unwrap();
    let config = json!({ "scan_paths": [&root] }).to_string();
    let query = json!({ "root": &root }).to_string();
    let browse = "/games/browse";

    expect_status(&agent.post_without_csrf(browse, Some("{}")), 403, browse);
    expect_status(&agent.post(browse, Some(&query)), 403, browse);
    expect_status(&agent.post("/game-config", Some(&config)), 200, "/game-config");

    let response = agent.post(browse, Some(&query));
    expect_status(&response, 200, browse);
    assert_eq!(response.json()["entries"][0]["name"], "Spiel.exe");

    let outside = json!({ "root": &root, "path": ".." }).to_string();
    expect_status(&agent.post(browse, Some(&outside)), 400, browse);
}

/// 7) GET /games: `scanned_at` und eine Liste (darf leer sein).
#[test]
fn games_liste_ist_lesbar() {
    let Some(agent) = Agent::start() else { return };

    let response = agent.get("/games");
    expect_status(&response, 200, "GET /games");
    let body = response.json();

    assert!(
        body.get("scanned_at").is_some(),
        "scanned_at fehlt (darf null sein): {body}"
    );
    let games = body["games"]
        .as_array()
        .unwrap_or_else(|| panic!("games ist keine Liste: {body}"));
    for game in games {
        for key in ["name", "exe"] {
            assert!(game[key].is_string(), "Spiel ohne Text in '{key}': {game}");
        }
        for key in ["running", "hidden"] {
            assert!(
                game[key].is_boolean(),
                "Spiel ohne Wahrheitswert in '{key}': {game}"
            );
        }
    }
}

/// 7b) GET /installed-apps: Liste mit Text-Feldern und Wahrheitswert, `count` passt.
#[test]
fn installed_apps_liste_ist_lesbar() {
    let Some(agent) = Agent::start() else { return };

    let response = agent.get("/installed-apps");
    expect_status(&response, 200, "GET /installed-apps");
    let body = response.json();
    let apps = body["apps"]
        .as_array()
        .unwrap_or_else(|| panic!("apps ist keine Liste: {body}"));
    assert_eq!(
        body["count"].as_u64(),
        Some(apps.len() as u64),
        "count passt nicht zur Liste: {body}"
    );
    for app in apps {
        for key in ["id", "name", "version", "publisher", "install_location", "exe"] {
            assert!(app[key].is_string(), "Programm ohne Text in '{key}': {app}");
        }
        assert!(
            app["launchable"].is_boolean(),
            "Programm ohne Wahrheitswert in 'launchable': {app}"
        );
        assert!(
            !app["id"].as_str().unwrap_or_default().trim().is_empty(),
            "Programm ohne Kennung: {app}"
        );
    }

    // refresh-Parameter wird akzeptiert (gleiche Antwortform).
    let refreshed = agent.get("/installed-apps?refresh=1");
    expect_status(&refreshed, 200, "GET /installed-apps?refresh=1");
    assert!(refreshed.json()["apps"].is_array(), "refresh ohne apps-Liste");
}

/// 7c) POST /installed-apps/launch: CSRF-Pflicht, leere Kennung 422, unbekannt 404.
///     Es wird nie ein echtes Programm gestartet.
#[test]
fn installed_app_launch_validiert() {
    let Some(agent) = Agent::start() else { return };

    let body = json!({ "id": "" }).to_string();
    let denied = agent.post_without_csrf("/installed-apps/launch", Some(&body));
    expect_status(&denied, 403, "POST /installed-apps/launch ohne X-PC-Steuerung");

    let empty = agent.post("/installed-apps/launch", Some(&body));
    expect_status(&empty, 422, "POST /installed-apps/launch mit leerer Kennung");

    let unknown = json!({ "id": "app-gibtes-garantiert-nicht" }).to_string();
    let missing = agent.post("/installed-apps/launch", Some(&unknown));
    expect_status(&missing, 404, "POST /installed-apps/launch mit unbekannter Kennung");
    let payload = missing.json();
    assert!(
        payload["detail"].as_str().unwrap_or_default().contains("nicht gefunden"),
        "404 ohne klaren Hinweis: {payload}"
    );
}

/// 8) Unbekannter Pfad: 404 wie FastAPI.
#[test]
fn unbekannter_pfad_ist_404() {
    let Some(agent) = Agent::start() else { return };

    let response = agent.get("/gibtesnicht");
    expect_status(&response, 404, "GET /gibtesnicht");
    let body = response.json();
    let detail = body["detail"].as_str().unwrap_or_default();
    assert!(
        detail.contains("Not Found"),
        "404 ohne detail 'Not Found': {body}"
    );
}

/// 9) GET /auto-logon: liefert Status aus HKLM als JSON ohne Klartext.
#[test]
fn auto_logon_get_liefert_status() {
    let Some(agent) = Agent::start() else { return };

    let response = agent.get("/auto-logon");
    expect_status(&response, 200, "GET /auto-logon");
    let body = response.json();
    assert!(
        body["enabled"].is_boolean(),
        "enabled fehlt oder ist kein Wahrheitswert: {body}"
    );
    // user darf null oder string sein; auto_logon_count darf fehlen.
    if let Some(user) = body.get("user") {
        assert!(
            user.is_null() || user.is_string(),
            "user muss null oder string sein: {body}"
        );
    }
    // task_ready sagt der UI vorab, ob der elevated Task existiert.
    assert!(
        body["task_ready"].is_boolean(),
        "task_ready fehlt oder ist kein Wahrheitswert: {body}"
    );
    // Das Kennwort darf nie im Status auftauchen.
    assert!(
        !body.to_string().contains("password") && !body.to_string().contains("default_password"),
        "GET /auto-logon darf kein Kennwort liefern: {body}"
    );
}

/// GET /auto-logon bleibt von LAN erreichbar: dort greift wie bisher die
/// Auth (401 ohne Login), nicht der Loopback-Guard des POST-Zweigs.
#[test]
fn auto_logon_get_von_lan_bleibt_lesbar() {
    let Some(agent) = Agent::start() else { return };
    let Some(lan) = lan_ipv4() else {
        eprintln!("UEBERSPRUNGEN: keine nicht-loopback IPv4-Adresse gefunden.");
        return;
    };
    let address = SocketAddr::from((lan, agent.port));

    let response = request_to(address, "GET", "/auto-logon", &[], None, IO_TIMEOUT)
        .unwrap_or_else(|error| panic!("GET /auto-logon via {address} fehlgeschlagen: {error}"));
    expect_status(&response, 401, "GET /auto-logon von LAN ohne Login");
    assert!(
        response.header("www-authenticate").is_some(),
        "GET /auto-logon darf nicht am Loopback-Guard haengen: {}",
        response.preview()
    );
}

/// 10) POST /auto-logon ohne `X-Allow-Insecure-Autologon` -> 403.
///     Die Bestaetigung ist nicht nur UX-Vorgabe, sondern erzwungen. CSRF ist
///     gesetzt, damit der Request wirklich bis zur Kopfzeilen-Pruefung kommt;
///     der leere Benutzer verhindert selbst bei einem Regressionsfehler jeden
///     Schreibzugriff.
#[test]
fn auto_logon_post_braucht_bestaetigungs_kopfzeile() {
    let Some(agent) = Agent::start() else { return };

    let body = json!({
        "enabled": true,
        "user": "",
        "password": ""
    })
    .to_string();
    let headers: Vec<(&str, &str)> = vec![CSRF_HEADER, ("Content-Type", "application/json")];
    // bewusst ohne X-Allow-Insecure-Autologon
    let response = request(
        agent.port,
        "POST",
        "/auto-logon",
        &headers,
        Some(&body),
        IO_TIMEOUT,
    )
    .expect("POST /auto-logon ohne Bestaetigung");
    assert_eq!(
        response.status, 403,
        "POST /auto-logon ohne Bestaetigungs-Kopfzeile muss 403 liefern, \
         bekommen Status {}: {}",
        response.status,
        response.preview()
    );
    let payload = response.json();
    let detail = payload["detail"].as_str().unwrap_or_default();
    assert!(
        detail.contains("Bestaetigung") && detail.contains("x-allow-insecure-autologon"),
        "403 muss von der Bestaetigungs-Kopfzeile stammen, nicht von CSRF: {payload}"
    );
    let reg = agent.data_dir.join("settings").join("auto-logon.reg");
    assert!(
        !reg.exists(),
        "abgelehnter POST darf keine .reg schreiben: {}",
        reg.display()
    );
}

/// POST /auto-logon von LAN -> 403 mit ok:false, bevor der Body gelesen
/// oder eine Datei geschrieben wird. Absichtlich kaputtes JSON: ohne Guard
/// wuerde schon der Json-Extractor ablehnen, der Handler liefe nie.
#[test]
fn auto_logon_post_von_lan_ist_gesperrt() {
    let Some(agent) = Agent::start() else { return };
    let Some(lan) = lan_ipv4() else {
        eprintln!("UEBERSPRUNGEN: keine nicht-loopback IPv4-Adresse gefunden.");
        return;
    };
    let address = SocketAddr::from((lan, agent.port));
    let headers = [
        CSRF_HEADER,
        ("X-Allow-Insecure-Autologon", "1"),
        ("Content-Type", "application/json"),
    ];

    let response = request_to(
        address,
        "POST",
        "/auto-logon",
        &headers,
        Some("{ungueltig"),
        IO_TIMEOUT,
    )
    .unwrap_or_else(|error| panic!("POST /auto-logon via {address} fehlgeschlagen: {error}"));
    expect_status(&response, 403, "POST /auto-logon von LAN");
    assert!(
        response
            .header("content-type")
            .unwrap_or_default()
            .contains("application/json"),
        "LAN-403 muss JSON sein: {}",
        response.preview()
    );
    let body = response.json();
    assert_eq!(body["ok"], json!(false), "LAN-403 ohne ok:false: {body}");
    let detail = body["detail"].as_str().unwrap_or_default();
    assert!(
        detail.contains("nur lokal") && detail.contains("localhost"),
        "LAN-403 ohne klaren Hinweis auf localhost: {body}"
    );
    let reg = agent.data_dir.join("settings").join("auto-logon.reg");
    assert!(
        !reg.exists(),
        "LAN-Aufruf darf keine .reg schreiben: {}",
        reg.display()
    );
}

/// POST /auto-logon von 127.0.0.1 kommt weiter bis zum
/// Extractor (400 wegen kaputtem JSON, kein Loopback-403).
#[test]
fn auto_logon_post_von_loopback_bleibt_erlaubt() {
    let Some(agent) = Agent::start() else { return };
    let headers = [
        CSRF_HEADER,
        ("X-Allow-Insecure-Autologon", "1"),
        ("Content-Type", "application/json"),
    ];

    let response = request(
        agent.port,
        "POST",
        "/auto-logon",
        &headers,
        Some("{ungueltig"),
        IO_TIMEOUT,
    )
    .expect("POST /auto-logon von loopback");
    assert_eq!(
        response.status,
        400,
        "Loopback-POST muss den Guard passieren und am Json-Extractor scheitern: {}",
        response.preview()
    );
    assert!(
        !response.body.contains("nur lokal"),
        "Loopback-POST darf nicht vom Loopback-Guard abgelehnt werden: {}",
        response.preview()
    );
    let reg = agent.data_dir.join("settings").join("auto-logon.reg");
    assert!(!reg.exists(), "ungueltiger Body darf keine .reg schreiben");
}

/// 12) POST /auto-logon/setup-task ohne CSRF-Kopfzeile -> 403.
#[test]
fn auto_logon_setup_task_braucht_csrf_kopfzeile() {
    let Some(agent) = Agent::start() else { return };

    let denied = agent.post_without_csrf("/auto-logon/setup-task", None);
    expect_status(&denied, 403, "POST /auto-logon/setup-task ohne X-PC-Steuerung");
}

/// 13) GET /power-plans: Liste aus powercfg (nur lesend) inklusive aktivem Plan.
#[test]
fn power_plans_liefert_liste() {
    let Some(agent) = Agent::start() else { return };

    let response = agent.get("/power-plans");
    expect_status(&response, 200, "GET /power-plans");
    let body = response.json();
    assert!(
        body["active"].is_string(),
        "active fehlt oder ist kein Text: {body}"
    );
    let plans = body["plans"]
        .as_array()
        .unwrap_or_else(|| panic!("plans ist keine Liste: {body}"));
    assert!(!plans.is_empty(), "plans darf nicht leer sein: {body}");
    for plan in plans {
        for key in ["guid", "name", "key"] {
            assert!(plan[key].is_string(), "Feld '{key}' fehlt: {plan}");
        }
        for key in ["active", "custom"] {
            assert!(
                plan[key].is_boolean(),
                "Feld '{key}' ist kein Wahrheitswert: {plan}"
            );
        }
        let guid = plan["guid"].as_str().unwrap_or_default();
        assert_eq!(guid.len(), 36, "guid unerwartet: {plan}");
    }
}

/// 14) POST /power-plan/create: ungueltige Eingaben werden abgewiesen, ohne
///     einen echten Energieplan anzulegen (keine Systemaenderung im Test).
#[test]
fn power_plan_create_validiert_eingaben() {
    let Some(agent) = Agent::start() else { return };

    let empty_name = agent.post("/power-plan/create", Some(r#"{"name":"   ","base":"balanced"}"#));
    expect_status(&empty_name, 422, "POST /power-plan/create mit leerem Namen");

    let bad_base = agent.post("/power-plan/create", Some(r#"{"name":"Test","base":"nicht-gueltig"}"#));
    expect_status(&bad_base, 422, "POST /power-plan/create mit ungueltigem Basisplan");

    let bad_plan = agent.post("/power-plan?name=kein-plan", None);
    expect_status(&bad_plan, 422, "POST /power-plan mit unbekanntem Namen");

    // Ohne CSRF-Kopfzeile bleibt der Endpunkt fuer localhost gesperrt.
    let denied = agent.post_without_csrf("/power-plan/create", Some(r#"{"name":"Test","base":"balanced"}"#));
    expect_status(&denied, 403, "POST /power-plan/create ohne X-PC-Steuerung");
}
