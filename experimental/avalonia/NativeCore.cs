using System.Runtime.InteropServices;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace ArtishaConnectLab;

public static class NativeCore
{
    private const string Lib = "artisha_ffi";
    private static readonly string DllPath = FindDll();

    [DllImport(Lib, EntryPoint="artisha_ffi_version", CallingConvention=CallingConvention.Cdecl)]
    private static extern IntPtr VersionNative();
    [DllImport(Lib, EntryPoint="artisha_ffi_free", CallingConvention=CallingConvention.Cdecl)]
    private static extern void FreeNative(IntPtr ptr);
    [DllImport(Lib, EntryPoint="artisha_ffi_parse_text", CallingConvention=CallingConvention.Cdecl)]
    private static extern IntPtr ParseTextNative([MarshalAs(UnmanagedType.LPUTF8Str)] string input, [MarshalAs(UnmanagedType.LPUTF8Str)] string sourceId);
    [DllImport(Lib, EntryPoint="artisha_ffi_build_config", CallingConvention=CallingConvention.Cdecl)]
    private static extern IntPtr BuildConfigNative([MarshalAs(UnmanagedType.LPUTF8Str)] string selectedId, [MarshalAs(UnmanagedType.LPUTF8Str)] string profilesJson, [MarshalAs(UnmanagedType.LPUTF8Str)] string settingsJson, [MarshalAs(UnmanagedType.LPUTF8Str)] string ruleDir);
    [DllImport(Lib, EntryPoint="artisha_ffi_parse_update_manifest", CallingConvention=CallingConvention.Cdecl)]
    private static extern IntPtr ParseManifestNative([MarshalAs(UnmanagedType.LPUTF8Str)] string json);

    static NativeCore()
    {
        NativeLibrary.SetDllImportResolver(typeof(NativeCore).Assembly, (name, asm, path) =>
        {
            if (name == Lib) return NativeLibrary.Load(DllPath);
            return IntPtr.Zero;
        });
        _ = Version();
    }

    private static string FindDll()
    {
        string[] candidates = {
            Path.Combine(AppContext.BaseDirectory, "Resources", "native", "artisha_ffi.dll"),
            Path.Combine(AppContext.BaseDirectory, "native", "target", "release", "artisha_ffi.dll"),
            Path.Combine(Environment.CurrentDirectory, "native", "target", "release", "artisha_ffi.dll")
        };
        foreach (var c in candidates) if (File.Exists(c)) return c;
        throw new FileNotFoundException("Не найден native/artisha_ffi.dll (Rust-мост Avalonia). Пересоберите native/cargo.");
    }

    private static string Take(IntPtr ptr)
    {
        if (ptr == IntPtr.Zero) return "";
        try { return Marshal.PtrToStringUTF8(ptr) ?? ""; }
        finally { FreeNative(ptr); }
    }
    public static string Version() => Take(VersionNative());

    public static List<Profile> ParseText(string input, string sourceId)
    {
        using var doc = JsonDocument.Parse(Take(ParseTextNative(input, sourceId)));
        var root = doc.RootElement;
        if (!root.TryGetProperty("ok", out var ok) || !ok.GetBoolean())
            throw new InvalidOperationException(root.TryGetProperty("error", out var e) ? e.GetString() : "Формат не распознан");
        return JsonSerializer.Deserialize<List<Profile>>(root.GetProperty("profiles").GetRawText(), LabStore.JsonOptions) ?? new();
    }

    public static string BuildConfig(Profile selected, IEnumerable<Profile> allProfiles, LabSettings settings, string rulesDir)
    {
        var profiles = allProfiles.GroupBy(p => p.Id).Select(g => g.First()).ToList();
        if (profiles.All(p => p.Id != selected.Id)) profiles.Add(selected);
        var profilesJson = JsonSerializer.Serialize(profiles, LabStore.JsonOptions);
        var settingsJson = JsonSerializer.Serialize(settings, LabStore.JsonOptions);
        using var doc = JsonDocument.Parse(Take(BuildConfigNative(selected.Id, profilesJson, settingsJson, rulesDir)));
        var root = doc.RootElement;
        if (!root.TryGetProperty("ok", out var ok) || !ok.GetBoolean())
            throw new InvalidOperationException(root.TryGetProperty("error", out var e) ? e.GetString() : "Rust не смог собрать конфиг");
        return root.GetProperty("config").GetString() ?? "";
    }

    public static string ParseManifest(string json)
    {
        using var doc = JsonDocument.Parse(Take(ParseManifestNative(json)));
        return doc.RootElement.GetRawText();
    }
}
