//! Parity tests ported from Kotlin `CoreLogicTest` (pure-core subset).
//! They guard the Rust rewrite against behaviour drift from the Kotlin reference.

use std::path::Path;

use artisha_core::{
    clean_profile_name, format_bytes, format_speed, format_timer, mask_subscription_url,
    routing_summary, AppSettings, ConfigBuilder, RoutingMode, SubscriptionParser,
};
use serde_json::{json, Map, Value};

const SOURCE_ID: &str = "sub-test000000001";

fn outbound(kind: &str, tag: &str, port: u16, extra: Value) -> Value {
    let mut object = Map::new();
    object.insert("type".into(), Value::String(kind.into()));
    object.insert("tag".into(), Value::String(tag.into()));
    object.insert("server".into(), Value::String("vpn.example.org".into()));
    object.insert("server_port".into(), Value::from(port));
    if let Some(extra) = extra.as_object() {
        for (key, value) in extra {
            object.insert(key.clone(), value.clone());
        }
    }
    Value::Object(object)
}

fn reality_vless(tag: &str, port: u16) -> Value {
    outbound(
        "vless",
        tag,
        port,
        json!({
            "uuid": "11111111-1111-4111-8111-111111111111",
            "flow": "xtls-rprx-vision",
            "tls": {
                "enabled": true,
                "server_name": "example.com",
                "utls": {"enabled": true, "fingerprint": "firefox"},
                "reality": {"enabled": true, "public_key": "test-public-key", "short_id": "ab12"}
            }
        }),
    )
}

fn sample_subscription_json() -> String {
    let outbounds = vec![
        outbound("selector", "proxy", 0, json!({"outbounds": ["auto"]})),
        outbound(
            "urltest",
            "auto",
            0,
            json!({"outbounds": ["Протокол Hysteria2 v1"]}),
        ),
        outbound("direct", "direct", 0, json!({})),
        outbound(
            "hysteria2",
            "Протокол Hysteria2 v1",
            447,
            json!({"password": "dummy-password", "tls": {"enabled": true}}),
        ),
        outbound(
            "tuic",
            "Протокол TUIC v1",
            446,
            json!({
                "uuid": "22222222-2222-4222-8222-222222222222",
                "password": "dummy-password",
                "tls": {"enabled": true}
            }),
        ),
        outbound(
            "vless",
            "Протокол VLESS v2",
            7443,
            json!({
                "uuid": "11111111-1111-4111-8111-111111111111",
                "flow": "xtls-rprx-vision",
                "tls": {"enabled": true}
            }),
        ),
        reality_vless("Протокол VLESS v1", 9443),
        reality_vless("ОБХОД № 1 [БЕТА]", 8443),
        reality_vless("ОБХОД № 2 [БЕТА]", 8450),
        outbound(
            "trojan",
            "Протокол Trojan v1",
            449,
            json!({
                "password": "dummy-password",
                "tls": {
                    "enabled": true,
                    "utls": {"enabled": true, "fingerprint": "firefox"},
                    "reality": {"enabled": true, "public_key": "test-public-key", "short_id": "ab12"}
                }
            }),
        ),
    ];
    json!({"inbounds": [], "outbounds": outbounds}).to_string()
}

#[test]
fn parses_real_world_sui_subscription_shape() {
    let profiles = SubscriptionParser::parse_text(&sample_subscription_json(), SOURCE_ID).unwrap();
    assert_eq!(profiles.len(), 7);
    assert_eq!(
        profiles
            .iter()
            .map(|p| p.profile_type.as_str())
            .collect::<Vec<_>>(),
        vec![
            "hysteria2",
            "tuic",
            "vless",
            "vless",
            "vless",
            "vless",
            "trojan"
        ]
    );
    let ids: std::collections::HashSet<_> = profiles.iter().map(|p| p.id.clone()).collect();
    assert_eq!(ids.len(), 7);
    assert_eq!(
        profiles
            .iter()
            .filter(|p| p.filter_category() == "QUIC")
            .count(),
        2
    );
    assert_eq!(
        profiles
            .iter()
            .filter(|p| p.filter_category() == "Reality")
            .count(),
        4
    );
    assert_eq!(
        profiles
            .iter()
            .filter(|p| p.filter_category() == "TLS")
            .count(),
        1
    );
    assert!(profiles.iter().all(|p| p.server == "vpn.example.org"));
    assert_eq!(profiles[0].subtitle(), "QUIC · UDP 447");
    assert_eq!(profiles[2].subtitle(), "TLS · TCP 7443");
    assert_eq!(profiles[3].subtitle(), "Reality · TCP 9443");
    assert_eq!(profiles[1].name, "Протокол TUIC v1");
    let again = SubscriptionParser::parse_text(&sample_subscription_json(), SOURCE_ID).unwrap();
    assert_eq!(
        profiles.iter().map(|p| p.id.clone()).collect::<Vec<_>>(),
        again.iter().map(|p| p.id.clone()).collect::<Vec<_>>()
    );
}

#[test]
fn strips_human_tags_and_stores_stable_ids() {
    let profiles = SubscriptionParser::parse_text(&sample_subscription_json(), SOURCE_ID).unwrap();
    for profile in profiles {
        assert_eq!(
            profile.outbound.get("tag").and_then(Value::as_str),
            Some(profile.id.as_str())
        );
        assert_eq!(
            profile.outbound.get("server").and_then(Value::as_str),
            Some("vpn.example.org")
        );
        let port = profile
            .outbound
            .get("server_port")
            .and_then(Value::as_u64)
            .unwrap();
        assert!((1..=65535).contains(&port));
    }
}

#[test]
fn profile_ids_match_kotlin_reference_vectors() {
    // Independently computed sha256(sourceId\0name\0type\0server\0port)[..14] vectors.
    let profiles = SubscriptionParser::parse_text(&sample_subscription_json(), SOURCE_ID).unwrap();
    assert_eq!(profiles[0].id, "b08cd04b893427");
    assert_eq!(profiles[3].id, "c04d134a6e6444");
    assert_eq!(profiles[6].id, "b0d77d8f11c9ea");
}

#[test]
fn link_scheme_detection_stays_case_insensitive() {
    let link = "VLESS://11111111-1111-4111-8111-111111111111@vpn.example.org:443?security=tls&type=tcp#Upper";
    let profiles = SubscriptionParser::parse_links(link, SOURCE_ID);
    assert_eq!(profiles.len(), 1);
    assert_eq!(profiles[0].profile_type, "vless");
    assert_eq!(profiles[0].server, "vpn.example.org");
    assert_eq!(profiles[0].port, 443);
    assert_eq!(profiles[0].name, "Upper");
}

#[test]
fn ignores_unsupported_outbounds_and_rejects_empty_result() {
    let direct_only = json!({"outbounds": [{"type": "direct", "tag": "direct"}]}).to_string();
    assert!(SubscriptionParser::parse_text(&direct_only, SOURCE_ID).is_err());
    assert!(SubscriptionParser::parse_text("not a subscription at all", SOURCE_ID).is_err());
    let object_only = json!({
        "type": "vless",
        "tag": "only-one",
        "server": "vpn.example.org",
        "server_port": 443,
        "uuid": "11111111-1111-4111-8111-111111111111"
    })
    .to_string();
    let single = SubscriptionParser::parse_text(&object_only, SOURCE_ID).unwrap();
    assert_eq!(single.len(), 1);
    assert_eq!(single[0].profile_type, "vless");
}

#[test]
fn parses_vless_reality_share_link() {
    let link = "vless://11111111-1111-4111-8111-111111111111@vpn.example.org:443?encryption=none&flow=xtls-rprx-vision&security=reality&sni=example.com&fp=chrome&pbk=test-public-key&sid=ab12&type=tcp#My%20Reality";
    let profile = SubscriptionParser::parse_text(link, SOURCE_ID)
        .unwrap()
        .remove(0);
    assert_eq!(profile.name, "My Reality");
    assert_eq!(profile.profile_type, "vless");
    assert_eq!(profile.port, 443);
    assert_eq!(profile.security_label(), "Reality");
    assert_eq!(
        profile.outbound.get("flow").and_then(Value::as_str),
        Some("xtls-rprx-vision")
    );
    let tls = profile.outbound.get("tls").unwrap();
    assert_eq!(
        tls.get("server_name").and_then(Value::as_str),
        Some("example.com")
    );
    let reality = tls.get("reality").unwrap();
    assert_eq!(reality.get("enabled").and_then(Value::as_bool), Some(true));
    assert_eq!(
        reality.get("public_key").and_then(Value::as_str),
        Some("test-public-key")
    );
    assert_eq!(
        reality.get("short_id").and_then(Value::as_str),
        Some("ab12")
    );
}

#[test]
fn parses_vless_websocket_tls_link() {
    let link = "vless://11111111-1111-4111-8111-111111111111@vpn.example.org:443?security=tls&sni=example.com&type=ws&path=%2Fws&host=edge.example.com&alpn=h2%2Chttp%2F1.1#WS";
    let profile = SubscriptionParser::parse_text(link, SOURCE_ID)
        .unwrap()
        .remove(0);
    let transport = profile.outbound.get("transport").unwrap();
    assert_eq!(transport.get("type").and_then(Value::as_str), Some("ws"));
    assert_eq!(transport.get("path").and_then(Value::as_str), Some("/ws"));
    assert_eq!(
        transport.pointer("/headers/Host").and_then(Value::as_str),
        Some("edge.example.com")
    );
    let tls = profile.outbound.get("tls").unwrap();
    assert_eq!(
        tls.get("server_name").and_then(Value::as_str),
        Some("example.com")
    );
    assert_eq!(
        tls.get("alpn").and_then(Value::as_array).map(Vec::len),
        Some(2)
    );
}

#[test]
fn parses_hysteria2_tuic_trojan_links() {
    let hy2 = "hy2://secret@vpn.example.org:8443?sni=edge.example.com&insecure=1&obfs=salamander&obfs-password=xyz&mport=20000-20010#HY2%20Node";
    let h = SubscriptionParser::parse_text(hy2, SOURCE_ID)
        .unwrap()
        .remove(0);
    assert_eq!(h.profile_type, "hysteria2");
    assert_eq!(h.name, "HY2 Node");
    assert_eq!(
        h.outbound.get("password").and_then(Value::as_str),
        Some("secret")
    );
    assert_eq!(
        h.outbound.pointer("/tls/insecure").and_then(Value::as_bool),
        Some(true)
    );
    assert_eq!(
        h.outbound.pointer("/obfs/type").and_then(Value::as_str),
        Some("salamander")
    );
    assert_eq!(
        h.outbound.pointer("/obfs/password").and_then(Value::as_str),
        Some("xyz")
    );
    assert_eq!(
        h.outbound
            .pointer("/server_ports/0")
            .and_then(Value::as_str),
        Some("20000:20010")
    );

    let tuic = "tuic://22222222-2222-4222-8222-222222222222:pass@vpn.example.org:446?congestion_control=bbr&alpn=h3#TUIC";
    let t = SubscriptionParser::parse_text(tuic, SOURCE_ID)
        .unwrap()
        .remove(0);
    assert_eq!(t.profile_type, "tuic");
    assert_eq!(
        t.outbound.get("uuid").and_then(Value::as_str),
        Some("22222222-2222-4222-8222-222222222222")
    );
    assert_eq!(
        t.outbound.get("password").and_then(Value::as_str),
        Some("pass")
    );
    assert_eq!(
        t.outbound.get("congestion_control").and_then(Value::as_str),
        Some("bbr")
    );

    let trojan = "trojan://pass@vpn.example.org:449?security=reality&sni=example.com&fp=firefox&pbk=test-public-key&sid=ab12#Trojan%20Node";
    let tr = SubscriptionParser::parse_text(trojan, SOURCE_ID)
        .unwrap()
        .remove(0);
    assert_eq!(tr.profile_type, "trojan");
    assert_eq!(tr.name, "Trojan Node");
    assert_eq!(
        tr.outbound.get("password").and_then(Value::as_str),
        Some("pass")
    );
    assert_eq!(tr.security_label(), "Reality");
}

fn b64(bytes: &[u8], url_safe: bool, pad: bool) -> String {
    const STD: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    const URL: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    let alphabet = if url_safe { URL } else { STD };
    let mut out = String::new();
    for chunk in bytes.chunks(3) {
        let b0 = chunk[0] as u32;
        let b1 = *chunk.get(1).unwrap_or(&0) as u32;
        let b2 = *chunk.get(2).unwrap_or(&0) as u32;
        let triple = (b0 << 16) | (b1 << 8) | b2;
        out.push(alphabet[((triple >> 18) & 0x3F) as usize] as char);
        out.push(alphabet[((triple >> 12) & 0x3F) as usize] as char);
        if chunk.len() > 1 {
            out.push(alphabet[((triple >> 6) & 0x3F) as usize] as char);
        } else if pad {
            out.push('=');
        }
        if chunk.len() > 2 {
            out.push(alphabet[(triple & 0x3F) as usize] as char);
        } else if pad {
            out.push('=');
        }
    }
    out
}

#[test]
fn parses_vmess_and_shadowsocks_and_base64_subscription() {
    let vmess_json = json!({
        "v": "2", "ps": "VMess WS", "add": "vpn.example.org", "port": "443",
        "id": "11111111-1111-4111-8111-111111111111", "aid": "0", "scy": "auto",
        "net": "ws", "type": "none", "host": "cdn.example.com", "path": "/vmess",
        "tls": "tls", "sni": "cdn.example.com"
    })
    .to_string();
    let vmess_link = format!("vmess://{}", b64(vmess_json.as_bytes(), false, true));
    let vmess = SubscriptionParser::parse_text(&vmess_link, SOURCE_ID)
        .unwrap()
        .remove(0);
    assert_eq!(vmess.profile_type, "vmess");
    assert_eq!(vmess.name, "VMess WS");
    assert_eq!(
        vmess
            .outbound
            .pointer("/transport/type")
            .and_then(Value::as_str),
        Some("ws")
    );
    assert_eq!(
        vmess
            .outbound
            .pointer("/tls/enabled")
            .and_then(Value::as_bool),
        Some(true)
    );

    let ss_creds = b64(b"aes-256-gcm:dummy-pass", true, false);
    let ss_link = format!("ss://{ss_creds}@vpn.example.org:8388#SS%20Node");
    let ss = SubscriptionParser::parse_text(&ss_link, SOURCE_ID)
        .unwrap()
        .remove(0);
    assert_eq!(ss.profile_type, "shadowsocks");
    assert_eq!(
        ss.outbound.get("method").and_then(Value::as_str),
        Some("aes-256-gcm")
    );
    assert_eq!(
        ss.outbound.get("password").and_then(Value::as_str),
        Some("dummy-pass")
    );

    let legacy_payload = b64(
        b"chacha20-ietf-poly1305:legacy-pass@vpn.example.org:8388",
        false,
        true,
    );
    let legacy = format!("ss://{legacy_payload}#Legacy");
    let legacy_profile = SubscriptionParser::parse_text(&legacy, SOURCE_ID)
        .unwrap()
        .remove(0);
    assert_eq!(
        legacy_profile
            .outbound
            .get("password")
            .and_then(Value::as_str),
        Some("legacy-pass")
    );

    let bundle = b64(format!("{vmess_link}\n{ss_link}\n").as_bytes(), false, true);
    assert_eq!(
        SubscriptionParser::parse_text(&bundle, SOURCE_ID)
            .unwrap()
            .len(),
        2
    );
}

#[test]
fn rejects_insecure_and_malformed_links() {
    assert!(SubscriptionParser::parse_text("vless://uuid@example.org#no-port", SOURCE_ID).is_err());
    assert!(SubscriptionParser::parse_text(
        "vless://uuid@example.org:99999?security=tls#bad-port",
        SOURCE_ID
    )
    .is_err());
}

#[test]
fn builds_smart_config_with_rule_sets_and_ordering() {
    let profiles = SubscriptionParser::parse_text(&sample_subscription_json(), SOURCE_ID).unwrap();
    let selected = &profiles[2];
    let settings = AppSettings {
        routing_mode: RoutingMode::Smart,
        bypass_ru: true,
        block_ads: true,
        ..AppSettings::default()
    };
    let text =
        ConfigBuilder::build(selected, &profiles, &settings, Path::new("assets/rules")).unwrap();
    let config: Value = serde_json::from_str(&text).unwrap();

    assert_eq!(
        config.pointer("/dns/strategy").and_then(Value::as_str),
        Some("prefer_ipv4")
    );
    assert_eq!(
        config.pointer("/dns/final").and_then(Value::as_str),
        Some(ConfigBuilder::DNS_REMOTE_TAG)
    );
    let tun = config.pointer("/inbounds/0").unwrap();
    assert_eq!(tun.get("type").and_then(Value::as_str), Some("tun"));
    assert_eq!(tun.get("mtu").and_then(Value::as_u64), Some(9000));
    assert_eq!(tun.get("auto_route").and_then(Value::as_bool), Some(true));
    assert_eq!(
        tun.get("address").and_then(Value::as_array).map(Vec::len),
        Some(2)
    );

    let outbounds = config.get("outbounds").and_then(Value::as_array).unwrap();
    let selector = &outbounds[0];
    assert_eq!(
        selector.get("type").and_then(Value::as_str),
        Some("selector")
    );
    assert_eq!(
        selector.get("default").and_then(Value::as_str),
        Some(selected.id.as_str())
    );
    assert_eq!(
        selector
            .get("outbounds")
            .and_then(Value::as_array)
            .map(Vec::len),
        Some(8)
    );
    let auto = &outbounds[1];
    assert_eq!(auto.get("type").and_then(Value::as_str), Some("urltest"));
    assert_eq!(
        auto.get("outbounds")
            .and_then(Value::as_array)
            .map(Vec::len),
        Some(profiles.len())
    );
    let proxy_tags: Vec<&str> = outbounds[2..outbounds.len() - 1]
        .iter()
        .map(|item| item.get("tag").and_then(Value::as_str).unwrap())
        .collect();
    assert_eq!(
        proxy_tags,
        profiles.iter().map(|p| p.id.as_str()).collect::<Vec<_>>()
    );
    assert_eq!(
        outbounds.last().unwrap().get("tag").and_then(Value::as_str),
        Some("direct")
    );

    let route = config.get("route").unwrap();
    assert_eq!(route.get("final").and_then(Value::as_str), Some("proxy"));
    assert_eq!(
        route.get("default_domain_resolver").and_then(Value::as_str),
        Some(ConfigBuilder::DNS_BOOTSTRAP_TAG)
    );
    let rules = route.get("rules").and_then(Value::as_array).unwrap();
    assert_eq!(
        rules[0].get("action").and_then(Value::as_str),
        Some("sniff")
    );
    assert_eq!(
        rules[1].get("action").and_then(Value::as_str),
        Some("hijack-dns")
    );
    let actions: Vec<&str> = rules
        .iter()
        .map(|r| r.get("action").and_then(Value::as_str).unwrap_or(""))
        .collect();
    let reject_index = actions.iter().position(|a| *a == "reject").unwrap();
    let first_geo_route = rules
        .iter()
        .position(|r| {
            r.pointer("/rule_set/0")
                .and_then(Value::as_str)
                .is_some_and(|tag| tag == "geosite-ru" || tag == "geoip-ru")
        })
        .unwrap();
    assert!(reject_index < first_geo_route);
    let rule_sets = route.get("rule_set").and_then(Value::as_array).unwrap();
    assert_eq!(rule_sets.len(), 3);
    let tags: std::collections::HashSet<_> = rule_sets
        .iter()
        .map(|s| s.get("tag").and_then(Value::as_str).unwrap())
        .collect();
    assert_eq!(
        tags,
        std::collections::HashSet::from(["ads", "geosite-ru", "geoip-ru"])
    );
    assert!(rule_sets[0]
        .get("path")
        .and_then(Value::as_str)
        .unwrap()
        .ends_with("geosite-ads.srs"));
}

#[test]
fn builds_global_config_without_geo_rules() {
    let profiles = SubscriptionParser::parse_text(&sample_subscription_json(), SOURCE_ID).unwrap();
    let settings = AppSettings {
        routing_mode: RoutingMode::Global,
        bypass_ru: true,
        block_ads: false,
        ..AppSettings::default()
    };
    let text = ConfigBuilder::build(
        &profiles[0],
        &profiles,
        &settings,
        Path::new("assets/rules"),
    )
    .unwrap();
    let config: Value = serde_json::from_str(&text).unwrap();
    let route = config.get("route").unwrap();
    assert_eq!(route.get("final").and_then(Value::as_str), Some("proxy"));
    assert!(route.get("rule_set").is_none());
    let rules = route.get("rules").and_then(Value::as_array).unwrap();
    assert_eq!(rules.len(), 3);
    assert!(rules
        .iter()
        .any(|rule| rule.get("ip_is_private").and_then(Value::as_bool) == Some(true)));
    assert!(!rules
        .iter()
        .any(|rule| rule.pointer("/rule_set/0").and_then(Value::as_str) == Some("geosite-ru")));
    assert_eq!(routing_summary(&settings), "Все через VPN");
}

#[test]
fn formatters_and_redaction() {
    assert_eq!(format_timer(0), "00:00");
    assert_eq!(format_timer(22_998), "06:23:18");
    assert_eq!(format_timer(12), "00:12");
    assert_eq!(format_bytes(1024), "1 КБ");
    assert_eq!(format_bytes(1024 * 1024), "1 МБ");
    assert_eq!(format_speed(0), "0,0 Мбит/с");
    assert_eq!(format_speed(1_000_000), "8,0 Мбит/с");
    let masked = mask_subscription_url(Some("https://vpn.example.org:1488/sub/SECRET-TOKEN"));
    assert!(!masked.contains("SECRET-TOKEN"));
    assert!(masked.ends_with("/••••"));
    assert_eq!(mask_subscription_url(None), "локальный импорт");
    assert_eq!(clean_profile_name(Some("  My   Node  ")), "My Node");
    assert_eq!(clean_profile_name(Some("   ")), "Профиль");
    assert_eq!(clean_profile_name(None).chars().count(), 7);
    assert_eq!(
        routing_summary(&AppSettings::default()),
        "Умная · РФ напрямую"
    );
}
