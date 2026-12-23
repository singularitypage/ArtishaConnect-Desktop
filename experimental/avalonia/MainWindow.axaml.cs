using System.Diagnostics;
using System.Net.Http;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Interactivity;
using Avalonia.Media;
using Avalonia.Media.Imaging;
using Avalonia.Threading;

namespace ArtishaConnectLab;

public partial class MainWindow : Window
{
    private readonly LabStore _store;
    private readonly LabEngine _engine;
    private readonly DispatcherTimer _timer;
    private bool _loading = true;
    private string _page = "home";
    private string? _renderDir;

    public MainWindow(LabStore store)
    {
        _store = store;
        InitializeComponent();
        _engine = new LabEngine(store);
        _engine.Changed += () => Dispatcher.UIThread.Post(UpdateAll);
        DataDirText.Text = "Данные: " + _store.DataDir;
        LoadedSettings();
        RefreshProfiles();
        UpdateAll();
        _timer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(1) };
        _timer.Tick += (_, _) => UpdateLive();
        _timer.Start();
        if (_store.IsDemo) _engine.SetDemoState(LabEngineState.Connected, 37_800_000_000, 1_900_000_000, DateTime.Now.AddMinutes(-17));
        Opened += async (_, _) => { if (_renderDir != null) await RenderAll(); };
        Closing += (_, _) => _engine.Shutdown();
        if (!_store.IsDemo && _store.Data.Settings.AutoConnect && _store.Data.SelectedProfile != null)
            DispatcherTimer.RunOnce(() => _engine.ConnectAsync(), TimeSpan.FromSeconds(1.2));
    }

    public void Shutdown() => _engine.Shutdown();
    public void BeginRender(string dir) { _renderDir = dir; Directory.CreateDirectory(dir); }

    private void LoadedSettings()
    {
        _loading = true;
        var s = _store.Data.Settings;
        ModeBox.SelectedIndex = s.ConnectionMode.Equals("TUN", StringComparison.OrdinalIgnoreCase) ? 1 : 0;
        SmartRoutingSwitch.IsChecked = !s.RoutingMode.Equals("GLOBAL", StringComparison.OrdinalIgnoreCase);
        BlockAdsSwitch.IsChecked = s.BlockAds;
        AutoSelectSwitch.IsChecked = s.AutoSelectServer;
        AutoConnectSwitch.IsChecked = s.AutoConnect;
        _loading = false;
    }

    private void RefreshProfiles()
    {
        _loading = true;
        var profiles = _store.Data.AllProfiles.ToList();
        var selected = _store.Data.SelectedProfile;
        ProfileList.ItemsSource = profiles;
        HomeProfileCombo.ItemsSource = profiles;
        ProfileList.SelectedItem = selected;
        HomeProfileCombo.SelectedItem = selected;
        NoProfilesText.IsVisible = profiles.Count == 0;
        ProfileList.IsVisible = profiles.Count > 0;
        int incoming = profiles.Count(p => p.ProtocolShort is "VLESS" or "VMESS" or "TROJ" or "HY2" or "TUIC");
        ProfileCountText.Text = profiles.Count == 0 ? "0 профилей" : $"{profiles.Count} {RussianPlural(profiles.Count, "профиль", "профиля", "профилей")}";
        _loading = false;
    }

    private static string RussianPlural(int n, string one, string few, string many) { int a = Math.Abs(n) % 100, b = a % 10; if (a > 10 && a < 20) return many; if (b > 1 && b < 5) return few; if (b == 1) return one; return many; }

    private void SelectProfile(Profile? p)
    {
        if (_loading || p == null) return;
        if (_store.Data.Settings.SelectedProfileId == p.Id) return;
        _store.Data.Settings.SelectedProfileId = p.Id;
        _store.Save();
        _loading = true; HomeProfileCombo.SelectedItem = p; ProfileList.SelectedItem = p; _loading = false;
        if (_engine.State is LabEngineState.Connected or LabEngineState.Connecting) UpdateAll();
        else UpdateAll();
    }
    private void OnProfileComboChanged(object? sender, SelectionChangedEventArgs e) => SelectProfile(HomeProfileCombo.SelectedItem as Profile);
    private void OnProfileListChanged(object? sender, SelectionChangedEventArgs e) => SelectProfile(ProfileList.SelectedItem as Profile);

    private void OnConnectClick(object? sender, RoutedEventArgs e) { if (_engine.State == LabEngineState.Connected) _engine.DisconnectAsync(); else _engine.ConnectAsync(); }

    private async void OnImportClick(object? sender, RoutedEventArgs e)
    {
        var input = (ImportBox.Text ?? "").Trim();
        if (input.Length == 0) { ImportStatus.Text = "Вставьте ссылку или конфиг."; return; }
        ImportButton.IsEnabled = false; ImportStatus.Text = "Разбираю через Rust core…";
        try
        {
            var sub = await Task.Run(() => ImportSubscription(input));
            var existing = _store.Data.Subscriptions.FindIndex(s => s.Id == sub.Id);
            if (existing >= 0) _store.Data.Subscriptions[existing] = sub; else _store.Data.Subscriptions.Add(sub);
            if (_store.Data.SelectedProfile == null || string.IsNullOrEmpty(_store.Data.Settings.SelectedProfileId)) _store.Data.Settings.SelectedProfileId = sub.Profiles.FirstOrDefault()?.Id;
            _store.Save(); _store.Log("Импортирована подписка: " + sub.Title + " (" + sub.Profiles.Count + ")");
            ImportBox.Text = ""; ImportStatus.Text = "Готово: " + sub.Title + " · " + sub.Profiles.Count + " профилей.";
            try { RefreshProfiles(); UpdateAll(); } catch { }
        }
        catch (Exception ex) { ImportStatus.Text = ex.Message; _store.Log("Ошибка импорта: " + ex.Message); }
        finally { ImportButton.IsEnabled = true; }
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
            http.DefaultRequestHeaders.UserAgent.ParseAdd("ArtishaConnectLab/2.0 Avalonia (sing-box 1.14.10)");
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
            _ = text;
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

    private void OnModeChanged(object? sender, SelectionChangedEventArgs e)
    {
        if (_loading) return;
        _store.Data.Settings.ConnectionMode = ModeBox.SelectedIndex == 1 ? "TUN" : "PROXY"; _store.Save();
        ProtectionHintText.Text = _engine.State == LabEngineState.Connected ? "Режим сохранён. Переподключитесь, чтобы применить." : "Режим сохранён. Он будет использован при следующем подключении.";
        UpdateAll();
    }

    private void OnSettingToggleChanged(object? sender, RoutedEventArgs e)
    {
        if (_loading) return;
        var s = _store.Data.Settings;
        s.RoutingMode = SmartRoutingSwitch.IsChecked == true ? "SMART" : "GLOBAL";
        s.BlockAds = BlockAdsSwitch.IsChecked == true;
        s.AutoSelectServer = AutoSelectSwitch.IsChecked == true;
        s.AutoConnect = AutoConnectSwitch.IsChecked == true;
        _store.Save(); UpdateAll();
    }

    private void OnNavHome(object? sender, RoutedEventArgs e) => ShowPage("home");
    private void OnNavLocations(object? sender, RoutedEventArgs e) => ShowPage("locations");
    private void OnNavProtection(object? sender, RoutedEventArgs e) => ShowPage("protection");
    private void OnNavMore(object? sender, RoutedEventArgs e) => ShowPage("more");
    private void OnNavLogs(object? sender, RoutedEventArgs e) => ShowPage("logs");
    private void ShowPage(string page)
    {
        _page = page;
        PageHome.IsVisible = page == "home"; PageLocations.IsVisible = page == "locations"; PageProtection.IsVisible = page == "protection"; PageMore.IsVisible = page == "more"; PageLogs.IsVisible = page == "logs";
        PageTitleText.Text = page switch { "home" => "Главная", "locations" => "Локации", "protection" => "Защита", "more" => "Ещё", _ => "Журнал" };
        foreach (var (btn, key) in new[] { (NavHome, "home"), (NavLocations, "locations"), (NavProtection, "protection"), (NavMore, "more"), (NavLogs, "logs") }) btn.Classes.Set("active", key == page);
        if (page == "logs") UpdateLogs();
        PageScroll.Offset = new Vector(0, 0);
    }

    private void UpdateAll()
    {
        var s = _store.Data.Settings; var selected = _store.Data.SelectedProfile; var st = _engine.State;
        SidebarSubText.Text = s.ConnectionMode == "TUN" ? "TUN · Wintun" : "Системный прокси · :2081";
        if (selected != null) { HomeProfileName.Text = selected.Name; HomeProfileSub.Text = selected.ProtocolLabel + " · " + selected.Server + ":" + selected.Port; HomeProfileCombo.SelectedItem = selected; ProfileList.SelectedItem = selected; }
        else { HomeProfileName.Text = "Профиль не выбран"; HomeProfileSub.Text = "Добавьте подписку во вкладке «Локации»"; }
        var (text, detail, button, dot) = st switch
        {
            LabEngineState.Connected => ("Подключено", (s.ConnectionMode == "TUN" ? "TUN-адаптер" : "Системный прокси 127.0.0.1:" + LabEngine.MixedPort) + " · sing-box 1.14.10", "Отключить", "#51DFB8"),
            LabEngineState.Connecting => ("Подключаем…", "Запускаю sing-box и проверяю соединение", "Подключаем…", "#FFD079"),
            LabEngineState.Disconnecting => ("Отключаем…", "Останавливаю sing-box и возвращаю прокси", "Отключаем…", "#FFD079"),
            LabEngineState.Error => ("Ошибка", "Соединение не установлено", "Повторить", "#FF8291"),
            _ => ("Отключено", "Готово к подключению", "Подключить", "#6F8CA3")
        };
        HomeStateText.Text = text; HomeStateDetailText.Text = detail; ConnectButton.Content = button;
        SidebarStateText.Text = text; SidebarDot.Background = Brush.Parse(dot);
        ConnectButton.IsEnabled = st is LabEngineState.Disconnected or LabEngineState.Error or LabEngineState.Connected;
        HomeErrorText.IsVisible = st == LabEngineState.Error && !string.IsNullOrWhiteSpace(_engine.Error); HomeErrorText.Text = _engine.Error;
        UpdateLive();
        if (_page == "logs") UpdateLogs();
    }

    private void UpdateLive()
    {
        if (_engine.State == LabEngineState.Connected)
        {
            var ts = DateTime.Now - _engine.ConnectedAt; HomeTimeText.Text = ((int)ts.TotalHours).ToString("00") + ":" + ts.Minutes.ToString("00") + ":" + ts.Seconds.ToString("00");
            HomeTrafficText.Text = Bytes(_engine.DownloadTotal) + " / " + Bytes(_engine.UploadTotal);
            HomeSpeedText.Text = "↓ " + Rate(_engine.DownloadSpeed) + "   ↑ " + Rate(_engine.UploadSpeed);
            HomeTotalsText.Text = "Трафик: ↓ " + Bytes(_engine.DownloadTotal) + " · ↑ " + Bytes(_engine.UploadTotal);
        }
        else
        {
            HomeTimeText.Text = "—"; HomeTrafficText.Text = "— / —"; HomeSpeedText.Text = "↓ 0 Б/с   ↑ 0 Б/с"; HomeTotalsText.Text = "Трафик: —";
        }
    }
    private static string Bytes(long bytes)
    {
        if (bytes < 1024) return bytes + " Б"; if (bytes < 1024L * 1024) return (bytes / 1024.0).ToString("0.0") + " КБ"; if (bytes < 1024L * 1024 * 1024) return (bytes / 1048576.0).ToString("0.0") + " МБ"; return (bytes / 1073741824.0).ToString("0.00") + " ГБ";
    }
    private static string Rate(long bytes) => Bytes(bytes) + "/с";

    private void UpdateLogs() => LogsText.Text = _store.Logs.Count == 0 ? "Пока пусто" : string.Join("\n", _store.Logs.TakeLast(80));

    private void OnMinimize(object? sender, RoutedEventArgs e) => WindowState = WindowState.Minimized;
    private void OnClose(object? sender, RoutedEventArgs e) => Close();
    private void OnTitleBarPressed(object? sender, PointerPressedEventArgs e)
    {
        if (e.GetCurrentPoint(this).Properties.IsLeftButtonPressed && e.Source is not Button) BeginMoveDrag(e);
    }
    private async void OnOpenReleases(object? sender, RoutedEventArgs e)
    {
        try { var top = GetTopLevel(this); if (top != null) await top.Launcher.LaunchUriAsync(new Uri("https://github.com/singularitypage/ArtishaConnect-Desktop/releases")); } catch { }
    }
    private void OnOpenDataFolder(object? sender, RoutedEventArgs e)
    {
        try { Process.Start(new ProcessStartInfo("explorer.exe", "\"" + _store.DataDir + "\"") { UseShellExecute = true }); } catch { }
    }

    private async Task RenderAll()
    {
        await Task.Delay(700);
        foreach (var (page, name) in new[] { ("home", "01-home"), ("locations", "02-locations"), ("protection", "03-protection"), ("more", "04-more") })
        { ShowPage(page); await Task.Delay(250); Capture(Path.Combine(_renderDir!, name + ".png")); }
        Close();
    }
    private void Capture(string path)
    {
        try
        {
            var size = new PixelSize(Math.Max(1, (int)Bounds.Width), Math.Max(1, (int)Bounds.Height));
            using var rtb = new RenderTargetBitmap(size, new Vector(96, 96));
            rtb.Render(this); rtb.Save(path);
        }
        catch (Exception ex) { _store.Log("Render: " + ex.Message); }
    }
}
