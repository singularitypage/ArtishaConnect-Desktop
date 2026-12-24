using System.Diagnostics;
using System.Globalization;
using System.Net.Http;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Interactivity;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Media.Imaging;
using Avalonia.Threading;

namespace ArtishaConnectLab;

public partial class MainWindow : Window
{
    private const string AppVersion = "1.0.16-beta";
    private readonly LabStore _store;
    private readonly LabEngine _engine;
    private readonly DispatcherTimer _timer;
    private readonly Dictionary<string, int> _latency = new();
    private readonly List<string> _activeProcesses = new();
    private bool _loading = true;
    private string _page = "home";
    private string _previousPage = "more";
    private string? _renderDir;
    private Border? _toast;
    private DateTime _toastUntil;
    private bool _legalBuilt;
    private DateTime _lastMemorySample;
    private long _memoryWorkingSet;
    private long _memoryTotal;
    private long _memoryAvailable;
    private bool _processesScanning;
    private long _lastProcessScan;

    public MainWindow(LabStore store)
    {
        _store = store;
        InitializeComponent();
        AvaloniaChannel.SetEnabled(true);
        _engine = new LabEngine(store);
        _engine.Changed += () => Dispatcher.UIThread.Post(UpdateAll);
        LoadedSettings();
        if (_store.IsDemo) { _engine.SetDemoState(LabEngineState.Connected, 6_849_000_000, 1_024_000_000, DateTime.Now.AddMilliseconds(-22_998_000), 5_100_000, 1_013_000); _latency["demo-vless"] = 46; _latency["demo-hy2"] = 52; _latency["demo-tuic"] = 64; _latency["demo-vmess"] = 58; _latency["demo-trojan"] = 46; _activeProcesses.AddRange(new[] { "chrome.exe", "discord.exe", "explorer.exe", "roblox.exe", "steam.exe", "telegram.exe" }); }
        UpdateAll();
        _timer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(1) };
        _timer.Tick += (_, _) => { UpdateLive(); };
        _timer.Start();
        Opened += async (_, _) => { if (_renderDir != null) await RenderAll(); };
        Closing += (_, _) => _engine.Shutdown();
        if (!_store.IsDemo && _store.Data.Settings.AutoConnect && _store.Data.SelectedProfile != null)
            DispatcherTimer.RunOnce(() => _engine.ConnectAsync(), TimeSpan.FromSeconds(1.2));
        _ = CheckUpdatesOnStartupAsync();
    }

    public void Shutdown() => _engine.Shutdown();
    public void BeginRender(string dir) { _renderDir = dir; Directory.CreateDirectory(dir); }

    private void LoadedSettings()
    {
        _loading = true;
        var s = _store.Data.Settings;
        AvaloniaChannelToggle.IsChecked = true;
        DiscordDesignToggle.IsChecked = s.ExperimentalDesign;
        LightThemeToggle.IsChecked = string.Equals(s.ThemeMode, "LIGHT", StringComparison.OrdinalIgnoreCase);
        NewYearToggle.IsChecked = s.NewYearTheme;
        ShowMemoryToggle.IsChecked = s.ShowMemoryUsage;
        BypassRuToggle.IsChecked = s.BypassRu;
        BlockAdsToggle.IsChecked = s.BlockAds;
        AutoSelectToggle.IsChecked = s.AutoSelectServer;
        AutoConnectToggle.IsChecked = s.AutoConnect;
        _loading = false;
    }

    private static string Formats(long bytes)
    {
        long b = Math.Max(0, bytes);
        if (b < 1024) return b + " Б";
        string[] units = { "КБ", "МБ", "ГБ", "ТБ" };
        double v = b / 1024.0; int i = 0;
        while (v >= 1024 && i < units.Length - 1) { v /= 1024; i++; }
        double r = Math.Round(v * 10.0) / 10.0;
        string s = Math.Abs(r - Math.Round(r)) < 0.05 ? ((long)r).ToString(CultureInfo.InvariantCulture) : r.ToString("0.0", CultureInfo.GetCultureInfo("ru-RU"));
        return s + " " + units[i];
    }

    private static string FormatDuration(DateTime connectedAt)
    {
        if (connectedAt <= DateTime.MinValue) return "00:00";
        long s = Math.Max(0, (long)(DateTime.Now - connectedAt).TotalSeconds);
        long hh = s / 3600, mm = (s % 3600) / 60, ss = s % 60;
        return hh > 0 ? $"{hh:00}:{mm:00}:{ss:00}" : $"{mm:00}:{ss:00}";
    }

    private static string ShortDate(long milliseconds)
    {
        if (milliseconds <= 0) return "—";
        return DateTimeOffset.FromUnixTimeMilliseconds(milliseconds).ToLocalTime().ToString("dd.MM.yyyy", CultureInfo.InvariantCulture);
    }

    private static string ShortDateTime(long milliseconds)
    {
        if (milliseconds <= 0) return "—";
        return DateTimeOffset.FromUnixTimeMilliseconds(milliseconds).ToLocalTime().ToString("dd.MM.yyyy HH:mm", CultureInfo.InvariantCulture);
    }

    private Color StateColor(LabEngineState st) => st switch
    {
        LabEngineState.Connected => ThemeManager.GetColor("CONNECTED"),
        LabEngineState.Connecting or LabEngineState.Disconnecting => ThemeManager.GetColor("WARNING"),
        LabEngineState.Error => ThemeManager.GetColor("DANGER"),
        _ => ThemeManager.GetColor("TEXT_TERTIARY")
    };

    private static string StateWord(LabEngineState st) => st switch
    {
        LabEngineState.Connected => "Подключено",
        LabEngineState.Connecting => "Подключение…",
        LabEngineState.Disconnecting => "Отключение…",
        LabEngineState.Error => "Ошибка",
        _ => "Отключено"
    };

    private int? BestLatency()
    {
        int? best = null;
        foreach (var v in _latency.Values) if (v > 0 && (best == null || v < best)) best = v;
        return best;
    }

    private void UpdateAll()
    {
        var s = _store.Data.Settings;
        var st = _engine.State;
        var selected = st == LabEngineState.Connected && !string.IsNullOrEmpty(s.SelectedProfileId) ? _store.Data.SelectedProfile : _store.Data.SelectedProfile;
        var color = StateColor(st);
        SidebarDot.Background = new SolidColorBrush(color);
        SidebarStateText.Text = StateWord(st);
        SidebarSubText.Text = st == LabEngineState.Error ? (string.IsNullOrWhiteSpace(_engine.Error) ? "Проверьте журнал" : _engine.Error) : (selected?.Name ?? "Профиль не выбран");
        bool tun = string.Equals(s.ConnectionMode, "TUN", StringComparison.OrdinalIgnoreCase);
        SidebarModeText.Text = st == LabEngineState.Connected ? (tun ? "TUN (VPN) · WINTUN" : "SYSTEM PROXY · 127.0.0.1:2080") : "РЕЖИМ: " + (tun ? "TUN (WINTUN)" : "СИСТЕМНЫЙ ПРОКСИ");

        string hMain; string hSub; Color hMainColor; string glyph; Color ring;
        if (st == LabEngineState.Connected)
        {
            hMain = s.AutoSelectServer ? "Авто · лучший сервер" : (selected?.Name ?? "Соединение защищено");
            hSub = s.AutoSelectServer ? "urltest выбирает лучший доступный узел" : (selected == null ? "" : selected.Server + ":" + selected.Port + " · " + selected.ProtocolLabel);
            hMainColor = ThemeManager.GetColor("ACCENT_SECONDARY"); glyph = "shield"; ring = ThemeManager.GetColor("ACCENT_SECONDARY");
        }
        else if (st is LabEngineState.Connecting or LabEngineState.Disconnecting)
        {
            hMain = st == LabEngineState.Connecting ? "Подключение…" : "Отключение…"; hSub = selected?.Name ?? "";
            hMainColor = ThemeManager.GetColor("WARNING"); glyph = "shield"; ring = ThemeManager.GetColor("ACCENT");
        }
        else if (st == LabEngineState.Error)
        {
            hMain = "Ошибка подключения"; hSub = string.IsNullOrWhiteSpace(_engine.Error) ? "Откройте журнал" : _engine.Error;
            hMainColor = ThemeManager.GetColor("DANGER"); glyph = "power"; ring = ThemeManager.GetColor("OUTLINE");
        }
        else
        {
            hMain = "Нажмите для подключения";
            hSub = selected == null ? "Сначала импортируйте подписку или конфиг" : (s.AutoSelectServer ? "Авто · лучший сервер" : selected.Name + " · " + selected.Server);
            hMainColor = ThemeManager.GetColor("TEXT_PRIMARY"); glyph = "power"; ring = ThemeManager.GetColor("OUTLINE");
        }
        HeroMainText.Text = hMain; HeroSubText.Text = hSub; HeroMainText.Foreground = new SolidColorBrush(hMainColor);
        bool ringLit = st == LabEngineState.Connected || st == LabEngineState.Connecting || st == LabEngineState.Disconnecting;
        HeroPowerPath.IsVisible = !ringLit; HeroShieldPath.IsVisible = ringLit;
        HeroArcA.IsVisible = ringLit; HeroArcB.IsVisible = ringLit;
        HeroRing.Stroke = new SolidColorBrush(ring);
        HeroRing.Opacity = st == LabEngineState.Connected ? 1 : 0.86;
        HeroArcA.Stroke = new SolidColorBrush(st == LabEngineState.Connected ? ThemeManager.GetColor("ACCENT_SECONDARY") : ThemeManager.GetColor("ACCENT"));
        HeroArcB.Stroke = new SolidColorBrush(ThemeManager.GetColor("ACCENT"));
        var glyphColor = st == LabEngineState.Error ? ThemeManager.GetColor("DANGER") : st == LabEngineState.Connected ? ThemeManager.GetColor("ACCENT_SECONDARY") : ThemeManager.GetColor("TEXT_SECONDARY");
        HeroPowerPath.Fill = new SolidColorBrush(glyphColor); HeroShieldPath.Stroke = new SolidColorBrush(glyphColor);
        if (st == LabEngineState.Connected)
        {
            var hc = ThemeManager.GetColor("ACCENT_SECONDARY");
            HeroHalo.Fill = new RadialGradientBrush
            {
                Center = new RelativePoint(0.5, 0.5, RelativeUnit.Relative), GradientOrigin = new RelativePoint(0.5, 0.5, RelativeUnit.Relative), Radius = 0.5,
                GradientStops =
                {
                    new GradientStop(Color.FromArgb(0, hc.R, hc.G, hc.B), 0.5),
                    new GradientStop(Color.FromArgb(36, hc.R, hc.G, hc.B), 0.77),
                    new GradientStop(Color.FromArgb(0, hc.R, hc.G, hc.B), 1)
                }
            };
            HeroHalo.Opacity = 1;
        }
        else HeroHalo.Opacity = 0;

        ModeCard.IsVisible = !s.ShowMemoryUsage;
        MemoryCard.IsVisible = s.ShowMemoryUsage;
        EngineRouteText.Text = (s.RoutingMode == "GLOBAL" ? "Все через прокси" : (s.BypassRu ? "Умная · РФ напрямую" : "Умная")) + (s.BlockAds ? " · без рекламы" : "") + (s.RoutingMode == "SMART" ? "" : "");
        RoutingSmartButton.Classes.Set("active", s.RoutingMode != "GLOBAL");
        RoutingGlobalButton.Classes.Set("active", s.RoutingMode == "GLOBAL");
        ProxyModeButton.Classes.Set("active", !tun);
        TunModeButton.Classes.Set("active", tun);
        SystemModeValue.Text = tun ? "TUN (VPN) · Wintun" : "Системный прокси Windows";
        bool elevated = LabEngine.IsElevated();
        SystemElevationValue.Text = elevated ? "Wintun · администратор" : "Wintun · нужен запуск от администратора";
        SystemElevationValue.Foreground = new SolidColorBrush(elevated ? ThemeManager.GetColor("CONNECTED") : ThemeManager.GetColor("WARNING"));
        ProcessModePillText.Text = tun ? "Текущий режим: TUN (VPN)" : "Текущий режим: системный прокси";
        ProcessModePillText.Foreground = new SolidColorBrush(tun ? ThemeManager.GetColor("CONNECTED") : ThemeManager.GetColor("TEXT_SECONDARY"));

        var (pill, pillColor) = st switch
        {
            LabEngineState.Connected => ("ONLINE" + (BestLatency() is int b ? " · " + b + " МС" : ""), ThemeManager.GetColor("CONNECTED")),
            LabEngineState.Connecting => ("ПОДКЛЮЧЕНИЕ…", ThemeManager.GetColor("WARNING")),
            LabEngineState.Disconnecting => ("ОТКЛЮЧЕНИЕ…", ThemeManager.GetColor("WARNING")),
            LabEngineState.Error => ("ОШИБКА", ThemeManager.GetColor("DANGER")),
            _ => ("STANDBY", ThemeManager.GetColor("TEXT_SECONDARY"))
        };
        StatusPillText.Text = pill; StatusPillText.Foreground = new SolidColorBrush(pillColor); StatusDot.Background = new SolidColorBrush(pillColor); StatusPill.BorderBrush = new SolidColorBrush(Color.FromArgb((byte)(st == LabEngineState.Connected ? 110 : 75), pillColor.R, pillColor.G, pillColor.B));
        StatusPill.IsVisible = _page == "home";
        HeaderActionButton.IsVisible = _page is "locations" or "processes";
        LogsHeaderButtons.IsVisible = _page == "logs";
        BackButton.IsVisible = _page is "logs" or "legal" or "about";
        if (_page == "home") HeaderActionButton.Content = "＋  Добавить"; if (_page == "processes") HeaderActionButton.Content = "＋  Добавить";

        RefreshProfilesUi();
        RefreshUpdateUi();
        UpdateProcessesUi();
        UpdateLive();
    }

    private void UpdateLive()
    {
        var st = _engine.State; bool connected = st == LabEngineState.Connected;
        long down = connected ? _engine.DownloadTotal : 0; long up = connected ? _engine.UploadTotal : 0;
        HeroDownRate.Text = connected ? Formats(_engine.DownloadSpeed) + "/с" : "0 Б/с";
        HeroUpRate.Text = connected ? Formats(_engine.UploadSpeed) + "/с" : "0 Б/с";
        HeroTimerText.Text = connected ? FormatDuration(_engine.ConnectedAt) : "00:00";
        TrafficDownText.Text = Formats(down); TrafficUpText.Text = Formats(up);
        TrafficSessionText.Text = connected ? FormatDuration(_engine.ConnectedAt) : "00:00";
        if (_store.Data.Settings.ShowMemoryUsage) SampleMemory();
    }


    private Subscription? CurrentSubscription()
    {
        var cur = _store.Data.SelectedProfile;
        var sub = cur == null ? null : _store.Data.Subscriptions.FirstOrDefault(s => s.Id == cur.SubscriptionId);
        return sub ?? _store.Data.Subscriptions.FirstOrDefault();
    }

    private static string MaskedUrl(string? url)
    {
        if (string.IsNullOrEmpty(url) || url.Length < 8) return "локальный импорт";
        try { var u = new Uri(url); return (u.Scheme == "https" ? "https" : u.Scheme) + "://" + (string.IsNullOrEmpty(u.Host) ? "••••" : u.Host) + "/••••"; }
        catch { return "https://••••"; }
    }

    private void RefreshProfilesUi()
    {
        var profiles = _store.Data.AllProfiles.ToList();
        var s = _store.Data.Settings;
        var cur = CurrentSubscription();
        if (cur == null)
        {
            SubscriptionCard.IsVisible = false; NoSubscriptionCard.IsVisible = true; LocationsCountLabel.Text = "ВСЕ СЕРВЕРЫ · 0";
        }
        else
        {
            SubscriptionCard.IsVisible = true; NoSubscriptionCard.IsVisible = false;
            SubTitleText.Text = cur.Title;
            SubMetaText.Text = profiles.Count + " профилей · обновлено " + ShortDateTime(cur.UpdatedAt);
            SubUrlText.Text = (cur.Url == null ? "Локальный импорт" : MaskedUrl(cur.Url) + " · " + cur.Url.Length + " символов");
            if (cur.TotalBytes > 0)
            {
                long remain = Math.Max(0, cur.TotalBytes - cur.UsedBytes);
                SubQuotaText.Text = "Осталось " + Formats(remain) + " из " + Formats(cur.TotalBytes) + (cur.ExpiresAt > 0 ? " · до " + ShortDate(cur.ExpiresAt) : "");
                SubQuotaText.Foreground = new SolidColorBrush(ThemeManager.GetColor("ACCENT_SECONDARY"));
            }
            else
            {
                SubQuotaText.Text = cur.Url == null ? "Локальный профиль не требует обновления" : "Квота не указана сервером подписки · интервал " + cur.UpdateIntervalHours + " ч";
                SubQuotaText.Foreground = new SolidColorBrush(ThemeManager.GetColor("TEXT_TERTIARY"));
            }
            SubRefreshButton.IsVisible = cur.Url != null;
            LocationsCountLabel.Text = "ВСЕ СЕРВЕРЫ · " + profiles.Count;
        }
        HomeServersLabel.Text = "СЕРВЕРЫ ПОДКЛЮЧЕНИЯ · " + profiles.Count;
        HomeServerRows.Children.Clear(); LocationServerRows.Children.Clear();
        bool auto = s.AutoSelectServer;
        HomeServerRows.Children.Add(BuildServerRow(null, true, auto));
        LocationServerRows.Children.Add(BuildServerRow(null, true, auto));
        foreach (var p in profiles)
        {
            bool sel = !s.AutoSelectServer && p.Id == s.SelectedProfileId;
            HomeServerRows.Children.Add(BuildServerRow(p, false, sel));
            LocationServerRows.Children.Add(BuildServerRow(p, false, sel));
        }
    }

    private Control BuildServerRow(Profile? p, bool auto, bool selected)
    {
        var border = new Border { Height = 54, CornerRadius = new CornerRadius(15), BorderThickness = new Thickness(1), Background = Brushes.Transparent, BorderBrush = Brushes.Transparent, Cursor = new Cursor(StandardCursorType.Hand) };
        if (selected) { border.Background = ThemeManager.Alpha("ACCENT", 0.10); border.BorderBrush = ThemeManager.Alpha("ACCENT", 0.36); }
        var grid = new Grid { ColumnDefinitions = new ColumnDefinitions("Auto,*,Auto"), Margin = new Thickness(10, 0, 12, 0) };

        var tile = new Border { Width = 34, Height = 34, CornerRadius = new CornerRadius(11), VerticalAlignment = VerticalAlignment.Center, Background = auto ? ThemeManager.Alpha("ACCENT", 0.18) : ThemeManager.Brush("SURFACE_HIGH") };
        tile.Child = new TextBlock { Text = auto ? "⚡" : p!.ProtocolShort, FontSize = auto ? 18 : 8.4, FontWeight = FontWeight.Bold, Foreground = ThemeManager.Brush("ACCENT_SECONDARY"), HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
        grid.Children.Add(tile);

        string title = auto ? "Авто · лучший сервер" : p!.Name;
        string sub = auto ? "Выбирает лучший узел автоматически" : p!.Server + " · " + p.ProtocolLabel + " · " + (p.Type.Equals("hysteria2", StringComparison.OrdinalIgnoreCase) ? "Hysteria2 · QUIC · UDP " + p.Port : p.Subtitle.Replace(" · " + p.Server + ":" + p.Port, " · TCP " + p.Port).Replace("Reality · TCP " + p.Port, "Reality · TCP " + p.Port));
        if (!auto)
        {
            string sec = p.Type.ToLowerInvariant() switch { "hysteria2" => "Hysteria2 · QUIC · UDP " + p.Port, "tuic" => "TUIC · QUIC · UDP " + p.Port, "wireguard" => "WireGuard · UDP " + p.Port, _ => (p.Outbound["tls"] is System.Text.Json.Nodes.JsonObject tls && tls["enabled"]?.GetValue<bool>() == true ? (tls["reality"] is System.Text.Json.Nodes.JsonObject r && r["enabled"]?.GetValue<bool>() == true ? "Reality" : "TLS") + " · TCP " + p.Port : "TCP " + p.Port) };
            sub = p.Server + " · " + p.ProtocolLabel + " · " + sec;
        }
        var mid = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Spacing = 0, Margin = new Thickness(10, 0, 0, 0) };
        mid.Children.Add(new TextBlock { Text = title, FontSize = 13.2, FontWeight = FontWeight.SemiBold, Foreground = ThemeManager.Brush("TEXT_PRIMARY"), TextTrimming = TextTrimming.CharacterEllipsis });
        mid.Children.Add(new TextBlock { Text = sub, FontSize = 10.1, Foreground = ThemeManager.Brush("TEXT_TERTIARY"), TextTrimming = TextTrimming.CharacterEllipsis, Margin = new Thickness(0, 1, 0, 0) });
        Grid.SetColumn(mid, 1); grid.Children.Add(mid);

        var right = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center, Spacing = 8 };
        if (auto)
        {
            var pill = new Border { Background = ThemeManager.Alpha("ACCENT", 0.18), CornerRadius = new CornerRadius(11), Padding = new Thickness(9, 4), Child = new TextBlock { Text = "AUTO", FontSize = 9, FontWeight = FontWeight.SemiBold, Foreground = ThemeManager.Brush("ACCENT_SECONDARY") } };
            right.Children.Add(pill);
            if (BestLatency() is int best) right.Children.Add(new TextBlock { Text = best + " мс", FontSize = 10.2, FontWeight = FontWeight.SemiBold, Foreground = ThemeManager.Brush("CONNECTED"), VerticalAlignment = VerticalAlignment.Center });
        }
        else if (_latency.TryGetValue(p!.Id, out var ms))
        {
            var pill = new Border { Background = ThemeManager.Alpha("CONNECTED", 0.12), CornerRadius = new CornerRadius(12), Padding = new Thickness(9, 4), Child = new TextBlock { Text = ms + " мс", FontSize = 10.4, FontWeight = FontWeight.SemiBold, Foreground = ThemeManager.Brush("CONNECTED") } };
            right.Children.Add(pill);
        }
        var check = new Border { Width = 22, Height = 22, CornerRadius = new CornerRadius(11), BorderThickness = new Thickness(selected ? 0 : 1.8), BorderBrush = ThemeManager.Brush("OUTLINE"), Background = selected ? ThemeManager.Brush("ACCENT") : Brushes.Transparent, Child = selected ? new TextBlock { Text = "✓", FontSize = 14, FontWeight = FontWeight.Bold, Foreground = ThemeManager.Brush("ON_ACCENT"), HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center } : null };
        right.Children.Add(check);
        Grid.SetColumn(right, 2); grid.Children.Add(right);
        border.Child = grid;
        border.PointerPressed += (_, e) => { e.Handled = true; if (auto) SelectAuto(); else SelectProfile(p); };
        return border;
    }

    private async Task RestartIfActiveAsync()
    {
        if (_engine.State is LabEngineState.Connected or LabEngineState.Connecting)
        {
            _engine.DisconnectAsync();
            await Task.Delay(500);
            if (_store.Data.SelectedProfile != null) _engine.ConnectAsync();
        }
        else UpdateAll();
    }

    private void SelectProfile(Profile? p)
    {
        if (p == null) return;
        var s = _store.Data.Settings;
        if (s.SelectedProfileId == p.Id && !s.AutoSelectServer) return;
        s.AutoSelectServer = false; s.SelectedProfileId = p.Id; _store.Save();
        _store.Log("Выбран профиль: " + p.Name + " · " + p.ProtocolLabel + " · " + p.Server + ":" + p.Port);
        UpdateAll();
        _ = RestartIfActiveAsync();
    }

    private void SelectAuto()
    {
        var s = _store.Data.Settings;
        if (s.AutoSelectServer) return;
        s.AutoSelectServer = true; _store.Save();
        _store.Log("Включён авто-выбор лучшего сервера");
        UpdateAll();
        _ = RestartIfActiveAsync();
    }

    private void OnNavHome(object? sender, RoutedEventArgs e) => ShowPage("home");
    private void OnNavLocations(object? sender, RoutedEventArgs e) => ShowPage("locations");
    private void OnNavProtection(object? sender, RoutedEventArgs e) => ShowPage("protection");
    private void OnNavProcesses(object? sender, RoutedEventArgs e) => ShowPage("processes");
    private void OnNavMore(object? sender, RoutedEventArgs e) => ShowPage("more");

    private void ShowPage(string page)
    {
        if (page is "logs" or "legal" or "about") _previousPage = "more";
        _page = page;
        PageHome.IsVisible = page == "home"; PageLocations.IsVisible = page == "locations"; PageProtection.IsVisible = page == "protection"; PageProcesses.IsVisible = page == "processes"; PageMore.IsVisible = page == "more"; PageLogs.IsVisible = page == "logs"; PageLegal.IsVisible = page == "legal"; PageAbout.IsVisible = page == "about";
        (PageTitleText.Text, PageSubtitleText.Text) = page switch
        {
            "home" => ("Главная", "Личный прокси для вашего сервера"),
            "locations" => ("Локации", "Подписки, профили и серверы"),
            "protection" => ("Защита", "Маршрутизация и поведение подключения"),
            "processes" => ("Процессы", "Какие приложения идут напрямую, а какие по маршруту"),
            "more" => ("Ещё", "Настройки и информация"),
            "logs" => ("Журнал подключений", "События sing-box, системного прокси и приложения"),
            "legal" => ("Документы", "Пользовательское соглашение · для пользователей в Российской Федерации"),
            _ => ("О приложении", "Artisha Connect для Windows · 1.0.16-beta · Beta")
        };
        foreach (var (btn, key) in new[] { (NavHome, "home"), (NavLocations, "locations"), (NavProtection, "protection"), (NavProcesses, "processes") }) btn.Classes.Set("active", key == page);
        NavMore.Classes.Set("active", page is "more" or "logs" or "legal" or "about");
        if (page == "logs") { UpdateLogsUi(); }
        if (page == "legal" && !_legalBuilt) BuildLegalUi();
        if (page == "processes") RefreshProcessesView();
        PageScroll.Offset = new Vector(0, 0);
        UpdateAll();
    }

    private void OnBackClick(object? sender, RoutedEventArgs e) => ShowPage(_previousPage);


    private void OnSettingToggleChanged(object? sender, RoutedEventArgs e)
    {
        if (_loading) return;
        var s = _store.Data.Settings;
        bool themeChanged = sender == DiscordDesignToggle || sender == LightThemeToggle;
        s.ExperimentalDesign = DiscordDesignToggle.IsChecked == true;
        s.ThemeMode = LightThemeToggle.IsChecked == true ? "LIGHT" : "DARK";
        s.NewYearTheme = NewYearToggle.IsChecked == true;
        s.ShowMemoryUsage = ShowMemoryToggle.IsChecked == true;
        s.BypassRu = BypassRuToggle.IsChecked == true;
        s.BlockAds = BlockAdsToggle.IsChecked == true;
        bool autoChanged = s.AutoSelectServer != (AutoSelectToggle.IsChecked == true);
        s.AutoSelectServer = AutoSelectToggle.IsChecked == true;
        s.AutoConnect = AutoConnectToggle.IsChecked == true;
        _store.Save();
        if (themeChanged)
        {
            ThemeManager.Apply(s.ThemeMode, s.ExperimentalDesign);
            ApplyRequestedThemeVariant();
        }
        if (s.ShowMemoryUsage) _lastMemorySample = DateTime.MinValue;
        UpdateAll();
        if (autoChanged) _ = RestartIfActiveAsync();
        if (sender == NewYearToggle) Toast(s.NewYearTheme ? "Новогодняя тема включена" : "Новогодняя тема выключена");
        else if (themeChanged) Toast(s.ExperimentalDesign ? "Экспериментальный Discord-дизайн" : "Классический дизайн Artisha");
    }

    private static void ApplyRequestedThemeVariant()
    {
        if (Application.Current != null) Application.Current.RequestedThemeVariant = ThemeManager.IsLight ? Avalonia.Styling.ThemeVariant.Light : Avalonia.Styling.ThemeVariant.Dark;
    }

    private void OnRoutingSmartClick(object? sender, RoutedEventArgs e) => SetRouting("SMART");
    private void OnRoutingGlobalClick(object? sender, RoutedEventArgs e) => SetRouting("GLOBAL");
    private void SetRouting(string mode)
    {
        if (_store.Data.Settings.RoutingMode == mode) return;
        _store.Data.Settings.RoutingMode = mode; _store.Save(); UpdateAll(); _ = RestartIfActiveAsync();
    }

    private void OnProxyModeClick(object? sender, RoutedEventArgs e) => SetConnectionMode("PROXY");
    private void OnTunModeClick(object? sender, RoutedEventArgs e) => SetConnectionMode("TUN");
    private void SetConnectionMode(string mode)
    {
        var s = _store.Data.Settings;
        if (mode == "TUN" && !LabEngine.IsElevated()) { _ = PromptTunElevationAsync(); return; }
        if (string.Equals(s.ConnectionMode, mode, StringComparison.OrdinalIgnoreCase)) return;
        s.ConnectionMode = mode == "TUN" ? "TUN" : "PROXY"; _store.Save(); UpdateAll();
        Toast(mode == "TUN" ? "Режим подключения: TUN (VPN) через Wintun" : "Режим подключения: системный прокси Windows");
        _ = RestartIfActiveAsync();
    }

    private async Task PromptTunElevationAsync()
    {
        bool yes = await ConfirmAsync("Для TUN-режима нужны права администратора.\nПерезапустить Artisha Connect от имени администратора?\nБез TUN голос, игры и QUIC работать не будут.", "Artisha Connect · TUN-режим");
        if (!yes) { Toast("TUN-режим требует прав администратора — оставлен системный прокси", true); return; }
        try
        {
            var exe = Environment.ProcessPath;
            if (string.IsNullOrWhiteSpace(exe) || Path.GetFileNameWithoutExtension(exe).Equals("dotnet", StringComparison.OrdinalIgnoreCase)) throw new InvalidOperationException("Запустите Artisha Connect от имени администратора.");
            _store.Data.Settings.ConnectionMode = "TUN"; _store.Save();
            Process.Start(new ProcessStartInfo { FileName = exe, UseShellExecute = true, Verb = "runas" });
            Shutdown(); Close();
        }
        catch (Exception ex) { Toast("Не удалось запросить права администратора: " + ex.Message, true); }
    }

    private async void OnHeroClick(object? sender, PointerPressedEventArgs e)
    {
        if (e.GetCurrentPoint(this).Properties.IsLeftButtonPressed == false) return;
        e.Handled = true;
        if (_engine.State is LabEngineState.Connected or LabEngineState.Connecting) { _engine.DisconnectAsync(); return; }
        if (_engine.State == LabEngineState.Disconnecting) return;
        if (_store.Data.SelectedProfile == null) { Toast("Сначала добавьте подписку или выберите профиль", true); _ = ShowImportAsync(); return; }
        if (string.Equals(_store.Data.Settings.ConnectionMode, "TUN", StringComparison.OrdinalIgnoreCase) && !LabEngine.IsElevated()) { await PromptTunElevationAsync(); return; }
        _engine.ConnectAsync();
    }

    private void OnHeaderActionClick(object? sender, RoutedEventArgs e)
    {
        if (_page == "processes") _ = AddProcessAsync();
        else _ = ShowImportAsync();
    }

    private void OnSidebarStateClick(object? sender, PointerPressedEventArgs e)
    {
        if (_engine.State == LabEngineState.Error) ShowPage("logs"); else ShowPage("home");
    }

    private async void OnStartPingClick(object? sender, RoutedEventArgs e)
    {
        var profiles = _store.Data.AllProfiles.ToList();
        if (profiles.Count == 0) { Toast("Нет серверов для проверки", true); return; }
        Toast("Проверяю задержку " + profiles.Count + " серверов…");
        foreach (var p in profiles)
        {
            var lat = await Task.Run(() =>
            {
                var sw = Stopwatch.StartNew();
                try { using var tcp = new System.Net.Sockets.TcpClient(); var t = tcp.ConnectAsync(p.Server, p.Port); if (!t.Wait(1600) || !tcp.Connected) return (int?)null; sw.Stop(); return (int?)Math.Max(1, sw.ElapsedMilliseconds); }
                catch { return (int?)null; }
            });
            if (lat.HasValue) _latency[p.Id] = lat.Value; else _latency.Remove(p.Id);
            UpdateAll();
        }
        Toast("Проверка задержки завершена");
    }

    private async void OnRefreshSubscriptionClick(object? sender, RoutedEventArgs e)
    {
        var sub = CurrentSubscription(); if (sub == null) return;
        if (sub.Url == null) { Toast("Это локальный импорт — обновлять нечего"); return; }
        Toast("Обновляю подписку «" + sub.Title + "»…");
        try
        {
            var fresh = await Task.Run(() => ImportSubscription(sub.Url));
            sub.Profiles = fresh.Profiles; sub.UsedBytes = fresh.UsedBytes; sub.TotalBytes = fresh.TotalBytes; sub.ExpiresAt = fresh.ExpiresAt; sub.UpdateIntervalHours = fresh.UpdateIntervalHours; sub.UpdatedAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            if (_store.Data.SelectedProfile == null && sub.Profiles.Count > 0) _store.Data.Settings.SelectedProfileId = sub.Profiles[0].Id;
            _store.Save(); _store.Log("Подписка обновлена: " + sub.Title + " · " + sub.Profiles.Count + " профилей");
            UpdateAll(); Toast("Подписка обновлена: " + sub.Profiles.Count + " профилей");
            if (_engine.State == LabEngineState.Connected) _ = RestartIfActiveAsync();
        }
        catch (Exception ex) { Toast("Не удалось обновить подписку: " + ex.Message, true); }
    }

    private async void OnDeleteSubscriptionClick(object? sender, RoutedEventArgs e)
    {
        var sub = CurrentSubscription(); if (sub == null) return;
        if (!await ConfirmAsync("Удалить подписку «" + sub.Title + "» и её профили?", "Artisha Connect")) return;
        bool active = _engine.State == LabEngineState.Connected;
        _store.Data.Subscriptions.Remove(sub);
        if (_store.Data.SelectedProfile == null && _store.Data.Subscriptions.Count > 0) _store.Data.Settings.SelectedProfileId = _store.Data.Subscriptions[0].Profiles.FirstOrDefault()?.Id ?? "";
        _store.Save(); _store.Log("Подписка удалена: " + sub.Title);
        if (active) _engine.DisconnectAsync();
        UpdateAll(); Toast("Подписка удалена");
    }

    private void OnOpenProcessesClick(object? sender, RoutedEventArgs e) => ShowPage("processes");
    private void OnOpenLogsClick(object? sender, RoutedEventArgs e) => ShowPage("logs");
    private void OnOpenLegalClick(object? sender, RoutedEventArgs e) => ShowPage("legal");
    private void OnOpenAboutClick(object? sender, RoutedEventArgs e) => ShowPage("about");

    private void Toast(string text, bool error = false)
    {
        if (_toast == null)
        {
            var tb = new TextBlock { Text = text, FontSize = 12.5, FontWeight = FontWeight.Medium, Foreground = ThemeManager.Brush("TEXT_PRIMARY"), TextWrapping = TextWrapping.Wrap, HorizontalAlignment = HorizontalAlignment.Center };
            _toast = new Border { Background = ThemeManager.Brush("TOAST_BG"), BorderBrush = ThemeManager.Alpha(error ? "DANGER" : "ACCENT", .5), BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(16), Padding = new Thickness(18, 12), MaxWidth = 620, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Bottom, Margin = new Thickness(0, 0, 0, 24), Child = tb, IsHitTestVisible = false, IsVisible = false };
            RootShell.Children.Add(_toast);
        }
        ((TextBlock)_toast.Child!).Text = text; ((TextBlock)_toast.Child!).Foreground = new SolidColorBrush(error ? ThemeManager.GetColor("DANGER") : ThemeManager.GetColor("TEXT_PRIMARY"));
        _toast.IsVisible = true; _toastUntil = DateTime.Now.AddSeconds(4);
        DispatcherTimer.RunOnce(() => { if (_toast != null && DateTime.Now >= _toastUntil) _toast.IsVisible = false; }, TimeSpan.FromSeconds(4.1));
    }

    private void OnMinimizeClick(object? sender, RoutedEventArgs e) => WindowState = WindowState.Minimized;
    private void OnMaximizeClick(object? sender, RoutedEventArgs e) => WindowState = WindowState == WindowState.Maximized ? WindowState.Normal : WindowState.Maximized;
    private void OnCloseClick(object? sender, RoutedEventArgs e) { _engine.Shutdown(); Close(); }
    private void OnTitleBarPressed(object? sender, PointerPressedEventArgs e)
    {
        if (!e.GetCurrentPoint(this).Properties.IsLeftButtonPressed) return;
        var p = e.GetPosition(this);
        if (p.Y > 102) return;
        if (e.Source is Button || FindAncestorButton(e.Source)) return;
        if (e.ClickCount == 2) { WindowState = WindowState == WindowState.Maximized ? WindowState.Normal : WindowState.Maximized; return; }
        try { BeginMoveDrag(e); } catch { }
    }
    private static bool FindAncestorButton(object? source) { var c = source as Control; while (c != null) { if (c is Button) return true; c = c.Parent as Control; } return false; }


    private static Button DialogButton(string text, bool primary = false)
    {
        var b = new Button { Content = text, Padding = new Thickness(16, 8), CornerRadius = new CornerRadius(10), FontWeight = primary ? FontWeight.Bold : FontWeight.SemiBold, FontSize = 12, BorderThickness = new Thickness(1) };
        b.Background = primary ? ThemeManager.Brush("ACCENT") : ThemeManager.Brush("SURFACE_ELEVATED");
        b.Foreground = primary ? ThemeManager.Brush("ON_ACCENT") : ThemeManager.Brush("TEXT_PRIMARY"); b.BorderBrush = ThemeManager.Brush(primary ? "ACCENT" : "OUTLINE"); return b;
    }

    private Window MakeDialog(string title, double width, double height) => new()
    {
        Title = title, Width = width, Height = height, MinWidth = width, MinHeight = height, WindowStartupLocation = WindowStartupLocation.CenterOwner,
        Background = ThemeManager.Brush("SURFACE"), ShowInTaskbar = false, CanResize = false
    };

    private async Task<bool> ConfirmAsync(string message, string title)
    {
        var dlg = MakeDialog(title, 480, 220);
        var text = new TextBlock { Text = message, FontSize = 13, Foreground = ThemeManager.Brush("TEXT_PRIMARY"), TextWrapping = TextWrapping.Wrap };
        var yes = DialogButton("Да", true); var no = DialogButton("Нет");
        no.Click += (_, _) => dlg.Close(false); yes.Click += (_, _) => dlg.Close(true);
        dlg.Content = new Border { Padding = new Thickness(24), Child = new StackPanel { Spacing = 18, Children = { text, new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right, Spacing = 8, Children = { no, yes } } } } };
        return await dlg.ShowDialog<bool>(this);
    }

    private async Task<string?> PromptAsync(string title, string label, string initial = "")
    {
        var dlg = MakeDialog(title, 500, 250);
        var input = new TextBox { Text = initial, FontSize = 13, Height = 38 };
        var ok = DialogButton("Добавить", true); var cancel = DialogButton("Отмена");
        cancel.Click += (_, _) => dlg.Close(null);
        ok.Click += (_, _) => { var t = (input.Text ?? "").Trim(); if (t.Length == 0) { input.Focus(); return; } dlg.Close(t); };
        var content = new StackPanel { Spacing = 10 };
        content.Children.Add(new TextBlock { Text = label, FontSize = 12, Foreground = ThemeManager.Brush("TEXT_SECONDARY"), TextWrapping = TextWrapping.Wrap });
        content.Children.Add(input);
        content.Children.Add(new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right, Spacing = 8, Children = { cancel, ok } });
        dlg.Content = new Border { Padding = new Thickness(24), Child = content };
        dlg.Opened += (_, _) => input.Focus();
        return await dlg.ShowDialog<string?>(this);
    }

    private async Task ShowImportAsync()
    {
        var dlg = MakeDialog("Artisha Connect · Импорт", 660, 560);
        var input = new TextBox { AcceptsReturn = true, TextWrapping = TextWrapping.Wrap, Height = 290, FontFamily = new FontFamily("Consolas"), FontSize = 12, Watermark = "https://...  или  vless://...  или  sing-box JSON / WireGuard .conf" };
        var name = new TextBox { FontSize = 12.5, Height = 36, Watermark = "Название (необязательно)" };
        var add = DialogButton("Импортировать", true); var cancel = DialogButton("Отмена"); var file = DialogButton("Из файла…");
        cancel.Click += (_, _) => dlg.Close(null);
        file.Click += async (_, _) =>
        {
            try
            {
                var files = await dlg.StorageProvider.OpenFilePickerAsync(new Avalonia.Platform.Storage.FilePickerOpenOptions { AllowMultiple = false, Title = "Выберите конфиг или текстовый файл" });
                if (files.Count == 0) return; var f = files[0];
                await using var s = await f.OpenReadAsync(); if (s.Length > 5 * 1024 * 1024) throw new InvalidOperationException("Файл больше 5 МБ");
                using var r = new StreamReader(s, Encoding.UTF8); input.Text = await r.ReadToEndAsync();
                if (string.IsNullOrWhiteSpace(name.Text)) name.Text = Path.GetFileNameWithoutExtension(f.Name);
            }
            catch (Exception ex) { Toast("Не удалось прочитать файл: " + ex.Message, true); }
        };
        add.Click += (_, _) => { var t = (input.Text ?? "").Trim(); if (t.Length == 0) { input.Focus(); return; } dlg.Close((t, (name.Text ?? "").Trim())); };
        var body = new StackPanel { Spacing = 10 };
        body.Children.Add(new TextBlock { Text = "Добавить подписку или конфиг", FontSize = 22, FontWeight = FontWeight.ExtraBold, Foreground = ThemeManager.Brush("TEXT_PRIMARY") });
        body.Children.Add(new TextBlock { Text = "Вставьте ссылку https://, share-ссылку, sing-box / Xray JSON или WireGuard .conf.\nПодписка загружается напрямую с указанного сервера; Artisha Connect её не пересылает.", FontSize = 11.5, Foreground = ThemeManager.Brush("TEXT_SECONDARY"), TextWrapping = TextWrapping.Wrap });
        body.Children.Add(new TextBlock { Text = "Ссылка или содержимое конфига", FontSize = 11, FontWeight = FontWeight.SemiBold, Foreground = ThemeManager.Brush("TEXT_TERTIARY"), Margin = new Thickness(0, 7, 0, 0) });
        body.Children.Add(input);
        body.Children.Add(new TextBlock { Text = "Название (необязательно)", FontSize = 11, FontWeight = FontWeight.SemiBold, Foreground = ThemeManager.Brush("TEXT_TERTIARY"), Margin = new Thickness(0, 4, 0, 0) });
        body.Children.Add(name);
        body.Children.Add(new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8, Children = { file, cancel, add }, HorizontalAlignment = HorizontalAlignment.Right, Margin = new Thickness(0, 4, 0, 0) });
        dlg.Content = new Border { Padding = new Thickness(26, 22), Child = body };
        var result = await dlg.ShowDialog<(string text, string title)?>(this);
        if (result is { } pair) await ImportFromTextAsync(pair.text, pair.title);
    }

    private async Task ImportFromTextAsync(string input, string? title)
    {
        try
        {
            Toast("Разбираю через Rust core…");
            var sub = await Task.Run(() => ImportSubscription(input));
            if (!string.IsNullOrWhiteSpace(title)) sub.Title = title.Trim();
            var existing = _store.Data.Subscriptions.FindIndex(s => s.Id == sub.Id);
            if (existing >= 0) _store.Data.Subscriptions[existing] = sub; else _store.Data.Subscriptions.Add(sub);
            if (_store.Data.SelectedProfile == null || string.IsNullOrEmpty(_store.Data.Settings.SelectedProfileId)) _store.Data.Settings.SelectedProfileId = sub.Profiles.FirstOrDefault()?.Id;
            if (sub.Profiles.Count > 0 && string.IsNullOrEmpty(_store.Data.Settings.SelectedProfileId)) _store.Data.Settings.SelectedProfileId = sub.Profiles[0].Id;
            _store.Save(); _store.Log("Импортирована подписка: " + sub.Title + " (" + sub.Profiles.Count + ")");
            UpdateAll(); Toast("Готово: " + sub.Title + " · " + sub.Profiles.Count + " профилей");
            if (_engine.State is LabEngineState.Connected or LabEngineState.Connecting) _ = RestartIfActiveAsync();
        }
        catch (Exception ex) { Toast("Ошибка импорта: " + ex.Message, true); _store.Log("Ошибка импорта: " + ex.Message); }
    }

    private static Subscription ImportSubscription(string input)
    {
        bool remote = input.StartsWith("https://", StringComparison.OrdinalIgnoreCase) || input.StartsWith("http://", StringComparison.OrdinalIgnoreCase);
        if (remote && input.StartsWith("http://", StringComparison.OrdinalIgnoreCase)) throw new InvalidOperationException("Ссылка должна начинаться с https:// — она содержит секретный ключ.");
        var sub = new Subscription();
        if (remote)
        {
            using var handler = new HttpClientHandler { AutomaticDecompression = System.Net.DecompressionMethods.All };
            using var http = new HttpClient(handler) { Timeout = TimeSpan.FromSeconds(30) };
            http.DefaultRequestHeaders.UserAgent.ParseAdd("ArtishaConnect/1.0.15 Avalonia (sing-box 1.14.10)");
            using var response = http.GetAsync(input).GetAwaiter().GetResult();
            if (!response.IsSuccessStatusCode) throw new InvalidOperationException("Сервер подписки ответил HTTP " + (int)response.StatusCode);
            if (response.RequestMessage?.RequestUri?.Scheme != "https") throw new InvalidOperationException("Подписка перенаправлена на незащищённый HTTP");
            var text = response.Content.ReadAsStringAsync().GetAwaiter().GetResult(); if (text.Length > 5 * 1024 * 1024) throw new InvalidOperationException("Ответ подписки больше 5 МБ");
            var host = response.RequestMessage?.RequestUri?.Host ?? "Моя подписка";
            sub.Id = "sub-" + Sha256(input)[..12]; sub.Url = input; sub.Title = host; sub.UpdateIntervalHours = 24; sub.Profiles = NativeCore.ParseText(text, sub.Id);
            var ui = response.Headers.TryGetValues("Subscription-Userinfo", out var uiv) ? string.Join("", uiv) : "";
            foreach (var part in ui.Split(';', StringSplitOptions.TrimEntries | StringSplitOptions.RemoveEmptyEntries))
            { var kv = part.Split('=', 2); if (kv.Length != 2) continue; if (!long.TryParse(kv[1], out var num)) continue; switch (kv[0].Trim().ToLowerInvariant()) { case "upload": sub.UsedBytes += num; break; case "download": sub.UsedBytes += num; break; case "total": sub.TotalBytes = num; break; case "expire": sub.ExpiresAt = num; break; } }
            if (response.Headers.TryGetValues("Profile-Update-Interval", out var piv) && int.TryParse(piv.FirstOrDefault(), out var hours) && hours > 0) sub.UpdateIntervalHours = hours;
        }
        else
        {
            sub.Id = "local-" + Sha256(input)[..12]; sub.IsLocal = true; sub.Title = "Мой профиль"; sub.UpdateIntervalHours = 0; sub.Profiles = NativeCore.ParseText(input, sub.Id);
        }
        if (sub.Profiles.Count == 0) throw new InvalidOperationException("В подписке не найдено поддерживаемых профилей.");
        sub.UpdatedAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        return sub;
    }

    private static string Sha256(string s) => Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(s))).ToLowerInvariant();


    private const int AppVersionCode = 18;
    private bool _updateChecking;
    private string _updateState = "idle";
    private string _updateNewVersion = "";
    private string _updateUrl = "";

    private void RefreshUpdateUi()
    {
        if (_updateState == "checking") { UpdateTitleText.Text = "Проверяю обновления ПК…"; UpdateSubText.Text = "Читаю latest.json из официального GitHub-репозитория"; UpdateActionButton.Content = "Проверяю…"; }
        else if (_updateState == "available") { UpdateTitleText.Text = "Доступно обновление " + _updateNewVersion; UpdateSubText.Text = "Нажмите «Проверить», чтобы получить установщик обновления"; UpdateActionButton.Content = "Скачать  ›"; }
        else if (_updateState == "latest") { UpdateTitleText.Text = "Обновления не найдены"; UpdateSubText.Text = "Установлена последняя версия 1.0.16-beta · OTA: singularitypage/ArtishaConnect-Desktop"; UpdateActionButton.Content = "Проверить  ›"; }
        else if (_updateState == "error") { UpdateTitleText.Text = "Проверить обновления ПК"; UpdateSubText.Text = "Не удалось проверить обновления · проверьте подключение и повторите"; UpdateActionButton.Content = "Проверить  ›"; }
        else { UpdateTitleText.Text = "Проверить обновления ПК"; UpdateSubText.Text = "OTA: обновления проверяются автоматически при запуске"; UpdateActionButton.Content = "Проверить  ›"; }
        UpdateActionButton.IsEnabled = !_updateChecking;
        UpdateProgressPanel.IsVisible = false;
    }

    private async Task CheckUpdatesOnStartupAsync()
    {
        if (_store.IsDemo) return;
        await Task.Delay(1800);
        if (_updateState == "idle") await CheckUpdatesAsync(false);
    }

    private async void OnCheckUpdatesClick(object? sender, RoutedEventArgs e) => await CheckUpdatesAsync(true);

    private async Task CheckUpdatesAsync(bool manual)
    {
        if (_updateChecking) return;
        _updateChecking = true; _updateState = "checking"; RefreshUpdateUi();
        if (manual) Toast("Проверяю обновления на GitHub…");
        try
        {
            using var http = new HttpClient { Timeout = TimeSpan.FromSeconds(10) };
            http.DefaultRequestHeaders.UserAgent.ParseAdd("ArtishaConnect/1.0.15 Avalonia");
            using var doc = JsonDocument.Parse(await http.GetStringAsync("https://github.com/singularitypage/ArtishaConnect-Desktop/releases/latest/download/latest.json"));
            int code = doc.RootElement.TryGetProperty("versionCode", out var vc) ? vc.GetInt32() : 0;
            string name = doc.RootElement.TryGetProperty("versionName", out var vn) ? vn.GetString() ?? "" : "";
            string url = doc.RootElement.TryGetProperty("installer", out var ins) && ins.TryGetProperty("url", out var u) ? u.GetString() ?? "" : "";
            if (code > AppVersionCode && !string.IsNullOrWhiteSpace(url)) { _updateState = "available"; _updateNewVersion = name; _updateUrl = url; if (manual) Toast("Доступно обновление " + name); }
            else { _updateState = "latest"; if (manual) Toast("Установлена последняя версия " + name); }
        }
        catch (Exception ex) { _updateState = "error"; if (manual) Toast("Не удалось проверить обновления: " + ex.Message, true); }
        finally { _updateChecking = false; RefreshUpdateUi(); }
    }

    private static string NormalizeProcessName(string raw)
    {
        string name = (raw ?? "").Trim().ToLowerInvariant().Replace('\\', '/');
        int slash = name.LastIndexOf('/'); if (slash >= 0) name = name[(slash + 1)..];
        if (name.Length == 0) return "";
        return name.EndsWith(".exe", StringComparison.Ordinal) ? name : name + ".exe";
    }

    private void UpdateProcessesUi()
    {
        RefreshProcessesButton.IsEnabled = !_processesScanning;
        RefreshProcessesButton.Content = _processesScanning ? "Сканирую…" : "↻  Обновить";
    }

    private async Task ScanProcessesAsync()
    {
        if (_processesScanning) return;
        _processesScanning = true; UpdateProcessesUi();
        try
        {
            var names = await Task.Run(() =>
            {
                var set = new SortedSet<string>(StringComparer.OrdinalIgnoreCase);
                foreach (var p in Process.GetProcesses())
                {
                    try
                    {
                        string n = (p.ProcessName ?? "").Trim().ToLowerInvariant() + ".exe";
                        if (n.Length <= 5 || n is "artisha connect.exe" or "artishaconnectlab.exe" or "java.exe" or "javaw.exe" or "dotnet.exe") continue;
                        set.Add(n); if (set.Count >= 90) break;
                    }
                    catch { }
                    finally { p.Dispose(); }
                }
                return set.ToList();
            });
            _activeProcesses.Clear(); _activeProcesses.AddRange(names); _lastProcessScan = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            Toast("Найдено активных процессов: " + _activeProcesses.Count);
        }
        catch (Exception ex) { Toast("Ошибка сканирования процессов: " + ex.Message, true); }
        finally { _processesScanning = false; UpdateProcessesUi(); RefreshProcessesView(); }
    }

    private async void OnRefreshProcessesClick(object? sender, RoutedEventArgs e) => await ScanProcessesAsync();

    private void RefreshProcessesView()
    {
        if (_page != "processes") return;
        var s = _store.Data.Settings;
        var rules = s.ProcessRules.ToList();
        AssignedRulesLabel.Text = "НАЗНАЧЕННЫЕ ПРАВИЛА · " + rules.Count;
        AssignedRulesPanel.Children.Clear();
        if (rules.Count == 0) AssignedRulesPanel.Children.Add(new TextBlock { Text = "Правил пока нет — все процессы идут по общему маршруту (умному или глобальному).", FontSize = 11.2, Foreground = ThemeManager.Brush("TEXT_SECONDARY"), Margin = new Thickness(2, 8, 0, 8) });
        foreach (var kv in rules)
        {
            bool isProxy = kv.Value == "proxy";
            var row = new Border { Height = 36, CornerRadius = new CornerRadius(11), Background = ThemeManager.Brush("SURFACE_ELEVATED"), Margin = new Thickness(0, 0, 0, 4) };
            var g = new Grid { ColumnDefinitions = new ColumnDefinitions("Auto,*,Auto,Auto") };
            g.Children.Add(new TextBlock { Text = isProxy ? "♢" : "↧", FontSize = 15, Foreground = isProxy ? ThemeManager.Brush("ACCENT_SECONDARY") : ThemeManager.Brush("CONNECTED"), VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(12, 0, 8, 0) });
            var nm = new TextBlock { Text = kv.Key, FontSize = 11.8, FontWeight = FontWeight.SemiBold, Foreground = ThemeManager.Brush("TEXT_PRIMARY"), VerticalAlignment = VerticalAlignment.Center }; Grid.SetColumn(nm, 1); g.Children.Add(nm);
            var actionBtn = new Button { Content = isProxy ? "По маршруту" : "Напрямую", FontSize = 9.8, FontWeight = FontWeight.SemiBold, Padding = new Thickness(10, 3), CornerRadius = new CornerRadius(12), BorderThickness = new Thickness(0), Background = ThemeManager.Alpha(isProxy ? "ACCENT" : "CONNECTED", .14), Foreground = isProxy ? ThemeManager.Brush("ACCENT_SECONDARY") : ThemeManager.Brush("CONNECTED"), VerticalAlignment = VerticalAlignment.Center };
            var key = kv.Key; var val = kv.Value; actionBtn.Click += (_, _) => SetProcessRule(key, val == "proxy" ? "direct" : "proxy"); Grid.SetColumn(actionBtn, 2); g.Children.Add(actionBtn);
            var x = new Button { Content = "×", FontSize = 15, Background = Brushes.Transparent, Foreground = ThemeManager.Brush("TEXT_TERTIARY"), BorderThickness = new Thickness(0), Padding = new Thickness(8, 0), VerticalAlignment = VerticalAlignment.Center }; x.Click += (_, _) => SetProcessRule(key, "remove"); Grid.SetColumn(x, 3); g.Children.Add(x);
            row.Child = g; AssignedRulesPanel.Children.Add(row);
        }

        ActiveProcessesLabel.Text = "АКТИВНЫЕ ПРОЦЕССЫ · " + _activeProcesses.Count;
        ActiveProcessesPanel.Children.Clear();
        if (_activeProcesses.Count == 0)
        {
            ActiveProcessesPanel.Children.Add(new TextBlock { Text = _processesScanning ? "Сканирую запущенные процессы…" : "Нажмите «Обновить», чтобы увидеть активные процессы.", FontSize = 11.2, Foreground = ThemeManager.Brush("TEXT_SECONDARY"), Margin = new Thickness(2, 10, 0, 10) });
            if (!_processesScanning) _ = ScanProcessesAsync();
            return;
        }
        foreach (var name in _activeProcesses.Take(24))
        {
            string? rule; s.ProcessRules.TryGetValue(name, out rule);
            var row = new Border { Height = 44, BorderBrush = ThemeManager.Brush("OUTLINE_SOFT"), BorderThickness = new Thickness(0, 0, 0, 1) };
            var g = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto".Replace("Auto", "Auto,Auto")) };
            var nm = new TextBlock { Text = name, FontSize = 11.6, FontWeight = FontWeight.SemiBold, Foreground = ThemeManager.Brush("TEXT_PRIMARY"), VerticalAlignment = VerticalAlignment.Center }; g.Children.Add(nm);
            var btns = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6, VerticalAlignment = VerticalAlignment.Center };
            for (int k = 0; k < 2; k++)
            {
                bool direct = k == 0; bool active = (direct && rule == "direct") || (!direct && rule == "proxy");
                var b = new Button { Content = direct ? "Напрямую" : "По маршруту", FontSize = 9.7, Padding = new Thickness(10, 5), Width = 116, HorizontalContentAlignment = HorizontalAlignment.Center, CornerRadius = new CornerRadius(11), BorderThickness = new Thickness(1), BorderBrush = active ? ThemeManager.Alpha(direct ? "CONNECTED" : "ACCENT_SECONDARY", .45) : ThemeManager.Brush("OUTLINE_SOFT"), Background = active ? ThemeManager.Alpha(direct ? "CONNECTED" : "ACCENT", .18) : ThemeManager.Brush("SURFACE_ELEVATED"), Foreground = active ? ThemeManager.Brush(direct ? "CONNECTED" : "ACCENT_SECONDARY") : ThemeManager.Brush("TEXT_SECONDARY"), FontWeight = active ? FontWeight.Bold : FontWeight.Medium };
                string n = name; string act = direct ? "direct" : "proxy"; b.Click += (_, _) => SetProcessRule(n, act); btns.Children.Add(b);
            }
            Grid.SetColumn(btns, 1); g.Children.Add(btns); row.Child = g; ActiveProcessesPanel.Children.Add(row);
        }
        if (_activeProcesses.Count > 24) ActiveProcessesPanel.Children.Add(new TextBlock { Text = "…и ещё " + (_activeProcesses.Count - 24) + " процессов — добавьте нужный вручную по кнопке «Добавить».", FontSize = 10, Foreground = ThemeManager.Brush("TEXT_TERTIARY"), Margin = new Thickness(2, 8, 0, 0) });
    }

    private void SetProcessRule(string rawName, string action)
    {
        var name = NormalizeProcessName(rawName); if (name.Length == 0) return;
        var s = _store.Data.Settings;
        s.ProcessRules.TryGetValue(name, out var cur);
        if (action == "remove" || action == cur) s.ProcessRules.Remove(name);
        else if (action is "proxy" or "direct") s.ProcessRules[name] = action;
        _store.Save(); _store.Log("Правило процесса " + name + ": " + (s.ProcessRules.TryGetValue(name, out var after) ? (after == "proxy" ? "по маршруту" : "напрямую") : "снято"));
        Toast(name + ": " + (s.ProcessRules.TryGetValue(name, out var a) ? (a == "proxy" ? "по маршруту" : "напрямую") : "правило снято"));
        UpdateAll(); RefreshProcessesView(); _ = RestartIfActiveAsync();
    }

    private async Task AddProcessAsync()
    {
        var raw = await PromptAsync("Artisha Connect · Добавить процесс", "Имя процесса (например, roblox.exe):", "roblox.exe");
        if (raw == null) return;
        var name = NormalizeProcessName(raw);
        if (name.Length < 5) { Toast("Введите имя exe, например roblox.exe", true); return; }
        bool yes = await ConfirmAsync("Пускать " + name + " по маршруту?\nДа — по маршруту, Нет — напрямую.", "Artisha Connect · Правило процесса");
        SetProcessRule(name, yes ? "proxy" : "direct");
    }

    private void UpdateLogsUi()
    {
        if (_store.Logs.Count == 0)
        {
            try { if (File.Exists(_store.LogFile)) foreach (var line in File.ReadLines(_store.LogFile).TakeLast(200)) _store.Logs.Add(line); } catch { }
        }
        LogsPanel.Children.Clear();
        if (_store.Logs.Count == 0) { LogsPanel.Children.Add(new TextBlock { Text = "Журнал пока пуст", FontSize = 11, Foreground = ThemeManager.Brush("TEXT_TERTIARY") }); return; }
        foreach (var line in _store.Logs.TakeLast(200))
            LogsPanel.Children.Add(new TextBlock { Text = "•  " + line, FontFamily = new FontFamily("Consolas"), FontSize = 10.8, Foreground = ThemeManager.Brush("TEXT_SECONDARY"), TextWrapping = TextWrapping.Wrap });
    }

    private async void OnCopyLogsClick(object? sender, RoutedEventArgs e) { if (TopLevel.GetTopLevel(this)?.Clipboard is { } cb) await cb.SetTextAsync(string.Join(Environment.NewLine, _store.Logs)); Toast("Журнал скопирован"); }
    private void OnClearLogsClick(object? sender, RoutedEventArgs e) { _store.Logs.Clear(); try { File.WriteAllText(_store.LogFile, ""); } catch { } UpdateLogsUi(); }
    private async void OnCopyDiagnosticsClick(object? sender, RoutedEventArgs e)
    {
        string diag = "Artisha Connect 1.0.16-beta (Avalonia)\n" + NativeCore.Version() + "\nsing-box 1.14.10\nПрофилей: " + _store.Data.AllProfiles.Count() + "\nПрофиль: " + (_store.Data.SelectedProfile?.Name ?? "—") + "\nСостояние: " + StateWord(_engine.State) + "\nРежим: " + _store.Data.Settings.ConnectionMode + "\nМаршрутизация: " + _store.Data.Settings.RoutingMode + "\nПодписки: " + _store.Data.Subscriptions.Count;
        if (TopLevel.GetTopLevel(this)?.Clipboard is { } cb) await cb.SetTextAsync(diag); Toast("Диагностика скопирована");
    }

    private void BuildLegalUi()
    {
        _legalBuilt = true; LegalContentPanel.Children.Clear();
        string raw = "";
        try { raw = File.ReadAllText(Path.Combine(_engine.ResourceRoot, "legal.md"), Encoding.UTF8); } catch { }
        if (string.IsNullOrWhiteSpace(raw)) raw = "# Пользовательское соглашение Artisha Connect\n\nТекст документа не найден.";
        foreach (var rawLine in raw.Replace("\r\n", "\n").Split('\n'))
        {
            var line = rawLine.Trim(); if (line.Length == 0) continue;
            if (line.StartsWith("# ")) { LegalContentPanel.Children.Add(new TextBlock { Text = line[2..], FontSize = 22, FontWeight = FontWeight.ExtraBold, Foreground = ThemeManager.Brush("TEXT_PRIMARY"), Margin = new Thickness(0, 0, 0, 2) }); continue; }
            if (line.StartsWith("## ")) { LegalContentPanel.Children.Add(new Border { Background = ThemeManager.Brush("ACCENT_SOFT"), CornerRadius = new CornerRadius(14), Padding = new Thickness(14, 8), Margin = new Thickness(0, 12, 0, 2), Child = new TextBlock { Text = line[3..], FontSize = 13, FontWeight = FontWeight.Bold, Foreground = ThemeManager.Brush("ACCENT_SECONDARY") } }); continue; }
            var text = line.Replace("**", "").Replace("\u0060", "").Replace("> ", "");
            var tb = new TextBlock { Text = text, FontSize = 10.4, Foreground = ThemeManager.Brush(line.StartsWith("> ") ? "TEXT_TERTIARY" : "TEXT_SECONDARY"), TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 1, 0, 1) };
            if (line.StartsWith("**") && line.Contains("Редакция 1.0")) tb.FontSize = 11.2;
            LegalContentPanel.Children.Add(tb);
        }
    }

    private void SampleMemory()
    {
        var now = DateTime.UtcNow; if ((now - _lastMemorySample).TotalSeconds < 2 && _memoryWorkingSet > 0) return;
        _lastMemorySample = now;
        long ws = 0;
        foreach (var n in new[] { "Artisha Connect", "ArtishaConnectLab", "sing-box" }) { try { foreach (var p in Process.GetProcessesByName(n)) { try { ws += p.WorkingSet64; } catch { } p.Dispose(); } } catch { } }
        if (ws == 0) ws = Process.GetCurrentProcess().WorkingSet64;
        _memoryWorkingSet = ws;
        try { _memoryTotal = GC.GetGCMemoryInfo().TotalAvailableMemoryBytes; } catch { _memoryTotal = 0; }
        if (_memoryTotal <= 0) _memoryTotal = 16L * 1024 * 1024 * 1024;
        _memoryAvailable = Math.Max(0, _memoryTotal - ws);
        MemoryUsedText.Text = Formats(ws); MemorySubText.Text = "Artisha Connect + движок · как в Диспетчере задач";
        MemoryBar.Width = Math.Clamp((double)ws / _memoryTotal, 0, 1) * 312;
        MemoryDetailText.Text = "Занято " + Formats(ws) + " из " + Formats(_memoryTotal); MemoryFreeText.Text = "Свободно " + Formats(_memoryAvailable);
    }

    private async Task RenderAll()
    {
        if (_renderDir == null) return;
        await Task.Delay(700);
        var pages = new[] { ("home", "01-home"), ("locations", "02-locations"), ("protection", "03-protection"), ("more", "04-more"), ("processes", "05-processes"), ("logs", "06-logs"), ("legal", "07-legal"), ("about", "08-about") };
        foreach (var (page, file) in pages)
        {
            ShowPage(page); await Task.Delay(350);
            try { Capture(Path.Combine(_renderDir, file + ".png")); } catch { }
        }
        Close();
    }

    private void Capture(string path)
    {
        var w = Math.Max(1, (int)Bounds.Width); var h = Math.Max(1, (int)Bounds.Height);
        var rtb = new RenderTargetBitmap(new PixelSize(w, h), new Vector(96, 96));
        rtb.Render(this); rtb.Save(path);
    }

    private sealed class ReleaseEntry
    {
        public string Tag { get; set; } = ""; public string VersionName { get; set; } = ""; public string Url { get; set; } = ""; public string Sha256 { get; set; } = ""; public long SizeBytes { get; set; } public string PublishedAt { get; set; } = "";
        public override string ToString() => VersionName + "   ·   " + PublishedAt + "   ·   " + Formats(SizeBytes);
    }

    private bool _rollbackBusy;

    private async void OnExperimentalChannelToggleChanged(object? sender, RoutedEventArgs e)
    {
        if (_loading) return;
        if (AvaloniaChannelToggle.IsChecked == true)
        {
            AvaloniaChannel.SetEnabled(true); Toast("Avalonia-версия включена"); return;
        }
        bool yes = await ConfirmAsync("Выключить Avalonia-версию и вернуть стабильную 1.0.16-beta?\nЗагрузится установщик из официального релиза, приложение перезапустится.", "Artisha Connect · Экспериментальные функции");
        if (!yes) { _loading = true; AvaloniaChannelToggle.IsChecked = true; _loading = false; return; }
        AvaloniaChannel.SetEnabled(false);
        await RollBackStableAsync();
    }

    private async void OnRollbackStableClick(object? sender, RoutedEventArgs e) => await RollBackStableAsync();

    private async Task RollBackStableAsync()
    {
        if (_rollbackBusy) return;
        var releases = await FetchReleasesAsync(); var stable = releases.FirstOrDefault(r => !r.Tag.Contains("avalonia", StringComparison.OrdinalIgnoreCase));
        if (stable == null) { Toast("Не найден стабильный установщик в релизах GitHub", true); return; }
        if (!await ConfirmAsync("Скачать и установить стабильную версию " + stable.VersionName + "?\nПриложение закроется и снова откроется уже без Avalonia.", "Artisha Connect · Откат")) return;
        await DownloadAndInstallReleaseAsync(stable);
    }

    private async void OnChooseVersionClick(object? sender, RoutedEventArgs e)
    {
        if (_rollbackBusy) return;
        var releases = await FetchReleasesAsync();
        if (releases.Count == 0) { Toast("Не удалось получить список прошлых версий", true); return; }
        var dlg = MakeDialog("Artisha Connect · Откат по OTA", 560, 520);
        var list = new ListBox { ItemsSource = releases.Select(r => r.ToString()).ToList(), SelectedIndex = 0, Height = 330, Background = ThemeManager.Brush("BG_DEEP"), Foreground = ThemeManager.Brush("TEXT_PRIMARY"), BorderBrush = ThemeManager.Brush("OUTLINE"), BorderThickness = new Thickness(1) };
        var info = new TextBlock { Text = "Выберите стабильную версию. Установщик будет загружен с GitHub, проверен по SHA-256 и запущен в режиме автообновления.", FontSize = 11, Foreground = ThemeManager.Brush("TEXT_SECONDARY"), TextWrapping = TextWrapping.Wrap };
        var go = DialogButton("Откатиться", true); var cancel = DialogButton("Отмена");
        cancel.Click += (_, _) => dlg.Close(null);
        go.Click += (_, _) => { int i = list.SelectedIndex; if (i >= 0) dlg.Close(releases[i]); };
        var body = new StackPanel { Spacing = 10 };
        body.Children.Add(new TextBlock { Text = "Откат на более раннюю версию", FontSize = 20, FontWeight = FontWeight.Bold, Foreground = ThemeManager.Brush("TEXT_PRIMARY") });
        body.Children.Add(info); body.Children.Add(list);
        body.Children.Add(new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right, Spacing = 8, Children = { cancel, go } });
        dlg.Content = new Border { Padding = new Thickness(22), Child = body };
        var chosen = await dlg.ShowDialog<ReleaseEntry?>(this);
        if (chosen != null && await ConfirmAsync("Откатиться на " + chosen.VersionName + "?\nФайл " + chosen.SizeBytes / 1024 / 1024 + " МБ, SHA-256 будет проверен перед запуском.", "Artisha Connect · OTA-откат")) await DownloadAndInstallReleaseAsync(chosen);
    }

    private async Task<List<ReleaseEntry>> FetchReleasesAsync()
    {
        var result = new List<ReleaseEntry>();
        try
        {
            using var http = new HttpClient { Timeout = TimeSpan.FromSeconds(15) }; http.DefaultRequestHeaders.UserAgent.ParseAdd("ArtishaConnect/1.0.15 Avalonia");
            var json = await http.GetStringAsync("https://api.github.com/repos/singularitypage/ArtishaConnect-Desktop/releases?per_page=30");
            using var doc = JsonDocument.Parse(json);
            foreach (var r in doc.RootElement.EnumerateArray())
            {
                bool draft = r.TryGetProperty("draft", out var dr) && dr.GetBoolean();
                bool pre = r.TryGetProperty("prerelease", out var pr) && pr.GetBoolean();
                string name = r.TryGetProperty("name", out var nn) ? nn.GetString() ?? "" : "";
                if (draft || pre || name.Contains("ОТОЗВАНО", StringComparison.OrdinalIgnoreCase)) continue;
                string tag = r.GetProperty("tag_name").GetString() ?? ""; var assets = r.GetProperty("assets");
                string url = "", sha = ""; long size = 0;
                foreach (var a in assets.EnumerateArray())
                {
                    string an = a.GetProperty("name").GetString() ?? "";
                    if (!an.StartsWith("ArtishaConnect-Setup-", StringComparison.Ordinal) || !an.EndsWith(".exe", StringComparison.OrdinalIgnoreCase) || an.Equals("ArtishaConnect-Setup.exe", StringComparison.OrdinalIgnoreCase)) continue;
                    url = a.GetProperty("browser_download_url").GetString() ?? ""; size = a.GetProperty("size").GetInt64(); if (a.TryGetProperty("digest", out var dg)) sha = (dg.GetString() ?? "").Replace("sha256:", "");
                    break;
                }
                if (url.Length == 0) continue;
                string date = r.TryGetProperty("published_at", out var pd) ? pd.GetString() ?? "" : "";
                if (DateTimeOffset.TryParse(date, out var dt)) date = dt.ToLocalTime().ToString("dd.MM.yyyy");
                result.Add(new ReleaseEntry { Tag = tag, VersionName = tag.TrimStart('v'), Url = url, Sha256 = sha.ToLowerInvariant(), SizeBytes = size, PublishedAt = date });
            }
        }
        catch (Exception ex) { Toast("Список версий недоступен: " + ex.Message, true); }
        return result;
    }

    private async Task DownloadAndInstallReleaseAsync(ReleaseEntry e)
    {
        if (_rollbackBusy) return; _rollbackBusy = true; RollbackStableButton.IsEnabled = false; ChooseVersionButton.IsEnabled = false;
        try
        {
            string dir = Path.Combine(_store.DataDir, "updates"); Directory.CreateDirectory(dir);
            string file = Path.Combine(dir, "ArtishaConnect-Setup-" + e.VersionName + ".exe"); string part = file + ".part";
            if (File.Exists(part)) File.Delete(part);
            UpdateProgressPanel.IsVisible = true; UpdateProgressBar.Value = 0; UpdateTitleText.Text = "Загрузка " + e.VersionName; UpdateSubText.Text = "0% · 0 МБ из " + (e.SizeBytes / 1024.0 / 1024.0).ToString("0.0") + " МБ"; UpdateActionButton.Content = "Загрузка…";
            using var http = new HttpClient { Timeout = TimeSpan.FromMinutes(10) }; http.DefaultRequestHeaders.UserAgent.ParseAdd("ArtishaConnect/1.0.15 Avalonia");
            using var resp = await http.GetAsync(e.Url, HttpCompletionOption.ResponseHeadersRead); resp.EnsureSuccessStatusCode();
            await using (var input = await resp.Content.ReadAsStreamAsync()) await using (var output = File.Create(part))
            {
                var buf = new byte[81920]; long done = 0; var last = DateTime.UtcNow;
                while (true) { int n = await input.ReadAsync(buf); if (n <= 0) break; await output.WriteAsync(buf.AsMemory(0, n)); done += n; if ((DateTime.UtcNow - last).TotalMilliseconds > 300) { last = DateTime.UtcNow; double pct = e.SizeBytes > 0 ? done * 100.0 / e.SizeBytes : 0; UpdateProgressBar.Value = Math.Clamp(pct, 0, 100); UpdateSubText.Text = pct.ToString("0.0") + "% · " + (done / 1024.0 / 1024.0).ToString("0.0") + " МБ из " + (e.SizeBytes / 1024.0 / 1024.0).ToString("0.0") + " МБ"; } }
                if (e.SizeBytes > 0 && done != e.SizeBytes) throw new InvalidOperationException("Размер установщика не совпадает с релизом");
            }
            if (e.Sha256.Length == 64) { await using var sf = File.OpenRead(part); var hash = Convert.ToHexString(await SHA256.HashDataAsync(sf)).ToLowerInvariant(); if (hash != e.Sha256) throw new InvalidOperationException("SHA-256 установщика не совпал"); }
            File.Move(part, file, true);
            UpdateProgressBar.Value = 100; UpdateSubText.Text = "Проверено · запускаю установщик отката…";
            _store.Log("OTA-откат: " + e.VersionName + " · " + file);
            Process.Start(new ProcessStartInfo(file) { UseShellExecute = true, Arguments = "/autoupdate /quiet /pid=" + Environment.ProcessId });
            Shutdown(); Close();
        }
        catch (Exception ex)
        {
            _rollbackBusy = false; RollbackStableButton.IsEnabled = true; ChooseVersionButton.IsEnabled = true; UpdateProgressPanel.IsVisible = false; _updateState = "latest"; RefreshUpdateUi();
            Toast("Не удалось выполнить OTA-откат: " + ex.Message, true);
        }
    }
}
