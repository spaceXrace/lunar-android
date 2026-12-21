use lunar_installer::adb::{AdbError, AdbTransport};
use lunar_installer::constants::{
    DEVICE_KEYBOARD_APK_PATH, DEVICE_LAUNCHER_APK_PATH,
};
use lunar_installer::install::{
    command_looks_failed, describe_install_failure, install_lunar, parse_home_components,
    pm_install_succeeded, read_device_info, restore_home, uninstall_lunar, InstallOptions,
    InstallStageId, StageStatus,
};
use std::cell::{Cell, RefCell};
use std::rc::Rc;

struct FakeAdb {
    pushed: Vec<(String, Vec<u8>, u32)>,
    commands: Vec<String>,
    respond: Box<dyn FnMut(&str) -> String>,
}

impl FakeAdb {
    fn new(respond: impl FnMut(&str) -> String + 'static) -> Self {
        Self {
            pushed: Vec::new(),
            commands: Vec::new(),
            respond: Box::new(respond),
        }
    }
}

impl AdbTransport for FakeAdb {
    fn shell(&mut self, command: &str) -> Result<String, AdbError> {
        self.commands.push(command.to_string());
        Ok((self.respond)(command))
    }

    fn push(
        &mut self,
        data: &[u8],
        remote_path: &str,
        mode: u32,
        progress: &mut dyn FnMut(usize, usize),
    ) -> Result<(), AdbError> {
        self.pushed
            .push((remote_path.to_string(), data.to_vec(), mode));
        progress(data.len(), data.len());
        Ok(())
    }
}

fn happy_adb() -> FakeAdb {
    FakeAdb::new(|command| match command {
        "pm install -r -d -g /data/local/tmp/lunar-launcher.apk" => "Success".to_string(),
        "pm install -r -d -g /data/local/tmp/lunar-keyboard.apk" => "Success".to_string(),
        "dumpsys package dev.lunar.launcher" => {
            "Packages:\n  Package [dev.lunar.launcher]\n    versionName=1.2.3\n".to_string()
        }
        "cmd package set-home-activity --user 0 dev.lunar.launcher/.MainActivity" => {
            "Success".to_string()
        }
        "cmd role add-role-holder --user 0 android.app.role.HOME dev.lunar.launcher" => {
            String::new()
        }
        "cmd shortcut get-default-launcher" => {
            "Launcher: ComponentInfo{dev.lunar.launcher/dev.lunar.launcher.MainActivity}\nSuccess"
                .to_string()
        }
        "cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME" => {
            "priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\ndev.lunar.launcher/.MainActivity".to_string()
        }
        "settings get secure default_input_method" => {
            "dev.lunar.keyboard/.LunarImeService".to_string()
        }
        "am start -n dev.lunar.launcher/.MainActivity" => {
            "Starting: Intent { cmp=dev.lunar.launcher/.MainActivity }".to_string()
        }
        _ => String::new(),
    })
}

fn run_install(
    adb: &mut FakeAdb,
    launcher: &[u8],
    keyboard: Option<&[u8]>,
    options: InstallOptions,
) -> (
    Result<lunar_installer::install::InstallReport, lunar_installer::install::InstallFailure>,
    Vec<(InstallStageId, StageStatus)>,
    Vec<String>,
) {
    let mut stages = Vec::new();
    let mut logs = Vec::new();
    let result = install_lunar(
        adb,
        launcher,
        keyboard,
        &options,
        &mut |stage, update| stages.push((stage, update.status)),
        &mut |line| logs.push(line.to_string()),
    );
    (result, stages, logs)
}

fn launcher_apk() -> Vec<u8> {
    vec![0x50, 0x4b, 0x03, 0x04, 1, 2, 3, 4, 5]
}

fn keyboard_apk() -> Vec<u8> {
    vec![0x50, 0x4b, 0x03, 0x04, 9, 8, 7]
}

#[test]
fn happy_path_installs_launcher_keyboard_and_finishes_every_step() {
    let mut adb = happy_adb();
    let launcher = launcher_apk();
    let keyboard = keyboard_apk();
    let (result, stages, logs) = run_install(
        &mut adb,
        &launcher,
        Some(&keyboard),
        InstallOptions::default(),
    );
    let report = result.expect("install succeeds");

    assert_eq!(adb.pushed.len(), 2);
    assert_eq!(adb.pushed[0].0, DEVICE_LAUNCHER_APK_PATH);
    assert_eq!(adb.pushed[0].1, launcher);
    assert_eq!(adb.pushed[0].2, 0o100644);
    assert_eq!(adb.pushed[1].0, DEVICE_KEYBOARD_APK_PATH);
    assert_eq!(adb.pushed[1].1, keyboard);
    assert_eq!(adb.pushed[1].2, 0o100644);

    assert_eq!(report.version, "1.2.3");
    assert_eq!(report.bytes_sent, launcher.len() + keyboard.len());
    assert!(report.warnings.is_empty());
    assert!(report.home.ok && report.keyboard.ok && report.launch.ok);
    assert!(logs.iter().any(|line| line.contains("pm install (Lunar Launcher): Success")));
    assert!(logs.iter().any(|line| line.contains("pm install (Lunar Keyboard): Success")));

    for expected in [
        "pm install -r -d -g /data/local/tmp/lunar-launcher.apk",
        "pm grant dev.lunar.launcher android.permission.READ_TV_LISTINGS",
        "pm install -r -d -g /data/local/tmp/lunar-keyboard.apk",
        "pm grant dev.lunar.keyboard android.permission.RECORD_AUDIO",
        "cmd package set-home-activity --user 0 dev.lunar.launcher/.MainActivity",
        "cmd role add-role-holder --user 0 android.app.role.HOME dev.lunar.launcher",
        "ime enable dev.lunar.keyboard/.LunarImeService",
        "ime set dev.lunar.keyboard/.LunarImeService",
        "am start -n dev.lunar.launcher/.MainActivity",
        "rm -f /data/local/tmp/lunar-launcher.apk",
        "rm -f /data/local/tmp/lunar-keyboard.apk",
    ] {
        assert!(
            adb.commands.iter().any(|cmd| cmd == expected),
            "missing command: {expected}"
        );
    }

    assert!(stages.contains(&(InstallStageId::Push, StageStatus::Done)));
    assert!(stages.contains(&(InstallStageId::Install, StageStatus::Done)));
    assert!(stages.contains(&(InstallStageId::Home, StageStatus::Done)));
    assert!(stages.contains(&(InstallStageId::Keyboard, StageStatus::Done)));
    assert!(stages.contains(&(InstallStageId::Launch, StageStatus::Done)));
}

#[test]
fn command_looks_failed_flags_unknown_input_method() {
    assert!(command_looks_failed(
        "Unknown input method dev.lunar.keyboard/.LunarImeService cannot be selected for user #0"
    ));
    assert!(command_looks_failed(
        "java.lang.IllegalArgumentException: Unknown input method dev.lunar.keyboard/.LunarImeService cannot be selected"
    ));
    assert!(!command_looks_failed(""));
    assert!(!command_looks_failed("Success"));
}

#[test]
fn ime_registration_race_retries_until_keyboard_appears() {
    let enable_calls = Rc::new(Cell::new(0));
    let set_calls = Rc::new(Cell::new(0));
    let enable_state = Rc::clone(&enable_calls);
    let set_state = Rc::clone(&set_calls);
    let mut adb = FakeAdb::new(move |command| match command {
        "pm install -r -d -g /data/local/tmp/lunar-launcher.apk" => "Success".to_string(),
        "pm install -r -d -g /data/local/tmp/lunar-keyboard.apk" => "Success".to_string(),
        "cmd package set-home-activity --user 0 dev.lunar.launcher/.MainActivity" => {
            "Success".to_string()
        }
        "cmd shortcut get-default-launcher" => {
            "Launcher: ComponentInfo{dev.lunar.launcher/dev.lunar.launcher.MainActivity}\nSuccess"
                .to_string()
        }
        "ime enable dev.lunar.keyboard/.LunarImeService" => {
            let call = enable_state.get() + 1;
            enable_state.set(call);
            if call == 1 {
                "Error: Unknown input method dev.lunar.keyboard/.LunarImeService cannot be selected for user #0".to_string()
            } else {
                String::new()
            }
        }
        "ime set dev.lunar.keyboard/.LunarImeService" => {
            let call = set_state.get() + 1;
            set_state.set(call);
            if call == 1 {
                "Unknown input method dev.lunar.keyboard/.LunarImeService cannot be selected for user #0".to_string()
            } else {
                String::new()
            }
        }
        "settings get secure default_input_method" => {
            "dev.lunar.keyboard/.LunarImeService".to_string()
        }
        "am start -n dev.lunar.launcher/.MainActivity" => "Starting".to_string(),
        _ => String::new(),
    });
    let launcher = launcher_apk();
    let keyboard = keyboard_apk();
    let (result, stages, logs) = run_install(
        &mut adb,
        &launcher,
        Some(&keyboard),
        InstallOptions::default(),
    );
    let report = result.expect("install succeeds after retries");
    assert_eq!(enable_calls.get(), 2);
    assert_eq!(set_calls.get(), 2);
    assert!(report.keyboard.ok);
    assert!(report.warnings.is_empty(), "unexpected warnings: {:?}", report.warnings);
    assert!(logs
        .iter()
        .any(|line| line.contains("ime enable succeeded after 2 attempts")));
    assert!(stages.contains(&(InstallStageId::Keyboard, StageStatus::Done)));
}

#[test]
fn rejects_empty_apk_without_touching_tv() {
    let mut adb = happy_adb();
    let keyboard = keyboard_apk();
    let (result, _, _) = run_install(&mut adb, &[], Some(&keyboard), InstallOptions::default());
    assert!(result.is_err());
    assert!(adb.commands.is_empty());
    assert!(adb.pushed.is_empty());
}

#[test]
fn rejects_missing_keyboard_when_keyboard_enabled() {
    let mut adb = happy_adb();
    let launcher = launcher_apk();
    let (result, _, _) = run_install(
        &mut adb,
        &launcher,
        None,
        InstallOptions::default(),
    );
    let failure = result.expect_err("keyboard enabled without APK should fail");
    assert!(failure.message.contains("Lunar Keyboard APK is missing"));
    assert!(adb.commands.is_empty());
    assert!(adb.pushed.is_empty());
}

#[test]
fn explains_signature_mismatch_and_cleans_up() {
    let mut adb = FakeAdb::new(|command| {
        if command.starts_with("pm install") {
            "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: Package dev.lunar.launcher signatures do not match previously installed version; ignoring!]".to_string()
        } else {
            String::new()
        }
    });
    let mut stages = Vec::new();
    let launcher = launcher_apk();
    let keyboard = keyboard_apk();
    let result = install_lunar(
        &mut adb,
        &launcher,
        Some(&keyboard),
        &InstallOptions::default(),
        &mut |stage, update| stages.push((stage, update.status)),
        &mut |_| {},
    );
    let failure = result.expect_err("should fail");
    assert!(failure.message.contains("different signature"));
    assert!(failure.output.unwrap().contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE"));
    assert!(stages.contains(&(InstallStageId::Install, StageStatus::Error)));
    assert!(adb
        .commands
        .iter()
        .any(|cmd| cmd == "rm -f /data/local/tmp/lunar-launcher.apk"));
    assert!(!adb
        .commands
        .iter()
        .any(|cmd| cmd.starts_with("cmd package set-home-activity")));
}

#[test]
fn home_warning_does_not_stop_finishing_steps() {
    let mut adb = FakeAdb::new(|command| match command {
        "pm install -r -d -g /data/local/tmp/lunar-launcher.apk" => "Success".to_string(),
        "pm install -r -d -g /data/local/tmp/lunar-keyboard.apk" => "Success".to_string(),
        "cmd package set-home-activity --user 0 dev.lunar.launcher/.MainActivity" => {
            "Exception occurred while executing 'set-home-activity'".to_string()
        }
        "cmd role add-role-holder --user 0 android.app.role.HOME dev.lunar.launcher" => {
            "SecurityException: not allowed".to_string()
        }
        "cmd shortcut get-default-launcher" => String::new(),
        "cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME" => {
            "No activity found".to_string()
        }
        "settings get secure default_input_method" => {
            "dev.lunar.keyboard/.LunarImeService".to_string()
        }
        "am start -n dev.lunar.launcher/.MainActivity" => "Starting: Intent".to_string(),
        _ => String::new(),
    });
    let mut stages = Vec::new();
    let launcher = launcher_apk();
    let keyboard = keyboard_apk();
    let report = install_lunar(
        &mut adb,
        &launcher,
        Some(&keyboard),
        &InstallOptions::default(),
        &mut |stage, update| stages.push((stage, update.status)),
        &mut |_| {},
    )
    .expect("install still succeeds");
    assert!(!report.home.ok);
    assert!(report.keyboard.ok);
    assert!(report.launch.ok);
    assert_eq!(report.warnings.len(), 1);
    assert!(report.warnings[0].contains("couldn't be set as Home"));
    assert!(stages.contains(&(InstallStageId::Home, StageStatus::Warning)));
}

#[test]
fn accepts_default_home_even_if_command_prints_nothing() {
    let mut adb = FakeAdb::new(|command| match command {
        "pm install -r -d -g /data/local/tmp/lunar-launcher.apk" => "Success".to_string(),
        "pm install -r -d -g /data/local/tmp/lunar-keyboard.apk" => "Success".to_string(),
        "cmd package set-home-activity --user 0 dev.lunar.launcher/.MainActivity" => String::new(),
        "cmd shortcut get-default-launcher" => {
            "Launcher: ComponentInfo{dev.lunar.launcher/dev.lunar.launcher.MainActivity}".to_string()
        }
        "settings get secure default_input_method" => {
            "dev.lunar.keyboard/.LunarImeService".to_string()
        }
        "am start -n dev.lunar.launcher/.MainActivity" => "Starting".to_string(),
        _ => String::new(),
    });
    let launcher = launcher_apk();
    let keyboard = keyboard_apk();
    let (report, _, _) = run_install(
        &mut adb,
        &launcher,
        Some(&keyboard),
        InstallOptions::default(),
    );
    assert!(report.unwrap().home.ok);
}

#[test]
fn home_verification_accepts_resolve_activity_output() {
    let mut adb = FakeAdb::new(|command| match command {
        "pm install -r -d -g /data/local/tmp/lunar-launcher.apk" => "Success".to_string(),
        "pm install -r -d -g /data/local/tmp/lunar-keyboard.apk" => "Success".to_string(),
        "cmd package set-home-activity --user 0 dev.lunar.launcher/.MainActivity" => {
            "Success".to_string()
        }
        "cmd role add-role-holder --user 0 android.app.role.HOME dev.lunar.launcher" => {
            String::new()
        }
        "cmd shortcut get-default-launcher" => String::new(),
        "cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME" => {
            "priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\ndev.lunar.launcher/.MainActivity\n".to_string()
        }
        "settings get secure default_input_method" => {
            "dev.lunar.keyboard/.LunarImeService".to_string()
        }
        "am start -n dev.lunar.launcher/.MainActivity" => "Starting".to_string(),
        _ => String::new(),
    });
    let launcher = launcher_apk();
    let keyboard = keyboard_apk();
    let (report, _, logs) = run_install(
        &mut adb,
        &launcher,
        Some(&keyboard),
        InstallOptions::default(),
    );
    let report = report.unwrap();
    assert!(report.home.ok);
    assert!(report.warnings.is_empty());
    assert!(logs
        .iter()
        .any(|line| line.contains("set-home-activity: Success")));
}

#[test]
fn stock_launcher_priority_enables_home_accessibility_override() {
    let services = Rc::new(RefCell::new("com.example.other/.Service".to_string()));
    let enabled = Rc::new(RefCell::new("0".to_string()));
    let services_state = Rc::clone(&services);
    let enabled_state = Rc::clone(&enabled);
    let mut adb = FakeAdb::new(move |command| match command {
        "pm install -r -d -g /data/local/tmp/lunar-launcher.apk" => "Success".to_string(),
        "pm install -r -d -g /data/local/tmp/lunar-keyboard.apk" => "Success".to_string(),
        "dumpsys package dev.lunar.launcher" => {
            "Packages:\n  Package [dev.lunar.launcher]\n    versionName=0.1\n".to_string()
        }
        "cmd package set-home-activity --user 0 dev.lunar.launcher/.MainActivity" => {
            "Success".to_string()
        }
        "cmd role add-role-holder --user 0 android.app.role.HOME dev.lunar.launcher" => {
            String::new()
        }
        "cmd shortcut get-default-launcher" => {
            "Launcher: ComponentInfo{dev.lunar.launcher/dev.lunar.launcher.MainActivity}\nSuccess"
                .to_string()
        }
        "cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME" => {
            "priority=2 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\ncom.google.android.tvlauncher/.MainActivity".to_string()
        }
        "settings get secure enabled_accessibility_services" => services_state.borrow().clone(),
        "settings get secure accessibility_enabled" => enabled_state.borrow().clone(),
        cmd if cmd.starts_with("settings put secure enabled_accessibility_services ") => {
            *services_state.borrow_mut() = cmd
                .trim_start_matches("settings put secure enabled_accessibility_services ")
                .to_string();
            String::new()
        }
        "settings put secure accessibility_enabled 1" => {
            *enabled_state.borrow_mut() = "1".to_string();
            String::new()
        }
        "settings get secure default_input_method" => {
            "dev.lunar.keyboard/.LunarImeService".to_string()
        }
        "am start -n dev.lunar.launcher/.MainActivity" => "Starting".to_string(),
        _ => String::new(),
    });
    let launcher = launcher_apk();
    let keyboard = keyboard_apk();
    let (result, stages, logs) = run_install(
        &mut adb,
        &launcher,
        Some(&keyboard),
        InstallOptions::default(),
    );
    let report = result.expect("install succeeds with fallback");
    assert!(report.home.ok);
    assert_eq!(report.home.detail.as_deref(), Some("Home button override"));
    assert!(report.warnings.is_empty(), "unexpected warnings: {:?}", report.warnings);
    assert!(stages.contains(&(InstallStageId::Home, StageStatus::Done)));
    assert_eq!(
        services.borrow().as_str(),
        "com.example.other/.Service:dev.lunar.launcher/dev.lunar.launcher.service.HomeAccessibilityService"
    );
    assert_eq!(enabled.borrow().as_str(), "1");
    assert!(logs.iter().any(|line| line.contains(
        "Enabled Lunar Home-button accessibility override"
    )));
    assert!(logs.iter().any(|line| line.contains(
        "resolved home activity: com.google.android.tvlauncher/.MainActivity"
    )));
    assert!(adb.commands.iter().any(|cmd| cmd
        == "settings put secure enabled_accessibility_services com.example.other/.Service:dev.lunar.launcher/dev.lunar.launcher.service.HomeAccessibilityService"));
}

#[test]
fn delivered_running_instance_counts_as_launched() {
    let mut adb = FakeAdb::new(|command| match command {
        "pm install -r -d -g /data/local/tmp/lunar-launcher.apk" => "Success".to_string(),
        "pm install -r -d -g /data/local/tmp/lunar-keyboard.apk" => "Success".to_string(),
        "cmd package set-home-activity --user 0 dev.lunar.launcher/.MainActivity" => "Success".to_string(),
        "cmd shortcut get-default-launcher" => {
            "Launcher: ComponentInfo{dev.lunar.launcher/dev.lunar.launcher.MainActivity}".to_string()
        }
        "settings get secure default_input_method" => {
            "dev.lunar.keyboard/.LunarImeService".to_string()
        }
        "am start -n dev.lunar.launcher/.MainActivity" => {
            "Warning: Activity not started, intent has been delivered to currently running top-most instance.".to_string()
        }
        _ => String::new(),
    });
    let launcher = launcher_apk();
    let keyboard = keyboard_apk();
    let (result, _, _) = run_install(
        &mut adb,
        &launcher,
        Some(&keyboard),
        InstallOptions::default(),
    );
    let report = result.unwrap();
    assert!(report.launch.ok);
    assert!(report.warnings.is_empty());
}

#[test]
fn skipped_options_emit_skipped_and_run_no_optional_commands() {
    let mut adb = happy_adb();
    let launcher = launcher_apk();
    let keyboard = keyboard_apk();
    // Even if keyboard bytes are supplied, disabling the option must skip it.
    let (result, stages, _) = run_install(
        &mut adb,
        &launcher,
        Some(&keyboard),
        InstallOptions {
            set_home: false,
            set_keyboard: false,
            launch: false,
        },
    );
    let report = result.unwrap();
    assert!(!report.home.requested);
    assert!(!report.keyboard.requested);
    assert!(!report.launch.requested);
    for stage in [
        InstallStageId::Home,
        InstallStageId::Keyboard,
        InstallStageId::Launch,
    ] {
        assert!(stages.contains(&(stage, StageStatus::Skipped)));
    }
    assert_eq!(adb.pushed.len(), 1);
    assert_eq!(adb.pushed[0].0, DEVICE_LAUNCHER_APK_PATH);
    assert!(!adb
        .commands
        .iter()
        .any(|cmd| cmd.starts_with("cmd package set-home-activity")
            || cmd.starts_with("ime ")
            || cmd.starts_with("am start")
            || cmd.contains("lunar-keyboard")
            || cmd.contains("dev.lunar.keyboard")));
}

#[test]
fn keyboard_install_failure_warns_but_launcher_completes() {
    let mut adb = FakeAdb::new(|command| match command {
        "pm install -r -d -g /data/local/tmp/lunar-launcher.apk" => "Success".to_string(),
        "pm install -r -d -g /data/local/tmp/lunar-keyboard.apk" => {
            "Failure [INSTALL_FAILED_INVALID_APK]".to_string()
        }
        "cmd package set-home-activity --user 0 dev.lunar.launcher/.MainActivity" => "Success".to_string(),
        "cmd shortcut get-default-launcher" => {
            "Launcher: ComponentInfo{dev.lunar.launcher/dev.lunar.launcher.MainActivity}".to_string()
        }
        "am start -n dev.lunar.launcher/.MainActivity" => "Starting".to_string(),
        _ => String::new(),
    });
    let launcher = launcher_apk();
    let keyboard = keyboard_apk();
    let (result, stages, _) = run_install(
        &mut adb,
        &launcher,
        Some(&keyboard),
        InstallOptions::default(),
    );
    let report = result.unwrap();
    assert!(!report.keyboard.ok);
    assert!(report.launch.ok);
    assert_eq!(report.warnings.len(), 1);
    assert!(report.warnings[0].contains("Lunar Keyboard"));
    assert!(stages.contains(&(InstallStageId::Keyboard, StageStatus::Warning)));
    assert!(adb
        .commands
        .iter()
        .any(|cmd| cmd == "rm -f /data/local/tmp/lunar-keyboard.apk"));
    assert!(!adb
        .commands
        .iter()
        .any(|cmd| cmd.starts_with("ime ")));
}

#[test]
fn failure_helpers_map_known_codes() {
    assert!(describe_install_failure("Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]")
        .contains("free storage"));
    assert!(describe_install_failure("Failure [INSTALL_FAILED_VERSION_DOWNGRADE]")
        .contains("newer version"));
    assert!(describe_install_failure("Failure [INSTALL_FAILED_USER_RESTRICTED]")
        .contains("blocked the install"));
    assert!(describe_install_failure("Failure [SOMETHING_NEW]").contains("SOMETHING_NEW"));
    assert!(describe_install_failure("weird output").contains("refused to install"));

    assert!(pm_install_succeeded("Success"));
    assert!(pm_install_succeeded("Streaming...\nSuccess\n"));
    assert!(!pm_install_succeeded("Failure [INSTALL_FAILED_INVALID_APK]"));
    assert!(!pm_install_succeeded("Failure [X]\nSuccess"));
    assert!(!pm_install_succeeded(""));
}

const HOME_QUERY: &str =
    "cmd package query-activities --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME";
const RESOLVE_HOME: &str =
    "cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME";

fn home_output(components: &[&str]) -> String {
    let mut out = format!("{} activities found:\n", components.len());
    for (index, component) in components.iter().enumerate() {
        out.push_str(&format!(
            "  Activity #{index}:\n    priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\n    {component}\n"
        ));
    }
    out
}

#[test]
fn parses_enabled_home_components_and_ignores_fallback_home() {
    let output = home_output(&[
        "com.android.tv.settings/.system.FallbackHome",
        "com.google.android.tvlauncher/.MainActivity",
        "dev.lunar.launcher/.MainActivity",
        "com.google.android.tvlauncher/.MainActivity",
    ]);
    assert_eq!(
        parse_home_components(&output),
        vec![
            "com.google.android.tvlauncher/.MainActivity",
            "dev.lunar.launcher/.MainActivity"
        ]
    );
}

#[test]
fn uninstall_switches_home_before_removing_lunar_launcher() {
    let mut adb = FakeAdb::new(|command| match command {
        cmd if cmd == HOME_QUERY => home_output(&[
            "com.android.tv.settings/.system.FallbackHome",
            "com.google.android.tvlauncher/.MainActivity",
        ]),
        "cmd role remove-role-holder --user 0 android.app.role.HOME dev.lunar.launcher" => {
            String::new()
        }
        "cmd role add-role-holder --user 0 android.app.role.HOME com.google.android.tvlauncher" => {
            String::new()
        }
        "cmd package set-home-activity --user 0 com.google.android.tvlauncher/.MainActivity" => {
            "Success".to_string()
        }
        "cmd shortcut get-default-launcher" => {
            "Launcher: ComponentInfo{com.google.android.tvlauncher/com.google.android.tvlauncher.MainActivity}\nSuccess".to_string()
        }
        cmd if cmd == RESOLVE_HOME => {
            "priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\ncom.google.android.tvlauncher/.MainActivity".to_string()
        }
        "pm uninstall dev.lunar.launcher" => "Success".to_string(),
        _ => String::new(),
    });
    let mut logs = Vec::new();
    let report = uninstall_lunar(&mut adb, &mut |line| logs.push(line.to_string()))
        .expect("uninstall succeeds");
    assert_eq!(report.home.fallback_package, "com.google.android.tvlauncher");
    assert_eq!(
        report.home.fallback_component,
        "com.google.android.tvlauncher/.MainActivity"
    );
    assert!(report.home.enabled_package.is_none());
    assert!(report.warnings.is_empty());

    let position = |needle: &str| {
        adb.commands
            .iter()
            .position(|cmd| cmd == needle)
            .unwrap_or_else(|| panic!("missing command or wrong order: {needle}"))
    };
    let remove_role = position(
        "cmd role remove-role-holder --user 0 android.app.role.HOME dev.lunar.launcher",
    );
    let add_role = position(
        "cmd role add-role-holder --user 0 android.app.role.HOME com.google.android.tvlauncher",
    );
    let set_home =
        position("cmd package set-home-activity --user 0 com.google.android.tvlauncher/.MainActivity");
    let uninstall = position("pm uninstall dev.lunar.launcher");
    assert!(remove_role < set_home);
    assert!(add_role < set_home);
    assert!(set_home < uninstall);
    assert!(!adb
        .commands
        .iter()
        .any(|cmd| cmd.starts_with("pm enable")));
    assert!(logs.iter().any(|line| line.contains("Home switched to Android TV Home")));
}

#[test]
fn uninstall_refuses_to_leave_the_box_without_a_home_launcher() {
    let mut adb = FakeAdb::new(|command| match command {
        cmd if cmd == HOME_QUERY => {
            home_output(&["com.android.tv.settings/.system.FallbackHome"])
        }
        _ => String::new(),
    });
    let mut logs = Vec::new();
    let failure = uninstall_lunar(&mut adb, &mut |line| logs.push(line.to_string()))
        .expect_err("no fallback Home should block uninstall");
    assert!(failure.message.contains("No backup Home launcher"));
    assert!(!adb
        .commands
        .iter()
        .any(|cmd| cmd.starts_with("pm uninstall")));
    assert!(!adb
        .commands
        .iter()
        .any(|cmd| cmd.starts_with("cmd role add-role-holder")));
}

#[test]
fn restore_home_recovers_black_screen_by_enabling_stock_launcher() {
    let stock_enabled = Rc::new(RefCell::new(false));
    let state = Rc::clone(&stock_enabled);
    let mut adb = FakeAdb::new(move |command| match command {
        cmd if cmd == HOME_QUERY => {
            if *state.borrow() {
                home_output(&[
                    "com.android.tv.settings/.system.FallbackHome",
                    "com.google.android.tvlauncher/.MainActivity",
                ])
            } else {
                home_output(&["com.android.tv.settings/.system.FallbackHome"])
            }
        }
        "pm path com.spocky.projengmenu" => String::new(),
        "pm path com.google.android.tvlauncher" => {
            "package:/data/app/tvlauncher/base.apk".to_string()
        }
        "pm enable --user 0 com.google.android.tvlauncher" => {
            *state.borrow_mut() = true;
            "Package com.google.android.tvlauncher new state: enabled".to_string()
        }
        "cmd role add-role-holder --user 0 android.app.role.HOME com.google.android.tvlauncher" => {
            String::new()
        }
        "cmd package set-home-activity --user 0 com.google.android.tvlauncher/.MainActivity" => {
            "Success".to_string()
        }
        "cmd shortcut get-default-launcher" => {
            if *state.borrow() {
                "Launcher: ComponentInfo{com.google.android.tvlauncher/com.google.android.tvlauncher.MainActivity}".to_string()
            } else {
                "Launcher: ComponentInfo{com.android.tv.settings/com.android.tv.settings.system.FallbackHome}".to_string()
            }
        }
        cmd if cmd == RESOLVE_HOME => {
            if *state.borrow() {
                "priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\ncom.google.android.tvlauncher/.MainActivity".to_string()
            } else {
                "priority=-1000 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\ncom.android.tv.settings/.system.FallbackHome".to_string()
            }
        }
        _ => String::new(),
    });
    let mut logs = Vec::new();
    let report = restore_home(&mut adb, &mut |line| logs.push(line.to_string()))
        .expect("restore should work");
    assert_eq!(report.fallback_package, "com.google.android.tvlauncher");
    assert_eq!(
        report.enabled_package.as_deref(),
        Some("com.google.android.tvlauncher")
    );
    let enable_pos = adb
        .commands
        .iter()
        .position(|cmd| cmd == "pm enable --user 0 com.google.android.tvlauncher")
        .expect("stock launcher enabled");
    let set_pos = adb
        .commands
        .iter()
        .position(|cmd| cmd == "cmd package set-home-activity --user 0 com.google.android.tvlauncher/.MainActivity")
        .expect("stock launcher selected");
    assert!(enable_pos < set_pos);
    assert!(logs
        .iter()
        .any(|line| line.contains("pm enable com.google.android.tvlauncher")));
}

#[test]
fn install_enables_a_backup_home_before_setting_lunar_as_home() {
    let stock_enabled = Rc::new(RefCell::new(false));
    let state = Rc::clone(&stock_enabled);
    let mut adb = FakeAdb::new(move |command| match command {
        "pm install -r -d -g /data/local/tmp/lunar-launcher.apk" => "Success".to_string(),
        "pm install -r -d -g /data/local/tmp/lunar-keyboard.apk" => "Success".to_string(),
        "dumpsys package dev.lunar.launcher" => {
            "Packages:\n  Package [dev.lunar.launcher]\n    versionName=1.2.3\n".to_string()
        }
        cmd if cmd == HOME_QUERY => {
            if *state.borrow() {
                home_output(&[
                    "com.android.tv.settings/.system.FallbackHome",
                    "com.google.android.tvlauncher/.MainActivity",
                ])
            } else {
                home_output(&["com.android.tv.settings/.system.FallbackHome"])
            }
        }
        "pm path com.spocky.projengmenu" => String::new(),
        "pm path com.google.android.tvlauncher" => {
            "package:/data/app/tvlauncher/base.apk".to_string()
        }
        "pm enable --user 0 com.google.android.tvlauncher" => {
            *state.borrow_mut() = true;
            "Package com.google.android.tvlauncher new state: enabled".to_string()
        }
        "cmd package set-home-activity --user 0 dev.lunar.launcher/.MainActivity" => {
            "Success".to_string()
        }
        "cmd shortcut get-default-launcher" => {
            "Launcher: ComponentInfo{dev.lunar.launcher/dev.lunar.launcher.MainActivity}".to_string()
        }
        cmd if cmd == RESOLVE_HOME => {
            "priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\ndev.lunar.launcher/.MainActivity".to_string()
        }
        "settings get secure default_input_method" => {
            "dev.lunar.keyboard/.LunarImeService".to_string()
        }
        "am start -n dev.lunar.launcher/.MainActivity" => "Starting".to_string(),
        _ => String::new(),
    });
    let launcher = launcher_apk();
    let keyboard = keyboard_apk();
    let (result, _, logs) = run_install(
        &mut adb,
        &launcher,
        Some(&keyboard),
        InstallOptions::default(),
    );
    let report = result.expect("install succeeds");
    assert!(report.warnings.is_empty(), "unexpected warnings: {:?}", report.warnings);
    assert!(logs
        .iter()
        .any(|line| line.contains("Enabled backup Home launcher Android TV Home")));
    let enable_pos = adb
        .commands
        .iter()
        .position(|cmd| cmd == "pm enable --user 0 com.google.android.tvlauncher")
        .expect("backup launcher enabled");
    let set_lunar_pos = adb
        .commands
        .iter()
        .position(|cmd| cmd == "cmd package set-home-activity --user 0 dev.lunar.launcher/.MainActivity")
        .expect("lunar set home");
    assert!(enable_pos < set_lunar_pos);
}

#[test]
fn reads_device_info_from_props_and_package_dump() {
    let mut adb = FakeAdb::new(|command| match command {
        "getprop ro.product.model" => "SHIELD Android TV".to_string(),
        "getprop ro.product.manufacturer" => "NVIDIA".to_string(),
        "getprop ro.build.version.release" => "11".to_string(),
        "getprop ro.build.version.sdk" => "30".to_string(),
        "getprop ro.product.cpu.abi" => "armeabi-v7a".to_string(),
        "getprop ro.build.characteristics" => "tv".to_string(),
        "pm path dev.lunar.launcher" => "package:/data/app/base.apk".to_string(),
        "dumpsys package dev.lunar.launcher" => "    versionName=1.0.0\n".to_string(),
        _ => String::new(),
    });
    let info = read_device_info(&mut adb, "192.168.3.45:5555").unwrap();
    assert_eq!(info.model, "SHIELD Android TV");
    assert_eq!(info.manufacturer, "NVIDIA");
    assert_eq!(info.sdk, 30);
    assert!(info.is_tv);
    assert!(info.lunar_installed);
    assert_eq!(info.lunar_version.as_deref(), Some("1.0.0"));
    assert_eq!(
        lunar_installer::install::device_label(&info),
        "NVIDIA SHIELD Android TV"
    );
}
