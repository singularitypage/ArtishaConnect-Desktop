using System.Text.Json;
using System.Text.Encodings.Web;
using System.Text.Unicode;

namespace ArtishaConnectLab;

public sealed class LabStore
{
    public static readonly JsonSerializerOptions JsonOptions = new()
    {
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase,
        PropertyNameCaseInsensitive = true,
        WriteIndented = true,
        Encoder = JavaScriptEncoder.Create(UnicodeRanges.All)
    };
    public string DataDir { get; }
    public string DataFile => Path.Combine(DataDir, "desktop-data.json");
    public string BackupFile => Path.Combine(DataDir, "system-proxy-backup.json");
    public string LogFile => Path.Combine(DataDir, "lab.log");
    public AppData Data { get; private set; } = new();
    public readonly List<string> Logs = new();
    public bool IsDemo { get; }

    public LabStore(string dataDir, bool demo = false)
    {
        DataDir = dataDir; IsDemo = demo;
        try { Directory.CreateDirectory(DataDir); } catch { }
    }

    public static LabStore OpenDefault(bool demo = false)
    {
        string dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "ArtishaConnectLab");
        var overrideDir = Environment.GetEnvironmentVariable("ARTISHA_LAB_DATA");
        if (!string.IsNullOrWhiteSpace(overrideDir)) dir = overrideDir;
        var store = new LabStore(dir, demo);
        if (!demo) store.LoadOrSeed(); else store.LoadDemo();
        return store;
    }

    private void LoadOrSeed()
    {
        try
        {
            if (!File.Exists(DataFile))
            {
                var stable = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "ArtishaConnect", "desktop-data.json");
                if (File.Exists(stable)) File.Copy(stable, DataFile);
            }
            if (File.Exists(DataFile)) Data = JsonSerializer.Deserialize<AppData>(File.ReadAllText(DataFile), JsonOptions) ?? new AppData();
            if (Data.Settings is null) Data.Settings = new LabSettings();
            if (Data.Subscriptions is null) Data.Subscriptions = new();
        }
        catch (Exception ex) { Log("Не удалось загрузить данные: " + ex.Message); Data = new AppData(); }
        if (Data.SelectedProfile is null && Data.AllProfiles.Any()) Data.Settings.SelectedProfileId = Data.AllProfiles.First().Id;
    }

    private void LoadDemo()
    {
        Data = new AppData();
        var s = Data.Settings;
        s.SelectedProfileId = "demo-vless"; s.RoutingMode = "SMART"; s.BypassRu = true; s.BlockAds = true; s.AutoSelectServer = false;
        var sub = new Subscription { Id = "demo-sub", Title = "ARTISHA-01", Url = "https://artishavpn.hopto.org/sub/demo-secret-token", UpdatedAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), IsLocal = false, UsedBytes = 35_000_000_000, TotalBytes = 100_000_000_000, ExpiresAt = DateTimeOffset.UtcNow.AddDays(9).ToUnixTimeSeconds(), UpdateIntervalHours = 12 };
        sub.Profiles.Add(DemoProfile("demo-vless", "Протокол VLESS v1", "vless", 9443, true, true));
        sub.Profiles.Add(DemoProfile("demo-hy2", "Протокол Hysteria2 v1", "hysteria2", 447, true, false));
        sub.Profiles.Add(DemoProfile("demo-tuic", "Протокол TUIC v1", "tuic", 446, true, false));
        sub.Profiles.Add(DemoProfile("demo-vmess", "Протокол VLESS v2", "vless", 7443, true, false));
        sub.Profiles.Add(DemoProfile("demo-trojan", "ОБХОД № 1 [БЕТА]", "trojan", 8443, true, false));
        Data.Subscriptions.Add(sub);
        Log("sing-box: rule-set geosite-ru loaded");
        Log("Конфигурация собрана Rust-ядром; системный прокси → 127.0.0.1:2080");
        Log("Соединение: Протокол VLESS v1 · vless · artishavpn.hopto.org:9443");
    }

    private static Profile DemoProfile(string id, string name, string type, int port, bool tls, bool reality)
    {
        var o = new System.Text.Json.Nodes.JsonObject { ["type"] = type, ["tag"] = id, ["server"] = "artishavpn.hopto.org", ["server_port"] = port };
        if (tls) o["tls"] = new System.Text.Json.Nodes.JsonObject { ["enabled"] = true, ["reality"] = new System.Text.Json.Nodes.JsonObject { ["enabled"] = reality } };
        return new Profile { Id = id, Name = name, Type = type, Server = "artishavpn.hopto.org", Port = port, SubscriptionId = "demo-sub", Outbound = o };
    }

    public void Save()
    {
        if (IsDemo) return;
        try
        {
            Directory.CreateDirectory(DataDir);
            var tmp = DataFile + ".tmp";
            File.WriteAllText(tmp, JsonSerializer.Serialize(Data, JsonOptions));
            File.Move(tmp, DataFile, true);
        }
        catch (Exception ex) { Log("Не удалось сохранить данные: " + ex.Message); }
    }

    public void Log(string message)
    {
        var line = $"{DateTime.Now:HH:mm:ss}  {message}";
        Logs.Add(line); if (Logs.Count > 300) Logs.RemoveAt(0);
        try { File.AppendAllText(LogFile, line + Environment.NewLine); } catch { }
    }
}
