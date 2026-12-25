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

/// Lowercase a host and discard the trailing DNS root dot.
pub fn normalize_host(raw: &str) -> String {
    raw.trim().trim_end_matches('.').to_lowercase()
}

/// Extract only the host from a subscription URL. Credentials, port, path, query and fragment
/// never survive this helper, so its result is safe to send to telemetry.
pub fn host_of_url(raw: &str) -> String {
    let value = raw.trim();
    let Some(scheme_end) = value.find("://") else { return String::new(); };
    let authority_and_rest = &value[scheme_end + 3..];
    let end = authority_and_rest.find(|c| matches!(c, '/' | '?' | '#')).unwrap_or(authority_and_rest.len());
    let mut authority = &authority_and_rest[..end];
    if let Some(at) = authority.rfind('@') {
        authority = &authority[at + 1..];
    }
    if authority.starts_with('[') {
        return authority.find(']').map(|close| normalize_host(&authority[1..close])).unwrap_or_default();
    }
    if let Some(colon) = authority.rfind(':') {
        authority = &authority[..colon];
    }
    normalize_host(authority)
}

/// Collapse whitespace and truncate by Unicode code points with an ellipsis.
pub fn one_line(raw: &str, max_chars: usize) -> String {
    let mut collapsed = String::new();
    let mut pending_space = false;
    for ch in raw.chars() {
        if ch.is_whitespace() {
            if !collapsed.is_empty() { pending_space = true; }
        } else {
            if pending_space { collapsed.push(' '); pending_space = false; }
            collapsed.push(ch);
        }
    }
    if collapsed.chars().count() <= max_chars { return collapsed; }
    let keep = max_chars.saturating_sub(1);
    let mut short: String = collapsed.chars().take(keep).collect();
    let trimmed = short.trim_end().len();
    short.truncate(trimmed);
    short.push('…');
    short
}

/// User-controlled subscription titles can contain pasted URLs/tokens. Never echo those back.
pub fn safe_title(raw: &str) -> String {
    let first = one_line(raw, 120);
    let mut out = String::new();
    let mut token = String::new();
    let flush = |token: &mut String, out: &mut String| {
        if token.contains("://") { out.push_str("ссылка"); } else { out.push_str(token); }
        token.clear();
    };
    for ch in first.chars() {
        if ch.is_whitespace() {
            flush(&mut token, &mut out);
            if !out.ends_with(' ') { out.push(' '); }
        } else {
            token.push(ch);
        }
    }
    flush(&mut token, &mut out);
    one_line(&out, 120)
}

/// Canonical source classification used by telemetry: local imports are always third-party;
/// only the official Artisha host (or its subdomains) is "own".
pub fn config_origin(profile_server: &str, subscription_host: &str, local_import: bool) -> &'static str {
    if local_import { return "third_party"; }
    let official = |host: &str| {
        let h = normalize_host(host);
        h == "artishavpn.hopto.org" || h.ends_with(".artishavpn.hopto.org")
    };
    if official(profile_server) || official(subscription_host) { "own" }
    else if !profile_server.trim().is_empty() || !subscription_host.trim().is_empty() { "third_party" }
    else { "" }
}

/// URL-based variant used by the JNI telemetry path: parse the host inside Rust first.
pub fn config_origin_for_url(profile_server: &str, subscription_url: &str, local_import: bool) -> &'static str {
    let host = host_of_url(subscription_url);
    config_origin(profile_server, &host, local_import)
}

/// User-facing subscription label without URL path, credentials or query tokens.
pub fn subscription_label(title: &str, host: &str, local_import: bool) -> String {
    let t = safe_title(title);
    let h = host.trim().trim_matches('.').to_ascii_lowercase();
    let suffix = if local_import || h.is_empty() { "локальный импорт" } else { h.as_str() };
    let text = if t.is_empty() { suffix.to_string() } else if t.eq_ignore_ascii_case(suffix) { t.to_string() } else { format!("{} · {}", t, suffix) };
    one_line(&text, 200)
}

/// Convenience wrapper for JNI clients which hold the raw subscription URL.
pub fn subscription_label_for_url(title: &str, subscription_url: &str, local_import: bool) -> String {
    let host = host_of_url(subscription_url);
    subscription_label(title, &host, local_import)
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

    #[test]
    fn host_extraction_never_leaks_credentials_or_tokens() {
        assert_eq!(host_of_url("https://user:pass@gw.provider.example:8443/sub/private-token?token=abc#frag"), "gw.provider.example");
        assert_eq!(host_of_url("https://Sub.ArtishaVPN.Hopto.ORG./sub/abc"), "sub.artishavpn.hopto.org");
        assert_eq!(host_of_url("not a url"), "");
        assert_eq!(host_of_url("https://[2001:db8::1]:8443/sub"), "2001:db8::1");
        assert_eq!(host_of_url("https://example.org"), "example.org");
    }

    #[test]
    fn subscription_labels_are_sanitized_and_compact() {
        assert_eq!(subscription_label("Provider X", "gw.provider.example", false), "Provider X · gw.provider.example");
        assert_eq!(subscription_label("Мой профиль", "", true), "Мой профиль · локальный импорт");
        let pasted = subscription_label("Мой https://provider.example/sub/secret-token?token=leak", "provider.example", false);
        assert!(pasted.contains("provider.example"));
        assert!(!pasted.contains("secret-token") && !pasted.contains("token=leak"));
        assert_eq!(subscription_label("", "Sub.ArtishaVPN.Hopto.ORG.", false), "sub.artishavpn.hopto.org");
        assert!(one_line("a\n\t b   c", 120) == "a b c");
        assert!(one_line("abcdef", 4).ends_with('…') && one_line("abcdef", 4).chars().count() == 4);
    }

    #[test]
    fn url_origin_matches_host_origin() {
        assert_eq!(config_origin_for_url("node.example", "https://artishavpn.hopto.org/sub/token", false), "own");
        assert_eq!(config_origin_for_url("evil.example", "https://evil.artishavpn.hopto.org.attacker.net/sub", false), "third_party");
        assert_eq!(config_origin_for_url("artishavpn.hopto.org", "https://artishavpn.hopto.org/sub", true), "third_party");
        assert_eq!(config_origin_for_url("", "", false), "");
    }
}
