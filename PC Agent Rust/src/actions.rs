//! Gemeinsame Ausfuehrung der PC-Aktionen (Phase 4).
//!
//! HTTP-Endpunkte, Routinen und Plugins nutzen dieselben Funktionen. Dadurch
//! verhalten sich Simulation, Journal und `pending_*` in allen Faellen
//! identisch – es gibt nur eine Stelle, an der `shutdown`/`powercfg`
//! aufgerufen wird.
//!
//! Jede Aktion hat eine synchrone Variante (`*_sync`) und eine async-Huelle,
//! die den Befehl auf einen Blocking-Thread legt.

use std::time::{SystemTime, UNIX_EPOCH};

use crate::app::App;
use crate::platform;
use crate::journal::log_event;
use crate::routines::RoutineAction;

/// Aktueller Unix-Zeitpunkt in Sekunden (wie `time.time()`).
fn now_epoch() -> f64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_secs_f64()
}

fn simulate(app: &App) -> bool {
    app.inner.lock().unwrap_or_else(|e| e.into_inner()).simulate
}

/// Ist der Plan-Name bekannt (`high`/`balanced`/`saver`)?
pub fn plan_known(name: &str) -> bool {
    platform::plan_known(name)
}

/// Gemeinsamer Abschluss eines Herunterfahrens (Journal + `pending_*`).
fn finish_shutdown(app: &App, code: i32, out: &str, delay: u32) -> Result<String, String> {
    let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
    if code != 0 {
        let problem = if out.is_empty() { "Fehler".to_string() } else { out.to_string() };
        log_event(app, &mut guard, "shutdown", &problem, false);
        return Err(if out.is_empty() {
            "shutdown fehlgeschlagen".to_string()
        } else {
            out.to_string()
        });
    }
    guard.pending_at = Some(now_epoch() + delay as f64);
    guard.pending_seconds = delay as i64;
    let info = if delay == 0 {
        "sofort".to_string()
    } else {
        format!("in {delay}s")
    };
    log_event(app, &mut guard, "shutdown", &info, true);
    Ok(if out.is_empty() {
        format!("Herunterfahren in {delay}s")
    } else {
        out.to_string()
    })
}

/// Herunterfahren planen (`shutdown /s /t`), synchron.
pub fn shutdown_sync(app: &App, delay: u32) -> Result<String, String> {
    let simulate = simulate(app);
    let (code, out, effective) = platform::shutdown(delay, simulate);
    finish_shutdown(app, code, &out, effective)
}

/// Herunterfahren planen, async (Befehl auf einem Blocking-Thread).
pub async fn perform_shutdown(app: &App, delay: u32) -> Result<String, String> {
    let simulate = simulate(app);
    let (code, out, effective) =
        tokio::task::spawn_blocking(move || platform::shutdown(delay, simulate))
            .await
            .unwrap_or((-1, String::new(), delay));
    finish_shutdown(app, code, &out, effective)
}

/// Gemeinsamer Abschluss eines Ruhezustands.
fn finish_hibernate(app: &App, code: i32, out: &str) -> Result<String, String> {
    let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
    let state_text = if out.is_empty() { "Ruhezustand".to_string() } else { out.to_string() };
    log_event(app, &mut guard, "hibernate", &state_text, code == 0);
    if code != 0 {
        return Err(if out.is_empty() {
            "Ruhezustand fehlgeschlagen".to_string()
        } else {
            out.to_string()
        });
    }
    Ok(if out.is_empty() { "Ruhezustand".to_string() } else { out.to_string() })
}

/// Ruhezustand (`shutdown /h`), synchron.
pub fn hibernate_sync(app: &App) -> Result<String, String> {
    let simulate = simulate(app);
    let (code, out) = platform::hibernate(simulate);
    finish_hibernate(app, code, &out)
}

/// Ruhezustand, async.
pub async fn perform_hibernate(app: &App) -> Result<String, String> {
    let simulate = simulate(app);
    let (code, out) = tokio::task::spawn_blocking(move || platform::hibernate(simulate))
        .await
        .unwrap_or((-1, String::new()));
    finish_hibernate(app, code, &out)
}

/// Gemeinsamer Abschluss eines Energieplan-Wechsels.
fn finish_power_plan(app: &App, name: &str, code: i32, out: &str) -> Result<String, String> {
    // Vorher lesen: `simulate` sperrt den Zustand, der Guard muss erst danach kommen.
    let simulate = simulate(app);
    let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
    log_event(
        app,
        &mut guard,
        "power-plan",
        format!("{name} {out}").trim(),
        code == 0,
    );
    if code != 0 {
        return Err(if out.is_empty() {
            "powercfg fehlgeschlagen".to_string()
        } else {
            out.to_string()
        });
    }
    if simulate {
        guard.sim_plan = Some(name.to_string());
    }
    Ok(out.to_string())
}

/// Energieplan wechseln (`powercfg /setactive`), synchron.
pub fn power_plan_sync(app: &App, name: &str) -> Result<String, String> {
    let simulate = simulate(app);
    let Some((code, out)) = platform::set_power_plan(name, simulate) else {
        return Err("Ungueltiger Energieplan".to_string());
    };
    finish_power_plan(app, name, code, &out)
}

/// Energieplan wechseln, async.
pub async fn perform_power_plan(app: &App, name: &str) -> Result<String, String> {
    let simulate = simulate(app);
    let plan = name.to_string();
    let (code, out) = tokio::task::spawn_blocking(move || platform::set_power_plan(&plan, simulate))
        .await
        .ok()
        .flatten()
        .unwrap_or((-1, String::new()));
    finish_power_plan(app, name, code, &out)
}

/// Hebt einen laufenden Abbruch auf (`shutdown /a`), synchron.
pub fn abort_sync(app: &App) -> Result<String, String> {
    let simulate = simulate(app);
    let (code, out) = platform::abort_shutdown(simulate);
    {
        let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
        log_event(app, &mut guard, "abort", "Abbruch gesendet", code == 0);
        if code == 0 {
            guard.pending_at = None;
            guard.pending_seconds = 0;
        }
    }
    if code == 0 {
        Ok("Abgebrochen".to_string())
    } else {
        Err(if out.is_empty() { "Abbruch fehlgeschlagen".to_string() } else { out })
    }
}

/// Eine Routine-Aktion ausfuehren, async.
pub async fn perform(app: &App, action: &RoutineAction) -> Result<String, String> {
    match action.kind.as_str() {
        "shutdown" => perform_shutdown(app, action.delay).await,
        "hibernate" => perform_hibernate(app).await,
        "power_plan" => perform_power_plan(app, &action.plan).await,
        other => Err(format!("Unbekannte Aktion '{other}'")),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn bekannte_plaene_werden_erkannt() {
        assert!(plan_known("high"));
        assert!(plan_known("balanced"));
        assert!(plan_known("saver"));
        assert!(!plan_known("turbo"));
        assert!(!plan_known(""));
    }
}
