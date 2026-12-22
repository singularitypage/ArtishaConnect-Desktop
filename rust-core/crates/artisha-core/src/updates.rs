//! Pure helpers moved from the Kotlin updater and subscription metadata layer:
//! update-manifest validation, remote quota header parsing and log redaction.

use serde_json::{json, Map, Value};

fn is_sha256(value: &str) -> bool {
    value.len() == 64 && value.bytes().all(|byte| byte.is_ascii_hexdigit())
}

/// Validates and normalizes `latest.json` in the same shape as Kotlin `UpdateManifestParser`.
pub fn parse_update_manifest(raw: &str) -> Result<Value, String> {
    let value: Value = serde_json::from_str(raw)
        .map_err(|_| "Сервер обновлений вернул некорректный JSON".to_string())?;
    let root = value
        .as_object()
        .ok_or_else(|| "Сервер обновлений вернул некорректный JSON".to_string())?;
    let schema = root.get("schema").and_then(Value::as_i64).unwrap_or(1);
    if schema != 1 {
        return Err(format!("Неподдерживаемый формат манифеста обновлений: {schema}"));
    }
    let version_name = root
        .get("versionName")
        .and_then(Value::as_str)
        .unwrap_or("")
        .trim()
        .to_string();
    if version_name.is_empty() {
        return Err("В манифесте не указана версия".into());
    }
    let version_code = root.get("versionCode").and_then(Value::as_i64).unwrap_or(0);
    if version_code <= 0 {
        return Err("В манифесте не указан versionCode".into());
    }
    let apk_object = root
        .get("apks")
        .and_then(Value::as_object)
        .ok_or_else(|| "В манифесте нет списка APK".to_string())?;
    let mut apks = Map::new();
    for (abi, item) in apk_object {
        let item_object = item
            .as_object()
            .ok_or_else(|| format!("Некорректная запись APK «{abi}»"))?;
        let url = item_object
            .get("url")
            .and_then(Value::as_str)
            .unwrap_or("")
            .trim()
            .to_string();
        if !url.starts_with("https://") {
            return Err("Ссылка на APK должна начинаться с https://".into());
        }
        let sha256 = item_object
            .get("sha256")
            .and_then(Value::as_str)
            .unwrap_or("")
            .trim()
            .to_ascii_lowercase();
        if !is_sha256(&sha256) {
            return Err(format!("Некорректная SHA-256 для APK «{abi}»"));
        }
        let size_bytes = item_object
            .get("sizeBytes")
            .and_then(Value::as_i64)
            .filter(|value| *value > 0);
        apks.insert(
            abi.clone(),
            json!({"abi": abi, "url": url, "sha256": sha256, "sizeBytes": size_bytes}),
        );
    }
    if apks.is_empty() {
        return Err("В манифесте нет доступных APK".into());
    }
    let notes = root
        .get("notes")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|value| !value.is_empty())
        .map(|value| value.chars().take(4000).collect::<String>());
    let published_at = root
        .get("publishedAt")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|value| !value.is_empty())
        .map(str::to_string);
    Ok(json!({
        "versionName": version_name,
        "versionCode": version_code,
        "publishedAt": published_at,
        "notes": notes,
        "apks": apks,
    }))
}

/// Parses `Subscription-Userinfo` and `Profile-Update-Interval` headers.
pub fn parse_remote_metadata(userinfo: &str, update_interval: &str) -> Value {
    let mut upload = 0i64;
    let mut download = 0i64;
    let mut total = 0i64;
    let mut expire = 0i64;
    for part in userinfo.split(';') {
        let Some(separator) = part.find('=') else {
            continue;
        };
        if separator == 0 {
            continue;
        }
        let key = part[..separator].trim().to_ascii_lowercase();
        let Ok(value) = part[separator + 1..].trim().parse::<i64>() else {
            continue;
        };
        let value = value.max(0);
        match key.as_str() {
            "upload" => upload = value,
            "download" => download = value,
            "total" => total = value,
            "expire" => expire = value,
            _ => {}
        }
    }
    let interval = update_interval
        .trim()
        .parse::<f64>()
        .ok()
        .map(|value| value as i64)
        .filter(|value| (1..=720).contains(value))
        .unwrap_or(24);
    json!({
        "usedBytes": (upload + download).max(0),
        "totalBytes": total,
        "expiresAt": if expire > 0 { expire * 1000 } else { 0 },
        "updateIntervalHours": interval,
    })
}

/// Mirrors Kotlin `VpnRuntime.redact`: masks secret-looking key/value pairs and URL paths.
pub fn redact_log(message: &str) -> String {
    const KEYS: [&str; 9] = [
        "password",
        "passwd",
        "uuid",
        "public_key",
        "private_key",
        "short_id",
        "secret",
        "authorization",
        "token",
    ];
    let chars: Vec<char> = message.chars().collect();
    let lower: Vec<char> = chars.iter().map(|c| c.to_ascii_lowercase()).collect();
    let mut result = String::new();
    let mut i = 0usize;
    while i < chars.len() {
        let mut matched: Option<(usize, usize)> = None;
        for key in KEYS {
            let key_chars: Vec<char> = key.chars().collect();
            if i + key_chars.len() <= lower.len() && lower[i..i + key_chars.len()] == key_chars[..] {
                // Case-insensitive match; prefer the first keyword in regex order at a position.
                if matched.is_none() {
                    matched = Some((key_chars.len(), i + key_chars.len()));
                }
            }
        }
        let Some((key_len, after_key)) = matched else {
            result.push(chars[i]);
            i += 1;
            continue;
        };
        let mut sep_end = after_key;
        while sep_end < chars.len() && (chars[sep_end].is_whitespace() || chars[sep_end] == '=' || chars[sep_end] == ':') {
            sep_end += 1;
        }
        if sep_end == after_key || sep_end >= chars.len() {
            result.push(chars[i]);
            i += 1;
            continue;
        }
        let mut value_end = sep_end;
        while value_end < chars.len()
            && !chars[value_end].is_whitespace()
            && !matches!(chars[value_end], ',' | ';' | '"' | '}')
        {
            value_end += 1;
        }
        if value_end == sep_end {
            result.push(chars[i]);
            i += 1;
            continue;
        }
        result.extend(&chars[i..after_key]);
        result.extend(&chars[after_key..sep_end]);
        result.push_str("••••");
        i = value_end;
        let _ = key_len;
    }
    // Then redact path/query of http(s) URLs (same behavior as Kotlin's second regex).
    let current: Vec<char> = result.chars().collect();
    let mut out = String::new();
    let mut j = 0usize;
    while j < current.len() {
        let remaining = current.len() - j;
        let scheme_len = if remaining >= 7 && current[j..j + 7] == ['h', 't', 't', 'p', ':', '/', '/'] {
            Some(7)
        } else if remaining >= 8 && current[j..j + 8] == ['h', 't', 't', 'p', 's', ':', '/', '/'] {
            Some(8)
        } else {
            None
        };
        let Some(scheme_len) = scheme_len else {
            out.push(current[j]);
            j += 1;
            continue;
        };
        let mut authority_end = j + scheme_len;
        while authority_end < current.len() && !current[authority_end].is_whitespace() && current[authority_end] != '/' {
            authority_end += 1;
        }
        if authority_end == j + scheme_len || authority_end >= current.len() || current[authority_end] != '/' {
            out.push(current[j]);
            j += 1;
            continue;
        }
        let mut path_end = authority_end + 1;
        while path_end < current.len() && !current[path_end].is_whitespace() {
            path_end += 1;
        }
        if path_end == authority_end + 1 {
            out.push(current[j]);
            j += 1;
            continue;
        }
        out.extend(&current[j..=authority_end]);
        out.push_str("••••");
        j = path_end;
    }
    out
}
