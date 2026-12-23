using System.Text.Json;

namespace ArtishaConnectLab;

/// Shared opt-in switch for the experimental Avalonia desktop version.
public static class AvaloniaChannel
{
    public static string FilePath
    {
        get
        {
            var qa = Environment.GetEnvironmentVariable("ARTISHA_LAB_DATA");
            return !string.IsNullOrWhiteSpace(qa) ? Path.Combine(qa, "experimental-features.json") : Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "ArtishaConnect", "experimental-features.json");
        }
    }

    public static bool IsEnabled()
    {
        try
        {
            if (!File.Exists(FilePath)) return false;
            using var d = JsonDocument.Parse(File.ReadAllText(FilePath));
            return d.RootElement.TryGetProperty("avalonia", out var v) && v.ValueKind == JsonValueKind.True;
        }
        catch { return false; }
    }

    public static void SetEnabled(bool enabled)
    {
        try { Directory.CreateDirectory(Path.GetDirectoryName(FilePath)!); File.WriteAllText(FilePath, "{\n  \"avalonia\": " + (enabled ? "true" : "false") + "\n}\n"); } catch { }
    }
}
