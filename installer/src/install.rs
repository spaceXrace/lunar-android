use serde::Serialize;

use crate::adb::{AdbError, AdbTransport};
use crate::constants::{
    DEVICE_KEYBOARD_APK_PATH, DEVICE_LAUNCHER_APK_PATH, FALLBACK_LAUNCHERS,
    HOME_ACCESSIBILITY_SERVICE, HOME_ACTIVITY, IME_ID, KEYBOARD_PACKAGE, KEYBOARD_PERMISSIONS,
    LAUNCHER_PACKAGE, LAUNCHER_PERMISSIONS, MIN_SDK,
};
use crate::util::format_bytes;
use std::thread;
use std::time::Duration;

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

#[derive(Clone, Debug, Default)]
pub struct HomeRestoreReport {
    pub fallback_package: String,
    pub fallback_component: String,
    /// Package newly enabled by this operation, if any.
    pub enabled_package: Option<String>,
}

#[derive(Clone, Debug, Default)]
pub struct UninstallReport {
    pub home: HomeRestoreReport,
    pub warnings: Vec<String>,
}

const HOME_QUERY_COMMAND: &str =
    "cmd package query-activities --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME";
const HOME_RESOLVE_COMMAND: &str =
    "cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME";
const ENABLED_A11Y_SERVICES_SETTING: &str =
    "settings get secure enabled_accessibility_services";
const A11Y_ENABLED_SETTING: &str = "settings get secure accessibility_enabled";

/// On Android TV the stock launcher often has a higher HOME priority, so
/// `set-home-activity` / the HOME role can succeed while HOME still resolves to
/// the stock launcher. The resolved HOME activity is authoritative; the
/// shortcut default-launcher helper can report the role holder instead.
fn home_switch_confirmed(package: &str, launcher: &str, resolved: &str) -> bool {
    let resolved = resolved.trim();
    if !resolved.is_empty() {
        return resolved.contains(package);
    }
    launcher.contains(package)
}

fn parse_a11y_services(value: &str) -> Vec<String> {
    let trimmed = value.trim();
    if trimmed.is_empty() || trimmed.eq_ignore_ascii_case("null") {
        return Vec::new();
    }
    let mut services: Vec<String> = Vec::new();
    for service in trimmed.split(':').map(str::trim).filter(|s| !s.is_empty()) {
        if !services.iter().any(|existing| existing == service) {
            services.push(service.to_string());
        }
    }
    services
}

/// Enables Lunar's accessibility service so the remote's Home key and any
/// stock launcher window are redirected to Lunar even when the TV refuses to
/// make Lunar the resolved HOME activity. Existing enabled services are kept.
fn enable_home_accessibility_override<T: AdbTransport + ?Sized>(
    adb: &mut T,
    on_log: &mut dyn FnMut(&str),
) -> bool {
    let current = adb
        .shell(ENABLED_A11Y_SERVICES_SETTING)
        .unwrap_or_default();
    let mut services = parse_a11y_services(&current);
    if !services
        .iter()
        .any(|service| service == HOME_ACCESSIBILITY_SERVICE)
    {
        services.push(HOME_ACCESSIBILITY_SERVICE.to_string());
    }
    let joined = services.join(":");
    let put_services = format!(
        "settings put secure enabled_accessibility_services {joined}"
    );
    if let Err(error) = adb.shell(&put_services) {
        on_log(&format!("enable Home accessibility service: {error}"));
        return false;
    }
    if let Err(error) = adb.shell("settings put secure accessibility_enabled 1") {
        on_log(&format!("enable accessibility: {error}"));
        return false;
    }
    let verified_services = adb
        .shell(ENABLED_A11Y_SERVICES_SETTING)
        .unwrap_or_default();
    let verified_enabled = adb.shell(A11Y_ENABLED_SETTING).unwrap_or_default();
    let enabled = verified_enabled.trim() == "1"
        && parse_a11y_services(&verified_services)
            .iter()
            .any(|service| service == HOME_ACCESSIBILITY_SERVICE);
    if enabled {
        on_log("Enabled Lunar Home-button accessibility override (stock launcher outranks third-party HOME).");
    } else {
        on_log("Home-button accessibility override could not be verified.");
    }
    enabled
}

pub fn launcher_display_name(package: &str) -> &str {
    match package {
        "dev.lunar.launcher" => "Lunar Launcher",
        "com.spocky.projengmenu" => "Projectivy Launcher",
        "com.google.android.tvlauncher" => "Android TV Home",
        "com.google.android.apps.tv.launcherx" => "Google TV Home",
        _ => package,
    }
}

pub fn component_package(component: &str) -> &str {
    component.split('/').next().unwrap_or(component)
}

/// Extracts enabled HOME activity components from `cmd package query-activities`
/// output, ignoring Android's blank `FallbackHome` placeholder.
pub fn parse_home_components(output: &str) -> Vec<String> {
    let mut components = Vec::new();
    for raw in output.lines() {
        let line = raw.trim();
        if line.is_empty() || line.contains(char::is_whitespace) {
            continue;
        }
        let Some((package, activity)) = line.split_once('/') else {
            continue;
        };
        if package.is_empty() || !package.contains('.') || activity.is_empty() {
            continue;
        }
        if line.contains("FallbackHome") {
            continue;
        }
        let component = line.to_string();
        if !components.contains(&component) {
            components.push(component);
        }
    }
    components
}

fn select_enabled_fallback(components: &[String]) -> Option<String> {
    let candidates: Vec<&String> = components
        .iter()
        .filter(|component| component_package(component) != LAUNCHER_PACKAGE)
        .collect();
    for package in FALLBACK_LAUNCHERS {
        if let Some(component) = candidates
            .iter()
            .find(|component| component_package(component) == package)
        {
            return Some((*component).clone());
        }
    }
    candidates.first().map(|component| (*component).clone())
}

fn enable_known_fallback<T: AdbTransport + ?Sized>(
    adb: &mut T,
    on_log: &mut dyn FnMut(&str),
) -> Option<(String, String)> {
    for package in FALLBACK_LAUNCHERS {
        let path = adb.shell(&format!("pm path {package}")).unwrap_or_default();
        if !parse_installed_package(&path) {
            continue;
        }
        let enable = format!("pm enable --user 0 {package}");
        match adb.shell(&enable) {
            Ok(output) => {
                let trimmed = output.trim();
                on_log(&format!(
                    "pm enable {package}: {}",
                    if trimmed.is_empty() { "(no output)" } else { trimmed }
                ));
            }
            Err(error) => {
                on_log(&format!("pm enable {package}: {error}"));
                continue;
            }
        }
        let output = adb.shell(HOME_QUERY_COMMAND).unwrap_or_default();
        let components = parse_home_components(&output);
        if let Some(component) = components
            .iter()
            .find(|component| component_package(component) == package)
        {
            return Some((component.clone(), package.to_string()));
        }
    }
    None
}

/// Enables a backup HOME launcher (without selecting it) if Lunar is currently
/// the only enabled Home activity. Used by the installer so a later uninstall
/// always falls back to a real launcher instead of Android's blank screen.
fn ensure_backup_home_for_install<T: AdbTransport + ?Sized>(
    adb: &mut T,
    on_log: &mut dyn FnMut(&str),
) -> bool {
    let output = match adb.shell(HOME_QUERY_COMMAND) {
        Ok(output) => output,
        Err(error) => {
            on_log(&format!("Backup Home check failed: {error}"));
            return true;
        }
    };
    if output.trim().is_empty() {
        // Older builds may not support query-activities; don't alarm on unknown output.
        return true;
    }
    let components = parse_home_components(&output);
    if let Some(component) = select_enabled_fallback(&components) {
        on_log(&format!("Backup Home launcher available: {component}"));
        return true;
    }
    if !output.contains("FallbackHome") && !output.contains("Activity") {
        // Unrecognized output shape; don't guess that a backup is missing.
        return true;
    }
    on_log("No backup Home launcher is enabled; enabling one for safe uninstall.");
    if let Some((component, package)) = enable_known_fallback(adb, on_log) {
        on_log(&format!(
            "Enabled backup Home launcher {} ({component})",
            launcher_display_name(&package)
        ));
        return true;
    }
    false
}

/// Picks an enabled backup Home launcher (enabling a known installed launcher if
/// necessary), makes it the default Home app, and verifies the switch.
pub fn restore_home<T: AdbTransport + ?Sized>(
    adb: &mut T,
    on_log: &mut dyn FnMut(&str),
) -> Result<HomeRestoreReport, InstallFailure> {
    let query_output = adb.shell(HOME_QUERY_COMMAND).unwrap_or_default();
    let components = parse_home_components(&query_output);
    let mut enabled_package = None;
    let (component, package) = if let Some(component) = select_enabled_fallback(&components) {
        let package = component_package(&component).to_string();
        (component, package)
    } else {
        on_log("No enabled backup Home launcher found; enabling one…");
        match enable_known_fallback(adb, on_log) {
            Some((component, package)) => {
                let component_package_name = component_package(&component).to_string();
                enabled_package = Some(package);
                (component, component_package_name)
            }
            None => {
                return Err(InstallFailure {
                    message: "No backup Home launcher is available. Enable Android TV Home (or another launcher) in Settings → Apps on your TV box first.".to_string(),
                    output: None,
                })
            }
        }
    };
    let fallback_name = launcher_display_name(&package);

    let remove_role = format!(
        "cmd role remove-role-holder --user 0 android.app.role.HOME {LAUNCHER_PACKAGE}"
    );
    match adb.shell(&remove_role) {
        Ok(text) => on_log(&format!("remove-role-holder: {}", describe_output(&text))),
        Err(error) => on_log(&format!("remove-role-holder: {error}")),
    }

    let add_role = format!(
        "cmd role add-role-holder --user 0 android.app.role.HOME {package}"
    );
    match adb.shell(&add_role) {
        Ok(text) => on_log(&format!("add-role-holder: {}", describe_output(&text))),
        Err(error) => on_log(&format!("add-role-holder: {error}")),
    }

    let set_activity = format!("cmd package set-home-activity --user 0 {component}");
    match adb.shell(&set_activity) {
        Ok(text) => on_log(&format!("set-home-activity: {}", describe_output(&text))),
        Err(error) => on_log(&format!("set-home-activity: {error}")),
    }

    let launcher = adb.shell("cmd shortcut get-default-launcher").unwrap_or_default();
    let resolved = adb.shell(HOME_RESOLVE_COMMAND).unwrap_or_default();
    if !launcher.trim().is_empty() {
        on_log(&format!("default launcher: {}", launcher.trim()));
    }
    if !resolved.trim().is_empty() {
        let last = resolved
            .lines()
            .rev()
            .find(|line| !line.trim().is_empty())
            .unwrap_or("")
            .trim();
        on_log(&format!("resolved home activity: {last}"));
    }
    let chosen = home_switch_confirmed(&package, &launcher, &resolved);
    if !chosen {
        let mut detail = String::new();
        if !launcher.trim().is_empty() {
            detail.push_str(launcher.trim());
        }
        if !resolved.trim().is_empty() {
            if !detail.is_empty() {
                detail.push('\n');
            }
            detail.push_str(resolved.trim());
        }
        return Err(InstallFailure {
            message: format!(
                "Couldn't switch Home to {fallback_name}. Enable it in Settings → Apps on your TV box, then try again."
            ),
            output: if detail.is_empty() { None } else { Some(detail) },
        });
    }
    Ok(HomeRestoreReport {
        fallback_package: package,
        fallback_component: component,
        enabled_package,
    })
}

fn describe_output(text: &str) -> &str {
    let trimmed = text.trim();
    if trimmed.is_empty() {
        "(no output)"
    } else {
        trimmed
    }
}

/// Restores a backup Home launcher first, then uninstalls Lunar Launcher. The
/// uninstall is refused if no fallback Home can be selected, so removing Lunar
/// can never leave an Android TV box on a black screen.
pub fn uninstall_lunar<T: AdbTransport + ?Sized>(
    adb: &mut T,
    on_log: &mut dyn FnMut(&str),
) -> Result<UninstallReport, InstallFailure> {
    on_log("Preparing a backup Home launcher before removing Lunar Launcher…");
    let home = restore_home(adb, on_log)?;
    on_log(&format!(
        "Home switched to {} ({})",
        launcher_display_name(&home.fallback_package),
        home.fallback_component
    ));

    on_log("Uninstalling Lunar Launcher…");
    let output = match adb.shell(&format!("pm uninstall {LAUNCHER_PACKAGE}")) {
        Ok(output) => output,
        Err(error) => {
            return Err(InstallFailure {
                message: format!(
                    "Couldn't uninstall Lunar Launcher ({error}). Home is already switched to {} so your TV stays usable.",
                    launcher_display_name(&home.fallback_package)
                ),
                output: None,
            })
        }
    };
    let trimmed = output.trim();
    on_log(&format!("pm uninstall: {}", describe_output(trimmed)));
    let lower = trimmed.to_lowercase();
    let succeeded = lower.contains("success") && !lower.contains("failure");
    if !succeeded {
        return Err(InstallFailure {
            message: format!(
                "Couldn't uninstall Lunar Launcher. Home is already switched to {} so your TV stays usable.",
                launcher_display_name(&home.fallback_package)
            ),
            output: if trimmed.is_empty() {
                None
            } else {
                Some(trimmed.to_string())
            },
        });
    }

    let _ = adb.shell("input keyevent KEYCODE_HOME");
    let resolved = adb.shell(HOME_RESOLVE_COMMAND).unwrap_or_default();
    let mut warnings = Vec::new();
    if !resolved.trim().is_empty() && !resolved.contains(&home.fallback_package) {
        warnings.push(format!(
            "Lunar Launcher was uninstalled, but Android didn't confirm {} as Home. Press Home on your remote; if needed, choose {} in Settings → Apps → Default apps.",
            launcher_display_name(&home.fallback_package),
            launcher_display_name(&home.fallback_package)
        ));
    }
    Ok(UninstallReport { home, warnings })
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
        Some("INSTALL_FAILED_UPDATE_INCOMPATIBLE") => "An existing Lunar Launcher has a different signature. Uninstall it on your TV box first (Settings → Apps → Lunar Launcher → Uninstall), then install again.".to_string(),
        Some("INSTALL_FAILED_VERSION_DOWNGRADE") => "A newer version of Lunar Launcher is already installed. Uninstall it on your TV box first if you want to install this older build.".to_string(),
        Some("INSTALL_FAILED_INSUFFICIENT_STORAGE") => "Not enough free storage on your TV box. Free up some space and try again.".to_string(),
        Some("INSTALL_FAILED_USER_RESTRICTED") => "Your TV box blocked the install. Allow installs from unknown sources (or turn off Play Protect verification), then try again.".to_string(),
        Some("INSTALL_FAILED_INVALID_APK") => "This APK looks invalid or incomplete. Download it again or choose a different file.".to_string(),
        Some("INSTALL_FAILED_OLDER_SDK") => "This APK requires a newer version of Android than your TV box runs.".to_string(),
        Some("INSTALL_FAILED_NO_MATCHING_ABIS") => "This APK doesn't match your TV box's processor architecture.".to_string(),
        Some(code) => format!("Your TV box refused to install the APK ({code})."),
        None => "Your TV box refused to install the APK.".to_string(),
    }
}

pub fn command_looks_failed(output: &str) -> bool {
    let lower = output.to_lowercase();
    if lower.contains("exception occurred")
        || lower.contains("securityexception")
        || lower.contains("does not exist")
        || lower.contains("unable to resolve")
        || lower.contains("not found")
        || lower.contains("permission denial")
        || lower.contains("unknown input method")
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

const IME_RETRY_ATTEMPTS: usize = 10;
const IME_RETRY_DELAY: Duration = Duration::from_millis(500);

fn is_unknown_input_method(output: &str) -> bool {
    output.to_lowercase().contains("unknown input method")
}

/// Runs an `ime` shell command, retrying briefly while InputMethodManagerService
/// hasn't picked up the newly installed keyboard package yet (Android 11 updates
/// its IME list asynchronously after the package-added broadcast).
fn shell_with_ime_retry<T: AdbTransport + ?Sized>(
    adb: &mut T,
    command: &str,
) -> (usize, Result<String, AdbError>) {
    let mut attempts = 0;
    loop {
        attempts += 1;
        let result = adb.shell(command);
        let should_retry = attempts < IME_RETRY_ATTEMPTS
            && matches!(&result, Ok(output) if is_unknown_input_method(output));
        if !should_retry {
            return (attempts, result);
        }
        thread::sleep(IME_RETRY_DELAY);
    }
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
                    message: "The Lunar Keyboard APK is missing. Turn off the Lunar Keyboard option or provide a local keyboard APK.".to_string(),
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
    // `-d` lets an older build replace a newer one instead of failing with
    // INSTALL_FAILED_VERSION_DOWNGRADE, so sideloading a release APK always
    // works without uninstalling first (which would wipe the launcher config).
    let install_result = adb.shell(&format!("pm install -r -d -g {DEVICE_LAUNCHER_APK_PATH}"));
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

        if !ensure_backup_home_for_install(adb, on_log) {
            warnings.push("No backup Home launcher is enabled. Enable Android TV Home in Settings → Apps so uninstalling Lunar Launcher can't leave a blank screen.".to_string());
        }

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
        if !resolved.trim().is_empty() {
            let last = resolved
                .lines()
                .rev()
                .find(|line| !line.trim().is_empty())
                .unwrap_or("")
                .trim();
            on_log(&format!("resolved home activity: {last}"));
        }
        let mut chosen = home_switch_confirmed(LAUNCHER_PACKAGE, &launcher, &resolved);
        let mut accessibility_override = false;
        if !chosen {
            on_log("Home role change didn't update the resolved Home activity; enabling Lunar Home-button override.");
            accessibility_override = enable_home_accessibility_override(adb, on_log);
            chosen = accessibility_override;
        }

        report.home.ok = chosen;
        report.home.detail = Some(if chosen && accessibility_override {
            "Home button override".to_string()
        } else if chosen {
            "Default Home".to_string()
        } else if let Some(text) = first_output {
            text
        } else {
            command_error.unwrap_or_else(|| launcher.trim().to_string())
        });
        if chosen {
            on_stage(
                InstallStageId::Home,
                StageUpdate::done(Some(if accessibility_override {
                    "Home button override".to_string()
                } else {
                    "Home launcher".to_string()
                })),
            );
        } else {
            let warning = "Lunar Launcher was installed, but it couldn't be set as Home automatically. On your TV box, open Settings → Apps → Default apps (or press Home) and choose Lunar Launcher.".to_string();
            warnings.push(warning);
            on_stage(
                InstallStageId::Home,
                StageUpdate::warning(Some("Set on TV box".to_string())),
            );
        }
    }

    // -------------------------------------------------------------- keyboard
    if !options.set_keyboard {
        on_stage(InstallStageId::Keyboard, StageUpdate::skipped());
    } else {
        on_stage(InstallStageId::Keyboard, StageUpdate::active(None));
        let kb_install = adb.shell(&format!("pm install -r -d -g {DEVICE_KEYBOARD_APK_PATH}"));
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
            let warning = "Lunar Launcher was installed, but Lunar Keyboard couldn't be installed. Install it separately and enable it in Settings → Device Preferences → Keyboard.".to_string();
            warnings.push(warning);
            report.keyboard.ok = false;
            report.keyboard.detail = Some("Lunar Keyboard wasn't installed".to_string());
            on_stage(
                InstallStageId::Keyboard,
                StageUpdate::warning(Some("Install on TV box".to_string())),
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

            let (enable_attempts, enable_result) =
                shell_with_ime_retry(adb, &format!("ime enable {IME_ID}"));
            match &enable_result {
                Ok(output) => {
                    if command_looks_failed(output) {
                        on_log(&format!("ime enable: {}", output.trim()));
                    } else if enable_attempts > 1 {
                        on_log(&format!(
                            "ime enable succeeded after {enable_attempts} attempts"
                        ));
                    }
                }
                Err(error) => on_log(&format!("ime enable: {error}")),
            }
            let (_set_attempts, set_result) =
                shell_with_ime_retry(adb, &format!("ime set {IME_ID}"));
            match set_result {
                Err(error) => {
                    let warning = "Lunar Launcher was installed, but enabling Lunar Keyboard failed. Select it in Settings → Device Preferences → Keyboard on your TV box.".to_string();
                    warnings.push(warning);
                    report.keyboard.ok = false;
                    report.keyboard.detail = Some(error.to_string());
                    on_stage(
                        InstallStageId::Keyboard,
                        StageUpdate::warning(Some("Enable on TV box".to_string())),
                    );
                }
                Ok(set_text) => {
                    let set_display = if set_text.trim().is_empty() {
                        "(no output)"
                    } else {
                        set_text.trim()
                    };
                    if command_looks_failed(&set_text) {
                        on_log(&format!("ime set: {set_display}"));
                        let warning = "Lunar Launcher was installed, but enabling Lunar Keyboard failed. Select it in Settings → Device Preferences → Keyboard on your TV box.".to_string();
                        warnings.push(warning);
                        report.keyboard.ok = false;
                        report.keyboard.detail = Some(set_display.to_string());
                        on_stage(
                            InstallStageId::Keyboard,
                            StageUpdate::warning(Some("Enable on TV box".to_string())),
                        );
                    } else {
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
                        on_log(&format!("ime set: {set_display}"));
                        if ok {
                            on_stage(
                                InstallStageId::Keyboard,
                                StageUpdate::done(Some("Lunar Keyboard".to_string())),
                            );
                        } else {
                            let warning = "Lunar Launcher was installed, but Lunar Keyboard wasn't confirmed as active. Select it in Settings → Device Preferences → Keyboard on your TV box.".to_string();
                            warnings.push(warning);
                            on_stage(
                                InstallStageId::Keyboard,
                                StageUpdate::warning(Some("Enable on TV box".to_string())),
                            );
                        }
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
                        StageUpdate::done(Some("Opened on TV".to_string())),
                    );
                } else {
                    let _ = adb.shell("input keyevent KEYCODE_HOME");
                    let warning = "Lunar Launcher is installed, but it couldn't be opened automatically. Press Home on your remote to open it.".to_string();
                    warnings.push(warning);
                    report.launch.ok = false;
                    report.launch.detail = Some(text_trimmed.to_string());
                    on_stage(
                        InstallStageId::Launch,
                        StageUpdate::warning(Some("Press Home".to_string())),
                    );
                }
            }
            Err(error) => {
                let warning = "Lunar Launcher is installed, but it couldn't be opened automatically. Press Home on your remote to open it.".to_string();
                warnings.push(warning);
                report.launch.ok = false;
                report.launch.detail = Some(error.to_string());
                on_stage(
                    InstallStageId::Launch,
                    StageUpdate::warning(Some("Press Home".to_string())),
                );
            }
        }
    }

    report.warnings = warnings;
    Ok(report)
}
