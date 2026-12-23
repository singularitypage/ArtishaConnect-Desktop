using System.Diagnostics;
using Avalonia;

namespace ArtishaConnectLab;

internal static class Program
{
    [STAThread]
    public static int Main(string[] args)
    {
        if (args.Contains("--path-test")) { Console.WriteLine("APPDATA=" + Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData)); return 0; }
        if (args.Contains("--self-test")) return SelfTest();
        if (args.Contains("--smoke-connect")) return SmokeConnect();
        BuildAvaloniaApp().StartWithClassicDesktopLifetime(args);
        return 0;
    }

    private static int SelfTest()
    {
        try
        {
            var store = LabStore.OpenDefault(false);
            Console.WriteLine("LAB_DATA=" + store.DataDir);
            Console.WriteLine("PROFILES=" + store.Data.AllProfiles.Count());
            Console.WriteLine("RUST=" + NativeCore.Version());
            var engine = new LabEngine(store);
            var singBox = Path.Combine(engine.ResourceRoot, "bin", "sing-box.exe");
            Console.WriteLine("SINGBOX=" + File.Exists(singBox) + " " + singBox);
            var sel = store.Data.SelectedProfile ?? throw new Exception("no selected profile");
            Console.WriteLine("SELECTED=" + sel.ProtocolLabel + " · " + sel.Name);
            foreach (var tun in new[] { false, true })
            {
                var cfg = engine.BuildConfigForCheck(tun);
                var f = Path.Combine(store.DataDir, "selftest-" + (tun ? "tun" : "proxy") + ".json");
                File.WriteAllText(f, cfg);
                using var p = Process.Start(new ProcessStartInfo(singBox) { UseShellExecute = false, RedirectStandardOutput = true, RedirectStandardError = true, CreateNoWindow = true, WorkingDirectory = Path.GetDirectoryName(singBox)!, ArgumentList = { "check", "-c", f } })!;
                var err = p.StandardError.ReadToEnd(); var outp = p.StandardOutput.ReadToEnd(); p.WaitForExit(15000);
                Console.WriteLine("CHECK_" + (tun ? "TUN" : "PROXY") + "=" + p.ExitCode + " " + (err + outp).Trim().Replace('\n', ' '));
                if (p.ExitCode != 0) return 1;
            }
            Console.WriteLine("SELFTEST_OK");
            return 0;
        }
        catch (Exception ex) { Console.WriteLine("SELFTEST_ERROR=" + ex); return 1; }
    }

    private static int SmokeConnect()
    {
        try
        {
            var store = LabStore.OpenDefault(false);
            store.Data.Settings.ConnectionMode = "PROXY";
            var engine = new LabEngine(store);
            using var ev = new ManualResetEventSlim();
            engine.Changed += () => { if (engine.State is LabEngineState.Connected or LabEngineState.Error or LabEngineState.Disconnected) ev.Set(); };
            Console.WriteLine("SMOKE_START profiles=" + store.Data.AllProfiles.Count());
            engine.ConnectAsync();
            ev.Wait(TimeSpan.FromSeconds(25));
            Console.WriteLine("STATE1=" + engine.State + " ERR=" + engine.Error);
            if (engine.State != LabEngineState.Connected) { engine.Shutdown(); return 1; }
            Thread.Sleep(1200);
            try {
                using var hc = new HttpClient(new HttpClientHandler { Proxy = new System.Net.WebProxy("http://127.0.0.1:" + LabEngine.MixedPort), UseProxy = true }) { Timeout = TimeSpan.FromSeconds(10) };
                var response = hc.GetAsync("https://www.gstatic.com/generate_204").GetAwaiter().GetResult();
                Console.WriteLine("HTTP_PROXY_TEST=" + (int)response.StatusCode);
            } catch (Exception ex) { Console.WriteLine("HTTP_PROXY_TEST_ERROR=" + ex.Message); }
            Thread.Sleep(1500);
            Console.WriteLine("TOTALS=" + engine.DownloadTotal + "/" + engine.UploadTotal);
            engine.DisconnectAsync();
            Thread.Sleep(1200);
            Console.WriteLine("STATE2=" + engine.State + " backup=" + File.Exists(store.BackupFile));
            engine.Shutdown();
            return 0;
        }
        catch (Exception ex) { Console.WriteLine("SMOKE_ERROR=" + ex); return 1; }
    }

    public static AppBuilder BuildAvaloniaApp() => AppBuilder.Configure<App>().UsePlatformDetect().LogToTrace();
}
