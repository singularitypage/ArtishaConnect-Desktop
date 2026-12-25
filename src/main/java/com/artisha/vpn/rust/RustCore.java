package com.artisha.vpn.rust;

/**
 * JNI entry points of the shared Rust core. The package and class name match the Android app
 * so the exact same native exports (artisha-core 0.3.0) are used on Windows.
 */
public final class RustCore {
    private RustCore() {}

    public static native String nativeVersion();
    public static native String nativeConfigOrigin(String profileServer, String subscriptionUrl, boolean localImport);
    public static native String nativeSubscriptionLabel(String title, String subscriptionUrl, boolean localImport);
    public static native String nativeParseText(String input, String sourceId);
    public static native String nativeBuildConfig(String selectedId, String profilesJson, String settingsJson, String ruleDir);
    public static native String nativeParseUpdateManifest(String json);
    public static native String nativeParseRemoteMetadata(String userinfo, String updateInterval);
    public static native String nativeRedactLog(String message);
    public static native String nativeSha256File(String path);
}
