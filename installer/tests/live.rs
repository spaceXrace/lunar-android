use std::fs;
use std::path::Path;
use std::sync::atomic::AtomicBool;
use std::time::Duration;

use lunar_installer::adb::AdbClient;
use lunar_installer::install::{install_lunar, read_device_info, InstallOptions};
use lunar_installer::key::AdbKey;
use lunar_installer::network::{parse_target, probe_port, scan_for_adb_hosts};

#[test]
fn live_shield_scan_connect_and_install() {
    if std::env::var("LUNAR_LIVE_ADB").ok().as_deref() != Some("1") {
        eprintln!("skipping live test (set LUNAR_LIVE_ADB=1)");
        return;
    }
    let host = std::env::var("LUNAR_DEVICE_ADDR")
        .or_else(|_| std::env::var("SHIELD_ADDR"))
        .unwrap_or_else(|_| "192.168.3.45".to_string());
    let key_path = std::env::var("LUNAR_ADBKEY_PATH")
        .expect("set LUNAR_ADBKEY_PATH to an authorized ADB private key");
    let apk_path = std::env::var("LUNAR_APK_PATH").unwrap_or_else(|_| {
        "../app/build/outputs/apk/release/app-release.apk".to_string()
    });
    let keyboard_apk_path = std::env::var("LUNAR_KEYBOARD_APK_PATH").ok();
    let target = parse_target(&host).expect("target");

    assert!(
        probe_port(&target.host, target.port, Duration::from_millis(1000)),
        "ADB port should be open"
    );
    let scan = scan_for_adb_hosts(Some(&host), &[]);
    println!("scan: {:?}", scan);
    assert!(scan.hosts.contains(&target.host), "scan should find the TV");

    let key = AdbKey::load_or_generate(Path::new(&key_path), "lunar-installer-live").expect("key");
    let cancel = AtomicBool::new(false);
    let mut client = AdbClient::connect(
        &target.host,
        target.port,
        &key,
        Duration::from_secs(20),
        Some(&cancel),
    )
    .expect("connect + auth");

    let info = read_device_info(&mut client, &host).expect("device info");
    println!("device: {info:?}");
    assert!(info.sdk >= 29);

    let apk = fs::read(&apk_path).expect("read launcher APK");
    let keyboard_apk = keyboard_apk_path
        .as_deref()
        .map(str::trim)
        .filter(|path| !path.is_empty())
        .map(|path| fs::read(path).expect("read keyboard APK"));
    let set_keyboard = keyboard_apk.is_some();
    let mut stages: Vec<String> = Vec::new();
    let report = install_lunar(
        &mut client,
        &apk,
        keyboard_apk.as_deref(),
        &InstallOptions {
            set_home: true,
            set_keyboard,
            launch: false,
        },
        &mut |stage, update| {
            stages.push(format!("{stage:?}:{}", format!("{:?}", update.status)));
            println!("{stage:?}: {update:?}");
        },
        &mut |line| println!("log: {line}"),
    )
    .expect("install");
    println!("report: {report:?}");
    assert!(!report.version.is_empty(), "installed version should be read");
    assert!(report.warnings.is_empty(), "unexpected warnings: {:?}", report.warnings);
    assert!(stages.iter().any(|s| s == "Install:Done"));
}
