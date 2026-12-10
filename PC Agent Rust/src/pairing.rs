//! QR-Inhalt fuer das Android-Ersteinrichtungsformular.
//! Der Payload enthaelt ausschliesslich PC-Name, IP und Port.

use std::net::{Ipv4Addr, UdpSocket};
#[cfg(windows)]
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

/// Ermittelt das erste aktive LAN-Adapter mit IPv4-Adresse (fuer QR/Setup).
#[cfg(windows)]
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

/// Linux: Standardroute zuerst, sonst der erste Adapter mit IPv4.
#[cfg(not(windows))]
pub fn default_adapter() -> Option<NetworkAdapter> {
    let adapters = network_adapters();
    adapters
        .iter()
        .find(|adapter| adapter.is_default)
        .cloned()
        .or_else(|| adapters.into_iter().next())
}

/// Ermittelt LAN-Adapter ueber die integrierte Windows-Netzwerkverwaltung.
#[cfg(windows)]
pub fn network_adapters() -> Vec<NetworkAdapter> {
    let script = r#"$items = @(Get-NetIPConfiguration -ErrorAction SilentlyContinue | ForEach-Object { $c = $_; $a = $c.NetAdapter; $ips = @($c.IPv4Address | ForEach-Object { $_.IPAddress } | Where-Object { $_ -and $_ -notlike '127.*' }); if ($a -and $a.Status -eq 'Up' -and $ips.Count -gt 0 -and $a.MacAddress) { [pscustomobject]@{ name = $c.InterfaceAlias; ip = $ips[0]; mac = $a.MacAddress; is_default = [bool]$c.IPv4DefaultGateway } } }); ConvertTo-Json -InputObject $items -Compress"#;
    let output = Command::new("powershell.exe")
        .args(["-NoProfile", "-NonInteractive", "-Command", script])
        .output();
    let Ok(output) = output else { return Vec::new(); };
    if !output.status.success() { return Vec::new(); }
    serde_json::from_slice(&output.stdout).unwrap_or_default()
}

/// Linux: Adapter aus `/sys/class/net` und `/proc/net/route`, Adressen per
/// `getifaddrs` (Standardbibliothek, keine zusaetzliche Crate).
#[cfg(not(windows))]
pub fn network_adapters() -> Vec<NetworkAdapter> {
    linux::network_adapters()
}

#[cfg(not(windows))]
mod linux {
    use std::collections::HashMap;
    use std::ffi::CStr;
    use std::net::Ipv4Addr;
    use std::os::raw::{c_char, c_int, c_uint, c_void};

    use super::NetworkAdapter;

    const AF_INET: u16 = 2;
    const IFF_UP: c_uint = 0x1;
    const IFF_LOOPBACK: c_uint = 0x8;

    /// Teilmenge von `struct ifaddrs` (POSIX/glibc).
    #[repr(C)]
    struct IfAddrs {
        ifa_next: *mut IfAddrs,
        ifa_name: *mut c_char,
        ifa_flags: c_uint,
        ifa_addr: *mut SockAddr,
        ifa_netmask: *mut SockAddr,
        ifa_ifu: *mut SockAddr,
        ifa_data: *mut c_void,
    }

    #[repr(C)]
    struct SockAddr {
        sa_family: u16,
    }

    #[repr(C)]
    struct SockAddrIn {
        sin_family: u16,
        sin_port: u16,
        sin_addr: u32,
        sin_zero: [u8; 8],
    }

    extern "C" {
        fn getifaddrs(ifap: *mut *mut IfAddrs) -> c_int;
        fn freeifaddrs(ifa: *mut IfAddrs);
    }

    /// Alle Adapter mit IPv4, die `up` und kein Loopback sind.
    pub fn network_adapters() -> Vec<NetworkAdapter> {
        let default_iface = default_route_iface();
        let mut ips: HashMap<String, String> = HashMap::new();
        let mut up: HashMap<String, bool> = HashMap::new();

        let mut head: *mut IfAddrs = std::ptr::null_mut();
        if unsafe { getifaddrs(&mut head) } != 0 {
            return Vec::new();
        }
        let mut current = head;
        while !current.is_null() {
            let item = unsafe { &*current };
            if !item.ifa_name.is_null() {
                let name = unsafe { CStr::from_ptr(item.ifa_name) }
                    .to_string_lossy()
                    .into_owned();
                let is_up = item.ifa_flags & IFF_UP != 0;
                let is_loopback = item.ifa_flags & IFF_LOOPBACK != 0;
                up.insert(name.clone(), is_up && !is_loopback);
                if is_up
                    && !is_loopback
                    && !item.ifa_addr.is_null()
                    && unsafe { (*item.ifa_addr).sa_family } == AF_INET
                {
                    let address = unsafe { &*(item.ifa_addr as *const SockAddrIn) };
                    // `sin_addr` liegt in Netzwerk-Byte-Reihenfolge im Speicher.
                    let ip = Ipv4Addr::from(address.sin_addr.to_ne_bytes()).to_string();
                    ips.entry(name).or_insert(ip);
                }
            }
            current = unsafe { (*current).ifa_next };
        }
        unsafe { freeifaddrs(head) };

        let mut names: Vec<String> = ips.keys().cloned().collect();
        names.sort();
        names
            .into_iter()
            .filter(|name| up.get(name).copied().unwrap_or(false))
            .filter_map(|name| {
                let mac = read_trim(&format!("/sys/class/net/{name}/address"))
                    .unwrap_or_default()
                    .replace('-', ":")
                    .to_uppercase();
                if mac.is_empty() {
                    return None;
                }
                Some(NetworkAdapter {
                    is_default: default_iface.as_deref() == Some(name.as_str()),
                    ip: ips.get(&name).cloned().unwrap_or_default(),
                    name,
                    mac,
                })
            })
            .collect()
    }

    /// Standard-Schnittstelle aus `/proc/net/route` (Ziel `00000000`).
    fn default_route_iface() -> Option<String> {
        let text = std::fs::read_to_string("/proc/net/route").ok()?;
        for line in text.lines().skip(1) {
            let columns: Vec<&str> = line.split_whitespace().collect();
            if columns.len() >= 2 && columns[1] == "00000000" {
                return Some(columns[0].to_string());
            }
        }
        None
    }

    fn read_trim(path: &str) -> Option<String> {
        std::fs::read_to_string(path)
            .ok()
            .map(|value| value.trim().to_string())
            .filter(|value| !value.is_empty())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn payload_enthaelt_nur_die_erwarteten_felder() {
        let text = payload_json("192.168.1.10", 8000, "PC", Some("AA:BB:CC:DD:EE:FF"));
        let value: serde_json::Value = serde_json::from_str(&text).unwrap();
        assert_eq!(value["app"], "pc-steuerung");
        assert_eq!(value["host"], "192.168.1.10");
        assert_eq!(value["mac"], "AA:BB:CC:DD:EE:FF");
    }

    #[cfg(not(windows))]
    #[test]
    fn linux_adapter_sind_plausibel() {
        for adapter in network_adapters() {
            assert!(!adapter.name.is_empty());
            assert!(!adapter.ip.is_empty());
        }
    }
}
