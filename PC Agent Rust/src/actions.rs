//! Gemeinsame Ausfuehrung der PC-Aktionen (Phase 4).
//!
//! HTTP-Endpunkte, Routinen und Plugins nutzen dieselben Funktionen. Dadurch
//! verhalten sich Journal und `pending_*` in allen Faellen identisch – es gibt
//! nur eine Stelle, an der `shutdown`/`powercfg` aufgerufen wird.
//!
//! Jede Aktion hat eine synchrone Variante (`*_sync`) und eine async-Huelle,
//! die den Befehl auf einen Blocking-Thread legt.

use crate::app::{now_epoch, App};
use crate::commands::{
    active_plan_guid, extract_guid, invalidate_active_plan_cache, resolve_plan_guid, run,
    run_powercfg, validate_plan_name, PowerPlanInfo, PLANS,
};
use crate::journal::log_event;
use crate::routines::RoutineAction;

/// Ist der Plan-Name bekannt (`high`/`balanced`/`saver`)?
pub fn plan_known(name: &str) -> bool {
    PLANS.iter().any(|(key, _)| *key == name)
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
    let delay_text = delay.to_string();
    let (code, out) = run(&["shutdown", "/s", "/t", &delay_text]);
    finish_shutdown(app, code, &out, delay)
}

/// Herunterfahren planen, async (Befehl auf einem Blocking-Thread).
pub async fn perform_shutdown(app: &App, delay: u32) -> Result<String, String> {
    let delay_text = delay.to_string();
    let (code, out) = tokio::task::spawn_blocking(move || run(&["shutdown", "/s", "/t", &delay_text]))
    .await
    .unwrap_or((-1, String::new()));
    finish_shutdown(app, code, &out, delay)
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
    let (code, out) = run(&["shutdown", "/h"]);
    finish_hibernate(app, code, &out)
}

/// Ruhezustand, async.
pub async fn perform_hibernate(app: &App) -> Result<String, String> {
    let (code, out) = tokio::task::spawn_blocking(move || run(&["shutdown", "/h"]))
        .await
        .unwrap_or((-1, String::new()));
    finish_hibernate(app, code, &out)
}

/// Gemeinsamer Abschluss eines Energieplan-Wechsels.
fn finish_power_plan(app: &App, name: &str, code: i32, out: &str) -> Result<String, String> {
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
    // Der aktive Plan hat sich geaendert: /status darf nicht den alten Cache liefern.
    invalidate_active_plan_cache();
    Ok(out.to_string())
}

/// Energieplan wechseln (`powercfg /setactive`), synchron.
pub fn power_plan_sync(app: &App, name: &str) -> Result<String, String> {
    let Some(plan_guid) = resolve_plan_guid(name) else {
        return Err("Ungueltiger Energieplan".to_string());
    };
    let (code, out) = run_powercfg(&["/setactive", &plan_guid]);
    finish_power_plan(app, name, code, &out)
}

/// Energieplan wechseln, async.
pub async fn perform_power_plan(app: &App, name: &str) -> Result<String, String> {
    let Some(plan_guid) = resolve_plan_guid(name) else {
        return Err("Ungueltiger Energieplan".to_string());
    };
    let (code, out) = tokio::task::spawn_blocking(move || run_powercfg(&["/setactive", &plan_guid]))
        .await
        .unwrap_or((-1, String::new()));
    finish_power_plan(app, name, code, &out)
}

/// Fehlermeldung von powercfg mit Kontext (Ausgabe kann leer sein).
fn powercfg_problem(context: &str, out: &str) -> String {
    let detail = out.trim();
    if detail.is_empty() {
        context.to_string()
    } else {
        format!("{context}: {detail}")
    }
}

/// Eigener Energieplan: Kopie eines Basisplans anlegen, benennen und aktivieren.
/// `base` ist `high`/`balanced`/`saver`, eine GUID oder leer (= aktiver Plan).
pub fn create_power_plan_sync(
    app: &App,
    name: &str,
    base: &str,
) -> Result<PowerPlanInfo, String> {
    let name = validate_plan_name(name)?;
    let previous_guid = active_plan_guid();
    let base_guid = if base.trim().is_empty() {
        previous_guid
            .clone()
            .ok_or_else(|| "Aktiver Energieplan nicht lesbar".to_string())?
    } else {
        resolve_plan_guid(base).ok_or_else(|| "Ungueltiger Basisplan".to_string())?
    };

    let (code, out) = run_powercfg(&["/duplicatescheme", &base_guid]);
    if code != 0 {
        return Err(powercfg_problem(
            "Energieplan konnte nicht erstellt werden",
            &out,
        ));
    }
    let Some(new_guid) = extract_guid(&out) else {
        return Err("Windows hat keine neue Plan-GUID geliefert".to_string());
    };

    let (code, out) = run_powercfg(&["/changename", &new_guid, &name]);
    if code != 0 {
        // Kopie nicht unbenannt stehen lassen: zuerst den vorherigen Plan
        // aktivieren, dann die Kopie entfernen.
        if let Some(previous) = previous_guid.as_deref() {
            let _ = run_powercfg(&["/setactive", previous]);
        }
        let _ = run_powercfg(&["/delete", &new_guid]);
        return Err(powercfg_problem(
            "Energieplan konnte nicht benannt werden",
            &out,
        ));
    }

    let (code, out) = run_powercfg(&["/setactive", &new_guid]);
    if code != 0 {
        return Err(powercfg_problem(
            "Energieplan wurde erstellt, konnte aber nicht aktiviert werden",
            &out,
        ));
    }

    invalidate_active_plan_cache();
    {
        let mut guard = app.inner.lock().unwrap_or_else(|e| e.into_inner());
        log_event(app, &mut guard, "power-plan", &format!("{name} erstellt"), true);
    }
    Ok(PowerPlanInfo {
        guid: new_guid,
        name,
        key: String::new(),
        active: true,
        custom: true,
    })
}

/// Hebt einen laufenden Abbruch auf (`shutdown /a`), synchron.
pub fn abort_sync(app: &App) -> Result<String, String> {
    let (code, out) = run(&["shutdown", "/a"]);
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
