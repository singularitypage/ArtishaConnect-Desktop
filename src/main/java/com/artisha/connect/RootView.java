package com.artisha.connect;

import javax.imageio.ImageIO;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.Frame;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.MouseInfo;
import java.awt.Point;
import java.awt.RadialGradientPaint;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.awt.image.ConvolveOp;
import java.awt.image.Kernel;
import java.io.File;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** The entire Artisha Connect desktop window is a custom-painted, responsive-retina-safe panel. */
public final class RootView extends JPanel {
    public enum Page { HOME, LOCATIONS, PROTECTION, PROCESSES, EXPERIMENTS, MORE, LOGS, LEGAL, ABOUT, HISTORY }

    private static final int SIDEBAR_W = 236;
    private static final int MAIN_X = 264;
    private static final int RIGHT_MARGIN = 28;
    private static final int WINDOW_CONTROLS_SPACE = 132;
    private static final int WIN_GROUP_W = 108, WIN_GROUP_H = 30, WIN_GROUP_TOP = 8, WIN_GROUP_RIGHT = 14;
    private static final int HEADER_BOTTOM = 102;
    private static final int FRAME_DELAY_MS = 16; // ~60 fps
    private static final long TOAST_LIFETIME_MS = 4500L;
    private static final long TOAST_FADE_IN_MS = 160L;
    private static final long TOAST_FADE_OUT_MS = 320L;
    private static final String VERSION = AppInfo.VERSION_NAME;
    private static final String REPO_URL = AppInfo.RELEASES_PAGE;

    private final Store store;
    private final Engine engine;
    private final boolean live;
    private Page page = Page.HOME;
    private Page previousPage = Page.HOME;
    private final Map<Page, Integer> scrolls = new EnumMap<>(Page.class);
    /** Y coordinate below fixed page header content; scrolled rows are painted/clipped only under it. */
    private int scrolledContentTop = HEADER_BOTTOM;
    private int homeServerScroll = 0;
    private int maxPageScroll = 0;
    private int homeServerMax = 0;
    /** Subscription group ids whose profile rows are collapsed on HOME. Default: all expanded. */
    private final Set<String> collapsedSubscriptions = new HashSet<>();
    /** Bounds recorded by the last HOME paint so tests can verify the painted hit areas. */
    private final Rectangle homeUpdatePlaqueBounds = new Rectangle();
    private final Rectangle homeUpdateBannerBounds = new Rectangle();
    private final Rectangle headerStatusBounds = new Rectangle();
    private final Rectangle betaBadgeBounds = new Rectangle();
    private String lastSidebarStateTitle = "";
    private Rectangle homeServerCardBounds;
    private final Map<String, Rectangle> homeGroupHeaderBounds = new LinkedHashMap<>();
    private final Map<String, Rectangle> homeProfileRowBounds = new LinkedHashMap<>();
    private Rectangle homeAutoRowBounds = new Rectangle();
    /** Cached wrapped journal rows; avoids reflowing/redacting every log on every paint. */
    private final List<LogRenderBlock> logRenderBlocks = new ArrayList<>();
    private int logRenderWidth = -1, logRenderSize = -1, logRenderTotalHeight = 0;
    /** Cached wrapped release-history rows for the current content width. */
    private final List<HistoryRenderLine> historyRenderLines = new ArrayList<>();
    private int historyLayoutWidth = -1, historyContentHeight = 0;
    private static final class HistoryRenderLine {
        final int kind, y, xOffset; final String text, secondary; final boolean dot;
        HistoryRenderLine(int kind, int y, String text, String secondary, int xOffset, boolean dot) {
            this.kind = kind; this.y = y; this.text = text; this.secondary = secondary;
            this.xOffset = xOffset; this.dot = dot;
        }
    }
    private long logRenderFirstTs = 0L, logRenderLastTs = 0L;
    private String logRenderLastMessage = "";
    private int logRenderBuilds = 0;
    /** Bounds in order: Очистить, Скопировать, Отправить (tests verify the 10 px gap). */
    private final Rectangle[] logsHeaderButtonBounds = {new Rectangle(), new Rectangle(), new Rectangle()};
    private final List<Hotspot> hotspots = new ArrayList<>();
    private Point hoverPoint = new Point(-1, -1);
    private boolean windowDragActive = false;
    private int windowDragOffsetX, windowDragOffsetY;
    private boolean windowResizeActive = false;
    private int windowResizeEdges = 0;
    private Rectangle windowResizeBounds;
    private int windowResizeStartX, windowResizeStartY;
    private MemoryMonitor.Snapshot memory;
    private final Map<String, Integer> latency = new ConcurrentHashMap<>();
    /** IDs whose last ping check definitely did not return a result (render a red cross, not blank). */
    private final Set<String> latencyFailed = ConcurrentHashMap.newKeySet();
    private final java.util.concurrent.atomic.AtomicBoolean pingRunning = new java.util.concurrent.atomic.AtomicBoolean(false);
    private volatile long lastAutoPingAt = 0L;
    /** The node actually picked by the urltest group; empty until the Clash API reports it. */
    private volatile String autoSelectedProfileId = "";
    /** Number of holiday bulbs painted in the last frame (0 when the New Year theme is off). */
    private int lastGarlandBulbCount;
    private static final long PING_AUTO_INTERVAL_MS = 15_000L;
    private volatile String toast;
    private long toastUntil;
    private long toastShownAt;
    private boolean toastError;
    private final long startNanos = System.nanoTime();
    private BufferedImage icon;
    private BufferedImage backdropCache;
    private int backdropCacheW = -1, backdropCacheH = -1;
    private BufferedImage customBackdropCache;
    private String customBackdropPath = "";
    private long customBackdropMtime = 0L;
    private int customBackdropW = -1, customBackdropH = -1;
    private boolean glassPerPixel = false;
    /** Last successfully applied native blur state; avoids redundant window-style updates. */
    private Boolean lastBackdropBlur;
    private final ScheduledExecutorService memoryExecutor;
    private Timer timer;
    private volatile Engine.Phase lastEnginePhase = Engine.Phase.DISCONNECTED;
    private volatile long phaseStartNanos = System.nanoTime();
    private JFrameHost host; // optional callback bridge for dialog / exit / tray
    private Updater updater;
    private Updater.Phase lastUpdatePhase = Updater.Phase.IDLE;
    private boolean updateCardOnScreen = false;
    private final List<String> activeProcesses = new ArrayList<>();
    /** Clicked process row; keeps a subtle selection highlight while its rule buttons are edited. */
    private String selectedProcessName = "";
    private volatile boolean processesScanning = false;
    private volatile long processesRefreshedAt = 0L;
    private final List<flake> flakes = new ArrayList<>();

    public interface JFrameHost {
        void openImport();
        void exit();
        /** Closing the window hides it to the tray; only the explicit Quit action exits. */
        default void hideToTray() { exit(); }
    }

    private static final class Hotspot { final Rectangle bounds; final Runnable action; Hotspot(Rectangle b, Runnable a) { bounds = b; action = a; } }
    private static final class flake { float x, phase, speed, radius, sway, alpha; int star; }

    public RootView(Store store, Engine engine, boolean live) {
        this.store = store;
        this.engine = engine;
        this.live = live;
        setBackground(Theme.BG);
        setOpaque(true);
        setDoubleBuffered(true);
        setFocusable(true);
        try { icon = ImageIO.read(CoreService.resource("app-icon-512.png").toFile()); } catch (Exception ignored) {}
        Random rnd = new Random(20261222L);
        for (int i = 0; i < 18; i++) {
            flake f = new flake();
            f.x = rnd.nextFloat(); f.phase = rnd.nextFloat(); f.speed = 2.8f + rnd.nextFloat() * 2.0f;
            f.radius = 0.65f + rnd.nextFloat() * 1.05f; f.sway = 8f + rnd.nextFloat() * 12f;
            f.alpha = 0.13f + rnd.nextFloat() * 0.16f; f.star = i % 4 == 0 ? 1 : 0; flakes.add(f);
        }
        MouseAdapter mouse = new MouseAdapter() {
            @Override public void mouseMoved(MouseEvent e) { hoverPoint = e.getPoint(); updateCursor(); repaint(); }
            @Override public void mouseExited(MouseEvent e) {
                if (windowDragActive || windowResizeActive) return;
                hoverPoint = new Point(-1, -1); setCursor(Cursor.getDefaultCursor()); repaint();
            }
            @Override public void mousePressed(MouseEvent e) {
                if (e.isPopupTrigger()) { showContextMenu(e); return; }
                if (e.getButton() != MouseEvent.BUTTON1) return;
                if (beginWindowResize(e)) return;
                if (!handleHotspotClick(e.getX(), e.getY())) beginWindowDrag(e);
            }
            @Override public void mouseDragged(MouseEvent e) {
                if (windowResizeActive) { resizeWindowTo(e); return; }
                if (windowDragActive) {
                    JFrame f = windowFrame();
                    if (f != null) f.setLocation(e.getXOnScreen() - windowDragOffsetX, e.getYOnScreen() - windowDragOffsetY);
                }
            }
            @Override public void mouseReleased(MouseEvent e) {
                if (e.isPopupTrigger()) { showContextMenu(e); return; }
                if (!windowDragActive && !windowResizeActive) return;
                windowDragActive = false; windowResizeActive = false; windowResizeEdges = 0;
                hoverPoint = e.getPoint(); updateCursor(); repaint();
            }
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getButton() == MouseEvent.BUTTON1 && e.getClickCount() == 2
                    && isTitleDragRegion(e.getX(), e.getY()) && findHotspot(e.getPoint()) == null) toggleWindowMaximize();
            }
            @Override public void mouseWheelMoved(MouseWheelEvent e) { onWheel(e.getX(), e.getY(), e.getWheelRotation()); }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        addMouseWheelListener(mouse);
        if (!GraphicsEnvironment.isHeadless()) {
            // Dropping an image anywhere on the app replaces the custom backdrop immediately.
            BackdropImageSupport.installDropTarget(this, selection -> {
                if (selection != null) SwingUtilities.invokeLater(() -> applyBackdropSelection(selection));
            });
            int shortcutMask = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
            getInputMap(javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW).put(
                    javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_V, shortcutMask), "pasteBackdropImage");
            getActionMap().put("pasteBackdropImage", new javax.swing.AbstractAction() {
                @Override public void actionPerformed(java.awt.event.ActionEvent e) {
                    if (page != Page.EXPERIMENTS) return;
                    BackdropImageSupport.Selection selection = BackdropImageSupport.fromClipboard();
                    if (selection == null) {
                        toast("В буфере нет изображения. Скопируйте картинку или файл изображения.", true);
                        return;
                    }
                    applyBackdropSelection(selection);
                }
            });
        }
        lastEnginePhase = engine.phase();
        engine.addListener(() -> {
            Engine.Phase nowPhase = engine.phase();
            Engine.Phase previousPhase = lastEnginePhase;
            if (nowPhase != previousPhase) { lastEnginePhase = nowPhase; phaseStartNanos = System.nanoTime(); lastAutoPingAt = 0L; if (nowPhase != Engine.Phase.CONNECTED) autoSelectedProfileId = ""; }
            if (nowPhase == Engine.Phase.ERROR && previousPhase != Engine.Phase.ERROR) {
                String message = engine.error();
                if (message != null && !message.isBlank()) SwingUtilities.invokeLater(() -> toast(message, true));
            }
            if (live) SwingUtilities.invokeLater(() -> { if (isShowing()) repaint(); });
        });
        memoryExecutor = Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "artisha-memory"); t.setDaemon(true); return t; });
        if (live) {
            memoryExecutor.scheduleAtFixedRate(() -> {
                try {
                    // Sampling is only needed when the optional memory card is enabled and the
                    // window is actually on screen; no point burning CPU behind a minimized window.
                    if (!isShowing() || store == null || store.data == null || !store.data.settings.showMemoryUsage) return;
                    memory = MemoryMonitor.sample();
                    SwingUtilities.invokeLater(this::repaint);
                } catch (Throwable ignored) {}
            }, 0, 2, TimeUnit.SECONDS);
            // Automatic latency probe: direct TCP when disconnected and real per-outbound HTTP
            // delay via the local Clash API when connected. The last big issue was that raw TCP
            // handshakes (1 ms because the server host is nearby) were shown even while connected:
            // once VPN routes traffic, only Clash delay reflects the actual path. Repeat every 15s.
            memoryExecutor.scheduleWithFixedDelay(() -> {
                try {
                    if (!live || !isShowing() || store == null || store.data == null) return;
                    Engine.Phase pingPhase = engine.phase();
                    if (pingPhase == Engine.Phase.CONNECTING || pingPhase == Engine.Phase.DISCONNECTING) return;
                    boolean autoConnected = store.data.settings.autoSelectServer && pingPhase == Engine.Phase.CONNECTED;
                    if (!store.data.settings.pingWithoutVpn && !autoConnected) return;
                    long now = System.currentTimeMillis();
                    if (now - lastAutoPingAt < PING_AUTO_INTERVAL_MS) return;
                    boolean started = pingPhase == Engine.Phase.CONNECTED ? startClashPing(true) : startPing(true);
                    if (started) lastAutoPingAt = now;
                } catch (Throwable ignored) {}
            }, 600, 1000, TimeUnit.MILLISECONDS);
            // One 60 fps animation clock. It paints only when something visible actually moves:
            // the hero ring/pulse on HOME, snowfall/garland (when enabled), or a toast fade. A static
            // page, a hidden window and a minimized window perform zero animation paints.
            timer = new Timer(FRAME_DELAY_MS, e -> tickAnimation());
            timer.start();
        }
    }

    /** Whether the current screen state has a running animation that needs the next 60 fps frame. */
    boolean needsAnimationFrame(long now) {
        if (toast != null && now <= toastUntil && now >= toastShownAt
                && (now - toastShownAt < TOAST_FADE_IN_MS || toastUntil - now < TOAST_FADE_OUT_MS)) return true;
        // The journal can contain thousands of wrapped lines. Snow and garland stay as static overlays there;
        // scrolling still repaints it, but the 60 fps animation clock must not reflow the whole list.
        if (page == Page.LOGS) return false;
        if (snowActive()) return true;
        if (page == Page.HOME) {
            Engine.Phase ph = engine.phase();
            return ph == Engine.Phase.CONNECTED || ph == Engine.Phase.CONNECTING || ph == Engine.Phase.DISCONNECTING;
        }
        return false;
    }

    private void tickAnimation() {
        if (!live || !isShowing()) return;
        long now = System.currentTimeMillis();
        boolean expiredToast = toast != null && now > toastUntil;
        if (!expiredToast && !needsAnimationFrame(now)) return;
        JFrame frame = windowFrame();
        if (frame != null && (frame.getExtendedState() & Frame.ICONIFIED) != 0) return;
        if (expiredToast) toast = null;
        repaint();
    }

    private void onWheel(int x, int y, int rotation) {
        if (rotation == 0) return;
        int delta = rotation * 48;
        boolean overHomeServers = page == Page.HOME && (homeServerCardBounds != null
                ? homeServerCardBounds.contains(x, y) : (x > MAIN_X && y > 510));
        if (overHomeServers) {
            // HOME list scrolling is tracked in pixels because subscription headers are shorter
            // than server rows, and collapsing groups changes the total content height.
            homeServerScroll = clamp(homeServerScroll + (rotation > 0 ? 54 : -54), 0, homeServerMax);
        } else {
            int current = scrolls.getOrDefault(page, 0);
            scrolls.put(page, clamp(current + delta, 0, maxPageScroll));
        }
        repaint();
    }

    int scrollForTest(Page p) { return scrolls.getOrDefault(p, 0); }
    int maxScrollForTest() { return maxPageScroll; }
    int homeServerMaxForTest() { return homeServerMax; }
    int homeServerScrollForTest() { return homeServerScroll; }
    void wheelForTest(int x, int y, int rotation) { onWheel(x, y, rotation); }
    boolean clickForTest(int x, int y) { return handleHotspotClick(x, y); }
    boolean isSubscriptionCollapsedForTest(String id) { return collapsedSubscriptions.contains(id); }
    Rectangle homeUpdatePlaqueBoundsForTest() { return homeUpdatePlaqueBounds.width > 0 ? new Rectangle(homeUpdatePlaqueBounds) : null; }
    Rectangle homeUpdateBannerBoundsForTest() { return homeUpdateBannerBounds.width > 0 ? new Rectangle(homeUpdateBannerBounds) : null; }
    Rectangle headerStatusBoundsForTest() { return headerStatusBounds.width > 0 ? new Rectangle(headerStatusBounds) : null; }
    Rectangle betaBadgeBoundsForTest() { return betaBadgeBounds.width > 0 ? new Rectangle(betaBadgeBounds) : null; }
    String headerStatusLabelForTest() { return headerStatusLabel(); }
    String sidebarStatusTitleForTest() { return lastSidebarStateTitle; }
    Rectangle homeGroupHeaderBoundsForTest(String id) { Rectangle r = homeGroupHeaderBounds.get(id); return r == null ? null : new Rectangle(r); }
    Rectangle homeProfileRowBoundsForTest(String id) { Rectangle r = homeProfileRowBounds.get(id); return r == null ? null : new Rectangle(r); }
    Rectangle homeAutoRowBoundsForTest() { return homeAutoRowBounds.width > 0 ? new Rectangle(homeAutoRowBounds) : null; }
    Rectangle logHeaderButtonBoundsForTest(int index) {
        if (index < 0 || index >= logsHeaderButtonBounds.length) return null;
        Rectangle r = logsHeaderButtonBounds[index];
        return r.width > 0 ? new Rectangle(r) : null;
    }
    int logRenderBuildsForTest() { return logRenderBuilds; }
    boolean hasHotspotForTest(Rectangle r) {
        for (Hotspot h : hotspots) if (h.bounds.equals(r)) return true;
        return false;
    }

    public void setHost(JFrameHost host) { this.host = host; }
    /** Re-reads themeMode from settings and invalidates cached scenery. */
    void reapplyTheme() {
        Theme.apply(store.data.settings.themeMode);
        if (store.data.settings.paletteEnabled) Theme.applyCustomPalette(store.data.settings.accentColor, store.data.settings.backgroundColor);
        Theme.setGlass(store.data.settings.experimentalGlass);
        Theme.installDarkUiDefaults();
        backdropCache = null; backdropCacheW = -1; backdropCacheH = -1;
        customBackdropCache = null; customBackdropPath = ""; customBackdropW = -1; customBackdropH = -1;
        applyWindowAppearance();
        updateCursor();
        repaint();
    }

    private boolean isGlass() { return store != null && store.data != null && store.data.settings.experimentalGlass; }

    /**
     * Per-pixel ARGB windows are only safe for the main Swing window on Windows/macOS. On Linux
     * Swing's X11/XWayland painting path can present a completely empty frame for an ARGB window
     * while it is repainting, so the window "blinks" to the desktop. Normal mode does not need a
     * transparent window at all, and glass mode uses a whole-window opacity fallback there.
     * Linux users who explicitly want the old KWin blur-behind behaviour can opt in with
     * ARTISHA_ALLOW_PERPIXEL_GLASS=1.
     */
    static boolean perPixelGlassAllowed(boolean osSupports) {
        if (!osSupports) return false;
        if (!Platform.isLinux()) return true;
        String optIn = System.getenv("ARTISHA_ALLOW_PERPIXEL_GLASS");
        return "1".equals(optIn) || "true".equalsIgnoreCase(optIn);
    }

    /**
     * Uniform opacity used when per-pixel ARGB is not available. A custom background picture is
     * painted opaquely inside the window, so it must not fade the whole window.
     */
    static float glassWindowOpacity(boolean glass, boolean hasImage) {
        return glass && !hasImage ? 0.94f : 1.0f;
    }

    /** Applies per-pixel transparency when it is safe; falls back to a mild uniform opacity. */
    void applyWindowAppearance() {
        boolean glass = isGlass();
        boolean hasImage = hasUsableBackgroundImage();
        JFrame frame = windowFrame();
        boolean supported = false;
        try {
            supported = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice()
                    .isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT);
        } catch (Throwable ignored) {}
        // Keep the frame permanently per-pixel-translucent where that is safe. On Windows this
        // keeps runtime glass toggling working; on Linux the ARGB Swing window can show an empty
        // frame under X11/XWayland, so it is replaced by an opaque window with uniform opacity.
        glassPerPixel = perPixelGlassAllowed(supported);
        setOpaque(!glassPerPixel);
        if (frame != null) {
            try {
                if (glassPerPixel) {
                    Color current = frame.getBackground();
                    if (current == null || current.getAlpha() != 0) frame.setBackground(new Color(0, 0, 0, 0));
                    if (!Theme.BG.equals(getBackground())) setBackground(Theme.BG);
                    try { if (Math.abs(frame.getOpacity() - 1.0f) > 0.001f) frame.setOpacity(1.0f); } catch (Throwable ignored) {}
                } else {
                    Color base = Theme.BG;
                    Color current = frame.getBackground();
                    Color solidBase = new Color(base.getRed(), base.getGreen(), base.getBlue());
                    if (current == null || !current.equals(solidBase)) frame.setBackground(solidBase);
                    // Clear the Swing buffer with an opaque colour too: blending a translucent
                    // clear colour over an opaque window accumulates between repaints.
                    if (!solidBase.equals(getBackground())) setBackground(solidBase);
                    try { frame.setOpacity(glassWindowOpacity(glass, hasImage)); } catch (Throwable ignored) {}
                }
            } catch (Throwable ignored) {}
        }
        if (frame != null) {
            if (frame.isShowing()) applyBackdropBlur(frame);
            // At startup there is no native handle yet; apply the blur after the frame is shown.
            else SwingUtilities.invokeLater(() -> applyBackdropBlur(windowFrame()));
        }
        backdropCache = null; backdropCacheW = -1; backdropCacheH = -1;
        customBackdropCache = null; customBackdropPath = ""; customBackdropW = -1; customBackdropH = -1;
        repaint();
    }

    /** Native desktop blur is used only when glass has no custom image behind it. */
    private void applyBackdropBlur(JFrame frame) {
        if (frame == null) return;
        boolean want = glassPerPixel && isGlass() && !hasUsableBackgroundImage();
        if (lastBackdropBlur != null && lastBackdropBlur.booleanValue() == want) return;
        try {
            if (CoreService.setBackdropBlur(frame.getTitle(), want)) lastBackdropBlur = want;
        } catch (Throwable ignored) {}
    }

    public void setUpdater(Updater updater) {
        this.updater = updater;
        if (updater != null) updater.addListener(() -> SwingUtilities.invokeLater(() -> {
            Updater.Phase p = updater.phase();
            if (p == Updater.Phase.AVAILABLE && lastUpdatePhase != Updater.Phase.AVAILABLE) {
                Updater.Manifest m = updater.manifest();
                toast("Доступно обновление, версия клиента " + (m == null ? "" : m.versionName) + " · нажмите на плашку на главной", false);
                if (Experimental.isAvaloniaEnabled()) updater.downloadAsync();
            }
            if (p == Updater.Phase.READY_TO_INSTALL && lastUpdatePhase != Updater.Phase.READY_TO_INSTALL) {
                Updater.Manifest m = updater.manifest();
                toast("Обновление " + (m == null ? "" : m.versionName) + " скачано и проверено. Установите его из карточки обновления.", false);
            }
            lastUpdatePhase = p;
            repaint();
        }));
    }
    public void setPage(Page p) {
        if (p == Page.LOGS || p == Page.LEGAL || p == Page.ABOUT || p == Page.HISTORY) {
            if (this.page != Page.LOGS && this.page != Page.LEGAL && this.page != Page.ABOUT && this.page != Page.HISTORY) previousPage = this.page;
        } else previousPage = p;
        this.page = p; scrolls.put(p, 0);
        if (live && p == Page.PROCESSES && !processesScanning && (activeProcesses.isEmpty() || System.currentTimeMillis() - processesRefreshedAt > 15000)) refreshProcesses();
        repaint();
    }
    public Page page() { return page; }
    public void setMemorySnapshot(MemoryMonitor.Snapshot s) { this.memory = s; }
    public void setLatencyForDemo(String id, int ms) { latency.put(id, ms); latencyFailed.remove(id); }
    public void setLatencyUnavailableForDemo(String id) { latency.remove(id); latencyFailed.add(id); }
    boolean isLatencyUndefinedForTest(String id) { return latencyFailed.contains(id); }
    Integer latencyForTest(String id) { return latency.get(id); }
    public void setProcessesForDemo(List<String> names) { synchronized (activeProcesses) { activeProcesses.clear(); activeProcesses.addAll(names); } processesRefreshedAt = System.currentTimeMillis(); }
    public void toast(String text, boolean error) {
        long now = System.currentTimeMillis();
        this.toast = text; this.toastError = error;
        this.toastShownAt = now; this.toastUntil = now + TOAST_LIFETIME_MS;
        repaint();
    }
    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    // ------------------------------------------------------------------ input helpers
    private void addHotspot(int x, int y, int w, int h, Runnable action) { hotspots.add(new Hotspot(new Rectangle(x, y, w, h), action)); }
    private void addScrolledHotspot(int x, int y, int w, int h, Runnable action) {
        Rectangle r = new Rectangle(x, y, w, h);
        int top = Math.max(HEADER_BOTTOM, scrolledContentTop);
        if (r.y < top) { r.height -= top - r.y; r.y = top; }
        if (r.x < SIDEBAR_W || r.height <= 0 || r.y > getHeight() - 8) return;
        hotspots.add(new Hotspot(r, action));
    }
    /** Restricts scrolling page content below its fixed title/meta block. */
    private void clipScrolledContent(Graphics2D g, int top) {
        scrolledContentTop = Math.max(HEADER_BOTTOM, top);
        g.clipRect(SIDEBAR_W, top, Math.max(0, getWidth() - SIDEBAR_W), Math.max(0, getHeight() - top));
    }
    private Hotspot findHotspot(Point p) {
        for (int i = hotspots.size() - 1; i >= 0; i--) if (hotspots.get(i).bounds.contains(p)) return hotspots.get(i);
        return null;
    }
    /** Shared by real mouse presses and tests so painted hotspots and hit-testing always agree. */
    private boolean handleHotspotClick(int x, int y) {
        for (int i = hotspots.size() - 1; i >= 0; i--) {
            Hotspot h = hotspots.get(i);
            if (h.bounds.contains(x, y)) {
                try { h.action.run(); } catch (Exception ex) { toast("Ошибка: " + ex.getMessage(), true); }
                repaint();
                return true;
            }
        }
        return false;
    }
    private boolean isHover(int x, int y, int w, int h) { return hoverPoint.x >= x && hoverPoint.x < x + w && hoverPoint.y >= y && hoverPoint.y < y + h; }
    private JFrame windowFrame() {
        Window win = SwingUtilities.getWindowAncestor(this);
        return win instanceof JFrame ? (JFrame) win : null;
    }
    private boolean isWindowMaximized(JFrame f) {
        return f != null && (f.getExtendedState() & Frame.MAXIMIZED_BOTH) == Frame.MAXIMIZED_BOTH;
    }
    private boolean isTitleDragRegion(int x, int y) {
        if (x < SIDEBAR_W && y < 94) return true;
        return x >= MAIN_X && y >= 0 && y < 88;
    }
    private int resizeEdgesAt(int x, int y) {
        JFrame f = windowFrame();
        if (f == null || isWindowMaximized(f)) return 0;
        if (x < 0 || y < 0 || x >= getWidth() || y >= getHeight()) return 0;
        int edge = 6, d = 0;
        if (x <= edge) d |= 8; else if (x >= getWidth() - edge) d |= 2;
        if (y <= edge) d |= 1; else if (y >= getHeight() - edge) d |= 4;
        return d;
    }
    private void updateCursor() {
        int d = resizeEdgesAt(hoverPoint.x, hoverPoint.y);
        if (d != 0) {
            int kind;
            if (d == (1 | 8) || d == (1 | 4 | 8)) kind = Cursor.NW_RESIZE_CURSOR;
            else if (d == (1 | 2) || d == (1 | 2 | 4)) kind = Cursor.NE_RESIZE_CURSOR;
            else if (d == (4 | 8) || d == (1 | 4 | 8)) kind = Cursor.SW_RESIZE_CURSOR;
            else if (d == (2 | 4) || d == (1 | 2 | 4)) kind = Cursor.SE_RESIZE_CURSOR;
            else if ((d & 1) != 0) kind = Cursor.N_RESIZE_CURSOR;
            else if ((d & 4) != 0) kind = Cursor.S_RESIZE_CURSOR;
            else if ((d & 8) != 0) kind = Cursor.W_RESIZE_CURSOR;
            else kind = Cursor.E_RESIZE_CURSOR;
            setCursor(Cursor.getPredefinedCursor(kind));
            return;
        }
        setCursor(findHotspot(hoverPoint) != null ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
    }
    private boolean beginWindowResize(MouseEvent e) {
        int d = resizeEdgesAt(e.getX(), e.getY());
        JFrame f = windowFrame();
        if (d == 0 || f == null) return false;
        windowResizeActive = true; windowResizeEdges = d;
        windowResizeBounds = f.getBounds();
        windowResizeStartX = e.getXOnScreen(); windowResizeStartY = e.getYOnScreen();
        windowDragActive = false;
        return true;
    }
    private void resizeWindowTo(MouseEvent e) {
        JFrame f = windowFrame();
        if (f == null || windowResizeBounds == null) return;
        int dx = e.getXOnScreen() - windowResizeStartX, dy = e.getYOnScreen() - windowResizeStartY;
        Rectangle b = new Rectangle(windowResizeBounds);
        int minW = f.getMinimumSize().width, minH = f.getMinimumSize().height;
        if ((windowResizeEdges & 8) != 0) {
            int newW = Math.max(minW, b.width - dx);
            b.x = windowResizeBounds.x + windowResizeBounds.width - newW; b.width = newW;
        } else if ((windowResizeEdges & 2) != 0) {
            b.width = Math.max(minW, windowResizeBounds.width + dx);
        }
        if ((windowResizeEdges & 1) != 0) {
            int newH = Math.max(minH, windowResizeBounds.height - dy);
            b.y = windowResizeBounds.y + windowResizeBounds.height - newH; b.height = newH;
        } else if ((windowResizeEdges & 4) != 0) {
            b.height = Math.max(minH, windowResizeBounds.height + dy);
        }
        f.setBounds(b);
    }
    private boolean beginWindowDrag(MouseEvent e) {
        JFrame f = windowFrame();
        if (f == null || isWindowMaximized(f) || !isTitleDragRegion(e.getX(), e.getY())) return false;
        windowResizeActive = false;
        windowDragActive = true;
        windowDragOffsetX = e.getXOnScreen() - f.getX();
        windowDragOffsetY = e.getYOnScreen() - f.getY();
        return true;
    }
    private void toggleWindowMaximize() {
        JFrame f = windowFrame();
        if (f == null) return;
        int state = f.getExtendedState();
        if (isWindowMaximized(f)) f.setExtendedState(state & ~Frame.MAXIMIZED_BOTH);
        else f.setExtendedState(state | Frame.MAXIMIZED_BOTH);
        SwingUtilities.invokeLater(() -> { hoverPoint = new Point(-1, -1); updateCursor(); repaint(); });
    }
    private void minimizeWindow() {
        JFrame f = windowFrame();
        if (f != null) f.setExtendedState(f.getExtendedState() | Frame.ICONIFIED);
    }
    private void closeWindowFromChrome() {
        if (host != null) host.hideToTray();
        else { JFrame f = windowFrame(); if (f != null) f.dispose(); }
    }

    // ------------------------------------------------------------------ painting
    @Override protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        if (getWidth() <= 0 || getHeight() <= 0) return;
        hotspots.clear();
        scrolledContentTop = HEADER_BOTTOM;
        maxPageScroll = 0; homeServerMax = 0;
        lastGarlandBulbCount = 0;
        headerStatusBounds.setBounds(0, 0, 0, 0); betaBadgeBounds.setBounds(0, 0, 0, 0);
        Graphics2D g = (Graphics2D) graphics.create();
        Ui.antialias(g);
        paintBackdrop(g);
        Graphics2D content = (Graphics2D) g.create();
        content.clipRect(SIDEBAR_W, 0, getWidth() - SIDEBAR_W, getHeight());
        updateCardOnScreen = false;
        homeUpdatePlaqueBounds.setBounds(0, 0, 0, 0);
        homeUpdateBannerBounds.setBounds(0, 0, 0, 0);
        homeGroupHeaderBounds.clear(); homeProfileRowBounds.clear(); homeAutoRowBounds.setBounds(0, 0, 0, 0);
        try {
            switch (page) {
                case HOME: paintHome(content); break;
                case LOCATIONS: paintLocations(content); break;
                case PROTECTION: paintProtection(content); break;
                case PROCESSES: paintProcesses(content); break;
                case EXPERIMENTS: paintExperiments(content); break;
                case MORE: paintMore(content); break;
                case LOGS: paintLogs(content); break;
                case LEGAL: paintLegal(content); break;
                case ABOUT: paintAbout(content); break;
                case HISTORY: paintHistory(content); break;
            }
        } finally { content.dispose(); }
        paintSidebar(g);
        paintSnow(g);
        paintGarland(g);
        paintUpdateStatusBar(g);
        paintToast(g);
        paintWindowControls(g);
        g.setColor(Theme.alpha(Theme.OUTLINE, 0.55f));
        g.drawRect(0, 0, getWidth() - 1, getHeight() - 1);
        g.dispose();
    }

    private BufferedImage customBackdrop(int w, int h) {
        if (store == null || store.data == null) return null;
        String path = store.data.settings.backgroundImagePath;
        if (path == null || path.isBlank()) return null;
        File file = new File(path);
        if (!file.isFile()) return null;
        long mtime = file.lastModified();
        if (customBackdropCache != null && path.equals(customBackdropPath) && mtime == customBackdropMtime
                && customBackdropW == w && customBackdropH == h) return customBackdropCache;
        try {
            BufferedImage src = ImageIO.read(file);
            if (src == null) return null;
            double scale = Math.max(w / (double) src.getWidth(), h / (double) src.getHeight());
            int dw = Math.max(w, (int) Math.ceil(src.getWidth() * scale));
            int dh = Math.max(h, (int) Math.ceil(src.getHeight() * scale));
            BufferedImage scaled = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            Graphics2D sg = scaled.createGraphics();
            sg.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            sg.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            sg.drawImage(src, (w - dw) / 2, (h - dh) / 2, dw, dh, null);
            sg.dispose();
            if (isGlass() && Theme.isGlass()) {
                // Frosted glass over the user's wallpaper: blur the backdrop once per resize, not per frame.
                scaled = frostedBackdrop(scaled, w, h);
            }
            customBackdropCache = scaled; customBackdropPath = path; customBackdropMtime = mtime;
            customBackdropW = w; customBackdropH = h;
            return scaled;
        } catch (Throwable ignored) { return null; }
    }

    /**
     * Strong, smooth frosted backdrop. The image is reduced to a fifth, box-blurred three times
     * at that size and scaled back up; one cached pass per resize replaces the earlier weak 9x9
     * full-resolution convolution. This keeps the glass visibly blurred even on detailed photos.
     */
    private static BufferedImage frostedBackdrop(BufferedImage source, int w, int h) {
        try {
            int sw = Math.max(1, w / 5), sh = Math.max(1, h / 5);
            BufferedImage small = new BufferedImage(sw, sh, BufferedImage.TYPE_INT_ARGB);
            Graphics2D sg = small.createGraphics();
            try {
                sg.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                sg.drawImage(source, 0, 0, sw, sh, null);
            } finally { sg.dispose(); }
            int ks = 9;
            float[] kernel = new float[ks * ks];
            java.util.Arrays.fill(kernel, 1f / (ks * ks));
            ConvolveOp blur = new ConvolveOp(new Kernel(ks, ks, kernel), ConvolveOp.EDGE_NO_OP, null);
            for (int pass = 0; pass < 3; pass++) small = blur.filter(small, null);
            BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            Graphics2D og = out.createGraphics();
            try {
                og.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                og.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                og.drawImage(small, 0, 0, w, h, null);
            } finally { og.dispose(); }
            return out;
        } catch (Throwable ignored) { return source; }
    }

    private void paintBackdrop(Graphics2D g) {
        int w = getWidth(), h = getHeight();
        BufferedImage photo = customBackdrop(w, h);
        if (photo != null) {
            g.drawImage(photo, 0, 0, null);
            boolean glass = isGlass() && Theme.isGlass();
            float topA = glass ? (Theme.isLight() ? 0.34f : 0.44f) : (Theme.isLight() ? 0.58f : 0.72f);
            float botA = Math.min(0.88f, topA + 0.08f);
            Color top = new Color(Theme.BG.getRed(), Theme.BG.getGreen(), Theme.BG.getBlue(), Math.round(255 * topA));
            Color bot = new Color(Theme.BG_DEEP.getRed(), Theme.BG_DEEP.getGreen(), Theme.BG_DEEP.getBlue(), Math.round(255 * botA));
            g.setPaint(new GradientPaint(0, 0, top, w, h, bot));
            g.fillRect(0, 0, w, h);
            return;
        }
        if (isGlass() && Theme.isGlass() && glassPerPixel) {
            // No image: paint a translucent tint as the root panel is no longer opaque.
            g.setPaint(new GradientPaint(0, 0, Theme.BACKDROP_TOP, w, h, Theme.BACKDROP_BOTTOM));
            g.fillRect(0, 0, w, h);
            return;
        }
        if (backdropCache == null || backdropCacheW != w || backdropCacheH != h) {
            BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            Graphics2D bg = img.createGraphics();
            Ui.antialias(bg);
            bg.setPaint(new GradientPaint(0, 0, Theme.BACKDROP_TOP, w, h, Theme.BACKDROP_BOTTOM));
            bg.fillRect(0, 0, w, h);
            bg.setColor(Theme.GRID_LINE);
            for (int x = 0; x < w; x += 52) bg.drawLine(x, 0, x, h);
            for (int y = 0; y < h; y += 52) bg.drawLine(0, y, w, y);
            try {
                bg.setPaint(new RadialGradientPaint(new Point(160, 20), 620f, new float[]{0f, 1f}, new Color[]{Theme.GLOW_ONE, Theme.alpha(Theme.ACCENT, 0f)}));
                bg.fillRect(0, 0, w, h);
                bg.setPaint(new RadialGradientPaint(new Point(w - 80, 160), 520f, new float[]{0f, 1f}, new Color[]{Theme.GLOW_TWO, Theme.alpha(Theme.ACCENT_SECONDARY, 0f)}));
                bg.fillRect(SIDEBAR_W, 0, w - SIDEBAR_W, h);
            } catch (Exception ignored) {}
            bg.dispose();
            backdropCache = img; backdropCacheW = w; backdropCacheH = h;
        }
        g.drawImage(backdropCache, 0, 0, null);
    }

    private void paintSidebar(Graphics2D g) {
        int h = getHeight();
        g.setPaint(new GradientPaint(0, 0, Theme.SIDEBAR_TOP, 0, h, Theme.SIDEBAR_BOTTOM));
        g.fillRect(0, 0, SIDEBAR_W, h);
        g.setColor(Theme.OUTLINE_SOFT); g.drawLine(SIDEBAR_W - 1, 0, SIDEBAR_W - 1, h);
        // Center the mark on the Artisha Connect wordmark; it used to sit visibly below the title.
        if (icon != null) Ui.drawImage(g, icon, 22, 13, 46, 46);
        Ui.text(g, "Artisha", 78, 24, Theme.extrabold(18), Theme.TEXT_PRIMARY);
        float aw = Ui.width(g, "Artisha", Theme.extrabold(18));
        Ui.text(g, " Connect", 78 + aw, 24, Theme.extrabold(18), Theme.ACCENT_SECONDARY);
        float titleW = aw + Ui.width(g, " Connect", Theme.extrabold(18));
        float topBetaW = Ui.width(g, "Beta", Theme.bold(10)) + 22;
        // Right-align the pill under the cyan «Connect» word, flush with the title's right edge.
        float topBetaX = 78 + titleW - topBetaW;
        Ui.pill(g, "Beta", topBetaX, 62, Theme.bold(10), Theme.WARNING, Theme.alpha(Theme.WARNING, 0.15f));
        betaBadgeBounds.setBounds(Math.round(topBetaX), 48, Math.round(topBetaW), 28);
        Ui.text(g, "DESKTOP  ·  " + Platform.name().toUpperCase(Locale.ROOT), 78, 75, Theme.semibold(8.5f), Theme.TEXT_TERTIARY);
        g.setColor(Theme.OUTLINE_SOFT); g.drawLine(22, 94, SIDEBAR_W - 22, 94);
        Ui.text(g, "НАВИГАЦИЯ", 26, 111, Theme.semibold(9), Theme.TEXT_TERTIARY);

        String[] labels = {"Главная", "Локации", "Защита", "Процессы", "Эксперим. настройки", "Ещё"};
        String[] icons = {"home", "globe", "shield", "apps", "bolt", "more"};
        Page[] pages = {Page.HOME, Page.LOCATIONS, Page.PROTECTION, Page.PROCESSES, Page.EXPERIMENTS, Page.MORE};
        int y = 134;
        for (int i = 0; i < labels.length; i++) {
            boolean active = page == pages[i] || (pages[i] == Page.MORE && (page == Page.LOGS || page == Page.LEGAL || page == Page.ABOUT || page == Page.HISTORY));
            boolean hover = isHover(16, y, 204, 46);
            if (active) Ui.fillRound(g, 16, y, 204, 46, 15, Theme.ACCENT_SOFT);
            else if (hover) Ui.fillRound(g, 16, y, 204, 46, 15, Theme.alpha(Theme.SURFACE_HIGH, 0.55f));
            Ui.icon(g, icons[i], 34, y + 12, 22, active ? Theme.ACCENT_SECONDARY : Theme.TEXT_SECONDARY, 1.7f);
            Ui.text(g, labels[i], 68, y + (i == 4 ? 13 : 11), active ? (i == 4 ? Theme.bold(12.2f) : Theme.bold(13.5f)) : (i == 4 ? Theme.semibold(12.2f) : Theme.semibold(13.5f)), active ? Theme.TEXT_PRIMARY : Theme.TEXT_SECONDARY);
            final Page target = pages[i];
            addHotspot(16, y, 204, 46, () -> setPage(target));
            y += 48;
        }
        g.setColor(Theme.OUTLINE_SOFT); g.drawLine(22, 422, SIDEBAR_W - 22, 422);
        Ui.text(g, "СОСТОЯНИЕ", 26, 439, Theme.semibold(9), Theme.TEXT_TERTIARY);

        Engine.Phase ph = engine.phase();
        String stTitle, stSub; Color stColor;
        Models.Profile selected = engine.connectedProfileId().isEmpty() ? store.data.selectedProfile() : store.data.findProfile(engine.connectedProfileId());
        String protocolName = selected == null || selected.protocolLabel().isEmpty() ? "" : " · " + selected.protocolLabel();
        if (ph == Engine.Phase.CONNECTED) { stTitle = "Подключено" + protocolName; stSub = selected == null ? "Системный прокси" : CountryFlags.displayName(selected.name); stColor = Theme.CONNECTED; }
        else if (ph == Engine.Phase.CONNECTING) { stTitle = "Подключение…" + protocolName; stSub = selected == null ? "" : CountryFlags.displayName(selected.name); stColor = Theme.WARNING; }
        else if (ph == Engine.Phase.ERROR) { stTitle = "Ошибка"; stSub = engine.error() == null ? "Проверьте журнал" : engine.error(); stColor = Theme.DANGER; }
        else { stTitle = "Отключено" + protocolName; stSub = selected == null ? "Профиль не выбран" : CountryFlags.displayName(selected.name); stColor = Theme.TEXT_TERTIARY; }
        Ui.fillRound(g, 16, 460, 204, 88, 18, Theme.SURFACE);
        Ui.strokeRound(g, 16, 460, 204, 88, 18, Theme.OUTLINE_SOFT, 1f);
        g.setColor(stColor); g.fill(new Ellipse2D.Float(30, 478, 8, 8));
        lastSidebarStateTitle = stTitle;
        Ui.text(g, Ui.elide(g, stTitle, Theme.bold(13), 174), 46, 469, Theme.bold(13), Theme.TEXT_PRIMARY);
        Ui.text(g, Ui.elide(g, stSub, Theme.regular(10.5f), 170), 30, 496, Theme.regular(10.5f), Theme.TEXT_SECONDARY);
        String tunBadge = Platform.isWindows() ? "TUN (WINTUN)" : "TUN (VPN)";
        Ui.text(g, ph == Engine.Phase.CONNECTED ? (engine.activeMode().equals("TUN") ? tunBadge : "SYSTEM PROXY · 127.0.0.1:2080") : "РЕЖИМ: " + ("TUN".equals(store.data.settings.connectionMode) ? tunBadge : "СИСТЕМНЫЙ ПРОКСИ"), 30, 520, Theme.semibold(8.2f), Theme.TEXT_TERTIARY);
        addHotspot(16, 460, 204, 88, () -> setPage(ph == Engine.Phase.ERROR ? Page.LOGS : Page.HOME));

        if (h >= 820) {
            Ui.text(g, "ДВИЖОК", 26, 573, Theme.semibold(9), Theme.TEXT_TERTIARY);
            Ui.fillRound(g, 16, 594, 204, 108, 18, Theme.SURFACE);
            Ui.strokeRound(g, 16, 594, 204, 108, 18, Theme.OUTLINE_SOFT, 1f);
            g.setColor(CoreService.init() ? Theme.CONNECTED : Theme.DANGER); g.fill(new Ellipse2D.Float(30, 612, 6, 6));
            Ui.text(g, "ArtishaCore 1.0.0", 43, 604, Theme.semibold(11.5f), Theme.TEXT_PRIMARY);
            Ui.text(g, "ArtishaCore 1.0.0 · JNI", 30, 628, Theme.regular(10), Theme.TEXT_TERTIARY);
            g.setColor(Theme.OUTLINE_SOFT); g.drawLine(30, 651, 204, 651);
            Ui.text(g, "sing-box 1.14.10" + (Platform.isWindows() ? " · Wintun" : ""), 30, 663, Theme.regular(10.5f), Theme.TEXT_SECONDARY);
            Ui.text(g, Platform.name() + " x64 · Java 17", 30, 679, Theme.regular(9.5f), Theme.TEXT_TERTIARY);
        }

        int bottom = h - 76;
        g.setColor(Theme.OUTLINE_SOFT); g.drawLine(22, bottom - 16, SIDEBAR_W - 22, bottom - 16);
        // All bottom footer lines share the same left edge.
        Ui.text(g, Ui.elide(g, "Artisha Connect " + AppInfo.VERSION_NAME + " · ПК", Theme.medium(10.2f), SIDEBAR_W - 44), 26, bottom - 4, Theme.medium(10.2f), Theme.TEXT_SECONDARY);
        Ui.text(g, "GPL-3.0 · © 2026 Artisha Studio", 26, bottom + 14, Theme.regular(9.3f), Theme.TEXT_TERTIARY);
    }

    private boolean snowActive() {
        return store != null && store.data != null && store.data.settings.newYearTheme;
    }

    private void paintSnow(Graphics2D g) {
        if (!snowActive()) return;
        float elapsed = (System.nanoTime() - startNanos) / 1_000_000_000f;
        for (int i = 0; i < flakes.size(); i++) {
            flake f = flakes.get(i);
            float yy = ((f.phase + elapsed * f.speed / 180f) % 1f) * getHeight();
            float xx = f.x * getWidth() + (float) Math.sin(elapsed * 0.65f + i) * f.sway;
            float radius = Math.max(0.7f, f.radius);
            Color col = Theme.alpha(Theme.SNOW, f.alpha);
            g.setColor(col);
            if (f.star == 1) {
                Ui.icon(g, "snow", xx - radius * 4, yy - radius * 4, radius * 8, col, 0.85f);
            } else {
                g.fill(new Ellipse2D.Float(xx - radius, yy - radius, radius * 2, radius * 2));
            }
        }
    }

    /** Painted right below the header copy, in the free gap above the HOME cards. */
    private void paintGarland(Graphics2D g) {
        if (!snowActive()) return;
        float elapsed = (System.nanoTime() - startNanos) / 1_000_000_000f;
        lastGarlandBulbCount = Garland.paint(g, getWidth(), elapsed);
    }

    /** Test hook for the painted holiday garland. */
    int garlandBulbCountForTest() { return lastGarlandBulbCount; }

    private float toastOpacity(String text, long now) {
        if (text == null) return 0f;
        long remaining = toastUntil - now;
        if (remaining <= 0) return 0f;
        float fadeIn = Math.min(1f, Math.max(0f, (now - toastShownAt) / (float) TOAST_FADE_IN_MS));
        float fadeOut = Math.min(1f, remaining / (float) TOAST_FADE_OUT_MS);
        return Math.min(fadeIn, fadeOut);
    }

    private void paintToast(Graphics2D g) {
        String text = toast;
        long now = System.currentTimeMillis();
        float opacity = toastOpacity(text, now);
        if (text == null || opacity <= 0.004f) return;
        int w = getWidth(); int maxW = Math.min(620, w - 300);
        Font font = Theme.medium(12.5f);
        List<String> lines = Ui.wrap(g, text, font, maxW - 32);
        if (lines.size() > 4) lines = lines.subList(0, 4);
        int lineH = 18; int boxH = 22 + lines.size() * lineH + 4; int boxW = 0;
        for (String line : lines) boxW = Math.max(boxW, Ui.width(g, line, font));
        boxW = Math.min(maxW, boxW + 32);
        int x = SIDEBAR_W + (w - SIDEBAR_W - boxW) / 2; int y = getHeight() - boxH - 24 - (isUpdateBannerActive() ? 88 : 0);
        Graphics2D tg = g;
        if (opacity < 0.999f) {
            tg = (Graphics2D) g.create();
            tg.setComposite(AlphaComposite.SrcOver.derive(opacity));
        }
        try {
            Ui.fillRound(tg, x, y, boxW, boxH, 16, Theme.TOAST_BG);
            Ui.strokeRound(tg, x, y, boxW, boxH, 16, toastError ? Theme.alpha(Theme.DANGER, 0.6f) : Theme.alpha(Theme.ACCENT, 0.5f), 1f);
            int ty = y + 10;
            for (String line : lines) { Ui.textCentered(tg, line, x + boxW / 2f, ty, font, toastError ? Theme.DANGER : Theme.TEXT_PRIMARY); ty += lineH; }
        } finally {
            if (tg != g) tg.dispose();
        }
    }

    /** ONLINE pill is right-aligned to the content edge and placed below the window controls. */
    private static final int STATUS_PILL_TOP = WIN_GROUP_TOP + WIN_GROUP_H + 18;
    private int statusPillX(Graphics2D g) {
        return getWidth() - RIGHT_MARGIN - (Ui.width(g, headerStatusLabel(), Theme.semibold(10.5f)) + 40);
    }

    private void paintHeader(Graphics2D g, String title, String subtitle, boolean showStatus) {
        int w = getWidth();
        Ui.text(g, title, MAIN_X, 30, Theme.extrabold(29), Theme.TEXT_PRIMARY);
        Ui.text(g, subtitle, MAIN_X + 1, 71, Theme.regular(12.3f), Theme.TEXT_SECONDARY);
        if (showStatus) {
            String label = headerStatusLabel();
            Color color = headerStatusColor();
            Font f = Theme.semibold(10.5f);
            int tw = Ui.width(g, label, f);
            int pillW = tw + 40; int px = statusPillX(g); int py = STATUS_PILL_TOP;
            Ui.fillRound(g, px, py, pillW, 30, 15, Theme.CHIP_BG);
            Ui.strokeRound(g, px, py, pillW, 30, 15, Theme.alpha(color, 0.30f), 1f);
            g.setColor(color); g.fill(new Ellipse2D.Float(px + 13, py + 11, 7, 7));
            Ui.text(g, label, px + 27, py + 6, f, color);
            headerStatusBounds.setBounds(px, py, pillW, 30);
            addHotspot(px, py, pillW, 30, () -> { if (engine.phase() == Engine.Phase.ERROR) setPage(Page.LOGS); });
        }
    }
    /** Label for experimental auto mode. Shows the real chosen node when known. */
    private String autoSelectionLabel() {
        Models.Profile chosen = store.data.findProfile(autoSelectedProfileId);
        return chosen == null ? "Авто-выбор" : "Авто-выбор · " + CountryFlags.displayName(chosen.name);
    }

    private String headerStatusLabel() {
        switch (engine.phase()) {
            case CONNECTED: {
                Models.Profile active = engine.connectedProfileId().isEmpty() ? store.data.selectedProfile() : store.data.findProfile(engine.connectedProfileId());
                if (store.data.settings.autoSelectServer) {
                    Models.Profile auto = store.data.findProfile(autoSelectedProfileId);
                    if (auto != null) active = auto;
                }
                String proto = active == null || active.protocolLabel().isEmpty() ? "" : " · " + active.protocolLabel();
                Integer shown = store.data.settings.autoSelectServer && active != null ? latency.get(active.id) : bestLatency();
                return "ONLINE" + proto + (shown == null ? "" : " · " + shown + " МС");
            }
            case CONNECTING: return "ПОДКЛЮЧЕНИЕ…";
            case DISCONNECTING: return "ОТКЛЮЧЕНИЕ…";
            case ERROR: return "ОШИБКА";
            default: return "STANDBY";
        }
    }
    private Color headerStatusColor() {
        switch (engine.phase()) {
            case CONNECTED: return Theme.CONNECTED;
            case CONNECTING: case DISCONNECTING: return Theme.WARNING;
            case ERROR: return Theme.DANGER;
            default: return Theme.TEXT_SECONDARY;
        }
    }

    // ------------------------------------------------------------------ HOME
    private void paintHome(Graphics2D g) {
        int w = getWidth(), h = getHeight();
        paintHeader(g, "Главная", "Личный прокси для вашего сервера", true);
        paintHomeUpdatePlaque(g);
        int contentW = w - MAIN_X - RIGHT_MARGIN;
        int heroY = 112;
        if (isHomeUpdateBannerActive()) {
            paintHomeUpdateBanner(g, MAIN_X, heroY, contentW, 48);
            heroY += 56;
        }
        // The right column (traffic + mode + engine) needs 366 px. With the update banner
        // the hero shrinks only to that floor, so all cards stay readable without overlap.
        int heroW = Math.min(560, contentW - 330);
        int heroH = Math.max(366, 390 - (heroY - 112));
        int rightX = MAIN_X + heroW + 18, rightW = w - RIGHT_MARGIN - rightX;
        paintHero(g, MAIN_X, heroY, heroW, heroH);
        int ry = heroY;
        paintTraffic(g, rightX, ry, rightW, 132); ry += 144;
        if (store.data.settings.showMemoryUsage) { paintMemory(g, rightX, ry, rightW, 122); ry += 134; }
        else { paintModeCard(g, rightX, ry, rightW, 122); ry += 134; }
        paintEngineCard(g, rightX, ry, rightW, Math.max(88, heroY + heroH - ry));
        int sy = heroY + heroH + 16;
        paintServerListCard(g, MAIN_X, sy, contentW, h - RIGHT_MARGIN - sy, true);
    }

    /** True when the updater has an offered build to show on HOME (download errors count only with a manifest). */
    private boolean isHomeUpdatePlaqueActive() {
        if (updater == null || updater.manifest() == null) return false;
        Updater.Phase p = updater.phase();
        return p == Updater.Phase.AVAILABLE || p == Updater.Phase.DOWNLOADING
                || p == Updater.Phase.READY_TO_INSTALL || p == Updater.Phase.ERROR;
    }

    /**
     * Always-visible OTA plaque in the HOME header, left of the connection status pill. It lives
     * entirely in free header space, so showing it never shifts the hero, Engine card or server
     * list. Clicking it opens the modal with manifest notes and the primary install action.
     */
    private void paintHomeUpdatePlaque(Graphics2D g) {
        if (!isHomeUpdatePlaqueActive()) return;
        Updater.Phase p = updater.phase();
        Updater.Manifest m = updater.manifest();
        int w = getWidth();
        int pillW = Ui.width(g, headerStatusLabel(), Theme.semibold(10.5f)) + 40;
        int pillX = statusPillX(g);
        float headerTextW = Math.max(Ui.width(g, "Главная", Theme.extrabold(29)),
                Ui.width(g, "Личный прокси для вашего сервера", Theme.regular(12.3f)));
        int maxW = pillX - 16 - (int) Math.ceil(MAIN_X + headerTextW + 14);
        if (maxW < 150) return;
        boolean error = p == Updater.Phase.ERROR;
        boolean ready = p == Updater.Phase.READY_TO_INSTALL;
        boolean downloading = p == Updater.Phase.DOWNLOADING;
        Color tone = error ? Theme.DANGER : ready ? Theme.CONNECTED : Theme.ACCENT;
        Color iconColor = error ? Theme.DANGER : ready ? Theme.CONNECTED : Theme.ACCENT_SECONDARY;
        String version = m.versionName == null ? "" : m.versionName;
        String title;
        String detail;
        float progress = 1f;
        if (downloading) {
            long total = Math.max(1, updater.totalBytes() > 0 ? updater.totalBytes() : m.sizeBytes);
            long done = Math.max(0, Math.min(updater.downloadedBytes(), total));
            progress = Math.min(1f, done / (float) total);
            title = "Загрузка обновления " + version;
            detail = formatBytes(done) + " из " + formatBytes(total) + " · " + Math.round(progress * 100f) + "%";
        } else if (ready) {
            title = "Обновление " + version + " готово к установке";
            detail = "Нажмите, чтобы установить и перезапустить";
        } else if (error) {
            title = "Ошибка загрузки обновления " + version;
            String err = updater.error();
            detail = err == null || err.trim().isEmpty() ? "Нажмите, чтобы повторить загрузку" : err.trim();
        } else {
            title = "Доступно обновление";
            detail = "версия клиента " + version + (m.sizeBytes > 0 ? " · " + formatBytes(m.sizeBytes) : "");
        }
        Font titleFont = Theme.bold(11.5f), detailFont = Theme.regular(9.9f);
        int iconSize = 20, rightChevron = 12, rightPad = 12;
        int textNatural = Math.max(Ui.width(g, title, titleFont), Ui.width(g, detail, detailFont));
        int naturalW = 13 + iconSize + 9 + textNatural + 8 + rightChevron + rightPad;
        int plaqueW = clamp(naturalW, 200, maxW);
        int plaqueH = 50, px = pillX - 16 - plaqueW, py = 26;
        boolean hover = isHover(px, py, plaqueW, plaqueH);
        Ui.fillRound(g, px, py, plaqueW, plaqueH, 16, Theme.alpha(tone, hover ? 0.24f : 0.15f));
        Ui.strokeRound(g, px, py, plaqueW, plaqueH, 16, Theme.alpha(tone, hover ? 0.68f : 0.44f), 1.1f);
        Ui.icon(g, error ? "warning" : ready ? "shieldCheck" : "download", px + 13, py + 14, iconSize, iconColor, 1.8f);
        int textX = px + 42;
        int textW = plaqueW - 42 - rightPad - rightChevron - 8;
        Ui.text(g, Ui.elide(g, title, titleFont, textW), textX, py + 6, titleFont, Theme.TEXT_PRIMARY);
        Ui.text(g, Ui.elide(g, detail, detailFont, textW), textX, py + 24, detailFont, error ? Theme.DANGER : Theme.TEXT_SECONDARY);
        if (downloading || ready) {
            int bx = px + 12, bw = plaqueW - 24, by = py + plaqueH - 8, bh = 3;
            Ui.fillRound(g, bx, by, bw, bh, 1.5, Theme.alpha(Theme.SURFACE_HIGH, 0.9f));
            int fill = Math.round(bw * (ready ? 1f : progress));
            if (fill > 0) {
                Shape old = g.getClip();
                g.clip(Ui.roundRect(bx, by, bw, bh, 1.5));
                g.setPaint(new GradientPaint(bx, by, ready ? Theme.CONNECTED : Theme.ACCENT_SECONDARY,
                        bx + bw, by, ready ? Theme.CONNECTED : Theme.ACCENT));
                g.fillRect(bx, by, Math.max(2, fill), bh);
                g.setClip(old);
            }
        }
        Ui.icon(g, "chevron", px + plaqueW - rightPad - rightChevron, py + (plaqueH - 14) / 2, rightChevron + 2,
                hover ? Theme.TEXT_PRIMARY : Theme.TEXT_TERTIARY, 1.8f);
        homeUpdatePlaqueBounds.setBounds(px, py, plaqueW, plaqueH);
        addHotspot(px, py, plaqueW, plaqueH, this::openUpdateDialog);
    }

    /** The large in-content HOME offer is shown only while a newer build is available. */
    private boolean isHomeUpdateBannerActive() {
        return updater != null && updater.manifest() != null && updater.phase() == Updater.Phase.AVAILABLE;
    }

    /** Prominent OTA banner below the fixed HOME header; clicking it opens the full update dialog. */
    private void paintHomeUpdateBanner(Graphics2D g, int x, int y, int w, int h) {
        Updater.Manifest m = updater.manifest();
        if (m == null) return;
        boolean hover = isHover(x, y, w, h);
        Ui.fillRound(g, x, y, w, h, 18, Theme.alpha(Theme.ACCENT, hover ? 0.22f : 0.14f));
        Ui.strokeRound(g, x, y, w, h, 18, Theme.alpha(Theme.ACCENT_SECONDARY, hover ? 0.72f : 0.45f), 1.1f);
        Ui.icon(g, "download", x + 18, y + (h - 22) / 2, 22, Theme.ACCENT_SECONDARY, 1.8f);
        Ui.text(g, Ui.elide(g, "Доступно обновление " + m.versionName, Theme.bold(13.4f), w - 180),
                x + 52, y + 7, Theme.bold(13.4f), Theme.TEXT_PRIMARY);
        String detail = "Установлено " + AppInfo.VERSION_NAME + " · нажмите, чтобы открыть и скачать"
                + (m.sizeBytes > 0 ? " · " + formatBytes(m.sizeBytes) : "");
        Ui.text(g, Ui.elide(g, detail, Theme.regular(9.7f), w - 180), x + 52, y + 26, Theme.regular(9.7f), Theme.TEXT_SECONDARY);
        int labelW = 80, labelX = x + w - labelW - 12, labelY = y + (h - 28) / 2;
        Ui.fillRound(g, labelX, labelY, labelW, 28, 10, Theme.alpha(Theme.ACCENT, hover ? 0.32f : 0.20f));
        Ui.textCentered(g, "Открыть", labelX + labelW / 2f, labelY + 7, Theme.semibold(10.2f), Theme.ACCENT_SECONDARY);
        Ui.icon(g, "chevron", labelX + labelW - 4, y + (h - 14) / 2, 14, hover ? Theme.TEXT_PRIMARY : Theme.TEXT_TERTIARY, 1.7f);
        homeUpdateBannerBounds.setBounds(x, y, w, h);
        addHotspot(x, y, w, h, this::openUpdateDialog);
    }

    private String formatRate(long bytesPerSecond) { return formatBytes(Math.max(0, bytesPerSecond)) + "/с"; }
    private String formatDuration(long connectedAt) {
        if (connectedAt <= 0) return "00:00";
        long s = Math.max(0, (System.currentTimeMillis() - connectedAt) / 1000);
        long hh = s / 3600, mm = (s % 3600) / 60, ss = s % 60;
        return hh > 0 ? String.format(Locale.US, "%02d:%02d:%02d", hh, mm, ss) : String.format(Locale.US, "%02d:%02d", mm, ss);
    }
    static String formatBytes(long bytes) {
        long b = Math.max(0, bytes);
        if (b < 1024) return b + " Б";
        String[] units = {"КБ", "МБ", "ГБ", "ТБ"}; double v = b / 1024.0; int i = 0;
        while (v >= 1024 && i < units.length - 1) { v /= 1024; i++; }
        double r = Math.round(v * 10.0) / 10.0;
        String s = Math.abs(r - Math.rint(r)) < 0.05 ? String.valueOf((long) r) : String.format(Locale.US, "%.1f", r).replace('.', ',');
        return s + " " + units[i];
    }
    private static String shortDate(long ts) {
        if (ts <= 0) return "—";
        return new SimpleDateFormat("dd.MM.yyyy", Locale.US).format(new java.util.Date(ts));
    }

    private void paintHero(Graphics2D g, int x, int y, int w, int h) {
        Engine.Phase ph = engine.phase();
        Models.Profile selected = engine.connectedProfileId().isEmpty() ? store.data.selectedProfile() : store.data.findProfile(engine.connectedProfileId());
        boolean connected = ph == Engine.Phase.CONNECTED;
        boolean connecting = ph == Engine.Phase.CONNECTING || ph == Engine.Phase.DISCONNECTING;
        Ui.fillRoundGradient(g, x, y, w, h, 30, Theme.HERO_TOP, Theme.HERO_BOTTOM);
        Ui.strokeRound(g, x, y, w, h, 30, Theme.HERO_BORDER, 1.2f);
        int cx = x + w / 2, cy = y + h / 2 - 8, r = 82; int stroke = 17;
        float elapsed = (float) Math.max(0L, System.nanoTime() - phaseStartNanos) / 1_000_000_000f;
        if (connected) {
            try {
                float pulse = 0.10f + 0.05f * (float) Math.sin(elapsed * 1.1f);
                g.setPaint(new RadialGradientPaint(new Point(cx, cy), 150f, new float[]{0.55f, 0.77f, 1f}, new Color[]{Theme.alpha(Theme.ACCENT_SECONDARY, 0f), Theme.alpha(Theme.ACCENT_SECONDARY, pulse), Theme.alpha(Theme.ACCENT_SECONDARY, 0f)}));
                g.fill(new Ellipse2D.Float(cx - 150, cy - 150, 300, 300));
            } catch (Exception ignored) {}
        }
        Color ringBase = connected ? Theme.ACCENT_SECONDARY : (connecting ? Theme.ACCENT : Theme.OUTLINE);
        g.setColor(Theme.alpha(ringBase, connected ? 0.82f : (connecting ? 0.75f : 0.95f)));
        g.setStroke(new BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Ellipse2D.Float(cx - r, cy - r, r * 2f, r * 2f));
        if (connected || connecting) {
            g.setColor(Theme.alpha(Theme.ACCENT_SECONDARY, connected ? 0.95f : 0.78f));
            g.setStroke(new BasicStroke(2.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            int spin = connecting ? (int) (elapsed * 240f) : 0;
            g.draw(new java.awt.geom.Arc2D.Float(cx - r, cy - r, r * 2f, r * 2f, 132 + spin, -104, java.awt.geom.Arc2D.OPEN));
            g.setColor(Theme.alpha(Theme.ACCENT, 0.42f));
            g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(new java.awt.geom.Arc2D.Float(cx - r, cy - r, r * 2f, r * 2f, -64 + spin, -44, java.awt.geom.Arc2D.OPEN));
        }
        g.setColor(Theme.alpha(Theme.BG, 0.62f));
        g.fill(new Ellipse2D.Float(cx - r + stroke + 2, cy - r + stroke + 2, (r - stroke - 2) * 2, (r - stroke - 2) * 2));
        if (connected || connecting) {
            Color iconColor = connected ? Theme.ACCENT_SECONDARY : Theme.alpha(Theme.TEXT_SECONDARY, 0.62f + 0.30f * (float) (0.5 + 0.5 * Math.sin(elapsed * 3.2f)));
            Ui.icon(g, "shield", cx - 32, cy - 32, 64, iconColor, 4.0f);
        }
        else Ui.icon(g, "power", cx - 32, cy - 32, 64, ph == Engine.Phase.ERROR ? Theme.DANGER : Theme.alpha(Theme.TEXT_SECONDARY, 0.68f), 5.0f);
        final int hotR = 114;
        addHotspot(cx - hotR, cy - hotR, hotR * 2, hotR * 2, this::powerAction);

        // top metrics
        Ui.icon(g, "up", x + 25, y + 25, 15, Theme.ACCENT_SECONDARY, 1.8f);
        Ui.text(g, formatRate(engine.uploadRate()), x + 46, y + 23, Theme.semibold(12.2f), Theme.TEXT_SECONDARY);
        Ui.icon(g, "timer", cx - 48, y + 25, 14, Theme.TEXT_TERTIARY, 1.7f);
        Ui.text(g, connected ? formatDuration(engine.connectedAt()) : "00:00", cx - 29, y + 23, Theme.medium(12), Theme.TEXT_SECONDARY);
        Ui.textRight(g, formatRate(engine.downloadRate()), x + w - 26, y + 23, Theme.semibold(12.2f), Theme.ACCENT_SECONDARY);
        Ui.icon(g, "down", x + w - 40 - Ui.width(g, formatRate(engine.downloadRate()), Theme.semibold(12.2f)), y + 25, 15, Theme.ACCENT, 1.8f);

        String main, sub; Color mainColor;
        if (connected) { main = store.data.settings.autoSelectServer ? autoSelectionLabel() : (selected == null ? "Соединение защищено" : selected.name); sub = store.data.settings.autoSelectServer ? "авто-выбор · переключается при сбое" : (selected == null ? "" : selected.server + ":" + selected.port + " · " + selected.protocolLabel()); mainColor = Theme.ACCENT_SECONDARY; }
        else if (connecting) { main = ph == Engine.Phase.CONNECTING ? "Подключение…" : "Отключение…"; sub = selected == null ? "" : CountryFlags.displayName(selected.name); mainColor = Theme.WARNING; }
        else if (ph == Engine.Phase.ERROR) { main = "Ошибка подключения"; sub = engine.error() == null ? "Откройте журнал" : engine.error(); mainColor = Theme.DANGER; }
        else { main = "Нажмите для подключения"; sub = selected == null ? "Сначала импортируйте подписку или конфиг" : (store.data.settings.autoSelectServer ? autoSelectionLabel() + " · " + selected.server : CountryFlags.displayName(selected.name) + " · " + selected.server); mainColor = Theme.TEXT_PRIMARY; }
        paintHeroName(g, main, cx, y + h - 71, Theme.bold(19), mainColor, w - 40);
        Ui.textCentered(g, Ui.elide(g, sub == null ? "" : sub, Theme.regular(11.2f), w - 44), cx, y + h - 40, Theme.regular(11.2f), ph == Engine.Phase.ERROR ? Theme.WARNING : Theme.TEXT_TERTIARY);
        if (store.data.settings.showPacketLoss) {
            String loss = packetProbeTotal > 0 ? Math.round(100f * packetProbeFailed / packetProbeTotal) + "%" : "—";
            Ui.textCentered(g, "Пакеты разрыва: " + loss, cx, y + h - 22, Theme.regular(9.2f), Theme.TEXT_TERTIARY);
        }
    }

    private void powerAction() {
        if (engine.isActive()) { engine.disconnectAsync(); return; }
        if (store.data.selectedProfile() == null) { toast("Сначала добавьте подписку или выберите профиль", true); if (host != null) host.openImport(); return; }
        // The Windows launcher is requireAdministrator and self-elevates before reaching the UI:
        // never interrupt the user with an in-app restart prompt and never silently switch TUN to proxy.
        engine.connectAsync();
    }

    /** Hero title with a real country flag instead of an unsupported flag emoji. */
    private void paintHeroName(Graphics2D g, String text, float cx, float top, Font font, Color color, float maxWidth) {
        CountryFlags.Flag flag = CountryFlags.flagFor(text);
        String label = flag == null ? (text == null ? "" : text) : flag.displayName;
        if (flag != null && CountryFlags.hasImage(flag.code)) {
            float flagH = font.getSize2D() * 0.86f;
            float flagW = CountryFlags.inlineWidth(flag.code, flagH);
            String elided = Ui.elide(g, label, font, Math.max(40f, maxWidth - flagW - 8f));
            float tw = Ui.width(g, elided, font);
            float x = cx - (flagW + 8f + tw) / 2f;
            CountryFlags.drawInline(g, flag.code, x, top + font.getSize2D() * 0.60f, flagH);
            Ui.text(g, elided, x + flagW + 8f, top, font, color);
        } else {
            Ui.textCentered(g, Ui.elide(g, label, font, maxWidth), cx, top, font, color);
        }
    }

    private void paintCardBase(Graphics2D g, int x, int y, int w, int h, double radius) {
        Ui.fillRound(g, x, y, w, h, radius, Theme.SURFACE);
        Ui.strokeRound(g, x, y, w, h, radius, Theme.OUTLINE_SOFT, 1f);
    }

    private void paintTraffic(Graphics2D g, int x, int y, int w, int h) {
        paintCardBase(g, x, y, w, h, 22);
        Ui.text(g, "ТРАФИК СЕССИИ", x + 18, y + 13, Theme.semibold(9.2f), Theme.TEXT_TERTIARY);
        Ui.icon(g, "down", x + 18, y + 40, 15, Theme.ACCENT, 1.8f);
        Ui.text(g, "Скачано", x + 40, y + 37, Theme.regular(10.5f), Theme.TEXT_TERTIARY);
        Ui.text(g, formatBytes(engine.downloadTotal()), x + 18, y + 58, Theme.bold(19), Theme.TEXT_PRIMARY);
        int half = x + w / 2 + 2;
        Ui.icon(g, "up", half, y + 40, 15, Theme.ACCENT_SECONDARY, 1.8f);
        Ui.text(g, "Отправлено", half + 22, y + 37, Theme.regular(10.5f), Theme.TEXT_TERTIARY);
        Ui.text(g, formatBytes(engine.uploadTotal()), half, y + 58, Theme.bold(19), Theme.TEXT_PRIMARY);
        g.setColor(Theme.OUTLINE_SOFT); g.drawLine(x + 18, y + 94, x + w - 18, y + 94);
        Ui.text(g, "Сессия", x + 18, y + 104, Theme.regular(10), Theme.TEXT_TERTIARY);
        Ui.textRight(g, formatDuration(engine.connectedAt()), x + w - 18, y + 103, Theme.semibold(10.5f), Theme.TEXT_SECONDARY);
    }

    private void paintMemory(Graphics2D g, int x, int y, int w, int h) {
        paintCardBase(g, x, y, w, h, 22);
        Ui.icon(g, "memory", x + 18, y + 14, 17, Theme.ACCENT_SECONDARY, 1.7f);
        Ui.text(g, "ОЗУ", x + 41, y + 12, Theme.semibold(9.4f), Theme.TEXT_TERTIARY);
        MemoryMonitor.Snapshot m = memory;
        Ui.text(g, m == null ? "…" : formatBytes(m.appUsedBytes), x + w - 18 - Ui.width(g, m == null ? "…" : formatBytes(m.appUsedBytes), Theme.bold(20)), y + 9, Theme.bold(20), Theme.TEXT_PRIMARY);
        String memSub = m == null ? "Чтение памяти…"
                : m.taskManagerSample ? (m.processCount > 1 ? "Artisha Connect + движок · как в Диспетчере задач" : "Artisha Connect · как в Диспетчере задач")
                : "JVM heap + non-heap";
        Ui.text(g, memSub, x + 18, y + 37, Theme.regular(9.6f), Theme.TEXT_TERTIARY);
        float frac = m == null ? 0f : m.usedFraction();
        float bx = x + 18, by = y + 61, bw = w - 36, bh = 5;
        Ui.fillRound(g, bx, by, bw, bh, bh / 2f, Theme.SURFACE_HIGH);
        if (frac > 0f) { Shape old = g.getClip(); g.clip(Ui.roundRect(bx, by, bw, bh, bh / 2f)); g.setPaint(new GradientPaint(bx, by, Theme.ACCENT_SECONDARY, bx + bw, by, Theme.ACCENT)); g.fill(new Rectangle((int) bx, (int) by, (int) (bw * frac), (int) bh)); g.setClip(old); }
        Ui.text(g, m == null ? "Занято — из —" : "Занято " + formatBytes(m.usedBytes) + " из " + formatBytes(m.totalBytes), x + 18, y + 78, Theme.regular(10), Theme.TEXT_SECONDARY);
        Ui.textRight(g, m == null ? "Свободно —" : "Свободно " + formatBytes(m.freeBytes), x + w - 18, y + 78, Theme.regular(10), Theme.TEXT_TERTIARY);
    }

    private void paintModeCard(Graphics2D g, int x, int y, int w, int h) {
        paintCardBase(g, x, y, w, h, 22);
        Ui.text(g, "РЕЖИМ ПОДКЛЮЧЕНИЯ", x + 18, y + 13, Theme.semibold(9.2f), Theme.TEXT_TERTIARY);
        Ui.icon(g, "globe", x + 18, y + 39, 22, Theme.ACCENT_SECONDARY, 1.7f);
        Ui.text(g, Platform.isWindows() ? "Системный прокси Windows" : "Системный прокси", x + 48, y + 37, Theme.bold(13.2f), Theme.TEXT_PRIMARY);
        Ui.text(g, "127.0.0.1:2080 · HTTP + SOCKS5", x + 18, y + 71, Theme.medium(10.5f), Theme.TEXT_SECONDARY);
        Ui.text(g, "Браузеры и приложения, использующие системный прокси", x + 18, y + 92, Theme.regular(9.4f), Theme.TEXT_TERTIARY);
    }

    private void paintEngineCard(Graphics2D g, int x, int y, int w, int h) {
        paintCardBase(g, x, y, w, h, 22);
        Ui.text(g, "ДВИЖОК", x + 18, y + 13, Theme.semibold(9.2f), Theme.TEXT_TERTIARY);
        g.setColor(Theme.CONNECTED); g.fill(new Ellipse2D.Float(x + 19, y + 38, 7, 7));
        Ui.text(g, "ArtishaCore 1.0.0 · sing-box 1.14.10", x + 34, y + 32, Theme.semibold(11.4f), Theme.TEXT_PRIMARY);
        String route = "GLOBAL".equals(store.data.settings.routingMode) ? "Все через прокси" : (store.data.settings.bypassRu ? "Умная · РФ напрямую" : "Умная");
        if (h >= 112) {
            Ui.text(g, route + (store.data.settings.blockAds ? " · без рекламы" : ""), x + 18, y + 58, Theme.regular(10.4f), Theme.TEXT_SECONDARY);
            Ui.text(g, "DNS 1.1.1.1 DoH · rule-set локально", x + 18, y + 78, Theme.regular(9.6f), Theme.TEXT_TERTIARY);
        } else Ui.text(g, route, x + 18, y + 56, Theme.regular(10.4f), Theme.TEXT_SECONDARY);
    }

    // ------------------------------------------------------------------ server rows
    static final class HomeRow {
        enum Kind { AUTO, GROUP, SERVER }
        final Kind kind;
        final Models.Subscription subscription;
        final Models.Profile profile;
        final String key;
        HomeRow(Kind kind, Models.Subscription subscription, Models.Profile profile, String key) {
            this.kind = kind; this.subscription = subscription; this.profile = profile; this.key = key;
        }
    }
    private static final int HOME_SERVER_ROW_H = 54, HOME_GROUP_ROW_H = 34, HOME_ROW_GAP = 4;

    private static int homeRowHeight(HomeRow.Kind kind) { return kind == HomeRow.Kind.GROUP ? HOME_GROUP_ROW_H : HOME_SERVER_ROW_H; }

    /** Total painted height of HOME rows, including the 4 px gaps between them. */
    static int homeRowsHeight(List<HomeRow> rows) {
        int height = 0;
        for (int i = 0; i < rows.size(); i++) {
            height += homeRowHeight(rows.get(i).kind);
            if (i < rows.size() - 1) height += HOME_ROW_GAP;
        }
        return height;
    }

    private static String subscriptionKey(Models.Subscription sub, int index) {
        if (sub != null && sub.id != null && !sub.id.trim().isEmpty()) return sub.id;
        // Imports should always carry an id; the index fallback still makes id-less data collapsible.
        return "index:" + index;
    }

    /** Display title for a subscription group, including local imports and untitled subscriptions. */
    static String subscriptionGroupTitle(Models.Subscription sub) {
        String title = sub == null || sub.title == null ? "" : sub.title.trim();
        if (!title.isEmpty()) return title;
        if (sub == null) return "Без названия";
        return sub.url == null || sub.local ? "Локальный импорт" : "Подписка без названия";
    }

    private static String serversWord(int count) {
        int mod10 = count % 10, mod100 = count % 100;
        if (mod10 == 1 && mod100 != 11) return "сервер";
        if (mod10 >= 2 && mod10 <= 4 && (mod100 < 12 || mod100 > 14)) return "сервера";
        return "серверов";
    }
    static String serversCountLabel(int count) { return count + " " + serversWord(count); }

    /**
     * Paints rows for the HOME list: one header per non-empty subscription and its
     * profiles when expanded. Auto-select is intentionally not a row (it lives in Experiments). Collapsed groups keep their header but contribute no profile
     * rows, hover rectangles or scroll height. Subscriptions are already in display order.
     */
    static List<HomeRow> buildHomeRows(Models.AppData data, Set<String> collapsed) {
        List<HomeRow> rows = new ArrayList<>();
        if (data == null || data.subscriptions == null) return rows;
        for (int i = 0; i < data.subscriptions.size(); i++) {
            Models.Subscription sub = data.subscriptions.get(i);
            if (sub == null || sub.profiles == null || sub.profiles.isEmpty()) continue;
            String key = subscriptionKey(sub, i);
            rows.add(new HomeRow(HomeRow.Kind.GROUP, sub, null, key));
            if (collapsed != null && collapsed.contains(key)) continue;
            for (Models.Profile p : sub.profiles) {
                if (p != null) rows.add(new HomeRow(HomeRow.Kind.SERVER, sub, p, key));
            }
        }
        return rows;
    }

    private void toggleSubscriptionGroup(String key) {
        if (key == null || key.isEmpty()) return;
        // Collapse state is in-memory only, keyed by the subscription id. It never touches selection.
        if (!collapsedSubscriptions.remove(key)) collapsedSubscriptions.add(key);
        homeServerScroll = clamp(homeServerScroll, 0, homeServerMax);
        repaint();
    }

    private void paintServerListCard(Graphics2D g, int x, int y, int w, int h, boolean home) {
        paintCardBase(g, x, y, w, h, 26);
        homeServerCardBounds = new Rectangle(x, y, w, h);
        List<Models.Profile> profiles = store.data.allProfiles();
        List<HomeRow> rows = buildHomeRows(store.data, collapsedSubscriptions);
        Ui.text(g, "СЕРВЕРЫ ПОДКЛЮЧЕНИЯ · " + profiles.size(), x + 20, y + 16, Theme.semibold(9.5f), Theme.TEXT_TERTIARY);
        Font actionFont = Theme.semibold(10.5f);
        int addW = 92, pingW = 64;
        int addX = x + w - 18 - addW, pingX = addX - pingW - 4;
        boolean pingHover = isHover(pingX, y + 7, pingW, 30);
        Ui.fillRound(g, pingX, y + 8, pingW, 28, 12, pingHover ? Theme.SURFACE_HIGH : Theme.alpha(Theme.SURFACE_HIGH, 0.55f));
        Ui.icon(g, "refresh", pingX + 10, y + 15, 14, Theme.ACCENT_SECONDARY, 1.7f);
        Ui.text(g, "Пинг", pingX + 29, y + 15, actionFont, Theme.ACCENT_SECONDARY);
        addHotspot(pingX, y + 8, pingW, 28, this::startPing);
        boolean addHover = isHover(addX, y + 7, addW, 30);
        Ui.fillRound(g, addX, y + 8, addW, 28, 12, addHover ? Theme.alpha(Theme.ACCENT, 0.25f) : Theme.alpha(Theme.ACCENT, 0.13f));
        Ui.icon(g, "plus", addX + 10, y + 15, 14, Theme.ACCENT_SECONDARY, 1.7f);
        Ui.text(g, "Добавить", addX + 29, y + 15, actionFont, Theme.ACCENT_SECONDARY);
        addHotspot(addX, y + 8, addW, 28, () -> { if (host != null) host.openImport(); });
        g.setColor(Theme.OUTLINE_SOFT); g.drawLine(x + 18, y + 47, x + w - 18, y + 47);

        int listTop = y + 54, listBottom = y + h - 8, viewH = listBottom - listTop;
        if (profiles.isEmpty()) {
            if (home) { homeServerMax = 0; homeServerScroll = 0; }
            int cy = y + 90;
            Ui.icon(g, "plus", x + w / 2f - 20, cy, 40, Theme.alpha(Theme.ACCENT_SECONDARY, 0.85f), 1.8f);
            Ui.textCentered(g, "Пока нет серверов", x + w / 2f, cy + 52, Theme.bold(16), Theme.TEXT_PRIMARY);
            Ui.textCentered(g, "Импортируйте подписку, share-ссылку или конфиг", x + w / 2f, cy + 80, Theme.regular(11.5f), Theme.TEXT_SECONDARY);
            int bw = 196; int bx = x + (w - bw) / 2; int by = cy + 108;
            Ui.fillRoundGradient(g, bx, by, bw, 42, 14, Theme.ACCENT, Theme.PRIMARY_END);
            Ui.textCentered(g, "Импортировать", x + w / 2f, by + 12, Theme.semibold(12), Color.WHITE);
            addHotspot(bx, by, bw, 42, () -> { if (host != null) host.openImport(); });
            return;
        }
        int contentH = homeRowsHeight(rows);
        int maxScroll = Math.max(0, contentH - Math.max(0, viewH));
        if (home) {
            homeServerMax = maxScroll;
            homeServerScroll = clamp(homeServerScroll, 0, maxScroll);
        }
        int scroll = home ? homeServerScroll : 0;
        Rectangle viewport = new Rectangle(x + 14, listTop, w - 28, Math.max(0, viewH));
        if (viewH > 0) {
            Graphics2D clipped = (Graphics2D) g.create();
            try {
                clipped.clipRect(viewport.x, viewport.y, viewport.width, viewport.height);
                int ry = listTop - scroll;
                for (HomeRow row : rows) {
                    int rh = homeRowHeight(row.kind);
                    boolean visible = ry + rh > listTop && ry < listTop + viewH;
                    if (visible) {
                        if (row.kind == HomeRow.Kind.AUTO) {
                            paintServerRow(clipped, x + 14, ry, w - 28, rh, true, null, store.data.settings.autoSelectServer);
                        } else if (row.kind == HomeRow.Kind.GROUP) {
                            paintServerGroupRow(clipped, x + 14, ry, w - 28, rh, row.subscription, row.key);
                        } else {
                            Models.Profile p = row.profile;
                            boolean selected = !store.data.settings.autoSelectServer && p.id.equals(store.data.settings.selectedProfileId);
                            paintServerRow(clipped, x + 14, ry, w - 28, rh, false, p, selected);
                        }
                        Rectangle hit = new Rectangle(x + 14, ry, w - 28, rh).intersection(viewport);
                        if (!hit.isEmpty()) {
                            final HomeRow targetRow = row;
                            Runnable action = row.kind == HomeRow.Kind.AUTO ? this::selectAuto
                                    : row.kind == HomeRow.Kind.GROUP ? () -> toggleSubscriptionGroup(targetRow.key)
                                    : () -> { if (targetRow.profile != null) selectProfile(targetRow.profile.id); };
                            addScrolledHotspot(hit.x, hit.y, hit.width, hit.height, action);
                            if (home) {
                                if (row.kind == HomeRow.Kind.AUTO) homeAutoRowBounds.setBounds(hit);
                                else if (row.kind == HomeRow.Kind.GROUP) homeGroupHeaderBounds.put(row.key, hit);
                                else if (row.profile != null) homeProfileRowBounds.put(row.profile.id, hit);
                            }
                        }
                    }
                    ry += rh + HOME_ROW_GAP;
                }
            } finally { clipped.dispose(); }
        }
        if (maxScroll > 0) {
            int dotX = x + w - 12; int trackTop = listTop; int trackH = viewH;
            Ui.fillRound(g, dotX, trackTop, 3, trackH, 1.5, Theme.OUTLINE_SOFT);
            int thumbH = Math.min(trackH, Math.max(30, Math.round(trackH * (viewH / (float) contentH))));
            double ratio = maxScroll > 0 ? scroll / (double) maxScroll : 0;
            Ui.fillRound(g, dotX, trackTop + ratio * Math.max(0, trackH - thumbH), 3, thumbH, 1.5, Theme.ACCENT);
        }
    }

    private void paintServerGroupRow(Graphics2D g, int x, int y, int w, int h, Models.Subscription sub, String key) {
        boolean hover = isHover(x, y, w, h);
        boolean collapsed = collapsedSubscriptions.contains(key);
        boolean hasSelected = false;
        if (!store.data.settings.autoSelectServer && sub != null && sub.profiles != null) {
            String selectedId = store.data.settings.selectedProfileId;
            for (Models.Profile p : sub.profiles) if (p != null && p.id.equals(selectedId)) { hasSelected = true; break; }
        }
        if (hover) Ui.fillRound(g, x, y, w, h, 12, Theme.alpha(Theme.SURFACE_HIGH, 0.72f));
        else Ui.fillRound(g, x, y, w, h, 12, Theme.alpha(Theme.SURFACE_HIGH, 0.40f));
        if (hasSelected) Ui.strokeRound(g, x, y, w, h, 12, Theme.alpha(Theme.ACCENT, 0.32f), 1f);
        Graphics2D cg = (Graphics2D) g.create();
        try {
            cg.translate(x + 17.0, y + h / 2.0);
            if (!collapsed) cg.rotate(Math.PI / 2.0);
            Ui.icon(cg, "chevron", -6f, -6f, 12f, hasSelected ? Theme.ACCENT_SECONDARY : (hover ? Theme.TEXT_PRIMARY : Theme.TEXT_SECONDARY), 1.8f);
        } finally { cg.dispose(); }
        String title = subscriptionGroupTitle(sub);
        String countLabel = serversCountLabel(sub == null || sub.profiles == null ? 0 : sub.profiles.size());
        Font countFont = Theme.semibold(9.2f);
        int pillX = x + w - 12 - (Ui.width(g, countLabel, countFont) + 22);
        Ui.pill(g, countLabel, pillX, y + h / 2f, countFont,
                hasSelected ? Theme.ACCENT_SECONDARY : Theme.TEXT_SECONDARY,
                Theme.alpha(hasSelected ? Theme.ACCENT : Theme.SURFACE_HIGH, hasSelected ? 0.18f : 0.85f));
        if (hasSelected) {
            g.setColor(Theme.ACCENT_SECONDARY);
            g.fill(new Ellipse2D.Float(pillX - 13, y + h / 2f - 3, 6, 6));
        }
        int titleX = x + 32, titleRight = pillX - (hasSelected ? 21 : 8);
        Font titleFont = Theme.semibold(11.3f);
        Ui.text(g, Ui.elide(g, title, titleFont, Math.max(20, titleRight - titleX)), titleX, y + (h - 15) / 2f, titleFont,
                hover || hasSelected ? Theme.TEXT_PRIMARY : Theme.TEXT_SECONDARY);
    }

    private void paintServerRow(Graphics2D g, int x, int y, int w, int h, boolean auto, Models.Profile p, boolean selected) {
        boolean hover = isHover(x, y, w, h);
        Shape shape = Ui.roundRect(x, y, w, h, 15);
        if (selected) { Ui.fillRound(g, x, y, w, h, 15, Theme.alpha(Theme.ACCENT, 0.10f)); Ui.strokeRound(g, x, y, w, h, 15, Theme.alpha(Theme.ACCENT, 0.35f), 1f); }
        else if (hover) Ui.fillRound(g, x, y, w, h, 15, Theme.alpha(Theme.SURFACE_HIGH, 0.55f));
        CountryFlags.Flag flag = auto ? null : CountryFlags.flagFor(p.name);
        if (auto) {
            Ui.fillRound(g, x + 10, y + (h - 34) / 2f, 34, 34, 11, Theme.alpha(Theme.ACCENT, 0.18f));
            Ui.icon(g, "bolt", x + 18, y + (h - 18) / 2f, 18, Theme.ACCENT_SECONDARY, 1.2f);
        } else if (flag == null || !CountryFlags.drawTile(g, flag.code, x + 10, y + (h - 34) / 2f, 34)) {
            Ui.fillRound(g, x + 10, y + (h - 34) / 2f, 34, 34, 11, Theme.SURFACE_HIGH);
            Ui.textCentered(g, p.protocolShort(), x + 27, y + (h - 11) / 2f - 1, Theme.bold(8.4f), Theme.ACCENT_SECONDARY);
        }
        String title = auto ? "Авто · лучший сервер" : (flag == null ? p.name : flag.displayName);
        String sub = auto ? "Выбирает лучший узел автоматически" : p.hostLine() + " · " + p.subtitle();
        int textX = x + 54; int rightReserve = 122;
        Ui.text(g, Ui.elide(g, title, Theme.semibold(13.2f), w - 54 - rightReserve), textX, y + 8, Theme.semibold(13.2f), Theme.TEXT_PRIMARY);
        Ui.text(g, Ui.elide(g, sub, Theme.regular(10.1f), w - 54 - rightReserve), textX, y + 29, Theme.regular(10.1f), Theme.TEXT_TERTIARY);
        Integer ms = auto ? bestLatency() : latency.get(p.id);
        if (ms != null) paintLatencyPill(g, x + w, y, h, ms);
        Ui.checkbox(g, x + w - 25, y + h / 2f, selected, Theme.ACCENT, Theme.OUTLINE);
    }

    /** One latency style for AUTO and regular profiles: centered green pill before the radio. */
    private void paintLatencyPill(Graphics2D g, int right, int y, int h, int ms) {
        String text = ms + " мс";
        int tw = Ui.width(g, text, Theme.semibold(10.4f)) + 18;
        Ui.fillRound(g, right - tw - 42, y + (h - 24) / 2f, tw, 24, 12, Theme.alpha(Theme.CONNECTED, 0.12f));
        Ui.textRight(g, text, right - 42 - 9, y + (h - 19) / 2f, Theme.semibold(10.4f), Theme.CONNECTED);
    }

    /** Shown only after a completed ping round returned no result for this server. */
    private void paintUndefinedLatencyPill(Graphics2D g, int right, int y, int h) {
        int w = 30;
        int px = right - w - 42;
        Ui.fillRound(g, px, y + (h - 24) / 2f, w, 24, 12, Theme.alpha(Theme.DANGER, 0.12f));
        Ui.icon(g, "close", px + (w - 12) / 2f, y + (h - 12) / 2f, 12f, Theme.DANGER, 1.9f);
    }

    private Integer bestLatency() {
        Integer best = null;
        // Only current profiles count: after a subscription refresh/removal old latency entries
        // must not leak into the main-page "best server" / ONLINE badge.
        for (Models.Profile p : store.data.allProfiles()) {
            Integer v = latency.get(p.id);
            if (v != null && v > 0 && (best == null || v < best)) best = v;
        }
        return best;
    }

    /** Drops latencies of profiles that no longer exist (refresh, remove or link replacement). */
    public void pruneLatencyToCurrentProfiles() {
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (Models.Profile p : store.data.allProfiles()) ids.add(p.id);
        latency.keySet().removeIf(id -> !ids.contains(id));
        latencyFailed.removeIf(id -> !ids.contains(id));
    }

    private void selectProfile(String id) {
        boolean wasActive = engine.isActive();
        store.data.settings.autoSelectServer = false;
        store.data.settings.selectedProfileId = id;
        store.save();
        if (wasActive) engine.reconnectAsync(); else repaint();
    }

    private void selectAuto() {
        boolean wasActive = engine.isActive();
        store.data.settings.autoSelectServer = true;
        store.save();
        if (wasActive) engine.reconnectAsync(); else repaint();
    }

    private void startPing() {
        if (engine.phase() == Engine.Phase.CONNECTED) startClashPing(false); else startPing(false);
    }

    private boolean startPing(boolean quiet) {
        if (!pingRunning.compareAndSet(false, true)) return false;
        pruneLatencyToCurrentProfiles();
        List<Models.Profile> profiles = store.data.allProfiles();
        if (profiles.isEmpty()) {
            pingRunning.set(false);
            if (!quiet) toast("Нет серверов для проверки", true);
            return false;
        }
        if (!quiet) toast("Проверяю задержку " + profiles.size() + " серверов…", false);
        packetProbeTotal = profiles.size(); packetProbeFailed = 0;
        Thread t = new Thread(() -> {
            List<Models.Profile> snapshot = new ArrayList<>(profiles);
            int threads = Math.min(16, Math.max(1, snapshot.size()));
            java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads, r -> {
                Thread worker = new Thread(r, "artisha-ping-worker"); worker.setDaemon(true); return worker;
            });
            try {
                List<java.util.concurrent.Future<?>> tasks = new ArrayList<>();
                for (Models.Profile p : snapshot) {
                    tasks.add(pool.submit(() -> {
                        if (store.data.findProfile(p.id) == null) return;
                        Engine.Phase ph = engine.phase();
                        if (ph == Engine.Phase.CONNECTING || ph == Engine.Phase.CONNECTED || ph == Engine.Phase.DISCONNECTING) return;
                        String host = p.server; int port = p.port;
                        long started = System.nanoTime();
                        try (Socket s = new Socket()) {
                            s.connect(new java.net.InetSocketAddress(host, port), 1300);
                            latency.put(p.id, (int) Math.max(1, (System.nanoTime() - started) / 1_000_000));
                            latencyFailed.remove(p.id);
                        } catch (Exception e) {
                            latency.remove(p.id);
                            latencyFailed.add(p.id);
                            synchronized (this) { packetProbeFailed++; }
                        }
                        SwingUtilities.invokeLater(this::repaint);
                    }));
                }
                for (java.util.concurrent.Future<?> task : tasks) { try { task.get(); } catch (Exception ignored) {} }
                if (!quiet) SwingUtilities.invokeLater(() -> toast("Проверка задержки завершена", false));
            } finally { pool.shutdownNow(); pingRunning.set(false); }
        }, "artisha-ping");
        t.setDaemon(true); t.start();
        return true;
    }

    /**
     * While connected a raw TCP handshake is not the VPN latency: the traffic route is inside
     * sing-box. Ask its Clash API to perform the same generate_204 URL test for each outbound.
     */
    private boolean startClashPing(boolean quiet) {
        if (!pingRunning.compareAndSet(false, true)) return false;
        pruneLatencyToCurrentProfiles();
        List<Models.Profile> profiles = store.data.allProfiles();
        if (profiles.isEmpty()) { pingRunning.set(false); if (!quiet) toast("Нет серверов для проверки", true); return false; }
        if (!quiet) toast("Проверяю задержку " + profiles.size() + " серверов…", false);
        packetProbeTotal = profiles.size(); packetProbeFailed = 0;
        Thread t = new Thread(() -> {
            List<Models.Profile> snapshot = new ArrayList<>(profiles);
            int threads = Math.min(16, Math.max(1, snapshot.size()));
            java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads, r -> {
                Thread worker = new Thread(r, "artisha-ping-clash-worker"); worker.setDaemon(true); return worker;
            });
            try {
                List<java.util.concurrent.Future<?>> tasks = new ArrayList<>();
                for (Models.Profile p : snapshot) {
                    tasks.add(pool.submit(() -> {
                        if (store.data.findProfile(p.id) == null) return;
                        if (engine.phase() != Engine.Phase.CONNECTED) return;
                        Integer ms = clashDelay(p.id);
                        if (ms != null) { latency.put(p.id, ms); latencyFailed.remove(p.id); } else { latency.remove(p.id); latencyFailed.add(p.id); synchronized (this) { packetProbeFailed++; } }
                        SwingUtilities.invokeLater(this::repaint);
                    }));
                }
                for (java.util.concurrent.Future<?> task : tasks) { try { task.get(); } catch (Exception ignored) {} }
                if (store.data.settings.autoSelectServer) refreshAutoSelectedProfile();
                if (!quiet) SwingUtilities.invokeLater(() -> toast("Проверка задержки завершена", false));
            } finally { pool.shutdownNow(); pingRunning.set(false); }
        }, "artisha-ping-clash");
        t.setDaemon(true); t.start();
        return true;
    }

    private Integer clashDelay(String profileId) {
        java.net.HttpURLConnection c = null;
        try {
            String enc = java.net.URLEncoder.encode(profileId, java.nio.charset.StandardCharsets.UTF_8);
            String target = java.net.URLEncoder.encode("https://www.gstatic.com/generate_204", java.nio.charset.StandardCharsets.UTF_8);
            c = (java.net.HttpURLConnection) new java.net.URL("http://127.0.0.1:" + engine.clashPort + "/proxies/" + enc + "/delay?timeout=3000&url=" + target).openConnection();
            c.setConnectTimeout(700); c.setReadTimeout(4200); c.setRequestProperty("Authorization", "Bearer artisha-desktop");
            if (c.getResponseCode() == 200) {
                String out = new String(c.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                int delay = Json.integer(Json.object(Json.parse(out)).get("delay"));
                if (delay > 0) return delay;
            }
        } catch (Exception ignored) {
        } finally { if (c != null) c.disconnect(); }
        return null;
    }

    /**
     * The local Clash API exposes the node the urltest group currently uses in its `now` field.
     * Auto-select no longer has its own list row, so this drives the real server name in the hero.
     */
    private void refreshAutoSelectedProfile() {
        if (!store.data.settings.autoSelectServer || engine.phase() != Engine.Phase.CONNECTED) return;
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL("http://127.0.0.1:" + engine.clashPort + "/proxies/auto").openConnection();
            c.setConnectTimeout(700); c.setReadTimeout(900);
            c.setRequestProperty("Authorization", "Bearer artisha-desktop");
            if (c.getResponseCode() == 200) {
                String out = new String(c.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                Map<String, Object> obj = Json.object(Json.parse(out));
                String chosen = Json.str(obj.get("now"));
                if (!chosen.isEmpty() && store.data.findProfile(chosen) != null && !chosen.equals(autoSelectedProfileId)) {
                    autoSelectedProfileId = chosen;
                    SwingUtilities.invokeLater(this::repaint);
                }
            }
        } catch (Exception ignored) {
        } finally { if (c != null) c.disconnect(); }
    }


    // ------------------------------------------------------------------ placeholder pages (replaced below)
    private Models.Subscription currentSubscription() {
        Models.Subscription cur = store.data.subscriptionOf(store.data.settings.selectedProfileId);
        if (cur != null) return cur;
        return store.data.subscriptions.isEmpty() ? null : store.data.subscriptions.get(0);
    }

    private String maskedUrl(String url) {
        if (url == null || url.length() < 8) return "локальный импорт";
        try { URI u = URI.create(url); return (u.getScheme() == null ? "https" : u.getScheme()) + "://" + (u.getHost() == null ? "••••" : u.getHost()) + "/••••"; }
        catch (Exception e) { return "https://••••"; }
    }

    private void paintHeaderButton(Graphics2D g, String text, int w, Runnable action) {
        int bw = 122, bx = w - RIGHT_MARGIN - WINDOW_CONTROLS_SPACE - bw, by = 36;
        boolean hover = isHover(bx, by, bw, 34);
        Ui.fillRound(g, bx, by, bw, 34, 14, hover ? Theme.alpha(Theme.ACCENT, 0.27f) : Theme.alpha(Theme.ACCENT, 0.14f));
        Ui.strokeRound(g, bx, by, bw, 34, 14, Theme.alpha(Theme.ACCENT, 0.38f), 1f);
        Ui.icon(g, "plus", bx + 12, by + 8, 17, Theme.ACCENT_SECONDARY, 1.8f);
        Ui.text(g, text, bx + 36, by + 8, Theme.semibold(11.5f), Theme.ACCENT_SECONDARY);
        addHotspot(bx, by, bw, 34, action);
    }

    /** Minimalist window chrome: three standalone glyphs, no capsule, border or native caption. */
    private void paintWindowControls(Graphics2D g) {
        int gx = getWidth() - WIN_GROUP_RIGHT - WIN_GROUP_W, gy = WIN_GROUP_TOP;
        int bw = 32, bh = 28, gap = 6, by = gy + 1;
        boolean maximized = isWindowMaximized(windowFrame());
        for (int i = 0; i < 3; i++) {
            int bx = gx + i * (bw + gap);
            boolean hover = isHover(bx, by, bw, bh);
            float cx = bx + bw / 2f, cy = by + bh / 2f;
            if (hover) {
                if (i == 2) Ui.fillRound(g, bx, by, bw, bh, 10, Theme.WINDOW_CLOSE_HOVER);
                else Ui.fillRound(g, bx, by, bw, bh, 10, Theme.alpha(Theme.ACCENT, 0.24f));
            }
            Color fg = hover ? Color.WHITE : (i == 2 ? Theme.WINDOW_GLYPH_CLOSE : Theme.WINDOW_GLYPH);
            if (i == 0) {
                g.setColor(fg);
                g.setStroke(new BasicStroke(1.45f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawLine(Math.round(cx - 5), Math.round(cy + 4), Math.round(cx + 5), Math.round(cy + 4));
                addHotspot(bx, by, bw, bh, this::minimizeWindow);
            } else if (i == 1) {
                g.setColor(fg);
                g.setStroke(new BasicStroke(1.35f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                if (maximized) {
                    g.drawRoundRect(Math.round(cx - 6), Math.round(cy - 3), 8, 8, 2, 2);
                    g.drawRoundRect(Math.round(cx - 3), Math.round(cy - 6), 8, 8, 2, 2);
                } else {
                    g.drawRoundRect(Math.round(cx - 4), Math.round(cy - 4), 9, 9, 2, 2);
                }
                addHotspot(bx, by, bw, bh, this::toggleWindowMaximize);
            } else {
                g.setColor(fg);
                g.setStroke(new BasicStroke(1.45f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawLine(Math.round(cx - 4), Math.round(cy - 4), Math.round(cx + 4), Math.round(cy + 4));
                g.drawLine(Math.round(cx + 4), Math.round(cy - 4), Math.round(cx - 4), Math.round(cy + 4));
                addHotspot(bx, by, bw, bh, this::closeWindowFromChrome);
            }
        }
    }

    private void paintLocations(Graphics2D g) {
        int w = getWidth(), h = getHeight();
        paintHeader(g, "Локации", "Все подписки, профили и серверы", false);
        paintHeaderButton(g, "Добавить", w, () -> { if (host != null) host.openImport(); });
        int x = MAIN_X, cw = w - MAIN_X - RIGHT_MARGIN;
        int sc = scrolls.getOrDefault(Page.LOCATIONS, 0);
        int subCount = store.data.subscriptions.size();
        int profileCount = store.data.allProfiles().size();
        if (subCount == 0) {
            clipScrolledContent(g, 112);
            int y = 112 - sc;
            Ui.fillRound(g, x, y, cw, 144, 26, Theme.SURFACE);
            Ui.strokeRound(g, x, y, cw, 144, 26, Theme.OUTLINE_SOFT, 1f);
            paintSectionLabel(g, "ПОДПИСКИ", x + 2, y);
            Ui.text(g, "Пока нет ни одной подписки", x + 18, y + 42, Theme.bold(17), Theme.TEXT_PRIMARY);
            Ui.text(g, "Вставьте ссылку https://, share-ссылку, sing-box / Xray JSON или WireGuard .conf.", x + 18, y + 72, Theme.regular(11), Theme.TEXT_SECONDARY);
            Ui.text(g, "Данные хранятся локально в " + store.dataDir.toString(), x + 18, y + 98, Theme.regular(9.8f), Theme.TEXT_TERTIARY);
            maxPageScroll = 0;
            scrolls.put(Page.LOCATIONS, 0);
            return;
        }
        // The catalogue counter is part of the fixed header; only subscription cards scroll.
        Ui.text(g, "ПОДПИСКИ · " + subCount + " · " + serversCountLabel(profileCount), x + 4, 114, Theme.semibold(9.5f), Theme.TEXT_TERTIARY);
        final int contentTop = 132;
        clipScrolledContent(g, contentTop);
        int y = 138 - sc;
        int rowH = 54, gap = 4;
        int visibleBottom = h - RIGHT_MARGIN;
        for (int si = 0; si < store.data.subscriptions.size(); si++) {
            Models.Subscription sub = store.data.subscriptions.get(si);
            String key = subscriptionKey(sub, si);
            int headH = 112;
            boolean headVisible = y + headH > contentTop && y < visibleBottom;
            if (headVisible) {
                paintCardBase(g, x, y, cw, headH, 22);
                Ui.text(g, Ui.elide(g, subscriptionGroupTitle(sub), Theme.bold(16), cw - 250), x + 18, y + 12, Theme.bold(16), Theme.TEXT_PRIMARY);
                String meta = serversCountLabel(sub.profiles.size()) + " · обновлено " + shortDate(sub.updatedAt);
                Ui.text(g, meta, x + 18, y + 42, Theme.regular(10.5f), Theme.TEXT_SECONDARY);
                String urlLine = sub.url == null ? "Локальный импорт" : maskedUrl(sub.url);
                Ui.text(g, urlLine + (sub.url == null ? "" : " · " + sub.url.length() + " символов"), x + 18, y + 62, Theme.regular(9.8f), Theme.TEXT_TERTIARY);
                String quota;
                if (sub.totalBytes > 0) {
                    long remain = Math.max(0, sub.totalBytes - sub.usedBytes);
                    quota = "Осталось " + formatBytes(remain) + " из " + formatBytes(sub.totalBytes) + (sub.expiresAt > 0 ? " · до " + shortDate(sub.expiresAt) : "");
                } else quota = sub.url == null ? "Локальный профиль не требует обновления" : "Квота не указана сервером подписки · интервал " + sub.updateIntervalHours + " ч";
                Ui.text(g, quota, x + 18, y + 82, Theme.medium(10.1f), sub.totalBytes > 0 ? Theme.ACCENT_SECONDARY : Theme.TEXT_TERTIARY);
                int delW = 82, delX = x + cw - 18 - delW, btnY = y + 12;
                boolean delHover = isHover(delX, btnY, delW, 30);
                Ui.fillRound(g, delX, btnY, delW, 30, 12, delHover ? Theme.alpha(Theme.DANGER, 0.20f) : Theme.alpha(Theme.DANGER, 0.10f));
                Ui.strokeRound(g, delX, btnY, delW, 30, 12, Theme.alpha(Theme.DANGER, 0.30f), 1f);
                Ui.textCentered(g, "Удалить", delX + delW / 2f, btnY + 8, Theme.semibold(9.6f), Theme.DANGER);
                final Models.Subscription subForDelete = sub;
                addScrolledHotspot(delX, btnY, delW, 30, () -> confirmRemoveSubscription(subForDelete));
                if (sub.url != null) {
                    int refW = 98, refX = delX - refW - 6;
                    boolean refHover = isHover(refX, btnY, refW, 30);
                    Ui.fillRound(g, refX, btnY, refW, 30, 12, refHover ? Theme.alpha(Theme.ACCENT, 0.24f) : Theme.alpha(Theme.ACCENT, 0.11f));
                    Ui.strokeRound(g, refX, btnY, refW, 30, 12, Theme.alpha(Theme.ACCENT, 0.36f), 1f);
                    Ui.icon(g, "refresh", refX + 10, btnY + 9, 13, Theme.ACCENT_SECONDARY, 1.6f);
                    Ui.text(g, "Обновить", refX + 28, btnY + 8, Theme.semibold(9.8f), Theme.ACCENT_SECONDARY);
                    final Models.Subscription subForRefresh = sub;
                    addScrolledHotspot(refX, btnY, refW, 30, () -> refreshSubscriptionAsync(subForRefresh));
                }
                homeGroupHeaderBounds.put(key, new Rectangle(x, y, cw, headH));
            }
            y += headH;
            if (sub.profiles.isEmpty()) {
                if (y + 30 > contentTop && y < visibleBottom) Ui.text(g, "В этой подписке не осталось профилей", x + 18, y + 2, Theme.regular(10.3f), Theme.TEXT_TERTIARY);
                y += 30;
            } else {
                for (Models.Profile p : sub.profiles) {
                    if (y + rowH > contentTop && y < visibleBottom) {
                        paintServerRow(g, x, y, cw, rowH, false, p, !store.data.settings.autoSelectServer && p.id.equals(store.data.settings.selectedProfileId));
                        final Models.Profile target = p;
                        addScrolledHotspot(x, y, cw, rowH, () -> selectProfile(target.id));
                        homeProfileRowBounds.put(p.id, new Rectangle(x, y, cw, rowH));
                    }
                    y += rowH + gap;
                }
            }
            y += 14;
        }
        int contentBottom = y + 12;
        maxPageScroll = Math.max(0, (contentBottom + sc) - (h - RIGHT_MARGIN));
        scrolls.put(Page.LOCATIONS, clamp(sc, 0, maxPageScroll));
    }

    private void refreshSubscriptionAsync(Models.Subscription sub) {
        if (sub.url == null) { toast("Это локальный импорт — обновлять нечего", false); return; }
        toast("Обновляю подписку «" + sub.title + "»…", false);
        Thread t = new Thread(() -> {
            try {
                ImportService.Downloaded d = ImportService.download(sub.url);
                List<Models.Profile> fresh = CoreService.parseText(d.text, sub.id);
                if (sub.hiddenProfileIds != null) fresh.removeIf(p -> sub.hiddenProfileIds.contains(p.id));
                Models.RemoteMeta meta = CoreService.parseRemoteMetadata(d.userinfo, d.updateInterval);
                sub.profiles = fresh;
                pruneLatencyToCurrentProfiles();
                sub.usedBytes = meta.usedBytes; sub.totalBytes = meta.totalBytes; sub.expiresAt = meta.expiresAt; sub.updateIntervalHours = meta.updateIntervalHours;
                sub.updatedAt = System.currentTimeMillis();
                if (store.data.findProfile(store.data.settings.selectedProfileId) == null) store.data.settings.selectedProfileId = fresh.isEmpty() ? "" : fresh.get(0).id;
                store.save();
                store.addLog(1, "Подписка обновлена: " + sub.title + " · " + fresh.size() + " профилей");
                SwingUtilities.invokeLater(() -> { toast("Подписка обновлена: " + fresh.size() + " профилей", false); repaint(); });
                if (engine.isActive()) engine.reconnectAsync();
            } catch (Exception e) {
                String message = e.getMessage() == null ? e.toString() : e.getMessage();
                if (message.contains("HTTP 404")) message += ". Ссылка устарела: получите новую в личном кабинете провайдера и добавьте её заново";
                final String shown = message;
                SwingUtilities.invokeLater(() -> { toast("Не удалось обновить подписку: " + shown, true); repaint(); });
            }
        }, "artisha-refresh");
        t.setDaemon(true); t.start();
    }

    private void confirmRemoveSubscription(Models.Subscription sub) {
        int answer = javax.swing.JOptionPane.showConfirmDialog(this, "Удалить подписку «" + sub.title + "» и её профили?", "Artisha Connect", javax.swing.JOptionPane.YES_NO_OPTION, javax.swing.JOptionPane.WARNING_MESSAGE);
        if (answer != javax.swing.JOptionPane.YES_OPTION) return;
        boolean active = engine.isActive();
        store.removeSubscription(sub.id);
        pruneLatencyToCurrentProfiles();
        store.addLog(1, "Подписка удалена: " + sub.title);
        if (active) engine.disconnectAsync();
        scrolls.put(Page.LOCATIONS, 0);
        repaint();
    }
    /** Finds the profile row whose bounds contain the point on HOME or LOCATIONS. */
    private Models.Profile contextProfileAt(Point p) {
        if (p == null) return null;
        for (Map.Entry<String, Rectangle> entry : homeProfileRowBounds.entrySet()) {
            Rectangle bounds = entry.getValue();
            if (bounds != null && bounds.contains(p)) {
                Models.Profile profile = store.data.findProfile(entry.getKey());
                if (profile != null) return profile;
            }
        }
        return null;
    }

    private Models.Subscription subscriptionForKey(String key) {
        for (int i = 0; i < store.data.subscriptions.size(); i++) {
            Models.Subscription sub = store.data.subscriptions.get(i);
            if (subscriptionKey(sub, i).equals(key)) return sub;
        }
        return null;
    }

    /** Right-click on a HOME/LOCATIONS profile row or subscription header opens its menu. */
    private boolean showContextMenu(MouseEvent e) {
        if (e == null || !e.isPopupTrigger() || (page != Page.HOME && page != Page.LOCATIONS)) return false;
        Point point = e.getPoint();
        Models.Profile profile = contextProfileAt(point);
        if (profile != null) {
            javax.swing.JPopupMenu menu = new javax.swing.JPopupMenu();
            menu.setLightWeightPopupEnabled(false);
            javax.swing.JMenuItem delete = new javax.swing.JMenuItem("Удалить профиль «" + profile.name + "»…");
            delete.addActionListener(ev -> confirmRemoveProfile(profile.id));
            menu.add(delete);
            menu.show(this, e.getX(), e.getY());
            return true;
        }
        for (Map.Entry<String, Rectangle> entry : homeGroupHeaderBounds.entrySet()) {
            Rectangle bounds = entry.getValue();
            if (bounds == null || !bounds.contains(point)) continue;
            Models.Subscription sub = subscriptionForKey(entry.getKey());
            if (sub == null) continue;
            javax.swing.JPopupMenu menu = new javax.swing.JPopupMenu();
            menu.setLightWeightPopupEnabled(false);
            javax.swing.JMenuItem delete = new javax.swing.JMenuItem("Удалить подписку «" + subscriptionGroupTitle(sub) + "»…");
            delete.addActionListener(ev -> confirmRemoveSubscription(sub));
            menu.add(delete);
            menu.show(this, e.getX(), e.getY());
            return true;
        }
        return false;
    }

    String contextProfileIdAtForTest(int x, int y) {
        Models.Profile p = contextProfileAt(new Point(x, y));
        return p == null ? null : p.id;
    }

    String contextSubscriptionIdAtForTest(int x, int y) {
        Point point = new Point(x, y);
        for (Map.Entry<String, Rectangle> entry : homeGroupHeaderBounds.entrySet()) {
            if (entry.getValue() != null && entry.getValue().contains(point)) {
                Models.Subscription sub = subscriptionForKey(entry.getKey());
                if (sub != null) return sub.id;
            }
        }
        return null;
    }

    private void confirmRemoveProfile(String profileId) {
        Models.Profile profile = store.data.findProfile(profileId);
        if (profile == null) return;
        Models.Subscription owner = store.data.subscriptionOf(profileId);
        String ownerTitle = owner == null ? "подписка" : subscriptionGroupTitle(owner);
        int answer = javax.swing.JOptionPane.showConfirmDialog(this,
                "Удалить профиль «" + profile.name + "» из «" + ownerTitle + "»?\n" +
                        "Он не вернётся после обновления подписки. Остальные профили останутся.",
                "Artisha Connect", javax.swing.JOptionPane.YES_NO_OPTION, javax.swing.JOptionPane.WARNING_MESSAGE);
        if (answer != javax.swing.JOptionPane.YES_OPTION) return;
        boolean active = engine.isActive();
        if (!store.removeProfile(profileId)) return;
        pruneLatencyToCurrentProfiles();
        store.addLog(1, "Профиль удалён: " + profile.name + " · " + ownerTitle);
        if (active) {
            if (store.data.selectedProfile() == null) engine.disconnectAsync(); else engine.reconnectAsync();
        }
        repaint();
        toast("Профиль удалён: " + profile.name, false);
    }

    private void paintSectionLabel(Graphics2D g, String text, int x, int y) {
        Ui.text(g, text, x + 18, y + 13, Theme.semibold(9.4f), Theme.TEXT_TERTIARY);
    }

    private void paintToggleRow(Graphics2D g, int x, int y, int w, String title, String subtitle, boolean on, boolean enabled, Runnable action) {
        boolean hover = enabled && isHover(x, y, w, 58);
        if (hover) Ui.fillRound(g, x, y, w, 58, 14, Theme.alpha(Theme.SURFACE_HIGH, 0.45f));
        if (enabled) Ui.toggle(g, x + w - 60, y + 28, on, Theme.ACCENT, Theme.SURFACE_HIGH, Color.WHITE);
        else { Ui.fillRound(g, x + w - 60, y + 16, 42, 24, 12, Theme.alpha(Theme.SURFACE_HIGH, 0.55f)); g.setColor(Theme.TEXT_TERTIARY); g.fill(new Ellipse2D.Float(x + w - 60 + 4, y + 20, 16, 16)); }
        // Keep the hover frame's left edge outside the label. Text at x+2 touched the rounded
        // highlight border on hover, which looked like the frame was cutting into the letters.
        int textX = x + 18;
        int textW = Math.max(40, w - 96);
        Ui.text(g, Ui.elide(g, title, Theme.semibold(12.8f), textW), textX, y + 6, Theme.semibold(12.8f), enabled ? Theme.TEXT_PRIMARY : Theme.TEXT_TERTIARY);
        Ui.text(g, Ui.elide(g, subtitle, Theme.regular(10.3f), textW), textX, y + 29, Theme.regular(10.3f), Theme.TEXT_TERTIARY);
        if (enabled) addScrolledHotspot(x, y, w, 58, action);
    }

    private void afterRoutingChange() {
        store.save();
        if (engine.isActive()) engine.reconnectAsync();
        repaint();
    }

    private void paintProtection(Graphics2D g) {
        int w = getWidth(), h = getHeight();
        paintHeader(g, "Защита", "Маршрутизация и поведение подключения", false);
        clipScrolledContent(g, 112);
        int x = MAIN_X, cw = w - MAIN_X - RIGHT_MARGIN;
        int sc = scrolls.getOrDefault(Page.PROTECTION, 0);
        int top = 112 - sc;
        Models.Settings s = store.data.settings;

        Ui.fillRound(g, x, top, cw, 236, 26, Theme.SURFACE);
        Ui.strokeRound(g, x, top, cw, 236, 26, Theme.OUTLINE_SOFT, 1f);
        paintSectionLabel(g, "МАРШРУТИЗАЦИЯ", x + 2, top);
        Ui.text(g, "Режим маршрутизации", x + 18, top + 42, Theme.bold(15), Theme.TEXT_PRIMARY);
        Ui.text(g, "Умная — РФ напрямую, остальное через прокси. Глобальная — весь трафик через прокси.", x + 18, top + 68, Theme.regular(10.4f), Theme.TEXT_SECONDARY);
        int segW = 112, segX = x + cw - 18 - (segW * 2 + 6), segY = top + 38;
        for (int i = 0; i < 2; i++) {
            boolean active = (i == 0 && !"GLOBAL".equals(s.routingMode)) || (i == 1 && "GLOBAL".equals(s.routingMode));
            int bx = segX + i * (segW + 6);
            Ui.fillRound(g, bx, segY, segW, 36, 13, active ? Theme.alpha(Theme.ACCENT, 0.22f) : Theme.SURFACE_ELEVATED);
            Ui.strokeRound(g, bx, segY, segW, 36, 13, active ? Theme.alpha(Theme.ACCENT_SECONDARY, 0.55f) : Theme.OUTLINE_SOFT, 1f);
            Ui.textCentered(g, i == 0 ? "Умная" : "Глобальная", bx + segW / 2f, segY + 9, active ? Theme.bold(11.6f) : Theme.medium(11.6f), active ? Theme.TEXT_PRIMARY : Theme.TEXT_SECONDARY);
            final String mode = i == 0 ? "SMART" : "GLOBAL";
            addScrolledHotspot(bx, segY, segW, 36, () -> { store.data.settings.routingMode = mode; afterRoutingChange(); });
        }
        g.setColor(Theme.OUTLINE_SOFT); g.drawLine(x + 18, top + 98, x + cw - 18, top + 98);
        paintToggleRow(g, x + 18, top + 104, cw - 36, "Обходить российские ресурсы напрямую", "Домены и IP РФ идут мимо прокси · только в умном режиме", s.bypassRu, true, () -> { store.data.settings.bypassRu = !s.bypassRu; afterRoutingChange(); });
        paintToggleRow(g, x + 18, top + 162, cw - 36, "Блокировать рекламу", "Локальный rule-set geosite-ads · только в умном режиме", s.blockAds, true, () -> { store.data.settings.blockAds = !s.blockAds; afterRoutingChange(); });

        int cy = top + 252;
        Ui.fillRound(g, x, cy, cw, 226, 26, Theme.SURFACE);
        Ui.strokeRound(g, x, cy, cw, 284, 26, Theme.OUTLINE_SOFT, 1f);
        paintSectionLabel(g, "ПОДКЛЮЧЕНИЕ", x + 2, cy);
        Ui.text(g, "Режим подключения", x + 18, cy + 38, Theme.bold(15), Theme.TEXT_PRIMARY);
        Ui.text(g, "TUN — весь трафик ПК (TCP + UDP): Discord screen share, игры, QUIC. Системный прокси — только приложения, использующие системный прокси.", x + 18, cy + 64, Theme.regular(10.2f), Theme.TEXT_SECONDARY);
        int modeW = 204, modeY = cy + 90;
        for (int i = 0; i < 2; i++) {
            boolean active = (i == 0 && !"TUN".equals(s.connectionMode)) || (i == 1 && "TUN".equals(s.connectionMode));
            int bx = x + 18 + i * (modeW + 8);
            Ui.fillRound(g, bx, modeY, modeW, 38, 13, active ? Theme.alpha(Theme.ACCENT, 0.22f) : Theme.SURFACE_ELEVATED);
            Ui.strokeRound(g, bx, modeY, modeW, 38, 13, active ? Theme.alpha(Theme.ACCENT_SECONDARY, 0.55f) : Theme.OUTLINE_SOFT, 1f);
            String label = i == 0 ? "Системный прокси" : (Platform.isWindows() ? "TUN (VPN) · Wintun" : "TUN (VPN)");
            Ui.icon(g, i == 0 ? "globe" : "shield", bx + 12, modeY + 10, 17, active ? Theme.ACCENT_SECONDARY : Theme.TEXT_SECONDARY, 1.7f);
            Ui.text(g, label, bx + 36, modeY + 11, active ? Theme.bold(11.4f) : Theme.medium(11.4f), active ? Theme.TEXT_PRIMARY : Theme.TEXT_SECONDARY);
            final String mode = i == 0 ? "PROXY" : "TUN";
            addScrolledHotspot(bx, modeY, modeW, 38, () -> selectConnectionMode(mode));
        }
        g.setColor(Theme.OUTLINE_SOFT); g.drawLine(x + 18, cy + 142, x + cw - 18, cy + 142);
        paintToggleRow(g, x + 18, cy + 146, cw - 36, "Автоподключение при запуске", "Запускать выбранный режим (TUN или системный прокси) при старте приложения", s.autoConnect, true, () -> { store.data.settings.autoConnect = !s.autoConnect; store.save(); repaint(); });

        int sy = cy + 242;
        Ui.fillRound(g, x, sy, cw, 162, 26, Theme.SURFACE);
        Ui.strokeRound(g, x, sy, cw, 162, 26, Theme.OUTLINE_SOFT, 1f);
        paintSectionLabel(g, "СИСТЕМА", x + 2, sy);
        Ui.text(g, "Режим подключения", x + 18, sy + 40, Theme.semibold(12.5f), Theme.TEXT_PRIMARY);
        Ui.textRight(g, "TUN".equals(s.connectionMode) ? (Platform.isWindows() ? "TUN (VPN) · Wintun" : "TUN (VPN)") : (Platform.isWindows() ? "Системный прокси Windows" : "Системный прокси"), x + cw - 18, sy + 40, Theme.medium(12), Theme.ACCENT_SECONDARY);
        Ui.text(g, "Драйвер / права", x + 18, sy + 67, Theme.semibold(12.5f), Theme.TEXT_PRIMARY);
        Ui.textRight(g, Platform.isWindows() ? (Engine.isElevated() ? "Wintun · администратор" : "Wintun · нужен запуск от администратора") : (Engine.isElevated() ? "TUN · root" : "TUN · нужен запуск через sudo"), x + cw - 18, sy + 67, Theme.medium(12), Engine.isElevated() ? Theme.CONNECTED : Theme.WARNING);
        Ui.text(g, "DNS через прокси", x + 18, sy + 94, Theme.semibold(12.5f), Theme.TEXT_PRIMARY);
        Ui.textRight(g, "DoH 1.1.1.1 · bootstrap напрямую", x + cw - 18, sy + 94, Theme.medium(12), Theme.TEXT_SECONDARY);
        Ui.text(g, "Kill switch в Beta не реализован. TUN направляет через туннель весь трафик, включая игры и службы; для него нужны права администратора (root).", x + 18, sy + 116, Theme.regular(9.5f), Theme.TEXT_TERTIARY);
        Ui.text(g, "Системный прокси работает без них, но только для приложений, использующих системный прокси.", x + 18, sy + 132, Theme.regular(9.5f), Theme.TEXT_TERTIARY);

        int py = sy + 178;
        paintCardBase(g, x, py, cw, 72, 22);
        paintLinkRow(g, x + 10, py + 10, cw - 20, 52, "apps", "Правила процессов", "Выбрать активные приложения или добавить процесс вручную · напрямую / по маршруту", "Настроить", () -> setPage(Page.PROCESSES));

        int bottom = py + 72 + 20;
        maxPageScroll = Math.max(0, (bottom + sc) - (h - RIGHT_MARGIN));
        int clamped = clamp(sc, 0, maxPageScroll);
        if (clamped != sc) scrolls.put(Page.PROTECTION, clamped);
    }

    private void selectConnectionMode(String mode) {
        if (mode == null) return;
        if (mode.equalsIgnoreCase(store.data.settings.connectionMode)) return;
        if ("TUN".equals(mode) && !Engine.isElevated() && Platform.isLinux()) {
            int ans = javax.swing.JOptionPane.showConfirmDialog(this,
                "TUN-режим направляет весь трафик компьютера через VPN-интерфейс и требует прав root.\n\nОткрыть системное окно запроса пароля sudo и перезапустить Artisha Connect с TUN-режимом?",
                "Artisha Connect · TUN-режим", javax.swing.JOptionPane.YES_NO_OPTION, javax.swing.JOptionPane.WARNING_MESSAGE);
            if (ans == javax.swing.JOptionPane.YES_OPTION) {
                store.data.settings.connectionMode = "TUN";
                store.save();
                if (relaunchElevated()) {
                    SingleInstance.close();
                    if (host != null) host.exit(); else System.exit(0);
                } else {
                    store.data.settings.connectionMode = "PROXY";
                    store.save();
                    repaint();
                    toast("Не удалось запросить права root: " + LinuxElevation.lastError(), true);
                }
            } else {
                toast("TUN-режим требует прав root — оставлен системный прокси", true);
            }
            return;
        }
        // On Windows the client is launched elevated through its requireAdministrator manifest.
        // Save exactly what the user selected; if TUN cannot connect, leave the choice alone and
        // let them switch to the system proxy manually. Do not offer a restart prompt here.
        store.data.settings.connectionMode = "TUN".equals(mode) ? "TUN" : "PROXY";
        afterRoutingChange();
        toast("Режим подключения: " + ("TUN".equals(mode) ? (Platform.isWindows() ? "TUN (VPN) через Wintun" : "TUN (VPN)") : "системный прокси"), false);
    }

    private boolean relaunchElevated() {
        if (Platform.isLinux()) {
            boolean ok = LinuxElevation.relaunch();
            if (ok) store.addLog(1, "Запрошен перезапуск с правами root (pkexec/sudo) — ожидайте системное окно ввода пароля");
            return ok;
        }
        try {
            String exe = System.getProperty("jpackage.app-path", "").trim();
            if (exe.isEmpty()) exe = ProcessHandle.current().info().command().orElse("");
            String lower = exe.toLowerCase(Locale.ROOT);
            if (exe.isEmpty() || lower.endsWith("java.exe") || lower.endsWith("javaw.exe")) {
                toast("Перезапустите Artisha Connect от имени администратора (правый клик → «Запуск от имени администратора»)", true);
                return false;
            }
            String ps = "Start-Process -FilePath '" + exe.replace("'", "''") + "' -Verb RunAs";
            new ProcessBuilder("powershell.exe", "-NoProfile", "-Command", ps).start();
            return true;
        } catch (Exception e) {
            toast("Не удалось запросить права администратора: " + e.getMessage(), true);
            return false;
        }
    }

    private void refreshProcesses() {
        if (processesScanning) return;
        processesScanning = true;
        new Thread(() -> {
            java.util.TreeSet<String> names = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            try {
                ProcessHandle.allProcesses().forEach(ph -> {
                    try {
                        String cmd = ph.info().command().orElse("");
                        if (cmd.isEmpty()) return;
                        int slash = Math.max(cmd.lastIndexOf('\\'), cmd.lastIndexOf('/'));
                        String name = (slash >= 0 ? cmd.substring(slash + 1) : cmd).trim().toLowerCase(Locale.ROOT);
                        if (Platform.isWindows()) {
                            if (name.endsWith(".exe") && !name.equals("artisha connect.exe") && !name.equals("java.exe") && !name.equals("javaw.exe")) names.add(name);
                        } else if (!name.isEmpty() && !name.equals("java") && !name.equals("sing-box") && !name.startsWith("artishaconnect")) names.add(name);
                    } catch (Exception ignored) {}
                });
            } catch (Exception ignored) {}
            synchronized (activeProcesses) {
                activeProcesses.clear();
                activeProcesses.addAll(names);
            }
            processesRefreshedAt = System.currentTimeMillis();
            processesScanning = false;
            SwingUtilities.invokeLater(() -> { toast("Найдено активных процессов: " + activeProcesses.size(), false); repaint(); });
        }, "artisha-process-scan").start();
    }

    private static String normalizeProcessName(String raw) {
        String name = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        name = name.replace("\\", "/");
        int slash = name.lastIndexOf('/');
        if (slash >= 0) name = name.substring(slash + 1);
        if (name.isEmpty()) return "";
        if (Platform.isWindows() && !name.endsWith(".exe")) name = name + ".exe";
        return name;
    }

    private void manualAddProcess() {
        String sample = Platform.isWindows() ? "roblox.exe" : "firefox";
        String raw = (String) javax.swing.JOptionPane.showInputDialog(this,
            "Имя процесса (например, " + sample + "):", "Artisha Connect · Добавить процесс", javax.swing.JOptionPane.QUESTION_MESSAGE, null, null, sample);
        if (raw == null) return;
        String name = normalizeProcessName(raw);
        if (name.isEmpty() || (Platform.isWindows() && name.length() < 5)) { toast("Введите имя процесса, например " + sample, true); return; }
        String[] options = {"По маршруту", "Напрямую", "Отмена"};
        int choice = javax.swing.JOptionPane.showOptionDialog(this,
            "Как пускать " + name + "?",
            "Artisha Connect · Правило процесса",
            javax.swing.JOptionPane.DEFAULT_OPTION, javax.swing.JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
        if (choice == 0) setProcessRule(name, "proxy");
        else if (choice == 1) setProcessRule(name, "direct");
    }

    private void setProcessRule(String rawName, String action) {
        String name = normalizeProcessName(rawName);
        if (name.isEmpty()) return;
        Models.Settings s = store.data.settings;
        if ("remove".equals(action) || action.equals(s.processRules.get(name))) s.processRules.remove(name);
        else if ("proxy".equals(action) || "direct".equals(action)) s.processRules.put(name, action);
        store.save();
        store.addLog(1, "Правило процесса " + name + ": " + (s.processRules.containsKey(name) ? ("proxy".equals(s.processRules.get(name)) ? "по маршруту" : "напрямую") : "снято"));
        toast(name + ": " + (s.processRules.containsKey(name) ? ("proxy".equals(s.processRules.get(name)) ? "по маршруту" : "напрямую") : "правило снято"), false);
        afterRoutingChange();
    }

    private void manualAddSiteRule() {
        String raw = (String) javax.swing.JOptionPane.showInputDialog(this,
                "Домен или ссылка (например, example.com или https://site.ru/page):",
                "Artisha Connect · Добавить сайт", javax.swing.JOptionPane.QUESTION_MESSAGE, null, null, "");
        if (raw == null || raw.trim().isEmpty()) return;
        String site = SiteRules.normalizeSite(raw);
        if (site.isEmpty()) { toast("Введите корректный домен или ссылку, например example.com", true); return; }
        String[] options = {"По маршруту", "Напрямую", "Отмена"};
        int choice = javax.swing.JOptionPane.showOptionDialog(this,
                "Как пускать " + site + "?\nПравило действует на сайт и его поддомены.",
                "Artisha Connect · Правило сайта", javax.swing.JOptionPane.DEFAULT_OPTION,
                javax.swing.JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
        if (choice == 0) applySiteRule(site, "proxy", false);
        else if (choice == 1) applySiteRule(site, "direct", false);
    }

    private void applySiteRule(String rawSite, String action, boolean toggle) {
        String site = SiteRules.normalizeSite(rawSite);
        if (site.isEmpty()) return;
        Models.Settings s = store.data.settings;
        if ("remove".equals(action) || (toggle && action.equals(s.siteRules.get(site)))) s.siteRules.remove(site);
        else if ("proxy".equals(action) || "direct".equals(action)) s.siteRules.put(site, action);
        store.save();
        String state = s.siteRules.containsKey(site)
                ? ("proxy".equals(s.siteRules.get(site)) ? "по маршруту" : "напрямую") : "снято";
        store.addLog(1, "Правило сайта " + site + ": " + state);
        toast(site + ": " + state, false);
        afterRoutingChange();
    }

    private void paintProcesses(Graphics2D g) {
        int w = getWidth(), h = getHeight();
        paintHeader(g, "Процессы", "Приложения и сайты: что идёт напрямую, а что по маршруту", false);
        paintHeaderButton(g, "Добавить", w, this::manualAddProcess);
        clipScrolledContent(g, 112);
        int x = MAIN_X, cw = w - MAIN_X - RIGHT_MARGIN;
        int sc = scrolls.getOrDefault(Page.PROCESSES, 0);
        int y = 112 - sc;
        Models.Settings s = store.data.settings;
        Ui.fillRound(g, x, y, cw, 104, 24, Theme.SURFACE);
        Ui.strokeRound(g, x, y, cw, 104, 24, Theme.OUTLINE_SOFT, 1f);
        Ui.icon(g, "apps", x + 18, y + 18, 22, Theme.ACCENT_SECONDARY, 1.7f);
        Ui.text(g, "Правила по процессам", x + 50, y + 14, Theme.bold(14), Theme.TEXT_PRIMARY);
        Ui.text(g, "Действуют для трафика, который проходит через sing-box. Полный per-app bypass работает в TUN-режиме;", x + 50, y + 39, Theme.regular(10.2f), Theme.TEXT_SECONDARY);
        Ui.text(g, "в режиме системного прокси — только трафик, отправленный в прокси ОС. Правила применяются при подключении.", x + 50, y + 56, Theme.regular(10.2f), Theme.TEXT_SECONDARY);
        String modeText = "TUN".equals(s.connectionMode) ? "Текущий режим: TUN (VPN)" : "Текущий режим: системный прокси";
        Ui.pill(g, modeText, x + 50, y + 84, Theme.medium(9.4f), "TUN".equals(s.connectionMode) ? Theme.CONNECTED : Theme.TEXT_SECONDARY, Theme.SURFACE_HIGH);
        y += 120;

        int ruleRows = Math.max(1, s.processRules.size());
        int rulesH = 42 + 44 + ruleRows * 40;
        Ui.fillRound(g, x, y, cw, rulesH, 24, Theme.SURFACE);
        Ui.strokeRound(g, x, y, cw, rulesH, 24, Theme.OUTLINE_SOFT, 1f);
        paintSectionLabel(g, "НАЗНАЧЕННЫЕ ПРАВИЛА · " + s.processRules.size(), x + 2, y);
        int ry = y + 38;
        if (s.processRules.isEmpty()) {
            Ui.text(g, "Правил пока нет — все процессы идут по общему маршруту (умному или глобальному).", x + 20, ry + 8, Theme.regular(11.2f), Theme.TEXT_SECONDARY);
            ry += 44;
        } else {
            for (Map.Entry<String, String> e : new ArrayList<>(s.processRules.entrySet())) {
                boolean isProxy = "proxy".equals(e.getValue());
                Ui.fillRound(g, x + 14, ry, cw - 28, 36, 11, Theme.SURFACE_ELEVATED);
                Ui.icon(g, isProxy ? "shield" : "download", x + 26, ry + 10, 16, isProxy ? Theme.ACCENT_SECONDARY : Theme.CONNECTED, 1.7f);
                Ui.text(g, e.getKey(), x + 52, ry + 9, Theme.semibold(11.8f), Theme.TEXT_PRIMARY);
                int pw = 112; int px = x + cw - 28 - pw - 42;
                Ui.fillRound(g, px, ry + 6, pw, 24, 12, Theme.alpha(isProxy ? Theme.ACCENT : Theme.CONNECTED, 0.14f));
                Ui.textCentered(g, isProxy ? "По маршруту" : "Напрямую", px + pw / 2f, ry + 11, Theme.semibold(9.8f), isProxy ? Theme.ACCENT_SECONDARY : Theme.CONNECTED);
                Ui.icon(g, "close", x + cw - 52, ry + 11, 14, Theme.TEXT_TERTIARY, 1.7f);
                final String name = e.getKey();
                addScrolledHotspot(px, ry + 6, pw, 24, () -> setProcessRule(name, isProxy ? "direct" : "proxy"));
                addScrolledHotspot(x + cw - 62, ry + 4, 38, 28, () -> setProcessRule(name, "remove"));
                ry += 40;
            }
        }
        y += rulesH + 16;

        int siteRows = Math.max(1, s.siteRules.size());
        int siteH = 42 + 44 + siteRows * 40;
        Ui.fillRound(g, x, y, cw, siteH, 24, Theme.SURFACE);
        Ui.strokeRound(g, x, y, cw, siteH, 24, Theme.OUTLINE_SOFT, 1f);
        paintSectionLabel(g, "ПРАВИЛА ДЛЯ САЙТОВ · " + s.siteRules.size(), x + 2, y);
        int addSiteW = 126, addSiteX = x + cw - 18 - addSiteW, addSiteY = y + 5;
        Ui.fillRound(g, addSiteX, addSiteY, addSiteW, 28, 11, isHover(addSiteX, addSiteY, addSiteW, 28) ? Theme.SURFACE_HIGH : Theme.alpha(Theme.SURFACE_HIGH, 0.6f));
        Ui.icon(g, "plus", addSiteX + 10, addSiteY + 7, 14, Theme.ACCENT_SECONDARY, 1.7f);
        Ui.text(g, "Добавить сайт", addSiteX + 29, addSiteY + 8, Theme.semibold(10), Theme.ACCENT_SECONDARY);
        addScrolledHotspot(addSiteX, addSiteY, addSiteW, 28, this::manualAddSiteRule);
        int sry = y + 38;
        if (s.siteRules.isEmpty()) {
            Ui.text(g, "Правил для сайтов пока нет — сайты идут по общему маршруту (умному или глобальному).", x + 20, sry + 8, Theme.regular(11.2f), Theme.TEXT_SECONDARY);
            sry += 44;
        } else {
            for (Map.Entry<String, String> e : new ArrayList<>(s.siteRules.entrySet())) {
                boolean isProxy = "proxy".equals(e.getValue());
                Ui.fillRound(g, x + 14, sry, cw - 28, 36, 11, Theme.SURFACE_ELEVATED);
                Ui.icon(g, "globe", x + 27, sry + 10, 16, isProxy ? Theme.ACCENT_SECONDARY : Theme.CONNECTED, 1.7f);
                int pw = 112; int px = x + cw - 28 - pw - 42;
                Ui.text(g, Ui.elide(g, e.getKey(), Theme.semibold(11.8f), Math.max(80, cw - pw - 130)), x + 52, sry + 9, Theme.semibold(11.8f), Theme.TEXT_PRIMARY);
                Ui.fillRound(g, px, sry + 6, pw, 24, 12, Theme.alpha(isProxy ? Theme.ACCENT : Theme.CONNECTED, 0.14f));
                Ui.textCentered(g, isProxy ? "По маршруту" : "Напрямую", px + pw / 2f, sry + 11, Theme.semibold(9.8f), isProxy ? Theme.ACCENT_SECONDARY : Theme.CONNECTED);
                Ui.icon(g, "close", x + cw - 52, sry + 11, 14, Theme.TEXT_TERTIARY, 1.7f);
                final String site = e.getKey();
                addScrolledHotspot(px, sry + 6, pw, 24, () -> applySiteRule(site, isProxy ? "direct" : "proxy", true));
                addScrolledHotspot(x + cw - 62, sry + 4, 38, 28, () -> applySiteRule(site, "remove", false));
                sry += 40;
            }
        }
        y += siteH + 16;

        List<String> snapshot;
        synchronized (activeProcesses) { snapshot = new ArrayList<>(activeProcesses); }
        int procRows = Math.max(3, snapshot.size());
        int procH = 48 + procRows * 44 + 10;
        Ui.fillRound(g, x, y, cw, procH, 24, Theme.SURFACE);
        Ui.strokeRound(g, x, y, cw, procH, 24, Theme.OUTLINE_SOFT, 1f);
        paintSectionLabel(g, "АКТИВНЫЕ ПРОЦЕССЫ · " + snapshot.size(), x + 2, y);
        int refreshW = 102, refreshX = x + cw - 18 - refreshW; int refreshY = y + 5;
        Ui.fillRound(g, refreshX, refreshY, refreshW, 28, 11, isHover(refreshX, refreshY, refreshW, 28) ? Theme.SURFACE_HIGH : Theme.alpha(Theme.SURFACE_HIGH, 0.6f));
        Ui.icon(g, "refresh", refreshX + 10, refreshY + 7, 14, Theme.ACCENT_SECONDARY, 1.7f);
        Ui.text(g, processesScanning ? "Сканирую…" : "Обновить", refreshX + 29, refreshY + 8, Theme.semibold(10), Theme.ACCENT_SECONDARY);
        addScrolledHotspot(refreshX, refreshY, refreshW, 28, this::refreshProcesses);
        int py = y + 46;
        if (snapshot.isEmpty()) {
            Ui.text(g, processesScanning ? "Сканирую запущенные процессы…" : "Нажмите «Обновить», чтобы увидеть активные процессы.", x + 20, py + 14, Theme.regular(11.2f), Theme.TEXT_SECONDARY);
        } else {
            for (int i = 0; i < snapshot.size(); i++) {
                String name = snapshot.get(i);
                String rule = s.processRules.get(name);
                boolean rowSelected = name.equalsIgnoreCase(selectedProcessName);
                boolean rowHover = isHover(x + 8, py + 2, cw - 16, 38);
                if (rowSelected) {
                    Ui.fillRound(g, x + 8, py + 2, cw - 16, 38, 10, Theme.alpha(Theme.ACCENT, 0.10f));
                    Ui.strokeRound(g, x + 8, py + 2, cw - 16, 38, 10, Theme.alpha(Theme.ACCENT, 0.36f), 1f);
                } else if (rowHover) {
                    Ui.fillRound(g, x + 8, py + 2, cw - 16, 38, 10, Theme.alpha(Theme.SURFACE_HIGH, 0.78f));
                }
                Ui.text(g, name, x + 20, py + 11, Theme.semibold(11.6f), Theme.TEXT_PRIMARY);
                addScrolledHotspot(x + 8, py + 2, cw - 16, 38, () -> { selectedProcessName = name; repaint(); });
                int bw = 116, gap = 6, bx2 = x + cw - 20 - bw * 2 - gap;
                boolean directActive = "direct".equals(rule), proxyActive = "proxy".equals(rule);
                for (int k = 0; k < 2; k++) {
                    boolean active = k == 0 ? directActive : proxyActive;
                    int bx = bx2 + k * (bw + gap);
                    Ui.fillRound(g, bx, py + 4, bw, 30, 11, active ? Theme.alpha(k == 0 ? Theme.CONNECTED : Theme.ACCENT, 0.18f) : Theme.SURFACE_ELEVATED);
                    Ui.strokeRound(g, bx, py + 4, bw, 30, 11, active ? Theme.alpha(k == 0 ? Theme.CONNECTED : Theme.ACCENT_SECONDARY, 0.45f) : Theme.OUTLINE_SOFT, 1f);
                    Ui.textCentered(g, k == 0 ? "Напрямую" : "По маршруту", bx + bw / 2f, py + 11, active ? Theme.bold(9.7f) : Theme.medium(9.7f), active ? (k == 0 ? Theme.CONNECTED : Theme.ACCENT_SECONDARY) : Theme.TEXT_SECONDARY);
                    final String act = k == 0 ? "direct" : "proxy";
                    addScrolledHotspot(bx, py + 4, bw, 30, () -> setProcessRule(name, act));
                }
                g.setColor(Theme.OUTLINE_SOFT); g.drawLine(x + 20, py + 41, x + cw - 20, py + 41);
                py += 44;
            }
        }
        y += procH + 18;
        Ui.text(g, "Правила сайтов действуют на домен и его поддомены; ручное правило сайта имеет приоритет над правилом процесса.", x + 4, y, Theme.regular(9.7f), Theme.TEXT_TERTIARY);
        Ui.text(g, "Подсказка: при активном подключении конфигурация пересобирается автоматически — настройка вступает в силу сразу.", x + 4, y + 18, Theme.regular(9.7f), Theme.TEXT_TERTIARY);
        Ui.text(g, "В системном прокси-режиме приложения, игнорирующие прокси, идут напрямую вне зависимости от правил.", x + 4, y + 36, Theme.regular(9.7f), Theme.TEXT_TERTIARY);
        y += 68;
        maxPageScroll = Math.max(0, (y + sc) - (h - RIGHT_MARGIN));
        scrolls.put(Page.PROCESSES, clamp(sc, 0, maxPageScroll));
    }

    /** Experimental opt-in: on the next connect, force-close conflicting VPN/TUN clients. */
    private void toggleForceKillOtherVpn() {
        Models.Settings s = store.data.settings;
        s.forceKillOtherVpn = !s.forceKillOtherVpn;
        store.save();
        repaint();
        toast(s.forceKillOtherVpn
                ? "Экспериментально включено: при следующем подключении чужие VPN/TUN-процессы будут принудительно закрыты"
                : "Экспериментальная функция выключена: чужие VPN останутся нетронутыми", false);
    }

    /** Experimental auto-select: flip the opt-in and reconnect immediately when needed. */
    private void selectAutoToggle() {
        Models.Settings s = store.data.settings;
        s.autoSelectServer = !s.autoSelectServer;
        autoSelectedProfileId = "";
        lastAutoPingAt = 0L;
        afterRoutingChange();
        toast(s.autoSelectServer ? "Авто-выбор сервера включён — экспериментальная функция" : "Авто-выбор выключен — используется выбранный сервер", false);
    }
    private void paintLinkRow(Graphics2D g, int x, int y, int w, int h, String icon, String title, String subtitle, String trailing, Runnable action) {
        boolean hover = isHover(x, y, w, h);
        if (hover) Ui.fillRound(g, x, y, w, h, 14, Theme.alpha(Theme.SURFACE_HIGH, 0.5f));
        Ui.fillRound(g, x + 10, y + (h - 34) / 2f, 34, 34, 11, Theme.alpha(Theme.ACCENT, 0.15f));
        Ui.icon(g, icon, x + 19, y + (h - 17) / 2f, 17, Theme.ACCENT_SECONDARY, 1.6f);
        Ui.text(g, Ui.elide(g, title, Theme.semibold(12.8f), w - 150), x + 54, y + (h - 36) / 2f, Theme.semibold(12.8f), Theme.TEXT_PRIMARY);
        Ui.text(g, Ui.elide(g, subtitle, Theme.regular(10.1f), w - 150), x + 54, y + (h - 36) / 2f + 21, Theme.regular(10.1f), Theme.TEXT_TERTIARY);
        if (trailing != null && !trailing.isEmpty()) Ui.textRight(g, trailing, x + w - 34, y + (h - 14) / 2f, Theme.regular(10.4f), Theme.TEXT_TERTIARY);
        Ui.icon(g, "chevron", x + w - 25, y + (h - 14) / 2f, 14, Theme.TEXT_TERTIARY, 1.7f);
        if (action != null) addScrolledHotspot(x, y, w, h, action);
    }

    private void paintMore(Graphics2D g) {
        int w = getWidth(), h = getHeight();
        paintHeader(g, "Ещё", "Настройки и информация", false);
        clipScrolledContent(g, 112);
        int x = MAIN_X, cw = w - MAIN_X - RIGHT_MARGIN;
        int sc = scrolls.getOrDefault(Page.MORE, 0);
        int y = 112 - sc;
        Models.Settings s = store.data.settings;

        Ui.fillRound(g, x, y, cw, 162, 26, Theme.SURFACE);
        Ui.strokeRound(g, x, y, cw, 162, 26, Theme.OUTLINE_SOFT, 1f);
        paintSectionLabel(g, "ОФОРМЛЕНИЕ", x + 2, y);
        paintToggleRow(g, x + 18, y + 36, cw - 36, "Светлая тема", "Гармоничная светлая палитра всего интерфейса Artisha Connect", "LIGHT".equalsIgnoreCase(s.themeMode), true, () -> {
            store.data.settings.themeMode = "LIGHT".equalsIgnoreCase(store.data.settings.themeMode) ? "DARK" : "LIGHT";
            store.save(); reapplyTheme();
            toast("LIGHT".equalsIgnoreCase(store.data.settings.themeMode) ? "Включена светлая тема" : "Включена тёмная тема", false);
        });
        g.setColor(Theme.OUTLINE_SOFT); g.drawLine(x + 18, y + 96, x + cw - 18, y + 96);
        paintToggleRow(g, x + 18, y + 98, cw - 36, "Новогодняя тема", "Снегопад на всех экранах · включается в любой сезон, снежинки падают быстрее", s.newYearTheme, true, () -> {
            store.data.settings.newYearTheme = !store.data.settings.newYearTheme;
            store.save(); repaint();
            toast(store.data.settings.newYearTheme ? "Новогодняя тема включена" : "Новогодняя тема выключена", false);
        });
        y += 180;

        Ui.fillRound(g, x, y, cw, 106, 26, Theme.SURFACE);
        Ui.strokeRound(g, x, y, cw, 106, 26, Theme.OUTLINE_SOFT, 1f);
        paintSectionLabel(g, "СИСТЕМА", x + 2, y);
        boolean autoStartReady = AutoStart.isSupported();
        boolean autoStartOn = autoStartReady && store.data.settings.autoStart;
        paintToggleRow(g, x + 18, y + 36, cw - 36, "Автозапуск с " + Platform.name(),
                autoStartReady ? "Запускать Artisha Connect при входе в систему свёрнутым в трей" : "Доступно в установленной версии для " + Platform.name(),
                autoStartOn, autoStartReady, () -> {
                    boolean enable = !store.data.settings.autoStart;
                    if (AutoStart.setEnabled(enable)) {
                        store.data.settings.autoStart = enable;
                        store.save();
                        store.addLog(1, enable ? "Автозапуск с " + Platform.name() + " включён" : "Автозапуск с " + Platform.name() + " выключен");
                        toast(enable ? "Автозапуск включён — приложение стартует в трее" : "Автозапуск выключен", false);
                    } else {
                        toast("Не удалось изменить автозапуск: " + AutoStart.lastError(), true);
                    }
                    repaint();
                });
        y += 122;

        Ui.fillRound(g, x, y, cw, 154, 26, Theme.SURFACE);
        Ui.strokeRound(g, x, y, cw, 154, 26, Theme.OUTLINE_SOFT, 1f);
        paintSectionLabel(g, "ДИАГНОСТИКА", x + 2, y);
        paintLinkRow(g, x + 18, y + 34, cw - 36, 52, "history", "Журнал подключений", "События sing-box, системного прокси и приложения", store.logs.size() > 0 ? String.valueOf(store.logs.size()) : null, () -> setPage(Page.LOGS));
        g.setColor(Theme.OUTLINE_SOFT); g.drawLine(x + 18, y + 90, x + cw - 18, y + 90);
        paintLinkRow(g, x + 18, y + 92, cw - 36, 52, "doc", "Скопировать диагностику", "Версия, движок, профили, состояние соединения", null, this::copyDiagnostics);
        y += 170;

        int cy = y;
        Ui.fillRound(g, x, cy, cw, 198, 26, Theme.SURFACE);
        Ui.strokeRound(g, x, cy, cw, 198, 26, Theme.OUTLINE_SOFT, 1f);
        paintSectionLabel(g, "ДОКУМЕНТЫ", x + 2, cy);
        paintLinkRow(g, x + 18, cy + 34, cw - 36, 50, "lock", "Пользовательское соглашение", "Для пользователей в Российской Федерации · редакция 1.0", "Открыть", () -> setPage(Page.LEGAL));
        g.setColor(Theme.OUTLINE_SOFT); g.drawLine(x + 54, cy + 86, x + cw - 18, cy + 86);
        paintLinkRow(g, x + 18, cy + 88, cw - 36, 50, "info", "О приложении и лицензиях", "Artisha Connect " + AppInfo.VERSION_NAME + " · ArtishaCore 1.0.0 · sing-box 1.14.10", "Подробнее", () -> setPage(Page.ABOUT));
        g.setColor(Theme.OUTLINE_SOFT); g.drawLine(x + 54, cy + 140, x + cw - 18, cy + 140);
        paintLinkRow(g, x + 18, cy + 142, cw - 36, 50, "history", "История версий", "Полный список изменений — от 1.0.0 до " + AppInfo.VERSION_NAME, "Открыть", () -> setPage(Page.HISTORY));

        int uy = cy + 216;
        int bottom = paintUpdateCard(g, x, uy, cw);
        Ui.text(g, "Artisha Connect для " + Platform.name() + " · версия " + AppInfo.VERSION_NAME + " · Beta · x64 · сборка 26.12.2026", x + 4, bottom + 2, Theme.regular(9.8f), Theme.TEXT_TERTIARY);
        bottom += 24;
        maxPageScroll = Math.max(0, (bottom + sc) - (h - RIGHT_MARGIN));
        scrolls.put(Page.MORE, clamp(sc, 0, maxPageScroll));
    }

    private void toggleExperimentalAvalonia() {
        if (!Platform.isWindows()) { toast("Avalonia-версия доступна только в Windows", false); return; }
        boolean on = !Experimental.isAvaloniaEnabled();
        Experimental.setAvaloniaEnabled(on);
        store.save();
        toast(on ? "Экспериментальные функции включены · ищу сборку Avalonia" : "Экспериментальные функции выключены", false);
        if (updater != null) { updater.checkAsync(true); }
        repaint();
    }

    private volatile int packetProbeTotal = 0;
    private volatile int packetProbeFailed = 0;
    private static final String[] PALETTE_ACCENTS = {"#2D9BFF", "#61D8FF", "#7C83FF", "#B172FF", "#FF6FB5", "#FF6A78", "#FF9A4D", "#FFD24A", "#4ADE80", "#2ED9B4", "#F0F7FF", "#FFB54D"};
    private static final String[] PALETTE_BACKGROUNDS = {"#0B1D2F", "#06111F", "#0D1A16", "#1A1024", "#0D1B2A", "#2A1720", "#F7F9FC", "#EEF4FB", "#F8F1E7", "#0A0A0A"};

    private void paintPaletteAction(Graphics2D g, int x, int y, int w, int h, String text, Runnable action) {
        boolean hover = isHover(x, y, w, h);
        Ui.fillRound(g, x, y, w, h, 13, hover ? Theme.alpha(Theme.ACCENT, 0.25f) : Theme.alpha(Theme.ACCENT, 0.13f));
        Ui.strokeRound(g, x, y, w, h, 13, Theme.alpha(Theme.ACCENT_SECONDARY, 0.45f), 1f);
        Ui.textCentered(g, text, x + w / 2f, y + (h - 14) / 2f, Theme.semibold(10.8f), Theme.TEXT_PRIMARY);
        addScrolledHotspot(x, y, w, h, action);
    }

    private void confirmUninstallApplication() {
        int ans = javax.swing.JOptionPane.showConfirmDialog(this,
            "Удалить Artisha Connect полностью?\n\nБудут удалены приложение, все профили, настройки, журнал, обновления и данные в AppData. Следы в реестре и ярлыки тоже будут удалены.",
            "Artisha Connect · Полное удаление", javax.swing.JOptionPane.YES_NO_OPTION, javax.swing.JOptionPane.WARNING_MESSAGE);
        if (ans != javax.swing.JOptionPane.YES_OPTION) return;
        try {
            String app = System.getProperty("jpackage.app-path", "").trim();
            java.nio.file.Path uninstaller = app.isEmpty() ? null : java.nio.file.Paths.get(app).getParent().resolve("ArtishaUninstall.exe");
            if (uninstaller != null && java.nio.file.Files.isRegularFile(uninstaller)) {
                new ProcessBuilder(uninstaller.toString()).start();
                if (host != null) host.exit(); else System.exit(0);
            } else toast("Не найден ArtishaUninstall.exe — переустановите текущую версию Artisha Connect.", true);
        } catch (Exception e) { toast("Не удалось запустить удаление: " + e.getMessage(), true); }
    }

    private void paintBackgroundImageRow(Graphics2D g, int x, int y, int w, Models.Settings s) {
        String path = s.backgroundImagePath == null ? "" : s.backgroundImagePath;
        boolean has = !path.isBlank();
        Ui.text(g, "Картинка для стекла и фона", x, y + 6, Theme.bold(12.2f), Theme.TEXT_PRIMARY);
        String sub = has
                ? new File(path).getName() + (s.experimentalGlass ? " · размывается в режиме стекла" : " · нажмите, чтобы заменить")
                : "PNG, JPG, GIF, BMP, TIFF · перетащите, вставьте или выберите";
        Ui.text(g, Ui.elide(g, sub, Theme.regular(9.8f), w - (has ? 236 : 146)), x, y + 28, Theme.regular(9.8f), Theme.TEXT_TERTIARY);
        int pickW = 104, pickX = x + w - pickW, pickY = y + 2;
        boolean pickHover = isHover(pickX, pickY, pickW, 30);
        Ui.fillRound(g, pickX, pickY, pickW, 30, 12, pickHover ? Theme.alpha(Theme.ACCENT, 0.26f) : Theme.alpha(Theme.ACCENT, 0.13f));
        Ui.strokeRound(g, pickX, pickY, pickW, 30, 12, Theme.alpha(Theme.ACCENT_SECONDARY, 0.42f), 1f);
        Ui.textCentered(g, "Выбрать…", pickX + pickW / 2f, pickY + 8, Theme.semibold(10.2f), Theme.ACCENT_SECONDARY);
        addScrolledHotspot(pickX, pickY, pickW, 30, this::chooseBackgroundImage);
        if (has) {
            int clearW = 66, clearX = pickX - clearW - 8;
            boolean clearHover = isHover(clearX, pickY, clearW, 30);
            Ui.fillRound(g, clearX, pickY, clearW, 30, 12, clearHover ? Theme.alpha(Theme.DANGER, 0.20f) : Theme.alpha(Theme.DANGER, 0.09f));
            Ui.strokeRound(g, clearX, pickY, clearW, 30, 12, Theme.alpha(Theme.DANGER, 0.30f), 1f);
            Ui.textCentered(g, "Убрать", clearX + clearW / 2f, pickY + 8, Theme.semibold(9.8f), Theme.DANGER);
            addScrolledHotspot(clearX, pickY, clearW, 30, this::resetBackgroundImage);
        }
    }

    private boolean hasUsableBackgroundImage() {
        if (store == null || store.data == null) return false;
        String path = store.data.settings.backgroundImagePath;
        if (path == null || path.isBlank()) return false;
        File file = new File(path);
        if (!file.isFile()) return false;
        try { return ImageIO.read(file) != null; } catch (Exception ignored) { return false; }
    }

    private void toggleExperimentalGlass() {
        Models.Settings s = store.data.settings;
        s.experimentalGlass = !s.experimentalGlass;
        store.save();
        reapplyTheme();
        if (s.experimentalGlass) {
            boolean image = hasUsableBackgroundImage();
            String message = image ? "Стекло включено: фон — ваша размытая картинка"
                    : Platform.isLinux() ? "Стекло включено: полупрозрачное окно; на Linux фон не размывается"
                    : "Стекло включено: фоном становится рабочий стол";
            toast(message, false);
        } else {
            toast("Стекло выключено", false);
        }
    }

    private void chooseBackgroundImage() {
        BackdropImageSupport.Selection initial = null;
        if (hasUsableBackgroundImage()) {
            try { initial = BackdropImageSupport.fromFile(new File(store.data.settings.backgroundImagePath)); }
            catch (Exception ignored) {}
        }
        BackdropImageDialog dialog = new BackdropImageDialog(SwingUtilities.getWindowAncestor(this), initial, this::applyBackdropSelection);
        dialog.setVisible(true);
    }

    private void applyBackdropSelection(BackdropImageSupport.Selection selection) {
        if (selection == null) return;
        try {
            String saved = BackdropImageSupport.store(store, selection);
            store.data.settings.backgroundImagePath = saved;
            store.save();
            customBackdropCache = null; customBackdropPath = ""; customBackdropW = -1; customBackdropH = -1;
            applyBackdropBlur(windowFrame());
            repaint();
            toast("Фон установлен: " + selection.name, false);
        } catch (Exception e) {
            toast("Не удалось сохранить изображение: " + (e.getMessage() == null ? e.toString() : e.getMessage()), true);
        }
    }

    private void resetBackgroundImage() {
        boolean wasGlass = store.data.settings.experimentalGlass;
        store.data.settings.backgroundImagePath = ""; store.save();
        customBackdropCache = null; customBackdropPath = ""; customBackdropW = -1; customBackdropH = -1;
        reapplyTheme();
        toast(wasGlass ? "Картинка убрана — стекло показывает рабочий стол" : "Своя картинка фона убрана", false);
    }

    private void choosePaletteColor(boolean background) {
        java.awt.Color current = Theme.parseHexColor(background ? store.data.settings.backgroundColor : store.data.settings.accentColor, background ? Theme.BG : Theme.ACCENT);
        java.awt.Color picked = javax.swing.JColorChooser.showDialog(this, background ? "Цвет фона приложения" : "Цвет акцента приложения", current);
        if (picked == null) return;
        if (background) store.data.settings.backgroundColor = Theme.toHex(picked); else store.data.settings.accentColor = Theme.toHex(picked);
        store.save(); reapplyTheme(); toast("Цветовая палитра применена", false);
    }

    private void applyPalettePreset(boolean background, String hex) {
        if (background) store.data.settings.backgroundColor = hex; else store.data.settings.accentColor = hex;
        store.save(); reapplyTheme(); toast("Цветовая палитра применена", false);
    }

    private void paintExperiments(Graphics2D g) {
        int w = getWidth(), h = getHeight();
        paintHeader(g, "Экспериментальные настройки", "Новые возможности, которые можно включить отдельно", false);
        clipScrolledContent(g, 112);
        int x = MAIN_X, cw = w - MAIN_X - RIGHT_MARGIN;
        int sc = scrolls.getOrDefault(Page.EXPERIMENTS, 0);
        int y = 112 - sc;
        Models.Settings s = store.data.settings;

        // Experimental switches live here: auto-select, force-kill other VPNs, packet loss, memory, ping, Zapret, Avalonia and palette.
        Ui.fillRound(g, x, y, cw, 698, 26, Theme.SURFACE);
        Ui.strokeRound(g, x, y, cw, 698, 26, Theme.OUTLINE_SOFT, 1f);
        paintSectionLabel(g, "ЭКСПЕРИМЕНТАЛЬНЫЕ ВОЗМОЖНОСТИ", x + 2, y);
        int ry = y + 36;
        paintToggleRow(g, x + 18, ry, cw - 36, "Авто-выбор сервера", "Экспериментально: выбирает самый быстрый доступный узел по задержке и сам переключается при сбое · ручной выбор выключает режим", s.autoSelectServer, true, this::selectAutoToggle);
        ry += 62;
        paintToggleRow(g, x + 18, ry, cw - 36, "Выбивать другие VPN-подключения",
                Platform.isWindows()
                        ? "Экспериментально: перед запуском выбранного протокола принудительно закрывает чужие VPN/TUN-процессы (например, Throne), чтобы освободить маршрут"
                        : "Доступно только в Windows: автоматическое завершение чужих TUN/VPN-процессов",
                Platform.isWindows() && s.forceKillOtherVpn, Platform.isWindows(), this::toggleForceKillOtherVpn);
        ry += 62;
        paintToggleRow(g, x + 18, ry, cw - 36, "Пакеты разрыва", "Показывать на главной долю разорванных проверочных пакетов (packet loss)", s.showPacketLoss, true, () -> {
            store.data.settings.showPacketLoss = !store.data.settings.showPacketLoss; store.save(); repaint();
            toast(store.data.settings.showPacketLoss ? "Отображение пакетов разрыва включено" : "Отображение пакетов разрыва выключено", false);
        });
        ry += 62;
        paintToggleRow(g, x + 18, ry, cw - 36, "Показывать ОЗУ на главном экране", "Реальное потребление процесса (как в системном мониторе) · обновление каждые 2 секунды", s.showMemoryUsage, true, () -> { store.data.settings.showMemoryUsage = !s.showMemoryUsage; store.save(); repaint(); });
        ry += 62;
        paintToggleRow(g, x + 18, ry, cw - 36, "Пинг без VPN", "Показывать задержку серверов сразу при запуске, даже если VPN ещё выключен · обновление каждые 15 секунд", s.pingWithoutVpn, true, () -> {
            store.data.settings.pingWithoutVpn = !store.data.settings.pingWithoutVpn; store.save();
            if (store.data.settings.pingWithoutVpn) { lastAutoPingAt = 0L; startPing(true); }
            else { latency.clear(); latencyFailed.clear(); packetProbeTotal = 0; packetProbeFailed = 0; }
            repaint(); toast(store.data.settings.pingWithoutVpn ? "Пинг без VPN включён" : "Пинг без VPN выключен", false);
        });
        ry += 62;
        paintToggleRow(g, x + 18, ry, cw - 36, "Пауза Zapret на время использования Artisha Connect", Platform.isWindows() ? "Останавливает winws / GoodbyeDPI, временно сбрасывает прокси и DNS-кеш; выключение возвращает Zapret и отключает VPN" : "Интеграция Zapret доступна только в Windows", Platform.isWindows() && s.pauseZapret, Platform.isWindows(), () -> {
            if (!store.data.settings.pauseZapret) {
                if (store.data.selectedProfile() == null) { toast("Сначала выберите сервер для подключения", true); return; }
                store.data.settings.pauseZapret = true; store.save(); repaint();
                toast("Приостанавливаю Zapret и подключаю VPN…", false);
                if (engine.isActive()) engine.reconnectAsync(); else engine.connectAsync();
            } else {
                store.data.settings.pauseZapret = false; store.save(); repaint();
                if (engine.phase() != Engine.Phase.DISCONNECTED) engine.disconnectAsync(); else engine.zapretGuard().restore();
                toast("Возвращаю Zapret и отключаю VPN…", false);
            }
        });
        ry += 58;
        String zState = !Platform.isWindows() ? "На Linux Zapret не требуется: приложение использует локальный системный прокси Artisha." : (engine.zapretGuard().isPaused()
            ? "Zapret сейчас на паузе — процессы и сетевые настройки сохранены до отключения"
            : "Остановит Zapret перед подключением; после выключения вернёт процессы и настройки сети");
        Ui.text(g, zState, x + 20, ry - 8, Theme.regular(9.7f), Theme.TEXT_TERTIARY);
        ry += 30;
        g.setColor(Theme.OUTLINE_SOFT); g.drawLine(x + 18, ry - 4, x + cw - 18, ry - 4);
        paintToggleRow(g, x + 18, ry, cw - 36, "Avalonia-версия", Platform.isWindows() ? "Данная версия находится в пре-бета режиме. Тестировать на свой страх и риск" : "Доступно только в Windows: отдельный экспериментальный канал Avalonia", Platform.isWindows() && Experimental.isAvaloniaEnabled(), Platform.isWindows(), this::toggleExperimentalAvalonia);
        ry += 62;
        paintToggleRow(g, x + 18, ry, cw - 36, "Цветовая палитра", "Разрешить менять акцент и задний фон всего приложения", s.paletteEnabled, true, () -> {
            store.data.settings.paletteEnabled = !store.data.settings.paletteEnabled; store.save(); reapplyTheme();
            toast(store.data.settings.paletteEnabled ? "Цветовая палитра включена" : "Возвращена основная палитра Artisha", false);
        });
        ry += 62;
        paintToggleRow(g, x + 18, ry, cw - 36, "Полупрозрачное стекло",
                Platform.isLinux()
                        ? "Полупрозрачное окно или размытая выбранная картинка; панели полупрозрачные. Картинку можно перетащить или вставить из буфера"
                        : "Размывает рабочий стол или выбранную картинку; панели полупрозрачные. Картинку можно перетащить или вставить из буфера",
                s.experimentalGlass, true, this::toggleExperimentalGlass);
        ry += 62;
        paintBackgroundImageRow(g, x + 18, ry, cw - 36, s);
        y += 698 + 16;

        if (s.paletteEnabled) {
            int pcw = cw;
            Ui.fillRound(g, x, y, pcw, 300, 26, Theme.SURFACE);
            Ui.strokeRound(g, x, y, pcw, 300, 26, Theme.OUTLINE_SOFT, 1f);
            paintSectionLabel(g, "ЦВЕТОВАЯ ПАЛИТРА", x + 2, y);
            Ui.text(g, "Акцент", x + 18, y + 35, Theme.semibold(12.6f), Theme.TEXT_PRIMARY);
            Ui.textRight(g, s.accentColor.toUpperCase(Locale.US), x + pcw - 18, y + 34, Theme.medium(11.5f), Theme.TEXT_SECONDARY);
            int sx = x + 18; int sw = 30; int gap = 8;
            for (String hex : PALETTE_ACCENTS) {
                Ui.fillRound(g, sx, y + 56, sw, sw, sw / 2f, Theme.parseHexColor(hex, Theme.ACCENT));
                if (hex.equalsIgnoreCase(s.accentColor)) Ui.strokeRound(g, sx - 3, y + 53, sw + 6, sw + 6, (sw + 6) / 2f, Theme.TEXT_PRIMARY, 2f);
                final String hx = hex;
                addScrolledHotspot(sx, y + 56, sw, sw, () -> applyPalettePreset(false, hx));
                sx += sw + gap;
            }
            Ui.text(g, "Фон и поверхности", x + 18, y + 104, Theme.semibold(12.6f), Theme.TEXT_PRIMARY);
            Ui.textRight(g, s.backgroundColor.toUpperCase(Locale.US), x + pcw - 18, y + 104, Theme.medium(11.5f), Theme.TEXT_SECONDARY);
            sx = x + 18;
            for (String hex : PALETTE_BACKGROUNDS) {
                Ui.fillRound(g, sx, y + 126, sw, sw, 10, Theme.parseHexColor(hex, Theme.BG));
                if (hex.equalsIgnoreCase(s.backgroundColor)) Ui.strokeRound(g, sx - 3, y + 123, sw + 6, sw + 6, 13, Theme.TEXT_PRIMARY, 2f);
                final String hx = hex;
                addScrolledHotspot(sx, y + 126, sw, sw, () -> applyPalettePreset(true, hx));
                sx += sw + gap;
            }
            int bw = (pcw - 36 - 12) / 2;
            paintPaletteAction(g, x + 18, y + 172, bw, 38, "Выбрать цвет акцента…", () -> choosePaletteColor(false));
            paintPaletteAction(g, x + 30 + bw, y + 172, bw, 38, "Выбрать цвет фона…", () -> choosePaletteColor(true));
            Ui.text(g, "Цвет применяется ко всему приложению: фон, панели, рамки, акценты и текст.", x + 18, y + 224, Theme.regular(9.7f), Theme.TEXT_TERTIARY);
            y += 318;
        } else {
            Ui.fillRound(g, x, y, cw, 54, 18, Theme.SURFACE);
            Ui.strokeRound(g, x, y, cw, 54, 18, Theme.OUTLINE_SOFT, 1f);
            Ui.text(g, "Включите «Цветовая палитра», чтобы выбрать акцент и задний фон всего приложения.", x + 18, y + 16, Theme.regular(10.5f), Theme.TEXT_SECONDARY);
            y += 68;
        }
        Ui.text(g, "Пакеты разрыва считаются по результатам последней проверки доступности серверов (кнопка «Пинг»).", x + 4, y + 2, Theme.regular(9.7f), Theme.TEXT_TERTIARY);
        y += 40;
        if (Platform.isWindows()) {
            paintSectionLabel(g, "УДАЛЕНИЕ ПРИЛОЖЕНИЯ", x + 2, y);
            y += 24;
            paintLinkRow(g, x, y, cw, 64, "trash", "Удалить Artisha Connect полностью", "Удалить приложение, профили, настройки, журнал и все следы из AppData и реестра", "Удалить", this::confirmUninstallApplication);
            y += 84;
        }
        maxPageScroll = Math.max(0, (y + sc) - (h - RIGHT_MARGIN));
        scrolls.put(Page.EXPERIMENTS, clamp(sc, 0, maxPageScroll));
    }

    /** Opens the modal OTA dialog from the HOME plaque; network work stays in Updater's worker thread. */
    private void openUpdateDialog() {
        if (!isHomeUpdatePlaqueActive() || updater == null) return;
        if (java.awt.GraphicsEnvironment.isHeadless()) return;
        Window owner = SwingUtilities.getWindowAncestor(this);
        if (owner == null) return;
        new UpdateDialog(owner, updater, this::updateAction).setVisible(true);
    }

    private void updateAction() {
        if (updater == null) return;
        Updater.Phase p = updater.phase();
        if (p == Updater.Phase.READY_TO_INSTALL) { beginInstall(); return; }
        if (p == Updater.Phase.AVAILABLE) { updater.downloadAsync(); toast("Скачиваю установщик обновления…", false); return; }
        if (p == Updater.Phase.DOWNLOADING || p == Updater.Phase.CHECKING) return;
        if (p == Updater.Phase.ERROR && updater.manifest() != null) { updater.downloadAsync(); toast("Повторяю загрузку обновления…", false); return; }
        updater.checkAsync(true);
        toast("Проверяю обновления на GitHub…", false);
    }

    private void beginInstall() {
        if (updater == null) return;
        if (updater.launchInstaller()) {
            toast("Устанавливаю обновление и перезапускаю приложение…", false);
            SwingUtilities.invokeLater(() -> { if (host != null) host.exit(); else System.exit(0); });
        } else toast(updater.error() == null ? "Не удалось запустить установщик" : updater.error(), true);
    }

    /** Draws the OTA update card in «Ещё»; returns the y coordinate after the card. */
    private int paintUpdateCard(Graphics2D g, int x, int y, int w) {
        Updater.Phase p = updater == null ? Updater.Phase.IDLE : updater.phase();
        Updater.Manifest m = updater == null ? null : updater.manifest();
        int h;
        switch (p) {
            case AVAILABLE: h = 222; break;
            case DOWNLOADING: h = 166; break;
            case READY_TO_INSTALL: h = 190; break;
            case ERROR: h = 160; break;
            default: h = 116;
        }
        Ui.fillRound(g, x, y, w, h, 26, Theme.SURFACE);
        Ui.strokeRound(g, x, y, w, h, 26, Theme.OUTLINE_SOFT, 1f);
        updateCardOnScreen = y + h > 100 && y < getHeight() - 24;
        paintSectionLabel(g, "ОБНОВЛЕНИЯ ПК · OTA", x + 2, y);
        if (m != null && p != Updater.Phase.UP_TO_DATE) {
            Ui.pill(g, p == Updater.Phase.READY_TO_INSTALL ? "ГОТОВО" : p == Updater.Phase.DOWNLOADING ? "ЗАГРУЗКА" : p == Updater.Phase.ERROR ? "ОШИБКА" : "ДОСТУПНО", x + w - 128, y + 24, Theme.bold(9), p == Updater.Phase.ERROR ? Theme.DANGER : p == Updater.Phase.READY_TO_INSTALL ? Theme.CONNECTED : Theme.ACCENT_SECONDARY, Theme.alpha(p == Updater.Phase.ERROR ? Theme.DANGER : p == Updater.Phase.READY_TO_INSTALL ? Theme.CONNECTED : Theme.ACCENT, 0.15f));
        } else if (p == Updater.Phase.UP_TO_DATE) {
            Ui.pill(g, "АКТУАЛЬНО", x + w - 128, y + 24, Theme.bold(9), Theme.CONNECTED, Theme.alpha(Theme.CONNECTED, 0.13f));
        }
        if (p == Updater.Phase.AVAILABLE || p == Updater.Phase.DOWNLOADING || p == Updater.Phase.READY_TO_INSTALL) {
            Ui.icon(g, "download", x + 18, y + 40, 30, Theme.ACCENT_SECONDARY, 1.8f);
            Ui.text(g, Ui.elide(g, p == Updater.Phase.AVAILABLE ? "Доступно обновление " + m.versionName : p == Updater.Phase.READY_TO_INSTALL ? "Обновление " + m.versionName + " готово" : "Загрузка обновления " + m.versionName, Theme.bold(17), w - 70), x + 60, y + 37, Theme.bold(17), Theme.TEXT_PRIMARY);
            Ui.text(g, "Установлено " + AppInfo.VERSION_NAME + " (код " + AppInfo.VERSION_CODE + ") → новое " + m.versionName + " (код " + m.versionCode + ")", x + 60, y + 64, Theme.regular(10.3f), Theme.TEXT_SECONDARY);
            if (p == Updater.Phase.AVAILABLE) {
                List<String> notes = Ui.wrap(g, m.notes == null || m.notes.isEmpty() ? "Улучшения и исправления ПК-версии." : m.notes, Theme.regular(10.8f), w - 40);
                int ny = y + 91;
                for (int i = 0; i < Math.min(notes.size(), 4); i++) { Ui.text(g, notes.get(i), x + 20, ny, Theme.regular(10.8f), Theme.TEXT_SECONDARY); ny += 17; }
                int bw = 224, bx = x + 18, by = y + h - 54;
                boolean hov = isHover(bx, by, bw, 38);
                Ui.fillRoundGradient(g, bx, by, bw, 38, 13, hov ? new Color(66, 171, 255) : Theme.ACCENT, Theme.PRIMARY_END);
                Ui.icon(g, "download", bx + 14, by + 11, 16, Color.WHITE, 1.8f);
                Ui.text(g, "Скачать и установить", bx + 39, by + 10, Theme.semibold(11.7f), Color.WHITE);
                addScrolledHotspot(bx, by, bw, 38, this::updateAction);
                Ui.textRight(g, "Размер " + formatBytes(m.sizeBytes), x + w - 20, by + 12, Theme.regular(10), Theme.TEXT_TERTIARY);
            } else if (p == Updater.Phase.DOWNLOADING) {
                long total = Math.max(1, updater.totalBytes()); long done = updater.downloadedBytes();
                float frac = Math.min(1f, done / (float) total);
                Ui.text(g, "Скачано " + formatBytes(done) + " из " + formatBytes(total) + " · " + Math.round(frac * 100) + "% · " + formatRate(updater.downloadSpeed()), x + 20, y + 94, Theme.regular(10.6f), Theme.TEXT_SECONDARY);
                Ui.fillRound(g, x + 20, y + 122, w - 40, 6, 3, Theme.SURFACE_HIGH);
                Shape old = g.getClip(); g.clip(Ui.roundRect(x + 20, y + 122, w - 40, 6, 3)); g.setPaint(new GradientPaint(x + 20, y, Theme.ACCENT_SECONDARY, x + w - 20, y, Theme.ACCENT)); g.fillRect(x + 20, y + 122, (int) ((w - 40) * frac), 6); g.setClip(old);
            } else {
                Ui.text(g, "Установщик скачан и проверен по SHA-256.", x + 20, y + 94, Theme.regular(10.8f), Theme.TEXT_SECONDARY);
                int bw = 232, bx = x + 18, by = y + h - 50;
                boolean hov = isHover(bx, by, bw, 34);
                Ui.fillRound(g, bx, by, bw, 34, 11, hov ? Theme.alpha(Theme.CONNECTED, 0.18f) : Theme.alpha(Theme.CONNECTED, 0.08f));
                Ui.strokeRound(g, bx, by, bw, 34, 11, Theme.alpha(Theme.CONNECTED, 0.46f), 1f);
                Ui.textCentered(g, "Установить и перезапустить", bx + bw / 2f, by + 9, Theme.semibold(10.8f), Theme.CONNECTED);
                addScrolledHotspot(bx, by, bw, 34, this::updateAction);
                Ui.text(g, "Приложение закроется само, установщик запустит новую версию.", x + 20, y + 118, Theme.regular(9.8f), Theme.TEXT_TERTIARY);
            }
        } else if (p == Updater.Phase.CHECKING) {
            Ui.icon(g, "refresh", x + 18, y + 43, 22, Theme.ACCENT_SECONDARY, 1.8f);
            Ui.text(g, "Проверяю обновления…", x + 51, y + 42, Theme.semibold(13.2f), Theme.TEXT_PRIMARY);
            Ui.text(g, "GitHub Releases · latest.json · " + AppInfo.VERSION_NAME, x + 51, y + 67, Theme.regular(10.4f), Theme.TEXT_SECONDARY);
            Ui.fillRound(g, x + 20, y + 91, w - 40, 5, 2.5, Theme.SURFACE_HIGH);
        } else if (p == Updater.Phase.ERROR) {
            Ui.icon(g, "warning", x + 18, y + 36, 22, Theme.DANGER, 1.8f);
            Ui.text(g, m == null ? "Не удалось проверить обновления" : "Не удалось скачать обновление", x + 51, y + 36, Theme.semibold(13.2f), Theme.DANGER);
            List<String> lines = Ui.wrap(g, updater.error() == null ? "Попробуйте позже" : updater.error(), Theme.regular(10.4f), w - 78);
            int ey = y + 62;
            for (int i = 0; i < Math.min(2, lines.size()); i++) { Ui.text(g, lines.get(i), x + 51, ey, Theme.regular(10.4f), Theme.TEXT_SECONDARY); ey += 16; }
            int bw = 142, bx = x + 18, by = y + h - 46;
            Ui.fillRound(g, bx, by, bw, 32, 12, Theme.alpha(Theme.ACCENT, 0.15f)); Ui.strokeRound(g, bx, by, bw, 32, 12, Theme.alpha(Theme.ACCENT, 0.36f), 1f);
            Ui.textCentered(g, m == null ? "Повторить проверку" : "Повторить загрузку", bx + bw / 2f, by + 9, Theme.semibold(10.3f), Theme.ACCENT_SECONDARY);
            addScrolledHotspot(bx, by, bw, 32, this::updateAction);
        } else {
            paintLinkRow(g, x + 18, y + 34, w - 36, 50, "download", p == Updater.Phase.UP_TO_DATE ? "Установлена последняя версия" : "Проверить обновления ПК", p == Updater.Phase.UP_TO_DATE ? "Версия " + AppInfo.VERSION_NAME + " · Beta · OTA через GitHub Releases" : "OTA: обновления проверяются автоматически при запуске", p == Updater.Phase.UP_TO_DATE ? null : "Проверить", this::updateAction);
            if (p == Updater.Phase.UP_TO_DATE) {
                // Still allow a manual re-check from the trailing chevron area.
                addScrolledHotspot(x + w - 90, y + 34, 72, 50, this::updateAction);
            }
            Ui.text(g, "Канал обновлений: " + AppInfo.UPDATE_MANIFEST_URL.replace("https://", ""), x + 20, y + 88, Theme.regular(9.2f), Theme.TEXT_TERTIARY);
        }
        return y + h + 12;
    }

    private boolean isUpdateBannerActive() {
        if (updater == null) return false;
        Updater.Phase p = updater.phase();
        return p == Updater.Phase.DOWNLOADING || p == Updater.Phase.READY_TO_INSTALL;
    }

    /**
     * Always-visible download/verify/restart strip shown on every page while an OTA update is
     * being downloaded or handed to the installer. The regular card lives in «Ещё», but the user
     * should not have to scroll there to see progress after pressing download.
     */
    private void paintUpdateStatusBar(Graphics2D g) {
        if (!isUpdateBannerActive() || updater == null) return;
        // On «Ещё» the full OTA card already shows the same progress. Do not duplicate it
        // with the floating strip while that card is on screen; it returns when scrolled away.
        if (page == Page.MORE) return;
        Updater.Phase p = updater.phase();
        Updater.Manifest m = updater.manifest();
        int w = getWidth(), h = getHeight();
        int barX = MAIN_X, barW = w - MAIN_X - RIGHT_MARGIN, barH = 70;
        int barY = h - barH - 14;
        boolean ready = p == Updater.Phase.READY_TO_INSTALL;
        long total = Math.max(1, ready ? Math.max(updater.totalBytes(), updater.downloadedBytes()) : updater.totalBytes());
        long done = ready ? total : Math.min(updater.downloadedBytes(), total);
        float frac = ready ? 1f : Math.min(1f, done / (float) total);
        int percent = Math.max(0, Math.min(100, (int) Math.round(frac * 100)));
        Ui.fillRound(g, barX, barY, barW, barH, 18, Theme.STATUS_BAR_BG);
        Ui.strokeRound(g, barX, barY, barW, barH, 18, Theme.alpha(ready ? Theme.CONNECTED : Theme.ACCENT, 0.55f), 1.2f);
        Ui.icon(g, ready ? "refresh" : "download", barX + 18, barY + 16, 22, ready ? Theme.CONNECTED : Theme.ACCENT_SECONDARY, 1.8f);
        String name = m == null ? "" : m.versionName;
        Ui.text(g, ready ? "Обновление " + name + " готово к установке" : "Загрузка обновления " + name,
                barX + 50, barY + 11, Theme.semibold(13f), Theme.TEXT_PRIMARY);
        if (ready) {
            Ui.text(g, "Файл проверен по SHA-256 · 100% · перезапуск по вашей команде", barX + 50, barY + 29, Theme.regular(10.3f), Theme.TEXT_SECONDARY);
        } else {
            long speed = updater.downloadSpeed();
            String detail = formatBytes(done) + " из " + formatBytes(total) + "  ·  " + formatRate(speed);
            if (speed > 1024) {
                long seconds = Math.max(1, (total - done) / speed);
                detail += "  ·  осталось " + (seconds >= 60 ? (seconds / 60) + " мин " + (seconds % 60) + " с" : seconds + " с");
            }
            Ui.text(g, detail, barX + 50, barY + 29, Theme.regular(10.3f), Theme.TEXT_SECONDARY);
        }
        if (ready) {
            int rbw = 214, rbh = 32, rbx = barX + barW - 18 - rbw, rby = barY + 13;
            boolean hover = isHover(rbx, rby, rbw, rbh);
            Ui.fillRound(g, rbx, rby, rbw, rbh, 10, hover ? Theme.alpha(Theme.CONNECTED, 0.18f) : Theme.alpha(Theme.CONNECTED, 0.08f));
            Ui.strokeRound(g, rbx, rby, rbw, rbh, 10, Theme.alpha(Theme.CONNECTED, 0.46f), 1f);
            Ui.textCentered(g, "Установить и перезапустить", rbx + rbw / 2f, rby + 8, Theme.semibold(10.6f), Theme.CONNECTED);
            addHotspot(rbx, rby, rbw, rbh, this::beginInstall);
        } else {
            String percentText = percent + "%";
            Ui.textRight(g, percentText, barX + barW - 18, barY + 8, Theme.bold(20), Theme.ACCENT_SECONDARY);
        }
        int trackX = barX + 18, trackY = barY + 48, trackW = barW - 36, trackH = 8;
        Ui.fillRound(g, trackX, trackY, trackW, trackH, 4, Theme.SURFACE_HIGH);
        int fillW = (int) Math.round(trackW * frac);
        if (fillW > 0) {
            Shape old = g.getClip();
            g.clip(Ui.roundRect(trackX, trackY, trackW, trackH, 4));
            g.setPaint(new GradientPaint(trackX, trackY, ready ? Theme.CONNECTED : Theme.ACCENT_SECONDARY, trackX + trackW, trackY, ready ? Theme.CONNECTED : Theme.ACCENT));
            g.fillRect(trackX, trackY, Math.max(4, fillW), trackH);
            g.setClip(old);
        }
    }

    private void openUrl(String url) {
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI.create(url));
                toast("Открываю в браузере: " + url, false);
            } else toast("Не удалось открыть браузер. Ссылка: " + url, true);
        } catch (Exception e) { toast("Не удалось открыть браузер: " + e.getMessage(), true); }
    }

    private void copyDiagnostics() {
        Models.Profile selected = store.data.selectedProfile();
        String text = "Artisha Connect для " + Platform.name() + " " + VERSION + "\n" +
            "Rust: " + CoreService.rustVersion() + "\n" +
            "sing-box: " + CoreService.singBoxVersion() + "\n" +
            "Состояние: " + engine.phase() + (engine.error() == null ? "" : " · " + engine.error()) + "\n" +
            "Профилей: " + store.data.allProfiles().size() + "\n" +
            "Выбрано: " + (selected == null ? "—" : CountryFlags.displayName(selected.name) + " · " + selected.type + " · " + selected.server + ":" + selected.port) + "\n" +
            "Маршрутизация: " + store.data.settings.routingMode + " · autoSelect=" + store.data.settings.autoSelectServer + " · bypassRu=" + store.data.settings.bypassRu + " · blockAds=" + store.data.settings.blockAds + "\n" +
            "Режим: " + SystemProxy.describeMode(2080) + "\n";
        copyToClipboard(CoreService.redact(text));
        toast("Диагностика скопирована в буфер обмена", false);
    }

    private void copyToClipboard(String text) {
        try { Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null); }
        catch (Exception e) { toast("Не удалось скопировать: " + e.getMessage(), true); }
    }

    private void paintSubHeader(Graphics2D g, String title, String subtitle) {
        boolean hover = isHover(MAIN_X, 32, 36, 36);
        Ui.fillRound(g, MAIN_X, 32, 36, 36, 13, hover ? Theme.SURFACE_HIGH : Theme.SURFACE);
        Ui.strokeRound(g, MAIN_X, 32, 36, 36, 13, Theme.OUTLINE_SOFT, 1f);
        Ui.icon(g, "back", MAIN_X + 9, 41, 18, Theme.TEXT_SECONDARY, 1.8f);
        addHotspot(MAIN_X, 32, 36, 36, () -> setPage(previousPage));
        Ui.text(g, title, MAIN_X + 48, 31, Theme.extrabold(27), Theme.TEXT_PRIMARY);
        Ui.text(g, subtitle, MAIN_X + 49, 70, Theme.regular(11.7f), Theme.TEXT_SECONDARY);
    }

    private Rectangle paintSmallHeaderButton(Graphics2D g, String label, int right, int y, Runnable action) {
        Font f = Theme.semibold(10.2f);
        int bw = Ui.width(g, label, f) + 26; int bx = right - bw;
        boolean hover = isHover(bx, y, bw, 30);
        Ui.fillRound(g, bx, y, bw, 30, 12, hover ? Theme.SURFACE_HIGH : Theme.alpha(Theme.SURFACE_HIGH, 0.6f));
        Ui.strokeRound(g, bx, y, bw, 30, 12, Theme.OUTLINE_SOFT, 1f);
        Ui.textCentered(g, label, bx + bw / 2f, y + 8, f, Theme.TEXT_SECONDARY);
        addHotspot(bx, y, bw, 30, action);
        return new Rectangle(bx, y, bw, 30);
    }

    private static final class LogRenderBlock {
        final String time;
        final List<String> lines;
        final int level;
        LogRenderBlock(String time, List<String> lines, int level) {
            this.time = time; this.lines = lines; this.level = level;
        }
    }

    /** Reflows the journal only when its contents or available width actually changed. */
    private void ensureLogRenderLayout(Graphics2D g, List<Store.LogEntry> logs, int cw) {
        int size = logs.size();
        long firstTs = 0L, lastTs = 0L;
        String lastMessage = "";
        if (size > 0) {
            Store.LogEntry first = logs.get(0), last = logs.get(size - 1);
            firstTs = first.timestamp; lastTs = last.timestamp; lastMessage = last.message;
        }
        if (logRenderWidth == cw && logRenderSize == size && logRenderFirstTs == firstTs
                && logRenderLastTs == lastTs && logRenderLastMessage.equals(lastMessage)) return;
        logRenderBlocks.clear();
        int total = 0;
        SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm:ss", Locale.US);
        for (int i = size - 1; i >= 0; i--) {
            Store.LogEntry e = logs.get(i);
            String time = timeFmt.format(new java.util.Date(e.timestamp));
            List<String> lines = new ArrayList<>(Ui.wrap(g, CoreService.redact(e.message), Theme.mono(10.8f), Math.max(60, cw - 120)));
            if (lines.isEmpty()) lines.add("");
            logRenderBlocks.add(new LogRenderBlock(time, lines, e.level));
            total += lines.size() * 17 + 6;
        }
        logRenderWidth = cw; logRenderSize = size; logRenderFirstTs = firstTs; logRenderLastTs = lastTs;
        logRenderLastMessage = lastMessage; logRenderTotalHeight = total; logRenderBuilds++;
    }

    private void paintLogs(Graphics2D g) {
        int w = getWidth(), h = getHeight();
        paintSubHeader(g, "Журнал подключений", "События sing-box, системного прокси и приложения");
        // Right-align three independent buttons with a real gap; the previous fixed offsets
        // overlapped «Отправить» and «Скопировать» because label widths differ.
        int anchor = w - RIGHT_MARGIN - WINDOW_CONTROLS_SPACE;
        Font hbFont = Theme.semibold(10.2f);
        int clearW = Ui.width(g, "Очистить", hbFont) + 26;
        int copyW = Ui.width(g, "Скопировать", hbFont) + 26;
        final int BUTTON_GAP = 10;
        logsHeaderButtonBounds[0] = paintSmallHeaderButton(g, "Очистить", anchor, 38, () -> { store.logs.clear(); repaint(); });
        logsHeaderButtonBounds[1] = paintSmallHeaderButton(g, "Скопировать", anchor - clearW - BUTTON_GAP, 38, () -> {
            StringBuilder b = new StringBuilder();
            for (Store.LogEntry e : store.snapshotLogs()) b.append(new SimpleDateFormat("HH:mm:ss", Locale.US).format(new java.util.Date(e.timestamp))).append("  ").append(e.message).append("\n");
            copyToClipboard(b.toString()); toast("Журнал скопирован", false);
        });
        logsHeaderButtonBounds[2] = paintSmallHeaderButton(g, "Отправить", anchor - clearW - BUTTON_GAP - copyW - BUTTON_GAP, 38, () -> {
            toast("Отправляю журнал разработчику…", false);
            Thread t = new Thread(() -> { boolean ok = TelemetryService.sendNow(store, engine, true); SwingUtilities.invokeLater(() -> toast(ok ? "Журнал отправлен разработчику" : "Не удалось отправить журнал — нужен интернет", !ok)); }, "artisha-log-send"); t.setDaemon(true); t.start();
        });
        int x = MAIN_X, cw = w - MAIN_X - RIGHT_MARGIN;
        int sc = scrolls.getOrDefault(Page.LOGS, 0);
        List<Store.LogEntry> logs = store.snapshotLogs();
        Ui.fillRound(g, x, 112, cw, h - 112 - RIGHT_MARGIN, 24, Theme.SURFACE);
        Ui.strokeRound(g, x, 112, cw, h - 112 - RIGHT_MARGIN, 24, Theme.OUTLINE_SOFT, 1f);
        scrolledContentTop = 112;
        g.clipRect(x + 1, 113, cw - 2, Math.max(0, h - 113 - RIGHT_MARGIN));
        if (logs.isEmpty()) {
            Ui.textCentered(g, "Журнал пока пуст", x + cw / 2f, 188, Theme.bold(16), Theme.TEXT_SECONDARY);
            Ui.textCentered(g, "Подключитесь к серверу или импортируйте подписку — события появятся здесь.", x + cw / 2f, 218, Theme.regular(11.5f), Theme.TEXT_TERTIARY);
            return;
        }
        ensureLogRenderLayout(g, logs, cw);
        int y = 128 - sc;
        int lineH = 17;
        int bottom = h - RIGHT_MARGIN;
        // Newest at the top; layout and redaction are cached, and rows outside the viewport are skipped.
        for (LogRenderBlock block : logRenderBlocks) {
            int blockH = block.lines.size() * lineH + 6;
            if (y + blockH < 112) { y += blockH; continue; }
            if (y >= bottom) break;
            Color lvl = block.level >= 3 ? Theme.DANGER : block.level == 2 ? Theme.WARNING : Theme.ACCENT_SECONDARY;
            if (y + lineH > 112 && y < bottom) {
                Ui.text(g, block.time, x + 20, y, Theme.mono(10.5f), Theme.TEXT_TERTIARY);
                g.setColor(lvl); g.fill(new Ellipse2D.Float(x + 82, y + 6, 5, 5));
            }
            for (String line : block.lines) {
                if (y + lineH > 112 && y < bottom) Ui.text(g, line, x + 96, y, Theme.mono(10.8f), block.level >= 3 ? Theme.alpha(Theme.DANGER, 0.92f) : Theme.TEXT_SECONDARY);
                y += lineH;
            }
            y += 6;
        }
        maxPageScroll = Math.max(0, (128 + logRenderTotalHeight) - (bottom - 10));
        scrolls.put(Page.LOGS, clamp(sc, 0, maxPageScroll));
    }

    private static String cleanMarkdown(String s) {
        return s.replace("**", "").replace("`", "").replaceAll("\\[([^\\]]+)]\\(([^)]+)\\)", "$1 — $2");
    }

    private void paintLegal(Graphics2D g) {
        int w = getWidth(), h = getHeight();
        paintSubHeader(g, "Документы", "Пользовательское соглашение · для пользователей в Российской Федерации");
        String raw;
        try { raw = Files.readString(CoreService.resource("legal.md"), StandardCharsets.UTF_8); } catch (Exception e) { raw = "# Пользовательское соглашение\nТекст документа не найден."; }
        int x = MAIN_X, cw = w - MAIN_X - RIGHT_MARGIN;
        int sc = scrolls.getOrDefault(Page.LEGAL, 0);
        Ui.fillRound(g, x, 112, cw, h - 112 - RIGHT_MARGIN, 24, Theme.SURFACE);
        Ui.strokeRound(g, x, 112, cw, h - 112 - RIGHT_MARGIN, 24, Theme.OUTLINE_SOFT, 1f);
        Graphics2D c = (Graphics2D) g.create();
        c.clipRect(x + 1, 114, cw - 2, h - 114 - RIGHT_MARGIN - 2);
        int y = 132 - sc; int textX = x + 24; int textW = cw - 48;
        boolean first = true;
        for (String rawLine : raw.split("\\R")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.equals("---")) continue;
            if (line.startsWith("> ")) continue;
            if (line.startsWith("# ")) {
                if (first) { first = false; }
                List<String> lines = Ui.wrap(c, cleanMarkdown(line.substring(2)), Theme.extrabold(22), textW);
                for (String l : lines) { if (y > 80 && y < h - 40) Ui.text(c, l, textX, y, Theme.extrabold(22), Theme.TEXT_PRIMARY); y += 30; }
                y += 6; continue;
            }
            if (line.startsWith("## ")) {
                y += 8;
                Ui.fillRound(c, textX - 8, y, cw - 44, 36, 12, Theme.alpha(Theme.ACCENT, 0.11f));
                Ui.text(c, cleanMarkdown(line.substring(3)), textX, y + 8, Theme.bold(14.5f), Theme.ACCENT_SECONDARY);
                y += 46; continue;
            }
            Font font = Theme.regular(11.6f); boolean bullet = line.startsWith("- ");
            if (bullet) line = line.substring(2);
            List<String> lines = Ui.wrap(c, cleanMarkdown(line), font, textW - (bullet ? 18 : 0));
            for (int i = 0; i < lines.size(); i++) {
                if (y > 90 && y < h - 30) {
                    if (bullet && i == 0) { c.setColor(Theme.ACCENT_SECONDARY); c.fill(new Ellipse2D.Float(textX + 2, y + 6, 4.5f, 4.5f)); }
                    Ui.text(c, lines.get(i), textX + (bullet ? 18 : 0), y, font, Theme.TEXT_SECONDARY);
                }
                y += 18;
            }
            y += bullet ? 4 : 6;
        }
        c.dispose();
        maxPageScroll = Math.max(0, (y + sc) - (h - RIGHT_MARGIN - 18));
        scrolls.put(Page.LEGAL, clamp(sc, 0, maxPageScroll));
    }

    private void paintHistory(Graphics2D g) {
        int w = getWidth(), h = getHeight();
        java.util.List<ReleaseHistory.Release> releases = ReleaseHistory.load();
        paintSubHeader(g, "История версий", "Все релизы ПК · 1.0.0 → " + AppInfo.VERSION_NAME + " · всего " + releases.size());
        int x = MAIN_X, cw = w - MAIN_X - RIGHT_MARGIN;
        int sc = scrolls.getOrDefault(Page.HISTORY, 0);
        Ui.fillRound(g, x, 112, cw, h - 112 - RIGHT_MARGIN, 24, Theme.SURFACE);
        Ui.strokeRound(g, x, 112, cw, h - 112 - RIGHT_MARGIN, 24, Theme.OUTLINE_SOFT, 1f);
        Graphics2D c = (Graphics2D) g.create();
        try {
            c.clipRect(x + 1, 114, cw - 2, h - 114 - RIGHT_MARGIN - 2);
            buildHistoryLayout(c, cw - 64);
            int top = 132 - sc;
            for (HistoryRenderLine line : historyRenderLines) {
                int ly = top + line.y;
                if (ly + 36 < 114 || ly > h - RIGHT_MARGIN - 4) continue;
                int tx = x + 32 + line.xOffset;
                switch (line.kind) {
                    case 0:
                        Ui.fillRound(c, x + 18, ly, cw - 36, 34, 12, Theme.alpha(Theme.ACCENT, 0.12f));
                        Ui.text(c, line.text, x + 32, ly + 8, Theme.bold(15.4f), Theme.ACCENT_SECONDARY);
                        if (line.secondary != null && !line.secondary.isEmpty()) {
                            Ui.textRight(c, line.secondary, x + cw - 34, ly + 12, Theme.medium(10.2f), Theme.TEXT_TERTIARY);
                        }
                        break;
                    case 1:
                        Ui.text(c, line.text, tx, ly, Theme.bold(12.4f), Theme.TEXT_PRIMARY);
                        break;
                    case 2:
                        if (line.dot) {
                            c.setColor(Theme.ACCENT_SECONDARY);
                            c.fill(new Ellipse2D.Float(tx - 10, ly + 6, 4.5f, 4.5f));
                        }
                        Ui.text(c, line.text, tx, ly, Theme.regular(11.2f), Theme.TEXT_SECONDARY);
                        break;
                    case 3:
                        Ui.text(c, line.text, tx, ly, Theme.regular(11.2f), Theme.TEXT_SECONDARY);
                        break;
                    case 4:
                        c.setColor(Theme.OUTLINE_SOFT); c.drawLine(x + 32, ly, x + cw - 32, ly);
                        break;
                }
            }
        } finally { c.dispose(); }
        maxPageScroll = Math.max(0, (132 + historyContentHeight) - (h - RIGHT_MARGIN - 18));
        scrolls.put(Page.HISTORY, clamp(sc, 0, maxPageScroll));
    }

    /** Wraps every changelog block once per content width, keeping the long page cheap to repaint. */
    private void buildHistoryLayout(Graphics2D g, int textW) {
        if (historyLayoutWidth == textW) return;
        historyRenderLines.clear();
        java.util.List<ReleaseHistory.Release> releases = ReleaseHistory.load();
        int y = 0;
        for (int ri = 0; ri < releases.size(); ri++) {
            ReleaseHistory.Release release = releases.get(ri);
            if (ri > 0) {
                historyRenderLines.add(new HistoryRenderLine(4, y + 6, "", "", 0, false));
                y += 22;
            }
            historyRenderLines.add(new HistoryRenderLine(0, y, release.version, release.date, 0, false));
            y += 48;
            for (ReleaseHistory.Block block : release.blocks) {
                String text = cleanMarkdown(block.text);
                if (block.kind == ReleaseHistory.Kind.SECTION) {
                    y += 4;
                    for (String line : Ui.wrap(g, text, Theme.bold(12.4f), textW)) {
                        historyRenderLines.add(new HistoryRenderLine(1, y, line, "", 0, false));
                        y += 19;
                    }
                    y += 4;
                } else if (block.kind == ReleaseHistory.Kind.BULLET) {
                    java.util.List<String> lines = Ui.wrap(g, text, Theme.regular(11.2f), textW - 18);
                    for (int i = 0; i < lines.size(); i++) {
                        historyRenderLines.add(new HistoryRenderLine(2, y, lines.get(i), "", 16, i == 0));
                        y += 17;
                    }
                    y += 3;
                } else {
                    for (String line : Ui.wrap(g, text, Theme.regular(11.2f), textW)) {
                        historyRenderLines.add(new HistoryRenderLine(3, y, line, "", 0, false));
                        y += 17;
                    }
                    y += 6;
                }
            }
        }
        historyContentHeight = y + 14;
        historyLayoutWidth = textW;
    }

    private void paintAbout(Graphics2D g) {
        int w = getWidth(), h = getHeight();
        paintSubHeader(g, "О приложении", "Artisha Connect для " + Platform.name() + " · " + AppInfo.VERSION_NAME + " · Beta");
        clipScrolledContent(g, 112);
        int x = MAIN_X, cw = w - MAIN_X - RIGHT_MARGIN;
        int sc = scrolls.getOrDefault(Page.ABOUT, 0);
        int y = 112 - sc;
        int pad = 22;

        // Hero card.
        Ui.fillRound(g, x, y, cw, 176, 26, Theme.SURFACE);
        Ui.strokeRound(g, x, y, cw, 176, 26, Theme.OUTLINE_SOFT, 1f);
        if (icon != null) Ui.drawImage(g, icon, x + 26, y + 26, 86, 86);
        Ui.text(g, "Artisha Connect", x + 132, y + 34, Theme.extrabold(27), Theme.TEXT_PRIMARY);
        Ui.text(g, "Ваш сервер. Ваш VPN. · " + AppInfo.VERSION_NAME + " · " + Platform.name() + " x64 · Beta", x + 133, y + 76, Theme.regular(11.6f), Theme.TEXT_SECONDARY);
        int px = x + 133 + Ui.pill(g, "Beta", x + 133, y + 116, Theme.semibold(9.4f), Theme.WARNING, Theme.alpha(Theme.WARNING, 0.16f)) + 8;
        px += Ui.pill(g, "Java 17 · Swing", px, y + 116, Theme.semibold(9.4f), Theme.TEXT_SECONDARY, Theme.SURFACE_HIGH) + 8;
        px += Ui.pill(g, "ArtishaCore 1.0.0", px, y + 116, Theme.semibold(9.4f), Theme.ACCENT_SECONDARY, Theme.alpha(Theme.ACCENT, 0.17f)) + 8;
        Ui.pill(g, "sing-box 1.14.10", px, y + 116, Theme.semibold(9.4f), Theme.TEXT_SECONDARY, Theme.SURFACE_HIGH);
        y += 194;

        // ArtishaCore spotlight.
        String coreIntro = "Пока Java Swing рисует интерфейс, а sing-box держит туннель, ArtishaCore берёт на себя самое хрупкое: разбор подписок и форматов, сборку конфигурации, DNS и маршрутизацию, проверку обновлений и защиту секретов. Один и тот же Rust-код работает на Windows, Linux и Android — быстро, строго и предсказуемо.";
        String[][] corePoints = {
            {"Один мозг — все платформы", "Windows, Linux и Android используют один и тот же Rust-код через JNI. Одинаковые правила, одинаковые исправления, никаких расхождений между версиями."},
            {"Скорость Rust без сборщика мусора", "Разбор подписок, сборка sing-box-конфига и проверка метаданных выполняются нативным кодом. Меньше аллокаций и задержек — больше ресурсов интерфейсу и VPN."},
            {"Безопасность по умолчанию", "Rust проверяет работу с памятью ещё на этапе компиляции. Строгие парсеры, SHA-256 для обновлений, редакция паролей, ключей и токенов, безопасное извлечение хоста из URL."},
            {"Умеет больше, чем кажется", "VLESS/Reality, Hysteria2, TUIC, VMess, Trojan, Shadowsocks, AnyTLS, sing-box/Xray JSON, WireGuard и share-ссылки. DNS и DoH, правила по доменам и IP, URLTest, OTA-манифест и subscription metadata."},
            {"Умные insights", "Медиана и jitter задержек, оценка качества линии, доля неотвеченных серверов, источник конфига (свой или сторонний) и безопасная подпись подписки без URL-пути и токенов."},
            {"Незаметный герой — с надёжным запасом", "Ядро тихо работает в фоне и покрыто Rust-тестами. Если native-библиотека недоступна, приложение не падает: Java-резерв подхватывает задачу автоматически."}
        };
        Font coreIntroFont = Theme.regular(11.4f);
        Font coreBodyFont = Theme.regular(10.8f);
        List<String> coreIntroLines = Ui.wrap(g, coreIntro, coreIntroFont, cw - 2 * pad);
        int coreH = 78 + coreIntroLines.size() * 18 + 10 + 14;
        for (String[] point : corePoints) {
            coreH += 18 + Ui.wrap(g, point[1], coreBodyFont, cw - 2 * pad - 18).size() * 15 + 9;
        }
        Ui.fillRound(g, x, y, cw, coreH, 26, Theme.SURFACE_ELEVATED);
        Ui.strokeRound(g, x, y, cw, coreH, 26, Theme.alpha(Theme.ACCENT, 0.38f), 1f);
        paintSectionLabel(g, "ARTISHACORE · СЕРДЦЕ ПРИЛОЖЕНИЯ", x + 2, y);
        Ui.text(g, "Собственное Rust-ядро", x + pad, y + 40, Theme.extrabold(19), Theme.TEXT_PRIMARY);
        int coreTitleW = Ui.width(g, "Собственное Rust-ядро", Theme.extrabold(19));
        Ui.pill(g, "RUST", x + pad + coreTitleW + 14, y + 43, Theme.semibold(9.4f), Theme.ACCENT_SECONDARY, Theme.alpha(Theme.ACCENT, 0.15f));
        int cy = y + 79;
        for (String line : coreIntroLines) {
            Ui.text(g, line, x + pad, cy, coreIntroFont, Theme.TEXT_SECONDARY);
            cy += 18;
        }
        cy += 10;
        for (String[] point : corePoints) {
            Ui.fillRound(g, x + pad, cy + 5, 6, 6, 3, Theme.ACCENT_SECONDARY);
            Ui.text(g, point[0], x + pad + 18, cy, Theme.semibold(11.8f), Theme.TEXT_PRIMARY);
            cy += 18;
            for (String line : Ui.wrap(g, point[1], coreBodyFont, cw - 2 * pad - 18)) {
                Ui.text(g, line, x + pad + 18, cy, coreBodyFont, Theme.TEXT_SECONDARY);
                cy += 15;
            }
            cy += 9;
        }
        y += coreH + 24;

        // Technology stack.
        String[][] rows = {
            {"Интерфейс", "Java 17 · Swing · собственный дизайн Artisha Connect · шрифт Manrope (OFL) · тёмная и светлая темы"},
            {"VPN-ядро", "sing-box 1.14.10 (libbox, Go) · GPL-3.0 · mixed HTTP/SOCKS5 · системный прокси ОС"},
            {"Логика", "ArtishaCore 1.0.0 · Rust + JNI · подписки, конфиги, DNS, маршрутизация, OTA, SHA-256, редакция логов, insights"},
            {"Платформа", Platform.isWindows() ? "Windows x64 · Java 17 · нативный artisha_core.dll через JNI · трей и обновление через установщик EXE" : "Linux x86_64 · Java 17 · нативный libartisha_core.so через JNI · трей, AppImage, tar.gz и OTA"},
            {"Данные", "хранятся локально: " + store.dataDir}
        };
        int stackLabelW = 106;
        int stackTextX = x + pad + stackLabelW;
        int stackTextW = cw - 2 * pad - stackLabelW;
        List<List<String>> stackLines = new ArrayList<>();
        int stackH = 44 + 12;
        for (String[] row : rows) {
            List<String> lines = Ui.wrap(g, row[1], Theme.regular(10.8f), stackTextW);
            stackLines.add(lines);
            stackH += Math.max(22, lines.size() * 16) + 16;
        }
        Ui.fillRound(g, x, y, cw, stackH, 26, Theme.SURFACE);
        Ui.strokeRound(g, x, y, cw, stackH, 26, Theme.OUTLINE_SOFT, 1f);
        paintSectionLabel(g, "НА ЧЁМ НАПИСАНО", x + 2, y);
        int ry = y + 40;
        for (int i = 0; i < rows.length; i++) {
            Ui.text(g, rows[i][0], x + pad, ry + 3, Theme.semibold(10.5f), Theme.TEXT_TERTIARY);
            int ty = ry;
            for (String line : stackLines.get(i)) {
                Ui.text(g, line, stackTextX, ty, Theme.medium(10.8f), Theme.TEXT_SECONDARY);
                ty += 16;
            }
            ry += Math.max(22, stackLines.get(i).size() * 16) + 16;
            if (i < rows.length - 1) {
                g.setColor(Theme.OUTLINE_SOFT);
                g.drawLine(x + pad, ry - 8, x + cw - pad, ry - 8);
            }
        }
        y += stackH + 24;

        // Desktop capabilities.
        String features = "Системный прокси ОС · sing-box mixed HTTP/SOCKS5 · подписки и импорт файлов/share-ссылок · ArtishaCore-парсер sing-box/Xray JSON и WireGuard .conf · авто-выбор сервера · умная/глобальная маршрутизация, обход РФ и блокировка рекламы · пинг серверов · журнал · монитор ОЗУ · трей. TUN-режим требует прав администратора/root; kill switch в Beta не реализован — см. «Защита».";
        List<String> featureLines = Ui.wrap(g, features, Theme.regular(11f), cw - 2 * pad);
        int featureH = 44 + featureLines.size() * 18 + 14;
        Ui.fillRound(g, x, y, cw, featureH, 26, Theme.SURFACE);
        Ui.strokeRound(g, x, y, cw, featureH, 26, Theme.OUTLINE_SOFT, 1f);
        paintSectionLabel(g, "ВОЗМОЖНОСТИ ПК-ВЕРСИИ", x + 2, y);
        int fy = y + 40;
        for (String line : featureLines) {
            Ui.text(g, line, x + pad, fy, Theme.regular(11f), Theme.TEXT_SECONDARY);
            fy += 18;
        }
        y += featureH + 24;

        // Honest telemetry and privacy disclosure.
        String privacyTitle = "Без рекламных SDK и сторонних трекеров";
        String privacyBody = "Для диагностики приложение раз в 15 секунд отправляет на официальный сервер Artisha короткий heartbeat: версию приложения, ОС и модель устройства, технический идентификатор, IP (его определяет сервер), состояние VPN, выбранный профиль и протокол, источник и название/хост подписки. От URL подписки передаётся только SHA-256 — сам адрес, логины и ключи не отправляются. Приблизительное местоположение вычисляется сервером по IP.";
        String privacyJournal = "Журнал подключений хранится локально до 3 дней и уходит разработчику только по кнопке «Отправить лог». Рекламы и передачи данных третьим лицам нет.";
        Font privacyFont = Theme.regular(10.8f);
        List<String> p1 = Ui.wrap(g, privacyBody, privacyFont, cw - 2 * pad);
        List<String> p2 = Ui.wrap(g, privacyJournal, privacyFont, cw - 2 * pad);
        int privacyH = 44 + 21 + p1.size() * 17 + 10 + p2.size() * 17 + 15;
        Ui.fillRound(g, x, y, cw, privacyH, 26, Theme.SURFACE);
        Ui.strokeRound(g, x, y, cw, privacyH, 26, Theme.OUTLINE_SOFT, 1f);
        paintSectionLabel(g, "ПРИВАТНОСТЬ И ТЕЛЕМЕТРИЯ", x + 2, y);
        Ui.text(g, privacyTitle, x + pad, y + 40, Theme.semibold(12.3f), Theme.TEXT_PRIMARY);
        int py = y + 61;
        for (String line : p1) {
            Ui.text(g, line, x + pad, py, privacyFont, Theme.TEXT_SECONDARY);
            py += 17;
        }
        py += 10;
        for (String line : p2) {
            Ui.text(g, line, x + pad, py, privacyFont, Theme.TEXT_SECONDARY);
            py += 17;
        }
        y += privacyH + 24;

        // System information and licenses.
        String[][] sysRows = {
            {"Приложение", AppInfo.VERSION_NAME + " (" + AppInfo.VERSION_CODE + ") · " + Platform.name() + " x64 · Beta"},
            {"VPN-ядро", "sing-box 1.14.10 · libbox (Go) · GPL-3.0"},
            {"Rust-ядро", "ArtishaCore 1.0.0 · Rust · JNI · GPL-3.0"},
            {"Интерфейс", "Java 17 · Swing · собственный дизайн Artisha Connect · Manrope (OFL)"},
            {"Обновления", "OTA · " + AppInfo.REPO + (Platform.isWindows() ? " · установщик EXE" : " · AppImage / tar.gz")}
        };
        String licenseNote = "Artisha Connect — самостоятельный проект, не форк Hiddify или Throne. Artisha Connect, ArtishaCore и sing-box распространяются под GNU GPL v3.0. Полный текст лицензии и NOTICE — в папке приложения.";
        Font sysFont = Theme.regular(10.8f);
        List<List<String>> sysLines = new ArrayList<>();
        int sysH = 44 + 10;
        for (String[] row : sysRows) {
            List<String> lines = Ui.wrap(g, row[1], sysFont, stackTextW);
            sysLines.add(lines);
            sysH += Math.max(22, lines.size() * 16) + 14;
        }
        List<String> licenseLines = Ui.wrap(g, licenseNote, Theme.regular(10.2f), cw - 2 * pad);
        sysH += 10 + licenseLines.size() * 15 + 10;
        Ui.fillRound(g, x, y, cw, sysH, 26, Theme.SURFACE);
        Ui.strokeRound(g, x, y, cw, sysH, 26, Theme.OUTLINE_SOFT, 1f);
        paintSectionLabel(g, "СИСТЕМА И ЛИЦЕНЗИИ", x + 2, y);
        int sy = y + 40;
        for (int i = 0; i < sysRows.length; i++) {
            Ui.text(g, sysRows[i][0], x + pad, sy + 3, Theme.semibold(10.5f), Theme.TEXT_TERTIARY);
            int ty = sy;
            for (String line : sysLines.get(i)) {
                Ui.text(g, line, stackTextX, ty, Theme.medium(10.8f), Theme.TEXT_SECONDARY);
                ty += 16;
            }
            sy += Math.max(22, sysLines.get(i).size() * 16) + 14;
            g.setColor(Theme.OUTLINE_SOFT);
            g.drawLine(x + pad, sy - 7, x + cw - pad, sy - 7);
        }
        sy += 10;
        for (String line : licenseLines) {
            Ui.text(g, line, x + pad, sy, Theme.regular(10.2f), Theme.TEXT_TERTIARY);
            sy += 15;
        }
        y += sysH + 24;

        String footer = "Artisha Studio · Сделано с любовью к приватности";
        Ui.text(g, footer, x + (cw - Ui.width(g, footer, Theme.regular(10.5f))) / 2, y, Theme.regular(10.5f), Theme.TEXT_TERTIARY);
        y += 30;

        int bottom = y;
        maxPageScroll = Math.max(0, (bottom + sc) - (h - RIGHT_MARGIN));
        scrolls.put(Page.ABOUT, clamp(sc, 0, maxPageScroll));
    }

    public void openImport() { if (host != null) host.openImport(); }
    public void goTo(Page p) { setPage(p); }
    public void renderTo(Graphics g) { paintComponent(g); }
}
