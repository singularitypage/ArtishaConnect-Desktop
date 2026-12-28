package com.artisha.vpn.rust;

/**
 * JNI entry points of the shared Rust core. The package and class name match the Android app
 * so the exact same ArtishaCore 1.0.0 native exports are used on Windows.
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
    /** Windows-only blur-behind hook; returns false on other platforms or if the window is not found. */
    public static native boolean nativeSetBackdropBlur(String windowTitle, boolean enabled);
    /** Advanced accent-policy control used for tuning the Windows backdrop effect. */
    public static native boolean nativeSetBackdropBlurMode(String windowTitle, int state, int flags, int gradientColor);
}
