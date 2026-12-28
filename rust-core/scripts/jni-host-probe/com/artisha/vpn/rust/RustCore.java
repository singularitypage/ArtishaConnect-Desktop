package com.artisha.vpn.rust;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;

/**
 * Host-JVM smoke probe for the Rust JNI bridge (the method names/signatures mirror Kotlin RustCore).
 * It validates the exported JNI symbols and the JSON contract without needing an Android device.
 * This class is NOT part of the APK.
 */
public final class RustCore {
    public static native String nativeVersion();
    public static native String nativeParseText(String input, String sourceId);
    public static native String nativeBuildConfig(String selectedId, String profilesJson, String settingsJson, String ruleDir);
    public static native String nativeParseUpdateManifest(String json);
    public static native String nativeParseRemoteMetadata(String userinfo, String updateInterval);
    public static native String nativeRedactLog(String message);
    public static native String nativeSha256File(String path);

    public static void main(String[] args) throws Exception {
        System.load(args[0]);
        String version = nativeVersion();
        System.out.println("VERSION=" + version);
        // The crate moved to the 1.0.0 shared-core version line; keep this smoke probe in sync.
        if (!version.equals("ArtishaCore 1.0.0")) throw new RuntimeException("unexpected version");

        String sub = "{\"outbounds\":[{\"type\":\"vless\",\"tag\":\"JNI Probe\",\"server\":\"vpn.example.org\",\"server_port\":443,\"uuid\":\"11111111-1111-4111-8111-111111111111\",\"tls\":{\"enabled\":true,\"server_name\":\"example.com\"}}]}";
        String parsed = nativeParseText(sub, "sub-jni-probe");
        System.out.println("PARSED=" + parsed);
        if (!parsed.contains("\"ok\":true") || !parsed.contains("\"profiles\":[")) throw new RuntimeException("parse failed");
        String id = parsed.split("\"id\":\"")[1].split("\"")[0];
        if (!id.equals("0fd0fc52773af3")) throw new RuntimeException("profile id mismatch: " + id);

        String profiles = "[{\"id\":\"" + id + "\",\"name\":\"JNI Probe\",\"type\":\"vless\",\"server\":\"vpn.example.org\",\"port\":443,\"subscriptionId\":\"sub-jni-probe\",\"outbound\":{\"type\":\"vless\",\"tag\":\"" + id + "\",\"server\":\"vpn.example.org\",\"server_port\":443,\"uuid\":\"11111111-1111-4111-8111-111111111111\",\"tls\":{\"enabled\":true,\"server_name\":\"example.com\"}}}]";
        String settings = "{\"routingMode\":\"SMART\",\"bypassRu\":true,\"blockAds\":true}";
        String built = nativeBuildConfig(id, profiles, settings, "assets/rules");
        System.out.println("BUILD_PREFIX=" + built.substring(0, Math.min(180, built.length())));
        if (!built.contains("\"ok\":true") || !built.contains("geosite-ads.srs") || !built.contains("selector")) throw new RuntimeException("build failed: " + built);

        String autoSettings = "{\"routingMode\":\"SMART\",\"bypassRu\":true,\"blockAds\":false,\"autoSelectServer\":true}";
        String autoBuilt = nativeBuildConfig(id, profiles, autoSettings, "assets/rules");
        if (!autoBuilt.contains("\"ok\":true") || !autoBuilt.contains("3m") || !autoBuilt.contains("urltest")) throw new RuntimeException("auto build failed: " + autoBuilt);

        String manifest = "{\"versionName\":\"1.8.0\",\"versionCode\":15,\"apks\":{\"arm64-v8a\":{\"url\":\"https://example.org/app.apk\",\"sha256\":\"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\"}}}";
        String manifestResult = nativeParseUpdateManifest(manifest);
        System.out.println("MANIFEST=" + manifestResult);
        if (!manifestResult.contains("\"ok\":true") || !manifestResult.contains("\"versionName\":\"1.8.0\"")) throw new RuntimeException("manifest parse failed");
        if (!nativeParseUpdateManifest("{\"versionName\":\"x\"}").contains("\"ok\":false")) throw new RuntimeException("bad manifest should fail");

        String meta = nativeParseRemoteMetadata("upload=1; download=2; total=10; expire=5", "12");
        System.out.println("META=" + meta);
        if (!meta.contains("\"usedBytes\":3") || !meta.contains("\"updateIntervalHours\":12")) throw new RuntimeException("metadata parse failed");

        String redacted = nativeRedactLog("password=hunter2 https://example.org/secret/path");
        System.out.println("REDACTED=" + redacted);
        if (redacted.contains("hunter2") || redacted.contains("secret/path") || !redacted.contains("password=••••")) throw new RuntimeException("redaction failed");

        Path hashFile = Files.createTempFile("artisha-sha-probe-", ".bin");
        try {
            byte[] content = "Artisha Connect JNI SHA probe".getBytes(StandardCharsets.UTF_8);
            Files.write(hashFile, content);
            String rustHash = nativeSha256File(hashFile.toString());
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(content);
            StringBuilder expected = new StringBuilder();
            for (byte b : digest) expected.append(String.format("%02x", b & 0xff));
            if (!expected.toString().equals(rustHash)) throw new RuntimeException("file SHA mismatch: " + rustHash);
            System.out.println("SHA_FILE_OK");
        } finally {
            Files.deleteIfExists(hashFile);
        }

        String bad = nativeParseText("not a subscription", "sub-jni-probe");
        System.out.println("BAD=" + bad);
        if (!bad.contains("\"ok\":false")) throw new RuntimeException("bad input should fail gracefully");
        System.out.println("JNI_PROBE_OK");
    }
}
