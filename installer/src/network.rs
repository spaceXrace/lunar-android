use std::fmt;
use std::net::{IpAddr, Ipv4Addr, TcpStream, ToSocketAddrs};
use std::str::FromStr;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{mpsc, Arc};
use std::time::Duration;

use serde::Serialize;

use crate::constants::DEFAULT_ADB_PORT;

#[derive(Clone, Debug, Serialize)]
pub struct InterfaceInfo {
    pub name: String,
    pub address: String,
}

#[derive(Clone, Debug, Serialize)]
pub struct ScanResult {
    pub interfaces: Vec<InterfaceInfo>,
    pub hosts: Vec<String>,
    pub scanned: usize,
    pub saved_host: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ParsedTarget {
    pub host: String,
    pub port: u16,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TargetError(pub String);

impl fmt::Display for TargetError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.0)
    }
}

impl std::error::Error for TargetError {}

pub fn parse_target(input: &str) -> Result<ParsedTarget, TargetError> {
    let trimmed = input.trim();
    if trimmed.is_empty() {
        return Err(TargetError("Enter your TV box's IP address.".to_string()));
    }
    let mut host = trimmed.to_string();
    let mut port = DEFAULT_ADB_PORT;
    if let Some((left, right)) = trimmed.rsplit_once(':') {
        if !left.is_empty() && !right.is_empty() && right.chars().all(|c| c.is_ascii_digit()) {
            // Only treat this as host:port when it isn't a bare IPv6 address.
            if !left.contains(':') || left.starts_with('[') {
                port = right
                    .parse::<u16>()
                    .ok()
                    .filter(|value| *value > 0)
                    .ok_or_else(|| {
                        TargetError("That port number isn't valid (use 1–65535).".to_string())
                    })?;
                host = left.to_string();
            }
        }
    }
    if host.starts_with('[') && host.ends_with(']') {
        host = host[1..host.len() - 1].to_string();
    }

    let is_ip = IpAddr::from_str(&host).is_ok();
    let looks_like_ipv4 = host.contains('.')
        && host
            .split('.')
            .all(|part| !part.is_empty() && part.chars().all(|c| c.is_ascii_digit()));
    let is_hostname = !is_ip
        && !looks_like_ipv4
        && host.len() <= 253
        && host.split('.').all(|label| {
            !label.is_empty()
                && label.len() <= 63
                && label.chars().all(|c| c.is_ascii_alphanumeric() || c == '-')
                && !label.starts_with('-')
                && !label.ends_with('-')
        });
    if !is_ip && !is_hostname {
        return Err(TargetError(
            "That doesn't look like an IP address or hostname. Try something like 192.168.1.42."
                .to_string(),
        ));
    }
    Ok(ParsedTarget { host, port })
}

const VIRTUAL_INTERFACE: &[&str] = &[
    "lo",
    "docker",
    "br-",
    "veth",
    "virbr",
    "vmnet",
    "vboxnet",
    "tailscale",
    "zt",
    "utun",
    "tun",
    "tap",
    "wg",
    "ham",
    "nordlynx",
    "ppp",
];

fn is_virtual_interface(name: &str) -> bool {
    let lower = name.to_ascii_lowercase();
    VIRTUAL_INTERFACE
        .iter()
        .any(|prefix| lower.starts_with(prefix))
}

pub fn local_interfaces() -> Vec<(InterfaceInfo, Ipv4Addr, Ipv4Addr)> {
    let Ok(ifaces) = if_addrs::get_if_addrs() else {
        return Vec::new();
    };
    let mut result = Vec::new();
    let mut seen = std::collections::HashSet::new();
    for iface in ifaces {
        let if_addrs::IfAddr::V4(v4) = iface.addr else {
            continue;
        };
        if v4.ip.is_loopback() || v4.ip.is_unspecified() {
            continue;
        }
        if is_virtual_interface(&iface.name) {
            continue;
        }
        if v4.netmask == Ipv4Addr::new(255, 255, 255, 255) {
            continue;
        }
        if !seen.insert(v4.ip) {
            continue;
        }
        result.push((
            InterfaceInfo {
                name: iface.name,
                address: v4.ip.to_string(),
            },
            v4.ip,
            v4.netmask,
        ));
    }
    result
}

fn prefix_len(mask: Ipv4Addr) -> u32 {
    u32::from(mask).count_ones()
}

pub fn build_scan_candidates(
    interfaces: &[(InterfaceInfo, Ipv4Addr, Ipv4Addr)],
    extra_hosts: &[String],
) -> Vec<String> {
    let own: std::collections::HashSet<Ipv4Addr> =
        interfaces.iter().map(|(_, ip, _)| *ip).collect();
    let mut hosts: Vec<Ipv4Addr> = Vec::new();

    for (_, ip, mask) in interfaces {
        let prefix = prefix_len(*mask);
        if prefix == 0 || prefix >= 32 {
            continue;
        }
        let ip_num = u32::from(*ip);
        let mask_num = u32::from(*mask);
        if prefix <= 24 {
            let base = ip_num & 0xffff_ff00;
            for n in 1..=254u32 {
                let candidate = Ipv4Addr::from(base | n);
                if !own.contains(&candidate) {
                    hosts.push(candidate);
                }
            }
        } else {
            let base = ip_num & mask_num;
            let size = 1u32 << (32 - prefix);
            for n in 1..(size.saturating_sub(1)) {
                let candidate = Ipv4Addr::from(base + n);
                if !own.contains(&candidate) {
                    hosts.push(candidate);
                }
            }
        }
    }

    hosts.sort_by_key(|ip| u32::from(*ip));
    hosts.dedup();
    let mut names: Vec<String> = hosts.into_iter().map(|ip| ip.to_string()).collect();
    for extra in extra_hosts {
        if let Ok(parsed) = parse_target(extra) {
            if !names.contains(&parsed.host) {
                names.push(parsed.host);
            }
        }
    }
    names
}

pub fn probe_port(host: &str, port: u16, timeout: Duration) -> bool {
    let Ok(addrs) = (host, port).to_socket_addrs() else {
        return false;
    };
    for addr in addrs {
        if TcpStream::connect_timeout(&addr, timeout).is_ok() {
            return true;
        }
    }
    false
}

pub fn scan_for_adb_hosts(saved_host: Option<&str>, extra_hosts: &[String]) -> ScanResult {
    let interfaces = local_interfaces();
    let mut extras: Vec<String> = extra_hosts.to_vec();
    if let Some(saved) = saved_host {
        if !saved.trim().is_empty() {
            extras.push(saved.trim().to_string());
        }
    }
    scan_hosts(&interfaces, &extras, DEFAULT_ADB_PORT, saved_host)
}

pub fn scan_hosts(
    interfaces: &[(InterfaceInfo, Ipv4Addr, Ipv4Addr)],
    extras: &[String],
    port: u16,
    saved_host: Option<&str>,
) -> ScanResult {
    let candidates = build_scan_candidates(interfaces, extras);
    let timeout = Duration::from_millis(450);
    let count = candidates.len();
    let work: Arc<Vec<String>> = Arc::new(candidates);
    let next = Arc::new(AtomicUsize::new(0));
    let (tx, rx) = mpsc::channel::<String>();
    let workers = 48usize.min(count.max(1));
    let mut handles = Vec::new();
    for _ in 0..workers {
        let work = Arc::clone(&work);
        let next = Arc::clone(&next);
        let tx = tx.clone();
        handles.push(std::thread::spawn(move || loop {
            let idx = next.fetch_add(1, Ordering::Relaxed);
            if idx >= work.len() {
                break;
            }
            let host = &work[idx];
            if probe_port(host, port, timeout) {
                let _ = tx.send(host.clone());
            }
        }));
    }
    drop(tx);
    let mut hosts: Vec<String> = rx.into_iter().collect();
    for handle in handles {
        let _ = handle.join();
    }
    hosts.sort_by_key(|host| {
        host.parse::<Ipv4Addr>()
            .map(u32::from)
            .unwrap_or(u32::MAX)
    });
    hosts.dedup();

    ScanResult {
        interfaces: interfaces
            .iter()
            .map(|(info, _, _)| info.clone())
            .collect(),
        hosts,
        scanned: count,
        saved_host: saved_host.map(|s| s.to_string()),
    }
}

