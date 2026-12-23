using System.Text.Json.Nodes;
using System.Text.Json.Serialization;

namespace ArtishaConnectLab;

public sealed class Profile
{
    public string Id { get; set; } = "";
    public string Name { get; set; } = "";
    public string Type { get; set; } = "";
    public string Server { get; set; } = "";
    public int Port { get; set; }
    public string SubscriptionId { get; set; } = "";
    public JsonObject Outbound { get; set; } = new();
    public string CountryCode { get; set; } = "";

    [JsonIgnore] public string CountryName => CountryCatalog.NameFor(CountryCode);
    [JsonIgnore] public Avalonia.Media.Imaging.Bitmap? FlagBitmap => CountryCatalog.FlagFor(CountryCode);
    [JsonIgnore] public string DisplaySubtitle => (string.IsNullOrWhiteSpace(CountryName) ? "" : CountryName + " · ") + Subtitle;
    [JsonIgnore] public string ProtocolShort => Type.ToLowerInvariant() switch
    {
        "vless" => "VLESS", "vmess" => "VMESS", "trojan" => "TROJ", "hysteria2" => "HY2",
        "hysteria" => "HY2", "tuic" => "TUIC", "shadowsocks" => "SS", "anytls" => "ANY",
        "wireguard" => "WG", "socks" => "SOCKS", "http" => "HTTP", "ssh" => "SSH", _ => Type.ToUpperInvariant()
    };
    [JsonIgnore] public string ProtocolLabel => Type.ToLowerInvariant() switch
    {
        "vless" => "VLESS", "vmess" => "VMess", "trojan" => "Trojan", "hysteria2" => "Hysteria2",
        "hysteria" => "Hysteria", "tuic" => "TUIC", "shadowsocks" => "Shadowsocks", "anytls" => "AnyTLS",
        "wireguard" => "WireGuard", "socks" => "SOCKS", "http" => "HTTP", "ssh" => "SSH", _ => Type
    };
    [JsonIgnore] public string Subtitle
    {
        get
        {
            string sec = "";
            if (Outbound["tls"] is JsonObject tls && tls["enabled"]?.GetValue<bool>() == true)
                sec = (tls["reality"] is JsonObject r && r["enabled"]?.GetValue<bool>() == true) ? "Reality" : "TLS";
            bool quic = Type.Equals("hysteria2", StringComparison.OrdinalIgnoreCase) || Type.Equals("hysteria", StringComparison.OrdinalIgnoreCase) || Type.Equals("tuic", StringComparison.OrdinalIgnoreCase);
            return (quic ? "QUIC" : string.IsNullOrEmpty(sec) ? "TCP" : sec) + " · " + Server + ":" + Port;
        }
    }
    public override string ToString() => Name + " · " + ProtocolShort + " · " + Server;
}

public sealed class Subscription
{
    public string Id { get; set; } = "";
    public string Title { get; set; } = "";
    public string? Url { get; set; }
    public long UpdatedAt { get; set; }
    public bool IsLocal { get; set; }
    public long UsedBytes { get; set; }
    public long TotalBytes { get; set; }
    public long ExpiresAt { get; set; }
    public int UpdateIntervalHours { get; set; } = 24;
    public List<Profile> Profiles { get; set; } = new();
}

public sealed class LabSettings
{
    public string? SelectedProfileId { get; set; }
    public string RoutingMode { get; set; } = "SMART";
    public bool BypassRu { get; set; } = true;
    public bool BlockAds { get; set; }
    public bool AutoConnect { get; set; }
    public bool AutoSelectServer { get; set; }
    public bool KillSwitch { get; set; }
    public bool ShowMemoryUsage { get; set; }
    public string ConnectionMode { get; set; } = "PROXY";
    public Dictionary<string,string> ProcessRules { get; set; } = new();
    public string AccentColor { get; set; } = "#3CCBFF";
    public string ThemeMode { get; set; } = "DARK";
    public bool ExperimentalDesign { get; set; }
    public bool NewYearTheme { get; set; } = true;
}

public sealed class AppData
{
    public int Version { get; set; } = 1;
    public LabSettings Settings { get; set; } = new();
    public List<Subscription> Subscriptions { get; set; } = new();
    [JsonIgnore] public IEnumerable<Profile> AllProfiles => Subscriptions.SelectMany(s => s.Profiles);
    [JsonIgnore] public Profile? SelectedProfile => AllProfiles.FirstOrDefault(p => p.Id == Settings.SelectedProfileId) ?? AllProfiles.FirstOrDefault();
}
