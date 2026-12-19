use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::mpsc::{self, Receiver, Sender};
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::{Duration, Instant};

use eframe::egui;
use serde::{Deserialize, Serialize};

use lunar_installer::adb::{AdbClient, AdbError};
use lunar_installer::constants::{
    DATA_DIR_NAME, DEFAULT_ADB_PORT, ENV_APK_PATH, ENV_DEVICE_ADDR, ENV_KEYBOARD_APK_PATH,
    ENV_LEGACY_DEVICE_ADDR, ENV_USER_DATA_DIR,
};
use lunar_installer::install::{
    self, can_install_on, device_label, launcher_display_name, restore_home, uninstall_lunar,
    DeviceInfo, HomeRestoreReport, InstallFailure, InstallOptions, InstallReport, InstallStageId,
    StageStatus, StageUpdate, UninstallReport,
};
use lunar_installer::key::{default_key_name, AdbKey};
use lunar_installer::network::{self, ScanResult};
use lunar_installer::release::{self, LocalApkInfo, ReleaseInfo, ReleaseResult};
use lunar_installer::util::{format_bytes, format_percent, platform_label, timestamp};

#[derive(Clone, Copy, PartialEq, Eq)]
pub enum WizardStep {
    Prepare,
    Connect,
    Install,
    Done,
}

#[derive(Clone, Copy, PartialEq, Eq)]
pub enum Phase {
    Idle,
    Connecting,
    Connected,
    Installing,
    Maintenance,
    Done,
}

#[derive(Clone, Copy, PartialEq, Eq)]
pub enum MaintenanceAction {
    RestoreHome,
    Uninstall,
}

#[derive(Clone, Debug)]
pub enum MaintenanceOutcome {
    HomeRestored(HomeRestoreReport),
    Uninstalled(UninstallReport),
}

#[derive(Clone, Copy, PartialEq, Eq)]
pub enum ReleaseStatus {
    Loading,
    Ready,
    Error,
}

#[derive(Clone, Copy, PartialEq, Eq)]
pub enum StageUiStatus {
    Pending,
    Active,
    Done,
    Warning,
    Error,
    Skipped,
}

#[derive(Clone)]
pub struct StageUi {
    pub id: InstallStageId,
    pub label: &'static str,
    pub status: StageUiStatus,
    pub detail: Option<String>,
    pub progress: Option<f32>,
}

enum InstallEvent {
    Stage(InstallStageId, StageUpdate),
    Log(String),
    Finished(Result<InstallReport, InstallFailure>),
}

enum WorkerEvent {
    ScanFinished(ScanResult),
    ConnectFinished {
        generation: u64,
        result: Result<(DeviceInfo, String, u16), String>,
        cancelled: bool,
    },
    ReleaseFinished(ReleaseResult),
    KeyboardReleaseFinished(ReleaseResult),
    Install(InstallEvent),
    MaintenanceLog(String),
    MaintenanceFinished(Result<MaintenanceOutcome, InstallFailure>),
}

#[derive(Serialize, Deserialize, Default)]
struct Config {
    last_host: Option<String>,
}

pub struct InstallerApp {
    pub step: WizardStep,
    pub phase: Phase,
    pub scanning: bool,
    pub scan: Option<ScanResult>,
    pub target: String,
    pub connect_error: Option<String>,
    pub device: Option<DeviceInfo>,
    pub host: Option<String>,
    pub port: u16,
    connect_generation: u64,
    cancel_connect: Arc<AtomicBool>,
    session: Arc<Mutex<Option<AdbClient>>>,
    pub release_status: ReleaseStatus,
    pub release_in_flight: bool,
    pub release: Option<ReleaseInfo>,
    pub release_error: Option<String>,
    pub keyboard_release_status: ReleaseStatus,
    pub keyboard_release_in_flight: bool,
    pub keyboard_release: Option<ReleaseInfo>,
    pub keyboard_release_error: Option<String>,
    pub local_apk: Option<LocalApkInfo>,
    pub local_apk_input: String,
    pub local_keyboard_apk: Option<LocalApkInfo>,
    pub build_error: Option<String>,
    pub options: InstallOptions,
    pub stages: Vec<StageUi>,
    pub overall_progress: f32,
    pub result: Option<InstallReport>,
    pub install_error: Option<InstallFailure>,
    pub uninstall_confirm: bool,
    pub maintenance_action: Option<MaintenanceAction>,
    pub maintenance_outcome: Option<MaintenanceOutcome>,
    pub maintenance_error: Option<InstallFailure>,
    pub log: Vec<String>,
    pub show_log: bool,
    pub copy_feedback_until: Option<Instant>,
    pub saved_host: Option<String>,
    pub data_dir: PathBuf,
    pub background: Option<egui::TextureHandle>,
    pub icon: Option<egui::TextureHandle>,
    event_tx: Sender<WorkerEvent>,
    event_rx: Receiver<WorkerEvent>,
}

impl InstallerApp {
    pub fn new(cc: &eframe::CreationContext<'_>) -> Self {
        crate::ui::configure(&cc.egui_ctx);
        let background = Some(crate::ui::make_background_texture(&cc.egui_ctx));
        let icon = crate::ui::load_texture(
            &cc.egui_ctx,
            "lunar-mark",
            include_bytes!("../assets/lunar_mark.png"),
        );
        let data_dir = data_dir();
        let config = load_config(&data_dir);
        let arg_apk = std::env::args()
            .nth(1)
            .filter(|arg| arg.to_lowercase().ends_with(".apk"));
        let local_apk_input = arg_apk
            .or_else(|| {
                std::env::var(ENV_APK_PATH)
                    .ok()
                    .filter(|path| !path.trim().is_empty())
            })
            .unwrap_or_default();
        let (event_tx, event_rx) = mpsc::channel();

        let mut app = Self {
            step: WizardStep::Prepare,
            phase: Phase::Idle,
            scanning: false,
            scan: None,
            target: String::new(),
            connect_error: None,
            device: None,
            host: None,
            port: DEFAULT_ADB_PORT,
            connect_generation: 0,
            cancel_connect: Arc::new(AtomicBool::new(false)),
            session: Arc::new(Mutex::new(None)),
            release_status: ReleaseStatus::Loading,
            release_in_flight: false,
            release: None,
            release_error: None,
            keyboard_release_status: ReleaseStatus::Loading,
            keyboard_release_in_flight: false,
            keyboard_release: None,
            keyboard_release_error: None,
            local_apk: None,
            local_apk_input,
            local_keyboard_apk: None,
            build_error: None,
            options: InstallOptions::default(),
            stages: Vec::new(),
            overall_progress: 0.0,
            result: None,
            install_error: None,
            uninstall_confirm: false,
            maintenance_action: None,
            maintenance_outcome: None,
            maintenance_error: None,
            log: Vec::new(),
            show_log: false,
            copy_feedback_until: None,
            saved_host: config.last_host.clone(),
            data_dir,
            background,
            icon,
            event_tx,
            event_rx,
        };

        app.log(format!(
            "Lunar Installer {} · {} {}",
            env!("CARGO_PKG_VERSION"),
            platform_label(),
            std::env::consts::ARCH
        ));
        app.log("Lunar installer ready.");
        if !app.local_apk_input.is_empty() {
            app.apply_local_apk_input();
        }
        if let Ok(keyboard_path) = std::env::var(ENV_KEYBOARD_APK_PATH) {
            let keyboard_path = keyboard_path.trim().to_string();
            if !keyboard_path.is_empty() {
                match release::validate_local_apk(&keyboard_path) {
                    Ok(info) => {
                        app.log(format!(
                            "Selected local Lunar Keyboard APK: {} ({})",
                            info.name,
                            format_bytes(info.size)
                        ));
                        app.local_keyboard_apk = Some(info);
                    }
                    Err(error) => {
                        app.log(format!("Local Lunar Keyboard APK: {error}"));
                        app.build_error = Some(error);
                    }
                }
            }
        }
        app.start_release();
        app.start_scan();
        app
    }

    pub fn key_path(&self) -> PathBuf {
        self.data_dir.join("adbkey.pk8")
    }

    pub fn cache_dir(&self) -> PathBuf {
        self.data_dir.join("cache")
    }

    pub fn log(&mut self, message: impl Into<String>) {
        let line = format!("[{}] {}", timestamp(), message.into());
        self.log.push(line);
        if self.log.len() > 500 {
            let overflow = self.log.len() - 500;
            self.log.drain(0..overflow);
        }
    }

    pub fn busy(&self) -> bool {
        self.scanning
            || self.phase == Phase::Connecting
            || self.is_working()
            || self.release_in_flight
            || self.keyboard_release_in_flight
    }

    pub fn is_working(&self) -> bool {
        matches!(self.phase, Phase::Installing | Phase::Maintenance)
    }

    pub fn uninstall_available(&self) -> bool {
        self.device
            .as_ref()
            .map(|device| device.lunar_installed)
            .unwrap_or(false)
            && matches!(self.phase, Phase::Connected | Phase::Done)
    }

    pub fn restore_home_available(&self) -> bool {
        self.device.is_some() && matches!(self.phase, Phase::Connected | Phase::Done)
    }

    pub fn selected_local_or_release(&self) -> bool {
        self.local_apk.is_some()
            || (self.release_status == ReleaseStatus::Ready && self.release.is_some())
    }

    pub fn selected_keyboard(&self) -> bool {
        self.local_keyboard_apk.is_some()
            || (self.keyboard_release_status == ReleaseStatus::Ready
                && self.keyboard_release.is_some())
    }

    pub fn install_available(&self) -> bool {
        self.device.is_some()
            && self
                .device
                .as_ref()
                .map(|device| can_install_on(device.sdk))
                .unwrap_or(false)
            && self.selected_local_or_release()
            && (!self.options.set_keyboard || self.selected_keyboard())
            && matches!(self.phase, Phase::Connected | Phase::Done)
    }

    pub fn can_leave_connect_step(&self) -> bool {
        self.device
            .as_ref()
            .map(|device| can_install_on(device.sdk))
            .unwrap_or(false)
            && matches!(self.phase, Phase::Connected | Phase::Done)
    }

    pub fn install_again(&mut self) {
        if self.is_working() {
            return;
        }
        if self.device.is_some() {
            self.install_error = None;
            self.result = None;
            self.stages.clear();
            self.overall_progress = 0.0;
            self.phase = Phase::Connected;
            self.step = WizardStep::Install;
        } else {
            self.step = WizardStep::Connect;
        }
    }

    // ------------------------------------------------------------- background

    pub fn start_scan(&mut self) {
        if self.scanning {
            return;
        }
        self.scanning = true;
        let tx = self.event_tx.clone();
        let saved = self.saved_host.clone();
        thread::spawn(move || {
            let mut extra: Vec<String> = Vec::new();
            let env_host = std::env::var(ENV_DEVICE_ADDR)
                .ok()
                .filter(|value| !value.trim().is_empty())
                .or_else(|| {
                    std::env::var(ENV_LEGACY_DEVICE_ADDR)
                        .ok()
                        .filter(|value| !value.trim().is_empty())
                });
            if let Some(env_host) = env_host {
                extra.push(env_host.trim().to_string());
            }
            let result = network::scan_for_adb_hosts(saved.as_deref(), &extra);
            let _ = tx.send(WorkerEvent::ScanFinished(result));
        });
    }

    pub fn start_release(&mut self) {
        if self.release_in_flight {
            return;
        }
        self.release_in_flight = true;
        self.release_status = ReleaseStatus::Loading;
        self.release_error = None;
        self.keyboard_release_in_flight = true;
        self.keyboard_release_status = ReleaseStatus::Loading;
        self.keyboard_release_error = None;
        let tx = self.event_tx.clone();
        thread::spawn(move || {
            let launcher = release::fetch_latest_release();
            let _ = tx.send(WorkerEvent::ReleaseFinished(launcher));
            let keyboard = release::fetch_latest_keyboard_release();
            let _ = tx.send(WorkerEvent::KeyboardReleaseFinished(keyboard));
        });
    }

    pub fn refresh_release(&mut self) {
        if self.is_working() {
            return;
        }
        self.start_release();
    }

    // -------------------------------------------------------------- connecting

    pub fn connect(&mut self) {
        if self.phase == Phase::Connecting || self.is_working() {
            return;
        }
        let target_input = self.target.trim().to_string();
        let parsed = match network::parse_target(&target_input) {
            Ok(parsed) => parsed,
            Err(error) => {
                self.connect_error = Some(error.to_string());
                self.log(format!("Connect failed: {}", error));
                return;
            }
        };

        if self.device.is_some() {
            self.disconnect_session(false);
        }

        self.phase = Phase::Connecting;
        self.connect_generation += 1;
        let generation = self.connect_generation;
        self.cancel_connect = Arc::new(AtomicBool::new(false));
        self.connect_error = None;
        self.install_error = None;
        self.result = None;
        self.stages.clear();
        self.overall_progress = 0.0;
        self.log(format!("Connecting to {}…", target_input));

        let cancel = Arc::clone(&self.cancel_connect);
        let session = Arc::clone(&self.session);
        let tx = self.event_tx.clone();
        let data_dir = self.data_dir.clone();
        let key_path = self.key_path();
        thread::spawn(move || {
            let outcome = (|| -> Result<(DeviceInfo, String, u16), String> {
                let key = AdbKey::load_or_generate(&key_path, &default_key_name())?;
                if cancel.load(Ordering::Relaxed) {
                    return Err(String::new());
                }
                let mut client = match AdbClient::connect(
                    &parsed.host,
                    parsed.port,
                    &key,
                    Duration::from_secs(90),
                    Some(&cancel),
                ) {
                    Ok(client) => client,
                    Err(AdbError::Cancelled) => return Err(String::new()),
                    Err(error) => {
                        return Err(friendly_connect_error(error, &parsed.host, parsed.port))
                    }
                };
                if cancel.load(Ordering::Relaxed) {
                    return Err(String::new());
                }
                let serial = format!("{}:{}", parsed.host, parsed.port);
                let info = install::read_device_info(&mut client, &serial)
                    .map_err(|error| format!("Connected, but couldn't read the device's info: {error}"))?;
                if cancel.load(Ordering::Relaxed) {
                    return Err(String::new());
                }
                if let Ok(mut guard) = session.lock() {
                    *guard = Some(client);
                }
                let saved = if parsed.port == DEFAULT_ADB_PORT {
                    parsed.host.clone()
                } else {
                    format!("{}:{}", parsed.host, parsed.port)
                };
                let _ = save_last_host(&data_dir, &saved);
                Ok((info, parsed.host, parsed.port))
            })();
            let cancelled = cancel.load(Ordering::Relaxed);
            let _ = tx.send(WorkerEvent::ConnectFinished {
                generation,
                result: outcome,
                cancelled,
            });
        });
    }

    pub fn cancel_connect(&mut self) {
        if self.phase != Phase::Connecting {
            return;
        }
        self.cancel_connect.store(true, Ordering::Relaxed);
        self.phase = Phase::Idle;
        self.connect_generation += 1;
        self.connect_error = None;
        self.log("Connection cancelled.");
    }

    fn disconnect_session(&mut self, write_log: bool) {
        if let Ok(mut guard) = self.session.lock() {
            *guard = None;
        }
        self.phase = Phase::Idle;
        self.device = None;
        self.host = None;
        self.port = DEFAULT_ADB_PORT;
        self.connect_error = None;
        self.install_error = None;
        self.uninstall_confirm = false;
        self.maintenance_action = None;
        self.maintenance_outcome = None;
        self.maintenance_error = None;
        self.result = None;
        self.stages.clear();
        self.overall_progress = 0.0;
        if write_log {
            self.log("Disconnected.");
        }
    }

    pub fn disconnect(&mut self) {
        if self.is_working() {
            return;
        }
        self.disconnect_session(true);
    }

    // ------------------------------------------------------------------ build

    pub fn apply_local_apk_input(&mut self) {
        if self.is_working() {
            return;
        }
        let path = self.local_apk_input.trim().to_string();
        if path.is_empty() {
            self.build_error = Some("Enter the path to a local .apk file, or drop one here.".to_string());
            return;
        }
        match release::validate_local_apk(&path) {
            Ok(info) => {
                self.log(format!(
                    "Selected local APK: {} ({})",
                    info.name,
                    format_bytes(info.size)
                ));
                self.local_apk = Some(info);
                self.build_error = None;
            }
            Err(error) => {
                self.build_error = Some(error.clone());
                self.log(format!("APK check: {error}"));
            }
        }
    }

    pub fn clear_local_apk(&mut self) {
        self.local_apk = None;
        self.build_error = None;
    }

    pub fn validate_and_set_local_apk(&mut self, path: &str) {
        if self.is_working() {
            return;
        }
        self.local_apk_input = path.to_string();
        self.apply_local_apk_input();
    }

    pub fn copy_log(&mut self, _ctx: &egui::Context) {
        if lunar_installer::util::copy_to_clipboard(&self.log.join("\n")) {
            self.copy_feedback_until = Some(Instant::now() + Duration::from_millis(1400));
        } else {
            self.log("Clipboard tool not found; select the log text to copy it manually.");
        }
    }

    // ---------------------------------------------------------------- install

    pub fn start_install(&mut self) {
        if self.is_working() || !self.install_available() {
            return;
        }
        self.uninstall_confirm = false;
        self.maintenance_outcome = None;
        self.maintenance_error = None;
        let options = self.options;
        let use_local_launcher = self.local_apk.is_some();
        let use_local_keyboard = self.local_keyboard_apk.is_some();
        let needs_keyboard_download = options.set_keyboard && !use_local_keyboard;
        let uses_download = !use_local_launcher || needs_keyboard_download;
        let stages = stage_plan(options, uses_download);
        self.phase = Phase::Installing;
        self.result = None;
        self.install_error = None;
        self.build_error = None;
        self.stages = stages;
        self.overall_progress = 0.0;
        self.log("Starting install…");

        let launcher_release = if use_local_launcher {
            None
        } else {
            self.release.clone()
        };
        let keyboard_release = if needs_keyboard_download {
            self.keyboard_release.clone()
        } else {
            None
        };
        let local_apk = if use_local_launcher {
            self.local_apk.clone()
        } else {
            None
        };
        let local_keyboard = if options.set_keyboard {
            self.local_keyboard_apk.clone()
        } else {
            None
        };
        let session = Arc::clone(&self.session);
        let cache_dir = self.cache_dir();
        let tx = self.event_tx.clone();

        thread::spawn(move || {
            let result: Result<InstallReport, InstallFailure> = (|| {
                let downloads_launcher = launcher_release.is_some();
                let downloads_keyboard = options.set_keyboard && keyboard_release.is_some();
                let split = if downloads_launcher && downloads_keyboard {
                    0.5
                } else {
                    1.0
                };

                let launcher_bytes: Vec<u8>;
                if let Some(local) = local_apk {
                    let validated = release::validate_local_apk(&local.path).map_err(|message| {
                        InstallFailure {
                            message,
                            output: None,
                        }
                    })?;
                    let _ = tx.send(WorkerEvent::Install(InstallEvent::Log(format!(
                        "Reading {} ({})",
                        validated.name,
                        format_bytes(validated.size)
                    ))));
                    launcher_bytes = fs::read(&validated.path).map_err(|error| {
                        InstallFailure {
                            message: format!("Couldn't read {}: {error}", validated.name),
                            output: None,
                        }
                    })?;
                } else {
                    let info = launcher_release.ok_or_else(|| InstallFailure {
                        message: "No Lunar Launcher release is available to download.".to_string(),
                        output: None,
                    })?;
                    let _ = tx.send(WorkerEvent::Install(InstallEvent::Stage(
                        InstallStageId::Download,
                        StageUpdate::active(Some(0.0)),
                    )));
                    let mut last_emit = Instant::now() - Duration::from_millis(200);
                    let ensured = match release::ensure_release_apk(
                        &info,
                        &cache_dir,
                        &mut |fraction| {
                            if last_emit.elapsed() >= Duration::from_millis(60) || fraction >= 1.0 {
                                last_emit = Instant::now();
                                let combined = (fraction * split).clamp(0.0, 1.0);
                                let _ = tx.send(WorkerEvent::Install(InstallEvent::Stage(
                                    InstallStageId::Download,
                                    StageUpdate::active(Some(combined)),
                                )));
                            }
                        },
                    ) {
                        Ok(ensured) => ensured,
                        Err(message) => {
                            let _ = tx.send(WorkerEvent::Install(InstallEvent::Stage(
                                InstallStageId::Download,
                                StageUpdate::error(Some(message.clone())),
                            )));
                            return Err(InstallFailure {
                                message: format!("Couldn't download Lunar Launcher: {message}"),
                                output: None,
                            });
                        }
                    };
                    let size_text = format_bytes(ensured.bytes.len() as u64);
                    let line = if ensured.cached {
                        format!("Using cached Lunar Launcher {} ({size_text})", info.name)
                    } else {
                        format!("Downloaded Lunar Launcher {} ({size_text}) and verified it.", info.name)
                    };
                    let _ = tx.send(WorkerEvent::Install(InstallEvent::Log(line)));
                    launcher_bytes = ensured.bytes;
                }

                let keyboard_bytes: Option<Vec<u8>> = if !options.set_keyboard {
                    None
                } else if let Some(local) = local_keyboard {
                    let validated = release::validate_local_apk(&local.path).map_err(|message| {
                        InstallFailure {
                            message,
                            output: None,
                        }
                    })?;
                    let _ = tx.send(WorkerEvent::Install(InstallEvent::Log(format!(
                        "Reading Lunar Keyboard {} ({})",
                        validated.name,
                        format_bytes(validated.size)
                    ))));
                    Some(fs::read(&validated.path).map_err(|error| InstallFailure {
                        message: format!("Couldn't read {}: {error}", validated.name),
                        output: None,
                    })?)
                } else {
                    let info = keyboard_release.ok_or_else(|| InstallFailure {
                        message: "No Lunar Keyboard release is available to download.".to_string(),
                        output: None,
                    })?;
                    let base = if downloads_launcher { split } else { 0.0 };
                    let mut last_emit = Instant::now() - Duration::from_millis(200);
                    let ensured = match release::ensure_keyboard_apk(
                        &info,
                        &cache_dir,
                        &mut |fraction| {
                            if last_emit.elapsed() >= Duration::from_millis(60) || fraction >= 1.0 {
                                last_emit = Instant::now();
                                let combined = (base + fraction * split).clamp(0.0, 1.0);
                                let _ = tx.send(WorkerEvent::Install(InstallEvent::Stage(
                                    InstallStageId::Download,
                                    StageUpdate::active(Some(combined)),
                                )));
                            }
                        },
                    ) {
                        Ok(ensured) => ensured,
                        Err(message) => {
                            let _ = tx.send(WorkerEvent::Install(InstallEvent::Stage(
                                InstallStageId::Download,
                                StageUpdate::error(Some(message.clone())),
                            )));
                            return Err(InstallFailure {
                                message: format!("Couldn't download Lunar Keyboard: {message}"),
                                output: None,
                            });
                        }
                    };
                    let size_text = format_bytes(ensured.bytes.len() as u64);
                    let line = if ensured.cached {
                        format!("Using cached Lunar Keyboard {} ({size_text})", info.name)
                    } else {
                        format!("Downloaded Lunar Keyboard {} ({size_text}) and verified it.", info.name)
                    };
                    let _ = tx.send(WorkerEvent::Install(InstallEvent::Log(line)));
                    Some(ensured.bytes)
                };

                let total_downloaded = launcher_bytes.len()
                    + keyboard_bytes.as_ref().map(|bytes| bytes.len()).unwrap_or(0);
                let _ = tx.send(WorkerEvent::Install(InstallEvent::Stage(
                    InstallStageId::Download,
                    StageUpdate::done(Some(format_bytes(total_downloaded as u64))),
                )));

                let mut client = {
                    let mut guard = session.lock().map_err(|_| InstallFailure {
                        message: "Internal error.".to_string(),
                        output: None,
                    })?;
                    guard.take().ok_or_else(|| InstallFailure {
                        message: "Connect to your Android box first.".to_string(),
                        output: None,
                    })?
                };

                let mut stage_cb = |stage: InstallStageId, update: StageUpdate| {
                    let _ = tx.send(WorkerEvent::Install(InstallEvent::Stage(stage, update)));
                };
                let mut log_cb = |line: &str| {
                    let _ = tx.send(WorkerEvent::Install(InstallEvent::Log(line.to_string())));
                };
                let install_result = install::install_lunar(
                    &mut client,
                    &launcher_bytes,
                    keyboard_bytes.as_deref(),
                    &options,
                    &mut stage_cb,
                    &mut log_cb,
                );
                if let Ok(mut guard) = session.lock() {
                    *guard = Some(client);
                }
                install_result
            })();
            let _ = tx.send(WorkerEvent::Install(InstallEvent::Finished(result)));
        });
    }

    // ------------------------------------------------------------- maintenance

    pub fn start_uninstall(&mut self) {
        if !self.uninstall_available() {
            return;
        }
        self.start_maintenance(MaintenanceAction::Uninstall);
    }

    pub fn start_restore_home(&mut self) {
        if !self.restore_home_available() {
            return;
        }
        self.start_maintenance(MaintenanceAction::RestoreHome);
    }

    fn start_maintenance(&mut self, action: MaintenanceAction) {
        if self.is_working() || self.phase == Phase::Connecting || self.device.is_none() {
            return;
        }
        let label = match action {
            MaintenanceAction::RestoreHome => "Restoring a backup Home launcher…",
            MaintenanceAction::Uninstall => "Uninstalling Lunar Launcher…",
        };
        self.phase = Phase::Maintenance;
        self.maintenance_action = Some(action);
        self.maintenance_outcome = None;
        self.maintenance_error = None;
        self.uninstall_confirm = false;
        self.log(label);
        let session = Arc::clone(&self.session);
        let tx = self.event_tx.clone();
        thread::spawn(move || {
            let mut log_cb = |line: &str| {
                let _ = tx.send(WorkerEvent::MaintenanceLog(line.to_string()));
            };
            let outcome = (|| -> Result<MaintenanceOutcome, InstallFailure> {
                let mut client = {
                    let mut guard = session.lock().map_err(|_| InstallFailure {
                        message: "Internal error.".to_string(),
                        output: None,
                    })?;
                    guard.take().ok_or_else(|| InstallFailure {
                        message: "Connect to your Android box first.".to_string(),
                        output: None,
                    })?
                };
                let result = match action {
                    MaintenanceAction::RestoreHome => restore_home(&mut client, &mut log_cb)
                        .map(MaintenanceOutcome::HomeRestored),
                    MaintenanceAction::Uninstall => uninstall_lunar(&mut client, &mut log_cb)
                        .map(MaintenanceOutcome::Uninstalled),
                };
                if let Ok(mut guard) = session.lock() {
                    *guard = Some(client);
                }
                result
            })();
            let _ = tx.send(WorkerEvent::MaintenanceFinished(outcome));
        });
    }

    // ----------------------------------------------------------------- events

    pub fn logic(&mut self, ctx: &egui::Context) {
        let dropped = ctx.input(|input| input.raw.dropped_files.clone());
        for file in dropped {
            if self.is_working() {
                break;
            }
            let path = file.path();
            if !path.as_os_str().is_empty() {
                let path_string = path.to_string_lossy().to_string();
                self.validate_and_set_local_apk(&path_string);
            } else {
                self.build_error =
                    Some("Couldn't read that dropped file's path. Use the local APK field instead.".to_string());
                self.log("APK drop: couldn't read the dropped file's path.");
            }
            ctx.request_repaint();
        }
        self.handle_events(ctx);
        if self.busy() {
            ctx.request_repaint_after(Duration::from_millis(33));
        }
        if let Some(until) = self.copy_feedback_until {
            if Instant::now() < until {
                ctx.request_repaint_after(Duration::from_millis(100));
            } else {
                self.copy_feedback_until = None;
            }
        }
    }

    fn handle_events(&mut self, ctx: &egui::Context) {
        let mut changed = false;
        while let Ok(event) = self.event_rx.try_recv() {
            changed = true;
            match event {
                WorkerEvent::ScanFinished(result) => {
                    self.scanning = false;
                    let hosts = result.hosts.clone();
                    if hosts.is_empty() {
                        self.log(format!(
                            "Network scan: no ADB devices found ({} addresses checked)",
                            result.scanned
                        ));
                    } else {
                        self.log(format!("Network scan: found {}", hosts.join(", ")));
                    }
                    self.scan = Some(result);
                }
                WorkerEvent::ConnectFinished {
                    generation,
                    result,
                    cancelled,
                } => {
                    if cancelled || generation != self.connect_generation {
                        if result.is_ok() {
                            if let Ok(mut guard) = self.session.lock() {
                                guard.take();
                            }
                        }
                        continue;
                    }
                    if self.phase != Phase::Connecting {
                        if result.is_ok() {
                            if let Ok(mut guard) = self.session.lock() {
                                guard.take();
                            }
                        }
                        continue;
                    }
                    match result {
                        Ok((info, host, port)) => {
                            self.phase = Phase::Connected;
                            self.target = if port == DEFAULT_ADB_PORT {
                                host.clone()
                            } else {
                                format!("{host}:{port}")
                            };
                            self.saved_host = Some(self.target.clone());
                            self.log(format!(
                                "Connected to {} at {} · Android {} (API {}) · {}",
                                device_label(&info),
                                host,
                                if info.android_version.is_empty() { "?" } else { &info.android_version },
                                info.sdk,
                                if info.abi.is_empty() { "unknown ABI" } else { &info.abi }
                            ));
                            if info.lunar_installed {
                                self.log(format!(
                                    "Lunar Launcher {} is already installed.",
                                    info.lunar_version.as_deref().unwrap_or("(unknown version)")
                                ));
                            }
                            self.device = Some(info);
                            self.host = Some(host);
                            self.port = port;
                            self.connect_error = None;
                            self.install_error = None;
                            self.uninstall_confirm = false;
                            self.maintenance_action = None;
                            self.maintenance_outcome = None;
                            self.maintenance_error = None;
                            self.result = None;
                        }
                        Err(message) => {
                            if !message.is_empty() {
                                self.connect_error = Some(message.clone());
                                self.log(format!("Connect failed: {message}"));
                            }
                            self.phase = Phase::Idle;
                        }
                    }
                }
                WorkerEvent::ReleaseFinished(result) => {
                    self.release_in_flight = false;
                    if result.ok {
                        if let Some(info) = result.release {
                            self.release_status = ReleaseStatus::Ready;
                            self.log(format!(
                                "Latest Lunar Launcher release: {} ({}{})",
                                info.tag,
                                info.name,
                                if info.size > 0 {
                                    format!(", {}", format_bytes(info.size))
                                } else {
                                    String::new()
                                }
                            ));
                            self.release = Some(info);
                            self.release_error = None;
                        } else {
                            self.release_status = ReleaseStatus::Error;
                            self.release = None;
                            self.release_error = Some("GitHub didn't return a release.".to_string());
                        }
                    } else {
                        self.release_status = ReleaseStatus::Error;
                        self.release = None;
                        let message = result
                            .error
                            .unwrap_or_else(|| "Couldn't check GitHub for releases.".to_string());
                        self.log(format!("Lunar Launcher release lookup: {message}"));
                        self.release_error = Some(message);
                    }
                }
                WorkerEvent::KeyboardReleaseFinished(result) => {
                    self.keyboard_release_in_flight = false;
                    if result.ok {
                        if let Some(info) = result.release {
                            self.keyboard_release_status = ReleaseStatus::Ready;
                            self.log(format!(
                                "Latest Lunar Keyboard release: {} ({}{})",
                                info.tag,
                                info.name,
                                if info.size > 0 {
                                    format!(", {}", format_bytes(info.size))
                                } else {
                                    String::new()
                                }
                            ));
                            self.keyboard_release = Some(info);
                            self.keyboard_release_error = None;
                        } else {
                            self.keyboard_release_status = ReleaseStatus::Error;
                            self.keyboard_release = None;
                            self.keyboard_release_error =
                                Some("GitHub didn't return a release.".to_string());
                        }
                    } else {
                        self.keyboard_release_status = ReleaseStatus::Error;
                        self.keyboard_release = None;
                        let message = result
                            .error
                            .unwrap_or_else(|| "Couldn't check GitHub for releases.".to_string());
                        self.log(format!("Lunar Keyboard release lookup: {message}"));
                        self.keyboard_release_error = Some(message);
                    }
                }
                WorkerEvent::Install(event) => match event {
                    InstallEvent::Stage(stage, update) => {
                        self.apply_stage(stage, update);
                    }
                    InstallEvent::Log(line) => self.log(line),
                    InstallEvent::Finished(result) => match result {
                        Ok(report) => {
                            self.phase = Phase::Done;
                            self.step = WizardStep::Done;
                            self.overall_progress = 1.0;
                            self.log(format!(
                                "Finished: Lunar Launcher {} installed.",
                                if report.version.is_empty() {
                                    "(version unknown)"
                                } else {
                                    &report.version
                                }
                            ));
                            for warning in &report.warnings {
                                self.log(format!("Warning: {warning}"));
                            }
                            if let Some(device) = &mut self.device {
                                device.lunar_installed = true;
                                if !report.version.is_empty() {
                                    device.lunar_version = Some(report.version.clone());
                                }
                            }
                            self.result = Some(report);
                        }
                        Err(failure) => {
                            self.phase = if self.device.is_some() {
                                Phase::Connected
                            } else {
                                Phase::Idle
                            };
                            self.log(format!("Install failed: {}", failure.message));
                            if let Some(output) = &failure.output {
                                if !output.trim().is_empty() {
                                    self.log(output.clone());
                                }
                            }
                            self.install_error = Some(failure);
                        }
                    },
                },
                WorkerEvent::MaintenanceLog(line) => self.log(line),
                WorkerEvent::MaintenanceFinished(result) => match result {
                    Ok(outcome) => {
                        self.phase = Phase::Connected;
                        self.maintenance_action = None;
                        self.maintenance_error = None;
                        match &outcome {
                            MaintenanceOutcome::Uninstalled(report) => {
                                self.log(format!(
                                    "Finished: Lunar Launcher uninstalled. Home is now {}.",
                                    launcher_display_name(&report.home.fallback_package)
                                ));
                                if let Some(device) = &mut self.device {
                                    device.lunar_installed = false;
                                    device.lunar_version = None;
                                }
                                self.result = None;
                                self.stages.clear();
                                self.overall_progress = 0.0;
                                for warning in &report.warnings {
                                    self.log(format!("Warning: {warning}"));
                                }
                            }
                            MaintenanceOutcome::HomeRestored(report) => {
                                self.log(format!(
                                    "Finished: Home restored to {} ({}).",
                                    launcher_display_name(&report.fallback_package),
                                    report.fallback_component
                                ));
                            }
                        }
                        self.step = WizardStep::Connect;
                        self.maintenance_outcome = Some(outcome);
                    }
                    Err(failure) => {
                        self.phase = Phase::Connected;
                        self.maintenance_action = None;
                        self.log(format!("Home/uninstall action failed: {}", failure.message));
                        if let Some(output) = &failure.output {
                            if !output.trim().is_empty() {
                                self.log(output.clone());
                            }
                        }
                        self.maintenance_error = Some(failure);
                    }
                },
            }
        }
        if changed {
            ctx.request_repaint();
        }
    }

    fn apply_stage(&mut self, id: InstallStageId, update: StageUpdate) {
        if let Some(stage) = self.stages.iter_mut().find(|stage| stage.id == id) {
            stage.status = match update.status {
                StageStatus::Active => StageUiStatus::Active,
                StageStatus::Done => StageUiStatus::Done,
                StageStatus::Warning => StageUiStatus::Warning,
                StageStatus::Error => StageUiStatus::Error,
                StageStatus::Skipped => StageUiStatus::Skipped,
            };
            if update.progress.is_some() {
                stage.progress = update.progress;
            }
            if update.detail.is_some() {
                stage.detail = update.detail;
            } else if update.status == StageStatus::Active && update.progress.is_some() {
                stage.detail = Some(format_percent(update.progress.unwrap_or(0.0)));
            } else if update.status == StageStatus::Active {
                stage.detail = None;
            }
        }
        self.overall_progress = compute_overall_progress(&self.stages);
    }

    pub fn progress_title(&self) -> &'static str {
        if self.phase == Phase::Installing {
            if let Some(stage) = self.stages.iter().find(|stage| stage.status == StageUiStatus::Active) {
                return stage.label;
            }
            return "Starting…";
        }
        if self.phase == Phase::Done {
            return "Install complete";
        }
        if self.install_error.is_some() {
            return "Install failed";
        }
        "Installing Lunar…"
    }
}

fn stage_label(id: InstallStageId) -> &'static str {
    match id {
        InstallStageId::Download => "Getting Lunar from GitHub",
        InstallStageId::Push => "Sending Lunar to the Android box",
        InstallStageId::Install => "Installing Lunar Launcher",
        InstallStageId::Home => "Setting Lunar Launcher as Home",
        InstallStageId::Keyboard => "Installing & enabling Lunar Keyboard",
        InstallStageId::Launch => "Opening Lunar Launcher on the Android box",
    }
}

fn stage_plan(options: InstallOptions, uses_download: bool) -> Vec<StageUi> {
    let mut ids = Vec::new();
    if uses_download {
        ids.push(InstallStageId::Download);
    }
    ids.push(InstallStageId::Push);
    ids.push(InstallStageId::Install);
    if options.set_home {
        ids.push(InstallStageId::Home);
    }
    if options.set_keyboard {
        ids.push(InstallStageId::Keyboard);
    }
    if options.launch {
        ids.push(InstallStageId::Launch);
    }
    ids.into_iter()
        .map(|id| StageUi {
            id,
            label: stage_label(id),
            status: StageUiStatus::Pending,
            detail: None,
            progress: None,
        })
        .collect()
}

fn stage_weight(id: InstallStageId) -> f32 {
    match id {
        InstallStageId::Download => 16.0,
        InstallStageId::Push => 34.0,
        InstallStageId::Install => 22.0,
        InstallStageId::Home => 9.0,
        InstallStageId::Keyboard => 9.0,
        InstallStageId::Launch => 10.0,
    }
}

fn compute_overall_progress(stages: &[StageUi]) -> f32 {
    if stages.is_empty() {
        return 0.0;
    }
    let total: f32 = stages.iter().map(|stage| stage_weight(stage.id)).sum();
    if total <= 0.0 {
        return 0.0;
    }
    let mut completed = 0.0;
    for stage in stages {
        let weight = stage_weight(stage.id);
        match stage.status {
            StageUiStatus::Done
            | StageUiStatus::Warning
            | StageUiStatus::Error
            | StageUiStatus::Skipped => completed += weight,
            StageUiStatus::Active
                if matches!(stage.id, InstallStageId::Download | InstallStageId::Push) =>
            {
                completed += weight * stage.progress.unwrap_or(0.0).clamp(0.0, 1.0);
            }
            _ => {}
        }
    }
    (completed / total).clamp(0.0, 1.0)
}

fn friendly_connect_error(error: AdbError, host: &str, port: u16) -> String {
    match error {
        AdbError::Cancelled => String::new(),
        AdbError::ConnectRefused(_) => format!(
            "Nothing is listening on {host}:{port}. Check the Android box's IP address and turn Network debugging off and on again."
        ),
        AdbError::ConnectTimeout(_) | AdbError::Timeout(_) => format!(
            "The Android box at {host} didn't answer on port {port}. Make sure Network debugging is on and the box is on the same network."
        ),
        AdbError::AuthTimeout => {
            "The Android box didn't answer the Allow debugging prompt. Try again and choose Allow on the box with its remote.".to_string()
        }
        AdbError::AuthRejected => {
            "The Android box rejected this computer's debugging key. Choose Allow on the box's debugging prompt, then try again.".to_string()
        }
        AdbError::Network(message) => {
            if message.to_lowercase().contains("resolve") {
                format!("Couldn't find “{host}”. Check the IP address.")
            } else {
                format!("This computer couldn't reach {host}. Make sure the Android box and this computer are on the same home network ({message}).")
            }
        }
        AdbError::Protocol(message) => format!(
            "The Android box closed the connection or isn't speaking ADB ({message}). Check that Network debugging is on and try again."
        ),
        AdbError::Key(message) => message,
    }
}

fn data_dir() -> PathBuf {
    if let Ok(override_dir) = std::env::var(ENV_USER_DATA_DIR) {
        if !override_dir.trim().is_empty() {
            return PathBuf::from(override_dir);
        }
    }
    dirs::config_dir()
        .unwrap_or_else(|| PathBuf::from("."))
        .join(DATA_DIR_NAME)
}

fn load_config(data_dir: &Path) -> Config {
    let path = data_dir.join("config.json");
    fs::read_to_string(&path)
        .ok()
        .and_then(|contents| serde_json::from_str::<Config>(&contents).ok())
        .unwrap_or_default()
}

fn save_last_host(data_dir: &Path, host: &str) -> Result<(), String> {
    fs::create_dir_all(data_dir).map_err(|error| error.to_string())?;
    let config = Config {
        last_host: Some(host.to_string()),
    };
    let path = data_dir.join("config.json");
    let temp = data_dir.join("config.json.tmp");
    fs::write(
        &temp,
        serde_json::to_string_pretty(&config).map_err(|error| error.to_string())? + "\n",
    )
    .map_err(|error| error.to_string())?;
    let _ = fs::remove_file(&path);
    fs::rename(&temp, &path).map_err(|error| error.to_string())?;
    Ok(())
}
