package com.artisha.connect;

/** Build/version constants and the dedicated PC update channel. */
public final class AppInfo {
    private AppInfo() {}

    public static final String VERSION_NAME = "1.1.0-beta";
    public static final int VERSION_CODE = 31;
    public static final String CORE_NAME = "ArtishaCore";
    public static final String CORE_VERSION = "1.0.0";
    public static final String CORE_DISPLAY = CORE_NAME + " " + CORE_VERSION;
    public static final String DISPLAY_NAME = "Artisha Connect";
    public static final String CHANNEL = "Beta";
    public static final String REPO = "singularitypage/ArtishaConnect-Desktop";
    public static final String RELEASES_PAGE = "https://github.com/" + REPO + "/releases";
    public static final String UPDATE_MANIFEST_URL = "https://github.com/" + REPO + "/releases/latest/download/latest.json";
    public static final String LINUX_MANIFEST_URL = "https://github.com/" + REPO + "/releases/latest/download/linux-latest.json";
    public static String updateManifestUrl() { return Platform.isLinux() ? LINUX_MANIFEST_URL : UPDATE_MANIFEST_URL; }
}
