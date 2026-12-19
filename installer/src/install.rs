use serde::Serialize;

use crate::adb::{AdbError, AdbTransport};
use crate::constants::{
    DEVICE_KEYBOARD_APK_PATH, DEVICE_LAUNCHER_APK_PATH, HOME_ACTIVITY, IME_ID, KEYBOARD_PACKAGE,
    KEYBOARD_PERMISSIONS, LAUNCHER_PACKAGE, LAUNCHER_PERMISSIONS, MIN_SDK,
};
use crate::util::format_bytes;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
pub enum InstallStageId {
    Download,
    Push,
    Install,
    Home,
    Keyboard,
    Launch,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum StageStatus {
    Active,
    Done,
    Warning,
    Error,
    Skipped,
}

#[derive(Clone, Debug)]
pub struct StageUpdate {
    pub status: StageStatus,
    pub detail: Option<String>,
    pub progress: Option<f32>,
}

impl StageUpdate {
    pub fn active(progress: Option<f32>) -> Self {
        Self {
            status: StageStatus::Active,
            detail: None,
            progress,
        }
    }

    pub fn done(detail: Option<String>) -> Self {
        Self {
            status: StageStatus::Done,
            detail,
            progress: None,
        }
    }

    pub fn warning(detail: Option<String>) -> Self {
        Self {
            status: StageStatus::Warning,
            detail,
            progress: None,
        }
    }

    pub fn error(detail: Option<String>) -> Self {
        Self {
            status: StageStatus::Error,
            detail,
            progress: None,
        }
    }

    pub fn skipped() -> Self {
        Self {
            status: StageStatus::Skipped,
            detail: None,
            progress: None,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct InstallOptions {
    pub set_home: bool,
    pub set_keyboard: bool,
    pub launch: bool,
}

impl Default for InstallOptions {
    fn default() -> Self {
        Self {
            set_home: true,
            set_keyboard: true,
            launch: true,
        }
    }
}

#[derive(Clone, Debug, Default)]
pub struct StepReport {
    pub requested: bool,
    pub ok: bool,
    pub detail: Option<String>,
}

#[derive(Clone, Debug, Default)]
pub struct InstallReport {
    pub version: String,
    pub bytes_sent: usize,
    pub home: StepReport,
    pub keyboard: StepReport,
    pub launch: StepReport,
    pub warnings: Vec<String>,
}

#[derive(Clone, Debug)]
pub struct InstallFailure {
    pub message: String,
    pub output: Option<String>,
}

impl std::fmt::Display for InstallFailure {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(&self.message)
    }
}

impl std::error::Error for InstallFailure {}

#[derive(Clone, Debug, Serialize, PartialEq, Eq)]
pub struct DeviceInfo {
    pub serial: String,
    pub model: String,
    pub manufacturer: String,
    pub android_version: String,
    pub sdk: u32,
    pub abi: String,
    pub characteristics: String,
    pub is_tv: bool,
    pub lunar_installed: bool,
    pub lunar_version: Option<String>,
}

pub fn parse_version_name(dump: &str) -> Option<String> {
    for line in dump.lines() {
        if let Some(index) = line.find("versionName=") {
            let value = line[index + "versionName=".len()..].trim();
            let token = value.split_whitespace().next()?;
            let cleaned = token.trim_matches('"');
            if !cleaned.is_empty() {
                return Some(cleaned.to_string());
            }
        }
    }
    None
}

pub fn parse_installed_package(pm_path_output: &str) -> bool {
    pm_path_output
        .lines()
        .any(|line| line.trim_start().starts_with("package:"))
}

pub fn is_tv_characteristics(characteristics: &str) -> bool {
    characteristics.split(',').map(str::trim).any(|token| {
        token.eq_ignore_ascii_case("tv") || token.eq_ignore_ascii_case("leanback")
    })
}

pub fn can_install_on(sdk: u32) -> bool {
    sdk >= MIN_SDK
}

pub fn device_label(info: &DeviceInfo) -> String {
    if !info.manufacturer.is_empty()
        && !info
            .model
            .to_lowercase()
            .starts_with(&info.manufacturer.to_lowercase())
    {
        format!("{} {}", info.manufacturer, info.model)
    } else {
        info.model.clone()
    }
}

pub fn read_device_info<T: AdbTransport + ?Sized>(
    adb: &mut T,
    serial: &str,
) -> Result<DeviceInfo, AdbError> {
    let getprop = |adb: &mut T, prop: &str| -> Result<String, AdbError> {
        Ok(adb.shell(&format!("getprop {prop}"))?.trim().to_string())
    };
    let model = getprop(adb, "ro.product.model")?;
    let manufacturer = getprop(adb, "ro.product.manufacturer")?;
    let android_version = getprop(adb, "ro.build.version.release")?;
    let sdk_text = getprop(adb, "ro.build.version.sdk")?;
    let abi = getprop(adb, "ro.product.cpu.abi")?;
    let characteristics = getprop(adb, "ro.build.characteristics")?;

    let sdk = sdk_text.trim().parse::<u32>().unwrap_or(0);
    let pm_path = adb
        .shell(&format!("pm path {LAUNCHER_PACKAGE}"))
        .unwrap_or_default();
    let lunar_installed = parse_installed_package(&pm_path);
    let mut lunar_version = None;
    if lunar_installed {
        if let Ok(dump) = adb.shell(&format!("dumpsys package {LAUNCHER_PACKAGE}")) {
            lunar_version = parse_version_name(&dump);
        }
    }

    Ok(DeviceInfo {
        serial: serial.to_string(),
        model: if model.is_empty() {
            "Android box".to_string()
        } else {
            model
        },
        manufacturer,
        android_version,
        sdk,
        abi,
        is_tv: is_tv_characteristics(&characteristics),
        characteristics,
        lunar_installed,
        lunar_version,
    })
}

pub fn pm_install_succeeded(output: &str) -> bool {
    let lower = output.to_lowercase();
    !lower.contains("failure [") && lower.contains("success")
}

pub fn describe_install_failure(output: &str) -> String {
    let lower = output.to_lowercase();
    let code = lower.find("failure [").and_then(|index| {
        let rest = &output[index + "failure [".len()..];
        let end = rest.find(']').unwrap_or(rest.len());
        let inside = &rest[..end];
        let code = inside.split(':').next().unwrap_or(inside).trim().to_string();
        if code.is_empty() {
            None
        } else {
            Some(code.to_uppercase())
        }
    });
    match code.as_deref() {
        Some("INSTALL_FAILED_UPDATE_INCOMPATIBLE") => "An existing Lunar Launcher is installed with a different signature. Uninstall it on the Android box first (Settings → Apps → Lunar Launcher → Uninstall), then install again.".to_string(),
        Some("INSTALL_FAILED_VERSION_DOWNGRADE") => "A newer version of Lunar Launcher is already installed. Uninstall it first if you want to go back to this build.".to_string(),
        Some("INSTALL_FAILED_INSUFFICIENT_STORAGE") => "The Android box doesn't have enough free storage for Lunar Launcher.".to_string(),
        Some("INSTALL_FAILED_USER_RESTRICTED") => "The Android box blocked the install. Allow installs from unknown sources (or turn off Play Protect verification) on the box, then try again.".to_string(),
        Some("INSTALL_FAILED_INVALID_APK") => "The APK is invalid or incomplete. Download or choose it again.".to_string(),
        Some("INSTALL_FAILED_OLDER_SDK") => "This APK requires a newer Android version than the Android box runs.".to_string(),
        Some("INSTALL_FAILED_NO_MATCHING_ABIS") => "This APK doesn't include binaries for the Android box's processor.".to_string(),
        Some(code) => format!("The Android box refused to install the APK ({code})."),
        None => "The Android box refused to install the APK.".to_string(),
    }
}

fn command_looks_failed(output: &str) -> bool {
    let lower = output.to_lowercase();
    if lower.contains("exception occurred")
        || lower.contains("securityexception")
        || lower.contains("does not exist")
        || lower.contains("unable to resolve")
        || lower.contains("not found")
        || lower.contains("permission denial")
    {
        return true;
    }
    lower.lines().any(|line| {
        let trimmed = line.trim_start();
        trimmed.starts_with("exception")
            || trimmed.starts_with("error")
            || trimmed.starts_with("failure")
    })
}

pub fn install_lunar<T: AdbTransport + ?Sized>(
    adb: &mut T,
    launcher_apk: &[u8],
    keyboard_apk: Option<&[u8]>,
    options: &InstallOptions,
    on_stage: &mut dyn FnMut(InstallStageId, StageUpdate),
    on_log: &mut dyn FnMut(&str),
) -> Result<InstallReport, InstallFailure> {
    if launcher_apk.is_empty() {
        return Err(InstallFailure {
            message: "The Lunar Launcher APK file is empty.".to_string(),
            output: None,
        });
    }
    if options.set_keyboard {
        match keyboard_apk {
            Some(bytes) if !bytes.is_empty() => {}
            _ => {
                return Err(InstallFailure {
                    message: "The Lunar Keyboard APK is missing. Uncheck the keyboard option or provide the keyboard APK.".to_string(),
                    output: None,
                });
            }
        }
    }

    let mut warnings: Vec<String> = Vec::new();
    let mut report = InstallReport {
        bytes_sent: 0,
        home: StepReport {
            requested: options.set_home,
            ok: true,
            detail: None,
        },
        keyboard: StepReport {
            requested: options.set_keyboard,
            ok: true,
            detail: None,
        },
        launch: StepReport {
            requested: options.launch,
            ok: true,
            detail: None,
        },
        ..Default::default()
    };

    let keyboard_bytes = if options.set_keyboard {
        keyboard_apk.unwrap_or(&[])
    } else {
        &[]
    };
    let total_bytes = launcher_apk.len() + keyboard_bytes.len();

    // ------------------------------------------------------------------ push
    on_stage(InstallStageId::Push, StageUpdate::active(Some(0.0)));
    let push_one = |adb: &mut T,
                        data: &[u8],
                        remote: &str,
                        label: &str,
                        before: usize,
                        on_stage: &mut dyn FnMut(InstallStageId, StageUpdate),
                        on_log: &mut dyn FnMut(&str)|
     -> Result<(), AdbError> {
        on_log(&format!(
            "Sending {} {} to {}",
            label,
            format_bytes(data.len() as u64),
            remote
        ));
        let mut progress_cb = |done: usize, _total: usize| {
            let fraction = if total_bytes > 0 {
                (before + done) as f32 / total_bytes as f32
            } else {
                1.0
            };
            on_stage(
                InstallStageId::Push,
                StageUpdate::active(Some(fraction.clamp(0.0, 1.0))),
            );
        };
        adb.push(data, remote, 0o100644, &mut progress_cb)
    };

    if let Err(error) =
        push_one(adb, launcher_apk, DEVICE_LAUNCHER_APK_PATH, "Lunar Launcher", 0, on_stage, on_log)
    {
        on_stage(
            InstallStageId::Push,
            StageUpdate::error(Some(error.to_string())),
        );
        return Err(InstallFailure {
            message: error.to_string(),
            output: None,
        });
    }
    if options.set_keyboard {
        if let Err(error) = push_one(
            adb,
            keyboard_bytes,
            DEVICE_KEYBOARD_APK_PATH,
            "Lunar Keyboard",
            launcher_apk.len(),
            on_stage,
            on_log,
        ) {
            on_stage(
                InstallStageId::Push,
                StageUpdate::error(Some(error.to_string())),
            );
            return Err(InstallFailure {
                message: error.to_string(),
                output: None,
            });
        }
    }
    report.bytes_sent = total_bytes;
    on_stage(
        InstallStageId::Push,
        StageUpdate::done(Some(format_bytes(total_bytes as u64))),
    );

    // --------------------------------------------------------------- install
    on_stage(InstallStageId::Install, StageUpdate::active(None));
    let install_result = adb.shell(&format!("pm install -r -g {DEVICE_LAUNCHER_APK_PATH}"));
    let _ = adb.shell(&format!("rm -f {DEVICE_LAUNCHER_APK_PATH}"));
    let install_output = match install_result {
        Ok(output) => output,
        Err(error) => {
            on_stage(
                InstallStageId::Install,
                StageUpdate::error(Some(error.to_string())),
            );
            return Err(InstallFailure {
                message: error.to_string(),
                output: None,
            });
        }
    };
    let trimmed_output = install_output.trim();
    on_log(&format!(
        "pm install (Lunar Launcher): {}",
        if trimmed_output.is_empty() {
            "(no output)"
        } else {
            trimmed_output
        }
    ));
    if !pm_install_succeeded(trimmed_output) {
        let message = describe_install_failure(trimmed_output);
        on_stage(
            InstallStageId::Install,
            StageUpdate::error(Some(message.clone())),
        );
        return Err(InstallFailure {
            message,
            output: Some(trimmed_output.to_string()),
        });
    }

    for permission in LAUNCHER_PERMISSIONS {
        match adb.shell(&format!("pm grant {LAUNCHER_PACKAGE} {permission}")) {
            Ok(output) => {
                if command_looks_failed(&output) {
                    on_log(&format!("pm grant {permission}: {}", output.trim()));
                }
            }
            Err(error) => on_log(&format!("pm grant {permission}: {error}")),
        }
    }

    match adb.shell(&format!("dumpsys package {LAUNCHER_PACKAGE}")) {
        Ok(dump) => report.version = parse_version_name(&dump).unwrap_or_default(),
        Err(error) => on_log(&format!("Couldn't read the installed version: {error}")),
    }
    on_stage(
        InstallStageId::Install,
        StageUpdate::done(Some(if report.version.is_empty() {
            "Installed".to_string()
        } else {
            format!("Lunar Launcher {}", report.version)
        })),
    );

    // ------------------------------------------------------------------ home
    if !options.set_home {
        on_stage(InstallStageId::Home, StageUpdate::skipped());
    } else {
        on_stage(InstallStageId::Home, StageUpdate::active(None));
        let mut command_error: Option<String> = None;
        let mut first_output: Option<String> = None;

        let set_activity = format!("cmd package set-home-activity --user 0 {HOME_ACTIVITY}");
        match adb.shell(&set_activity) {
            Ok(text) => {
                let trimmed = text.trim();
                on_log(&format!(
                    "set-home-activity: {}",
                    if trimmed.is_empty() { "(no output)" } else { trimmed }
                ));
                if !trimmed.is_empty() {
                    first_output = Some(trimmed.to_string());
                }
            }
            Err(error) => {
                on_log(&format!("set-home-activity: {error}"));
                command_error = Some(error.to_string());
            }
        }

        // Android 10+ also tracks the default Home app through the role manager.
        // Adding the role holder is silent on success and covers TV builds where
        // set-home-activity reports success without switching the launcher.
        let add_role =
            format!("cmd role add-role-holder --user 0 android.app.role.HOME {LAUNCHER_PACKAGE}");
        match adb.shell(&add_role) {
            Ok(text) => {
                let trimmed = text.trim();
                on_log(&format!(
                    "add-role-holder: {}",
                    if trimmed.is_empty() { "(no output)" } else { trimmed }
                ));
                if !command_looks_failed(&text) && trimmed.to_lowercase().contains("success") {
                    first_output.get_or_insert_with(|| trimmed.to_string());
                }
            }
            Err(error) => {
                on_log(&format!("add-role-holder: {error}"));
                if command_error.is_none() {
                    command_error = Some(error.to_string());
                }
            }
        }

        let launcher = adb
            .shell("cmd shortcut get-default-launcher")
            .unwrap_or_default();
        let resolved = adb
            .shell("cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME")
            .unwrap_or_default();
        if !launcher.trim().is_empty() {
            on_log(&format!("default launcher: {}", launcher.trim()));
        }
        let chosen = launcher.contains(LAUNCHER_PACKAGE) || resolved.contains(LAUNCHER_PACKAGE);
        if !resolved.trim().is_empty() {
            let last = resolved
                .lines()
                .rev()
                .find(|line| !line.trim().is_empty())
                .unwrap_or("")
                .trim();
            on_log(&format!("resolved home activity: {last}"));
        }

        report.home.ok = chosen;
        report.home.detail = Some(if chosen {
            "Default Home".to_string()
        } else if let Some(text) = first_output {
            text
        } else {
            command_error.unwrap_or_else(|| launcher.trim().to_string())
        });
        if chosen {
            on_stage(
                InstallStageId::Home,
                StageUpdate::done(Some("Home launcher".to_string())),
            );
        } else {
            let warning = "Lunar Launcher was installed, but it couldn't be set as Home automatically. On the Android box, open Settings → Apps → Default apps (or press Home) and choose Lunar Launcher.".to_string();
            warnings.push(warning);
            on_stage(
                InstallStageId::Home,
                StageUpdate::warning(Some("Set it on the box".to_string())),
            );
        }
    }

    // -------------------------------------------------------------- keyboard
    if !options.set_keyboard {
        on_stage(InstallStageId::Keyboard, StageUpdate::skipped());
    } else {
        on_stage(InstallStageId::Keyboard, StageUpdate::active(None));
        let kb_install = adb.shell(&format!("pm install -r -g {DEVICE_KEYBOARD_APK_PATH}"));
        let _ = adb.shell(&format!("rm -f {DEVICE_KEYBOARD_APK_PATH}"));
        let mut installed = false;
        match kb_install {
            Ok(output) => {
                let trimmed = output.trim();
                on_log(&format!(
                    "pm install (Lunar Keyboard): {}",
                    if trimmed.is_empty() {
                        "(no output)"
                    } else {
                        trimmed
                    }
                ));
                installed = pm_install_succeeded(trimmed);
                if !installed {
                    on_log(&format!(
                        "Lunar Keyboard install failed: {}",
                        describe_install_failure(trimmed)
                    ));
                }
            }
            Err(error) => on_log(&format!("Lunar Keyboard install failed: {error}")),
        }

        if !installed {
            let warning = "Lunar Launcher was installed, but Lunar Keyboard couldn't be installed. Install Lunar Keyboard separately and enable it in Settings → Device Preferences → Keyboard.".to_string();
            warnings.push(warning);
            report.keyboard.ok = false;
            report.keyboard.detail = Some("Lunar Keyboard wasn't installed".to_string());
            on_stage(
                InstallStageId::Keyboard,
                StageUpdate::warning(Some("Install it on the box".to_string())),
            );
        } else {
            for permission in KEYBOARD_PERMISSIONS {
                match adb.shell(&format!("pm grant {KEYBOARD_PACKAGE} {permission}")) {
                    Ok(output) => {
                        if command_looks_failed(&output) {
                            on_log(&format!("pm grant {permission}: {}", output.trim()));
                        }
                    }
                    Err(error) => on_log(&format!("pm grant {permission}: {error}")),
                }
            }

            let enable_result = adb.shell(&format!("ime enable {IME_ID}"));
            if let Ok(output) = &enable_result {
                if command_looks_failed(output) {
                    on_log(&format!("ime enable: {}", output.trim()));
                }
            }
            match adb.shell(&format!("ime set {IME_ID}")) {
                Err(error) => {
                    let warning = "Lunar Launcher was installed, but enabling Lunar Keyboard failed. Choose Lunar Keyboard in the Android box's Settings → Keyboard.".to_string();
                    warnings.push(warning);
                    report.keyboard.ok = false;
                    report.keyboard.detail = Some(error.to_string());
                    on_stage(
                        InstallStageId::Keyboard,
                        StageUpdate::warning(Some("Enable it on the box".to_string())),
                    );
                }
                Ok(set_text) => {
                    let current = adb
                        .shell("settings get secure default_input_method")
                        .unwrap_or_default();
                    let ok = current.contains(KEYBOARD_PACKAGE);
                    report.keyboard.ok = ok;
                    report.keyboard.detail = Some(if current.trim().is_empty() {
                        set_text.trim().to_string()
                    } else {
                        current.trim().to_string()
                    });
                    on_log(&format!(
                        "ime set: {}",
                        if set_text.trim().is_empty() {
                            "(no output)"
                        } else {
                            set_text.trim()
                        }
                    ));
                    if ok {
                        on_stage(
                            InstallStageId::Keyboard,
                            StageUpdate::done(Some("Lunar Keyboard".to_string())),
                        );
                    } else {
                        let warning = "Lunar Launcher was installed, but Lunar Keyboard couldn't be enabled. On the Android box, open Settings → Device Preferences → Keyboard and choose Lunar Keyboard.".to_string();
                        warnings.push(warning);
                        on_stage(
                            InstallStageId::Keyboard,
                            StageUpdate::warning(Some("Enable it on the box".to_string())),
                        );
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- launch
    if !options.launch {
        on_stage(InstallStageId::Launch, StageUpdate::skipped());
    } else {
        on_stage(InstallStageId::Launch, StageUpdate::active(None));
        match adb.shell(&format!("am start -n {HOME_ACTIVITY}")) {
            Ok(text) => {
                let text_trimmed = text.trim();
                on_log(&format!(
                    "am start: {}",
                    if text_trimmed.is_empty() {
                        "(no output)"
                    } else {
                        text_trimmed
                    }
                ));
                let delivered = text.to_lowercase().contains("intent has been delivered");
                let started = delivered || !command_looks_failed(&text);
                if started {
                    report.launch.ok = true;
                    on_stage(
                        InstallStageId::Launch,
                        StageUpdate::done(Some("Opened on the box".to_string())),
                    );
                } else {
                    let _ = adb.shell("input keyevent KEYCODE_HOME");
                    let warning = "Lunar Launcher is installed, but it couldn't be opened automatically. Press Home on the remote to open it.".to_string();
                    warnings.push(warning);
                    report.launch.ok = false;
                    report.launch.detail = Some(text_trimmed.to_string());
                    on_stage(
                        InstallStageId::Launch,
                        StageUpdate::warning(Some("Press Home on the box".to_string())),
                    );
                }
            }
            Err(error) => {
                let warning = "Lunar Launcher is installed, but it couldn't be opened automatically. Press Home on the remote to open it.".to_string();
                warnings.push(warning);
                report.launch.ok = false;
                report.launch.detail = Some(error.to_string());
                on_stage(
                    InstallStageId::Launch,
                    StageUpdate::warning(Some("Press Home on the box".to_string())),
                );
            }
        }
    }

    report.warnings = warnings;
    Ok(report)
}
