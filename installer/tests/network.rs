use std::net::{Ipv4Addr, TcpListener};

use lunar_installer::network::{
    build_scan_candidates, parse_target, probe_port, scan_hosts, InterfaceInfo,
};

fn interface(address: &str, netmask: &str) -> (InterfaceInfo, Ipv4Addr, Ipv4Addr) {
    (
        InterfaceInfo {
            name: "wlan0".to_string(),
            address: address.to_string(),
        },
        address.parse().unwrap(),
        netmask.parse().unwrap(),
    )
}

#[test]
fn parses_targets_and_rejects_junk() {
    assert_eq!(parse_target("192.168.3.45").unwrap().host, "192.168.3.45");
    assert_eq!(parse_target("192.168.3.45").unwrap().port, 5555);
    assert_eq!(parse_target(" 192.168.3.45 ").unwrap().host, "192.168.3.45");
    assert_eq!(parse_target("192.168.3.45:5556").unwrap().port, 5556);
    assert_eq!(parse_target("shield.local").unwrap().port, 5555);
    assert_eq!(parse_target("[fe80::1]:5555").unwrap().host, "fe80::1");
    assert!(parse_target("").is_err());
    assert!(parse_target("192.168.3.45:0").is_err());
    assert!(parse_target("192.168.3.45:99999").is_err());
    assert!(parse_target("not a host").is_err());
    assert!(parse_target("300.1.1.1").is_err());
}

#[test]
fn builds_local_slash_24_candidates() {
    let candidates = build_scan_candidates(&[interface("192.168.3.42", "255.255.255.0")], &[]);
    assert_eq!(candidates.len(), 253);
    assert_eq!(candidates[0], "192.168.3.1");
    assert_eq!(candidates[252], "192.168.3.254");
    assert!(!candidates.contains(&"192.168.3.42".to_string()));
    assert!(candidates.contains(&"192.168.3.45".to_string()));
}

#[test]
fn limits_wide_subnets_and_handles_small_subnets_and_extras() {
    let wide = build_scan_candidates(
        &[interface("10.20.30.40", "255.255.0.0")],
        &[],
    );
    assert_eq!(wide.len(), 253);
    assert_eq!(wide[0], "10.20.30.1");

    let tiny = build_scan_candidates(&[interface("192.168.50.1", "255.255.255.248")], &[]);
    assert_eq!(tiny, vec!["192.168.50.2", "192.168.50.3", "192.168.50.4", "192.168.50.5", "192.168.50.6"]);

    let extras = build_scan_candidates(
        &[interface("192.168.3.42", "255.255.255.0")],
        &["192.168.3.45".to_string(), "not a host".to_string()],
    );
    // .45 is already in the subnet range, so no duplicate appears.
    assert_eq!(extras.iter().filter(|h| *h == "192.168.3.45").count(), 1);
}

#[test]
fn probes_an_open_and_closed_port() {
    let server = TcpListener::bind("127.0.0.1:0").unwrap();
    let port = server.local_addr().unwrap().port();
    assert!(probe_port(
        "127.0.0.1",
        port,
        std::time::Duration::from_millis(500)
    ));
    drop(server);
    assert!(!probe_port(
        "127.0.0.1",
        port,
        std::time::Duration::from_millis(300)
    ));
}

#[test]
fn scan_hosts_finds_explicit_local_server() {
    let server = TcpListener::bind("127.0.0.1:0").unwrap();
    let port = server.local_addr().unwrap().port();
    let server_thread = std::thread::spawn(move || {
        for _ in 0..4 {
            if let Ok((stream, _)) = server.accept() {
                drop(stream);
            }
        }
    });

    let result = scan_hosts(
        &[],
        &["127.0.0.1".to_string()],
        port,
        Some("127.0.0.1"),
    );
    assert_eq!(result.hosts, vec!["127.0.0.1"]);
    assert_eq!(result.scanned, 1);
    assert_eq!(result.saved_host.as_deref(), Some("127.0.0.1"));
    drop(server_thread);
}
