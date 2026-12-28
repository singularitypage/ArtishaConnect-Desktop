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

#[cfg(target_os = "linux")]
fn set_backdrop_blur(title: &str, enabled: bool) -> bool {
    linux_backdrop::set_blur(title, enabled)
}

#[cfg(not(any(target_os = "windows", target_os = "linux")))]
fn set_backdrop_blur(_title: &str, _enabled: bool) -> bool {
    false
}

#[cfg(target_os = "linux")]
mod linux_backdrop {
    use std::ffi::{c_char, c_int, c_long, c_uint, c_ulong, c_void, CStr};
    use std::ptr;
    use std::slice;

    const XA_CARDINAL: c_ulong = 6;
    const PROP_MODE_REPLACE: c_int = 0;

    #[link(name = "X11")]
    #[allow(non_snake_case)]
    extern "C" {
        fn XOpenDisplay(name: *const c_char) -> *mut c_void;
        fn XCloseDisplay(display: *mut c_void) -> c_int;
        fn XDefaultRootWindow(display: *mut c_void) -> c_ulong;
        fn XInternAtom(display: *mut c_void, name: *const c_char, only_if_exists: c_int) -> c_ulong;
        fn XQueryTree(display: *mut c_void, window: c_ulong, root_return: *mut c_ulong, parent_return: *mut c_ulong, children_return: *mut *mut c_ulong, nchildren_return: *mut c_uint) -> c_int;
        fn XGetWindowProperty(display: *mut c_void, window: c_ulong, property: c_ulong, long_offset: c_long, long_length: c_long, delete: c_int, req_type: c_ulong, actual_type_return: *mut c_ulong, actual_format_return: *mut c_int, nitems_return: *mut c_ulong, bytes_after_return: *mut c_ulong, prop_return: *mut *mut u8) -> c_int;
        fn XFetchName(display: *mut c_void, window: c_ulong, name_return: *mut *mut c_char) -> c_int;
        fn XGetGeometry(display: *mut c_void, drawable: c_ulong, root_return: *mut c_ulong, x_return: *mut c_int, y_return: *mut c_int, width_return: *mut c_uint, height_return: *mut c_uint, border_width_return: *mut c_uint, depth_return: *mut c_uint) -> c_int;
        fn XChangeProperty(display: *mut c_void, window: c_ulong, property: c_ulong, property_type: c_ulong, format: c_int, mode: c_int, data: *const u8, nelements: c_int) -> c_int;
        fn XDeleteProperty(display: *mut c_void, window: c_ulong, property: c_ulong) -> c_int;
        fn XFlush(display: *mut c_void) -> c_int;
        fn XFree(data: *mut c_void) -> c_int;
    }

    /// KDE Plasma / KWin uses this property to blur the area behind a translucent window.
    /// The window is located by its unique title and, when available, by _NET_WM_PID, so the
    /// property lands on the client window rather than the window-manager frame.
    pub fn set_blur(title: &str, enabled: bool) -> bool {
        unsafe {
            let display = XOpenDisplay(ptr::null());
            if display.is_null() { return false; }
            let result = (|| {
                let root = XDefaultRootWindow(display);
                let net_name = XInternAtom(display, b"_NET_WM_NAME\0".as_ptr() as *const c_char, 1);
                let utf8 = XInternAtom(display, b"UTF8_STRING\0".as_ptr() as *const c_char, 1);
                let net_pid = XInternAtom(display, b"_NET_WM_PID\0".as_ptr() as *const c_char, 1);
                let blur_atom = XInternAtom(display, b"_KDE_NET_WM_BLUR_BEHIND_REGION\0".as_ptr() as *const c_char, 0);
                if blur_atom == 0 { return false; }
                let mut fallback = 0u64;
                let window = find_window(display, root, title, net_name, utf8, net_pid, std::process::id() as c_long, 0, &mut fallback);
                let window = if window != 0 { window } else { fallback };
                if window == 0 { return false; }
                if !enabled {
                    XDeleteProperty(display, window, blur_atom);
                    XFlush(display);
                    return true;
                }
                let mut root_ret = 0; let mut x = 0; let mut y = 0;
                let mut width = 0; let mut height = 0; let mut border = 0; let mut depth = 0;
                if XGetGeometry(display, window, &mut root_ret, &mut x, &mut y, &mut width, &mut height, &mut border, &mut depth) == 0 {
                    return false;
                }
                // X11 format-32 properties are passed as C longs (64-bit on x86_64 Linux).
                let region: [c_long; 4] = [0, 0, width as c_long, height as c_long];
                let ok = XChangeProperty(display, window, blur_atom, XA_CARDINAL, 32, PROP_MODE_REPLACE,
                        region.as_ptr() as *const u8, 4) != 0;
                XFlush(display);
                ok
            })();
            XCloseDisplay(display);
            result
        }
    }

    unsafe fn get_cardinal(display: *mut c_void, window: c_ulong, atom: c_ulong) -> Option<c_long> {
        if atom == 0 { return None; }
        let mut actual_type = 0; let mut actual_format = 0; let mut nitems = 0; let mut bytes_after = 0;
        let mut data: *mut u8 = ptr::null_mut();
        let status = XGetWindowProperty(display, window, atom, 0, 1, 0, XA_CARDINAL,
                &mut actual_type, &mut actual_format, &mut nitems, &mut bytes_after, &mut data);
        if status != 0 || data.is_null() || actual_format != 32 || nitems < 1 {
            if !data.is_null() { XFree(data as *mut c_void); }
            return None;
        }
        let value = ptr::read_unaligned(data as *const c_long);
        XFree(data as *mut c_void);
        Some(value)
    }

    unsafe fn title_matches(display: *mut c_void, window: c_ulong, title: &str, net_name: c_ulong, utf8: c_ulong) -> bool {
        let mut actual_type = 0; let mut actual_format = 0; let mut nitems = 0; let mut bytes_after = 0;
        let mut data: *mut u8 = ptr::null_mut();
        let status = XGetWindowProperty(display, window, net_name, 0, 256, 0, utf8,
                &mut actual_type, &mut actual_format, &mut nitems, &mut bytes_after, &mut data);
        if status == 0 && !data.is_null() {
            let matched = actual_format == 8 && slice::from_raw_parts(data, nitems as usize) == title.as_bytes();
            XFree(data as *mut c_void);
            if matched { return true; }
        } else if !data.is_null() {
            XFree(data as *mut c_void);
        }
        let mut name: *mut c_char = ptr::null_mut();
        if XFetchName(display, window, &mut name) != 0 && !name.is_null() {
            let matched = CStr::from_ptr(name).to_bytes() == title.as_bytes();
            XFree(name as *mut c_void);
            matched
        } else { false }
    }

    unsafe fn find_window(display: *mut c_void, parent: c_ulong, title: &str, net_name: c_ulong, utf8: c_ulong,
            net_pid: c_ulong, pid: c_long, depth: usize, fallback: &mut c_ulong) -> c_ulong {
        if depth > 6 { return 0; }
        let mut root_ret = 0; let mut parent_ret = 0; let mut children: *mut c_ulong = ptr::null_mut(); let mut count = 0;
        if XQueryTree(display, parent, &mut root_ret, &mut parent_ret, &mut children, &mut count) == 0 { return 0; }
        let mut result = 0;
        if !children.is_null() {
            let kids = slice::from_raw_parts(children, count as usize);
            for &child in kids {
                if title_matches(display, child, title, net_name, utf8) {
                    if get_cardinal(display, child, net_pid) == Some(pid) { result = child; break; }
                    *fallback = child;
                }
                let nested = find_window(display, child, title, net_name, utf8, net_pid, pid, depth + 1, fallback);
                if nested != 0 { result = nested; break; }
            }
            XFree(children as *mut c_void);
        }
        result
    }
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
