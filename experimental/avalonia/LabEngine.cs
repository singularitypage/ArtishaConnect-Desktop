using System.Diagnostics;
using System.Net.Http;
using System.Net.Sockets;
using System.Security.Principal;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace ArtishaConnectLab;

public enum LabEngineState { Disconnected, Connecting, Connected, Disconnecting, Error }

/// <summary>
/// Experimental Avalonia/.NET engine: sing-box child process + per-user Windows system proxy.
/// One behaviour change versus Java is deliberate: no silent process search; everything is ours.
/// </summary>
public sealed class LabEngine
{
    private readonly LabStore _store;
    private readonly string _resources;
    private readonly object _gate = new();
    private Process? _process;
    private CancellationTokenSource? _statsCts;
    private readonly Queue<string> _recent = new();
    private readonly object _recentGate = new();
    private readonly HttpClient _http = new() { Timeout = TimeSpan.FromSeconds(2) };

    public const int MixedPort = 2080;
    public const int ClashPort = 19099;
    public LabEngineState State { get; private set; } = LabEngineState.Disconnected;
    public string Error { get; private set; } = "";
    public DateTime ConnectedAt { get; private set; }
    public long DownloadTotal { get; private set; }
    public long UploadTotal { get; private set; }
    public long DownloadSpeed { get; private set; }
    public long UploadSpeed { get; private set; }
    public string ConfigFile => Path.Combine(_store.DataDir, "engine-config.json");
    public string ResourceRoot => _resources;
    public event Action? Changed;

    public LabEngine(LabStore store, string? resources = null)
    {
        _store = store;
        _resources = resources ?? Path.Combine(AppContext.BaseDirectory, "Resources");
        SystemProxyManager.RestoreIfStale(_store.BackupFile, _store.Log);
    }

    private void Notify() => Changed?.Invoke();
    private string SingBoxExe => Path.Combine(_resources, "bin", "sing-box.exe");
    public static bool IsElevated()
    {
        try { using var id = WindowsIdentity.GetCurrent(); return new WindowsPrincipal(id).IsInRole(WindowsBuiltInRole.Administrator); }
        catch { return false; }
    }

    public string BuildConfigForCheck(bool tun)
    {
        var selected = _store.Data.SelectedProfile ?? throw new InvalidOperationException("no selected profile");
        var raw = NativeCore.BuildConfig(selected, _store.Data.AllProfiles, _store.Data.Settings, Path.Combine(_resources, "rules"));
        return Postprocess(raw, _store.Data.Settings, tun);
    }

    public void SetDemoState(LabEngineState state, long downTotal, long upTotal, DateTime connectedAt, long downloadSpeed = 0, long uploadSpeed = 0)
    {
        State = state; DownloadTotal = downTotal; UploadTotal = upTotal; ConnectedAt = connectedAt; DownloadSpeed = downloadSpeed; UploadSpeed = uploadSpeed; Notify();
    }

    public void Toggle()
    {
        if (State == LabEngineState.Connected) DisconnectAsync();
        else if (State == LabEngineState.Disconnected || State == LabEngineState.Error) ConnectAsync();
    }

    public void ConnectAsync() => Task.Run(ConnectCore);
    public void DisconnectAsync() => Task.Run(DisconnectCore);

    private void ConnectCore()
    {
        lock (_gate)
        {
            if (State is LabEngineState.Connecting or LabEngineState.Connected) return;
            State = LabEngineState.Connecting; Error = ""; Notify();
        }
        Process? p = null;
        try
        {
            var selected = _store.Data.SelectedProfile ?? throw new InvalidOperationException("Нет профиля. Добавьте подписку во вкладке «Локации».");
            bool tun = string.Equals(_store.Data.Settings.ConnectionMode, "TUN", StringComparison.OrdinalIgnoreCase);
            if (tun && !IsElevated()) throw new InvalidOperationException("TUN-режим требует запуска от имени администратора. В экспериментальной сборке доступен системный прокси.");
            if (!File.Exists(SingBoxExe)) throw new InvalidOperationException("Не найден sing-box.exe в " + Path.GetDirectoryName(SingBoxExe));
            var raw = NativeCore.BuildConfig(selected, _store.Data.AllProfiles, _store.Data.Settings, Path.Combine(_resources, "rules"));
            var config = Postprocess(raw, _store.Data.Settings, tun);
            Directory.CreateDirectory(_store.DataDir);
            File.WriteAllText(ConfigFile, config);
            _store.Log("Avalonia: конфиг собран через Rust core · " + selected.Name + " · " + selected.ProtocolLabel + " · " + (tun ? "TUN" : "системный прокси"));
            var binDir = Path.Combine(_resources, "bin");

            using (var check = Process.Start(new ProcessStartInfo(SingBoxExe) { UseShellExecute = false, RedirectStandardOutput = true, RedirectStandardError = true, CreateNoWindow = true, WorkingDirectory = binDir, ArgumentList = { "check", "-c", ConfigFile } })!)
            {
                if (check is null) throw new InvalidOperationException("Не удалось запустить sing-box check");
                var checkErr = check.StandardError.ReadToEnd(); var checkOut = check.StandardOutput.ReadToEnd();
                if (!check.WaitForExit(8000)) { try { check.Kill(true); } catch { } throw new InvalidOperationException("Проверка конфигурации sing-box не завершилась"); }
                if (check.ExitCode != 0) throw new InvalidOperationException("Config check: " + FirstLine(checkErr + " " + checkOut));
            }

            var psi = new ProcessStartInfo(SingBoxExe) { UseShellExecute = false, RedirectStandardOutput = true, RedirectStandardError = true, CreateNoWindow = true, WorkingDirectory = binDir };
            psi.ArgumentList.Add("run"); psi.ArgumentList.Add("-c"); psi.ArgumentList.Add(ConfigFile); psi.ArgumentList.Add("--disable-color");
            p = Process.Start(psi) ?? throw new InvalidOperationException("Не удалось запустить sing-box");
            _process = p;
            _ = Task.Run(() => ReadOutput(p));
            var until = DateTime.UtcNow.AddSeconds(12); bool ready = false;
            while (DateTime.UtcNow < until)
            {
                if (p.HasExited) throw new InvalidOperationException("sing-box завершился: " + LastLines());
                if (tun ? ClashReady() : PortOpen(MixedPort)) { ready = true; break; }
                Thread.Sleep(150);
            }
            if (!ready) throw new InvalidOperationException("sing-box не открыл " + (tun ? "TUN-интерфейс" : "локальный прокси 127.0.0.1:" + MixedPort) + " за 12 секунд: " + LastLines());
            if (!tun && Environment.GetEnvironmentVariable("ARTISHA_LAB_SKIP_PROXY") != "1" && !SystemProxyManager.Enable(MixedPort, _store.BackupFile, _store.Log)) throw new InvalidOperationException("Не удалось включить системный прокси Windows");
            DownloadTotal = UploadTotal = DownloadSpeed = UploadSpeed = 0;
            ConnectedAt = DateTime.Now;
            lock (_gate) { State = LabEngineState.Connected; }
            _store.Log("Avalonia: подключено через sing-box 1.14.10");
            StartStats();
            Notify();
        }
        catch (Exception ex)
        {
            try { if (p != null && !p.HasExited) p.Kill(true); } catch { }
            _process = null;
            try { SystemProxyManager.Restore(_store.BackupFile, _store.Log); } catch { }
            lock (_gate) { Error = ex.Message; State = LabEngineState.Error; }
            _store.Log("Ошибка Avalonia-движка: " + ex.Message);
            Notify();
        }
    }

    private void DisconnectCore()
    {
        LabEngineState before; lock (_gate) { before = State; State = LabEngineState.Disconnecting; }
        if (before is LabEngineState.Disconnected or LabEngineState.Disconnecting) return;
        Notify();
        try { _statsCts?.Cancel(); } catch { }
        try { SystemProxyManager.Restore(_store.BackupFile, _store.Log); } catch { }
        var p = _process; _process = null;
        try { if (p != null && !p.HasExited) { p.Kill(true); p.WaitForExit(2000); } } catch { }
        DownloadSpeed = UploadSpeed = 0;
        lock (_gate) { State = LabEngineState.Disconnected; }
        _store.Log("Avalonia: отключено");
        Notify();
    }

    public void Shutdown()
    {
        _statsCts?.Cancel();
        try { if (_process != null && !_process.HasExited) _process.Kill(true); } catch { }
        try { SystemProxyManager.Restore(_store.BackupFile, _store.Log); } catch { }
    }

    private async Task ReadOutput(Process p)
    {
        try { while (!p.HasExited || !p.StandardOutput.EndOfStream) { var line = await p.StandardOutput.ReadLineAsync(); if (line is null) break; CaptureLine(line); } } catch { }
        try { while (true) { var line = await p.StandardError.ReadLineAsync(); if (line is null) break; CaptureLine(line); } } catch { }
    }
    private void CaptureLine(string line) { lock (_recentGate) { _recent.Enqueue(line); while (_recent.Count > 14) _recent.Dequeue(); } _store.Log("sing-box: " + line); }
    private string LastLines() { lock (_recentGate) return _recent.Count == 0 ? "нет вывода sing-box" : string.Join(" | ", _recent.TakeLast(3)); }
    private static string FirstLine(string s) { foreach (var l in s.Split('\n')) if (!string.IsNullOrWhiteSpace(l)) return l.Trim(); return s.Trim(); }
    private static bool PortOpen(int port) { try { using var c = new TcpClient(); var t = c.ConnectAsync("127.0.0.1", port); return t.Wait(250) && c.Connected; } catch { return false; } }
    private bool ClashReady()
    {
        try { using var r = new HttpRequestMessage(HttpMethod.Get, "http://127.0.0.1:" + ClashPort + "/connections"); r.Headers.Add("Authorization", "Bearer artisha-desktop"); using var z = _http.Send(r); return z.IsSuccessStatusCode; } catch { return false; }
    }

    private void StartStats()
    {
        _statsCts?.Cancel(); _statsCts = new CancellationTokenSource(); var ct = _statsCts.Token;
        _ = Task.Run(async () =>
        {
            long lastDown = 0, lastUp = 0; var lastAt = DateTime.UtcNow;
            while (!ct.IsCancellationRequested && State == LabEngineState.Connected)
            {
                try
                {
                    using var r = new HttpRequestMessage(HttpMethod.Get, "http://127.0.0.1:" + ClashPort + "/connections");
                    r.Headers.Add("Authorization", "Bearer artisha-desktop");
                    using var z = await _http.SendAsync(r, ct); if (z.IsSuccessStatusCode)
                    {
                        using var d = JsonDocument.Parse(await z.Content.ReadAsStringAsync(ct)); var root = d.RootElement;
                        long down = root.TryGetProperty("downloadTotal", out var x) ? x.GetInt64() : 0; long up = root.TryGetProperty("uploadTotal", out var y) ? y.GetInt64() : 0;
                        var now = DateTime.UtcNow; double dt = Math.Max(0.2, (now - lastAt).TotalSeconds);
                        if (down >= lastDown) DownloadSpeed = (long)((down - lastDown) / dt); if (up >= lastUp) UploadSpeed = (long)((up - lastUp) / dt);
                        DownloadTotal = Math.Max(DownloadTotal, down); UploadTotal = Math.Max(UploadTotal, up); lastDown = down; lastUp = up; lastAt = now; Notify();
                    }
                } catch { }
                try { await Task.Delay(1000, ct); } catch { break; }
            }
        }, ct);
    }

    private static string Postprocess(string raw, LabSettings settings, bool tun)
    {
        var config = JsonNode.Parse(raw)!.AsObject();
        var api = new JsonObject { ["external_controller"] = "127.0.0.1:" + ClashPort, ["secret"] = "artisha-desktop" };
        config["experimental"] = new JsonObject { ["clash_api"] = api };
        config["log"] = new JsonObject { ["level"] = "info", ["timestamp"] = true };
        if (!tun)
        {
            config["inbounds"] = new JsonArray(new JsonObject { ["type"] = "mixed", ["tag"] = "mixed-in", ["listen"] = "127.0.0.1", ["listen_port"] = (long)MixedPort, ["set_system_proxy"] = false });
        }
        else
        {
            if (config["inbounds"] is JsonArray ib)
                foreach (var n in ib) if (n is JsonObject io && io["type"]?.GetValue<string>()?.Equals("tun", StringComparison.OrdinalIgnoreCase) == true) { io["mtu"] = 1400; io["stack"] = "system"; }
        }
        EnsureUdp(config);
        ApplyProcessRules(config, settings);
        if (tun) RestrictIpv4(config);
        return config.ToJsonString(new JsonSerializerOptions { WriteIndented = true });
    }

    private static void EnsureUdp(JsonObject config)
    {
        if (config["outbounds"] is not JsonArray outs) return;
        foreach (var n in outs)
        {
            if (n is not JsonObject o) continue; var type = o["type"]?.GetValue<string>()?.ToLowerInvariant() ?? "";
            if (type is not ("vless" or "vmess")) continue;
            var cur = o["packet_encoding"]?.GetValue<string>(); if (!string.IsNullOrWhiteSpace(cur)) continue;
            o["packet_encoding"] = "xudp";
        }
    }

    private static void ApplyProcessRules(JsonObject config, LabSettings settings)
    {
        if (settings.ProcessRules is null || settings.ProcessRules.Count == 0) return;
        var route = config["route"] as JsonObject ?? new JsonObject(); var oldRules = route["rules"] as JsonArray ?? new JsonArray(); var nr = new JsonArray();
        foreach (var kv in settings.ProcessRules) { var name = kv.Key.Trim(); if (name.Length == 0 || kv.Value is not ("direct" or "proxy")) continue; nr.Add(new JsonObject { ["process_name"] = new JsonArray(name), ["action"] = "route", ["outbound"] = kv.Value == "direct" ? "direct" : "proxy" }); }
        foreach (var n in oldRules) nr.Add(n?.DeepClone()); route["rules"] = nr; config["route"] = route;
    }

    private static void RestrictIpv4(JsonObject config)
    {
        if (config["dns"] is JsonObject dns) dns["strategy"] = "ipv4_only";
        var route = config["route"] as JsonObject ?? new JsonObject(); var rules = route["rules"] as JsonArray ?? new JsonArray(); int at = 0;
        for (int i = 0; i < rules.Count; i++) if (rules[i]?["action"]?.GetValue<string>() == "hijack-dns") { at = i + 1; break; }
        rules.Insert(at, new JsonObject { ["action"] = "reject", ["ip_cidr"] = new JsonArray("::/0") }); route["rules"] = rules; config["route"] = route;
    }
}
