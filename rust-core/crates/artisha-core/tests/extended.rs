use std::path::Path;

use artisha_core::updates::{parse_remote_metadata, parse_update_manifest, redact_log};
use artisha_core::{AppSettings, ConfigBuilder, Profile, SubscriptionParser};
use serde_json::{json, Value};

fn vless_profile(tag: &str, address: &str, port: u16) -> Profile {
    let outbound = json!({
        "type": "vless", "tag": tag, "server": address, "server_port": port,
        "uuid": "11111111-1111-1111-1111-111111111111"
    });
    Profile {
        id: format!("id-{tag}"),
        name: tag.into(),
        profile_type: "vless".into(),
        server: address.into(),
        port,
        outbound,
        subscription_id: "test".into(),
    }
}

fn wg_profile() -> Profile {
    Profile {
        id: "wg-id".into(),
        name: "WireGuard".into(),
        profile_type: "wireguard".into(),
        server: "wg.example.org".into(),
        port: 51820,
        outbound: json!({
            "type": "wireguard", "tag": "old", "address": ["10.0.0.2/32"],
            "private_key": "private", "peers": [{"address":"wg.example.org","port":51820,"public_key":"pub","allowed_ips":["0.0.0.0/0"]}]
        }),
        subscription_id: "test".into(),
    }
}

#[test]
fn auto_select_uses_auto_default_and_three_minute_interval() {
    let first = vless_profile("first", "first.example.org", 443);
    let second = vless_profile("second", "second.example.org", 8443);
    let settings = AppSettings { auto_select_server: true, ..AppSettings::default() };
    let text = ConfigBuilder::build(&first, &[first.clone(), second.clone()], &settings, Path::new("rules")).unwrap();
    let config: Value = serde_json::from_str(&text).unwrap();
    assert_eq!(config.pointer("/outbounds/0/default").and_then(Value::as_str), Some("auto"));
    assert_eq!(config.pointer("/outbounds/1/interval").and_then(Value::as_str), Some("3m"));
    assert_eq!(config.pointer("/outbounds/1/interrupt_exist_connections").and_then(Value::as_bool), Some(true));
    let manual = AppSettings::default();
    let text = ConfigBuilder::build(&first, &[first.clone(), second.clone()], &manual, Path::new("rules")).unwrap();
    let config: Value = serde_json::from_str(&text).unwrap();
    assert_eq!(config.pointer("/outbounds/0/default").and_then(Value::as_str), Some(first.id.as_str()));
    assert_eq!(config.pointer("/outbounds/1/interval").and_then(Value::as_str), Some("10m"));
    assert_eq!(config.pointer("/outbounds/1/interrupt_exist_connections").and_then(Value::as_bool), Some(false));
}

#[test]
fn wireguard_goes_to_endpoints_array() {
    let profile = wg_profile();
    let settings = AppSettings { auto_select_server: true, ..AppSettings::default() };
    let text = ConfigBuilder::build(&profile, &[profile.clone()], &settings, Path::new("rules")).unwrap();
    let config: Value = serde_json::from_str(&text).unwrap();
    assert_eq!(config.pointer("/endpoints/0/type").and_then(Value::as_str), Some("wireguard"));
    assert_eq!(config.pointer("/endpoints/0/tag").and_then(Value::as_str), Some("wg-id"));
    assert_eq!(config.pointer("/endpoints/0/peers/0/port").and_then(Value::as_u64), Some(51820));
    let outbounds = config.get("outbounds").and_then(Value::as_array).unwrap();
    assert!(outbounds.iter().all(|item| item.get("tag").and_then(Value::as_str) != Some("wg-id")));
    assert!(outbounds.iter().all(|item| item.get("type").and_then(Value::as_str) != Some("wireguard")));
}

#[test]
fn parses_xray_vless_reality_websocket_config() {
    let text = json!({
        "outbounds": [
            {"tag": "Xray node", "protocol": "vless", "settings": {"vnext": [{"address": "xray.example.org", "port": 443,
                "users": [{"id": "22222222-2222-2222-2222-222222222222", "flow": "xtls-rprx-vision"}]}]},
             "streamSettings": {"network": "ws", "security": "reality",
                "realitySettings": {"serverName": "cdn.example.org", "publicKey": "PUBKEY", "shortId": "abcd", "fingerprint": "chrome"},
                "wsSettings": {"path": "/ws", "headers": {"Host": "cdn.example.org"}}}}
        ]
    }).to_string();
    let profiles = SubscriptionParser::parse_text(&text, "sub-test").unwrap();
    assert_eq!(profiles.len(), 1);
    let p = &profiles[0];
    assert_eq!(p.name, "Xray node");
    assert_eq!(p.profile_type, "vless");
    assert_eq!(p.server, "xray.example.org");
    assert_eq!(p.port, 443);
    assert_eq!(p.outbound.pointer("/uuid").and_then(Value::as_str), Some("22222222-2222-2222-2222-222222222222"));
    assert_eq!(p.outbound.pointer("/flow").and_then(Value::as_str), Some("xtls-rprx-vision"));
    assert_eq!(p.outbound.pointer("/tls/reality/public_key").and_then(Value::as_str), Some("PUBKEY"));
    assert_eq!(p.outbound.pointer("/tls/server_name").and_then(Value::as_str), Some("cdn.example.org"));
    assert_eq!(p.outbound.pointer("/transport/type").and_then(Value::as_str), Some("ws"));
    assert_eq!(p.outbound.pointer("/transport/path").and_then(Value::as_str), Some("/ws"));
    assert_eq!(p.outbound.pointer("/transport/headers/Host").and_then(Value::as_str), Some("cdn.example.org"));
    assert_eq!(p.outbound.pointer("/tag").and_then(Value::as_str), Some(p.id.as_str()));
}

#[test]
fn parses_wireguard_conf_text() {
    let text = "[Interface]\nPrivateKey = abc123=\nAddress = 10.0.0.2/32, fd00::2/128\nMTU = 1420\n\n[Peer]\nPublicKey = pubkey=\nPresharedKey = psk=\nEndpoint = wg.example.org:51820\nAllowedIPs = 0.0.0.0/0, ::/0\nPersistentKeepalive = 25\n";
    let profiles = SubscriptionParser::parse_text(text, "local-wg").unwrap();
    assert_eq!(profiles.len(), 1);
    let p = &profiles[0];
    assert_eq!(p.name, "WireGuard");
    assert_eq!(p.profile_type, "wireguard");
    assert_eq!(p.server, "wg.example.org");
    assert_eq!(p.port, 51820);
    assert_eq!(p.outbound.pointer("/private_key").and_then(Value::as_str), Some("abc123="));
    assert_eq!(p.outbound.pointer("/mtu").and_then(Value::as_u64), Some(1420));
    assert_eq!(p.outbound.pointer("/peers/0/public_key").and_then(Value::as_str), Some("pubkey="));
    assert_eq!(p.outbound.pointer("/peers/0/pre_shared_key").and_then(Value::as_str), Some("psk="));
    assert_eq!(p.outbound.pointer("/peers/0/persistent_keepalive_interval").and_then(Value::as_u64), Some(25));
    let config: Value = serde_json::from_str(&ConfigBuilder::build(p, &[p.clone()], &AppSettings::default(), Path::new("rules")).unwrap()).unwrap();
    assert_eq!(config.pointer("/endpoints/0/tag").and_then(Value::as_str), Some(p.id.as_str()));
}

#[test]
fn parses_and_validates_update_manifest() {
    let sha = "a".repeat(64);
    let raw = json!({
        "schema": 1, "versionName": "1.8.0", "versionCode": 15, "notes": "  hi  ", "publishedAt": "2026-12-22T00:00:00Z",
        "apks": {"arm64-v8a": {"url": "https://example.org/app.apk", "sha256": sha.to_uppercase(), "sizeBytes": 12345}}
    }).to_string();
    let m = parse_update_manifest(&raw).unwrap();
    assert_eq!(m.get("versionName").and_then(Value::as_str), Some("1.8.0"));
    assert_eq!(m.get("versionCode").and_then(Value::as_i64), Some(15));
    assert_eq!(m.pointer("/apks/arm64-v8a/sha256").and_then(Value::as_str), Some(sha.as_str()));
    assert_eq!(m.pointer("/apks/arm64-v8a/sizeBytes").and_then(Value::as_i64), Some(12345));
    assert!(m.get("notes").and_then(Value::as_str).is_some());
    let bad = json!({"versionName": "x", "versionCode": 2, "apks": {"arm64": {"url": "http://bad", "sha256": sha}}}).to_string();
    assert!(parse_update_manifest(&bad).is_err());
    let badschema = json!({"schema": 2, "versionName": "x", "versionCode": 2, "apks": {"arm64": {"url": "https://ok", "sha256": sha}}}).to_string();
    assert!(parse_update_manifest(&badschema).is_err());
}

#[test]
fn parses_remote_quota_metadata() {
    let meta = parse_remote_metadata("upload=100; download=250; total=1000; expire=1780000000", "12");
    assert_eq!(meta.get("usedBytes").and_then(Value::as_i64), Some(350));
    assert_eq!(meta.get("totalBytes").and_then(Value::as_i64), Some(1000));
    assert_eq!(meta.get("expiresAt").and_then(Value::as_i64), Some(1_780_000_000_000));
    assert_eq!(meta.get("updateIntervalHours").and_then(Value::as_i64), Some(12));
    let bad = parse_remote_metadata("upload=-1; download=20; total=30", "999");
    assert_eq!(bad.get("usedBytes").and_then(Value::as_i64), Some(20));
    assert_eq!(bad.get("updateIntervalHours").and_then(Value::as_i64), Some(24));
}

#[test]
fn redacts_secrets_and_url_paths() {
    let input = "login password=hunter2 uuid: 1234 https://sub.example.org/secret/path?token=abc ok";
    let out = redact_log(input);
    assert!(!out.contains("hunter2"), "{out}");
    assert!(!out.contains("1234"), "{out}");
    assert!(!out.contains("secret/path"), "{out}");
    assert!(out.contains("password=••••"), "{out}");
    assert!(out.contains("https://sub.example.org/••••"), "{out}");
    assert!(out.ends_with(" ok"), "{out}");
}
