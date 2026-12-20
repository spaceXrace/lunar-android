use std::process::{Command, Stdio};
use std::time::{SystemTime, UNIX_EPOCH};

pub fn format_bytes(bytes: u64) -> String {
    if bytes == 0 {
        return "0 B".to_string();
    }
    let units = ["B", "KB", "MB", "GB"];
    let mut value = bytes as f64;
    let mut unit = 0usize;
    while value >= 1024.0 && unit < units.len() - 1 {
        value /= 1024.0;
        unit += 1;
    }
    let digits = if unit == 0 || value >= 100.0 {
        0
    } else if value >= 10.0 {
        1
    } else {
        2
    };
    format!("{:.*} {}", digits, value, units[unit])
}

pub fn format_percent(fraction: f32) -> String {
    let clamped = if fraction.is_finite() {
        fraction.clamp(0.0, 1.0)
    } else {
        0.0
    };
    format!("{}%", (clamped * 100.0).round() as i32)
}

pub fn timestamp() -> String {
    let secs = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0);
    let day = secs % 86_400;
    format!("{:02}:{:02}:{:02}", day / 3600, (day % 3600) / 60, day % 60)
}

pub fn platform_label() -> &'static str {
    if cfg!(target_os = "windows") {
        "Windows"
    } else if cfg!(target_os = "macos") {
        "macOS"
    } else if cfg!(target_os = "linux") {
        "Linux"
    } else {
        std::env::consts::OS
    }
}


pub fn open_url(url: &str) -> bool {
    #[cfg(target_os = "linux")]
    let mut command = {
        let mut command = Command::new("xdg-open");
        command.arg(url);
        command
    };
    #[cfg(target_os = "macos")]
    let mut command = {
        let mut command = Command::new("open");
        command.arg(url);
        command
    };
    #[cfg(target_os = "windows")]
    let mut command = {
        let mut command = Command::new("cmd");
        command.args(["/C", "start", "", url]);
        command
    };
    command
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .spawn()
        .is_ok()
}

/// Normalize a path typed or pasted into the local APK field.
///
/// Strips surrounding whitespace/quotes (Windows "Copy as path" adds quotes)
/// and decodes `file://` URIs, including percent-encoded spaces.
pub fn normalize_path_input(input: &str) -> String {
    let trimmed = input.trim();
    let unquoted = strip_matching_quotes(trimmed).trim();
    if unquoted.len() >= 7 && unquoted[..7].eq_ignore_ascii_case("file://") {
        return decode_file_uri(unquoted);
    }
    unquoted.to_string()
}

fn strip_matching_quotes(text: &str) -> &str {
    match (text.as_bytes().first(), text.as_bytes().last()) {
        (Some(b'"'), Some(b'"')) | (Some(b'\''), Some(b'\'')) if text.len() >= 2 => {
            &text[1..text.len() - 1]
        }
        _ => text,
    }
}

fn decode_file_uri(uri: &str) -> String {
    let rest = &uri[7..];
    let path_part = if rest.starts_with('/') {
        rest
    } else if rest.len() >= 10 && rest[..10].eq_ignore_ascii_case("localhost/") {
        &rest[9..]
    } else {
        return percent_decode(rest);
    };
    let decoded = percent_decode(path_part);
    let bytes = decoded.as_bytes();
    // `file:///C:/...` (Windows) becomes `C:/...`.
    if bytes.len() >= 3 && bytes[0] == b'/' && bytes[1].is_ascii_alphabetic() && bytes[2] == b':' {
        decoded[1..].to_string()
    } else {
        decoded
    }
}

fn percent_decode(text: &str) -> String {
    let bytes = text.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let (Some(hi), Some(lo)) = (hex_value(bytes[i + 1]), hex_value(bytes[i + 2])) {
                out.push((hi << 4) | lo);
                i += 3;
                continue;
            }
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

fn hex_value(byte: u8) -> Option<u8> {
    match byte {
        b'0'..=b'9' => Some(byte - b'0'),
        b'a'..=b'f' => Some(byte - b'a' + 10),
        b'A'..=b'F' => Some(byte - b'A' + 10),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normalizes_pasted_paths_and_file_uris() {
        assert_eq!(normalize_path_input("  \"/tmp/My App.apk\"  "), "/tmp/My App.apk");
        assert_eq!(normalize_path_input("'C:\\Apps\\lunar.apk'"), "C:\\Apps\\lunar.apk");
        assert_eq!(normalize_path_input("file:///tmp/My%20App.apk"), "/tmp/My App.apk");
        assert_eq!(
            normalize_path_input("file://localhost/tmp/other.apk"),
            "/tmp/other.apk"
        );
        assert_eq!(
            normalize_path_input("file:///C:/Users/Vincent/My%20App.apk"),
            "C:/Users/Vincent/My App.apk"
        );
    }
}
