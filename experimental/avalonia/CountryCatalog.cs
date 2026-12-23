using System.Collections.Concurrent;
using System.Net;
using System.Net.Http;
using System.Text.Json;
using System.Text.RegularExpressions;
using Avalonia.Media.Imaging;
using Avalonia.Platform;

namespace ArtishaConnectLab;

public sealed class CountryEntry { public string Code { get; set; } = ""; public string Name { get; set; } = ""; public string[] Aliases { get; set; } = Array.Empty<string>(); }

public static class CountryCatalog
{
    private static readonly JsonSerializerOptions JsonOptions = new() { PropertyNameCaseInsensitive = true };
    private static readonly Lazy<List<CountryEntry>> List = new(() =>
    {
        try
        {
            using var s = AssetLoader.Open(new Uri("avares://ArtishaConnectLab/Assets/countries.json"));
            using var r = new StreamReader(s);
            return JsonSerializer.Deserialize<List<CountryEntry>>(r.ReadToEnd(), JsonOptions) ?? new();
        }
        catch { return new(); }
    });
    private static readonly ConcurrentDictionary<string, Bitmap?> Bitmaps = new();
    private static readonly Dictionary<string, CountryEntry> ByCode = new();

    static CountryCatalog()
    {
        foreach (var c in List.Value) ByCode[c.Code] = c;
    }

    public static string NameFor(string? code) => !string.IsNullOrWhiteSpace(code) && ByCode.TryGetValue(code.ToUpperInvariant(), out var c) ? c.Name : "";
    public static Bitmap? FlagFor(string? code)
    {
        if (string.IsNullOrWhiteSpace(code)) return null; var key = code.ToLowerInvariant();
        return Bitmaps.GetOrAdd(key, k => { try { using var s = AssetLoader.Open(new Uri("avares://ArtishaConnectLab/Assets/Flags/" + k + ".png")); return new Bitmap(s); } catch { return null; } });
    }
    public static string? MatchName(string? text)
    {
        if (string.IsNullOrWhiteSpace(text)) return null;
        var norm = " " + Regex.Replace(text.ToLowerInvariant().Replace('ё', 'е'), @"[^\p{L}\p{N}]+", " ").Trim() + " ";
        foreach (var c in List.Value) foreach (var raw in c.Aliases)
        {
            var a = Regex.Replace(raw.ToLowerInvariant().Replace('ё', 'е'), @"[^\p{L}\p{N}]+", " ").Trim();
            if (a.Length >= 3 && norm.Contains(" " + a + " ")) return c.Code;
        }
        return null;
    }
}

public static class GeoLocator
{
    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromSeconds(6) };
    static GeoLocator() { Http.DefaultRequestHeaders.UserAgent.ParseAdd("ArtishaConnectLab/2.1 Avalonia"); }

    public static async Task<string?> LookupCountryAsync(string host)
    {
        try
        {
            string h = host.Trim().Trim('[', ']');
            IPAddress[] addresses;
            if (IPAddress.TryParse(h, out var ip)) addresses = new[] { ip }; else addresses = await Dns.GetHostAddressesAsync(h);
            var addr = addresses.FirstOrDefault(a => a.AddressFamily == System.Net.Sockets.AddressFamily.InterNetwork) ?? addresses.FirstOrDefault();
            if (addr is null) return null;
            var parts = addr.GetAddressBytes(); if (parts[0] == 10 || (parts[0] == 192 && parts[1] == 168) || (parts[0] == 172 && parts[1] >= 16 && parts[1] <= 31) || IPAddress.IsLoopback(addr)) return null;
            var raw = await Http.GetStringAsync("https://ipwho.is/" + addr + "?lang=ru");
            using var d = JsonDocument.Parse(raw); var root = d.RootElement;
            if (root.TryGetProperty("success", out var ok) && ok.GetBoolean() && root.TryGetProperty("country_code", out var cc)) return cc.GetString();
        }
        catch { }
        return null;
    }
}
