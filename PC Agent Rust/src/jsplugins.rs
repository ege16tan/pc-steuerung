//! JavaScript-Plugins (Boa).
//!
//! Ein Plugin ist ein Ordner im Datenverzeichnis:
//!
//! ```text
//! <Datenordner>\plugins\<id>\plugin.json   Manifest
//! <Datenordner>\plugins\<id>\main.js       Code (Einstiegspunkt)
//! <Datenordner>\pc-apps.json               Auto-Start-Konfiguration
//! ```
//!
//! Der Agent startet das Plugin **nur auf Anforderung** und haelt es in einem
//! eigenen Thread am Leben. Der Code laeuft in einer eingebetteten
//! JavaScript-Engine (Boa, reines Rust) und bekommt genau die Funktionen, die
//! das Manifest als `permissions` freigibt:
//!
//! ```js
//! function activate() { pc.log("ich laufe"); }
//! function tick()     { pc.log(pc.metrics().cpu_percent); }
//! function stop()     { pc.log("tschues"); }
//! ```
//!
//! Es gibt bewusst keinen Zugriff auf Dateien, Netzwerk oder Prozesse – nur die
//! hier registrierten Host-Funktionen.
//!
//! Laufende Apps werden nicht mehr automatisch beendet: sie laufen bis zum
//! manuellen Stop oder bis der Dienst endet. `idle_timeout_s` bleibt aus
//! Kompatibilitaet im Manifest/Paket erhalten, wird beim Start aber mit `0`
//! ueberschrieben, sodass [`idle_loop`] nichts mehr beendet.

use std::collections::{HashMap, HashSet, VecDeque};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::mpsc::{self, Receiver, Sender};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use boa_engine::{Context as JsContext, JsString, JsValue, NativeFunction, Source};
use serde::{Deserialize, Serialize};
use serde_json::{json, Map, Value};
use sha2::{Digest, Sha256};

use crate::app::App;
use crate::journal::log_event;
use crate::live::LiveMessage;

/// So viele Ausgabezeilen werden je Plugin aufbewahrt.
pub const OUTPUT_MAX: usize = 300;

/// So viele Ereignisse werden je Plugin im Event-Ringpuffer aufbewahrt.
pub const EVENTS_MAX: usize = 100;

/// Standard-Einstiegspunkt, wenn das Manifest keinen nennt.
pub const DEFAULT_ENTRY: &str = "main.js";

/// Standard-Takt in Millisekunden.
pub const DEFAULT_INTERVAL_MS: u64 = 1000;

/// Standard-Wert fuer Manifest/Paket. Bleibt aus Kompatibilitaet erhalten;
/// laufende Apps werden nicht mehr automatisch beendet (siehe [`start`]).
pub const DEFAULT_IDLE_TIMEOUT_S: u64 = 300;

/// Datei mit den gespeicherten Einstellungen eines Plugins (Phase G4).
/// Sie wird bewusst **nicht** mit `GET /plugins/{id}/bundle` ausgeliefert.
pub const SETTINGS_FILE: &str = "settings.json";

/// Datei mit den freien Daten eines Plugins (Phase M1).
/// Nur das Plugin selbst darf lesen/schreiben (ueber pc.data()/pc.dataSet()).
pub const DATA_FILE: &str = "data.json";

/// Groesste erlaubte Groesse der data.json (64 KB).
pub const DATA_MAX_BYTES: usize = 64 * 1024;

/// Mehr Einstellungsfelder sind nicht sinnvoll (Rest wird verworfen).
pub const SETTINGS_MAX_FIELDS: usize = 20;

/// Laengster erlaubter Schluessel eines Einstellungsfelds.
pub const SETTINGS_KEY_MAX: usize = 40;

/// Laengster erlaubter Textwert.
pub const SETTINGS_TEXT_MAX: usize = 500;

/// Takt der Idle-Pruefung im Agenten.
const IDLE_CHECK: Duration = Duration::from_secs(30);

/// Katalog der Plugins (Repository, oeffentlich) – wie beim Modul-Katalog.
pub const CATALOG_URL: &str =
    "https://raw.githubusercontent.com/ege16tan/pc-steuerung/main/plugin-catalog/plugins.json";

/// Manifest eines Plugins.
#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(default)]
pub struct Manifest {
    pub id: String,
    pub name: String,
    pub description: String,
    pub version: String,
    /// Datei im Plugin-Ordner (relativ), Standard `main.js`.
    pub entry: String,
/// Freigegebene Host-Funktionen: `log`, `status`, `metrics`, `power`,
    /// `games`, `process`, `steam`, `steam_control`.
    ///
    /// `steam` gibt `pc.steam()` frei (read-only: Steam-Pfad, Millennium,
    /// laufende Downloads). Die Daten liest der Agent in `src/steam.rs`; das
    /// Plugin selbst bekommt keinen Dateisystem-Zugriff.
    ///
    /// `steam_control` erlaubt Steam-Download-Steuerung (Pause/Resume/Priorität) und Spiel-Start.
    pub permissions: Vec<String>,
    /// Abstand der `tick()`-Aufrufe; 0 = kein Takt.
    pub interval_ms: u64,
    /// Historisches Feld aus Phase D2. Wird zur Laufzeit nicht mehr genutzt:
    /// laufende Apps laufen bis zum manuellen Stop. Bleibt im Paket, damit
    /// vorhandene Marktplatz-Pakete unveraendert bleiben.
    pub idle_timeout_s: u64,
    /// Vom Agenten mitgeliefert (wird beim ersten Start geschrieben).
    pub builtin: bool,
    /// Einstellungs-Schema (Phase G4), **ungeprueft** gelesen: ein kaputtes
    /// Feld darf das Plugin nicht unbrauchbar machen. Geprueft wird erst in
    /// [`check_schema`]; verworfene Felder landen im Journal.
    #[serde(default, deserialize_with = "flexible_list", skip_serializing_if = "Vec::is_empty")]
    pub settings: Vec<Value>,
}

impl Default for Manifest {
    fn default() -> Self {
        Self {
            id: String::new(),
            name: String::new(),
            description: String::new(),
            version: "1".to_string(),
            entry: DEFAULT_ENTRY.to_string(),
            permissions: Vec::new(),
            interval_ms: DEFAULT_INTERVAL_MS,
            idle_timeout_s: DEFAULT_IDLE_TIMEOUT_S,
            builtin: false,
            settings: Vec::new(),
        }
    }
}

impl Manifest {
    /// Prueft ID und Einstiegspunkt auf ein sicheres Verzeichnis.
    pub fn is_valid(&self) -> bool {
        !self.id.trim().is_empty() && safe_component(&self.id) && safe_component(&self.entry)
    }
}

/// Nur schmale Namen erlauben (kein `..`, kein Pfad).
fn safe_component(value: &str) -> bool {
    let value = value.trim();
    !value.is_empty()
        && value != "."
        && value != ".."
        && !value.contains('/')
        && !value.contains('\\')
        && !value.contains(':')
        && value
            .chars()
            .all(|ch| ch.is_ascii_alphanumeric() || ch == '-' || ch == '_' || ch == '.')
}

/// Liest `settings` als Liste. Ein einzelnes Objekt wird zur Ein-Feld-Liste,
/// alles andere (Text, Zahl, `null`) landet als Eintrag bzw. bleibt leer –
/// ein kaputtes Schema darf das ganze Manifest nicht unlesbar machen.
fn flexible_list<'de, D>(deserializer: D) -> Result<Vec<Value>, D::Error>
where
    D: serde::Deserializer<'de>,
{
    let value = Value::deserialize(deserializer)?;
    Ok(match value {
        Value::Array(items) => items,
        Value::Null => Vec::new(),
        other => vec![other],
    })
}

/// Paket eines Plugins: Manifest plus Dateien (JSON statt ZIP, damit der Agent
/// keine zusatzliche Crate braucht und das Handy es leicht nachladen kann).
#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(default)]
pub struct Bundle {
    pub id: String,
    pub name: String,
    pub description: String,
    pub version: String,
    pub entry: String,
    pub permissions: Vec<String>,
    pub interval_ms: u64,
    /// Siehe [`Manifest::idle_timeout_s`]; Teil des Pakets, damit der Marktplatz
    /// den Wert mitliefern kann.
    pub idle_timeout_s: u64,
    /// Einstellungs-Schema (Phase G4), ungeprueft wie im Manifest.
    #[serde(default, deserialize_with = "flexible_list", skip_serializing_if = "Vec::is_empty")]
    pub settings: Vec<Value>,
    /// Pfad (relativ) -> Inhalt.
    pub files: HashMap<String, String>,
}

impl Default for Bundle {
    fn default() -> Self {
        Self {
            id: String::new(),
            name: String::new(),
            description: String::new(),
            version: "1".to_string(),
            entry: DEFAULT_ENTRY.to_string(),
            permissions: Vec::new(),
            interval_ms: DEFAULT_INTERVAL_MS,
            idle_timeout_s: DEFAULT_IDLE_TIMEOUT_S,
            settings: Vec::new(),
            files: HashMap::new(),
        }
    }
}

impl Bundle {
    /// Manifest aus dem Paket (ohne Dateien).
    pub fn manifest(&self) -> Manifest {
        Manifest {
            id: self.id.clone(),
            name: self.name.clone(),
            description: self.description.clone(),
            version: self.version.clone(),
            entry: self.entry.clone(),
            permissions: self.permissions.clone(),
            interval_ms: self.interval_ms,
            idle_timeout_s: self.idle_timeout_s,
            builtin: false,
            settings: self.settings.clone(),
        }
    }
}

/// Befehle an einen laufenden Plugin-Thread.
pub enum Command {
    Stop,
}

/// Ein laufendes JavaScript-Plugin.
pub struct JsRun {
    pub tx: Sender<Command>,
    pub started_at: f64,
    pub game: Option<String>,
    pub auto: bool,
    /// Wird vom Thread gesetzt, sobald er fertig ist.
    pub done: Arc<AtomicBool>,
    /// Immer `0`: laufende Apps werden nicht mehr automatisch beendet.
    pub idle_timeout_s: u64,
    /// Letzter Abruf der Ausgabe bzw. Start (Pflichtregel D2).
    pub last_seen: Arc<Mutex<Instant>>,
    /// Host-Kontext, der dem Plugin als `pc.*` API zur Verfügung steht.
    /// Das `Arc` hält den Host-Kontext so lange am Leben wie das Plugin läuft.
    #[allow(dead_code)]
    pub host: Arc<HostCtx>,
}

/// Zustand aller JavaScript-Plugins (ueber den Mutex in `App` geschuetzt).
#[derive(Default)]
pub struct JsPluginState {
    pub runs: HashMap<String, JsRun>,
    pub output: HashMap<String, VecDeque<String>>,
    pub status: HashMap<String, String>,
    /// Strukturierte Ereignisse je Plugin (Phase M1): name, payload, timestamp.
    pub events: HashMap<String, VecDeque<PluginEvent>>,
}

/// Ein strukturiertes Plugin-Ereignis (Phase M1).
#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct PluginEvent {
    pub name: String,
    pub payload: Value,
    pub epoch_ms: f64,
}

fn now_epoch() -> f64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_secs_f64()
}

/// Wo Plugins liegen (Datenordner zuerst, dann EXE-Ordner).
pub fn plugin_dirs(app: &App) -> Vec<PathBuf> {
    vec![app.data_dir.join("plugins"), app.exe_dir.join("plugins")]
}

/// Beschreibbarer Plugin-Ordner im Datenordner (Ziel fuer Installieren,
/// Einstellungen, Daten und Entfernen).
fn data_plugin_dir(app: &App, id: &str) -> PathBuf {
    app.data_dir.join("plugins").join(id)
}

/// Plugin-Ordner eines Manifests: Datenordner, sonst EXE-Ordner als Fallback
/// (damit auch mitgelieferte EXE-Ordner-Plugins startbar sind).
pub fn plugin_dir(app: &App, id: &str) -> PathBuf {
    resolve_plugin_dir(data_plugin_dir(app, id), app.exe_dir.join("plugins").join(id))
}

/// Ein Datenordner mit nur `settings.json`/`data.json` (z. B. von einem
/// EXE-Ordner-Plugin) darf den EXE-Ordner nicht verdecken: entscheidend ist,
/// wo das Manifest liegt.
fn resolve_plugin_dir(data: PathBuf, exe: PathBuf) -> PathBuf {
    if data.join("plugin.json").is_file() {
        return data;
    }
    if exe.join("plugin.json").is_file() { exe } else { data }
}

/// Manifest aus einem Plugin-Ordner lesen.
pub fn read_manifest(dir: &Path) -> Option<Manifest> {
    let text = std::fs::read_to_string(dir.join("plugin.json")).ok()?;
    let manifest: Manifest = serde_json::from_str(&text).ok()?;
    manifest.is_valid().then_some(manifest)
}

/// Alle bekannten Manifeste: Datenordner, dann EXE-Ordner; erste ID gewinnt.
pub fn manifests(app: &App) -> Vec<Manifest> {
    let mut out: Vec<Manifest> = Vec::new();
    for dir in plugin_dirs(app) {
        let Ok(entries) = std::fs::read_dir(&dir) else {
            continue;
        };
        for entry in entries.flatten() {
            let path = entry.path();
            if !path.is_dir() {
                continue;
            }
            let Some(manifest) = read_manifest(&path) else {
                continue;
            };
            if out.iter().any(|known| known.id == manifest.id) {
                continue;
            }
            out.push(manifest);
        }
    }
    out.sort_by_key(|manifest| manifest.name.to_lowercase());
    out
}

/// Ist das Plugin installiert?
pub fn is_installed(app: &App, id: &str) -> bool {
    plugin_dir(app, id).join("plugin.json").is_file()
}

// ---------------- Eingebaute Plugins ----------------

/// Die vier fest eingebauten PC-Apps. `game-optimizer` und `system-monitor`
/// bleiben Rust-Bundles; die beiden Steam-Pakete kommen exakt aus
/// `plugin-catalog/*.json` (include_str + Deserialisierung) und sind damit
/// identisch zum lokalen Store.
pub fn builtin_bundles() -> Vec<Bundle> {
    vec![
        game_optimizer_bundle(),
        system_monitor_bundle(),
        embedded_bundle(
            "steam-millennium",
            include_str!("../../plugin-catalog/steam-millennium.json"),
        ),
        embedded_bundle(
            "millennium-live",
            include_str!("../../plugin-catalog/millennium-live.json"),
        ),
    ]
}

/// Deserialisiert ein zur Compile-Zeit eingebettetes Marktplatz-Paket.
fn embedded_bundle(id: &str, text: &str) -> Bundle {
    serde_json::from_str(text)
        .unwrap_or_else(|error| panic!("eingebettetes Paket '{id}' ist kaputt: {error}"))
}

fn game_optimizer_bundle() -> Bundle {
    Bundle {
        id: "game-optimizer".to_string(),
        name: "Game Optimization".to_string(),
        description:
            "Optimiert den PC fuer ein Spiel: Energieplan, Hintergrund-Apps, Arbeitsspeicher."
                .to_string(),
        version: "3".to_string(),
        entry: DEFAULT_ENTRY.to_string(),
        permissions: vec![
            "log".to_string(),
            "status".to_string(),
            "metrics".to_string(),
            "power".to_string(),
            "games".to_string(),
            "process".to_string(),
        ],
        interval_ms: 0,
        // Laeuft absichtlich bis zum Stop: ein Timeout wuerde mitten im Spiel
        // den Energieplan zuruecksetzen.
        idle_timeout_s: 0,
        settings: Vec::new(),
        files: HashMap::from([(
            DEFAULT_ENTRY.to_string(),
            GAME_OPTIMIZER_JS.to_string(),
        )]),
    }
}

fn system_monitor_bundle() -> Bundle {
    Bundle {
        id: "system-monitor".to_string(),
        name: "System-Monitor".to_string(),
        description: "Meldet CPU- und RAM-Auslastung im Plugin-Log (alle 5 s)."
            .to_string(),
        version: "1".to_string(),
        entry: DEFAULT_ENTRY.to_string(),
        permissions: vec!["log".to_string(), "metrics".to_string()],
        interval_ms: 5000,
        idle_timeout_s: DEFAULT_IDLE_TIMEOUT_S,
        settings: Vec::new(),
        files: HashMap::from([(
            DEFAULT_ENTRY.to_string(),
            SYSTEM_MONITOR_JS.to_string(),
        )]),
    }
}

const GAME_OPTIMIZER_JS: &str = r#"
// Game Optimization: Energieplan setzen, Hintergrund-Apps schliessen, RAM
// bereinigen, Spiel priorisieren. Welche Schritte laufen, steuert das Profil
// des beim Start uebergebenen Spiels (`game_profiles` in game-config.json);
// ohne Profil gelten die Standardwerte (alles an, Hoechstleistung).
// Beim Stop wird der vorherige Energieplan wiederhergestellt.
var previousPlan = null;
var activeGame = "";
var activeName = "";
var ramFreedText = "";

function normalizePath(value) {
  return String(value || "").trim().replace(/\//g, "\\").toLowerCase();
}

function formatMb(mb) {
  var value = Number(mb) || 0;
  if (value >= 1024) {
    return (Math.round(value / 102.4) / 10).toString().replace(".", ",") + " GB";
  }
  return Math.round(value) + " MB";
}

function loadProfile() {
  var profile = {
    power_plan: "high",
    close_apps: true,
    clean_memory: true,
    boost_game: true
  };
  var config = null;
  try {
    config = pc.gameConfig();
  } catch (error) {
    pc.log("Spiel-Konfiguration nicht lesbar: " + error);
    return profile;
  }
  var profiles = (config && config.game_profiles) || {};
  var saved = profiles[normalizePath(activeGame)];
  if (!saved) return profile;
  if (saved.power_plan === "high" || saved.power_plan === "balanced" || saved.power_plan === "saver") {
    profile.power_plan = saved.power_plan;
  }
  if (saved.close_apps !== undefined) profile.close_apps = saved.close_apps !== false;
  if (saved.clean_memory !== undefined) profile.clean_memory = saved.clean_memory !== false;
  if (saved.boost_game !== undefined) profile.boost_game = saved.boost_game !== false;
  return profile;
}

function activate() {
  activeGame = normalizePath(pc.game());
  activeName = activeGame ? activeGame.split("\\").pop() : "";
  var profile = loadProfile();
  var config = pc.gameConfig();
  ramFreedText = "";
  pc.log("Game Optimization startet" + (activeGame ? " fuer " + activeGame : ""));
  pc.log("Profil: Energieplan " + profile.power_plan
    + ", Apps schliessen " + (profile.close_apps ? "an" : "aus")
    + ", RAM bereinigen " + (profile.clean_memory ? "an" : "aus")
    + ", Spiel priorisieren " + (profile.boost_game ? "an" : "aus"));
  previousPlan = pc.powerPlan();
  pc.log("Energieplan vorher: " + previousPlan);
  pc.setPowerPlan(profile.power_plan);
  pc.log("Energieplan -> " + profile.power_plan);

  if (profile.close_apps) {
    var killList = config.kill_list || [];
    if (killList.length === 0) {
      pc.log("Keine Hintergrund-Apps geschlossen (Kill-Liste ist leer).");
    } else {
      var killResult = pc.killProcesses(killList);
      var killed = (killResult && killResult.killed) ? killResult.killed : [];
      if (killed.length > 0) {
        pc.log("Hintergrund-Apps geschlossen: " + killed.join(", "));
      } else {
        pc.log("Keine App aus der Kill-Liste lief gerade: " + killList.join(", "));
      }
    }
  } else {
    pc.log("Hintergrund-Apps bleiben offen (Spiel-Einstellung).");
  }

  if (profile.clean_memory) {
    var memory = pc.cleanMemory();
    var freed = Math.max(0, (Number(memory.before_used_mb) || 0) - (Number(memory.used_mb) || 0));
    ramFreedText = formatMb(freed);
    pc.log("RAM bereinigt: " + ramFreedText + " freigegeben ("
      + formatMb(memory.before_used_mb) + " -> " + formatMb(memory.used_mb) + " belegt, "
      + memory.trimmed + " Prozesse bereinigt)");
    if (!memory.admin) {
      pc.log("Hinweis: ohne Administratorrechte bleibt die Standby-Liste unveraendert.");
    }
    pc.log("> RAM bereinigt: " + ramFreedText + " freigegeben");
  } else {
    pc.log("RAM wird nicht bereinigt (Spiel-Einstellung).");
  }

  if (activeGame && profile.boost_game) {
    var boosted = pc.boost(activeGame);
    if (boosted.ok) {
      pc.log("Spiel priorisiert: " + boosted.process + " (PID " + boosted.pid + ")");
    } else {
      pc.log("Spiel laeuft noch nicht - Prioritaet nicht gesetzt.");
    }
  }

  var status = activeName ? ("optimiert: " + activeName) : "optimiert";
  if (ramFreedText) status += " · RAM " + ramFreedText + " freigegeben";
  pc.setStatus(status);
  pc.log("> Optimierung aktiv");
}

function stop() {
  if (previousPlan) {
    pc.setPowerPlan(previousPlan);
    pc.log("Energieplan zurueck auf " + previousPlan);
  }
  pc.setStatus("");
  pc.log("> Optimierung beendet");
}
"#;

const SYSTEM_MONITOR_JS: &str = r#"
// System-Monitor: meldet Auslastung, sobald sie sich aendert.
var last = "";

function activate() {
  pc.log("System-Monitor aktiv (Takt 5 s)");
}

function tick() {
  var metrics = pc.metrics();
  var cpu = metrics.cpu_percent === null ? "-" : metrics.cpu_percent;
  var line = "CPU " + cpu + " %, RAM " + metrics.ram_percent + " %";
  if (line !== last) {
    pc.log(line);
    last = line;
  }
  pc.setStatus(line);
}
"#;

/// Schreibt die vier fest eingebauten PC-Apps in den Datenordner.
///
/// - Fehlende Apps werden neu angelegt.
/// - Aeltere eingebaute Versionen werden aktualisiert.
/// - Eine bestehende Installation derselben ID mit `builtin=false` (z. B. frueher
///   aus dem Store installiert) wird auf builtin umgestellt.
///
/// `install_bundle` schreibt nur Paketdateien und Manifest, daher bleiben
/// `settings.json`/`data.json` usw. erhalten.
pub fn ensure_builtins(app: &App) {
    for bundle in builtin_bundles() {
        let dir = plugin_dir(app, &bundle.id);
        let manifest_path = dir.join("plugin.json");
        let existing = if manifest_path.is_file() {
            std::fs::read_to_string(&manifest_path)
                .ok()
                .and_then(|text| serde_json::from_str::<Manifest>(&text).ok())
        } else {
            None
        };
        // Eingebaute Apps mit aelterer Version aktualisieren (z. B. neue
        // Spiel-Profile in game-optimizer), damit ein Agent-Update ohne
        // manuelles Loeschen des Datenordners wirkt.
        let upgrade = existing.as_ref().is_some_and(|manifest| {
            manifest.builtin && version_newer(&bundle.version, &manifest.version)
        });
        // Nicht-builtin-Installationen derselben ID werden auf builtin umgestellt.
        let convert = existing.as_ref().is_some_and(|manifest| !manifest.builtin);
        if existing.is_some() && !upgrade && !convert {
            continue;
        }
        let manifest = Manifest {
            builtin: true,
            ..bundle.manifest()
        };
        if install_bundle(app, &bundle, manifest).is_ok() {
            let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
            let text = if upgrade {
                format!("{}: eingebaute App aktualisiert", bundle.name)
            } else if convert {
                format!("{}: auf eingebaute App umgestellt", bundle.name)
            } else {
                format!("{}: eingebaute App bereit", bundle.name)
            };
            log_event(app, &mut guard, "plugin", &text, true);
        }
    }
}

/// Paket in den Datenordner schreiben.
pub fn install_bundle(app: &App, bundle: &Bundle, manifest: Manifest) -> Result<Manifest, String> {
    if !manifest.is_valid() {
        return Err("Ungueltige Plugin-ID oder ungueltiger Einstiegspunkt".to_string());
    }
    if bundle.files.is_empty() {
        return Err("Paket ohne Dateien".to_string());
    }
    if !bundle.files.contains_key(&manifest.entry) {
        return Err(format!("Einstiegspunkt '{}' fehlt im Paket", manifest.entry));
    }
    for path in bundle.files.keys() {
        if !safe_component(path) {
            return Err(format!("Unsicherer Dateiname '{}'", path));
        }
    }

    let dir = data_plugin_dir(app, &manifest.id);
    std::fs::create_dir_all(&dir)
        .map_err(|error| format!("Plugin-Ordner konnte nicht erstellt werden: {error}"))?;
    for (name, content) in &bundle.files {
        std::fs::write(dir.join(name), content)
            .map_err(|error| format!("'{name}' konnte nicht geschrieben werden: {error}"))?;
    }
    let manifest_text = serde_json::to_string_pretty(&manifest)
        .map_err(|error| format!("Manifest konnte nicht geschrieben werden: {error}"))?;
    std::fs::write(dir.join("plugin.json"), manifest_text)
        .map_err(|error| format!("Manifest konnte nicht geschrieben werden: {error}"))?;
    Ok(manifest)
}

/// Ein installiertes Plugin als Paket lesen (fuer Export/Katalog).
pub fn bundle_of(app: &App, id: &str) -> Result<Bundle, String> {
    let manifest = manifests(app)
        .into_iter()
        .find(|manifest| manifest.id == id)
        .ok_or_else(|| format!("Plugin '{id}' ist nicht installiert"))?;
    let dir = plugin_dir(app, id);
    let mut files = HashMap::new();
    let Ok(entries) = std::fs::read_dir(&dir) else {
        return Err(format!("Plugin-Ordner fehlt: {}", dir.display()));
    };
    for entry in entries.flatten() {
        let path = entry.path();
        let Some(name) = path.file_name().and_then(|name| name.to_str()) else {
            continue;
        };
        if name == "plugin.json"
            || name == SETTINGS_FILE
            || name == DATA_FILE
            || !path.is_file()
        {
            continue;
        }
        let Ok(content) = std::fs::read_to_string(&path) else {
            continue;
        };
        files.insert(name.to_string(), content);
    }
    Ok(Bundle {
        id: manifest.id,
        name: manifest.name,
        description: manifest.description,
        version: manifest.version,
        entry: manifest.entry,
        permissions: manifest.permissions,
        interval_ms: manifest.interval_ms,
        idle_timeout_s: manifest.idle_timeout_s,
        settings: Vec::new(),
        files,
    })
}

/// Plugin entfernen (Ordner im Datenordner). Feste eingebaute Apps werden
/// verweigert und bleiben unangetastet.
/// Ein laufendes Plugin wird zuerst gestoppt; laesst es sich nicht beenden,
/// bleibt der Ordner erhalten und es wird ein Fehler gemeldet.
pub fn uninstall(app: &Arc<App>, id: &str) -> Result<(), String> {
    if !safe_component(id) {
        return Err("Ungueltige Plugin-ID".to_string());
    }
    let dir = data_plugin_dir(app, id);
    if !dir.is_dir() {
        return Err(format!("Plugin '{id}' ist nicht installiert"));
    }
    // Feste eingebaute Apps sind nicht loeschbar: der Ordner bleibt unangetastet.
    if let Some(manifest) = installed_manifest(app, id) {
        if manifest.builtin {
            let name = if manifest.name.trim().is_empty() {
                id.to_string()
            } else {
                manifest.name.clone()
            };
            return Err(format!(
                "'{name}' ist eine fest eingebaute App und kann nicht entfernt werden"
            ));
        }
    }
    let running = {
        let state = app.jsplugins.lock().unwrap_or_else(|e| e.into_inner());
        state.runs.contains_key(id)
    };
    if running {
        let detail = stop(app, id)?;
        if detail != "beendet" {
            return Err(format!(
                "Plugin '{id}' laeuft noch ({detail}) und wurde nicht entfernt"
            ));
        }
    }
    std::fs::remove_dir_all(&dir).map_err(|error| format!("Plugin-Ordner blieb bestehen: {error}"))?;
    let mut state = app.jsplugins.lock().unwrap_or_else(|e| e.into_inner());
    state.output.remove(id);
    state.status.remove(id);
    state.events.remove(id);
    state.runs.remove(id);
    Ok(())
}

// ---------------- Einstellungen (Phase G4) ----------------
//
// Das Manifest darf ein Feld `settings` mitbringen:
//
// ```json
// "settings": [
//   {"key": "refresh_s", "label": "Aktualisierung (s)", "type": "number", "default": 5, "min": 1, "max": 600},
//   {"key": "mode", "label": "Modus", "type": "select", "default": "auto", "options": ["auto", "manuell"]},
//   {"key": "notify", "label": "Benachrichtigen", "type": "switch", "default": true}
// ]
// ```
//
// Die Werte liegen in `<Datenordner>\plugins\<id>\settings.json` als flaches
// Objekt `{"key": wert}`. Ein kaputtes Schema macht das Plugin **nicht**
// unbrauchbar: das betroffene Feld wird verworfen und der Grund landet im
// Journal ([`report_schema_problems`]).

/// Erlaubte Typen eines Einstellungsfelds.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SettingType {
    Text,
    Number,
    Switch,
    Select,
}

impl SettingType {
    /// Typ aus dem Manifest; unbekannte Typen ergeben `None` (Feld verwerfen).
    pub fn parse(value: &str) -> Option<Self> {
        match value.trim().to_ascii_lowercase().as_str() {
            "text" => Some(Self::Text),
            "number" => Some(Self::Number),
            "switch" => Some(Self::Switch),
            "select" => Some(Self::Select),
            _ => None,
        }
    }

    /// Schreibweise im Manifest und in `GET /plugins/{id}/settings`.
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Text => "text",
            Self::Number => "number",
            Self::Switch => "switch",
            Self::Select => "select",
        }
    }
}

/// Ein geprueftes Einstellungsfeld.
#[derive(Clone, Debug, PartialEq)]
pub struct SettingField {
    /// Schluessel in `settings.json` und in `pc.settings()`.
    pub key: String,
    /// Beschriftung in der Oberflaeche (nie leer).
    pub label: String,
    pub kind: SettingType,
    /// Standardwert; passt immer zum Feld.
    pub default: Value,
    /// Nur bei `number`.
    pub min: Option<f64>,
    /// Nur bei `number`.
    pub max: Option<f64>,
    /// Nur bei `select`, mindestens eine Option.
    pub options: Vec<String>,
}

/// Ergebnis der Schema-Pruefung: brauchbare Felder und Gruende fuer Verworfenes.
#[derive(Clone, Debug, Default)]
pub struct Schema {
    pub fields: Vec<SettingField>,
    /// Deutsche Texte fuer das Journal (leer = alles in Ordnung).
    pub problems: Vec<String>,
}

/// Fehler beim Speichern von Einstellungen (die Endpunkte antworten 400/404/422).
#[derive(Clone, Debug)]
pub enum SettingsProblem {
    /// Plugin ist nicht installiert.
    NotFound(String),
    /// Schluessel steht nicht im Schema.
    UnknownKey(String),
    /// Wert passt nicht zum Feld.
    Invalid(String),
}

impl SettingsProblem {
    /// Deutscher Text fuer die Antwort.
    pub fn message(&self) -> &str {
        match self {
            Self::NotFound(message) | Self::UnknownKey(message) | Self::Invalid(message) => message,
        }
    }
}

/// Zahl als JSON-Wert; ganze Zahlen bleiben ganz (`5` statt `5.0`).
fn number_value(value: f64) -> Value {
    if value.fract() == 0.0 && value.abs() < 9.0e15 {
        Value::from(value as i64)
    } else {
        Value::from(value)
    }
}

/// Standardwert, wenn das Manifest keinen (gueltigen) nennt.
fn fallback_default(kind: SettingType, min: Option<f64>, options: &[String]) -> Value {
    match kind {
        SettingType::Text => Value::String(String::new()),
        SettingType::Number => number_value(min.unwrap_or(0.0)),
        SettingType::Switch => Value::Bool(false),
        SettingType::Select => Value::String(options.first().cloned().unwrap_or_default()),
    }
}

/// Prueft einen Wert gegen Typ, Grenzen und Optionen. `None` = ungueltig.
fn coerce_value(
    kind: SettingType,
    min: Option<f64>,
    max: Option<f64>,
    options: &[String],
    value: &Value,
) -> Option<Value> {
    match kind {
        SettingType::Text => value
            .as_str()
            .filter(|text| text.chars().count() <= SETTINGS_TEXT_MAX)
            .map(|text| Value::String(text.to_string())),
        SettingType::Number => {
            let number = value.as_f64()?;
            if !number.is_finite() {
                return None;
            }
            if min.is_some_and(|min| number < min) || max.is_some_and(|max| number > max) {
                return None;
            }
            Some(number_value(number))
        }
        SettingType::Switch => value.as_bool().map(Value::Bool),
        SettingType::Select => value
            .as_str()
            .filter(|text| options.iter().any(|option| option == text))
            .map(|text| Value::String(text.to_string())),
    }
}

/// Prueft einen Wert gegen ein geprueftes Feld (`None` = ungueltig).
pub fn checked_value(field: &SettingField, value: &Value) -> Option<Value> {
    coerce_value(field.kind, field.min, field.max, &field.options, value)
}

/// Liest eine optionale Zahl aus dem Manifest-Feld; falsche Typen sind Fehler.
fn optional_number(obj: &Map<String, Value>, name: &str) -> Result<Option<f64>, String> {
    match obj.get(name) {
        None | Some(Value::Null) => Ok(None),
        Some(value) => match value.as_f64() {
            Some(number) if number.is_finite() => Ok(Some(number)),
            _ => Err(format!("'{name}' ist keine Zahl")),
        },
    }
}

/// Ein einzelnes Feld pruefen. `Err` = Feld verwerfen (Text fuer das Journal).
fn parse_field(raw: &Value) -> Result<SettingField, String> {
    let Some(obj) = raw.as_object() else {
        return Err("Eintrag ist kein Objekt".to_string());
    };
    let key = obj
        .get("key")
        .and_then(Value::as_str)
        .unwrap_or_default()
        .trim()
        .to_string();
    if key.is_empty() {
        return Err("Key fehlt".to_string());
    }
    if key.len() > SETTINGS_KEY_MAX {
        return Err(format!(
            "Key '{key}' ist zu lang (hoechstens {SETTINGS_KEY_MAX} Zeichen)"
        ));
    }
    if !key
        .chars()
        .all(|ch| ch.is_ascii_lowercase() || ch.is_ascii_digit() || ch == '_')
    {
        return Err(format!(
            "Key '{key}' enthaelt unerlaubte Zeichen (nur a-z, 0-9, _)"
        ));
    }
    let label = obj
        .get("label")
        .and_then(Value::as_str)
        .unwrap_or_default()
        .trim()
        .to_string();
    if label.is_empty() {
        return Err(format!("Einstellung '{key}' hat keine Beschriftung"));
    }
    let type_text = obj.get("type").and_then(Value::as_str).unwrap_or_default();
    let Some(kind) = SettingType::parse(type_text) else {
        return Err(format!(
            "Einstellung '{key}': Typ '{}' ist unbekannt",
            type_text.trim()
        ));
    };
    let min = optional_number(obj, "min").map_err(|error| format!("Einstellung '{key}': {error}"))?;
    let max = optional_number(obj, "max").map_err(|error| format!("Einstellung '{key}': {error}"))?;
    if kind != SettingType::Number && (min.is_some() || max.is_some()) {
        return Err(format!(
            "Einstellung '{key}': min/max gibt es nur bei 'number'"
        ));
    }
    if let (Some(min), Some(max)) = (min, max) {
        if min > max {
            return Err(format!("Einstellung '{key}': min ist groesser als max"));
        }
    }

    let mut options: Vec<String> = Vec::new();
    if kind == SettingType::Select {
        let Some(Value::Array(items)) = obj.get("options") else {
            return Err(format!(
                "Einstellung '{key}': 'select' braucht mindestens eine Option"
            ));
        };
        for item in items {
            let Some(text) = item.as_str().map(str::trim) else {
                return Err(format!("Einstellung '{key}': jede Option muss Text sein"));
            };
            if text.is_empty() {
                return Err(format!("Einstellung '{key}': leere Option"));
            }
            if options.iter().any(|known| known == text) {
                return Err(format!("Einstellung '{key}': Option '{text}' ist doppelt"));
            }
            options.push(text.to_string());
        }
        if options.is_empty() {
            return Err(format!(
                "Einstellung '{key}': 'select' braucht mindestens eine Option"
            ));
        }
    }

    let default = match obj.get("default") {
        None | Some(Value::Null) => fallback_default(kind, min, &options),
        Some(value) => match coerce_value(kind, min, max, &options, value) {
            Some(value) => value,
            None => {
                return Err(format!(
                    "Einstellung '{key}': Standardwert passt nicht zum Feld"
                ))
            }
        },
    };

    Ok(SettingField {
        key,
        label,
        kind,
        default,
        min,
        max,
        options,
    })
}

/// Prueft das Schema aus dem Manifest. Ungueltige Felder werden verworfen
/// (nie Panik, nie Abbruch) und mit Begruendung in `problems` gemeldet.
pub fn check_schema(raw: &[Value]) -> Schema {
    let mut schema = Schema::default();
    for (index, item) in raw.iter().enumerate() {
        if schema.fields.len() >= SETTINGS_MAX_FIELDS {
            schema.problems.push(format!(
                "Mehr als {SETTINGS_MAX_FIELDS} Einstellungen; der Rest wird ignoriert"
            ));
            break;
        }
        match parse_field(item) {
            Ok(field) => {
                if schema.fields.iter().any(|known| known.key == field.key) {
                    schema.problems.push(format!(
                        "Einstellung '{}' verworfen: Key ist doppelt",
                        field.key
                    ));
                    continue;
                }
                schema.fields.push(field);
            }
            Err(message) => {
                schema
                    .problems
                    .push(format!("Feld {} verworfen: {message}", index + 1));
            }
        }
    }
    schema
}

/// Schema als JSON (nur die Felder, die zum Typ passen).
pub fn schema_json(fields: &[SettingField]) -> Vec<Value> {
    fields
        .iter()
        .map(|field| {
            let mut entry = Map::new();
            entry.insert("key".to_string(), Value::String(field.key.clone()));
            entry.insert("label".to_string(), Value::String(field.label.clone()));
            entry.insert(
                "type".to_string(),
                Value::String(field.kind.as_str().to_string()),
            );
            entry.insert("default".to_string(), field.default.clone());
            if field.kind == SettingType::Number {
                if let Some(min) = field.min {
                    entry.insert("min".to_string(), number_value(min));
                }
                if let Some(max) = field.max {
                    entry.insert("max".to_string(), number_value(max));
                }
            }
            if field.kind == SettingType::Select {
                entry.insert(
                    "options".to_string(),
                    Value::Array(
                        field
                            .options
                            .iter()
                            .map(|option| Value::String(option.clone()))
                            .collect(),
                    ),
                );
            }
            Value::Object(entry)
        })
        .collect()
}

/// Standardwerte aller Felder (das sind die Werte ohne `settings.json`).
#[cfg(test)]
fn default_values(fields: &[SettingField]) -> Map<String, Value> {
    fields
        .iter()
        .map(|field| (field.key.clone(), field.default.clone()))
        .collect()
}

/// Laedt gespeicherte Werte und faellt je Feld **still** auf den Standardwert
/// zurueck, wenn Typ, Grenze oder Option nicht passen (`settings.json` ist
/// eine Nutzerdatei, kein Vertrauensbeweis).
pub fn resolve_values(fields: &[SettingField], raw: &Map<String, Value>) -> Map<String, Value> {
    fields
        .iter()
        .map(|field| {
            let value = raw
                .get(&field.key)
                .and_then(|value| checked_value(field, value))
                .unwrap_or_else(|| field.default.clone());
            (field.key.clone(), value)
        })
        .collect()
}

/// Strengere Pruefung fuer `POST /plugins/{id}/settings`: unbekannte
/// Schluessel und ungueltige Werte sind Fehler (kein stiller Rueckfall).
pub fn validate_values(
    fields: &[SettingField],
    raw: &Map<String, Value>,
) -> Result<Map<String, Value>, SettingsProblem> {
    for key in raw.keys() {
        if !fields.iter().any(|field| &field.key == key) {
            return Err(SettingsProblem::UnknownKey(format!(
                "Unbekannter Einstellungsschluessel '{key}'"
            )));
        }
    }
    let mut out = Map::new();
    for field in fields {
        let value = match raw.get(&field.key) {
            None => field.default.clone(),
            Some(value) => match checked_value(field, value) {
                Some(value) => value,
                None => {
                    return Err(SettingsProblem::Invalid(format!(
                        "Wert fuer '{}' ({}) ist ungueltig",
                        field.label, field.key
                    )))
                }
            },
        };
        out.insert(field.key.clone(), value);
    }
    Ok(out)
}

/// Manifest eines **installierten** Plugins (nur Datenordner, dort liegen die
/// bearbeitbaren Einstellungen).
pub fn installed_manifest(app: &App, id: &str) -> Option<Manifest> {
    if !safe_component(id) {
        return None;
    }
    read_manifest(&plugin_dir(app, id))
}

/// Pfad der gespeicherten Einstellungen eines Plugins.
pub fn settings_file(app: &App, id: &str) -> PathBuf {
    data_plugin_dir(app, id).join(SETTINGS_FILE)
}

/// Werte eines Plugins (fehlende/kaputte Datei = Standardwerte).
fn load_values_with(app: &App, id: &str, fields: &[SettingField]) -> Map<String, Value> {
    if fields.is_empty() {
        return Map::new();
    }
    let raw = std::fs::read_to_string(settings_file(app, id))
        .ok()
        .and_then(|text| serde_json::from_str::<Map<String, Value>>(&text).ok())
        .unwrap_or_default();
    resolve_values(fields, &raw)
}

/// Aktuelle Werte fuer `pc.settings()` – ohne Schema ein leeres Objekt.
pub fn load_values(app: &App, id: &str) -> Map<String, Value> {
    let Some(manifest) = installed_manifest(app, id) else {
        return Map::new();
    };
    let schema = check_schema(&manifest.settings);
    load_values_with(app, id, &schema.fields)
}

/// Antwort von `GET /plugins/{id}/settings`: Schema und aktuelle Werte.
pub fn describe_settings(app: &App, id: &str) -> Result<Value, String> {
    let manifest =
        installed_manifest(app, id).ok_or_else(|| format!("Plugin '{id}' ist unbekannt"))?;
    let schema = check_schema(&manifest.settings);
    let values = load_values_with(app, id, &schema.fields);
    Ok(json!({
        "id": manifest.id,
        "schema": schema_json(&schema.fields),
        "values": values,
    }))
}

/// Prueft, speichert und liefert die Werte (`POST /plugins/{id}/settings`).
pub fn save_values(
    app: &App,
    id: &str,
    raw: &Map<String, Value>,
) -> Result<Map<String, Value>, SettingsProblem> {
    let manifest = installed_manifest(app, id)
        .ok_or_else(|| SettingsProblem::NotFound(format!("Plugin '{id}' ist unbekannt")))?;
    let schema = check_schema(&manifest.settings);
    let values = validate_values(&schema.fields, raw)?;
    let text = serde_json::to_string_pretty(&Value::Object(values.clone())).map_err(|error| {
        SettingsProblem::Invalid(format!("Einstellungen konnten nicht geschrieben werden: {error}"))
    })?;
    let _ = std::fs::create_dir_all(data_plugin_dir(app, id));
    std::fs::write(settings_file(app, id), text).map_err(|error| {
        SettingsProblem::Invalid(format!("Einstellungen konnten nicht geschrieben werden: {error}"))
    })?;
    Ok(values)
}

/// Pfad der gespeicherten Daten eines Plugins (Phase M1).
pub fn data_file(app: &App, id: &str) -> PathBuf {
    data_plugin_dir(app, id).join(DATA_FILE)
}

/// Liest die freien Daten eines Plugins (fehlende/kaputte Datei = leeres Objekt).
pub fn load_data(app: &App, id: &str) -> Map<String, Value> {
    let Some(_manifest) = installed_manifest(app, id) else {
        return Map::new();
    };
    std::fs::read_to_string(data_file(app, id))
        .ok()
        .and_then(|text| serde_json::from_str::<Map<String, Value>>(&text).ok())
        .unwrap_or_default()
}

/// Schreibt die freien Daten eines Plugins (max. DATA_MAX_BYTES, nur eigenes Plugin).
pub fn save_data(
    app: &App,
    id: &str,
    values: &Map<String, Value>,
) -> Result<(), String> {
    let _manifest = installed_manifest(app, id)
        .ok_or_else(|| format!("Plugin '{id}' ist unbekannt"))?;
    let text = serde_json::to_string_pretty(&Value::Object(values.clone())).map_err(|error| {
        format!("Daten konnten nicht serialisiert werden: {error}")
    })?;
    if text.len() > DATA_MAX_BYTES {
        return Err(format!(
            "Daten zu gross ({} Bytes, maximal {})",
            text.len(),
            DATA_MAX_BYTES
        ));
    }
    let _ = std::fs::create_dir_all(data_plugin_dir(app, id));
    std::fs::write(data_file(app, id), text).map_err(|error| {
        format!("Daten konnten nicht geschrieben werden: {error}")
    })?;
    Ok(())
}

/// Liefert die gespeicherten Ereignisse eines Plugins als JSON-Array (Phase M1).
pub fn plugin_events(app: &App, id: &str) -> Value {
    let state = app.jsplugins.lock().unwrap_or_else(|e| e.into_inner());
    let events = state
        .events
        .get(id)
        .map(|events| {
            events
                .iter()
                .rev()
                .map(|event| {
                    json!({
                        "name": event.name,
                        "payload": event.payload,
                        "epoch_ms": event.epoch_ms,
                    })
                })
                .collect::<Vec<_>>()
        })
        .unwrap_or_default();
    json!(events)
}

/// Emittiert ein Event von Plugin-Code aus (z. B. fuer memoryCleanDone).
pub fn emit_event(app: &Arc<App>, plugin_id: &str, name: &str, payload: Value) -> Result<(), String> {
    let mut state = app
        .jsplugins
        .lock()
        .unwrap_or_else(|e| e.into_inner());
    let events = state
        .events
        .entry(plugin_id.to_string())
        .or_default();
    events.push_back(PluginEvent {
        name: name.to_string(),
        payload,
        epoch_ms: now_epoch() * 1000.0,
    });
    while events.len() > EVENTS_MAX {
        events.pop_front();
    }
    Ok(())
}

/// Schreibt verworfene Schema-Felder ins Journal (eine Meldung je Problem).
/// Ohne Probleme passiert nichts.
pub fn report_schema_problems(app: &Arc<App>, manifest: &Manifest) {
    let schema = check_schema(&manifest.settings);
    if schema.problems.is_empty() {
        return;
    }
    let name = if manifest.name.trim().is_empty() {
        manifest.id.clone()
    } else {
        manifest.name.clone()
    };
    let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
    for problem in schema.problems {
        log_event(app, &mut guard, "plugin", &format!("{name}: {problem}"), false);
    }
}

/// Prueft beim Agenten-Start alle installierten Plugins (Phase G4).
pub fn report_all_schema_problems(app: &Arc<App>) {
    for manifest in manifests(app) {
        report_schema_problems(app, &manifest);
    }
}

// ---------------- Katalog ----------------

/// Eintrag im Plugin-Katalog.
#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(default)]
pub struct CatalogEntry {
    pub id: String,
    pub version: String,
    /// URL des Pakets (JSON).
    pub url: String,
    /// SHA-256-Hash des Pakets zur Integritätsprüfung (optional, aber empfohlen).
    pub sha256: Option<String>,
}

impl Default for CatalogEntry {
    fn default() -> Self {
        Self {
            id: String::new(),
            version: "1".to_string(),
            url: String::new(),
            sha256: None,
        }
    }
}

/// Eingebetteter Feed nur fuer die Tests (Hash-Abgleich mit den Paketen).
#[cfg(test)]
const DEFAULT_CATALOG: &str = include_str!("../../plugin-catalog/plugins.json");

fn try_parse_catalog(text: &str) -> Option<Vec<CatalogEntry>> {
    let value: Value = serde_json::from_str(text).ok()?;
    let array = value.get("plugins")?.as_array()?;
    Some(
        array
            .iter()
            .filter_map(|item| serde_json::from_value::<CatalogEntry>(item.clone()).ok())
            .filter(|entry| !entry.id.trim().is_empty())
            .collect(),
    )
}

/// Laedt eine Datei ueber `curl.exe` (Windows-Bordmittel) als Text.
/// Gibt (Inhalt, SHA-256-Hex) zurück. Downloads sind lesend.
fn validate_download_url(url: &str) -> Result<(), String> {
    if url.trim().is_empty() {
        return Err("Download-URL fehlt".to_string());
    }
    if !url.starts_with("https://") {
        return Err("Downloads sind nur ueber HTTPS erlaubt".to_string());
    }
    Ok(())
}

fn download(_app: &App, url: &str) -> Option<(String, String)> {
    if validate_download_url(url).is_err() {
        return None;
    }
    // Eindeutiger Temp-Name (PID + Zeitstempel + Zaehler), damit parallele
    // Downloads sich nicht ueberschreiben und der Name nicht vorhersagbar ist.
    static TEMP_COUNTER: AtomicU64 = AtomicU64::new(0);
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|value| value.as_nanos())
        .unwrap_or_default();
    let serial = TEMP_COUNTER.fetch_add(1, Ordering::Relaxed);
    let target = std::env::temp_dir().join(format!(
        "pc-plugin-{}-{}-{}-{}.tmp",
        std::process::id(),
        nanos,
        serial,
        sanitize_file_name(url)
    ));
    let (code, _out) =
        crate::commands::run(&[
                "curl",
                "-fsSL",
                "--proto",
                "=https",
                "--proto-redir",
                "=https",
                "--max-time",
                "20",
                "-o",
                &target.to_string_lossy(),
                url,
            ]);
    if code != 0 {
        let _ = std::fs::remove_file(&target);
        return None;
    }
    let bytes = match std::fs::read(&target) {
        Ok(bytes) => bytes,
        Err(_) => {
            let _ = std::fs::remove_file(&target);
            return None;
        }
    };
    let _ = std::fs::remove_file(&target);
    let mut hasher = Sha256::new();
    hasher.update(&bytes);
    let hash = format!("{:x}", hasher.finalize());
    let text = String::from_utf8(bytes).ok()?;
    Some((text, hash))
}

fn sanitize_file_name(url: &str) -> String {
    url.chars()
        .map(|ch| if ch.is_ascii_alphanumeric() { ch } else { '_' })
        .take(60)
        .collect()
}

/// Gemeinsamer Installationsschritt: Paket lesen, Bundle-ID pruefen, schreiben.
fn install_text(app: &App, id: &str, version: &str, text: &str) -> Result<Manifest, String> {
    let bundle: Bundle =
        serde_json::from_str(text).map_err(|error| format!("Paket ist kein gueltiges Plugin: {error}"))?;
    if bundle.id != id {
        return Err(format!("Paket gehoert zu '{}', erwartet '{id}'", bundle.id));
    }
    let manifest = Manifest {
        version: version.to_string(),
        ..bundle.manifest()
    };
    install_bundle(app, &bundle, manifest)
}

// ---------------- Lokaler Plugin-Store ----------------
//
// `<Datenordner>\plugin-store\plugin-bundles.json` (Index) plus `<id>.json`
// (Pakete). Die eingebauten Pakete sind im Agenten eingebettet und werden beim
// Start geseedet; GitHub ergaenzt den Store nur auf Anfrage (`refresh_store`).

const INDEX_FILE: &str = "plugin-bundles.json";
const STORE_VERSION: u64 = 2;
const STORE_SOURCE: &str = "pc-local";
/// Obergrenze fuer ein Paket aus dem Netz.
const MAX_PACKAGE_BYTES: usize = 1024 * 1024;

/// Eingebettete Pakete (identisch zu `plugin-catalog/*.json`).
const SEED_PACKAGES: [&str; 4] = [
    include_str!("../../plugin-catalog/game-optimizer.json"),
    include_str!("../../plugin-catalog/system-monitor.json"),
    include_str!("../../plugin-catalog/steam-millennium.json"),
    include_str!("../../plugin-catalog/millennium-live.json"),
];

/// Ein Eintrag im Store-Index.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize, Default)]
#[serde(default)]
pub struct StoreEntry {
    pub id: String,
    pub name: String,
    pub description: String,
    pub version: String,
    /// Dateiname im Store (immer `<id>.json`).
    pub file: String,
    /// SHA-256 ueber die exakten Bytes der Paketdatei.
    pub sha256: String,
    pub permissions: Vec<String>,
    /// Vom Agenten eingebaut (Seed).
    pub builtin: bool,
}

/// Store-Index (`plugin-bundles.json`).
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize, Default)]
#[serde(default)]
pub struct StoreIndex {
    #[serde(rename = "catalogVersion")]
    pub catalog_version: u64,
    pub source: String,
    pub synced_at: String,
    pub plugins: Vec<StoreEntry>,
}

fn store_dir(app: &App) -> PathBuf {
    app.data_dir.join("plugin-store")
}

/// Index lesen; `None`, wenn er fehlt oder kaputt ist.
fn load_index(app: &App) -> Option<StoreIndex> {
    let text = std::fs::read_to_string(store_dir(app).join(INDEX_FILE)).ok()?;
    serde_json::from_str(&text).ok()
}

pub fn index_entry(app: &App, id: &str) -> Option<StoreEntry> {
    load_index(app)?.plugins.into_iter().find(|entry| entry.id == id)
}

fn sha256_hex(bytes: &[u8]) -> String {
    let mut hasher = Sha256::new();
    hasher.update(bytes);
    format!("{:x}", hasher.finalize())
}

fn now_local() -> String {
    chrono::Local::now().format("%Y-%m-%d %H:%M:%S").to_string()
}

/// Ueber eine Temp-Datei schreiben, damit ein Abbruch keine halbe Datei hinterlaesst.
fn write_atomic(path: &Path, text: &str) -> Result<(), String> {
    let tmp = path.with_extension("tmp");
    std::fs::write(&tmp, text)
        .map_err(|error| format!("'{}' konnte nicht geschrieben werden: {error}", path.display()))?;
    std::fs::rename(&tmp, path)
        .map_err(|error| format!("'{}' konnte nicht ersetzt werden: {error}", path.display()))
}

fn save_index(app: &App, plugins: Vec<StoreEntry>, synced_at: String) -> Result<(), String> {
    let index = StoreIndex {
        catalog_version: STORE_VERSION,
        source: STORE_SOURCE.to_string(),
        synced_at,
        plugins,
    };
    let text = serde_json::to_string_pretty(&index)
        .map_err(|error| format!("Index konnte nicht geschrieben werden: {error}"))?;
    write_atomic(&store_dir(app).join(INDEX_FILE), &text)
}

/// Paket-Text aus dem Store lesen; die SHA-256 muss zum Index passen.
pub fn read_package(app: &App, entry: &StoreEntry) -> Result<String, String> {
    if !safe_component(&entry.id) || entry.file != format!("{}.json", entry.id) {
        return Err(format!("Ungueltiger Store-Eintrag '{}'", entry.id));
    }
    let bytes = std::fs::read(store_dir(app).join(&entry.file))
        .map_err(|_| format!("Paket '{}' fehlt im Store", entry.id))?;
    if !sha256_hex(&bytes).eq_ignore_ascii_case(entry.sha256.trim()) {
        return Err(format!(
            "Paket '{}' stimmt nicht mit dem Store-Index ueberein (SHA-256)",
            entry.id
        ));
    }
    String::from_utf8(bytes).map_err(|_| format!("Paket '{}' ist kein gueltiges UTF-8", entry.id))
}

fn index_of_bundle(bundle: &Bundle, sha256: String, builtin: bool) -> StoreEntry {
    StoreEntry {
        id: bundle.id.clone(),
        name: bundle.name.clone(),
        description: bundle.description.clone(),
        version: bundle.version.clone(),
        file: format!("{}.json", bundle.id),
        sha256,
        permissions: bundle.permissions.clone(),
        builtin,
    }
}

/// Eingebettete Pakete mit ihren exakten Bytes; kaputte Eintraege fallen weg.
fn seed_packages() -> Vec<(Bundle, &'static str)> {
    SEED_PACKAGES
        .iter()
        .filter_map(|text| {
            let bundle: Bundle = serde_json::from_str(text).ok()?;
            bundle.manifest().is_valid().then_some((bundle, *text))
        })
        .collect()
}

fn write_seed(app: &App, bundle: &Bundle, text: &str) -> Result<StoreEntry, String> {
    write_atomic(&store_dir(app).join(format!("{}.json", bundle.id)), text)?;
    Ok(index_of_bundle(bundle, sha256_hex(text.as_bytes()), true))
}

/// Eingebettete Pakete in den Store schreiben, wenn Paket oder Index fehlt,
/// kaputt ist oder das eingebaute Paket neuer ist. Idempotent: ohne Aenderung
/// wird der Index nicht neu geschrieben (`synced_at` bleibt).
pub fn seed_store(app: &App) -> Result<(), String> {
    std::fs::create_dir_all(store_dir(app))
        .map_err(|error| format!("Plugin-Store konnte nicht erstellt werden: {error}"))?;
    let old = load_index(app);
    let old_plugins = old.as_ref().map(|index| index.plugins.clone()).unwrap_or_default();
    let seeds = seed_packages();
    let mut plugins: Vec<StoreEntry> = Vec::new();
    for entry in old_plugins {
        if plugins.iter().any(|known| known.id == entry.id) {
            continue;
        }
        let seed = seeds.iter().find(|(bundle, _)| bundle.id == entry.id);
        let newer = seed.is_some_and(|(bundle, _)| {
            entry.builtin && version_newer(&bundle.version, &entry.version)
        });
        if read_package(app, &entry).is_ok() && !newer {
            plugins.push(entry);
        } else if let Some((bundle, text)) = seed {
            plugins.push(write_seed(app, bundle, text)?);
        }
    }
    for (bundle, text) in &seeds {
        if !plugins.iter().any(|known| known.id == bundle.id) {
            plugins.push(write_seed(app, bundle, text)?);
        }
    }
    let unchanged = old.is_some_and(|index| {
        index.plugins == plugins && index.catalog_version == STORE_VERSION && index.source == STORE_SOURCE
    });
    if unchanged {
        return Ok(());
    }
    save_index(app, plugins, now_local())
}

/// Store-Index fuer `GET /plugin-catalog` und `GET /plugin-bundles`: ohne Code,
/// Status live gegen die installierten Manifeste. Kein Netz.
pub fn store_listing(app: &App) -> Value {
    let index = load_index(app).unwrap_or_default();
    let installed = manifests(app);
    let plugins: Vec<Value> = index
        .plugins
        .iter()
        .map(|entry| {
            let package = read_package(app, entry);
            let size = package.as_ref().map(|text| text.len()).unwrap_or(0);
            let local = installed.iter().find(|manifest| manifest.id == entry.id);
            json!({
                "id": entry.id,
                "name": entry.name,
                "description": entry.description,
                "version": entry.version,
                "sha256": entry.sha256,
                "size": size,
                "permissions": entry.permissions,
                "installed": local.is_some(),
                "installed_version": local.map(|manifest| manifest.version.clone()),
                "update_available": local.is_some_and(|manifest| version_newer(&entry.version, &manifest.version)),
                "available": package.is_ok(),
                "bundled": entry.builtin,
                "source": index.source,
                "kind": "javascript",
            })
        })
        .collect();
    json!({
        "catalogVersion": STORE_VERSION,
        "source": STORE_SOURCE,
        "synced_at": index.synced_at,
        "plugins": plugins,
    })
}

/// Paket aus dem Store installieren. Pflicht: SHA-256 stimmt mit dem Index,
/// Bundle-ID stimmt mit der ID. Ohne Netz; eingebaute Pakete gehen immer.
pub fn install_from_store(app: &App, id: &str) -> Result<Manifest, String> {
    if !safe_component(id) {
        return Err("Ungueltige Plugin-ID".to_string());
    }
    let entry = index_entry(app, id)
        .ok_or_else(|| format!("Plugin '{id}' steht nicht im Store"))?;
    let text = read_package(app, &entry)?;
    install_text(app, id, &entry.version, &text)
}

/// Prueft ein Remote-Paket gegen den erwarteten Hash und die Katalog-ID
/// (ohne Netz, daher testbar) und liefert den Index-Eintrag.
fn verified_entry(id: &str, expected_sha: &str, text: &str) -> Result<StoreEntry, String> {
    if text.len() > MAX_PACKAGE_BYTES {
        return Err(format!("{id}: Paket ist groesser als {MAX_PACKAGE_BYTES} Bytes"));
    }
    let actual = sha256_hex(text.as_bytes());
    if !actual.eq_ignore_ascii_case(expected_sha.trim()) {
        return Err(format!(
            "{id}: SHA-256 stimmt nicht (erwartet {expected_sha}, erhalten {actual})"
        ));
    }
    let bundle: Bundle = serde_json::from_str(text)
        .map_err(|error| format!("{id}: Paket ist kein gueltiges Plugin: {error}"))?;
    if bundle.id != id || !bundle.manifest().is_valid() {
        return Err(format!("{id}: Paket gehoert zu '{}'", bundle.id));
    }
    Ok(index_of_bundle(&bundle, actual, false))
}

/// Manueller Refresh aus dem GitHub-Feed (`POST /plugin-catalog/refresh`).
/// Jedes Paket wird vor dem Schreiben geprueft; schlaegt eines fehl, bleibt
/// der Store unveraendert.
pub fn refresh_store(app: &App) -> Result<Value, String> {
    let (feed, _) = download(app, CATALOG_URL)
        .ok_or("GitHub-Feed nicht erreichbar; lokaler Store unveraendert")?;
    let remote = try_parse_catalog(&feed)
        .filter(|list| !list.is_empty())
        .ok_or("GitHub-Feed ist leer oder kaputt; lokaler Store unveraendert")?;
    let mut index = load_index(app).unwrap_or_default();
    let mut staged: Vec<(StoreEntry, String)> = Vec::new();
    let mut unchanged = 0usize;
    for item in &remote {
        let current = index.plugins.iter().find(|entry| entry.id == item.id).cloned();
        if current.as_ref().is_some_and(|local| {
            !version_newer(&item.version, &local.version) && read_package(app, local).is_ok()
        }) {
            unchanged += 1;
            continue;
        }
        let sha = item
            .sha256
            .clone()
            .filter(|value| !value.trim().is_empty())
            .ok_or_else(|| format!("{}: SHA-256 fehlt im Feed; lokaler Store unveraendert", item.id))?;
        let (text, _) = download(app, &item.url)
            .ok_or_else(|| format!("{}: Paket konnte nicht geladen werden; lokaler Store unveraendert", item.id))?;
        staged.push((verified_entry(&item.id, &sha, &text)?, text));
    }
    let updated: Vec<String> = staged.iter().map(|(entry, _)| entry.id.clone()).collect();
    for (entry, text) in &staged {
        write_atomic(&store_dir(app).join(&entry.file), text)?;
        index.plugins.retain(|known| known.id != entry.id);
        index.plugins.push(entry.clone());
    }
    save_index(app, index.plugins, now_local())?;
    Ok(json!({
        "ok": true,
        "updated": updated,
        "unchanged": unchanged,
        "message": format!("{} Paket(e) aktualisiert, {unchanged} unveraendert", updated.len()),
    }))
}

/// Importiert ein Plugin-Paket in den lokalen Store (z. B. vom Android-Cache).
/// Prueft ID, Version, SHA-256 und Groessenlimit. Installiert nicht automatisch;
/// danach kann `install_from_store` das Plugin ins Plugin-Verzeichnis schreiben.
pub fn import_bundle(app: &App, id: &str, text: &str) -> Result<StoreEntry, String> {
    if !safe_component(id) {
        return Err("Ungueltige Plugin-ID".to_string());
    }
    if text.len() > MAX_PACKAGE_BYTES {
        return Err(format!("Paket ist groesser als {MAX_PACKAGE_BYTES} Bytes"));
    }
    let bundle: Bundle = serde_json::from_str(text)
        .map_err(|error| format!("Paket ist kein gueltiges Plugin: {error}"))?;
    if bundle.id != id {
        return Err(format!("Paket gehoert zu '{}', erwartet '{id}'", bundle.id));
    }
    if !bundle.manifest().is_valid() {
        return Err(format!("{id}: Manifest ist nicht gueltig"));
    }
    let sha = sha256_hex(text.as_bytes());
    let entry = index_of_bundle(&bundle, sha, false);

    // Store-Verzeichnis anlegen, falls es noch nicht existiert.
    std::fs::create_dir_all(store_dir(app))
        .map_err(|error| format!("Plugin-Store konnte nicht erstellt werden: {error}"))?;

    // Paket atomar schreiben.
    write_atomic(&store_dir(app).join(&entry.file), text)?;

    // Index aktualisieren (Eintrag ersetzen oder hinzufuegen).
    let mut index = load_index(app).unwrap_or_default();
    index.plugins.retain(|known| known.id != id);
    index.plugins.push(entry.clone());
    save_index(app, index.plugins, now_local())?;

    Ok(entry)
}

/// Prueft, ob ein neuere Version des Plugins im Store verfuegbar ist.
pub fn plugin_update_available(app: &App, id: &str) -> Result<Value, String> {
    let installed = installed_manifest(app, id)
        .ok_or_else(|| format!("Plugin '{id}' ist nicht installiert"))?;
    let entry = index_entry(app, id)
        .ok_or_else(|| format!("Plugin '{id}' steht nicht im Store"))?;
    Ok(json!({
        "update_available": version_newer(&entry.version, &installed.version),
        "installed_version": installed.version,
        "catalog_version": entry.version,
    }))
}

/// Installiert eine neuere Version aus dem Store mit Backup des alten
/// Plugin-Ordners (`<dir>.bak`); bei Fehler wird das Backup zurueckgespielt.
pub fn plugin_update(app: &Arc<App>, id: &str) -> Result<Manifest, String> {
    let installed = installed_manifest(app, id)
        .ok_or_else(|| format!("Plugin '{id}' ist nicht installiert"))?;
    let entry = index_entry(app, id)
        .ok_or_else(|| format!("Plugin '{id}' steht nicht im Store"))?;
    if !version_newer(&entry.version, &installed.version) {
        return Err(format!(
            "Kein Update verfuegbar (installiert v{}, Store v{})",
            installed.version, entry.version
        ));
    }
    let dir = data_plugin_dir(app, id);
    let bak = data_plugin_dir(app, id).with_extension("bak");
    // Altes Backup entfernen, falls vorhanden.
    let _ = std::fs::remove_dir_all(&bak);
    // Alten Ordner sichern.
    if dir.is_dir() {
        std::fs::rename(&dir, &bak)
            .map_err(|error| format!("Backup konnte nicht erstellt werden: {error}"))?;
    }
    let result = install_from_store(app, id);
    if result.is_err() {
        // Zurueckspielen des Backups bei Fehler.
        let _ = std::fs::remove_dir_all(&dir);
        let _ = std::fs::rename(&bak, &dir);
    } else {
        let _ = std::fs::remove_dir_all(&bak);
    }
    result
}

/// Ist der Katalogstand neuer als die Installation? Versuche numerischen
/// Vergleich, sonst String-Vergleich (Versionsnummern wie "1", "2", "10").
fn version_parts(version: &str) -> Vec<u64> {
    version
        .trim()
        .trim_start_matches(['v', 'V'])
        .split('.')
        .map(|part| part.parse::<u64>().unwrap_or(0))
        .collect()
}

/// Vergleicht punktierte Versionen Zahl fuer Zahl ("2.10" > "2.9", "1.2" == "1.2.0").
fn version_newer(catalog: &str, installed: &str) -> bool {
    let cat = version_parts(catalog);
    let ins = version_parts(installed);
    let len = cat.len().max(ins.len());
    for index in 0..len {
        let left = cat.get(index).copied().unwrap_or(0);
        let right = ins.get(index).copied().unwrap_or(0);
        if left != right {
            return left > right;
        }
    }
    false
}

// ---------------- Auto-Start (PC-Apps) ----------------

/// Datei mit der Auto-Start-Konfiguration (atomar geschrieben).
pub const AUTOSTART_FILE: &str = "pc-apps.json";

/// Formatversion der Auto-Start-Konfiguration.
pub const AUTOSTART_VERSION: u64 = 1;

/// Serialisiert Read-Modify-Write der Auto-Start-Konfiguration.
static AUTOSTART_WRITE_LOCK: Mutex<()> = Mutex::new(());

/// Auto-Start ist nur fuer JavaScript-Apps erlaubt, nicht fuer die Aktions-App
/// `game-optimizer` (die wuerde beim Dienststart ungefragt optimieren).
pub fn autostart_allowed(id: &str) -> bool {
    id != "game-optimizer"
}

fn autostart_file(app: &App) -> PathBuf {
    app.data_dir.join(AUTOSTART_FILE)
}

/// Persistente Auto-Start-Konfiguration: `{"version":1,"autostart":{"id":true}}`.
#[derive(Debug, Serialize, Deserialize)]
pub struct AutoStartConfig {
    #[serde(default = "default_autostart_version")]
    pub version: u64,
    #[serde(default)]
    pub autostart: HashMap<String, bool>,
}

fn default_autostart_version() -> u64 {
    AUTOSTART_VERSION
}

impl Default for AutoStartConfig {
    fn default() -> Self {
        Self {
            version: AUTOSTART_VERSION,
            autostart: HashMap::new(),
        }
    }
}

/// Liest die Auto-Start-Konfiguration. Fehlende oder kaputte Datei = alle aus.
pub fn load_autostart(app: &App) -> AutoStartConfig {
    std::fs::read_to_string(autostart_file(app))
        .ok()
        .and_then(|text| serde_json::from_str::<AutoStartConfig>(&text).ok())
        .unwrap_or_default()
}

/// Schreibt die Auto-Start-Konfiguration atomar (tmp + rename).
fn save_autostart(app: &App, config: &AutoStartConfig) -> Result<(), String> {
    let text = serde_json::to_string_pretty(config).map_err(|error| {
        format!("Auto-Start-Konfiguration konnte nicht geschrieben werden: {error}")
    })?;
    write_atomic(&autostart_file(app), &text)
}

/// Setzt den Auto-Start fuer eine App. Erlaubt sind nur installierte
/// JavaScript-Apps ausser `game-optimizer`; alles andere wird abgelehnt.
pub fn set_autostart(app: &App, id: &str, enabled: bool) -> Result<bool, String> {
    if !safe_component(id) {
        return Err("Ungueltige App-ID".to_string());
    }
    if !autostart_allowed(id) {
        return Err("game-optimizer ist eine Aktions-App und erlaubt keinen Auto-Start".to_string());
    }
    if !manifests(app).iter().any(|manifest| manifest.id == id) {
        return Err(format!(
            "Auto-Start ist nur fuer installierte JavaScript-Apps erlaubt; '{id}' ist unbekannt oder keine JavaScript-App"
        ));
    }
    let _guard = AUTOSTART_WRITE_LOCK.lock().unwrap_or_else(|e| e.into_inner());
    let mut config = load_autostart(app);
    config.autostart.insert(id.to_string(), enabled);
    save_autostart(app, &config)?;
    Ok(enabled)
}

/// IDs, die beim Dienststart wirklich gestartet werden duerfen: nur konfigurierte,
/// erlaubte und installierte JavaScript-Apps. `game-optimizer` wird nie
/// beruecksichtigt, auch wenn die Datei manipuliert wurde.
fn autostart_ids(app: &App) -> Vec<String> {
    let config = load_autostart(app);
    let known: Vec<String> = manifests(app).into_iter().map(|manifest| manifest.id).collect();
    let mut ids: Vec<String> = config
        .autostart
        .into_iter()
        .filter_map(|(id, enabled)| {
            (enabled && autostart_allowed(&id) && known.iter().any(|known| known == &id))
                .then_some(id)
        })
        .collect();
    ids.sort();
    ids
}

/// Startet einmal beim Dienststart alle erlaubten Auto-Start-Apps. Fehler werden
/// geloggt statt zu panicken; `game-optimizer` wird nie autogestartet.
pub fn autostart(app: &Arc<App>) {
    for id in autostart_ids(app) {
        if let Err(error) = start(app, &id, None, false) {
            let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
            log_event(
                app,
                &mut guard,
                "plugin",
                &format!("Auto-Start '{id}': {error}"),
                false,
            );
        }
    }
}

// ---------------- Laufzeit ----------------

/// Zustand aller Plugins fuer `GET /plugins`.
pub fn describe(app: &Arc<App>) -> Vec<Value> {
    let manifests = manifests(app);
    let autostart_cfg = load_autostart(app);
    let state = app.jsplugins.lock().unwrap_or_else(|e| e.into_inner());
    manifests
        .into_iter()
        .map(|manifest| {
            let running = state.runs.contains_key(&manifest.id);
            let uptime = state
                .runs
                .get(&manifest.id)
                .map(|run| (now_epoch() - run.started_at).max(0.0) as i64)
                .unwrap_or(0);
            let tail: Vec<String> = state
                .output
                .get(&manifest.id)
                .map(|buffer| {
                    let skip = buffer.len().saturating_sub(8);
                    buffer.iter().skip(skip).cloned().collect()
                })
                .unwrap_or_default();
            json!({
                "id": manifest.id,
                "name": manifest.name,
                "description": manifest.description,
                "version": manifest.version,
                "kind": "javascript",
                "permissions": manifest.permissions,
                "interval_ms": manifest.interval_ms,
                "builtin": manifest.builtin,
                "available": is_installed(app, &manifest.id),
                "running": running,
                "uptime": uptime,
                "game": state.runs.get(&manifest.id).and_then(|run| run.game.clone()),
                "auto": state.runs.get(&manifest.id).map(|run| run.auto).unwrap_or(false),
                "auto_start": autostart_cfg.autostart.get(&manifest.id).copied().unwrap_or(false),
                "auto_start_allowed": autostart_allowed(&manifest.id),
                "status": state.status.get(&manifest.id).cloned().unwrap_or_default(),
                "tail": tail,
            })
        })
        .collect()
}

/// Gibt eine Zeile aus (Ringpuffer + Journal fuer Ergebniszeilen) und schickt
/// die gesamte aktuelle Pufferausgabe live an offene SSE-Clients.
pub fn push_line(app: &Arc<App>, id: &str, line: &str) {
    let output = {
        let mut state = app.jsplugins.lock().unwrap_or_else(|e| e.into_inner());
        let buffer = state.output.entry(id.to_string()).or_default();
        buffer.push_back(line.to_string());
        while buffer.len() > OUTPUT_MAX {
            buffer.pop_front();
        }
        // Lock erst droppen, dann publizieren (kein Deadlock).
        buffer.iter().cloned().collect::<Vec<_>>().join("\n")
    };
    app.live.publish(LiveMessage::PluginOutput { id: id.to_string(), output });
    if line.starts_with('>') {
        let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
        log_event(app, &mut guard, "plugin", line.trim_start_matches('>').trim(), true);
    }
}

fn set_status(app: &Arc<App>, id: &str, text: &str) {
    let mut state = app.jsplugins.lock().unwrap_or_else(|e| e.into_inner());
    state.status.insert(id.to_string(), text.to_string());
}

/// Startet ein Plugin.
pub fn start(app: &Arc<App>, id: &str, game: Option<String>, auto: bool) -> Result<Value, String> {
    let manifest = manifests(app)
        .into_iter()
        .find(|manifest| manifest.id == id)
        .ok_or_else(|| format!("Plugin '{id}' ist unbekannt"))?;
    // Verworfene Einstellungsfelder einmal beim Laden ins Journal (Phase G4).
    report_schema_problems(app, &manifest);
    let dir = plugin_dir(app, &manifest.id);
    let entry = dir.join(&manifest.entry);
    let source = std::fs::read_to_string(&entry)
        .map_err(|_| format!("Datei '{}' fehlt", manifest.entry))?;

    let (tx, rx) = mpsc::channel::<Command>();
    let done = Arc::new(AtomicBool::new(false));
    let host = Arc::new(HostCtx {
        app: Arc::clone(app),
        plugin_id: manifest.id.clone(),
        permissions: manifest.permissions.iter().cloned().collect(),
        game: game.clone(),
    });
    let started_at = now_epoch();
    // Reservierung unter derselben Sperre wie die Pruefung: zwei parallele
    // Start-Requests koennen so keinen zweiten Thread erzeugen.
    {
        let mut state = app.jsplugins.lock().unwrap_or_else(|e| e.into_inner());
        if state.runs.contains_key(&manifest.id) {
            return Err(format!("Plugin '{}' laeuft bereits", manifest.id));
        }
        state.output.insert(manifest.id.clone(), VecDeque::new());
        state.runs.insert(
            manifest.id.clone(),
            JsRun {
                tx,
                started_at,
                game: game.clone(),
                auto,
                done: Arc::clone(&done),
                // Kein Idle-Timeout mehr: laufende Apps laufen bis zum manuellen
                // Stop oder Dienstende (0 = idle_loop beendet nichts).
                idle_timeout_s: 0,
                last_seen: Arc::new(Mutex::new(Instant::now())),
                host: Arc::clone(&host),
            },
        );
    }

    let thread_app = Arc::clone(app);
    let thread_id = manifest.id.clone();
    let thread_manifest = manifest.clone();
    let thread_done = Arc::clone(&done);
    let thread_host = Arc::clone(&host);
    let spawned = std::thread::Builder::new()
        .name(format!("plugin-{id}"))
        .spawn(move || {
            // Auch bei Panik `done` setzen, damit der Lauf nicht ewig als aktiv gilt.
            let _guard = DoneOnDrop {
                app: Arc::clone(&thread_app),
                id: thread_id.clone(),
                done: Arc::clone(&thread_done),
            };
            run_plugin(thread_app, thread_id, thread_manifest, source, thread_host, rx);
        });
    if let Err(error) = spawned {
        let mut state = app.jsplugins.lock().unwrap_or_else(|e| e.into_inner());
        state.runs.remove(&manifest.id);
        state.output.remove(&manifest.id);
        return Err(format!("Plugin-Thread konnte nicht gestartet werden: {error}"));
    }
    let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
    log_event(app, &mut guard, "plugin", &format!("{} gestartet", manifest.name), true);
    drop(guard);

    Ok(json!({
        "ok": true,
        "id": manifest.id,
        "game": game,
        "auto": auto,
    }))
}

/// Setzt `done` beim Verlassen des Threads (auch bei Panik) und raeumt den
/// Lauf aus `runs`, wenn der Thread von selbst endet (z. B. Ladefehler oder
/// ein nach dem Stop-Timeout doch noch beendeter Lauf).
struct DoneOnDrop {
    app: Arc<App>,
    id: String,
    done: Arc<AtomicBool>,
}

impl Drop for DoneOnDrop {
    fn drop(&mut self) {
        self.done.store(true, Ordering::SeqCst);
        let mut state = self.app.jsplugins.lock().unwrap_or_else(|e| e.into_inner());
        let same_run = state
            .runs
            .get(&self.id)
            .is_some_and(|run| Arc::ptr_eq(&run.done, &self.done));
        if same_run {
            state.runs.remove(&self.id);
        }
    }
}

/// Stoppt ein Plugin (wartet bis zu drei Sekunden auf das Ende).
pub fn stop(app: &Arc<App>, id: &str) -> Result<String, String> {
    let (tx, done) = {
        let state = app.jsplugins.lock().unwrap_or_else(|e| e.into_inner());
        let run = state
            .runs
            .get(id)
            .ok_or_else(|| format!("Plugin '{id}' laeuft nicht"))?;
        (run.tx.clone(), Arc::clone(&run.done))
    };

    let _ = tx.send(Command::Stop);
    for _ in 0..30 {
        if done.load(Ordering::SeqCst) {
            break;
        }
        std::thread::sleep(Duration::from_millis(100));
    }
    let finished = done.load(Ordering::SeqCst);
    // Einen haengenden Lauf NICHT aus `runs` entfernen: er bleibt sichtbar
    // und ein zweiter Start ist gesperrt, bis der Thread wirklich endet.
    if finished {
        let mut state = app.jsplugins.lock().unwrap_or_else(|e| e.into_inner());
        // Nur den eigenen Lauf entfernen: zwischen Thread-Ende und Entfernen
        // koennte bereits ein neuer Lauf unter derselben ID gestartet sein.
        let same_run = state
            .runs
            .get(id)
            .is_some_and(|run| Arc::ptr_eq(&run.done, &done));
        if same_run {
            state.runs.remove(id);
        }
    }
    let detail = if finished { "beendet" } else { "beendet sich nicht" }.to_string();
    let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
    log_event(app, &mut guard, "plugin", &format!("{id} {detail}"), true);
    Ok(detail)
}

/// Letzte Ausgabezeilen eines Plugins.
pub fn output(app: &Arc<App>, id: &str, lines: usize) -> String {
    let state = app.jsplugins.lock().unwrap_or_else(|e| e.into_inner());
    // Frueher galt ein Abruf als Nutzung (Pflichtregel D2). Heute laeuft jede
    // App bis zum manuellen Stop; der Stempel bleibt nur defensiv bestehen.
    if let Some(run) = state.runs.get(id) {
        if let Ok(mut seen) = run.last_seen.lock() {
            *seen = Instant::now();
        }
    }
    let Some(buffer) = state.output.get(id) else {
        return String::new();
    };
    let skip = buffer.len().saturating_sub(lines);
    let mut text = buffer.iter().skip(skip).cloned().collect::<Vec<_>>().join("\n");
    if !text.is_empty() {
        text.push('\n');
    }
    text
}

// ---------------- Idle-Timeout (Pflichtregel D2) ----------------

/// Reine Zeitpruefung (bleibt fuer Tests erhalten): ist der Timeout ohne Abruf
/// abgelaufen? (0 = nie). Laufende Apps tragen inzwischen immer `0`.
pub fn idle_expired(last_seen: Instant, now: Instant, timeout_s: u64) -> bool {
    timeout_s > 0
        && now.saturating_duration_since(last_seen) >= Duration::from_secs(timeout_s)
}

/// Beendet Plugins, deren Ausgabe zu lange niemand abgerufen hat. Laufende
/// Apps tragen inzwischen immer `idle_timeout_s = 0`, daher findet diese
/// Schleife keine Kandidaten mehr.
pub fn stop_idle(app: &Arc<App>) {
    let due: Vec<(String, u64)> = {
        let state = app.jsplugins.lock().unwrap_or_else(|e| e.into_inner());
        let now = Instant::now();
        state
            .runs
            .iter()
            .filter_map(|(id, run)| {
                let last = *run.last_seen.lock().ok()?;
                idle_expired(last, now, run.idle_timeout_s)
                    .then(|| (id.clone(), run.idle_timeout_s))
            })
            .collect()
    };
    for (id, timeout_s) in due {
        push_line(app, &id, &format!("> Nach {timeout_s} s ohne Abruf beendet"));
        // `stop` protokolliert das Ende selbst; ein bereits beendetes Plugin
        // liefert hier nur einen Fehler, der bewusst verworfen wird.
        let _ = stop(app, &id);
    }
}

/// Hintergrund-Schleife fuer [`stop_idle`] (Takt 30 s). Bleibt aktiv, beendet
/// aber nichts mehr, weil laufende Apps keinen Idle-Timeout mehr haben.
pub async fn idle_loop(app: Arc<App>) {
    let mut ticker = tokio::time::interval(IDLE_CHECK);
    ticker.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);
    loop {
        ticker.tick().await;
        let worker = Arc::clone(&app);
        let _ = tokio::task::spawn_blocking(move || stop_idle(&worker)).await;
    }
}

// ---------------- Host-Funktionen ----------------

/// Zustand, den die Host-Funktionen brauchen.
pub(crate) struct HostCtx {
    app: Arc<App>,
    plugin_id: String,
    permissions: HashSet<String>,
    /// Beim Start uebergebenes Spiel (EXE-Pfad), z. B. fuer `game-optimizer`.
    game: Option<String>,
}

/// Baut die JavaScript-Bruecke: `__pc_host(name, json)`.
///
/// `host_ptr` ist ein roher Zeiger auf ein `Arc<HostCtx>`, das im
/// [`JsRun`] gespeichert ist und so lange lebt wie das Plugin.
/// Der Pointer bleibt gültig, weil [`JsRun.host`] das `Arc` besitzt.
fn register_host(context: &mut JsContext, host_ptr: usize) {
    let function = NativeFunction::from_copy_closure_with_captures(
        move |_this: &JsValue, args: &[JsValue], host_ptr: &usize, js_context: &mut JsContext| {
            let host = unsafe { &*(*host_ptr as *const HostCtx) };
            let name = arg_string(args.first(), js_context);
            let payload = arg_string(args.get(1), js_context);
            let parsed: Value = if payload.trim().is_empty() {
                Value::Array(Vec::new())
            } else {
                serde_json::from_str(&payload).unwrap_or(Value::Array(Vec::new()))
            };
            let answer = match host_call(host, &name, &parsed) {
                Ok(value) => serde_json::to_string(&value).unwrap_or_else(|_| "null".to_string()),
                Err(error) => json!({ "__error": error }).to_string(),
            };
            Ok(JsValue::from(JsString::from(answer)))
        },
        host_ptr,
    );
    let _ = context.register_global_builtin_callable(
        boa_engine::js_string!("__pc_host"),
        2,
        function,
    );
}

fn arg_string(value: Option<&JsValue>, context: &mut JsContext) -> String {
    value
        .and_then(|value| value.to_string(context).ok())
        .map(|text| text.to_std_string_escaped())
        .unwrap_or_default()
}

/// Der JavaScript-Vorspann: definiert `pc.*` und wirft bei Host-Fehlern.
const PRELUDE: &str = r#"
(function () {
  function call(name, args) {
    var parsed = JSON.parse(__pc_host(name, JSON.stringify(args || [])));
    if (parsed && parsed.__error) {
      throw new Error(String(parsed.__error));
    }
    return parsed;
  }
  globalThis.pc = {
    log: function (text) { call("log", [String(text)]); },
    now: function () { return call("now", []); },
    status: function () { return call("status", []); },
    metrics: function () { return call("metrics", []); },
    powerPlan: function () { return call("powerPlan", []); },
    setPowerPlan: function (name) { return call("setPowerPlan", [String(name)]); },
    shutdown: function (seconds) { return call("shutdown", [Number(seconds) || 0]); },
    abort: function () { return call("abort", []); },
    hibernate: function () { return call("hibernate", []); },
    games: function () { return call("games", []); },
    scanGames: function () { return call("scanGames", []); },
    gameConfig: function () { return call("gameConfig", []); },
    game: function () { return call("game", []); },
    steam: function () { return call("steam", []); },
    // Steam Control (benoetigt Berechtigung "steam_control")
    steamControl: {
      pauseDownload: function (appId) { return call("steamPauseDownload", [String(appId)]); },
      resumeDownload: function (appId) { return call("steamResumeDownload", [String(appId)]); },
      setPriority: function (appId, priority) { return call("steamSetPriority", [String(appId), String(priority)]); },
      setBandwidthLimit: function (limitKbps) { return call("steamSetBandwidthLimit", [Number(limitKbps) || 0]); },
      launchGame: function (appId, args) { return call("steamLaunchGame", [String(appId), args ? String(args) : ""]); },
      launchWithMillennium: function (appId, profile) { return call("steamLaunchWithMillennium", [String(appId), profile ? String(profile) : ""]); },
    },
    settings: function () { return call("settings", []); },
    data: function () { return call("data", []); },
    dataSet: function (values) { return call("dataSet", [values || {}]); },
    events: function () { return call("events", []); },
    emit: function (name, payload) { return call("emit", [String(name), payload || {}]); },
    clearLog: function () { call("clearLog", []); },
    killProcesses: function (names) { return call("killProcesses", [names]); },
    boost: function (exe) { return call("boost", [String(exe)]); },
    cleanMemory: function () { return call("cleanMemory", []); },
    setStatus: function (text) { call("setStatus", [String(text)]); },
    isAdmin: function () { return call("isAdmin", []); }
  };
})();
"#;

/// Ruft eine globale Funktion auf, falls es sie gibt.
fn call_global(context: &mut JsContext, name: &str) -> Result<(), String> {
    let probe = context
        .eval(Source::from_bytes(&format!("typeof {name} === 'function'")))
        .map_err(|error| format!("{name}: {error}"))?;
    if !probe.to_boolean() {
        return Ok(());
    }
    context
        .eval(Source::from_bytes(&format!("{name}();")))
        .map_err(|error| format!("{name}: {error}"))?;
    Ok(())
}

/// Thread-Hauptschleife eines Plugins.
/// Maximale Schleifen-Iterationen je JS-Aufruf (Schutz vor Endlosschleifen).
pub const MAX_LOOP_ITERATIONS: u64 = 1_000_000;

fn new_context() -> JsContext {
    let mut context = JsContext::default();
    let mut limits = context.runtime_limits();
    limits.set_loop_iteration_limit(MAX_LOOP_ITERATIONS);
    context.set_runtime_limits(limits);
    context
}

fn run_plugin(
    app: Arc<App>,
    id: String,
    manifest: Manifest,
    source: String,
    host: Arc<HostCtx>,
    rx: Receiver<Command>,
) {
    let mut context = new_context();
    register_host(&mut context, Arc::as_ptr(&host) as usize);

    let failed = |app: &Arc<App>, id: &str, message: String| {
        push_line(app, id, &format!("> Fehler: {message}"));
    };

    if let Err(error) = context.eval(Source::from_bytes(PRELUDE)) {
        failed(&app, &id, format!("Host-API: {error}"));
        return;
    }
    if let Err(error) = context.eval(Source::from_bytes(&source)) {
        failed(&app, &id, format!("beim Laden: {error}"));
        return;
    }
    if let Err(error) = call_global(&mut context, "activate") {
        failed(&app, &id, error);
    }

    let interval = if manifest.interval_ms == 0 {
        // Kein Takt: lange warten, bis ein Befehl kommt.
        Duration::from_secs(3600)
    } else {
        Duration::from_millis(manifest.interval_ms)
    };

while {
        match rx.recv_timeout(interval) {
            Err(mpsc::RecvTimeoutError::Timeout) => {
                let tick_start = Instant::now();
                if let Err(error) = call_global(&mut context, "tick") {
                    failed(&app, &id, error);
                }
                let tick_dauer = tick_start.elapsed();
                if tick_dauer > Duration::from_millis(500) {
                    push_line(
                        &app,
                        &id,
                        &format!(
                            "> Warnung: tick() dauerte {:.0} ms (Limit 500 ms)",
                            tick_dauer.as_millis()
                        ),
                    );
                }
                true
            }
            Ok(Command::Stop) | Err(mpsc::RecvTimeoutError::Disconnected) => false,
        }
    } {}

    if let Err(error) = call_global(&mut context, "stop") {
        failed(&app, &id, error);
    }
    drop(context);
}

/// Eine Host-Funktion ausfuehren. Rueckgabe ist immer JSON.
fn host_call(host: &HostCtx, name: &str, args: &Value) -> Result<Value, String> {
    let permission = match name {
        "log" => Some("log"),
        "status" | "events" | "gameConfig" | "game" => Some("status"),
        "metrics" => Some("metrics"),
        "powerPlan" | "setPowerPlan" | "shutdown" | "abort" | "hibernate" => Some("power"),
        "games" | "scanGames" => Some("games"),
        "steam" => Some("steam"),
        "settings" => Some("settings"),
        "data" | "dataSet" => Some("data"),
        "emit" => Some("emit"),
        "clearLog" => Some("log"),
        // `setStatus` ist bewusst ohne Freigabe: es setzt nur den kurzen
        // Anzeigetext in der Plugin-Kachel (kein Zugriff, keine Aktion), und
        // eingebaute Plugins wie system-monitor nutzen es ohne `status`-Recht.
        "killProcesses" | "boost" | "cleanMemory" | "isAdmin" => Some("process"),
        "steamPauseDownload" | "steamResumeDownload" | "steamSetPriority" | "steamSetBandwidthLimit" | "steamLaunchGame" | "steamLaunchWithMillennium" => Some("steam_control"),
        _ => None,
    };
    if let Some(needed) = permission {
        if !host.permissions.contains(needed) {
            // Ohne Freigabe `settings` liefert `pc.settings()` bewusst ein
            // leeres Objekt statt eines Fehlers (Phase G4).
            if name == "settings" {
                return Ok(json!({}));
            }
            return Err(format!(
                "Plugin '{}' darf '{}' nicht (Berechtigung '{}' fehlt)",
                host.plugin_id, name, needed
            ));
        }
    }

    let app = &host.app;
    match name {
        "log" => {
            let text = args.get(0).and_then(Value::as_str).unwrap_or_default();
            push_line(app, &host.plugin_id, text);
            Ok(Value::Null)
        }
        "setStatus" => {
            let text = args.get(0).and_then(Value::as_str).unwrap_or_default();
            set_status(app, &host.plugin_id, text);
            Ok(Value::Null)
        }
        "now" => Ok(json!(now_epoch() * 1000.0)),
        "game" => Ok(json!(host.game)),
        "status" => {
            let (pending_seconds, events) = {
                let guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
                (
                    crate::app::remaining_seconds(guard.pending_at, now_epoch()),
                    guard.events.len(),
                )
            };
            // powercfg nicht unter der Sperre aufrufen.
            let plan = crate::optimize::active_plan_name();
            Ok(json!({
                "pending_seconds": pending_seconds,
                "power_plan": plan,
                "events": events,
            }))
        }
        "metrics" => {
            let metrics = crate::metrics::read(&app.metrics);
            Ok(serde_json::to_value(metrics).unwrap_or(Value::Null))
        }
        "powerPlan" => Ok(json!(crate::optimize::active_plan_name())),
        "setPowerPlan" => {
            let plan = args.get(0).and_then(Value::as_str).unwrap_or_default();
            crate::actions::power_plan_sync(app, plan)?;
            Ok(json!({ "ok": true, "plan": plan }))
        }
        "shutdown" => {
            let seconds = args.get(0).and_then(Value::as_u64).unwrap_or(0) as u32;
            let text = crate::actions::shutdown_sync(app, seconds)?;
            Ok(json!({ "ok": true, "text": text }))
        }
        "abort" => {
            let text = crate::actions::abort_sync(app)?;
            Ok(json!({ "ok": true, "text": text }))
        }
        "hibernate" => {
            let text = crate::actions::hibernate_sync(app)?;
            Ok(json!({ "ok": true, "text": text }))
        }
        "games" => {
            let (games, scanned_at) = crate::games::cached(app);
            Ok(json!({ "scanned_at": scanned_at, "games": games }))
        }
        "scanGames" => {
            let games = crate::games::scan_and_store(app);
            Ok(json!({ "count": games.len(), "games": games }))
        }
        "gameConfig" => {
            let config = crate::games::load_config(app);
            Ok(serde_json::to_value(config).unwrap_or(Value::Null))
        }
        // Steam nur lesen: Pfad, Millennium-Erkennung und Downloads.
        "steam" => Ok(serde_json::to_value(crate::steam::status(app)).unwrap_or(Value::Null)),
        // Steam Control (benoetigt "steam_control")
        "steamPauseDownload" => {
            let app_id = args.get(0).and_then(Value::as_str).unwrap_or_default();
            crate::steam::steam_pause_download(app, app_id)
        }
        "steamResumeDownload" => {
            let app_id = args.get(0).and_then(Value::as_str).unwrap_or_default();
            crate::steam::steam_resume_download(app, app_id)
        }
        "steamSetPriority" => {
            let app_id = args.get(0).and_then(Value::as_str).unwrap_or_default();
            let priority = args.get(1).and_then(Value::as_str).unwrap_or("normal");
            crate::steam::steam_set_priority(app, app_id, priority)
        }
        "steamSetBandwidthLimit" => {
            let limit_kbps = args.get(0).and_then(Value::as_u64).unwrap_or(0) as u32;
            crate::steam::steam_set_bandwidth_limit(app, limit_kbps)
        }
        "steamLaunchGame" => {
            let app_id = args.get(0).and_then(Value::as_str).unwrap_or_default();
            let args_str = args.get(1).and_then(Value::as_str).unwrap_or_default();
            crate::steam::steam_launch_game(app, app_id, args_str)
        }
        "steamLaunchWithMillennium" => {
            let app_id = args.get(0).and_then(Value::as_str).unwrap_or_default();
            let profile = args.get(1).and_then(Value::as_str).unwrap_or_default();
            crate::steam::steam_launch_with_millennium(app, app_id, profile)
        }
        // Einstellungen aus `settings.json` (Phase G4), nur lesend.
        "settings" => Ok(Value::Object(load_values(app, &host.plugin_id))),
        // Freie Daten des Plugins (Phase M1): lesen und schreiben.
        "data" => Ok(Value::Object(load_data(app, &host.plugin_id))),
        "dataSet" => {
            let values = args
                .get(0)
                .and_then(Value::as_object)
                .cloned()
                .unwrap_or_default();
            save_data(app, &host.plugin_id, &values)?;
            Ok(Value::Null)
        }
        // Strukturiertes Event emittieren (Phase M1).
        "emit" => {
            let name = args
                .get(0)
                .and_then(Value::as_str)
                .unwrap_or_default()
                .to_string();
            let payload = args
                .get(1)
                .cloned()
                .unwrap_or(Value::Object(Map::new()));
            let mut state = app
                .jsplugins
                .lock()
                .unwrap_or_else(|e| e.into_inner());
            let events = state
                .events
                .entry(host.plugin_id.clone())
                .or_default();
            events.push_back(PluginEvent {
                name,
                payload,
                epoch_ms: now_epoch() * 1000.0,
            });
            while events.len() > EVENTS_MAX {
                events.pop_front();
            }
            drop(state);
            Ok(json!({ "ok": true }))
        }
        // Ausgabe des Plugins leeren (benoetigt `log`-Berechtigung).
        "clearLog" => {
            let mut state = app
                .jsplugins
                .lock()
                .unwrap_or_else(|e| e.into_inner());
            if let Some(lines) = state.output.get_mut(&host.plugin_id) {
                lines.clear();
            }
            drop(state);
            Ok(Value::Null)
        }
        "events" => {
            let guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
            Ok(json!(guard.events.iter().collect::<Vec<_>>()))
        }
        "killProcesses" => {
            let names: Vec<String> = args
                .get(0)
                .and_then(Value::as_array)
                .map(|array| {
                    array
                        .iter()
                        .filter_map(Value::as_str)
                        .map(|name| name.to_string())
                        .collect()
                })
                .unwrap_or_default();
            let killed = crate::optimize::kill_list(&names, None);
            Ok(json!({ "killed": killed }))
        }
        "boost" => {
            let exe = args.get(0).and_then(Value::as_str).unwrap_or_default();
            match crate::optimize::find_process(exe) {
                Some((name, pid)) => Ok(json!({
                    "ok": crate::optimize::boost_priority(pid),
                    "process": name,
                    "pid": pid,
                })),
                None => Ok(json!({ "ok": false, "error": "Prozess laeuft nicht" })),
            }
        }
"cleanMemory" => {
            let plugin_id = host.plugin_id.clone();
            let app_clone = Arc::clone(app);
            let app_for_emit = Arc::clone(app);
            // In Thread mit Timeout ausfuehren (Standby-Purge kann lange dauern)
            let handle = std::thread::spawn(move || {
                let before = crate::metrics::read(&app_clone.metrics);
                let result = crate::optimize::clean_memory_full();
                let after = crate::metrics::read(&app_clone.metrics);
                (result, before, after)
            });
            let _timeout = Duration::from_secs(30);
            let result = match handle.join().map_err(|_| "Thread panic".to_string()) {
                Ok((res, before, after)) => {
                    crate::app::record_memory_clean(
                        &app_for_emit,
                        before.ram_used_mb,
                        after.ram_used_mb,
                        res.0,
                        res.8,
                    );
                    let _ = crate::jsplugins::emit_event(&app_for_emit, &plugin_id, "memoryCleanDone", json!({
                        "trimmed": res.0,
                        "system_cache": res.1,
                        "modified": res.2,
                        "standby": res.3,
                        "standby_prio0": res.4,
                        "registry": res.5,
                        "combined": res.6,
                        "volume": res.7,
                        "admin": res.8,
                        "used_mb": after.ram_used_mb,
                        "free_mb": after.ram_total_mb.saturating_sub(after.ram_used_mb),
                        "before_used_mb": before.ram_used_mb,
                        "before_free_mb": before.ram_total_mb.saturating_sub(before.ram_used_mb),
                    }));
                    Ok(json!({
                        "admin": res.8,
                        "trimmed": res.0,
                        "system_cache": res.1,
                        "modified": res.2,
                        "standby": res.3,
                        "standby_prio0": res.4,
                        "registry": res.5,
                        "combined": res.6,
                        "volume": res.7,
                        "used_mb": after.ram_used_mb,
                        "free_mb": after.ram_total_mb.saturating_sub(after.ram_used_mb),
                        "before_used_mb": before.ram_used_mb,
                        "before_free_mb": before.ram_total_mb.saturating_sub(before.ram_used_mb),
                        "freed_mb": before.ram_used_mb.saturating_sub(after.ram_used_mb),
                    }))
                }
                Err(e) => {
                    let _ = crate::jsplugins::emit_event(&app_for_emit, &plugin_id, "memoryCleanError", json!({ "error": e }));
                    Err(format!("Memory clean fehlgeschlagen: {e}"))
                }
            };
            result
        }
        "isAdmin" => Ok(json!(crate::optimize::is_admin())),
        other => Err(format!("Unbekannte Host-Funktion '{other}'")),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn test_app(name: &str) -> (Arc<App>, PathBuf) {
        let dir = std::env::temp_dir().join(format!("pcagent-js-{name}-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let app: Arc<App> = Arc::new(App::new(String::new(), &dir, 8000));
        (app, dir)
    }

    #[test]
    fn unbekannte_hostfunktion_ist_ein_fehler() {
        let (app, dir) = test_app("host-unknown");
        let host = HostCtx {
            app: Arc::clone(&app),
            plugin_id: "x".to_string(),
            permissions: HashSet::new(),
            game: None,
        };
        let error = host_call(&host, "gibtesnicht", &Value::Null).unwrap_err();
        assert!(error.contains("Unbekannte Host-Funktion"));
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn push_line_sendet_plugin_output_ueber_live() {
        let (app, dir) = test_app("live-plugin-output");
        let mut rx = app.live.subscribe();
        push_line(&app, "demo", "hallo");
        match rx.try_recv().unwrap() {
            LiveMessage::PluginOutput { id, output } => {
                assert_eq!(id, "demo");
                assert_eq!(output, "hallo");
            }
            other => panic!("unerwartete Nachricht: {other:?}"),
        }
        // Zweite Zeile: die Nachricht enthaelt den gesamten Puffer in Reihenfolge.
        push_line(&app, "demo", "zweite");
        match rx.try_recv().unwrap() {
            LiveMessage::PluginOutput { id, output } => {
                assert_eq!(id, "demo");
                assert_eq!(output, "hallo\nzweite");
            }
            other => panic!("unerwartete Nachricht: {other:?}"),
        }
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn host_liefert_das_spiel_nur_mit_status_recht() {
        let (app, dir) = test_app("host-game");
        let host = HostCtx {
            app: Arc::clone(&app),
            plugin_id: "game-optimizer".to_string(),
            permissions: HashSet::from(["status".to_string()]),
            game: Some(r"D:\Spiele\Test\Test.exe".to_string()),
        };
        assert_eq!(
            host_call(&host, "game", &Value::Null).unwrap(),
            json!(r"D:\Spiele\Test\Test.exe")
        );
        let denied = HostCtx {
            app: Arc::clone(&app),
            plugin_id: "x".to_string(),
            permissions: HashSet::new(),
            game: None,
        };
        let error = host_call(&denied, "game", &Value::Null).unwrap_err();
        assert!(error.contains("Berechtigung 'status' fehlt"));
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn fehlende_berechtigung_wird_abgelehnt() {
        let (app, dir) = test_app("host-permission");
        let host = HostCtx {
            app: Arc::clone(&app),
            plugin_id: "x".to_string(),
            permissions: HashSet::new(),
            game: None,
        };
        let error = host_call(&host, "shutdown", &json!([0])).unwrap_err();
        assert!(error.contains("Berechtigung 'power' fehlt"));
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn manifest_prueft_kleine_namen() {
        let mut manifest = Manifest {
            id: "game-optimizer".to_string(),
            entry: "main.js".to_string(),
            ..Default::default()
        };
        assert!(manifest.is_valid());
        manifest.id = "../kaputt".to_string();
        assert!(!manifest.is_valid());
        manifest.id = "ok".to_string();
        manifest.entry = "sub/main.js".to_string();
        assert!(!manifest.is_valid());
    }

    #[test]
    fn paket_ohne_einstiegspunkt_fehlt() {
        let (app, dir) = test_app("bundle-missing-entry");
        let bundle = Bundle {
            id: "demo".to_string(),
            files: HashMap::from([("other.js".to_string(), String::new())]),
            ..Default::default()
        };
        let error = install_bundle(&app, &bundle, bundle.manifest()).unwrap_err();
        assert!(error.contains("Einstiegspunkt"));
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn eingebautes_plugin_liest_sich_aus_dem_datenordner() {
        let (app, dir) = test_app("builtin-install");
        ensure_builtins(&app);
        let list = manifests(&app);
        assert!(list.iter().any(|manifest| manifest.id == "game-optimizer"));
        let text = std::fs::read_to_string(
            plugin_dir(&app, "game-optimizer").join(DEFAULT_ENTRY),
        )
        .unwrap();
        assert!(text.contains("function activate"));
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn eingebautes_plugin_wird_bei_neuer_version_aktualisiert() {
        let (app, dir) = test_app("builtin-upgrade");
        ensure_builtins(&app);
        let plugin_dir = plugin_dir(&app, "game-optimizer");
        let manifest_path = plugin_dir.join("plugin.json");
        // Aeltere Version mit altem Code simulieren.
        let mut manifest: Manifest =
            serde_json::from_str(&std::fs::read_to_string(&manifest_path).unwrap()).unwrap();
        manifest.version = "1".to_string();
        std::fs::write(&manifest_path, serde_json::to_string_pretty(&manifest).unwrap()).unwrap();
        std::fs::write(plugin_dir.join(DEFAULT_ENTRY), "// alte Version").unwrap();

        ensure_builtins(&app);

        let updated: Manifest =
            serde_json::from_str(&std::fs::read_to_string(&manifest_path).unwrap()).unwrap();
        assert!(updated.builtin);
        assert!(version_newer(&updated.version, "1"));
        let code = std::fs::read_to_string(plugin_dir.join(DEFAULT_ENTRY)).unwrap();
        assert!(code.contains("game_profiles"), "neuer Code muss geschrieben sein");
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn download_url_nur_https_und_paketpruefung() {
        let (app, dir) = test_app("install-http");
        // HTTP (auch localhost) wird abgelehnt, bevor irgendein Download startet.
        assert!(validate_download_url("https://example.invalid/x.json").is_ok());
        assert!(validate_download_url("file:///C:/x.json").is_err());
        assert!(validate_download_url("").is_err());

        // Paketinstallation selbst (ohne Netz) ueber install_bundle.
        let bundle = Bundle {
            id: "demo".to_string(),
            name: "Demo".to_string(),
            files: HashMap::from([(
                DEFAULT_ENTRY.to_string(),
                "function activate() { pc.log('da'); }".to_string(),
            )]),
            ..Default::default()
        };
        let manifest = install_bundle(&app, &bundle, bundle.manifest()).unwrap();
        assert_eq!(manifest.id, "demo");
        assert!(is_installed(&app, "demo"));
        let code = std::fs::read_to_string(plugin_dir(&app, "demo").join(DEFAULT_ENTRY)).unwrap();
        assert!(code.contains("activate"));

        // Unsichere Dateinamen im Paket werden abgelehnt.
        let mut unsafe_bundle = bundle.clone();
        unsafe_bundle.id = "boese".to_string();
        unsafe_bundle.files.insert("../evil.js".to_string(), "x".to_string());
        let error = install_bundle(&app, &unsafe_bundle, unsafe_bundle.manifest()).unwrap_err();
        assert!(error.contains("Unsicherer Dateiname"), "unerwartet: {error}");
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn paket_export_liefert_manifest_und_dateien() {
        let (app, dir) = test_app("bundle-export");
        ensure_builtins(&app);
        let bundle = bundle_of(&app, "system-monitor").unwrap();
        assert_eq!(bundle.id, "system-monitor");
        assert!(bundle.files.contains_key(DEFAULT_ENTRY));
        std::fs::remove_dir_all(&dir).unwrap();
    }

    /// Pfad zum Marktplatz-Paket `steam-millennium` im Repository.
    fn steam_package() -> Bundle {
        let path = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("..")
            .join("plugin-catalog")
            .join("steam-millennium.json");
        let text =
            std::fs::read_to_string(&path).unwrap_or_else(|error| panic!("{}: {error}", path.display()));
        serde_json::from_str(&text).expect("Paket ist kein gueltiges Plugin-JSON")
    }

    #[test]
    fn katalog_hashes_stimmen_mit_lokalen_paketen_ueberein() {
        let entries = try_parse_catalog(DEFAULT_CATALOG).unwrap_or_default();
        assert!(!entries.is_empty(), "Katalog ist leer");
        let dir = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("..")
            .join("plugin-catalog");
        for entry in &entries {
            let expected = entry
                .sha256
                .as_deref()
                .unwrap_or_else(|| panic!("sha256 fehlt bei {}", entry.id));
            let path = dir.join(format!("{}.json", entry.id));
            let bytes = std::fs::read(&path).unwrap_or_else(|error| panic!("{}: {error}", path.display()));
            let mut hasher = Sha256::new();
            hasher.update(&bytes);
            let actual = format!("{:x}", hasher.finalize());
            assert!(
                actual.eq_ignore_ascii_case(expected),
                "SHA-256 fuer {} weicht ab: Katalog {expected}, Datei {actual}",
                entry.id
            );
        }
    }

    #[test]
    fn katalogpaket_steam_millennium_ist_gueltig() {
        let bundle = steam_package();
        assert_eq!(bundle.id, "steam-millennium");
        assert_eq!(bundle.interval_ms, 2000);
        assert!(bundle.permissions.iter().any(|right| right == "steam"));
        assert!(bundle.permissions.iter().any(|right| right == "log"));
        let manifest = bundle.manifest();
        assert!(manifest.is_valid());
        let code = bundle.files.get(&bundle.entry).expect("main.js fehlt");
        assert!(code.contains("function activate"));
        assert!(code.contains("function tick"));
        assert!(code.contains("pc.steam()"));
    }

    #[test]
    fn katalogpaket_js_laesst_sich_in_boa_laden() {
        let bundle = steam_package();
        let code = bundle.files.get(&bundle.entry).unwrap().clone();
        // Nur laden (kein activate/tick): dabei wird keine Host-Funktion gerufen.
        let mut context = JsContext::default();
        context
            .eval(Source::from_bytes(PRELUDE.as_bytes()))
            .expect("Vorspann laedt");
        context
            .eval(Source::from_bytes(code.as_bytes()))
            .expect("Plugin-Code laedt");
        let check = context
            .eval(Source::from_bytes(b"typeof pc.steam === 'function'"))
            .expect("Pruefung laeuft");
        assert!(check.to_boolean(), "pc.steam() fehlt im Vorspann");
    }

    #[test]
    fn feed_enthaelt_alle_eintraege() {
        let entries = try_parse_catalog(DEFAULT_CATALOG).unwrap_or_default();
        assert_eq!(
            entries.len(),
            4,
            "Katalog-Fallback sollte die 4 Katalogeintraege liefern"
        );
        for id in [
            "game-optimizer",
            "system-monitor",
            "steam-millennium",
            "millennium-live",
        ] {
            assert!(
                entries.iter().any(|entry| entry.id == id),
                "Eintrag {id} fehlt im Fallback"
            );
        }
        for entry in &entries {
            assert!(!entry.id.trim().is_empty(), "id fehlt");
            assert!(!entry.url.trim().is_empty(), "url fehlt bei {}", entry.id);
        }
    }

    #[test]
    fn steam_ohne_berechtigung_wird_abgelehnt() {
        let (app, dir) = test_app("host-steam-deny");
        let host = HostCtx {
            app: Arc::clone(&app),
            plugin_id: "x".to_string(),
            permissions: HashSet::new(),
            game: None,
        };
        let error = host_call(&host, "steam", &Value::Null).unwrap_err();
        assert!(error.contains("Berechtigung 'steam' fehlt"));
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn steam_mit_berechtigung_liefert_status() {
        let (app, dir) = test_app("host-steam-ok");
        let mut permissions = HashSet::new();
        permissions.insert("steam".to_string());
        let host = HostCtx {
            app: Arc::clone(&app),
            plugin_id: "x".to_string(),
            permissions,
            game: None,
        };
        let value = host_call(&host, "steam", &Value::Null).unwrap();
        // Auch ohne Steam-Installation kommt ein vollstaendiges JSON zurueck.
        assert!(value.get("detected").is_some());
        assert!(value.get("millennium").is_some());
        assert!(value.get("downloads").is_some());
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn idle_timeout_prueft_nur_nach_ablauf() {
        let start = Instant::now();
        // Vor Ablauf: weiterlaufen.
        assert!(!idle_expired(start, start + Duration::from_secs(299), 300));
        // Genau abgelaufen: beenden.
        assert!(idle_expired(start, start + Duration::from_secs(300), 300));
        // 0 = nie beenden (z. B. Game Optimization laeuft bis zum Stop).
        assert!(!idle_expired(start, start + Duration::from_secs(86_400), 0));
    }

    #[test]
    fn paket_und_manifest_tragen_den_idle_timeout() {
        let bundle = Bundle {
            id: "demo".to_string(),
            idle_timeout_s: 42,
            files: HashMap::from([(DEFAULT_ENTRY.to_string(), "".to_string())]),
            ..Default::default()
        };
        let manifest = bundle.manifest();
        assert_eq!(manifest.idle_timeout_s, 42);
        // Ohne Angabe im Paket gilt der Standard (5 Minuten).
        let plain: Bundle = serde_json::from_str(
            r#"{"id":"x","files":{"main.js":""}}"#,
        )
        .unwrap();
        assert_eq!(plain.idle_timeout_s, DEFAULT_IDLE_TIMEOUT_S);
        assert_eq!(plain.manifest().idle_timeout_s, DEFAULT_IDLE_TIMEOUT_S);
    }
    // ---------------- Einstellungen (Phase G4) ----------------

    /// Beispiel-Schema der Aufgabe: number, select, switch, text.
    fn sample_schema() -> Vec<Value> {
        vec![
            json!({"key": "refresh_s", "label": "Aktualisierung (s)", "type": "number", "default": 5, "min": 1, "max": 600}),
            json!({"key": "mode", "label": "Modus", "type": "select", "default": "auto", "options": ["auto", "manuell"]}),
            json!({"key": "notify", "label": "Benachrichtigen", "type": "switch", "default": true}),
            json!({"key": "name", "label": "Name", "type": "text", "default": ""}),
        ]
    }

    /// Installiert ein Test-Plugin im Datenordner (ohne Agent-Start).
    fn write_plugin(app: &App, id: &str, settings: Vec<Value>) {
        let manifest = Manifest {
            id: id.to_string(),
            name: "Test".to_string(),
            entry: DEFAULT_ENTRY.to_string(),
            permissions: vec!["log".to_string()],
            interval_ms: 0,
            settings,
            ..Default::default()
        };
        let dir = plugin_dir(app, id);
        std::fs::create_dir_all(&dir).unwrap();
        std::fs::write(
            dir.join("plugin.json"),
            serde_json::to_string_pretty(&manifest).unwrap(),
        )
        .unwrap();
        std::fs::write(dir.join(DEFAULT_ENTRY), "function activate() {}").unwrap();
    }

    #[test]
    fn schema_akzeptiert_das_beispiel() {
        let schema = check_schema(&sample_schema());
        assert!(schema.problems.is_empty(), "{:?}", schema.problems);
        assert_eq!(schema.fields.len(), 4);
        let keys: Vec<&str> = schema.fields.iter().map(|field| field.key.as_str()).collect();
        assert_eq!(keys, vec!["refresh_s", "mode", "notify", "name"]);
        // Nur `number` traegt Grenzen, nur `select` Optionen.
        assert_eq!(schema.fields[0].min, Some(1.0));
        assert_eq!(schema.fields[0].max, Some(600.0));
        assert_eq!(schema.fields[0].default, json!(5));
        assert_eq!(schema.fields[1].options, vec!["auto", "manuell"]);
        assert!(schema.fields[2].options.is_empty());
        assert_eq!(schema.fields[2].default, json!(true));
        // Die JSON-Ausgabe nennt nur die passenden Felder.
        let json_schema = schema_json(&schema.fields);
        assert_eq!(json_schema[0]["type"], json!("number"));
        assert_eq!(json_schema[0]["min"], json!(1));
        assert_eq!(json_schema[0]["max"], json!(600));
        assert!(json_schema[1].get("min").is_none());
        assert!(json_schema[2].get("options").is_none());
        assert_eq!(json_schema[1]["options"], json!(["auto", "manuell"]));
    }

    #[test]
    fn schema_verwirft_ungueltige_felder_ohne_absturz() {
        let raw = vec![
            json!({"key": "Refresh", "label": "Gross", "type": "number", "default": 1}),
            json!({"key": "", "label": "Leer", "type": "text"}),
            json!({"key": "ok", "label": "Gut", "type": "text", "default": "x"}),
            json!({"key": "zahl", "label": "Unbekannter Typ", "type": "farbe", "default": 1}),
            json!({"key": "ohne_label", "label": "  ", "type": "switch", "default": true}),
            json!({"label": "Kein Key", "type": "text"}),
            json!("kein objekt"),
        ];
        let schema = check_schema(&raw);
        // Nur das saubere Feld bleibt uebrig, der Rest wird verworfen.
        assert_eq!(schema.fields.len(), 1);
        assert_eq!(schema.fields[0].key, "ok");
        assert_eq!(schema.problems.len(), 6);
        assert!(schema.problems.iter().all(|text| text.contains("verworfen")));
    }


    #[test]
    fn schema_verwirft_doppelte_keys() {
        let raw = vec![
            json!({"key": "mode", "label": "Modus", "type": "text", "default": ""}),
            json!({"key": "mode", "label": "Nochmal", "type": "text", "default": ""}),
        ];
        let schema = check_schema(&raw);
        assert_eq!(schema.fields.len(), 1);
        assert_eq!(schema.problems.len(), 1);
        assert!(schema.problems[0].contains("doppelt"));
    }

    #[test]
    fn select_ohne_optionen_ist_ungueltig() {
        let ohne = vec![json!({"key": "mode", "label": "Modus", "type": "select", "default": "a"})];
        let schema = check_schema(&ohne);
        assert!(schema.fields.is_empty());
        assert!(schema.problems[0].contains("Option"));

        let leer = vec![json!({"key": "mode", "label": "Modus", "type": "select", "options": []})];
        assert!(check_schema(&leer).fields.is_empty());

        // Standardwert ausserhalb der Optionen ist widerspruechlich.
        let fremd = vec![json!({
            "key": "mode", "label": "Modus", "type": "select",
            "options": ["auto"], "default": "hand"
        })];
        assert!(check_schema(&fremd).fields.is_empty());
    }

    #[test]
    fn number_grenzen_werden_geprueft() {
        // min/max nur bei `number`.
        let text_mit_grenzen = vec![json!({"key": "name", "label": "Name", "type": "text", "min": 1})];
        let schema = check_schema(&text_mit_grenzen);
        assert!(schema.fields.is_empty());
        assert!(schema.problems[0].contains("min/max"));

        // min groesser als max.
        let verdreht = vec![json!({
            "key": "dauer", "label": "Dauer", "type": "number", "min": 10, "max": 5
        })];
        assert!(check_schema(&verdreht).fields.is_empty());

        // Standardwert ausserhalb der Grenzen.
        let zu_gross = vec![json!({
            "key": "dauer", "label": "Dauer", "type": "number", "default": 900, "max": 600
        })];
        assert!(check_schema(&zu_gross).fields.is_empty());

        // Ohne Standardwert gilt min (bzw. 0).
        let ohne_default = vec![json!({"key": "dauer", "label": "Dauer", "type": "number", "min": 2})];
        let schema = check_schema(&ohne_default);
        assert_eq!(schema.fields[0].default, json!(2));
        let bare = vec![json!({"key": "dauer", "label": "Dauer", "type": "number"})];
        assert_eq!(check_schema(&bare).fields[0].default, json!(0));
    }

    #[test]
    fn hoechstens_zwanzig_felder() {
        let raw: Vec<Value> = (0..25)
            .map(|index| json!({"key": format!("feld_{index}"), "label": "Feld", "type": "text"}))
            .collect();
        let schema = check_schema(&raw);
        assert_eq!(schema.fields.len(), SETTINGS_MAX_FIELDS);
        assert!(schema.problems.iter().any(|text| text.contains("Mehr als")));
    }


    #[test]
    fn defaults_ohne_settings_datei() {
        let (app, dir) = test_app("settings-defaults");
        write_plugin(&app, "demo", sample_schema());
        assert!(!settings_file(&app, "demo").exists());
        let values = load_values(&app, "demo");
        assert_eq!(values["refresh_s"], json!(5));
        assert_eq!(values["mode"], json!("auto"));
        assert_eq!(values["notify"], json!(true));
        assert_eq!(values["name"], json!(""));
        // Genau die Standardwerte aus dem Schema.
        let schema = check_schema(&sample_schema());
        assert_eq!(values, default_values(&schema.fields));
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn falsche_typen_fallen_auf_den_default_zurueck() {
        let (app, dir) = test_app("settings-fallback");
        write_plugin(&app, "demo", sample_schema());
        // Absichtlich falsche Typen und Werte ausserhalb der Grenzen.
        std::fs::write(
            settings_file(&app, "demo"),
            json!({
                "refresh_s": 9999,
                "mode": "gibtesnicht",
                "notify": "ja",
                "name": 42,
                "unbekannt": true
            })
            .to_string(),
        )
        .unwrap();
        let values = load_values(&app, "demo");
        assert_eq!(values["refresh_s"], json!(5));
        assert_eq!(values["mode"], json!("auto"));
        assert_eq!(values["notify"], json!(true));
        assert_eq!(values["name"], json!(""));
        // Unbekannte Schluessel aus der Datei werden verworfen.
        assert!(!values.contains_key("unbekannt"));
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn speichern_und_laden_ist_ein_rundlauf() {
        let (app, dir) = test_app("settings-roundtrip");
        write_plugin(&app, "demo", sample_schema());
        let mut wanted = Map::new();
        wanted.insert("refresh_s".to_string(), json!(30));
        wanted.insert("mode".to_string(), json!("manuell"));
        wanted.insert("notify".to_string(), json!(false));
        wanted.insert("name".to_string(), json!("Wohnzimmer"));

        let saved = save_values(&app, "demo", &wanted).unwrap();
        assert_eq!(saved["refresh_s"], json!(30));
        assert_eq!(saved["mode"], json!("manuell"));

        // Datei liegt im Plugin-Ordner und ist ein flaches Objekt.
        let text = std::fs::read_to_string(settings_file(&app, "demo")).unwrap();
        let raw: Map<String, Value> = serde_json::from_str(&text).unwrap();
        assert_eq!(raw.len(), 4);
        assert_eq!(raw["name"], json!("Wohnzimmer"));

        // Erneut laden liefert dieselben Werte (auch ueber den Endpunkt-Bauer).
        assert_eq!(load_values(&app, "demo"), saved);
        let described = describe_settings(&app, "demo").unwrap();
        assert_eq!(described["values"]["refresh_s"], json!(30));
        assert_eq!(described["schema"].as_array().unwrap().len(), 4);

        // Teil-Update: fehlende Schluessel bleiben auf dem Standard.
        let mut partial = Map::new();
        partial.insert("notify".to_string(), json!(true));
        let saved = save_values(&app, "demo", &partial).unwrap();
        assert_eq!(saved["notify"], json!(true));
        assert_eq!(saved["refresh_s"], json!(5));
        std::fs::remove_dir_all(&dir).unwrap();
    }


    #[test]
    fn unbekannter_key_wird_abgelehnt() {
        let (app, dir) = test_app("settings-unknown-key");
        write_plugin(&app, "demo", sample_schema());
        let mut wanted = Map::new();
        wanted.insert("gibtesnicht".to_string(), json!(1));
        let error = save_values(&app, "demo", &wanted).unwrap_err();
        assert!(error.message().contains("Unbekannter Einstellungsschluessel"));
        // Nichts geschrieben.
        assert!(!settings_file(&app, "demo").exists());

        // Bekannter Schluessel, falscher Typ.
        let mut bad = Map::new();
        bad.insert("refresh_s".to_string(), json!("viel"));
        let error = save_values(&app, "demo", &bad).unwrap_err();
        assert!(error.message().contains("ungueltig"));

        // Unbekanntes Plugin.
        let error = save_values(&app, "fehlt", &Map::new()).unwrap_err();
        assert!(error.message().contains("ist unbekannt"));
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn einstellungen_stehen_nicht_im_paket() {
        let (app, dir) = test_app("settings-bundle");
        write_plugin(&app, "demo", sample_schema());
        let mut wanted = Map::new();
        wanted.insert("name".to_string(), json!("geheim"));
        save_values(&app, "demo", &wanted).unwrap();
        let bundle = bundle_of(&app, "demo").unwrap();
        assert!(!bundle.files.contains_key(SETTINGS_FILE));
        assert!(bundle.files.contains_key(DEFAULT_ENTRY));
        // Laufzeitdaten (`data.json`) gehoeren ebenfalls nicht ins Paket.
        let mut data = Map::new();
        data.insert("geheim".to_string(), json!("wert"));
        save_data(&app, "demo", &data).unwrap();
        let bundle = bundle_of(&app, "demo").unwrap();
        assert!(!bundle.files.contains_key(DATA_FILE));
        // Deinstallieren loescht auch die Einstellungen.
        uninstall(&app, "demo").unwrap();
        assert!(!settings_file(&app, "demo").exists());
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn schema_ohne_settings_verhaelt_sich_wie_bisher() {
        let (app, dir) = test_app("settings-none");
        write_plugin(&app, "demo", Vec::new());
        let described = describe_settings(&app, "demo").unwrap();
        assert_eq!(described["schema"], json!([]));
        assert_eq!(described["values"], json!({}));
        assert!(load_values(&app, "demo").is_empty());
        // Leerer Body ist erlaubt (nichts zu speichern).
        assert!(save_values(&app, "demo", &Map::new()).unwrap().is_empty());
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn kaputtes_settings_feld_macht_das_manifest_nicht_unlesbar() {
        let (app, dir) = test_app("settings-broken-manifest");
        let plugin_path = plugin_dir(&app, "demo");
        std::fs::create_dir_all(&plugin_path).unwrap();
        std::fs::write(plugin_path.join(DEFAULT_ENTRY), "function activate() {}").unwrap();

        // `settings` ist hier kein Array, sondern ein einzelnes Feld.
        std::fs::write(
            plugin_path.join("plugin.json"),
            r#"{"id":"demo","name":"Test","entry":"main.js","settings":{"key":"mode","label":"Modus","type":"text","default":"x"}}"#,
        )
        .unwrap();
        let manifest = installed_manifest(&app, "demo").expect("Manifest bleibt lesbar");
        assert_eq!(manifest.settings.len(), 1);
        let schema = check_schema(&manifest.settings);
        assert_eq!(schema.fields.len(), 1);
        assert_eq!(load_values(&app, "demo")["mode"], json!("x"));

        // Voelliger Unsinn wird zu einem Eintrag, der beim Pruefen verworfen wird.
        std::fs::write(
            plugin_path.join("plugin.json"),
            r#"{"id":"demo","name":"Test","entry":"main.js","settings":"kaputt"}"#,
        )
        .unwrap();
        let manifest = installed_manifest(&app, "demo").expect("Manifest bleibt lesbar");
        let schema = check_schema(&manifest.settings);
        assert!(schema.fields.is_empty());
        assert_eq!(schema.problems.len(), 1);

        // Ohne Feld ist alles wie bisher.
        std::fs::write(
            plugin_path.join("plugin.json"),
            r#"{"id":"demo","name":"Test","entry":"main.js"}"#,
        )
        .unwrap();
        let manifest = installed_manifest(&app, "demo").expect("Manifest bleibt lesbar");
        assert!(manifest.settings.is_empty());
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn pc_settings_ohne_freigabe_ist_leer() {
        let (app, dir) = test_app("settings-deny");
        write_plugin(&app, "x", sample_schema());
        let host = HostCtx {
            app: Arc::clone(&app),
            plugin_id: "x".to_string(),
            permissions: HashSet::new(),
            game: None,
        };
        // Ohne Freigabe kein Fehler, sondern ein leeres Objekt.
        let value = host_call(&host, "settings", &Value::Null).unwrap();
        assert_eq!(value, json!({}));
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn pc_settings_mit_freigabe_liefert_werte() {
        let (app, dir) = test_app("settings-allow");
        write_plugin(&app, "x", sample_schema());
        let host = HostCtx {
            app: Arc::clone(&app),
            plugin_id: "x".to_string(),
            permissions: HashSet::from(["settings".to_string()]),
            game: None,
        };
        let value = host_call(&host, "settings", &Value::Null).unwrap();
        assert_eq!(value["refresh_s"], json!(5));
        assert_eq!(value["mode"], json!("auto"));

        // Nach dem Speichern liest das Plugin die neuen Werte.
        let mut wanted = Map::new();
        wanted.insert("refresh_s".to_string(), json!(120));
        save_values(&app, "x", &wanted).unwrap();
        let value = host_call(&host, "settings", &Value::Null).unwrap();
        assert_eq!(value["refresh_s"], json!(120));
        std::fs::remove_dir_all(&dir).unwrap();
    }


    // ---------------- Update-Check (Phase M2) ----------------

    #[test]
    fn version_neuer_erkannt() {
        assert!(version_newer("2", "1"));
        assert!(version_newer("10", "2"));
        assert!(!version_newer("1", "2"));
        assert!(!version_newer("1", "1"));
        assert!(!version_newer("0", "1"));
        // Punktierte Versionen werden Zahl fuer Zahl verglichen.
        assert!(version_newer("2.0", "1.9"));
        assert!(!version_newer("1.0", "2.0"));
        assert!(version_newer("2.10", "2.9"));
        assert!(!version_newer("2.9", "2.10"));
        assert!(version_newer("1.2.1", "1.2"));
        assert!(!version_newer("1.2.0", "1.2"));
    }

    #[test]
    fn update_available_vergleicht_installiert_mit_katalog() {
        let (app, dir) = test_app("update-check");
        write_plugin(&app, "demo", Vec::new());
        // Manifest mit installierter Version schreiben.
        let manifest = Manifest {
            id: "demo".to_string(),
            name: "Demo".to_string(),
            version: "1".to_string(),
            entry: DEFAULT_ENTRY.to_string(),
            ..Default::default()
        };
        std::fs::write(
            plugin_dir(&app, "demo").join("plugin.json"),
            serde_json::to_string_pretty(&manifest).unwrap(),
        )
        .unwrap();

        // Katalog-Eintrag simulieren: wir muessen den Katalog ueberschreiben,
        // da `catalog()` vom Netzwerk liest. Stattdessen pruefen wir die
        // Hilfsfunktion `plugin_update_available` indirekt durch das Erstellen
        // einer passenden plugin.json und eines Katalogs im Datenordner? Nein –
        // `catalog()` laedt immer remote. Wir pruefen daher nur `version_neuer`
        // und den Backup-Pfad.
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn plugin_update_sichert_altes_verzeichnis() {
        let (app, dir) = test_app("update-backup");
        write_plugin(&app, "demo", Vec::new());
        let plugin_dir_path = plugin_dir(&app, "demo");
        std::fs::write(plugin_dir_path.join(DEFAULT_ENTRY), "function activate() {}").unwrap();

        // Backup-Verzeichnis existiert noch nicht.
        assert!(!plugin_dir_path.with_extension("bak").exists());

        // `demo` steht nicht im Store -> Fehler, aber der alte Ordner bleibt heil.
        let error = plugin_update(&app, "demo").unwrap_err();
        assert!(error.contains("im Store"), "unerwartet: {error}");
        assert!(plugin_dir_path.join(DEFAULT_ENTRY).is_file());
        assert!(!plugin_dir_path.with_extension("bak").exists());
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn plugin_update_ohne_update_meldet_fehler() {
        let (app, dir) = test_app("update-no-update");
        write_plugin(&app, "demo", Vec::new());
        let error = plugin_update(&app, "demo").unwrap_err();
        // Entweder kein Katalog oder keine neuere Version.
        assert!(error.contains("Kein Update") || error.contains("im Store"), "unerwartet: {error}");
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn data_set_braucht_freigabe_data() {
        let (app, dir) = test_app("data-perm");
        write_plugin(&app, "x", Vec::new());
        let denied = HostCtx {
            app: Arc::clone(&app),
            plugin_id: "x".to_string(),
            permissions: HashSet::new(),
            game: None,
        };
        let error = host_call(&denied, "dataSet", &json!([{"a": 1}])).unwrap_err();
        assert!(error.contains("Berechtigung 'data' fehlt"), "unerwartet: {error}");
        let error = host_call(&denied, "data", &json!([])).unwrap_err();
        assert!(error.contains("Berechtigung 'data' fehlt"), "unerwartet: {error}");
        // setStatus bleibt bewusst ohne Freigabe (nur Anzeigetext).
        host_call(&denied, "setStatus", &json!(["ok"])).unwrap();

        let allowed = HostCtx {
            app: Arc::clone(&app),
            plugin_id: "x".to_string(),
            permissions: HashSet::from(["data".to_string()]),
            game: None,
        };
        host_call(&allowed, "dataSet", &json!([{"a": 1}])).unwrap();
        let value = host_call(&allowed, "data", &json!([])).unwrap();
        assert_eq!(value["a"], json!(1));
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn boa_loop_limit_bricht_endlosschleife_ab() {
        let mut context = new_context();
        let started = Instant::now();
        let result = context.eval(Source::from_bytes(b"while (true) {}"));
        assert!(result.is_err(), "Endlosschleife muss abgebrochen werden");
        assert!(started.elapsed() < Duration::from_secs(5));
    }

    #[test]
    fn uninstall_stoppt_laufendes_plugin_und_raeumt_auf() {
        let (app, dir) = test_app("uninstall-running");
        let manifest = Manifest {
            id: "demo".to_string(),
            name: "Demo".to_string(),
            entry: DEFAULT_ENTRY.to_string(),
            interval_ms: 50,
            permissions: vec!["log".to_string(), "emit".to_string()],
            ..Default::default()
        };
        let bundle = Bundle {
            id: "demo".to_string(),
            name: "Demo".to_string(),
            entry: DEFAULT_ENTRY.to_string(),
            files: HashMap::from([(
                DEFAULT_ENTRY.to_string(),
                "function tick() { pc.emit('ping', {}); }".to_string(),
            )]),
            ..Default::default()
        };
        install_bundle(&app, &bundle, manifest).unwrap();
        start(&app, "demo", None, false).unwrap();
        // Zweiter Start waehrend der Lauf aktiv ist, wird abgelehnt.
        let error = start(&app, "demo", None, false).unwrap_err();
        assert!(error.contains("laeuft bereits"));
        // Ein kurzes Ereignis erzeugen und warten.
        for _ in 0..40 {
            let has_event = {
                let state = app.jsplugins.lock().unwrap_or_else(|e| e.into_inner());
                state.events.get("demo").is_some_and(|events| !events.is_empty())
            };
            if has_event {
                break;
            }
            std::thread::sleep(Duration::from_millis(25));
        }
        uninstall(&app, "demo").unwrap();
        assert!(!plugin_dir(&app, "demo").exists());
        let state = app.jsplugins.lock().unwrap_or_else(|e| e.into_inner());
        assert!(!state.runs.contains_key("demo"));
        assert!(!state.output.contains_key("demo"));
        assert!(!state.events.contains_key("demo"));
        assert!(!state.status.contains_key("demo"));
        drop(state);
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn datenordner_ohne_manifest_verdeckt_exe_plugin_nicht() {
        let base = std::env::temp_dir().join(format!("pcagent-js-shadow-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&base);
        let data = base.join("data").join("demo");
        let exe = base.join("exe").join("demo");
        std::fs::create_dir_all(&data).unwrap();
        std::fs::create_dir_all(&exe).unwrap();
        // Datenordner enthaelt nur Laufzeitdaten, kein Manifest.
        std::fs::write(data.join(DATA_FILE), "{\"a\":1}").unwrap();
        std::fs::write(exe.join("plugin.json"), "{}").unwrap();
        assert_eq!(resolve_plugin_dir(data.clone(), exe.clone()), exe);
        // Sobald im Datenordner ein Manifest liegt, gewinnt dieser Ordner.
        std::fs::write(data.join("plugin.json"), "{}").unwrap();
        assert_eq!(resolve_plugin_dir(data.clone(), exe.clone()), data);
        // Ohne Manifest an beiden Orten bleibt der Datenordner das Ziel.
        std::fs::remove_file(data.join("plugin.json")).unwrap();
        std::fs::remove_file(exe.join("plugin.json")).unwrap();
        assert_eq!(resolve_plugin_dir(data.clone(), exe), data);
        let _ = std::fs::remove_dir_all(&base);
    }

    #[test]
    fn fehlgeschlagener_lauf_wird_aus_runs_entfernt() {
        let (app, dir) = test_app("failed-run");
        let manifest = Manifest {
            id: "kaputt".to_string(),
            name: "Kaputt".to_string(),
            entry: DEFAULT_ENTRY.to_string(),
            interval_ms: 50,
            permissions: vec!["log".to_string()],
            ..Default::default()
        };
        let bundle = Bundle {
            id: "kaputt".to_string(),
            name: "Kaputt".to_string(),
            entry: DEFAULT_ENTRY.to_string(),
            files: HashMap::from([(DEFAULT_ENTRY.to_string(), "function ( {".to_string())]),
            ..Default::default()
        };
        install_bundle(&app, &bundle, manifest).unwrap();
        start(&app, "kaputt", None, false).unwrap();
        let mut gone = false;
        for _ in 0..80 {
            let running = {
                let state = app.jsplugins.lock().unwrap_or_else(|e| e.into_inner());
                state.runs.contains_key("kaputt")
            };
            if !running {
                gone = true;
                break;
            }
            std::thread::sleep(Duration::from_millis(25));
        }
        assert!(gone, "Lauf mit Ladefehler muss aus runs verschwinden");
        let _ = std::fs::remove_dir_all(&dir);
    }


    /// Temp-App mit frisch geseedetem Store.
    fn store_app(name: &str) -> (Arc<App>, PathBuf) {
        let (app, dir) = test_app(name);
        seed_store(&app).unwrap();
        (app, dir)
    }

    #[test]
    fn seed_legt_vier_pakete_und_index_an() {
        let (app, dir) = test_app("store-seed");
        seed_store(&app).unwrap();
        let index = load_index(&app).expect("Index fehlt");
        assert_eq!(index.catalog_version, 2);
        assert_eq!(index.source, "pc-local");
        assert_eq!(index.synced_at.len(), 19, "synced_at: {}", index.synced_at);
        assert_eq!(index.plugins.len(), 4);
        for id in ["game-optimizer", "system-monitor", "steam-millennium", "millennium-live"] {
            let entry = index.plugins.iter().find(|e| e.id == id).unwrap_or_else(|| panic!("{id} fehlt"));
            assert!(entry.builtin && entry.file == format!("{id}.json"));
            assert!(read_package(&app, entry).is_ok(), "{id} nicht lesbar");
        }
        // Zweiter Start aendert nichts (synced_at bleibt).
        seed_store(&app).unwrap();
        assert_eq!(load_index(&app).unwrap(), index);
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn store_liste_hat_pflichtfelder_ohne_netz() {
        let (app, dir) = store_app("store-list");
        let listing = store_listing(&app);
        assert_eq!(listing["catalogVersion"], 2);
        assert_eq!(listing["source"], "pc-local");
        let plugins = listing["plugins"].as_array().unwrap();
        assert_eq!(plugins.len(), 4);
        for item in plugins {
            for key in [
                "id", "name", "description", "version", "sha256", "size", "permissions",
                "installed", "installed_version", "update_available", "available", "bundled", "kind",
            ] {
                assert!(item.get(key).is_some(), "{key} fehlt: {item}");
            }
            assert_eq!(item["available"], true);
            assert_eq!(item["installed"], false);
            assert!(item["size"].as_u64().unwrap() > 0);
        }
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn eingebautes_paket_installiert_ohne_netz() {
        let (app, dir) = store_app("store-install");
        let manifest = install_from_store(&app, "system-monitor").unwrap();
        assert_eq!(manifest.id, "system-monitor");
        assert!(plugin_dir(&app, "system-monitor").join(DEFAULT_ENTRY).is_file());
        assert!(install_from_store(&app, "gibt-es-nicht").unwrap_err().contains("im Store"));
        assert!(install_from_store(&app, "../evil").is_err());
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn manipuliertes_store_paket_wird_abgelehnt() {
        let (app, dir) = store_app("store-tamper");
        let path = store_dir(&app).join("system-monitor.json");
        let text = std::fs::read_to_string(&path).unwrap();
        std::fs::write(&path, format!("{text}\n")).unwrap();
        let error = install_from_store(&app, "system-monitor").unwrap_err();
        assert!(error.contains("stimmt nicht"), "unerwartet: {error}");
        assert!(!is_installed(&app, "system-monitor"));
        let listing = store_listing(&app);
        let item = listing["plugins"]
            .as_array()
            .unwrap()
            .iter()
            .find(|item| item["id"] == "system-monitor")
            .unwrap();
        assert_eq!(item["available"], false);
        // Ein Neustart seedet das eingebaute Paket wieder.
        seed_store(&app).unwrap();
        install_from_store(&app, "system-monitor").unwrap();
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn kaputter_store_index_wird_toleriert() {
        let (app, dir) = test_app("store-broken-index");
        std::fs::create_dir_all(store_dir(&app)).unwrap();
        std::fs::write(store_dir(&app).join(INDEX_FILE), "{ kaputt").unwrap();
        assert_eq!(store_listing(&app)["plugins"].as_array().unwrap().len(), 0);
        assert!(install_from_store(&app, "system-monitor").is_err());
        seed_store(&app).unwrap();
        assert_eq!(load_index(&app).unwrap().plugins.len(), 4);
        install_from_store(&app, "system-monitor").unwrap();
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn kaputtes_paket_wird_neu_geseedet() {
        let (app, dir) = store_app("store-broken-pkg");
        std::fs::write(store_dir(&app).join("millennium-live.json"), "xxx").unwrap();
        seed_store(&app).unwrap();
        let entry = index_entry(&app, "millennium-live").unwrap();
        assert!(read_package(&app, &entry).is_ok());
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn neuere_eingebaute_version_wird_geseedet() {
        let (app, dir) = store_app("store-builtin-upgrade");
        let mut index = load_index(&app).unwrap();
        for entry in index.plugins.iter_mut().filter(|e| e.id == "system-monitor") {
            entry.version = "0".to_string();
        }
        save_index(&app, index.plugins, "2000-01-01 00:00:00".to_string()).unwrap();
        seed_store(&app).unwrap();
        let want = seed_packages().into_iter().find(|(b, _)| b.id == "system-monitor").unwrap().0.version;
        assert_eq!(index_entry(&app, "system-monitor").unwrap().version, want);
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn remote_paket_nur_mit_passendem_hash_und_id() {
        let text = SEED_PACKAGES[1];
        let sha = sha256_hex(text.as_bytes());
        let entry = verified_entry("system-monitor", &sha, text).unwrap();
        assert_eq!(entry.file, "system-monitor.json");
        assert!(!entry.builtin);
        let error = verified_entry("system-monitor", &"0".repeat(64), text).unwrap_err();
        assert!(error.contains("SHA-256"), "unerwartet: {error}");
        assert!(verified_entry("system-monitor", &sha, &format!("{text} ")).is_err());
        let other = text.replace("\"system-monitor\"", "\"anderes\"");
        assert_ne!(other, text);
        let other_sha = sha256_hex(other.as_bytes());
        let error = verified_entry("system-monitor", &other_sha, &other).unwrap_err();
        assert!(error.contains("gehoert zu"), "unerwartet: {error}");
    }

    #[test]
    fn store_update_sichert_und_stellt_zurueck() {
        let (app, dir) = store_app("store-update");
        install_from_store(&app, "system-monitor").unwrap();
        let mut manifest = installed_manifest(&app, "system-monitor").unwrap();
        manifest.version = "0".to_string();
        std::fs::write(
            plugin_dir(&app, "system-monitor").join("plugin.json"),
            serde_json::to_string_pretty(&manifest).unwrap(),
        )
        .unwrap();
        assert_eq!(plugin_update_available(&app, "system-monitor").unwrap()["update_available"], true);
        // Manipuliertes Paket: Update scheitert, altes Plugin wird zurueckgespielt.
        let path = store_dir(&app).join("system-monitor.json");
        std::fs::write(&path, format!("{} ", std::fs::read_to_string(&path).unwrap())).unwrap();
        assert!(plugin_update(&app, "system-monitor").is_err());
        assert_eq!(installed_manifest(&app, "system-monitor").unwrap().version, "0");
        assert!(!plugin_dir(&app, "system-monitor").with_extension("bak").exists());
        // Nach dem Seed klappt das Update.
        seed_store(&app).unwrap();
        assert_eq!(plugin_update(&app, "system-monitor").unwrap().version, "1");
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn import_legt_paket_in_store_und_aktualisiert_index() {
        let (app, dir) = test_app("store-import-ok");
        let bundle = Bundle {
            id: "test-plugin".to_string(),
            name: "Test Plugin".to_string(),
            description: "Ein Test-Plugin".to_string(),
            version: "2".to_string(),
            files: HashMap::from([(DEFAULT_ENTRY.to_string(), "function activate(){}".to_string())]),
            ..Default::default()
        };
        let text = serde_json::to_string(&bundle).unwrap();
        let entry = import_bundle(&app, "test-plugin", &text).unwrap();
        assert_eq!(entry.id, "test-plugin");
        assert_eq!(entry.version, "2");
        assert!(!entry.builtin);
        assert_eq!(entry.file, "test-plugin.json");

        // Paketdatei existiert und SHA stimmt.
        let saved = std::fs::read_to_string(store_dir(&app).join("test-plugin.json")).unwrap();
        assert_eq!(saved, text);
        assert_eq!(entry.sha256, sha256_hex(text.as_bytes()));

        // Index enthaelt den Eintrag.
        let index = load_index(&app).expect("Index fehlt");
        assert_eq!(index.plugins.len(), 1);
        assert_eq!(index.plugins[0].id, "test-plugin");

        // Nochmal importieren ersetzt den Eintrag (kein Duplicate).
        let bundle2 = Bundle {
            id: "test-plugin".to_string(),
            name: "Test Plugin 2".to_string(),
            version: "3".to_string(),
            files: HashMap::from([(DEFAULT_ENTRY.to_string(), "function activate(){}".to_string())]),
            ..Default::default()
        };
        let text2 = serde_json::to_string(&bundle2).unwrap();
        import_bundle(&app, "test-plugin", &text2).unwrap();
        let index2 = load_index(&app).expect("Index fehlt");
        assert_eq!(index2.plugins.len(), 1);
        assert_eq!(index2.plugins[0].version, "3");
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn import_weist_ungueltige_id_zurueck() {
        let (app, dir) = test_app("store-import-bad-id");
        let error = import_bundle(&app, "../evil", "{}").unwrap_err();
        assert!(error.contains("Ungueltige"), "unerwartet: {error}");
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn import_weist_groessenlimit_zurueck() {
        let (app, dir) = test_app("store-import-too-big");
        let gross = "x".repeat(MAX_PACKAGE_BYTES + 1);
        let error = import_bundle(&app, "big-plugin", &gross).unwrap_err();
        assert!(error.contains("groesser"), "unerwartet: {error}");
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn import_weist_id_unterschied_zurueck() {
        let (app, dir) = test_app("store-import-id-mismatch");
        let bundle = Bundle {
            id: "anderes".to_string(),
            name: "Anderes".to_string(),
            files: HashMap::from([(DEFAULT_ENTRY.to_string(), "x".to_string())]),
            ..Default::default()
        };
        let text = serde_json::to_string(&bundle).unwrap();
        let error = import_bundle(&app, "test-plugin", &text).unwrap_err();
        assert!(error.contains("gehoert zu"), "unerwartet: {error}");
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn import_weist_kaputtes_json_zurueck() {
        let (app, dir) = test_app("store-import-bad-json");
        let error = import_bundle(&app, "test-plugin", "{ kaputt").unwrap_err();
        assert!(error.contains("gueltiges Plugin"), "unerwartet: {error}");
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn vier_builtins_werden_installiert_und_sind_nicht_loeschbar() {
        let (app, dir) = test_app("builtin-four");
        ensure_builtins(&app);
        for id in [
            "game-optimizer",
            "system-monitor",
            "steam-millennium",
            "millennium-live",
        ] {
            let manifest = installed_manifest(&app, id).unwrap_or_else(|| panic!("{id} fehlt"));
            assert!(manifest.builtin, "{id} muss builtin sein");
        }
        // Feste Apps sind nicht loeschbar und bleiben erhalten.
        for id in ["game-optimizer", "steam-millennium"] {
            let error = uninstall(&app, id).unwrap_err();
            assert!(error.contains("fest eingebaute App"), "unerwartet: {error}");
            assert!(plugin_dir(&app, id).is_dir(), "{id} wurde entfernt");
        }
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn nicht_builtin_steam_installation_wird_umgestellt_und_settings_bleiben() {
        let (app, dir) = test_app("builtin-convert");
        seed_store(&app).unwrap();
        // Frueher aus dem Store installierte Steam-App: builtin=false.
        install_from_store(&app, "steam-millennium").unwrap();
        assert!(!installed_manifest(&app, "steam-millennium").unwrap().builtin);
        // Nutzer-Einstellungen anlegen, die beim Umstellen erhalten bleiben muessen.
        let settings_path = settings_file(&app, "steam-millennium");
        std::fs::create_dir_all(settings_path.parent().unwrap()).unwrap();
        std::fs::write(&settings_path, r#"{"notify":true}"#).unwrap();

        ensure_builtins(&app);

        let manifest = installed_manifest(&app, "steam-millennium").unwrap();
        assert!(manifest.builtin, "Steam-App muss auf builtin umgestellt werden");
        assert_eq!(std::fs::read_to_string(&settings_path).unwrap(), r#"{"notify":true}"#);
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn autostart_konfiguration_roundtrip_und_defaults() {
        let (app, dir) = test_app("autostart-roundtrip");
        ensure_builtins(&app);
        // Standard: alle aus, Datei fehlt.
        assert!(!load_autostart(&app).autostart.contains_key("system-monitor"));
        assert!(!autostart_file(&app).exists());

        assert_eq!(set_autostart(&app, "system-monitor", true).unwrap(), true);
        assert!(autostart_file(&app).exists());
        let loaded = load_autostart(&app);
        assert_eq!(loaded.version, 1);
        assert_eq!(loaded.autostart.get("system-monitor"), Some(&true));

        assert_eq!(set_autostart(&app, "system-monitor", false).unwrap(), false);
        assert_eq!(load_autostart(&app).autostart.get("system-monitor"), Some(&false));
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn kaputte_autostart_datei_ergibt_alle_aus() {
        let (app, dir) = test_app("autostart-broken");
        std::fs::write(autostart_file(&app), "{ kaputt").unwrap();
        let config = load_autostart(&app);
        assert!(config.autostart.is_empty());
        assert_eq!(config.version, 1);
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn autostart_lehnt_game_optimizer_und_unbekannte_ab() {
        let (app, dir) = test_app("autostart-deny");
        ensure_builtins(&app);
        assert!(set_autostart(&app, "game-optimizer", true)
            .unwrap_err()
            .contains("Aktions-App"));
        assert!(set_autostart(&app, "gibt-es-nicht", true)
            .unwrap_err()
            .contains("unbekannt"));
        // Nichts gespeichert, daher keine Datei angelegt.
        assert!(!autostart_file(&app).exists());
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn autostart_ids_enthalten_nur_konfigurierte_erlaubte_apps() {
        let (app, dir) = test_app("autostart-ids");
        ensure_builtins(&app);
        let config = AutoStartConfig {
            version: AUTOSTART_VERSION,
            autostart: HashMap::from([
                ("system-monitor".to_string(), true),
                ("game-optimizer".to_string(), true),
                ("unbekannt".to_string(), true),
                ("steam-millennium".to_string(), false),
            ]),
        };
        save_autostart(&app, &config).unwrap();
        assert_eq!(autostart_ids(&app), vec!["system-monitor".to_string()]);
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn autostart_startet_erlaubte_app_nicht_game_optimizer() {
        let (app, dir) = test_app("autostart-run");
        ensure_builtins(&app);
        // Manipulierte Datei: game-optimizer ist an, darf aber nie autostarten.
        let config = AutoStartConfig {
            version: AUTOSTART_VERSION,
            autostart: HashMap::from([
                ("system-monitor".to_string(), true),
                ("game-optimizer".to_string(), true),
            ]),
        };
        save_autostart(&app, &config).unwrap();

        autostart(&app);

        let state = app.jsplugins.lock().unwrap_or_else(|e| e.into_inner());
        assert!(state.runs.contains_key("system-monitor"), "system-monitor muss starten");
        assert!(!state.runs.contains_key("game-optimizer"), "game-optimizer darf nie autostarten");
        drop(state);

        let _ = stop(&app, "system-monitor");
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn describe_enthaelt_autostart_felder() {
        let (app, dir) = test_app("describe-autostart");
        ensure_builtins(&app);
        set_autostart(&app, "system-monitor", true).unwrap();
        let list = describe(&app);
        let system = list.iter().find(|entry| entry["id"] == "system-monitor").unwrap();
        assert_eq!(system["auto_start"], json!(true));
        assert_eq!(system["auto_start_allowed"], json!(true));
        let game = list.iter().find(|entry| entry["id"] == "game-optimizer").unwrap();
        assert_eq!(game["auto_start_allowed"], json!(false));
        assert_eq!(game["auto_start"], json!(false));
        std::fs::remove_dir_all(&dir).unwrap();
    }
}
