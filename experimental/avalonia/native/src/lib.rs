use std::ffi::{c_char, CStr, CString};
use std::path::Path;
use std::panic::catch_unwind;

use artisha_core::{AppSettings, ConfigBuilder, Profile, RoutingMode, SubscriptionParser};
use serde_json::{json, Value};

unsafe fn cstr_to_string(p: *const c_char) -> String {
    if p.is_null() { return String::new(); }
    CStr::from_ptr(p).to_string_lossy().into_owned()
}

fn out_string(s: String) -> *mut c_char {
    CString::new(s.replace('\0', "")).unwrap_or_default().into_raw()
}

fn parse_profile(value: &Value) -> Option<Profile> {
    let object = value.as_object()?;
    let port = object.get("port")?.as_u64()?;
    if !(1..=65535).contains(&port) { return None; }
    let outbound = object.get("outbound")?.clone();
    if !outbound.is_object() { return None; }
    Some(Profile {
        id: object.get("id")?.as_str()?.to_string(),
        name: object.get("name")?.as_str()?.to_string(),
        profile_type: object.get("type")?.as_str()?.to_string(),
        server: object.get("server")?.as_str()?.to_string(),
        port: port as u16,
        outbound,
        subscription_id: object.get("subscriptionId").and_then(Value::as_str).unwrap_or_default().to_string(),
    })
}

fn parse_settings(value: &Value) -> AppSettings {
    let routing_mode = match value.get("routingMode").and_then(Value::as_str).unwrap_or("SMART").to_ascii_uppercase().as_str() {
        "GLOBAL" => RoutingMode::Global,
        _ => RoutingMode::Smart,
    };
    AppSettings {
        routing_mode,
        bypass_ru: value.get("bypassRu").and_then(Value::as_bool).unwrap_or(true),
        block_ads: value.get("blockAds").and_then(Value::as_bool).unwrap_or(false),
        auto_select_server: value.get("autoSelectServer").and_then(Value::as_bool).unwrap_or(false),
        kill_switch: value.get("killSwitch").and_then(Value::as_bool).unwrap_or(false),
        show_memory_usage: value.get("showMemoryUsage").and_then(Value::as_bool).unwrap_or(false),
        ..AppSettings::default()
    }
}

#[no_mangle]
pub extern "C" fn artisha_ffi_version() -> *mut c_char {
    out_string("artisha-ffi 2.0.0 · artisha-core-rs 0.3.0 · Avalonia bridge".to_string())
}

#[no_mangle]
pub extern "C" fn artisha_ffi_free(ptr: *mut c_char) {
    if !ptr.is_null() { unsafe { let _ = CString::from_raw(ptr); } }
}

#[no_mangle]
pub extern "C" fn artisha_ffi_parse_text(input: *const c_char, source_id: *const c_char) -> *mut c_char {
    let text = unsafe { cstr_to_string(input) };
    let source = unsafe { cstr_to_string(source_id) };
    let result = catch_unwind(|| match SubscriptionParser::parse_text(&text, &source) {
        Ok(profiles) => {
            let items: Vec<Value> = profiles.into_iter().map(|p| json!({
                "id": p.id, "name": p.name, "type": p.profile_type, "server": p.server,
                "port": p.port, "subscriptionId": p.subscription_id, "outbound": p.outbound
            })).collect();
            json!({"ok": true, "profiles": items}).to_string()
        }
        Err(e) => json!({"ok": false, "error": e.0}).to_string(),
    });
    out_string(result.unwrap_or_else(|_| json!({"ok": false, "error": "Rust core panicked"}).to_string()))
}

#[no_mangle]
pub extern "C" fn artisha_ffi_build_config(selected_id: *const c_char, profiles_json: *const c_char, settings_json: *const c_char, rule_dir: *const c_char) -> *mut c_char {
    let selected_id = unsafe { cstr_to_string(selected_id) };
    let profiles_json = unsafe { cstr_to_string(profiles_json) };
    let settings_json = unsafe { cstr_to_string(settings_json) };
    let rule_dir = unsafe { cstr_to_string(rule_dir) };
    let result = catch_unwind(|| {
        let profiles_value: Value = match serde_json::from_str(&profiles_json) { Ok(v) => v, Err(_) => return json!({"ok": false, "error": "invalid profiles JSON"}).to_string() };
        let profiles: Vec<Profile> = profiles_value.as_array().map(|items| items.iter().filter_map(parse_profile).collect()).unwrap_or_default();
        let Some(selected) = profiles.iter().find(|p| p.id == selected_id).cloned() else {
            return json!({"ok": false, "error": "selected profile not found"}).to_string();
        };
        let settings_value: Value = match serde_json::from_str(&settings_json) { Ok(v) => v, Err(e) => return json!({"ok": false, "error": e.to_string()}).to_string() };
        let settings = parse_settings(&settings_value);
        match ConfigBuilder::build(&selected, &profiles, &settings, Path::new(&rule_dir)) {
            Ok(config) => json!({"ok": true, "config": config}).to_string(),
            Err(e) => json!({"ok": false, "error": e.0}).to_string(),
        }
    });
    out_string(result.unwrap_or_else(|_| json!({"ok": false, "error": "Rust core panicked"}).to_string()))
}

#[no_mangle]
pub extern "C" fn artisha_ffi_parse_update_manifest(raw: *const c_char) -> *mut c_char {
    let raw = unsafe { cstr_to_string(raw) };
    let result = catch_unwind(|| match artisha_core::updates::parse_update_manifest(&raw) {
        Ok(manifest) => json!({"ok": true, "manifest": manifest}).to_string(),
        Err(e) => json!({"ok": false, "error": e}).to_string(),
    });
    out_string(result.unwrap_or_else(|_| json!({"ok": false, "error": "Rust core panicked"}).to_string()))
}
