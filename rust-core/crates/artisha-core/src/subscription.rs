//! Port of Kotlin `core/SubscriptionParser.kt` (pure text part, no networking yet).
//! The HTTP fetch (`fetch`) will move here in the Android-bridge stage.

use std::collections::{HashMap, HashSet};
use std::fmt::{self, Write as _};

use sha2::{Digest, Sha256};
use serde_json::{Map, Value};

use crate::formatters::clean_profile_name;
use crate::models::Profile;

const PROXY_TYPES: &[&str] = &[
    "vless",
    "vmess",
    "trojan",
    "hysteria2",
    "hysteria",
    "tuic",
    "shadowsocks",
    "anytls",
    "wireguard",
    "socks",
    "http",
    "ssh",
];
const SCHEMES: &[&str] = &[
    "vless://",
    "vmess://",
    "trojan://",
    "hysteria2://",
    "hy2://",
    "tuic://",
    "ss://",
    "anytls://",
];

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SubscriptionError(pub String);

impl fmt::Display for SubscriptionError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.0)
    }
}
impl std::error::Error for SubscriptionError {}

impl SubscriptionError {
    fn new(message: impl Into<String>) -> Self {
        Self(message.into())
    }
}

pub fn looks_like_remote_url(input: &str) -> bool {
    let value = input.trim();
    value
        .get(..8)
        .is_some_and(|p| p.eq_ignore_ascii_case("https://"))
        || value
            .get(..7)
            .is_some_and(|p| p.eq_ignore_ascii_case("http://"))
}

/// Mirrors `SubscriptionParser.profileId`: sha256(sourceId\0name\0type\0server\0port), first 14 hex.
pub fn profile_id(
    source_id: &str,
    name: &str,
    profile_type: &str,
    server: &str,
    port: u16,
) -> String {
    // Hash the same NUL-delimited material directly. The previous implementation
    // allocated three temporary strings (lowercase type/server and the joined input)
    // for every profile in a subscription; this keeps the byte-for-byte ID parity
    // while removing those allocations from the import hot path.
    let mut hasher = Sha256::new();
    hasher.update(source_id.as_bytes());
    hasher.update([0u8]);
    hasher.update(name.as_bytes());
    hasher.update([0u8]);
    for byte in profile_type.bytes() {
        hasher.update([byte.to_ascii_lowercase()]);
    }
    hasher.update([0u8]);
    for byte in server.bytes() {
        hasher.update([byte.to_ascii_lowercase()]);
    }
    hasher.update([0u8]);
    hasher.update(port.to_string().as_bytes());
    let digest = hasher.finalize();
    let mut out = String::with_capacity(14);
    for byte in &digest[..7] {
        let _ = write!(&mut out, "{byte:02x}");
    }
    out
}

pub struct SubscriptionParser;

impl SubscriptionParser {
    pub fn parse_text(input: &str, source_id: &str) -> Result<Vec<Profile>, SubscriptionError> {
        let trimmed = input.trim();
        let trimmed = trimmed.strip_prefix('\u{feff}').unwrap_or(trimmed);
        if trimmed.is_empty() {
            return Err(SubscriptionError::new("Сервер вернул пустой ответ"));
        }

        if crate::wireguard::looks_like_config(trimmed) {
            return crate::wireguard::parse(trimmed, source_id, None);
        }

        if trimmed.starts_with('{') || trimmed.starts_with('[') {
            if let Ok(profiles) = Self::parse_json_text(trimmed, source_id) {
                if !profiles.is_empty() {
                    return Ok(profiles);
                }
            }
        }

        let direct = Self::parse_links(trimmed, source_id);
        if !direct.is_empty() {
            return Ok(direct);
        }

        if let Some(decoded_bytes) = base64_decode(trimmed) {
            if let Ok(decoded) = String::from_utf8(decoded_bytes) {
                if !decoded.trim().is_empty() && decoded != trimmed {
                    let decoded_trimmed = decoded.trim();
                    let decoded_trimmed = decoded_trimmed
                        .strip_prefix('\u{feff}')
                        .unwrap_or(decoded_trimmed);
                    if decoded_trimmed.starts_with('{') || decoded_trimmed.starts_with('[') {
                        if let Ok(profiles) = Self::parse_json_text(decoded_trimmed, source_id) {
                            if !profiles.is_empty() {
                                return Ok(profiles);
                            }
                        }
                    }
                    let link_profiles = Self::parse_links(decoded_trimmed, source_id);
                    if !link_profiles.is_empty() {
                        return Ok(link_profiles);
                    }
                }
            }
        }

        Err(SubscriptionError::new(
            "Формат не распознан. Нужна подписка sing-box JSON или ссылки VLESS, Trojan, Hysteria2, TUIC, VMess, Shadowsocks.",
        ))
    }

    pub fn parse_json_text(text: &str, source_id: &str) -> Result<Vec<Profile>, SubscriptionError> {
        let value: Value = serde_json::from_str(text)
            .map_err(|_| SubscriptionError::new("Неизвестный формат JSON"))?;
        if crate::xray::looks_like_xray(&value) {
            let profiles = crate::xray::parse(&value, source_id);
            if !profiles.is_empty() {
                return Ok(profiles);
            }
        }
        match value {
            Value::Object(object) => {
                // Borrow the outbound array instead of cloning the whole JSON tree.
                let profiles = match object
                    .get("outbounds")
                    .and_then(Value::as_array)
                    .or_else(|| object.get("proxies").and_then(Value::as_array))
                {
                    Some(array) => parse_outbounds_array(array, source_id),
                    None => parse_outbound(&object, source_id).into_iter().collect(),
                };
                if profiles.is_empty() {
                    Err(SubscriptionError::new(
                        "В конфигурации нет поддерживаемых прокси-профилей",
                    ))
                } else {
                    Ok(profiles)
                }
            }
            Value::Array(array) => {
                let profiles = parse_outbounds_array(&array, source_id);
                if profiles.is_empty() {
                    Err(SubscriptionError::new(
                        "В списке нет поддерживаемых прокси-профилей",
                    ))
                } else {
                    Ok(profiles)
                }
            }
            _ => Err(SubscriptionError::new("Неизвестный формат JSON")),
        }
    }

    pub fn parse_links(text: &str, source_id: &str) -> Vec<Profile> {
        let mut result = Vec::new();
        let mut seen = HashSet::new();
        for token in text.split_whitespace() {
            // Case-insensitive prefix check without allocating a lowercase copy per token.
            if !SCHEMES.iter().any(|scheme| {
                token
                    .get(..scheme.len())
                    .is_some_and(|prefix| prefix.eq_ignore_ascii_case(scheme))
            }) {
                continue;
            }
            if let Ok(profile) = parse_link(token, source_id) {
                if seen.insert(profile.id.clone()) {
                    result.push(profile);
                }
            }
        }
        result
    }
}

fn parse_outbounds_array(array: &[Value], source_id: &str) -> Vec<Profile> {
    let mut result = Vec::new();
    let mut seen = HashSet::new();
    for item in array {
        let Some(object) = item.as_object() else {
            continue;
        };
        if let Some(profile) = parse_outbound(object, source_id) {
            if seen.insert(profile.id.clone()) {
                result.push(profile);
            }
        }
    }
    result
}

/// Converts one sing-box/Xray outbound object into a profile, or returns None for non-proxy entries.
fn parse_outbound(object: &Map<String, Value>, source_id: &str) -> Option<Profile> {
    let profile_type = get_string(object, "type").to_ascii_lowercase();
    if !PROXY_TYPES.contains(&profile_type.as_str()) {
        return None;
    }
    let server = get_string(object, "server").trim().to_string();
    let port = get_int(object, "server_port").filter(|p| (1..=65535).contains(p))?;
    if server.is_empty() {
        return None;
    }
    let name = clean_profile_name(Some(&get_string(object, "tag")));
    let id = profile_id(source_id, &name, &profile_type, &server, port as u16);
    let mut object = object.clone();
    object.insert("tag".to_string(), Value::String(id.clone()));
    Some(Profile {
        id,
        name,
        profile_type,
        server,
        port: port as u16,
        outbound: Value::Object(object),
        subscription_id: source_id.to_string(),
    })
}

fn parse_link(raw_link: &str, source_id: &str) -> Result<Profile, SubscriptionError> {
    let scheme = raw_link
        .split_once("://")
        .map(|(s, _)| s)
        .unwrap_or("")
        .to_ascii_lowercase();
    if scheme == "vmess" {
        return parse_vmess(raw_link, source_id);
    }
    if scheme == "ss" {
        return parse_shadowsocks(raw_link, source_id);
    }

    let (without_fragment, name) = match raw_link.find('#') {
        Some(index) => (
            &raw_link[..index],
            clean_profile_name(Some(&percent_decode(&raw_link[index + 1..]))),
        ),
        None => (raw_link, clean_profile_name(Some("Профиль"))),
    };
    let after_scheme = without_fragment
        .split_once("://")
        .map(|(_, rest)| rest)
        .unwrap_or(without_fragment);
    let (body, query) = match after_scheme.find('?') {
        Some(index) => (
            &after_scheme[..index],
            parse_query(&after_scheme[index + 1..]),
        ),
        None => (after_scheme, HashMap::new()),
    };
    let Some(at_index) = body.rfind('@') else {
        return Err(SubscriptionError::new(format!(
            "Некорректная ссылка {scheme}"
        )));
    };
    if at_index == 0 {
        return Err(SubscriptionError::new(format!(
            "Некорректная ссылка {scheme}"
        )));
    }
    let user_info = &body[..at_index];
    let (host, port) = parse_host_port(&body[at_index + 1..])?;
    let secret = percent_decode(user_info);
    let normalized_type = if scheme == "hy2" {
        "hysteria2".to_string()
    } else {
        scheme.clone()
    };

    let mut outbound = Map::new();
    insert_str(&mut outbound, "type", &normalized_type);
    insert_str(&mut outbound, "server", &host);
    outbound.insert("server_port".into(), Value::from(port));

    match normalized_type.as_str() {
        "vless" => {
            insert_str(&mut outbound, "uuid", &secret);
            if let Some(flow) = query.get("flow").filter(|value| !value.trim().is_empty()) {
                insert_str(&mut outbound, "flow", flow);
            }
            insert_str(&mut outbound, "packet_encoding", "xudp");
            let security = query.get("security").map(|s| s.to_ascii_lowercase());
            let default_tls = matches!(security.as_deref(), Some("tls" | "reality"));
            if let Some(tls) = build_tls(&query, &host, default_tls, None) {
                outbound.insert("tls".into(), tls);
            }
            if let Some(transport) = build_transport(&query) {
                outbound.insert("transport".into(), transport);
            }
        }
        "trojan" => {
            insert_str(&mut outbound, "password", &secret);
            let default_tls = query
                .get("security")
                .map(|s| s.to_ascii_lowercase())
                .as_deref()
                != Some("none");
            if let Some(tls) = build_tls(&query, &host, default_tls, None) {
                outbound.insert("tls".into(), tls);
            }
            if let Some(transport) = build_transport(&query) {
                outbound.insert("transport".into(), transport);
            }
        }
        "hysteria2" => {
            insert_str(&mut outbound, "password", &secret);
            if let Some(tls) = build_tls(&query, &host, true, Some(&["h3"])) {
                outbound.insert("tls".into(), tls);
            }
            if let Some(obfs) = query.get("obfs").filter(|value| !value.trim().is_empty()) {
                let mut obfs_object = Map::new();
                insert_str(&mut obfs_object, "type", obfs);
                insert_str(
                    &mut obfs_object,
                    "password",
                    query.get("obfs-password").map(String::as_str).unwrap_or(""),
                );
                outbound.insert("obfs".into(), Value::Object(obfs_object));
            }
            if let Some(up) = query.get("upmbps").and_then(|v| v.parse::<i64>().ok()) {
                outbound.insert("up_mbps".into(), Value::from(up));
            }
            if let Some(down) = query.get("downmbps").and_then(|v| v.parse::<i64>().ok()) {
                outbound.insert("down_mbps".into(), Value::from(down));
            }
            if let Some(mport) = query.get("mport").filter(|value| !value.trim().is_empty()) {
                outbound.insert(
                    "server_ports".into(),
                    Value::Array(vec![Value::String(mport.replace('-', ":"))]),
                );
            }
        }
        "tuic" => {
            let mut parts = secret.splitn(2, ':');
            let uuid = parts.next().unwrap_or("").to_string();
            let password = parts
                .next()
                .map(str::to_string)
                .or_else(|| query.get("password").cloned());
            insert_str(&mut outbound, "uuid", &uuid);
            if let Some(password) = password {
                insert_str(&mut outbound, "password", &password);
            }
            let congestion = query
                .get("congestion_control")
                .filter(|v| !v.trim().is_empty())
                .cloned()
                .unwrap_or_else(|| "bbr".into());
            let udp_mode = query
                .get("udp_relay_mode")
                .filter(|v| !v.trim().is_empty())
                .cloned()
                .unwrap_or_else(|| "native".into());
            insert_str(&mut outbound, "congestion_control", &congestion);
            insert_str(&mut outbound, "udp_relay_mode", &udp_mode);
            if let Some(tls) = build_tls(&query, &host, true, Some(&["h3"])) {
                outbound.insert("tls".into(), tls);
            }
        }
        "anytls" => {
            insert_str(&mut outbound, "password", &secret);
            if let Some(tls) = build_tls(&query, &host, true, None) {
                outbound.insert("tls".into(), tls);
            }
        }
        _ => {
            return Err(SubscriptionError::new(format!(
                "Протокол {scheme} пока не поддерживается"
            )))
        }
    }
    Ok(finalize(
        outbound,
        name,
        &normalized_type,
        &host,
        port,
        source_id,
    ))
}

fn build_tls(
    query: &HashMap<String, String>,
    host: &str,
    default_enabled: bool,
    default_alpn: Option<&[&str]>,
) -> Option<Value> {
    let security = query.get("security").map(|s| s.to_ascii_lowercase());
    let reality_key = query.get("pbk");
    let enabled = if security.as_deref() == Some("none") {
        false
    } else if matches!(security.as_deref(), Some("tls" | "reality")) {
        true
    } else if reality_key.is_some() {
        true
    } else {
        default_enabled
    };
    if !enabled {
        return None;
    }
    let mut tls = Map::new();
    tls.insert("enabled".into(), Value::Bool(true));
    let server_name = query
        .get("sni")
        .or_else(|| query.get("peer"))
        .or_else(|| query.get("servername"))
        .map(String::as_str)
        .unwrap_or(host);
    insert_str(&mut tls, "server_name", server_name);
    if let Some(fingerprint) = query
        .get("fp")
        .or_else(|| query.get("fingerprint"))
        .filter(|v| !v.trim().is_empty())
    {
        let mut utls = Map::new();
        utls.insert("enabled".into(), Value::Bool(true));
        insert_str(&mut utls, "fingerprint", fingerprint);
        tls.insert("utls".into(), Value::Object(utls));
    }
    if security.as_deref() == Some("reality") || reality_key.is_some() {
        let mut reality = Map::new();
        reality.insert("enabled".into(), Value::Bool(true));
        insert_str(
            &mut reality,
            "public_key",
            reality_key.map(String::as_str).unwrap_or(""),
        );
        insert_str(
            &mut reality,
            "short_id",
            query.get("sid").map(String::as_str).unwrap_or(""),
        );
        tls.insert("reality".into(), Value::Object(reality));
        if !tls.contains_key("utls") {
            let mut utls = Map::new();
            utls.insert("enabled".into(), Value::Bool(true));
            insert_str(&mut utls, "fingerprint", "chrome");
            tls.insert("utls".into(), Value::Object(utls));
        }
    }
    if ["allowInsecure", "insecure", "allow_insecure"]
        .iter()
        .any(|key| query.get(*key).is_some_and(|v| v == "1"))
    {
        tls.insert("insecure".into(), Value::Bool(true));
    }
    let alpn: Vec<Value> = if let Some(raw_alpn) = query.get("alpn") {
        raw_alpn
            .split(',')
            .map(str::trim)
            .filter(|part| !part.is_empty())
            .map(|part| Value::String(part.into()))
            .collect()
    } else {
        default_alpn
            .unwrap_or(&[])
            .iter()
            .map(|part| Value::String((*part).into()))
            .collect()
    };
    if !alpn.is_empty() {
        tls.insert("alpn".into(), Value::Array(alpn));
    }
    Some(Value::Object(tls))
}

fn build_transport(query: &HashMap<String, String>) -> Option<Value> {
    let transport_type = query
        .get("type")
        .or_else(|| query.get("network"))
        .or_else(|| query.get("transport"))
        .cloned()
        .unwrap_or_else(|| "tcp".into())
        .to_ascii_lowercase();
    if matches!(transport_type.as_str(), "tcp" | "none" | "raw" | "") {
        return None;
    }
    let mut transport = Map::new();
    insert_str(&mut transport, "type", &transport_type);
    match transport_type.as_str() {
        "ws" => {
            insert_str(
                &mut transport,
                "path",
                query.get("path").map(String::as_str).unwrap_or("/"),
            );
            if let Some(host) = query.get("host").filter(|v| !v.trim().is_empty()) {
                let mut headers = Map::new();
                insert_str(&mut headers, "Host", host);
                transport.insert("headers".into(), Value::Object(headers));
            }
            if let Some(max_early_data) = query.get("ed").and_then(|v| v.parse::<i64>().ok()) {
                transport.insert("max_early_data".into(), Value::from(max_early_data));
            }
            if let Some(header) = query.get("eh").filter(|v| !v.trim().is_empty()) {
                insert_str(&mut transport, "early_data_header_name", header);
            }
        }
        "grpc" => {
            let service_name = query
                .get("serviceName")
                .or_else(|| query.get("service_name"))
                .or_else(|| query.get("path"))
                .map(String::as_str)
                .unwrap_or("");
            insert_str(&mut transport, "service_name", service_name);
        }
        "httpupgrade" => {
            insert_str(
                &mut transport,
                "path",
                query.get("path").map(String::as_str).unwrap_or("/"),
            );
            insert_str(
                &mut transport,
                "host",
                query.get("host").map(String::as_str).unwrap_or(""),
            );
        }
        "http" => {
            insert_str(
                &mut transport,
                "path",
                query.get("path").map(String::as_str).unwrap_or("/"),
            );
            if let Some(host) = query.get("host") {
                let hosts: Vec<Value> = host
                    .split(',')
                    .map(str::trim)
                    .filter(|part| !part.is_empty())
                    .map(|part| Value::String(part.into()))
                    .collect();
                if !hosts.is_empty() {
                    transport.insert("host".into(), Value::Array(hosts));
                }
            }
        }
        "quic" => {}
        _ => return None,
    }
    Some(Value::Object(transport))
}

fn parse_vmess(raw_link: &str, source_id: &str) -> Result<Profile, SubscriptionError> {
    let after_scheme = raw_link
        .split_once("://")
        .map(|(_, rest)| rest)
        .unwrap_or(raw_link);
    let payload = after_scheme
        .split_once('#')
        .map(|(before, _)| before)
        .unwrap_or(after_scheme);
    let decoded_bytes = base64_decode(payload)
        .ok_or_else(|| SubscriptionError::new("Некорректная ссылка VMess"))?;
    let decoded = String::from_utf8(decoded_bytes)
        .map_err(|_| SubscriptionError::new("Некорректная ссылка VMess"))?;
    let value: Value = serde_json::from_str(&decoded)
        .map_err(|_| SubscriptionError::new("Некорректная ссылка VMess"))?;
    let json = value
        .as_object()
        .ok_or_else(|| SubscriptionError::new("Некорректная ссылка VMess"))?;

    let host = get_string(json, "add").trim().to_string();
    let port_text = get_string(json, "port");
    let port = port_text
        .trim()
        .parse::<u16>()
        .ok()
        .filter(|p| *p > 0)
        .ok_or_else(|| SubscriptionError::new("Некорректный порт VMess"))?;
    let name = clean_profile_name(Some(&get_string(json, "ps")));
    let transport_type = get_string(json, "net").to_ascii_lowercase();
    let tls_enabled = matches!(
        get_string(json, "tls").to_ascii_lowercase().as_str(),
        "tls" | "reality"
    );

    let mut outbound = Map::new();
    insert_str(&mut outbound, "type", "vmess");
    insert_str(&mut outbound, "server", &host);
    outbound.insert("server_port".into(), Value::from(port));
    insert_str(&mut outbound, "uuid", &get_string(json, "id"));
    let security = get_string(json, "scy");
    insert_str(
        &mut outbound,
        "security",
        if security.trim().is_empty() {
            "auto"
        } else {
            &security
        },
    );
    let alter_id = get_string(json, "aid").parse::<i64>().unwrap_or(0);
    outbound.insert("alter_id".into(), Value::from(alter_id));

    if tls_enabled {
        let mut tls = Map::new();
        tls.insert("enabled".into(), Value::Bool(true));
        let sni = get_string(json, "sni");
        insert_str(
            &mut tls,
            "server_name",
            if sni.is_empty() { &host } else { &sni },
        );
        let alpn_raw = get_string(json, "alpn");
        if !alpn_raw.trim().is_empty() {
            let alpn: Vec<Value> = alpn_raw
                .split(',')
                .map(str::trim)
                .filter(|part| !part.is_empty())
                .map(|part| Value::String(part.into()))
                .collect();
            tls.insert("alpn".into(), Value::Array(alpn));
        }
        let fp = get_string(json, "fp");
        if !fp.trim().is_empty() {
            let mut utls = Map::new();
            utls.insert("enabled".into(), Value::Bool(true));
            insert_str(&mut utls, "fingerprint", &fp);
            tls.insert("utls".into(), Value::Object(utls));
        }
        outbound.insert("tls".into(), Value::Object(tls));
    }

    if !transport_type.is_empty() && transport_type != "tcp" {
        let mut transport = Map::new();
        insert_str(&mut transport, "type", &transport_type);
        let path = get_string(json, "path");
        let host_header = get_string(json, "host");
        match transport_type.as_str() {
            "ws" => {
                insert_str(
                    &mut transport,
                    "path",
                    if path.is_empty() { "/" } else { &path },
                );
                if !host_header.is_empty() {
                    let mut headers = Map::new();
                    insert_str(&mut headers, "Host", &host_header);
                    transport.insert("headers".into(), Value::Object(headers));
                }
            }
            "grpc" => insert_str(&mut transport, "service_name", &path),
            "httpupgrade" => {
                insert_str(
                    &mut transport,
                    "path",
                    if path.is_empty() { "/" } else { &path },
                );
                insert_str(&mut transport, "host", &host_header);
            }
            "h2" | "http" => {
                insert_str(&mut transport, "type", "http");
                insert_str(
                    &mut transport,
                    "path",
                    if path.is_empty() { "/" } else { &path },
                );
                if !host_header.is_empty() {
                    let hosts: Vec<Value> = host_header
                        .split(',')
                        .map(str::trim)
                        .map(|part| Value::String(part.into()))
                        .collect();
                    transport.insert("host".into(), Value::Array(hosts));
                }
            }
            _ => return Ok(finalize(outbound, name, "vmess", &host, port, source_id)),
        }
        outbound.insert("transport".into(), Value::Object(transport));
    }
    Ok(finalize(outbound, name, "vmess", &host, port, source_id))
}

fn parse_shadowsocks(raw_link: &str, source_id: &str) -> Result<Profile, SubscriptionError> {
    let (base, name) = match raw_link.find('#') {
        Some(index) => (
            &raw_link[..index],
            clean_profile_name(Some(&percent_decode(&raw_link[index + 1..]))),
        ),
        None => (raw_link, clean_profile_name(Some("Shadowsocks"))),
    };
    let body_and_query = base.split_once("://").map(|(_, rest)| rest).unwrap_or(base);
    let (body, query) = match body_and_query.find('?') {
        Some(index) => (
            &body_and_query[..index],
            parse_query(&body_and_query[index + 1..]),
        ),
        None => (body_and_query, HashMap::new()),
    };
    let (method, password, host, port) = if let Some(at) = body.rfind('@') {
        let mut user_info = percent_decode(&body[..at]);
        if !user_info.contains(':') {
            if let Some(decoded) = base64_decode(&user_info).and_then(|b| String::from_utf8(b).ok())
            {
                user_info = decoded;
            }
        }
        let mut parts = user_info.splitn(2, ':');
        let method = parts.next().unwrap_or("").to_string();
        let password = parts
            .next()
            .ok_or_else(|| SubscriptionError::new("Некорректные данные Shadowsocks"))?
            .to_string();
        if method.is_empty() {
            return Err(SubscriptionError::new("Некорректные данные Shadowsocks"));
        }
        let (host, port) = parse_host_port(&body[at + 1..])?;
        (method, password, host, port)
    } else {
        let decoded_bytes = base64_decode(&percent_decode(body))
            .ok_or_else(|| SubscriptionError::new("Некорректная ссылка Shadowsocks"))?;
        let decoded = String::from_utf8(decoded_bytes)
            .map_err(|_| SubscriptionError::new("Некорректная ссылка Shadowsocks"))?;
        let Some(at) = decoded.rfind('@') else {
            return Err(SubscriptionError::new("Некорректная ссылка Shadowsocks"));
        };
        if at == 0 {
            return Err(SubscriptionError::new("Некорректная ссылка Shadowsocks"));
        }
        let mut creds = decoded[..at].splitn(2, ':');
        let method = creds.next().unwrap_or("").to_string();
        let password = creds
            .next()
            .ok_or_else(|| SubscriptionError::new("Некорректные данные Shadowsocks"))?
            .to_string();
        let (host, port) = parse_host_port(&decoded[at + 1..])?;
        (method, password, host, port)
    };
    let mut outbound = Map::new();
    insert_str(&mut outbound, "type", "shadowsocks");
    insert_str(&mut outbound, "server", &host);
    outbound.insert("server_port".into(), Value::from(port));
    insert_str(&mut outbound, "method", &method);
    insert_str(&mut outbound, "password", &password);
    if let Some(plugin) = query.get("plugin").filter(|v| !v.trim().is_empty()) {
        let (name, opts) = plugin.split_once(';').unwrap_or((plugin.as_str(), ""));
        insert_str(&mut outbound, "plugin", name);
        if !opts.trim().is_empty() {
            insert_str(&mut outbound, "plugin_opts", opts);
        }
    }
    Ok(finalize(
        outbound,
        name,
        "shadowsocks",
        &host,
        port,
        source_id,
    ))
}

fn finalize(
    outbound: Map<String, Value>,
    name: String,
    profile_type: &str,
    host: &str,
    port: u16,
    source_id: &str,
) -> Profile {
    let id = profile_id(source_id, &name, profile_type, host, port);
    let mut outbound = outbound;
    insert_str(&mut outbound, "tag", &id);
    Profile {
        id,
        name,
        profile_type: profile_type.to_string(),
        server: host.to_string(),
        port,
        outbound: Value::Object(outbound),
        subscription_id: source_id.to_string(),
    }
}

fn parse_host_port(value: &str) -> Result<(String, u16), SubscriptionError> {
    let (host, port_text) = if let Some(rest) = value.strip_prefix('[') {
        let Some(close) = rest.find(']') else {
            return Err(SubscriptionError::new("Некорректный адрес сервера"));
        };
        let after = &rest[close + 1..];
        let Some(port_text) = after.strip_prefix(':') else {
            return Err(SubscriptionError::new("Некорректный адрес сервера"));
        };
        (rest[..close].to_string(), port_text)
    } else {
        let Some(colon) = value.rfind(':') else {
            return Err(SubscriptionError::new("В ссылке не указан порт сервера"));
        };
        if colon == 0 {
            return Err(SubscriptionError::new("В ссылке не указан порт сервера"));
        }
        (value[..colon].to_string(), &value[colon + 1..])
    };
    let port = port_text
        .parse::<i64>()
        .map_err(|_| SubscriptionError::new("Некорректный порт сервера"))?;
    if host.trim().is_empty() || !(1..=65535).contains(&port) {
        return Err(SubscriptionError::new(
            "Некорректный адрес или порт сервера",
        ));
    }
    Ok((host, port as u16))
}

fn parse_query(query: &str) -> HashMap<String, String> {
    let mut map = HashMap::new();
    for pair in query.split('&') {
        if pair.trim().is_empty() {
            continue;
        }
        let (key, value) = pair.split_once('=').unwrap_or((pair, ""));
        map.insert(percent_decode(key), percent_decode(value));
    }
    map
}

fn percent_decode(value: &str) -> String {
    if !value.contains('%') {
        return value.to_string();
    }
    let bytes = value.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let (Some(high), Some(low)) = (hex_value(bytes[i + 1]), hex_value(bytes[i + 2])) {
                out.push((high << 4) | low);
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

/// Mirrors Kotlin `Base64Codec`: URL-safe alphabet, whitespace ignored, padding optional.
pub fn base64_decode(input: &str) -> Option<Vec<u8>> {
    const ALPHABET: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut cleaned = Vec::with_capacity(input.len());
    for ch in input.chars() {
        if ch.is_whitespace() {
            continue;
        }
        let mapped = match ch {
            '-' => '+',
            '_' => '/',
            '=' => continue,
            other => other,
        };
        if !mapped.is_ascii() {
            return None;
        }
        let byte = mapped as u8;
        let index = ALPHABET.iter().position(|candidate| *candidate == byte)?;
        cleaned.push(index as u32);
    }
    if cleaned.is_empty() || cleaned.len() % 4 == 1 {
        return None;
    }
    let mut output = Vec::with_capacity(cleaned.len() * 3 / 4);
    let mut buffer: u32 = 0;
    let mut bits = 0u32;
    for index in cleaned {
        buffer = (buffer << 6) | index;
        bits += 6;
        if bits >= 8 {
            bits -= 8;
            output.push(((buffer >> bits) & 0xFF) as u8);
            buffer &= (1 << bits) - 1;
        }
    }
    Some(output)
}

fn insert_str(map: &mut Map<String, Value>, key: &str, value: &str) {
    map.insert(key.to_string(), Value::String(value.to_string()));
}

fn get_string(map: &Map<String, Value>, key: &str) -> String {
    match map.get(key) {
        Some(Value::String(value)) => value.clone(),
        Some(Value::Number(value)) => value.to_string(),
        Some(Value::Bool(value)) => value.to_string(),
        _ => String::new(),
    }
}

fn get_int(map: &Map<String, Value>, key: &str) -> Option<i64> {
    match map.get(key)? {
        Value::Number(number) => number
            .as_i64()
            .or_else(|| number.as_f64().map(|value| value as i64)),
        Value::String(value) => value.trim().parse::<i64>().ok(),
        _ => None,
    }
}
