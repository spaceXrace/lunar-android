pub const LAUNCHER_PACKAGE: &str = "dev.lunar.launcher";
pub const HOME_ACTIVITY: &str = "dev.lunar.launcher/.MainActivity";
pub const HOME_ACCESSIBILITY_SERVICE: &str =
    "dev.lunar.launcher/dev.lunar.launcher.service.HomeAccessibilityService";
pub const LAUNCHER_PERMISSIONS: [&str; 1] = ["android.permission.READ_TV_LISTINGS"];

pub const KEYBOARD_PACKAGE: &str = "dev.lunar.keyboard";
pub const IME_ID: &str = "dev.lunar.keyboard/.LunarImeService";
pub const KEYBOARD_PERMISSIONS: [&str; 1] = ["android.permission.RECORD_AUDIO"];

/// Backup Home launchers that Lunar may enable before taking over Home or
/// before uninstalling itself. Order is preference order.
pub const FALLBACK_LAUNCHERS: [&str; 3] = [
    "com.spocky.projengmenu",
    "com.google.android.tvlauncher",
    "com.google.android.apps.tv.launcherx",
];

pub const MIN_SDK: u32 = 29;
pub const DEVICE_LAUNCHER_APK_PATH: &str = "/data/local/tmp/lunar-launcher.apk";
pub const DEVICE_KEYBOARD_APK_PATH: &str = "/data/local/tmp/lunar-keyboard.apk";

/// Kept in sync with the Android release workflow.
pub const LAUNCHER_REPO: &str = "spaceXrace/lunar-android";
pub const LAUNCHER_RELEASES_API: &str =
    "https://api.github.com/repos/spaceXrace/lunar-android/releases/latest";
pub const LAUNCHER_RELEASES_URL: &str = "https://github.com/spaceXrace/lunar-android/releases";
pub const LAUNCHER_REPO_URL: &str = "https://github.com/spaceXrace/lunar-android";

pub const KEYBOARD_REPO: &str = "spaceXrace/lunar-keyboard";
pub const KEYBOARD_RELEASES_API: &str =
    "https://api.github.com/repos/spaceXrace/lunar-keyboard/releases/latest";
pub const KEYBOARD_RELEASES_URL: &str = "https://github.com/spaceXrace/lunar-keyboard/releases";
pub const KEYBOARD_REPO_URL: &str = "https://github.com/spaceXrace/lunar-keyboard";

pub const DEFAULT_ADB_PORT: u16 = 5555;

pub const ENV_USER_DATA_DIR: &str = "LUNAR_USER_DATA_DIR";
pub const ENV_GITHUB_TOKEN: &str = "LUNAR_GITHUB_TOKEN";
pub const ENV_LIVE_ADB: &str = "LUNAR_LIVE_ADB";
pub const ENV_ADBKEY_PATH: &str = "LUNAR_ADBKEY_PATH";
pub const ENV_APK_PATH: &str = "LUNAR_APK_PATH";
pub const ENV_KEYBOARD_APK_PATH: &str = "LUNAR_KEYBOARD_APK_PATH";
pub const ENV_DEVICE_ADDR: &str = "LUNAR_DEVICE_ADDR";
pub const ENV_LEGACY_DEVICE_ADDR: &str = "SHIELD_ADDR";

pub const DATA_DIR_NAME: &str = "Lunar Installer";
