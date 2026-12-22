//! Pure formatting helpers ported from Kotlin `core/Formatters.kt`.

use sha2::{Digest, Sha256};

pub fn sha256_hex(value: &str) -> String {
    let mut hasher = Sha256::new();
    hasher.update(value.as_bytes());
    let digest = hasher.finalize();
    let mut out = String::with_capacity(digest.len() * 2);
    for byte in digest {
        use std::fmt::Write;
        let _ = write!(&mut out, "{byte:02x}");
    }
    out
}

pub fn format_timer(total_seconds: i64) -> String {
    let s = total_seconds.max(0);
    let hours = s / 3600;
    let minutes = (s % 3600) / 60;
    let seconds = s % 60;
    if hours > 0 {
        format!("{hours:02}:{minutes:02}:{seconds:02}")
    } else {
        format!("{minutes:02}:{seconds:02}")
    }
}

pub fn format_bytes(bytes: i64) -> String {
    let clamped = bytes.max(0);
    let value = clamped as f64;
    if value < 1024.0 {
        return format!("{clamped} Б");
    }
    let units = ["КБ", "МБ", "ГБ", "ТБ"];
    let mut v = value / 1024.0;
    let mut index = 0usize;
    while v >= 1024.0 && index < units.len() - 1 {
        v /= 1024.0;
        index += 1;
    }
    let rounded = (v * 10.0).round() / 10.0;
    let text = if (rounded - rounded.trunc()).abs() < 0.05 {
        format!("{}", rounded as i64)
    } else {
        format!("{rounded:.1}").replace('.', ",")
    };
    format!("{text} {}", units[index])
}

pub fn format_speed(bytes_per_second: i64) -> String {
    let mbps = bytes_per_second.max(0) as f64 * 8.0 / 1_000_000.0;
    format!("{mbps:.1}").replace('.', ",") + " Мбит/с"
}

/// Hides everything after the host (and query) of a subscription URL.
pub fn mask_subscription_url(url: Option<&str>) -> String {
    let Some(raw) = url.map(str::trim).filter(|value| !value.is_empty()) else {
        return "локальный импорт".into();
    };
    let Some((scheme, rest)) = raw.split_once("://") else {
        return "https://••••".into();
    };
    let authority = rest.split(['/', '?', '#']).next().unwrap_or("");
    let host_port = authority.rsplit('@').next().unwrap_or(authority);
    if host_port.is_empty() {
        return "https://••••".into();
    }
    format!("{scheme}://{host_port}/••••")
}

/// Mirrors `cleanProfileName`: trim, collapse whitespace, default "Профиль", max 64 chars.
pub fn clean_profile_name(raw: Option<&str>) -> String {
    let joined = raw
        .unwrap_or("")
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ");
    let text = if joined.is_empty() {
        "Профиль".to_string()
    } else {
        joined
    };
    text.chars().take(64).collect()
}
