//! Port of Kotlin `core/ConfigBuilder.kt`.
//! The output is the same sing-box 1.14.10 configuration contract:
//! TUN inbound, DoH bootstrap/remote DNS, selector + urltest, local binary rule-sets.

use std::collections::HashSet;
use std::fmt;
use std::path::Path;

use serde_json::{json, Map, Value};

use crate::models::{AppSettings, Profile, RoutingMode};

pub struct ConfigBuilder;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ConfigError(pub String);

impl fmt::Display for ConfigError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.0)
    }
}
impl std::error::Error for ConfigError {}

impl ConfigBuilder {
    pub const PROXY_TAG: &'static str = "proxy";
    pub const AUTO_TAG: &'static str = "auto";
    pub const DIRECT_TAG: &'static str = "direct";
    pub const DNS_BOOTSTRAP_TAG: &'static str = "dns-bootstrap";
    pub const DNS_REMOTE_TAG: &'static str = "dns-remote";

    pub fn build(
        selected: &Profile,
        all_profiles: &[Profile],
        settings: &AppSettings,
        rule_dir: &Path,
    ) -> Result<String, ConfigError> {
        // Same as Kotlin: profiles = (allProfiles + selected if missing).distinctBy(id)
        let mut profiles: Vec<&Profile> = Vec::new();
        let mut seen: HashSet<&str> = HashSet::new();
        for profile in all_profiles {
            if seen.insert(profile.id.as_str()) {
                profiles.push(profile);
            }
        }
        if seen.insert(selected.id.as_str()) {
            profiles.push(selected);
        }

        let profile_tags: Vec<Value> = profiles
            .iter()
            .map(|p| Value::String(p.id.clone()))
            .collect();
        let mut selector_members = vec![Value::String(Self::AUTO_TAG.into())];
        selector_members.extend(profile_tags.iter().cloned());

        let mut outbounds: Vec<Value> = Vec::new();
        outbounds.push(json!({
            "type": "selector",
            "tag": Self::PROXY_TAG,
            "outbounds": selector_members,
            "default": if settings.auto_select_server { Self::AUTO_TAG } else { selected.id.as_str() },
        }));
        outbounds.push(json!({
            "type": "urltest",
            "tag": Self::AUTO_TAG,
            "outbounds": profile_tags,
            // Plain HTTP avoids one extra TLS handshake per probe and gives a stable HTTP RTT
            // through the node (similar to TCP/HTTP ping in other clients).
            "url": "http://cp.cloudflare.com/generate_204",
            "interval": if settings.auto_select_server { "3m" } else { "10m" },
            // Tighten auto-select so the fastest measured node is actually picked instead of
            // keeping a current node that is up to 50 ms slower.
            "tolerance": 20,
            "interrupt_exist_connections": settings.auto_select_server,
        }));

        let mut endpoints: Vec<Value> = Vec::new();
        for profile in &profiles {
            let Some(mut outbound) = profile.outbound.as_object().cloned() else {
                return Err(ConfigError(format!(
                    "Повреждённый профиль «{}»",
                    profile.name
                )));
            };
            let old_tag = outbound
                .get("tag")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();
            let detour = outbound
                .get("detour")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();
            if detour == Self::PROXY_TAG
                || detour == Self::AUTO_TAG
                || detour == old_tag
                || detour == profile.id
            {
                outbound.remove("detour");
            }
            outbound.insert("tag".into(), Value::String(profile.id.clone()));
            let is_endpoint = profile.profile_type.eq_ignore_ascii_case("wireguard")
                || outbound
                    .get("type")
                    .and_then(Value::as_str)
                    .is_some_and(|kind| kind.eq_ignore_ascii_case("wireguard"))
                || outbound.contains_key("peers");
            if is_endpoint {
                endpoints.push(Value::Object(outbound));
            } else {
                outbounds.push(Value::Object(outbound));
            }
        }
        outbounds.push(json!({"type": "direct", "tag": Self::DIRECT_TAG}));

        let mut rules: Vec<Value> = vec![
            json!({"action": "sniff"}),
            json!({"protocol": "dns", "action": "hijack-dns"}),
            json!({"ip_is_private": true, "action": "route", "outbound": Self::DIRECT_TAG}),
        ];
        for rule in &settings.custom_rules {
            let Some(mut matcher) = route_rule_matcher(&rule.value) else { continue };
            match rule.action.to_ascii_uppercase().as_str() {
                "BLOCK" => { matcher.insert("action".into(), Value::String("reject".into())); }
                "DIRECT" => {
                    matcher.insert("action".into(), Value::String("route".into()));
                    matcher.insert("outbound".into(), Value::String(Self::DIRECT_TAG.into()));
                }
                _ => {
                    matcher.insert("action".into(), Value::String("route".into()));
                    matcher.insert("outbound".into(), Value::String(Self::PROXY_TAG.into()));
                }
            }
            rules.push(Value::Object(matcher));
        }
        let mut rule_sets: Vec<Value> = Vec::new();
        let smart = settings.routing_mode == RoutingMode::Smart;

        if settings.block_ads {
            rule_sets.push(local_rule_set("ads", "geosite-ads.srs", rule_dir));
            rules.push(json!({"rule_set": ["ads"], "action": "reject"}));
        }
        if smart && settings.bypass_ru {
            rule_sets.push(local_rule_set("geosite-ru", "geosite-ru.srs", rule_dir));
            rule_sets.push(local_rule_set("geoip-ru", "geoip-ru.srs", rule_dir));
            rules.push(json!({"rule_set": ["geosite-ru"], "action": "route", "outbound": Self::DIRECT_TAG}));
            rules.push(
                json!({"rule_set": ["geoip-ru"], "action": "route", "outbound": Self::DIRECT_TAG}),
            );
        }

        let mut route = Map::new();
        route.insert("auto_detect_interface".into(), Value::Bool(true));
        route.insert(
            "default_domain_resolver".into(),
            Value::String(Self::DNS_BOOTSTRAP_TAG.into()),
        );
        route.insert("final".into(), Value::String(Self::PROXY_TAG.into()));
        route.insert("rules".into(), Value::Array(rules));
        if !rule_sets.is_empty() {
            route.insert("rule_set".into(), Value::Array(rule_sets));
        }

        let dns_server = dns_server(settings);
        let mut remote_dns = json!({
            "type": "https", "tag": Self::DNS_REMOTE_TAG, "server": dns_server, "detour": Self::PROXY_TAG
        });
        if !is_ip_literal(&dns_server) {
            remote_dns["domain_resolver"] = Value::String(Self::DNS_BOOTSTRAP_TAG.into());
        }
        let mut config = json!({
            "log": {"level": "info", "timestamp": true},
            "dns": {
                "servers": [
                    {"type": "https", "tag": Self::DNS_BOOTSTRAP_TAG, "server": "1.1.1.1"},
                    remote_dns
                ],
                "final": Self::DNS_REMOTE_TAG,
                "strategy": "prefer_ipv4"
            },
            "inbounds": [{
                "type": "tun",
                "tag": "tun-in",
                "interface_name": "tun0",
                "address": ["172.19.0.1/30", "fdfe:dcba:9876::1/126"],
                "mtu": 9000,
                "auto_route": true,
                "strict_route": true,
                "stack": "mixed",
                "dns_mode": "hijack"
            }],
            "outbounds": outbounds,
            "route": Value::Object(route)
        });
        if !endpoints.is_empty() {
            if let Some(object) = config.as_object_mut() {
                object.insert("endpoints".into(), Value::Array(endpoints));
            }
        }
        serde_json::to_string_pretty(&config).map_err(|error| ConfigError(error.to_string()))
    }
}

fn local_rule_set(tag: &str, file_name: &str, rule_dir: &Path) -> Value {
    json!({
        "tag": tag,
        "type": "local",
        "format": "binary",
        "path": rule_dir.join(file_name).to_string_lossy()
    })
}

fn normalize_dns_host(raw: &str) -> String {
    let mut value = raw.trim().to_ascii_lowercase();
    for prefix in ["https://", "http://", "tls://"] {
        if let Some(rest) = value.strip_prefix(prefix) {
            value = rest.to_string();
        }
    }
    let value = value
        .split('/').next().unwrap_or("")
        .split('?').next().unwrap_or("")
        .split('#').next().unwrap_or("")
        .trim()
        .to_string();
    if value.starts_with('[') {
        if let Some(end) = value.find(']') {
            if end > 1 {
                return value[1..end].to_string();
            }
        }
    }
    let value = if value.matches(':').count() == 1 {
        value.split(':').next().unwrap_or("").to_string()
    } else {
        value
    };
    if !value.is_empty() && value.chars().all(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-' | ':')) {
        value
    } else {
        String::new()
    }
}

fn dns_server(settings: &AppSettings) -> String {
    match settings.dns_provider.to_ascii_uppercase().as_str() {
        "QUAD9" => "9.9.9.9".into(),
        "ADGUARD" => "94.140.14.14".into(),
        "GOOGLE" => "8.8.8.8".into(),
        "CUSTOM" => {
            let custom = normalize_dns_host(&settings.custom_dns);
            if custom.is_empty() { "1.1.1.1".into() } else { custom }
        }
        _ => "1.1.1.1".into(),
    }
}

fn is_ip_literal(host: &str) -> bool {
    host.contains(':') || (!host.is_empty() && host.chars().all(|c| c.is_ascii_digit() || c == '.'))
}

fn valid_ipv4(host: &str) -> bool {
    let parts: Vec<&str> = host.split('.').collect();
    parts.len() == 4 && parts.iter().all(|part| {
        !part.is_empty() && part.len() <= 3 && part.chars().all(|c| c.is_ascii_digit())
            && part.parse::<u16>().map(|n| n <= 255).unwrap_or(false)
    })
}

fn ip_cidr_rule(raw: &str) -> Option<Map<String, Value>> {
    let value = raw.trim().to_ascii_lowercase();
    if value.is_empty() || value.matches('/').count() > 1 { return None; }
    let (host, prefix_raw): (&str, Option<&str>) = match value.split_once('/') {
        Some((h, p)) => (h, Some(p)),
        None => (value.as_str(), None),
    };
    let prefix = match prefix_raw {
        Some(p) => Some(p.parse::<u16>().ok()?),
        None => None,
    };
    let cidr = if valid_ipv4(host) {
        if prefix.is_some_and(|p| p > 32) { return None; }
        format!("{}/{}", host, prefix.unwrap_or(32))
    } else if host.contains(':') && host.chars().all(|c| c.is_ascii_hexdigit() || matches!(c, ':' | '.')) {
        if prefix.is_some_and(|p| p > 128) { return None; }
        format!("{}/{}", host, prefix.unwrap_or(128))
    } else {
        return None;
    };
    let mut matcher = Map::new();
    matcher.insert("ip_cidr".into(), json!([cidr]));
    Some(matcher)
}

fn route_rule_matcher(raw: &str) -> Option<Map<String, Value>> {
    let value = raw.trim().to_ascii_lowercase();
    if value.is_empty() || value.len() > 253 || value.chars().any(char::is_whitespace) { return None; }
    if value.chars().all(|c| c.is_ascii_digit()) {
        let port: u16 = value.parse().ok()?;
        if port == 0 { return None; }
        let mut matcher = Map::new();
        matcher.insert("port".into(), json!([port]));
        return Some(matcher);
    }
    let has_domain_prefix = value.starts_with("full:") || value.starts_with("domain:") || value.starts_with("suffix:");
    if !has_domain_prefix && (value.contains('/') || value.contains(':') || valid_ipv4(&value)) {
        return ip_cidr_rule(&value);
    }
    let (kind, mut host) = if let Some(rest) = value.strip_prefix("full:") {
        ("domain", rest.to_string())
    } else if let Some(rest) = value.strip_prefix("domain:").or_else(|| value.strip_prefix("suffix:")) {
        ("domain_suffix", rest.to_string())
    } else {
        ("domain_suffix", value)
    };
    if let Some(rest) = host.strip_prefix("*.") { host = rest.to_string(); }
    let labels: Vec<&str> = host.split('.').collect();
    let valid = !host.is_empty() && host.len() <= 253 && host.chars().any(|c| c.is_alphabetic())
        && labels.iter().all(|label| {
            !label.is_empty() && label.len() <= 63 && !label.starts_with('-') && !label.ends_with('-')
                && label.chars().all(|c| c.is_ascii_alphanumeric() || c == '-')
        });
    if !valid { return None; }
    let mut matcher = Map::new();
    matcher.insert(kind.into(), json!([host]));
    Some(matcher)
}

/// Port of `ConfigBuilder.routingSummary`.
pub fn routing_summary(settings: &AppSettings) -> &'static str {
    if settings.routing_mode == RoutingMode::Global {
        "Все через VPN"
    } else if settings.bypass_ru {
        "Умная · РФ напрямую"
    } else {
        "Умная"
    }
}
