//! ArtishaCore — shared Rust core for Artisha Connect (Android and Windows).
//!
//! This crate is a pure, platform-independent port of the Kotlin core logic:
//! * subscription parsing (sing-box JSON, base64 bundles, share links);
//! * stable profile IDs (sha256, first 14 hex chars);
//! * sing-box configuration builder with the same routing/rule-set contract;
//! * formatting helpers used by the UI.
//!
//! It deliberately has no Android dependencies, so it can be tested on the host
//! and cross-compiled for Android (later wired through JNI/UniFFI).

pub mod config;
pub mod formatters;
pub mod insights;
pub mod models;
pub mod subscription;
pub mod updates;
pub mod wireguard;
pub mod xray;

mod jni_bridge;

pub use config::{routing_summary, ConfigBuilder, ConfigError};
pub use formatters::{
    clean_profile_name, format_bytes, format_speed, format_timer, mask_subscription_url, sha256_hex,
};
pub use models::{
    AppSettings, ConnectionPhase, Profile, RoutingMode, SplitMode, Subscription, ThemeMode,
};
pub use subscription::{profile_id, SubscriptionError, SubscriptionParser};
