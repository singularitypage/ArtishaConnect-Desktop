//! Port of Kotlin `core/WireGuardConfigParser.kt`.
//! Parses wg-quick `.conf` text ([Interface] + one or more [Peer]) into a sing-box
//! WireGuard endpoint Profile.

use std::collections::HashMap;

use serde_json::{json, Value};

use crate::formatters::clean_profile_name;
use crate::models::Profile;
use crate::subscription::{profile_id, SubscriptionError};

pub fn looks_like_config(text: &str) -> bool {
    let mut has_interface = false;
    let mut has_peer = false;
    for raw in text.lines() {
        let line = raw.trim();
        if line.eq_ignore_ascii_case("[Interface]") {
            has_interface = true;
        } else if line.eq_ignore_ascii_case("[Peer]") {
            has_peer = true;
        }
        if has_interface && has_peer {
            return true;
        }
    }
    false
}

pub fn parse(text: &str, source_id: &str, profile_name: Option<&str>) -> Result<Vec<Profile>, SubscriptionError> {
    let mut sections: Vec<(String, HashMap<String, String>)> = Vec::new();
    for raw_line in text.lines() {
        let without_comment = raw_line.split('#').next().unwrap_or("").split(';').next().unwrap_or("");
        let line = without_comment.trim();
        if line.is_empty() {
            continue;
        }
        if line.starts_with('[') && line.ends_with(']') {
            let name = line[1..line.len() - 1].trim().to_ascii_lowercase();
            sections.push((name, HashMap::new()));
        } else if let Some((_, current)) = sections.last_mut() {
            if let Some(eq) = line.find('=') {
                if eq > 0 {
                    current.insert(line[..eq].trim().to_ascii_lowercase(), line[eq + 1..].trim().to_string());
                }
            }
        }
    }

    let iface = sections
        .iter()
        .find(|(name, _)| name == "interface")
        .map(|(_, fields)| fields)
        .ok_or_else(|| SubscriptionError("В WireGuard-конфиге нет секции [Interface]".into()))?;
    let peers: Vec<&HashMap<String, String>> = sections
        .iter()
        .filter(|(name, _)| name == "peer")
        .map(|(_, fields)| fields)
        .collect();
    if peers.is_empty() {
        return Err(SubscriptionError("В WireGuard-конфиге нет секции [Peer]".into()));
    }

    let private_key = iface
        .get("privatekey")
        .map(|value| value.trim())
        .filter(|value| !value.is_empty())
        .ok_or_else(|| SubscriptionError("В WireGuard-конфиге нет PrivateKey".into()))?;
    let addresses: Vec<String> = iface
        .get("address")
        .map(String::as_str)
        .unwrap_or("")
        .split(',')
        .map(str::trim)
        .filter(|value| !value.is_empty())
        .map(with_prefix)
        .collect();
    if addresses.is_empty() {
        return Err(SubscriptionError("В WireGuard-конфиге нет Address".into()));
    }

    let mut endpoint_peers: Vec<Value> = Vec::new();
    let mut first_host = String::new();
    let mut first_port: i64 = 0;
    for peer in peers {
        let public_key = peer.get("publickey").map(String::as_str).unwrap_or("").trim();
        if public_key.is_empty() {
            continue;
        }
        let endpoint = peer.get("endpoint").map(String::as_str).unwrap_or("");
        let Some((host, port)) = split_endpoint(endpoint) else {
            continue;
        };
        if first_host.is_empty() {
            first_host = host.clone();
            first_port = port as i64;
        }
        let mut json_peer = serde_json::Map::new();
        json_peer.insert("address".into(), Value::String(host));
        json_peer.insert("port".into(), json!(port));
        json_peer.insert("public_key".into(), Value::String(public_key.to_string()));
        json_peer.insert("allowed_ips".into(), json!(["0.0.0.0/0", "::/0"]));
        if let Some(preshared) = peer.get("presharedkey").map(|value| value.trim()).filter(|value| !value.is_empty()) {
            json_peer.insert("pre_shared_key".into(), Value::String(preshared.to_string()));
        }
        if let Some(keepalive) = peer.get("persistentkeepalive").and_then(|value| value.trim().parse::<i64>().ok()).filter(|value| *value > 0) {
            json_peer.insert("persistent_keepalive_interval".into(), json!(keepalive));
        }
        endpoint_peers.push(Value::Object(json_peer));
    }
    if first_host.is_empty() || !(1..=65535).contains(&first_port) {
        return Err(SubscriptionError("В WireGuard-конфиге не указан корректный Endpoint".into()));
    }

    let mut endpoint = serde_json::Map::new();
    endpoint.insert("type".into(), json!("wireguard"));
    endpoint.insert("address".into(), json!(addresses));
    endpoint.insert("private_key".into(), Value::String(private_key.to_string()));
    endpoint.insert("peers".into(), Value::Array(endpoint_peers));
    if let Some(mtu) = iface.get("mtu").and_then(|value| value.trim().parse::<i64>().ok()).filter(|value| (576..=65535).contains(value)) {
        endpoint.insert("mtu".into(), json!(mtu));
    }

    let name = clean_profile_name(Some(profile_name.filter(|value| !value.trim().is_empty()).unwrap_or("WireGuard")));
    let id = profile_id(source_id, &name, "wireguard", &first_host, first_port as u16);
    endpoint.insert("tag".into(), Value::String(id.clone()));
    Ok(vec![Profile {
        id,
        name,
        profile_type: "wireguard".into(),
        server: first_host,
        port: first_port as u16,
        outbound: Value::Object(endpoint),
        subscription_id: source_id.to_string(),
    }])
}

fn with_prefix(address: &str) -> String {
    if address.contains('/') {
        address.to_string()
    } else if address.contains(':') {
        format!("{address}/128")
    } else {
        format!("{address}/32")
    }
}

fn split_endpoint(raw: &str) -> Option<(String, u16)> {
    let value = raw.trim().trim_end_matches('/');
    if value.is_empty() {
        return None;
    }
    let (host, port_text) = if let Some(rest) = value.strip_prefix('[') {
        let close = rest.find(']')?;
        let after = &rest[close + 1..];
        let port = after.strip_prefix(':')?;
        (rest[..close].to_string(), port)
    } else {
        let colon = value.rfind(':')?;
        if colon == 0 {
            return None;
        }
        let host = &value[..colon];
        if host.contains(':') {
            return None;
        }
        (host.to_string(), &value[colon + 1..])
    };
    let port: u16 = port_text.trim().parse().ok()?;
    if host.is_empty() || !(1..=65535).contains(&port) {
        return None;
    }
    Some((host, port))
}
