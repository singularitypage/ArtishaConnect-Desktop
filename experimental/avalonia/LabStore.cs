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
        Data.Settings.SelectedProfileId = "demo-nl";
        Data.Settings.AccentColor = "#B172FF";
        var sub = new Subscription { Id = "demo-sub", Title = "Artisha Demo · Netherlands", UpdateIntervalHours = 24, UsedBytes = 36_800_000_000, TotalBytes = 100_000_000_000, ExpiresAt = DateTimeOffset.UtcNow.AddDays(24).ToUnixTimeSeconds() };
        sub.Profiles.Add(new Profile { Id = "demo-nl", Name = "Amsterdam · Reality", Type = "vless", Server = "ams-01.artisha.example", Port = 443, SubscriptionId = "demo-sub", CountryCode = "NL" });
        sub.Profiles.Add(new Profile { Id = "demo-fi", Name = "Helsinki · Hysteria2", Type = "hysteria2", Server = "hel-01.artisha.example", Port = 8443, SubscriptionId = "demo-sub", CountryCode = "FI" });
        sub.Profiles.Add(new Profile { Id = "demo-de", Name = "Frankfurt · Trojan", Type = "trojan", Server = "fra-01.artisha.example", Port = 443, SubscriptionId = "demo-sub", CountryCode = "DE" });
        Data.Subscriptions.Add(sub);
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
