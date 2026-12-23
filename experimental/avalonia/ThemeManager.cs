using Avalonia;
using Avalonia.Media;

namespace ArtishaConnectLab;

public static class ThemeManager
{
    public static bool IsLight { get; private set; }
    public static bool IsDiscord { get; private set; }
    public static string Folder => IsDiscord ? (IsLight ? "DiscordLight" : "DiscordDark") : (IsLight ? "ClassicLight" : "ClassicDark");

    private static readonly Dictionary<string, string> ClassicDark = new()
    {
        ["BG"] = "#FF06111F", ["BG_DEEP"] = "#FF040C17",
        ["SIDEBAR"] = "#FF050F1B",
        ["SURFACE"] = "#FF0B1D2F",
        ["SURFACE_ELEVATED"] = "#FF0D2337",
        ["SURFACE_HIGH"] = "#FF102B43",
        ["OUTLINE"] = "#FF1B3A53",
        ["OUTLINE_SOFT"] = "#FF143045",
        ["TEXT_PRIMARY"] = "#FFE8F4FF",
        ["TEXT_SECONDARY"] = "#FF9AB6CC",
        ["TEXT_TERTIARY"] = "#FF6F8CA4",
        ["ACCENT"] = "#FF2D9BFF",
        ["ACCENT_SECONDARY"] = "#FF61D8FF",
        ["ACCENT_SOFT"] = "#FF113652",
        ["CONNECTED"] = "#FF4DDEAA",
        ["WARNING"] = "#FFFFB54D",
        ["DANGER"] = "#FFFF6B78",
        ["GRID"] = "#4618405E",
        ["BACKDROP_TOP"] = "#FF071423",
        ["BACKDROP_BOTTOM"] = "#FF040B14",
        ["GRID_LINE"] = "#2218405E",
        ["GLOW_ONE"] = "#2C1C9CF2",
        ["GLOW_TWO"] = "#1863D8FF",
        ["SIDEBAR_TOP"] = "#FF071423",
        ["SIDEBAR_BOTTOM"] = "#FF030A13",
        ["SNOW"] = "#FFE6F5FF",
        ["TOAST_BG"] = "#F6091C2C",
        ["CHIP_BG"] = "#EB091B2B",
        ["HERO_TOP"] = "#FF0F2C47",
        ["HERO_BOTTOM"] = "#FF07182A",
        ["HERO_BORDER"] = "#FF1C4B6C",
        ["HERO_TRACK"] = "#FF0F263C",
        ["HERO_INNER"] = "#FF071726",
        ["PRIMARY_END"] = "#FF3A89FF",
        ["STATUS_BAR_BG"] = "#F808192A",
        ["WINDOW_GLYPH"] = "#FFB8D2E8",
        ["WINDOW_GLYPH_CLOSE"] = "#FFD8E5F1",
        ["WINDOW_CLOSE_HOVER"] = "#FFD04052",
        ["ON_ACCENT"] = "#FF03101C",
    };
    private static readonly Dictionary<string, string> ClassicLight = new()
    {
        ["BG"] = "#FFEBF3FC",
        ["BG_DEEP"] = "#FFE1ECF8",
        ["SIDEBAR"] = "#FFE8F1FA",
        ["SURFACE"] = "#FFFAFDFF",
        ["SURFACE_ELEVATED"] = "#FFFFFFFF",
        ["SURFACE_HIGH"] = "#FFDFECF9",
        ["OUTLINE"] = "#FFB2CDE4",
        ["OUTLINE_SOFT"] = "#FFCFE0F0",
        ["TEXT_PRIMARY"] = "#FF10253B",
        ["TEXT_SECONDARY"] = "#FF3D5973",
        ["TEXT_TERTIARY"] = "#FF637C94",
        ["ACCENT"] = "#FF1B7EE6",
        ["ACCENT_SECONDARY"] = "#FF0B7EB4",
        ["ACCENT_SOFT"] = "#FFD3E8FC",
        ["CONNECTED"] = "#FF12916F",
        ["WARNING"] = "#FFB77308",
        ["DANGER"] = "#FFD04150",
        ["GRID"] = "#262D5A82",
        ["BACKDROP_TOP"] = "#FFF3F9FF",
        ["BACKDROP_BOTTOM"] = "#FFDFEDFB",
        ["GRID_LINE"] = "#1437648C",
        ["GLOW_ONE"] = "#182D9BFF",
        ["GLOW_TWO"] = "#1461D8FF",
        ["SIDEBAR_TOP"] = "#FFEEF7FF",
        ["SIDEBAR_BOTTOM"] = "#FFDEECFA",
        ["SNOW"] = "#FF6EA5D2",
        ["TOAST_BG"] = "#FAFFFFFF",
        ["CHIP_BG"] = "#F5FFFFFF",
        ["HERO_TOP"] = "#FFFAFDFF",
        ["HERO_BOTTOM"] = "#FFDFEFFD",
        ["HERO_BORDER"] = "#FFB9D4EB",
        ["HERO_TRACK"] = "#FFDDEAF6",
        ["HERO_INNER"] = "#FFFAFDFF",
        ["PRIMARY_END"] = "#FF186EC8",
        ["STATUS_BAR_BG"] = "#FAFFFFFF",
        ["WINDOW_GLYPH"] = "#FF45607A",
        ["WINDOW_GLYPH_CLOSE"] = "#FF54667C",
        ["WINDOW_CLOSE_HOVER"] = "#FFD04150",
        ["ON_ACCENT"] = "#FF0A263E",
    };
    private static readonly Dictionary<string, string> DiscordDark = new()
    {
        ["BACKDROP_TOP"] = "#FF0B1D2F", ["BACKDROP_BOTTOM"] = "#FF0B1D2F",
        ["BG"] = "#FF0B1D2F",
        ["BG_DEEP"] = "#FF040C17",
        ["SIDEBAR"] = "#FF050F1B",
        ["SURFACE"] = "#FF11283D",
        ["SURFACE_ELEVATED"] = "#FF152F46",
        ["SURFACE_HIGH"] = "#FF1B3953",
        ["OUTLINE"] = "#5A20405B",
        ["OUTLINE_SOFT"] = "#1A4E7492",
        ["TEXT_PRIMARY"] = "#FFF0F7FF",
        ["TEXT_SECONDARY"] = "#FFB9CBDB",
        ["TEXT_TERTIARY"] = "#FF849CB5",
        ["ACCENT"] = "#FF2D9BFF",
        ["ACCENT_SECONDARY"] = "#FF61D8FF",
        ["ACCENT_SOFT"] = "#FF153A5C",
        ["CONNECTED"] = "#FF4DDEAA",
        ["WARNING"] = "#FFFFB54D",
        ["DANGER"] = "#FFFF6B78",
        ["GRID"] = "#0018405E",
        ["GRID_LINE"] = "#0018405E",
        ["GLOW_ONE"] = "#001C9CF2",
        ["GLOW_TWO"] = "#0063D8FF",
        ["SIDEBAR_TOP"] = "#FF050F1B",
        ["SIDEBAR_BOTTOM"] = "#FF050F1B",
        ["SNOW"] = "#FFE6F5FF",
        ["TOAST_BG"] = "#FA11283D",
        ["CHIP_BG"] = "#F8163149",
        ["HERO_TOP"] = "#FF11283D",
        ["HERO_BOTTOM"] = "#FF11283D",
        ["HERO_BORDER"] = "#0011283D",
        ["HERO_TRACK"] = "#FF183751",
        ["HERO_INNER"] = "#FF0A1A2A",
        ["PRIMARY_END"] = "#FF2379DC",
        ["STATUS_BAR_BG"] = "#FA10273C",
        ["WINDOW_GLYPH"] = "#FFBED4E7",
        ["WINDOW_GLYPH_CLOSE"] = "#FFE1EBF5",
        ["WINDOW_CLOSE_HOVER"] = "#FFD04052",
        ["ON_ACCENT"] = "#FF03101C",
    };
    private static readonly Dictionary<string, string> DiscordLight = new()
    {
        ["BACKDROP_TOP"] = "#FFF7F9FC", ["BACKDROP_BOTTOM"] = "#FFF7F9FC",
        ["BG"] = "#FFF7F9FC",
        ["BG_DEEP"] = "#FFECF1F7",
        ["SIDEBAR"] = "#FFF1F5FA",
        ["SURFACE"] = "#FFFFFFFF",
        ["SURFACE_ELEVATED"] = "#FFFAFCFF",
        ["SURFACE_HIGH"] = "#FFE5EEF8",
        ["OUTLINE"] = "#50A0B8CF",
        ["OUTLINE_SOFT"] = "#1C829BB4",
        ["TEXT_PRIMARY"] = "#FF142337",
        ["TEXT_SECONDARY"] = "#FF4E6278",
        ["TEXT_TERTIARY"] = "#FF73869B",
        ["ACCENT"] = "#FF1F7FE0",
        ["ACCENT_SECONDARY"] = "#FF0D87C4",
        ["ACCENT_SOFT"] = "#FFDCECF9",
        ["CONNECTED"] = "#FF149777",
        ["WARNING"] = "#FFC07A08",
        ["DANGER"] = "#FFD5495A",
        ["GRID"] = "#002D5A82",
        ["GRID_LINE"] = "#0037648C",
        ["GLOW_ONE"] = "#002D9BFF",
        ["GLOW_TWO"] = "#0061D8FF",
        ["SIDEBAR_TOP"] = "#FFF1F5FA",
        ["SIDEBAR_BOTTOM"] = "#FFF1F5FA",
        ["SNOW"] = "#FF91B4D7",
        ["TOAST_BG"] = "#FAFFFFFF",
        ["CHIP_BG"] = "#F5FFFFFF",
        ["HERO_TOP"] = "#FFFFFFFF",
        ["HERO_BOTTOM"] = "#FFFFFFFF",
        ["HERO_BORDER"] = "#00FFFFFF",
        ["HERO_TRACK"] = "#FFE1ECF7",
        ["HERO_INNER"] = "#FFFAFCFF",
        ["PRIMARY_END"] = "#FF196ECD",
        ["STATUS_BAR_BG"] = "#FAFFFFFF",
        ["WINDOW_GLYPH"] = "#FF4B6278",
        ["WINDOW_GLYPH_CLOSE"] = "#FF606E82",
        ["WINDOW_CLOSE_HOVER"] = "#FFD5495A",
        ["ON_ACCENT"] = "#FF0A263E",
    };

    public static void Apply(string? themeMode, bool experimentalDesign)
    {
        IsLight = string.Equals(themeMode, "LIGHT", StringComparison.OrdinalIgnoreCase); IsDiscord = experimentalDesign;
        var p = IsDiscord ? (IsLight ? DiscordLight : DiscordDark) : (IsLight ? ClassicLight : ClassicDark);
        var res = Application.Current!.Resources;
        foreach (var kv in p) res[kv.Key] = new SolidColorBrush(Color.Parse(kv.Value));
        var top = ColorOf(p, "HERO_TOP"); var bottom = ColorOf(p, "HERO_BOTTOM");
        res["HeroBrush"] = new LinearGradientBrush { StartPoint = new RelativePoint(0, 0, RelativeUnit.Relative), EndPoint = new RelativePoint(1, 1, RelativeUnit.Relative), GradientStops = { new GradientStop(top, 0), new GradientStop(bottom, 1) } };
        var bt = ColorOf(p, "BACKDROP_TOP"); var bb = ColorOf(p, "BACKDROP_BOTTOM");
        res["BackdropBrush"] = new LinearGradientBrush { StartPoint = new RelativePoint(0, 0, RelativeUnit.Relative), EndPoint = new RelativePoint(1, 1, RelativeUnit.Relative), GradientStops = { new GradientStop(bt, 0), new GradientStop(bb, 1) } };
        res["HeroBorderBrush"] = new SolidColorBrush(ColorOf(p, "HERO_BORDER"));
        res["SidebarBrush"] = new LinearGradientBrush { StartPoint = new RelativePoint(0, 0, RelativeUnit.Relative), EndPoint = new RelativePoint(0, 1, RelativeUnit.Relative), GradientStops = { new GradientStop(ColorOf(p, "SIDEBAR_TOP"), 0), new GradientStop(ColorOf(p, "SIDEBAR_BOTTOM"), 1) } };
        var wc = ColorOf(p, "WARNING"); res["WARNING_SOFT"] = new SolidColorBrush(Color.FromArgb(38, wc.R, wc.G, wc.B));
        var ac = ColorOf(p, "ACCENT"); res["SystemAccentColor"] = ac; res["SystemAccentColorDark1"] = ac; res["SystemAccentColorDark2"] = ac; res["SystemAccentColorDark3"] = ac;
    }

    public static Color GetColor(string key)
    {
        var res = Application.Current!.Resources; return ((SolidColorBrush)res[key]!).Color;
    }
    public static SolidColorBrush Brush(string key) => new(GetColor(key));
    public static SolidColorBrush Alpha(string key, double alpha) { var c = GetColor(key); return new SolidColorBrush(Color.FromArgb((byte)Math.Clamp((int)Math.Round(alpha * 255), 0, 255), c.R, c.G, c.B)); }
    private static Color ColorOf(Dictionary<string, string> p, string k) => Color.Parse(p[k]);
}
