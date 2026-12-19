use lunar_installer::adb::{AdbError, AdbTransport};
use lunar_installer::constants::{
    DEVICE_KEYBOARD_APK_PATH, DEVICE_LAUNCHER_APK_PATH,
};
use lunar_installer::install::{
    describe_install_failure, install_lunar, pm_install_succeeded, read_device_info,
    InstallOptions, InstallStageId, StageStatus,
};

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
        "pm install -r -g /data/local/tmp/lunar-launcher.apk" => "Success".to_string(),
        "pm install -r -g /data/local/tmp/lunar-keyboard.apk" => "Success".to_string(),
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
        "pm install -r -g /data/local/tmp/lunar-launcher.apk",
        "pm grant dev.lunar.launcher android.permission.READ_TV_LISTINGS",
        "pm install -r -g /data/local/tmp/lunar-keyboard.apk",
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
        "pm install -r -g /data/local/tmp/lunar-launcher.apk" => "Success".to_string(),
        "pm install -r -g /data/local/tmp/lunar-keyboard.apk" => "Success".to_string(),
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
        "pm install -r -g /data/local/tmp/lunar-launcher.apk" => "Success".to_string(),
        "pm install -r -g /data/local/tmp/lunar-keyboard.apk" => "Success".to_string(),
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
        "pm install -r -g /data/local/tmp/lunar-launcher.apk" => "Success".to_string(),
        "pm install -r -g /data/local/tmp/lunar-keyboard.apk" => "Success".to_string(),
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
fn delivered_running_instance_counts_as_launched() {
    let mut adb = FakeAdb::new(|command| match command {
        "pm install -r -g /data/local/tmp/lunar-launcher.apk" => "Success".to_string(),
        "pm install -r -g /data/local/tmp/lunar-keyboard.apk" => "Success".to_string(),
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
        "pm install -r -g /data/local/tmp/lunar-launcher.apk" => "Success".to_string(),
        "pm install -r -g /data/local/tmp/lunar-keyboard.apk" => {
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
