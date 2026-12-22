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
            "url": "https://www.gstatic.com/generate_204",
            "interval": if settings.auto_select_server { "3m" } else { "10m" },
            "tolerance": 50,
            "interrupt_exist_connections": false,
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

        let mut config = json!({
            "log": {"level": "info", "timestamp": true},
            "dns": {
                "servers": [
                    {"type": "https", "tag": Self::DNS_BOOTSTRAP_TAG, "server": "1.1.1.1"},
                    {"type": "https", "tag": Self::DNS_REMOTE_TAG, "server": "1.1.1.1", "detour": Self::PROXY_TAG}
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
