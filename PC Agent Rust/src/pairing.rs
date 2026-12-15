//! QR-Inhalte fuer das Android-Ersteinrichtungsformular.
//! `payload_json` (Version 1) enthaelt ausschliesslich PC-Name, IP, Port und
//! optional die WoL-MAC. `login_payload_json` (Version 2) kann zusaetzlich
//! Benutzer und Passwort fuer die "easy login"-Anmeldung enthalten; dieser
//! Payload wird nur auf ausdrueckliche Admin-Anfrage erzeugt und nie in der
//! unauthentifizierten Discovery (`/pairing-info`, `/pairing-qr.svg`) verwendet.

use std::net::{Ipv4Addr, UdpSocket};
use std::process::Command;
use serde::Deserialize;

#[derive(Clone, Debug, Deserialize, serde::Serialize)]
pub struct NetworkAdapter {
    pub name: String,
    pub ip: String,
    pub mac: String,
    pub is_default: bool,
}

/// Ermittelt die IPv4-Adresse der Standardroute, ohne ein Paket zu senden.
pub fn lan_ipv4() -> Option<String> {
    let socket = UdpSocket::bind((Ipv4Addr::UNSPECIFIED, 0)).ok()?;
    socket.connect((Ipv4Addr::new(8, 8, 8, 8), 80)).ok()?;
    match socket.local_addr().ok()?.ip() {
        std::net::IpAddr::V4(address) if !address.is_loopback() => Some(address.to_string()),
        _ => None,
    }
}

pub fn payload_json(host: &str, port: u16, name: &str, mac: Option<&str>) -> String {
    let mut payload = serde_json::json!({
        "app": "pc-steuerung",
        "version": 1,
        "host": host,
        "port": port,
        "name": name,
    });
    if let Some(mac) = mac { payload["mac"] = serde_json::Value::String(mac.to_string()); }
    payload.to_string()
}

/// Version 2 = Login-QR: wie `payload_json`, zusaetzlich optional `user` und
/// `password`. Alle Textfelder werden getrimmt; leere Werte (auch nur
/// Leerzeichen) werden weggelassen, damit z. B. die Ersteinrichtung ohne
/// Passwort einen QR-Code ohne `user`/`password` erhaelt.
pub fn login_payload_json(
    host: &str,
    port: u16,
    name: &str,
    mac: Option<&str>,
    user: &str,
    password: &str,
) -> String {
    let mut payload = serde_json::json!({
        "app": "pc-steuerung",
        "version": 2,
        "host": host.trim(),
        "port": port,
        "name": name.trim(),
    });
    if let Some(mac) = mac.map(str::trim).filter(|value| !value.is_empty()) {
        payload["mac"] = serde_json::Value::String(mac.to_string());
    }
    let user = user.trim();
    if !user.is_empty() {
        payload["user"] = serde_json::Value::String(user.to_string());
    }
    let password = password.trim();
    if !password.is_empty() {
        payload["password"] = serde_json::Value::String(password.to_string());
    }
    payload.to_string()
}

/// Ermittelt das erste aktive LAN-Adapter mit IPv4-Adresse (fuer QR/Setup).
/// Nutzt `Get-NetAdapter` (wie vom Benutzer vorgegeben) statt `Get-NetIPConfiguration`.
#[allow(dead_code)]
pub fn default_adapter() -> Option<NetworkAdapter> {
    let script = r#"$items = @(Get-NetAdapter | Where-Object Status -eq "Up" | ForEach-Object { $ips = @(Get-NetIPAddress -InterfaceIndex $_.ifIndex -AddressFamily IPv4 -ErrorAction SilentlyContinue); if ($ips.Count -gt 0) { [pscustomobject]@{ name = $_.InterfaceAlias; ip = $ips[0].IPAddress; mac = $_.MacAddress; is_default = [bool]$true } } }); ConvertTo-Json -InputObject $items -Compress"#;
    let output = Command::new("powershell.exe")
        .args(["-NoProfile", "-NonInteractive", "-Command", script])
        .output();
    let Ok(output) = output else { return None; };
    if !output.status.success() { return None; }
    let adapters: Vec<NetworkAdapter> = serde_json::from_slice(&output.stdout).unwrap_or_default();
    adapters.into_iter().next()
}

/// Ermittelt LAN-Adapter über die integrierte Windows-Netzwerkverwaltung.
pub fn network_adapters() -> Vec<NetworkAdapter> {
    let script = r#"$items = @(Get-NetIPConfiguration -ErrorAction SilentlyContinue | ForEach-Object { $c = $_; $a = $c.NetAdapter; $ips = @($c.IPv4Address | ForEach-Object { $_.IPAddress } | Where-Object { $_ -and $_ -notlike '127.*' }); if ($a -and $a.Status -eq 'Up' -and $ips.Count -gt 0 -and $a.MacAddress) { [pscustomobject]@{ name = $c.InterfaceAlias; ip = $ips[0]; mac = $a.MacAddress; is_default = [bool]$c.IPv4DefaultGateway } } }); ConvertTo-Json -InputObject $items -Compress"#;
    let output = Command::new("powershell.exe")
        .args(["-NoProfile", "-NonInteractive", "-Command", script])
        .output();
    let Ok(output) = output else { return Vec::new(); };
    if !output.status.success() { return Vec::new(); }
    serde_json::from_slice(&output.stdout).unwrap_or_default()
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::Value;

    fn parse(raw: &str) -> Value {
        serde_json::from_str(raw).expect("Payload ist gueltiges JSON")
    }

    #[test]
    fn setup_payload_bleibt_version_1_ohne_zugangsdaten() {
        let value = parse(&payload_json("192.168.1.20", 8000, "Wohnzimmer-PC", Some("AA:BB:CC:DD:EE:FF")));
        assert_eq!(value["app"], "pc-steuerung");
        assert_eq!(value["version"], 1);
        assert_eq!(value["host"], "192.168.1.20");
        assert_eq!(value["port"], 8000);
        assert_eq!(value["name"], "Wohnzimmer-PC");
        assert_eq!(value["mac"], "AA:BB:CC:DD:EE:FF");
        assert!(value.get("user").is_none());
        assert!(value.get("password").is_none());
    }

    #[test]
    fn login_payload_version_2_ohne_zugangsdaten() {
        let value = parse(&login_payload_json("192.168.1.20", 8000, "Wohnzimmer-PC", None, "", ""));
        assert_eq!(value["app"], "pc-steuerung");
        assert_eq!(value["version"], 2);
        assert_eq!(value["host"], "192.168.1.20");
        assert_eq!(value["port"], 8000);
        assert_eq!(value["name"], "Wohnzimmer-PC");
        assert!(value.get("mac").is_none());
        assert!(value.get("user").is_none());
        assert!(value.get("password").is_none());
    }

    #[test]
    fn login_payload_version_2_mit_benutzer_und_passwort() {
        let value = parse(&login_payload_json(
            "192.168.1.20",
            8000,
            "Wohnzimmer-PC",
            Some("AA:BB:CC:DD:EE:FF"),
            "admin",
            "Geheim123!",
        ));
        assert_eq!(value["version"], 2);
        assert_eq!(value["mac"], "AA:BB:CC:DD:EE:FF");
        assert_eq!(value["user"], "admin");
        assert_eq!(value["password"], "Geheim123!");
    }

    #[test]
    fn login_payload_trimmt_und_laesst_leere_felder_weg() {
        let value = parse(&login_payload_json(
            " 192.168.1.20 ",
            8000,
            " Wohnzimmer-PC ",
            Some("  AA:BB:CC:DD:EE:FF  "),
            "  admin  ",
            "   ",
        ));
        assert_eq!(value["host"], "192.168.1.20");
        assert_eq!(value["name"], "Wohnzimmer-PC");
        assert_eq!(value["mac"], "AA:BB:CC:DD:EE:FF");
        assert_eq!(value["user"], "admin");
        assert!(value.get("password").is_none());

        let value = parse(&login_payload_json("192.168.1.20", 8000, "PC", Some("  "), "   ", " Geheim "));
        assert_eq!(value["version"], 2);
        assert!(value.get("mac").is_none());
        assert!(value.get("user").is_none());
        assert_eq!(value["password"], "Geheim");
    }

    #[test]
    fn login_payload_escaped_sonderzeichen_als_gueltiges_json() {
        let password = "pa\"ss\\wort";
        let value = parse(&login_payload_json("192.168.1.20", 8000, "PC", None, "admin", password));
        assert_eq!(value["password"], password);
    }
}
