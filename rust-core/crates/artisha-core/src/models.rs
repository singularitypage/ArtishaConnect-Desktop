//! Domain models mirrored from Kotlin `core/Models.kt`.
//! `outbound` is kept as a JSON value (not a string) so parsing and config
//! generation do not need a second serialization round-trip.

use serde_json::Value;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ConnectionPhase {
    Disconnected,
    Connecting,
    Connected,
    Disconnecting,
    Error,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RoutingMode {
    Smart,
    Global,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SplitMode {
    Off,
    Exclude,
    Include,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ThemeMode {
    Dark,
    Light,
    System,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Profile {
    pub id: String,
    pub name: String,
    /// sing-box outbound type, e.g. `vless`, `hysteria2`, `tuic`, `trojan`.
    pub profile_type: String,
    pub server: String,
    pub port: u16,
    /// Proxy outbound itself. Its `tag` equals `id` after parsing.
    pub outbound: Value,
    pub subscription_id: String,
}

impl Profile {
    /// Mirrors `Profile.securityLabel`: "" | "TLS" | "Reality".
    pub fn security_label(&self) -> &'static str {
        let Some(tls) = self.outbound.get("tls").and_then(Value::as_object) else {
            return "";
        };
        if !tls.get("enabled").and_then(Value::as_bool).unwrap_or(false) {
            return "";
        }
        let is_reality = tls
            .get("reality")
            .and_then(Value::as_object)
            .and_then(|reality| reality.get("enabled"))
            .and_then(Value::as_bool)
            .unwrap_or(false);
        if is_reality {
            "Reality"
        } else {
            "TLS"
        }
    }

    pub fn is_reality(&self) -> bool {
        self.security_label() == "Reality"
    }

    pub fn is_quic(&self) -> bool {
        matches!(
            self.profile_type.as_str(),
            "hysteria2" | "tuic" | "hysteria"
        )
    }

    pub fn protocol_label(&self) -> String {
        match self.profile_type.to_ascii_lowercase().as_str() {
            "vless" => "VLESS".into(),
            "vmess" => "VMess".into(),
            "trojan" => "Trojan".into(),
            "hysteria2" => "Hysteria2".into(),
            "hysteria" => "Hysteria".into(),
            "tuic" => "TUIC".into(),
            "shadowsocks" => "Shadowsocks".into(),
            "anytls" => "AnyTLS".into(),
            "wireguard" => "WireGuard".into(),
            "socks" => "SOCKS".into(),
            "http" => "HTTP".into(),
            "ssh" => "SSH".into(),
            other => capitalize_first(other),
        }
    }

    pub fn protocol_short(&self) -> String {
        match self.profile_type.to_ascii_lowercase().as_str() {
            "vless" => "VLESS".into(),
            "vmess" => "VMESS".into(),
            "trojan" => "TROJ".into(),
            "hysteria2" => "HY2".into(),
            "hysteria" => "HY".into(),
            "tuic" => "TUIC".into(),
            "shadowsocks" => "SS".into(),
            "anytls" => "ANY".into(),
            "wireguard" => "WG".into(),
            "socks" => "SOCKS".into(),
            "http" => "HTTP".into(),
            "ssh" => "SSH".into(),
            other => other.chars().take(5).collect::<String>().to_uppercase(),
        }
    }

    pub fn subtitle(&self) -> String {
        if self.is_quic() {
            format!("QUIC · UDP {}", self.port)
        } else if !self.security_label().is_empty() {
            format!("{} · TCP {}", self.security_label(), self.port)
        } else {
            format!("TCP {}", self.port)
        }
    }

    pub fn filter_category(&self) -> &'static str {
        if self.is_reality() {
            "Reality"
        } else if self.is_quic() {
            "QUIC"
        } else if !self.security_label().is_empty() {
            "TLS"
        } else {
            "Другие"
        }
    }
}

fn capitalize_first(value: &str) -> String {
    let mut chars = value.chars();
    match chars.next() {
        Some(first) => first.to_uppercase().collect::<String>() + chars.as_str(),
        None => String::new(),
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct Subscription {
    pub id: String,
    pub title: String,
    pub url: Option<String>,
    pub updated_at: i64,
    pub profiles: Vec<Profile>,
    pub is_local: bool,
}

#[derive(Debug, Clone, PartialEq)]
pub struct CustomRouteRule {
    pub value: String,
    pub action: String,
}

#[derive(Debug, Clone, PartialEq)]
pub struct AppSettings {
    pub selected_profile_id: Option<String>,
    pub routing_mode: RoutingMode,
    pub bypass_ru: bool,
    pub block_ads: bool,
    pub split_mode: SplitMode,
    pub split_packages: Vec<String>,
    pub auto_connect: bool,
    pub auto_select_server: bool,
    pub kill_switch: bool,
    pub show_memory_usage: bool,
    pub theme_mode: ThemeMode,
    pub dns_provider: String,
    pub custom_dns: String,
    pub custom_rules: Vec<CustomRouteRule>,
}

impl Default for AppSettings {
    fn default() -> Self {
        Self {
            selected_profile_id: None,
            routing_mode: RoutingMode::Smart,
            bypass_ru: true,
            block_ads: false,
            split_mode: SplitMode::Off,
            split_packages: Vec::new(),
            auto_connect: false,
            auto_select_server: false,
            kill_switch: false,
            show_memory_usage: false,
            theme_mode: ThemeMode::Dark,
            dns_provider: "CLOUDFLARE".into(),
            custom_dns: String::new(),
            custom_rules: Vec::new(),
        }
    }
}
