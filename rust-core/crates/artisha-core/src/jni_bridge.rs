//! JNI bridge used by the experimental 1.4.0 build.
//! Kotlin side calls `com.artisha.vpn.rust.RustCore.nativeParseText` / `nativeBuildConfig`.
//! The heavy lifting stays in the pure Rust modules; this file only translates JNI strings.

use std::path::Path;

use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jint, jstring};
use jni::JNIEnv;
use serde_json::{json, Map, Value};

use crate::{AppSettings, ConfigBuilder, Profile, RoutingMode, SubscriptionParser};
use crate::models::CustomRouteRule;

const CORE_VERSION: &str = concat!(
    "ArtishaCore ",
    env!("CARGO_PKG_VERSION")
);

fn java_string(env: &mut JNIEnv<'_>, text: String) -> jstring {
    match env.new_string(text) {
        Ok(value) => value.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

fn read_string(env: &mut JNIEnv<'_>, value: &JString<'_>) -> Option<String> {
    env.get_string(value).ok().map(Into::into)
}

#[no_mangle]
pub extern "system" fn Java_com_artisha_vpn_rust_RustCore_nativeVersion<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    java_string(&mut env, CORE_VERSION.to_string())
}

/// Applies the native Windows blur-behind to the app window when glass is used without a custom image.
/// On platforms without a supported compositor hook it is a harmless no-op returning false.
#[no_mangle]
pub extern "system" fn Java_com_artisha_vpn_rust_RustCore_nativeSetBackdropBlur<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    title: JString<'local>,
    enabled: jboolean,
) -> jboolean {
    let Some(title) = read_string(&mut env, &title) else {
        return 0;
    };
    if set_backdrop_blur(&title, enabled != 0) { 1 } else { 0 }
}

#[no_mangle]
pub extern "system" fn Java_com_artisha_vpn_rust_RustCore_nativeSetBackdropBlurMode<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    title: JString<'local>,
    state: jint,
    flags: jint,
    color: jint,
) -> jboolean {
    let Some(title) = read_string(&mut env, &title) else { return 0; };
    if set_backdrop_blur_mode(&title, state, flags, color as u32) { 1 } else { 0 }
}

#[cfg(target_os = "windows")]
fn set_backdrop_blur_mode(title: &str, state: i32, flags: i32, color: u32) -> bool {
    win_backdrop::set_blur_policy(title, state, flags, color)
}

#[cfg(not(target_os = "windows"))]
fn set_backdrop_blur_mode(_title: &str, _state: i32, _flags: i32, _color: u32) -> bool { false }

#[cfg(target_os = "windows")]
fn set_backdrop_blur(title: &str, enabled: bool) -> bool {
    win_backdrop::set_blur(title, enabled)
}

#[cfg(not(target_os = "windows"))]
fn set_backdrop_blur(_title: &str, _enabled: bool) -> bool {
    false
}

#[cfg(target_os = "windows")]
mod win_backdrop {
    use std::ffi::c_void;

    #[repr(C)]
    struct AccentPolicy {
        state: i32,
        flags: i32,
        gradient_color: u32,
        animation_id: i32,
    }

    #[repr(C)]
    struct WindowCompositionAttributeData {
        attribute: i32,
        data: *mut c_void,
        size_of_data: usize,
    }

    #[link(name = "user32")]
    extern "system" {
        fn FindWindowW(class_name: *const u16, window_name: *const u16) -> isize;
        fn SetWindowCompositionAttribute(hwnd: isize, data: *mut WindowCompositionAttributeData) -> i32;
    }

    /// `SetWindowCompositionAttribute(WCA_ACCENT_POLICY)` with ACCENT_ENABLE_BLURBEHIND (3).
    /// The app window is undecorated and has a unique title, so the native handle is resolved
    /// by title without exposing AWT internals or depending on a JNA installation.
    pub fn set_blur(title: &str, enabled: bool) -> bool {
        // AccentFlags = 2 (ACCENT_FLAG_DRAW_ALL_BORDERS) produced a black overlay on some
        // Windows 11 builds, hiding the desktop behind the blur. Flags = 0 keeps the blur
        // transparent and lets the current desktop content show through correctly.
        set_blur_policy(title, if enabled { 3 } else { 0 }, 0, 0)
    }

    pub fn set_blur_policy(title: &str, state: i32, flags: i32, color: u32) -> bool {
        let wide: Vec<u16> = title.encode_utf16().chain(std::iter::once(0)).collect();
        let hwnd = unsafe { FindWindowW(std::ptr::null(), wide.as_ptr()) };
        if hwnd == 0 {
            return false;
        }
        let mut policy = AccentPolicy {
            state,
            flags,
            gradient_color: color,
            animation_id: 0,
        };
        let mut data = WindowCompositionAttributeData {
            attribute: 19,
            data: (&mut policy as *mut AccentPolicy).cast(),
            size_of_data: std::mem::size_of::<AccentPolicy>(),
        };
        unsafe { SetWindowCompositionAttribute(hwnd, &mut data) != 0 }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_artisha_vpn_rust_RustCore_nativeConfigOrigin<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    profile_server: JString<'local>,
    subscription_url: JString<'local>,
    local_import: jboolean,
) -> jstring {
    let (Some(profile_server), Some(subscription_url)) = (
        read_string(&mut env, &profile_server),
        read_string(&mut env, &subscription_url),
    ) else {
        return java_string(&mut env, String::new());
    };
    let origin = crate::insights::config_origin_for_url(&profile_server, &subscription_url, local_import != 0);
    java_string(&mut env, origin.to_string())
}

#[no_mangle]
pub extern "system" fn Java_com_artisha_vpn_rust_RustCore_nativeSubscriptionLabel<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    title: JString<'local>,
    subscription_url: JString<'local>,
    local_import: jboolean,
) -> jstring {
    let (Some(title), Some(subscription_url)) = (
        read_string(&mut env, &title),
        read_string(&mut env, &subscription_url),
    ) else {
        return java_string(&mut env, String::new());
    };
    let label = crate::insights::subscription_label_for_url(&title, &subscription_url, local_import != 0);
    java_string(&mut env, label)
}

#[no_mangle]
pub extern "system" fn Java_com_artisha_vpn_rust_RustCore_nativeParseText<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    input: JString<'local>,
    source_id: JString<'local>,
) -> jstring {
    let Some(input) = read_string(&mut env, &input) else {
        return java_string(
            &mut env,
            json!({"ok": false, "error": "input is null"}).to_string(),
        );
    };
    let Some(source_id) = read_string(&mut env, &source_id) else {
        return java_string(
            &mut env,
            json!({"ok": false, "error": "sourceId is null"}).to_string(),
        );
    };
    match SubscriptionParser::parse_text(&input, &source_id) {
        Ok(profiles) => {
            let items: Vec<Value> = profiles
                .into_iter()
                .map(|profile| {
                    json!({
                        "id": profile.id,
                        "name": profile.name,
                        "type": profile.profile_type,
                        "server": profile.server,
                        "port": profile.port,
                        "subscriptionId": profile.subscription_id,
                        "outbound": profile.outbound,
                    })
                })
                .collect();
            java_string(&mut env, json!({"ok": true, "profiles": items}).to_string())
        }
        Err(error) => java_string(&mut env, json!({"ok": false, "error": error.0}).to_string()),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_artisha_vpn_rust_RustCore_nativeBuildConfig<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    selected_id: JString<'local>,
    profiles_json: JString<'local>,
    settings_json: JString<'local>,
    rule_dir: JString<'local>,
) -> jstring {
    let (Some(selected_id), Some(profiles_json), Some(settings_json), Some(rule_dir)) = (
        read_string(&mut env, &selected_id),
        read_string(&mut env, &profiles_json),
        read_string(&mut env, &settings_json),
        read_string(&mut env, &rule_dir),
    ) else {
        return java_string(
            &mut env,
            json!({"ok": false, "error": "null argument"}).to_string(),
        );
    };

    let profiles: Option<Vec<Profile>> = serde_json::from_str::<Value>(&profiles_json)
        .ok()
        .and_then(|value| value.as_array().cloned())
        .map(|items| items.iter().filter_map(parse_profile).collect());
    let Some(profiles) = profiles else {
        return java_string(
            &mut env,
            json!({"ok": false, "error": "invalid profiles JSON"}).to_string(),
        );
    };
    let Some(selected) = profiles
        .iter()
        .find(|profile| profile.id == selected_id)
        .cloned()
    else {
        return java_string(
            &mut env,
            json!({"ok": false, "error": "selected profile not found"}).to_string(),
        );
    };
    let settings = match serde_json::from_str::<Value>(&settings_json) {
        Ok(value) => parse_settings(&value),
        Err(error) => {
            return java_string(
                &mut env,
                json!({"ok": false, "error": error.to_string()}).to_string(),
            )
        }
    };
    match ConfigBuilder::build(&selected, &profiles, &settings, Path::new(&rule_dir)) {
        Ok(config) => java_string(&mut env, json!({"ok": true, "config": config}).to_string()),
        Err(error) => java_string(&mut env, json!({"ok": false, "error": error.0}).to_string()),
    }
}

fn string_field(object: &Map<String, Value>, key: &str) -> Option<String> {
    object.get(key).and_then(Value::as_str).map(str::to_string)
}

fn parse_profile(value: &Value) -> Option<Profile> {
    let object = value.as_object()?;
    let port = object.get("port")?.as_u64()?;
    if !(1..=65535).contains(&port) {
        return None;
    }
    let outbound = object.get("outbound")?.clone();
    if !outbound.is_object() {
        return None;
    }
    Some(Profile {
        id: string_field(object, "id")?,
        name: string_field(object, "name")?,
        profile_type: string_field(object, "type")?,
        server: string_field(object, "server")?,
        port: port as u16,
        outbound,
        subscription_id: string_field(object, "subscriptionId").unwrap_or_default(),
    })
}

fn parse_settings(value: &Value) -> AppSettings {
    let custom_rules = value
        .get("customRules")
        .and_then(Value::as_array)
        .map(|items| {
            items.iter().filter_map(|item| {
                let object = item.as_object()?;
                let value = string_field(object, "value")?.trim().to_string();
                if value.is_empty() { return None; }
                Some(CustomRouteRule {
                    value,
                    action: string_field(object, "action").unwrap_or_else(|| "PROXY".into()),
                })
            }).collect()
        })
        .unwrap_or_default();
    let routing_mode = match value
        .get("routingMode")
        .and_then(Value::as_str)
        .unwrap_or("SMART")
        .to_ascii_uppercase()
        .as_str()
    {
        "GLOBAL" => RoutingMode::Global,
        _ => RoutingMode::Smart,
    };
    AppSettings {
        routing_mode,
        bypass_ru: value
            .get("bypassRu")
            .and_then(Value::as_bool)
            .unwrap_or(true),
        block_ads: value
            .get("blockAds")
            .and_then(Value::as_bool)
            .unwrap_or(false),
        auto_select_server: value
            .get("autoSelectServer")
            .and_then(Value::as_bool)
            .unwrap_or(false),
        kill_switch: value
            .get("killSwitch")
            .and_then(Value::as_bool)
            .unwrap_or(false),
        show_memory_usage: value
            .get("showMemoryUsage")
            .and_then(Value::as_bool)
            .unwrap_or(false),
        dns_provider: value
            .get("dnsProvider")
            .and_then(Value::as_str)
            .unwrap_or("CLOUDFLARE")
            .to_string(),
        custom_dns: value
            .get("customDns")
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_string(),
        custom_rules,
        ..AppSettings::default()
    }
}

#[no_mangle]
pub extern "system" fn Java_com_artisha_vpn_rust_RustCore_nativeParseUpdateManifest<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    json: JString<'local>,
) -> jstring {
    let Some(json) = read_string(&mut env, &json) else {
        return java_string(&mut env, serde_json::json!({"ok": false, "error": "manifest is null"}).to_string());
    };
    match crate::updates::parse_update_manifest(&json) {
        Ok(manifest) => java_string(&mut env, serde_json::json!({"ok": true, "manifest": manifest}).to_string()),
        Err(error) => java_string(&mut env, serde_json::json!({"ok": false, "error": error}).to_string()),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_artisha_vpn_rust_RustCore_nativeParseRemoteMetadata<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    userinfo: JString<'local>,
    update_interval: JString<'local>,
) -> jstring {
    let userinfo = read_string(&mut env, &userinfo).unwrap_or_default();
    let update_interval = read_string(&mut env, &update_interval).unwrap_or_default();
    let value = crate::updates::parse_remote_metadata(&userinfo, &update_interval);
    java_string(&mut env, value.to_string())
}

#[no_mangle]
pub extern "system" fn Java_com_artisha_vpn_rust_RustCore_nativeRedactLog<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    message: JString<'local>,
) -> jstring {
    let Some(message) = read_string(&mut env, &message) else {
        return java_string(&mut env, String::new());
    };
    java_string(&mut env, crate::updates::redact_log(&message))
}

#[no_mangle]
pub extern "system" fn Java_com_artisha_vpn_rust_RustCore_nativeSha256File<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
) -> jstring {
    let Some(path) = read_string(&mut env, &path) else {
        return java_string(&mut env, String::new());
    };
    use sha2::{Digest, Sha256};
    use std::io::Read;
    let hash = (|| {
        let mut file = std::fs::File::open(&path).ok()?;
        let mut hasher = Sha256::new();
        let mut buffer = [0u8; 65_536];
        loop {
            let read = file.read(&mut buffer).ok()?;
            if read == 0 {
                break;
            }
            hasher.update(&buffer[..read]);
        }
        let digest = hasher.finalize();
        let mut hex = String::with_capacity(digest.len() * 2);
        for byte in digest {
            use std::fmt::Write;
            let _ = write!(&mut hex, "{byte:02x}");
        }
        Some(hex)
    })();
    java_string(&mut env, hash.unwrap_or_default())
}
