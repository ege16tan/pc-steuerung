# Plan: PC-Auto-Login via WoL + QR-Code mit Auto-IP/MAC

## Kontext

PC-Steuerung: Rust-Agent (`PC Agent Rust/`) + Android-App (`Android App/`).

Bestehender Stand (aus Code bestätigt):
- `GET /pairing-info` und `GET /pairing-qr.svg` existieren bereits (`src/pairing.rs`, `src/routes.rs:364-398`)
- `src/pairing.rs` hat bereits `lan_ipv4()` und `network_adapters()` (PowerShell `Get-NetIPConfiguration`)
- Android hat QR-Scan (`QrScannerScreen`, `parsePcSetupQr` in `Core.kt`) und Profil-Speicherung (Keystore AES-GCM)
- WoL existiert bereits auf Android (`Wol.kt`) und Agent (`/wake`, `PC_WOL_BROADCAST`)

Der Benutzer möchte zwei Features hinzufügen:

### Feature A: WoL + Auto-Login (Methode C)
Der Android-App soll den PC per WoL wecken, auf Erreichbarkeit warten, dann ein `{"unlock": true, "token": "..."}` an einen lokalen Dienst auf dem PC senden. Der PC bootet → loggt automatisch ein → Startup-Skript prüft den WoL-Flag:
- Ja (von App gesetzt): Desktop bleibt entsperrt
- Kein Signal (normaler Start über Power-Knopf): PC sperrt sich nach ~2 Sekunden selbst

### Feature B: Auto-IP/MAC im QR-Code
Der PowerShell-Befehl `Get-NetAdapter | Where-Object Status -eq "Up" | ForEach-Object { ... }` liefert IPv4 + MAC des aktiven Adapters. Diese Werte sollen automatisch in den QR-Code (`/pairing-qr.svg`) aufgenommen werden, sodass der Android-Setup IP + MAC ohne manuelle Eingabe übernimmt.

## Ziele

| # | Ziel |
|---|------|
| A1 | Rust-Agent: Neuer Endpunkt `POST /unlock` (oder `POST /wake-unlock`) empfängt `{"unlock": true, "token": "..."}` und setzt WoL-Flag im Speicher/Datei |
| A2 | Windows-Startup-Skript (Taskplanung): Beim Login prüfen ob WoL-Flag gesetzt; wenn nicht → `rundll32.exe user32.dll,LockWorkStation` nach 2s |
| A3 | Android-App: Setup/Setup-Screen bietet "PC wecken + entsperren" – sendet WoL, wartet auf `/status`, sendet dann `{"unlock": true}` an den Agenten |
| A4 | Agent-Start/Init: AutoAdminLogon-Registrierung wird nicht vom Agenten geändert (User verwaltet Auto-Login selbst; Agent liefert nur den Flag-Mechanismus) |
| B1 | `GET /pairing-info` ergänzt IP + MAC des aktiven Netzwerk-Adapters (PowerShell-Befehl wie vom Benutzer angegeben) |
| B2 | `GET /pairing-qr.svg` nutzt die ergänzten Werte automatisch (keine manuelle IP/MAC-Eingabe mehr nötig beim Setup) |

## Entscheidungen (binding)

| # | Entscheidung | Begründung |
|---|-------------|------------|
| W1 | Methode C (permanent Auto-Login + Lock-Skript mit WoL-Flag) | Einfachste Umsetzung, kein Windows Credential Provider in C++ nötig |
| W2 | WoL-Flag als einfache Datei im Datenordner (`<Datenordner>\wol-flag.json`) mit Zeitstempel | Einfach, lesbar für Startup-Skript, kein Registry-Änderungsrecht nötig |
| W3 | `POST /unlock` benötigt `X-PC-Steuerung: 1` Header (CSRF-Schutz für localhost) | Konsistenz mit anderen schreibenden Endpunkten |
| W4 | Auto-IP/MAC nur für aktive Adapter (Status "Up") vom PowerShell-Befehl | Vermeidet veraltete/loopback-Adressen im QR-Code |
| W5 | QR-Code behält manuelle Überschreibung bei (falls Auto-Erkennung fehlschlägt) | Fallback für ungewöhnliche Netzwerke |

## Offene Fragen (vor Implementierung klären)

1. **Token für `/unlock`**: Soll der Existing `PC_AGENT_TOKEN`/`X-Token` Fallback wiederverwendet werden, oder neuer Endpunkt ohne Auth (nur `X-PC-Steuerung`)?
2. **Startup-Skript-Speicherort**: `scripts/` im Repo oder direkt vom Agenten bei Erststart geschrieben in Datenordner?
3. **Windows Taskplanung**: Soll der Agent den Startup-Task selbst registrieren, oder liest der User das Skript manuell ein?
4. **QoS**: Wie lange wartet die App auf PC-Erreichbarkeit nach WoL (z. B. 60s Timeout)?

## Umsetzung (Reihenfolge)

### Phase 1: Agent-Seite (WoL-Flag + Unlock-Endpunkt)
1. `src/app.rs`: `WolFlag`-Struktur + Speicher im Datenordner (`wol-flag.json`), `set_wol_flag(token, timestamp)`, `check_and_clear_wol_flag()`
2. `src/routes.rs`: `POST /unlock` Endpunkt (CSRF-Header prüfen, Flag setzen, sofort 200 zurück)
3. `src/pairing.rs`: `GET /pairing-info` um IP + MAC des aktiven Adapters ergänzen (PowerShell-Befehl)
4. `src/main.rs`: Route registrieren

### Phase 2: Windows-Startup-Skript
5. Skript `scripts/wol-auto-login.ps1`: Beim Login ausführen, `wol-flag.json` prüfen (Zeitstempel < 5 Min. alt?), wenn nicht → `Start-Sleep -Seconds 2; rundll32.exe user32.dll,LockWorkStation`
6. Doku: Taskplanung-Eintrag für User beschreiben (oder Agent registriert Task automatisch)

### Phase 3: Android-App
7. Setup-Screen: Button "PC wecken + entsperren" → sendet WoL (`Wol.kt`), pollt `/status` bis erreichbar, sendet `POST /unlock` mit Token
8. Optional: QR-Code-Setup nutzt jetzt automatisch IP + MAC aus `/pairing-info`

### Phase 4: Tests & Validierung
9. `cargo build --release`, `cargo test`, `cargo clippy -- -D warnings`
10. Manuell: WoL senden, PC bootet, Auto-Login, Sperre bei normalem Start ohne Flag

## Risiken & Abhängigkeiten

| Risiko | Auswirkung | Gegenmaßnahme |
|--------|-----------|---------------|
| Auto-Login Registry (AutoAdminLogon) muss vom User selbst gesetzt werden | Agent kann das nicht sicher automatisieren | Doku: User setzt Auto-Login selbst; Agent liefert nur Flag-Mechanismus |
| Startup-Skript sperrt PC auch bei geplantem Neustart (Update) | Unerwünschte Sperre | Flag-Zeitstempel < 5 Min. prüfen; Task-Name eindeutig |
| Netzwerk nicht sofort bereit nach WoL | Unlock-Command geht fehl | App wartet mit Retry (z. B. 30s, alle 2s) |
| PowerShell-Befehl auf manchen Systemen ohne Ausgabe | QR-Code ohne IP/MAC | Fallback auf manuelle Eingabe (bereits vorhanden) |

## Validierung

- `cargo build --release` → `target/release/pc-agent.exe`
- `cargo test` (alle Tests grün)
- `cargo clippy -- -D warnings` (sauber)
- Manuell: WoL → PC erreichbar → `/unlock` → Auto-Login bleibt; normaler Start ohne Flag → Sperre nach 2s
- QR-Code enthält automatisch erkannte IP + MAC

## Plan-Datei

`.kilo/plans/1795718749755-android-einstellungen-neu-ordnen-plan.md` (bestehend, wird um diese Features ergänzt) oder neuer Plan für WoL+Auto-Login