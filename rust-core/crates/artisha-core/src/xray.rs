//! Port of Kotlin `core/XrayConfigParser.kt`.
//! Converts ordinary Xray JSON client configs (`protocol` + `settings` + `streamSettings`)
//! into Artisha Connect profiles. This is an import converter, not an Xray runtime.

use serde_json::{json, Map, Value};

use crate::formatters::clean_profile_name;
use crate::models::Profile;
use crate::subscription::profile_id;

fn str_field(value: &Value, key: &str) -> String {
    value.get(key).and_then(Value::as_str).unwrap_or("").trim().to_string()
}

fn int_field(value: &Value, key: &str) -> Option<i64> {
    let raw = value.get(key)?;
    raw.as_i64().or_else(|| raw.as_str()?.trim().parse().ok())
}

fn bool_field(value: &Value, key: &str) -> bool {
    value.get(key).and_then(Value::as_bool).unwrap_or(false)
}

fn first_object(value: &Value) -> Option<&Map<String, Value>> {
    value.as_array()?.first()?.as_object()
}

pub fn looks_like_xray(root: &Value) -> bool {
    root.get("outbounds")
        .and_then(Value::as_array)
        .is_some_and(|outbounds| {
            outbounds.iter().any(|item| {
                item.as_object().is_some_and(|object| {
                    object.contains_key("protocol") && object.contains_key("settings")
                })
            })
        })
}

pub fn parse(root: &Value, source_id: &str) -> Vec<Profile> {
    let Some(outbounds) = root.get("outbounds").and_then(Value::as_array) else {
        return Vec::new();
    };
    let mut result = Vec::new();
    let mut seen = std::collections::HashSet::new();
    for item in outbounds {
        let Some(object) = item.as_object() else {
            continue;
        };
        let Some(profile) = convert(object, source_id) else {
            continue;
        };
        if seen.insert(profile.id.clone()) {
            result.push(profile);
        }
    }
    result
}

fn convert(object: &Map<String, Value>, source_id: &str) -> Option<Profile> {
    let root = Value::Object(object.clone());
    let protocol = str_field(&root, "protocol").to_ascii_lowercase();
    if !matches!(protocol.as_str(), "vless" | "vmess" | "trojan" | "shadowsocks" | "socks" | "http") {
        return None;
    }
    let settings = root.get("settings")?.as_object()?;
    let tag = str_field(&root, "tag");
    let fallback_name = protocol.to_ascii_uppercase();
    let raw_name = if tag.is_empty() { fallback_name.as_str() } else { tag.as_str() };
    let name = clean_profile_name(Some(raw_name));
    let stream = root.get("streamSettings");

    let (mut outbound, address, port, profile_type) = match protocol.as_str() {
        "vless" | "vmess" => {
            let vnext = first_object(settings.get("vnext")?)?;
            let vnext_value = Value::Object(vnext.clone());
            let user = first_object(vnext.get("users")?)?;
            let user_value = Value::Object(user.clone());
            let address = str_field(&vnext_value, "address");
            let port = int_field(&vnext_value, "port")?;
            if address.is_empty() || !(1..=65535).contains(&port) {
                return None;
            }
            let mut outbound = Map::new();
            outbound.insert("type".into(), Value::String(protocol.clone()));
            outbound.insert("server".into(), Value::String(address.clone()));
            outbound.insert("server_port".into(), json!(port));
            outbound.insert("uuid".into(), Value::String(str_field(&user_value, "id")));
            if protocol == "vless" {
                outbound.insert("packet_encoding".into(), json!("xudp"));
                let flow = str_field(&user_value, "flow");
                if !flow.is_empty() {
                    outbound.insert("flow".into(), Value::String(flow));
                }
            } else {
                let security = str_field(&user_value, "security");
                outbound.insert("security".into(), Value::String(if security.is_empty() { "auto".into() } else { security }));
                outbound.insert("alter_id".into(), json!(int_field(&user_value, "alterId").unwrap_or(0)));
            }
            apply_stream(&mut outbound, stream, &address, false, false);
            (outbound, address, port as u16, protocol.clone())
        }
        "trojan" => {
            let server = first_object(settings.get("servers")?)?;
            let server_value = Value::Object(server.clone());
            let address = str_field(&server_value, "address");
            let port = int_field(&server_value, "port")?;
            if address.is_empty() || !(1..=65535).contains(&port) {
                return None;
            }
            let mut outbound = Map::new();
            outbound.insert("type".into(), json!("trojan"));
            outbound.insert("server".into(), Value::String(address.clone()));
            outbound.insert("server_port".into(), json!(port));
            outbound.insert("password".into(), Value::String(str_field(&server_value, "password")));
            apply_stream(&mut outbound, stream, &address, true, false);
            (outbound, address, port as u16, protocol.clone())
        }
        "shadowsocks" => {
            let server = first_object(settings.get("servers")?)?;
            let server_value = Value::Object(server.clone());
            let address = str_field(&server_value, "address");
            let port = int_field(&server_value, "port")?;
            if address.is_empty() || !(1..=65535).contains(&port) {
                return None;
            }
            let mut outbound = Map::new();
            outbound.insert("type".into(), json!("shadowsocks"));
            outbound.insert("server".into(), Value::String(address.clone()));
            outbound.insert("server_port".into(), json!(port));
            outbound.insert("method".into(), Value::String(str_field(&server_value, "method")));
            outbound.insert("password".into(), Value::String(str_field(&server_value, "password")));
            let plugin = str_field(&server_value, "plugin");
            if !plugin.is_empty() {
                outbound.insert("plugin".into(), Value::String(plugin));
            }
            let plugin_opts = str_field(&server_value, "plugin_opts");
            if !plugin_opts.is_empty() {
                outbound.insert("plugin_opts".into(), Value::String(plugin_opts));
            }
            (outbound, address, port as u16, protocol.clone())
        }
        "socks" | "http" => {
            let server = first_object(settings.get("servers")?)?;
            let server_value = Value::Object(server.clone());
            let address = str_field(&server_value, "address");
            let port = int_field(&server_value, "port")?;
            if address.is_empty() || !(1..=65535).contains(&port) {
                return None;
            }
            let mut outbound = Map::new();
            outbound.insert("type".into(), Value::String(protocol.clone()));
            outbound.insert("server".into(), Value::String(address.clone()));
            outbound.insert("server_port".into(), json!(port));
            if protocol == "socks" {
                outbound.insert("version".into(), json!("5"));
            }
            let user = server.get("users").and_then(first_object);
            let auth = settings.get("auth").and_then(Value::as_object);
            let (username, password) = if let Some(user) = user {
                let user_value = Value::Object(user.clone());
                (str_field(&user_value, "user"), str_field(&user_value, "pass"))
            } else if let Some(auth) = auth {
                let auth_value = Value::Object(auth.clone());
                (str_field(&auth_value, "user"), str_field(&auth_value, "pass"))
            } else {
                (String::new(), String::new())
            };
            if !username.is_empty() {
                outbound.insert("username".into(), Value::String(username));
            }
            if !password.is_empty() {
                outbound.insert("password".into(), Value::String(password));
            }
            apply_stream(&mut outbound, stream, &address, false, true);
            (outbound, address, port as u16, protocol.clone())
        }
        _ => return None,
    };

    let id = profile_id(source_id, &name, &profile_type, &address, port);
    outbound.insert("tag".into(), Value::String(id.clone()));
    Some(Profile {
        id,
        name,
        profile_type,
        server: address,
        port,
        outbound: Value::Object(outbound),
        subscription_id: source_id.to_string(),
    })
}

fn apply_stream(
    outbound: &mut Map<String, Value>,
    stream: Option<&Value>,
    address: &str,
    tls_default: bool,
    only_tls: bool,
) {
    let Some(stream) = stream.filter(|value| value.is_object()) else {
        if tls_default && !only_tls {
            outbound.insert("tls".into(), json!({"enabled": true, "server_name": address}));
        }
        return;
    };
    let security = str_field(stream, "security").to_ascii_lowercase();
    let tls_value = stream.get("tlsSettings").filter(|value| value.is_object());
    let reality_value = stream.get("realitySettings").filter(|value| value.is_object());
    if security == "tls" || security == "reality" || (tls_default && security != "none") {
        let mut tls = Map::new();
        tls.insert("enabled".into(), Value::Bool(true));
        let reality_sni = reality_value.map(|v| str_field(v, "serverName")).unwrap_or_default();
        let tls_sni = tls_value.map(|v| str_field(v, "serverName")).unwrap_or_default();
        let server_name = if !reality_sni.is_empty() { reality_sni } else if !tls_sni.is_empty() { tls_sni } else { address.to_string() };
        tls.insert("server_name".into(), Value::String(server_name));
        if tls_value.is_some_and(|v| bool_field(v, "allowInsecure")) || reality_value.is_some_and(|v| bool_field(v, "allowInsecure")) {
            tls.insert("insecure".into(), Value::Bool(true));
        }
        if let Some(alpn) = tls_value.and_then(|v| v.get("alpn")).and_then(Value::as_array).filter(|a| !a.is_empty()) {
            tls.insert("alpn".into(), Value::Array(alpn.clone()));
        }
        let tls_fp = tls_value.map(|v| str_field(v, "fingerprint")).unwrap_or_default();
        let reality_fp = reality_value.map(|v| str_field(v, "fingerprint")).unwrap_or_default();
        let fingerprint = if !tls_fp.is_empty() { tls_fp } else { reality_fp };
        if let Some(reality_value) = reality_value {
            let public_key = str_field(reality_value, "publicKey");
            if !public_key.is_empty() {
                let short_id = str_field(reality_value, "shortId");
                tls.insert("reality".into(), json!({"enabled": true, "public_key": public_key, "short_id": short_id}));
                tls.insert("utls".into(), json!({"enabled": true, "fingerprint": if fingerprint.is_empty() { "chrome" } else { fingerprint.as_str() }}));
            }
        } else if !fingerprint.is_empty() {
            tls.insert("utls".into(), json!({"enabled": true, "fingerprint": fingerprint}));
        }
        let has_reality = tls.contains_key("reality");
        if !only_tls || !has_reality {
            outbound.insert("tls".into(), Value::Object(tls));
        }
    }
    if only_tls {
        return;
    }
    let raw_network = str_field(stream, "network").to_ascii_lowercase();
    let network = if raw_network.is_empty() { "tcp".to_string() } else { raw_network };
    match network.as_str() {
        "tcp" | "raw" => {}
        "ws" => {
            let ws = stream.get("wsSettings").filter(|v| v.is_object());
            let path = ws.map(|v| str_field(v, "path")).unwrap_or_default();
            let host_header = ws
                .and_then(|v| v.get("headers"))
                .and_then(Value::as_object)
                .map(|headers| str_field(&Value::Object(headers.clone()), "Host"))
                .unwrap_or_default();
            let host_legacy = ws.map(|v| str_field(v, "host")).unwrap_or_default();
            let host = if !host_header.is_empty() { host_header } else { host_legacy };
            let mut transport = Map::new();
            transport.insert("type".into(), json!("ws"));
            transport.insert("path".into(), json!(if path.is_empty() { "/".to_string() } else { path }));
            if !host.is_empty() {
                transport.insert("headers".into(), json!({"Host": host}));
            }
            outbound.insert("transport".into(), Value::Object(transport));
        }
        "grpc" => {
            let service = stream.get("grpcSettings").filter(|v| v.is_object()).map(|v| str_field(v, "serviceName")).unwrap_or_default();
            outbound.insert("transport".into(), json!({"type": "grpc", "service_name": service}));
        }
        "http" => {
            let http = stream.get("httpSettings").filter(|v| v.is_object());
            let path = http.map(|v| str_field(v, "path")).unwrap_or_default();
            let mut transport = Map::new();
            transport.insert("type".into(), json!("http"));
            transport.insert("path".into(), json!(if path.is_empty() { "/".to_string() } else { path }));
            if let Some(hosts) = http.and_then(|v| v.get("host")).and_then(Value::as_array).filter(|array| !array.is_empty()) {
                transport.insert("host".into(), Value::Array(hosts.clone()));
            }
            outbound.insert("transport".into(), Value::Object(transport));
        }
        "httpupgrade" => {
            let http = stream.get("httpupgradeSettings").filter(|v| v.is_object());
            let path = http.map(|v| str_field(v, "path")).unwrap_or_default();
            let host = http.map(|v| str_field(v, "host")).unwrap_or_default();
            outbound.insert("transport".into(), json!({"type": "httpupgrade", "path": if path.is_empty() { "/".to_string() } else { path }, "host": host}));
        }
        _ => {}
    }
}
