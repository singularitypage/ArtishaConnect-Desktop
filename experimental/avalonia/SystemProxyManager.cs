using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text.Json;

namespace ArtishaConnectLab;

public sealed class SystemProxyManager
{
    private const string KeyPath = @"HKCU\Software\Microsoft\Windows\CurrentVersion\Internet Settings";
    private static readonly string[] Names = { "ProxyEnable", "ProxyServer", "ProxyOverride" };
    private const int InternetOptionRefresh = 37;
    private const int InternetOptionSettingsChanged = 39;
    [DllImport("wininet.dll", SetLastError = true)] private static extern bool InternetSetOption(IntPtr hInternet, int dwOption, IntPtr lpBuffer, int dwBufferLength);

    public sealed class SavedValue { public string? Kind { get; set; } public string? Value { get; set; } }
    private sealed class CmdResult { public int Exit; public string Output = ""; }

    public static bool Enable(int port, string backupFile, Action<string> log)
    {
        try
        {
            if (!File.Exists(backupFile))
            {
                var backup = new Dictionary<string, SavedValue?>();
                foreach (var name in Names)
                {
                    var q = Query(name);
                    backup[name] = q is null ? null : new SavedValue { Kind = q.Value.Kind, Value = q.Value.Data };
                }
                Directory.CreateDirectory(Path.GetDirectoryName(backupFile)!);
                File.WriteAllText(backupFile, JsonSerializer.Serialize(backup));
            }
            bool ok = Add("ProxyEnable", "REG_DWORD", "1");
            ok &= Add("ProxyServer", "REG_SZ", "127.0.0.1:" + port);
            ok &= Add("ProxyOverride", "REG_SZ", "localhost;127.*;10.*;192.168.*;<local>");
            Notify();
            log(ok ? "Системный прокси Windows включён: 127.0.0.1:" + port : "Не удалось применить системный прокси Windows");
            return ok;
        }
        catch (Exception ex) { log("Ошибка системного прокси: " + ex.Message); return false; }
    }

    public static bool Restore(string backupFile, Action<string> log)
    {
        if (!File.Exists(backupFile)) return true;
        try
        {
            var backup = JsonSerializer.Deserialize<Dictionary<string, SavedValue?>>(File.ReadAllText(backupFile)) ?? new();
            bool ok = true;
            foreach (var name in Names)
            {
                if (backup.TryGetValue(name, out var v) && v is not null)
                    ok &= Add(name, string.IsNullOrWhiteSpace(v.Kind) ? "REG_SZ" : v.Kind!, v.Value ?? "");
                else
                    Run("delete", KeyPath, "/v", name, "/f");
            }
            Notify(); File.Delete(backupFile); log("Системный прокси Windows восстановлен"); return ok;
        }
        catch (Exception ex) { log("Не удалось восстановить системный прокси: " + ex.Message); return false; }
    }

    public static void RestoreIfStale(string backupFile, Action<string> log) { if (File.Exists(backupFile)) Restore(backupFile, log); }

    private static bool Add(string name, string type, string data) { var rr = Run("add", KeyPath, "/v", name, "/t", type, "/d", data, "/f"); if (rr.Exit != 0) Console.WriteLine("REG_ADD_FAIL " + name + " " + rr.Exit + " " + rr.Output); return rr.Exit == 0; }

    private static (string Kind, string Data)? Query(string name)
    {
        var r = Run("query", KeyPath, "/v", name);
        if (r.Exit != 0) return null;
        foreach (var line in r.Output.Split('\n'))
        {
            var t = line.Trim();
            if (!t.StartsWith(name)) continue;
            var parts = System.Text.RegularExpressions.Regex.Split(t, @"\s{2,}");
            if (parts.Length >= 3) return (parts[1].Trim(), parts[2].Trim());
        }
        return null;
    }

    private static CmdResult Run(params string[] args)
    {
        try
        {
            var psi = new ProcessStartInfo("reg.exe") { UseShellExecute = false, RedirectStandardOutput = true, RedirectStandardError = true, CreateNoWindow = true };
            foreach (var a in args) psi.ArgumentList.Add(a);
            using var p = Process.Start(psi) ?? throw new Exception("Не удалось запустить reg.exe");
            var outText = p.StandardOutput.ReadToEnd(); var errText = p.StandardError.ReadToEnd(); p.WaitForExit(10000);
            return new CmdResult { Exit = p.ExitCode, Output = outText + " " + errText };
        }
        catch (Exception ex) { return new CmdResult { Exit = -1, Output = ex.Message }; }
    }

    private static void Notify()
    {
        InternetSetOption(IntPtr.Zero, InternetOptionSettingsChanged, IntPtr.Zero, 0);
        InternetSetOption(IntPtr.Zero, InternetOptionRefresh, IntPtr.Zero, 0);
    }
}
