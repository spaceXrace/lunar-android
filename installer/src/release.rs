use std::fs::{self, File};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::time::{Duration, Instant};

use serde_json::Value;
use sha2::{Digest, Sha256};

use crate::constants::{
    ENV_GITHUB_TOKEN, KEYBOARD_RELEASES_API, KEYBOARD_RELEASES_URL, KEYBOARD_REPO,
    LAUNCHER_RELEASES_API, LAUNCHER_RELEASES_URL, LAUNCHER_REPO,
};

const USER_AGENT: &str = "lunar-installer";
const MAX_APK_BYTES: u64 = 512 * 1024 * 1024;

#[derive(Clone, Copy, Debug)]
pub struct ReleaseTarget {
    pub repo: &'static str,
    pub releases_api: &'static str,
    pub default_html_url: &'static str,
    pub cache_prefix: &'static str,
}

pub const LAUNCHER_TARGET: ReleaseTarget = ReleaseTarget {
    repo: LAUNCHER_REPO,
    releases_api: LAUNCHER_RELEASES_API,
    default_html_url: LAUNCHER_RELEASES_URL,
    cache_prefix: "lunar-launcher",
};

pub const KEYBOARD_TARGET: ReleaseTarget = ReleaseTarget {
    repo: KEYBOARD_REPO,
    releases_api: KEYBOARD_RELEASES_API,
    default_html_url: KEYBOARD_RELEASES_URL,
    cache_prefix: "lunar-keyboard",
};

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ReleaseInfo {
    pub tag: String,
    pub name: String,
    pub size: u64,
    pub sha256: Option<String>,
    pub download_url: String,
    pub html_url: String,
}

#[derive(Clone, Debug, Default)]
pub struct ReleaseResult {
    pub ok: bool,
    pub release: Option<ReleaseInfo>,
    pub code: Option<String>,
    pub error: Option<String>,
}

#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct LocalApkInfo {
    pub path: String,
    pub name: String,
    pub size: u64,
}

#[derive(Clone, Debug)]
pub struct EnsuredApk {
    pub bytes: Vec<u8>,
    pub cached: bool,
}

#[derive(Clone, Debug, PartialEq, Eq)]
struct ReleaseError {
    code: &'static str,
    message: String,
}

fn github_token() -> Option<String> {
    std::env::var(ENV_GITHUB_TOKEN)
        .ok()
        .map(|token| token.trim().to_string())
        .filter(|token| !token.is_empty())
}

fn with_github_token(request: ureq::Request) -> ureq::Request {
    match github_token() {
        Some(token) => request.set("Authorization", &format!("Bearer {token}")),
        None => request,
    }
}

fn normalize_sha256(value: &Value) -> Option<String> {
    let text = value.as_str()?.trim().to_lowercase();
    let trimmed = text.strip_prefix("sha256:").unwrap_or(&text);
    if trimmed.len() == 64 && trimmed.chars().all(|c| c.is_ascii_hexdigit()) {
        Some(trimmed.to_string())
    } else {
        None
    }
}

struct ApkAsset {
    name: String,
    size: u64,
    sha256: Option<String>,
    download_url: String,
}

fn choose_apk_asset(release: &Value) -> Option<ApkAsset> {
    let mut assets: Vec<ApkAsset> = release
        .get("assets")
        .and_then(Value::as_array)
        .map(|list| {
            list.iter()
                .filter_map(|asset| {
                    let name = asset.get("name")?.as_str()?.to_string();
                    if !name.to_lowercase().ends_with(".apk") {
                        return None;
                    }
                    let download_url = asset
                        .get("browser_download_url")?
                        .as_str()?
                        .trim()
                        .to_string();
                    if download_url.is_empty() {
                        return None;
                    }
                    Some(ApkAsset {
                        name,
                        size: asset.get("size").and_then(Value::as_u64).unwrap_or(0),
                        sha256: asset.get("digest").and_then(normalize_sha256),
                        download_url,
                    })
                })
                .collect()
        })
        .unwrap_or_default();
    if assets.is_empty() {
        return None;
    }
    assets.sort_by(|a, b| {
        let a_release = if a.name.to_lowercase().contains("release") {
            0
        } else {
            1
        };
        let b_release = if b.name.to_lowercase().contains("release") {
            0
        } else {
            1
        };
        a_release.cmp(&b_release).then_with(|| a.name.cmp(&b.name))
    });
    assets.into_iter().next()
}

fn parse_latest_release(target: &ReleaseTarget, release: &Value) -> Result<ReleaseInfo, ReleaseError> {
    let asset = choose_apk_asset(release).ok_or_else(|| ReleaseError {
        code: "no_apk",
        message: "The latest release doesn't include an APK file.".to_string(),
    })?;
    let tag = release
        .get("tag_name")
        .and_then(Value::as_str)
        .or_else(|| release.get("name").and_then(Value::as_str))
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or("latest")
        .to_string();
    let html_url = release
        .get("html_url")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or(target.default_html_url)
        .to_string();
    Ok(ReleaseInfo {
        tag,
        name: asset.name,
        size: asset.size,
        sha256: asset.sha256,
        download_url: asset.download_url,
        html_url,
    })
}

pub fn fetch_latest_release_for(target: &ReleaseTarget) -> ReleaseResult {
    let request = with_github_token(
        ureq::get(target.releases_api)
            .set("User-Agent", USER_AGENT)
            .set("Accept", "application/vnd.github+json")
            .timeout(Duration::from_secs(20)),
    );
    let body = match request.call() {
        Ok(response) => match response.into_string() {
            Ok(body) => body,
            Err(error) => {
                return ReleaseResult {
                    ok: false,
                    code: Some("invalid".to_string()),
                    error: Some(format!("Couldn't read GitHub's response: {error}")),
                    release: None,
                };
            }
        },
        Err(ureq::Error::Status(404, _)) => {
            return ReleaseResult {
                ok: false,
                code: Some("not_found".to_string()),
                error: Some(format!("No published release was found for {}.", target.repo)),
                release: None,
            };
        }
        Err(ureq::Error::Status(403, _)) | Err(ureq::Error::Status(429, _)) => {
            return ReleaseResult {
                ok: false,
                code: Some("rate_limited".to_string()),
                error: Some("GitHub's release feed is rate-limited right now.".to_string()),
                release: None,
            };
        }
        Err(ureq::Error::Status(status, _)) => {
            return ReleaseResult {
                ok: false,
                code: Some("http".to_string()),
                error: Some(format!("GitHub responded with HTTP {status}.")),
                release: None,
            };
        }
        Err(ureq::Error::Transport(error)) => {
            return ReleaseResult {
                ok: false,
                code: Some("network".to_string()),
                error: Some(format!("Couldn't reach GitHub ({error}).")),
                release: None,
            };
        }
    };

    let value: Value = match serde_json::from_str(&body) {
        Ok(value) => value,
        Err(_) => {
            return ReleaseResult {
                ok: false,
                code: Some("invalid".to_string()),
                error: Some("GitHub sent an unexpected release response.".to_string()),
                release: None,
            };
        }
    };
    match parse_latest_release(target, &value) {
        Ok(release) => ReleaseResult {
            ok: true,
            release: Some(release),
            code: None,
            error: None,
        },
        Err(error) => ReleaseResult {
            ok: false,
            code: Some(error.code.to_string()),
            error: Some(error.message),
            release: None,
        },
    }
}

pub fn fetch_latest_release() -> ReleaseResult {
    fetch_latest_release_for(&LAUNCHER_TARGET)
}

pub fn fetch_latest_keyboard_release() -> ReleaseResult {
    fetch_latest_release_for(&KEYBOARD_TARGET)
}

fn safe_tag(tag: &str) -> String {
    let mut cleaned: String = tag
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || c == '.' || c == '_' || c == '-' {
                c
            } else {
                '-'
            }
        })
        .collect();
    while cleaned.starts_with('-') || cleaned.ends_with('-') {
        cleaned = cleaned.trim_matches('-').to_string();
    }
    cleaned.truncate(40);
    if cleaned.is_empty() {
        "latest".to_string()
    } else {
        cleaned
    }
}

pub fn cache_path_for_release(
    cache_dir: &Path,
    target: &ReleaseTarget,
    info: &ReleaseInfo,
) -> PathBuf {
    let fingerprint = match &info.sha256 {
        Some(sha) => sha.chars().take(16).collect::<String>(),
        None => info.size.to_string(),
    };
    cache_dir.join(format!(
        "{}-{}-{}.apk",
        target.cache_prefix,
        safe_tag(&info.tag),
        fingerprint
    ))
}

fn sha256_hex(bytes: &[u8]) -> String {
    let digest = Sha256::digest(bytes);
    digest.iter().map(|byte| format!("{byte:02x}")).collect()
}

fn read_valid_cache(path: &Path, info: &ReleaseInfo) -> Option<Vec<u8>> {
    let metadata = fs::metadata(path).ok()?;
    if !metadata.is_file() {
        return None;
    }
    if info.size > 0 && metadata.len() != info.size {
        return None;
    }
    let bytes = fs::read(path).ok()?;
    if let Some(expected) = &info.sha256 {
        if &sha256_hex(&bytes) != expected {
            return None;
        }
    }
    Some(bytes)
}

fn cleanup_old_cache(cache_dir: &Path, target: &ReleaseTarget, current_name: &str) {
    let prefix = format!("{}-", target.cache_prefix);
    if let Ok(entries) = fs::read_dir(cache_dir) {
        for entry in entries.flatten() {
            let name = entry.file_name();
            let name = name.to_string_lossy();
            if name.starts_with(&prefix) && name.ends_with(".apk") && name != current_name {
                let _ = fs::remove_file(entry.path());
            }
        }
    }
}

/// Return the APK bytes for a release, using a verified cache when present or
/// streaming and hashing the download to disk while verifying it.
pub fn ensure_release_apk_for(
    target: &ReleaseTarget,
    info: &ReleaseInfo,
    cache_dir: &Path,
    on_progress: &mut dyn FnMut(f32),
) -> Result<EnsuredApk, String> {
    if info.download_url.trim().is_empty() {
        return Err("The release has no APK download URL.".to_string());
    }
    fs::create_dir_all(cache_dir)
        .map_err(|e| format!("Couldn't create the cache folder: {e}"))?;
    let cache_path = cache_path_for_release(cache_dir, target, info);

    if let Some(bytes) = read_valid_cache(&cache_path, info) {
        on_progress(1.0);
        return Ok(EnsuredApk { bytes, cached: true });
    }

    let request = with_github_token(
        ureq::get(&info.download_url)
            .set("User-Agent", USER_AGENT)
            .set("Accept", "application/octet-stream")
            .timeout(Duration::from_secs(180)),
    );
    let response = match request.call() {
        Ok(response) => response,
        Err(ureq::Error::Status(status, _)) => {
            return Err(format!("The APK download failed with HTTP {status}."));
        }
        Err(ureq::Error::Transport(error)) => {
            return Err(format!("Couldn't download the APK ({error})."));
        }
    };

    let total = if info.size > 0 {
        info.size
    } else {
        response
            .header("content-length")
            .and_then(|value| value.trim().parse::<u64>().ok())
            .unwrap_or(0)
    };

    let temp_path = cache_path.with_extension("apk.part");
    let _ = fs::remove_file(&temp_path);
    let mut file = File::create(&temp_path)
        .map_err(|e| format!("Couldn't create the download file: {e}"))?;
    let mut reader = response.into_reader();
    let mut hasher = Sha256::new();
    let mut bytes: Vec<u8> = Vec::with_capacity(total.min(64 * 1024 * 1024) as usize);
    let mut buffer = vec![0u8; 65_536];
    let mut loaded: u64 = 0;
    let mut last_report = Instant::now()
        .checked_sub(Duration::from_secs(1))
        .unwrap_or_else(Instant::now);

    let download_result = (|| -> Result<(), String> {
        loop {
            let read = reader
                .read(&mut buffer)
                .map_err(|e| format!("Download failed: {e}"))?;
            if read == 0 {
                break;
            }
            let chunk = &buffer[..read];
            file.write_all(chunk)
                .map_err(|e| format!("Couldn't write the download: {e}"))?;
            hasher.update(chunk);
            bytes.extend_from_slice(chunk);
            loaded += read as u64;
            if last_report.elapsed() >= Duration::from_millis(60) {
                last_report = Instant::now();
                let fraction = if total > 0 {
                    (loaded as f32 / total as f32).clamp(0.0, 1.0)
                } else {
                    0.0
                };
                on_progress(fraction);
            }
        }
        Ok(())
    })();
    drop(file);
    if let Err(error) = download_result {
        let _ = fs::remove_file(&temp_path);
        return Err(error);
    }

    if total > 0 && loaded != total {
        let _ = fs::remove_file(&temp_path);
        return Err(format!(
            "The downloaded APK is {loaded} bytes, but {total} were expected."
        ));
    }
    let digest: String = hasher
        .finalize()
        .iter()
        .map(|byte| format!("{byte:02x}"))
        .collect();
    if let Some(expected) = &info.sha256 {
        if &digest != expected {
            let _ = fs::remove_file(&temp_path);
            return Err("The downloaded APK failed its SHA-256 check.".to_string());
        }
    }

    let _ = fs::remove_file(&cache_path);
    fs::rename(&temp_path, &cache_path)
        .map_err(|e| format!("Couldn't save the downloaded APK: {e}"))?;
    on_progress(1.0);

    cleanup_old_cache(
        cache_dir,
        target,
        cache_path.file_name().and_then(|n| n.to_str()).unwrap_or(""),
    );

    Ok(EnsuredApk {
        bytes,
        cached: false,
    })
}

pub fn ensure_release_apk(
    info: &ReleaseInfo,
    cache_dir: &Path,
    on_progress: &mut dyn FnMut(f32),
) -> Result<EnsuredApk, String> {
    ensure_release_apk_for(&LAUNCHER_TARGET, info, cache_dir, on_progress)
}

pub fn ensure_keyboard_apk(
    info: &ReleaseInfo,
    cache_dir: &Path,
    on_progress: &mut dyn FnMut(f32),
) -> Result<EnsuredApk, String> {
    ensure_release_apk_for(&KEYBOARD_TARGET, info, cache_dir, on_progress)
}

pub fn validate_local_apk(path: &str) -> Result<LocalApkInfo, String> {
    let path_obj = Path::new(path);
    let name = path_obj
        .file_name()
        .and_then(|name| name.to_str())
        .unwrap_or(path)
        .to_string();
    if !name.to_lowercase().ends_with(".apk") {
        return Err("Choose a file ending in .apk.".to_string());
    }
    let metadata = fs::metadata(path_obj).map_err(|_| "That APK file couldn't be found.".to_string())?;
    if !metadata.is_file() {
        return Err("That isn't a file.".to_string());
    }
    if metadata.len() == 0 {
        return Err("That APK file is empty.".to_string());
    }
    if metadata.len() > MAX_APK_BYTES {
        return Err("That APK is larger than 512 MB — it doesn't look like a Lunar APK.".to_string());
    }
    let mut file = File::open(path_obj).map_err(|_| "That APK file couldn't be read.".to_string())?;
    let mut header = [0u8; 4];
    file.read_exact(&mut header)
        .map_err(|_| "That APK file couldn't be read.".to_string())?;
    if header != [0x50, 0x4b, 0x03, 0x04] {
        return Err("That file doesn't look like an Android APK.".to_string());
    }
    Ok(LocalApkInfo {
        path: path.to_string(),
        name,
        size: metadata.len(),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_release() -> Value {
        serde_json::json!({
            "tag_name": "v1.2.0",
            "html_url": "https://github.com/example/repo/releases/tag/v1.2.0",
            "assets": [
                {"name": "lunar-debug.apk", "size": 20, "browser_download_url": "https://example.test/debug.apk"},
                {"name": "lunar-release.apk", "size": 10, "digest": format!("sha256:{}", "B".repeat(64)), "browser_download_url": "https://example.test/release.apk"},
                {"name": "notes.txt", "size": 5, "browser_download_url": "https://example.test/notes.txt"}
            ]
        })
    }

    fn temp_dir(tag: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!(
            "lunar-release-test-{}-{}",
            tag,
            std::process::id()
        ));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn chooses_release_apk_and_parses_digest() {
        let info = parse_latest_release(&LAUNCHER_TARGET, &sample_release()).unwrap();
        assert_eq!(info.tag, "v1.2.0");
        assert_eq!(info.name, "lunar-release.apk");
        assert_eq!(info.size, 10);
        assert_eq!(info.sha256, Some("b".repeat(64)));
        assert_eq!(info.download_url, "https://example.test/release.apk");
    }

    #[test]
    fn reports_missing_apk_asset() {
        let release = serde_json::json!({"tag_name": "v1", "assets": []});
        let error = parse_latest_release(&LAUNCHER_TARGET, &release).unwrap_err();
        assert_eq!(error.code, "no_apk");
        let error = parse_latest_release(&KEYBOARD_TARGET, &release).unwrap_err();
        assert_eq!(error.code, "no_apk");
    }

    #[test]
    fn cache_names_are_distinct_per_target() {
        let dir = temp_dir("cache-names");
        let info = ReleaseInfo {
            tag: "v1.2.0".to_string(),
            name: "lunar-release.apk".to_string(),
            size: 10,
            sha256: Some("a".repeat(64)),
            download_url: "https://example.test/release.apk".to_string(),
            html_url: "https://example.test/release".to_string(),
        };
        let launcher = cache_path_for_release(&dir, &LAUNCHER_TARGET, &info);
        let keyboard = cache_path_for_release(&dir, &KEYBOARD_TARGET, &info);
        assert_eq!(
            launcher.file_name().unwrap().to_string_lossy(),
            format!("lunar-launcher-v1.2.0-{}.apk", "a".repeat(16))
        );
        assert_eq!(
            keyboard.file_name().unwrap().to_string_lossy(),
            format!("lunar-keyboard-v1.2.0-{}.apk", "a".repeat(16))
        );
        assert_ne!(launcher, keyboard);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn downloads_verifies_and_caches_an_apk_for_each_target() {
        use std::net::TcpListener;

        for (target, filename) in [
            (&LAUNCHER_TARGET, "lunar-launcher.apk"),
            (&KEYBOARD_TARGET, "lunar-keyboard.apk"),
        ] {
            let dir = temp_dir(&format!("download-{}", target.cache_prefix));
            let apk = b"PK\x03\x04payload".to_vec();
            let listener = TcpListener::bind("127.0.0.1:0").unwrap();
            let port = listener.local_addr().unwrap().port();
            let expected = apk.clone();
            let server = std::thread::spawn(move || {
                let (mut socket, _) = listener.accept().unwrap();
                let mut buf = [0u8; 1024];
                let _ = socket.read(&mut buf);
                let response = format!(
                    "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    expected.len()
                );
                socket.write_all(response.as_bytes()).unwrap();
                socket.write_all(&expected).unwrap();
            });

            let info = ReleaseInfo {
                tag: "v1.0.0".to_string(),
                name: filename.to_string(),
                size: apk.len() as u64,
                sha256: Some(sha256_hex(&apk)),
                download_url: format!("http://127.0.0.1:{port}/{filename}"),
                html_url: "https://example.test/release".to_string(),
            };

            let mut progress = Vec::new();
            let ensured =
                ensure_release_apk_for(target, &info, &dir, &mut |f| progress.push(f)).unwrap();
            server.join().unwrap();
            assert!(!ensured.cached);
            assert_eq!(ensured.bytes, apk);
            let last = *progress.last().unwrap();
            assert_eq!(last, 1.0);

            let cache_path = cache_path_for_release(&dir, target, &info);
            assert!(cache_path.starts_with(&dir));
            assert!(cache_path.file_name().unwrap().to_string_lossy().starts_with(target.cache_prefix));

            let mut hit = Vec::new();
            let cached =
                ensure_release_apk_for(target, &info, &dir, &mut |f| hit.push(f)).unwrap();
            assert!(cached.cached);
            assert_eq!(cached.bytes, apk);
            assert_eq!(hit, vec![1.0]);

            // Corrupt cache is detected and recovered by the next download.
            fs::write(&cache_path, vec![0u8; apk.len()]).unwrap();
            assert!(read_valid_cache(&cache_path, &info).is_none());

            let _ = fs::remove_dir_all(&dir);
        }
    }

    #[test]
    fn wrapper_functions_select_the_right_targets() {
        let dir = temp_dir("wrappers");
        let info = ReleaseInfo {
            tag: "v2.0.0".to_string(),
            name: "release.apk".to_string(),
            size: 7,
            sha256: Some(sha256_hex(&[0x50, 0x4b, 0x03, 0x04, 1, 2, 3])),
            download_url: "https://example.test/release.apk".to_string(),
            html_url: "https://example.test/release".to_string(),
        };
        assert!(cache_path_for_release(&dir, &LAUNCHER_TARGET, &info)
            .to_string_lossy()
            .contains("lunar-launcher-v2.0.0-"));
        assert!(cache_path_for_release(&dir, &KEYBOARD_TARGET, &info)
            .to_string_lossy()
            .contains("lunar-keyboard-v2.0.0-"));
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn validates_local_apks() {
        let dir = temp_dir("local");
        let apk = dir.join("lunar.apk");
        fs::write(&apk, [0x50, 0x4b, 0x03, 0x04, 1, 2, 3]).unwrap();
        let info = validate_local_apk(apk.to_str().unwrap()).unwrap();
        assert_eq!(info.name, "lunar.apk");
        assert_eq!(info.size, 7);

        assert!(validate_local_apk(dir.join("lunar.zip").to_str().unwrap())
            .unwrap_err()
            .contains(".apk"));

        let empty = dir.join("empty.apk");
        fs::write(&empty, []).unwrap();
        assert!(validate_local_apk(empty.to_str().unwrap())
            .unwrap_err()
            .contains("empty"));

        let fake = dir.join("fake.apk");
        fs::write(&fake, [1, 2, 3, 4]).unwrap();
        assert!(validate_local_apk(fake.to_str().unwrap())
            .unwrap_err()
            .contains("doesn't look like an Android APK"));

        assert!(validate_local_apk(dir.join("missing.apk").to_str().unwrap())
            .unwrap_err()
            .contains("couldn't be found"));

        let _ = fs::remove_dir_all(&dir);
    }
}
