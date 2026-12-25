//! Shared, platform-independent helpers for connection quality, config provenance and labels.
//! Kept dependency-free so Android (JNI) and the Windows desktop client can use the same rules.

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum LatencyGrade {
    Excellent,
    Good,
    Fair,
    Poor,
    Unknown,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct LatencySummary {
    pub samples: usize,
    pub median_ms: Option<i32>,
    pub jitter_ms: Option<i32>,
    pub grade: LatencyGrade,
}

/// Summarise the recent positive latency samples. Median is robust to one slow outlier;
/// jitter is the mean absolute change between adjacent samples (same meaning as the UI pill).
pub fn summarize_latency(history: &[i32]) -> LatencySummary {
    let recent: Vec<i32> = history.iter().copied().filter(|v| *v > 0).rev().take(24).collect::<Vec<_>>()
        .into_iter().rev().collect();
    if recent.is_empty() {
        return LatencySummary { samples: 0, median_ms: None, jitter_ms: None, grade: LatencyGrade::Unknown };
    }
    let sorted: Vec<i32> = {
        let mut s = recent.iter().copied().rev().take(16).collect::<Vec<_>>();
        s.sort_unstable();
        s
    };
    let m = sorted.len() / 2;
    let median = if sorted.len() % 2 == 0 { (sorted[m - 1] + sorted[m]) / 2 } else { sorted[m] };
    let jitter = if recent.len() >= 3 {
        let tail: Vec<i32> = recent.iter().copied().rev().take(8).collect::<Vec<_>>().into_iter().rev().collect();
        let mut sum = 0i64;
        for pair in tail.windows(2) { sum += (pair[1] - pair[0]).abs() as i64; }
        Some((sum as f64 / (tail.len() - 1) as f64).round() as i32)
    } else { None };
    let grade = match median {
        v if v < 60 => LatencyGrade::Excellent,
        v if v < 130 => LatencyGrade::Good,
        v if v < 250 => LatencyGrade::Fair,
        _ => LatencyGrade::Poor,
    };
    LatencySummary { samples: recent.len(), median_ms: Some(median), jitter_ms: jitter, grade }
}

/// Percentage of profiles that did not answer the latest URLTest round.
pub fn response_loss_percent(total_profiles: usize, responded: usize) -> Option<u8> {
    if total_profiles == 0 || responded > total_profiles { return if total_profiles > 0 { Some(0) } else { None }; }
    Some((((total_profiles - responded) * 100 + total_profiles / 2) / total_profiles).min(100) as u8)
}

/// Canonical source classification used by telemetry: local imports are always third-party;
/// only the official Artisha host (or its subdomains) is "own".
pub fn config_origin(profile_server: &str, subscription_host: &str, local_import: bool) -> &'static str {
    if local_import { return "third_party"; }
    let official = |host: &str| {
        let h = host.trim().trim_end_matches('.').to_ascii_lowercase();
        h == "artishavpn.hopto.org" || h.ends_with(".artishavpn.hopto.org")
    };
    if official(profile_server) || official(subscription_host) { "own" }
    else if !profile_server.trim().is_empty() || !subscription_host.trim().is_empty() { "third_party" }
    else { "" }
}

/// User-facing subscription label without URL path, credentials or query tokens.
pub fn subscription_label(title: &str, host: &str, local_import: bool) -> String {
    let t = title.trim();
    let h = host.trim().trim_matches('.').to_ascii_lowercase();
    let suffix = if local_import || h.is_empty() { "локальный импорт" } else { h.as_str() };
    let text = if t.is_empty() { suffix.to_string() } else if t.eq_ignore_ascii_case(suffix) { t.to_string() } else { format!("{} · {}", t, suffix) };
    text.chars().take(200).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn latency_summary_is_robust_and_classified() {
        let s = summarize_latency(&[50, 44, 46, 48, 45]);
        assert_eq!(s.samples, 5);
        assert_eq!(s.median_ms, Some(46));
        assert!(s.jitter_ms.is_some());
        assert!(matches!(s.grade, LatencyGrade::Excellent));
        assert_eq!(summarize_latency(&[]).grade, LatencyGrade::Unknown);
    }

    #[test]
    fn loss_and_origin_and_label() {
        assert_eq!(response_loss_percent(4, 3), Some(25));
        assert_eq!(response_loss_percent(0, 0), None);
        assert_eq!(config_origin("edge.artishavpn.hopto.org", "", false), "own");
        assert_eq!(config_origin("node.evil-artishavpn.hopto.org", "", false), "third_party");
        assert_eq!(config_origin("artishavpn.hopto.org", "", true), "third_party");
        assert_eq!(subscription_label("Provider X", "gw.provider.example", false), "Provider X · gw.provider.example");
        assert_eq!(subscription_label("", "", true), "локальный импорт");
    }
}
