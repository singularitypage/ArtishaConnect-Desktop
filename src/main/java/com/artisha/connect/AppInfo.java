package com.artisha.connect;

/** Build/version constants and the dedicated PC update channel. */
public final class AppInfo {
    private AppInfo() {}

    public static final String VERSION_NAME = "1.0.28-beta";
    public static final int VERSION_CODE = 29;
    public static final String DISPLAY_NAME = "Artisha Connect";
    public static final String CHANNEL = "Beta";
    public static final String REPO = "singularitypage/ArtishaConnect-Desktop";
    public static final String RELEASES_PAGE = "https://github.com/" + REPO + "/releases";
    public static final String UPDATE_MANIFEST_URL = "https://github.com/" + REPO + "/releases/latest/download/latest.json";
}
