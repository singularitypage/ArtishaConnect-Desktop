// Artisha Connect — complete Windows uninstaller. Removes app files, shortcuts, settings, logs and caches.
using System;
using System.Diagnostics;
using System.IO;
using System.Reflection;
using System.Security.Principal;
using System.Threading;
using System.Windows.Forms;
using Microsoft.Win32;
[assembly: AssemblyTitle("Artisha Connect Uninstall")]
[assembly: AssemblyProduct("Artisha Connect")]
[assembly: AssemblyCompany("Artisha Studio")]
[assembly: AssemblyCopyright("© 2026 Artisha Studio")]

static class ArtishaUninstall
{
    [STAThread]
    static int Main(string[] args)
    {
        bool silent = Array.Exists(args, a => a.Equals("--silent", StringComparison.OrdinalIgnoreCase));
        string installDir = Path.GetFullPath(AppDomain.CurrentDomain.BaseDirectory).TrimEnd('\\');
        if (!silent)
        {
            DialogResult answer = MessageBox.Show("Удалить Artisha Connect полностью?\n\nБудут удалены данное приложение, правила процессов, профили, настройки, журнал, обновления и данные в AppData. Отменить это действие будет нельзя.", "Artisha Connect · Удаление", MessageBoxButtons.YesNo, MessageBoxIcon.Warning);
            if (answer != DialogResult.Yes) return 0;
        }
        try
        {
            foreach (Process p in Process.GetProcesses())
            {
                try
                {
                    if (p.Id == Process.GetCurrentProcess().Id) continue;
                    string n = (p.ProcessName ?? "").ToLowerInvariant();
                    if (n == "artisha connect" || n == "sing-box" || n == "artishamemprobe" || n == "artishaconnectlab")
                    {
                        string path = null; try { path = p.MainModule != null ? p.MainModule.FileName : null; } catch (Exception) { }
                        if (path == null || path.StartsWith(installDir, StringComparison.OrdinalIgnoreCase)) { try { p.Kill(); p.WaitForExit(2000); } catch (Exception) { } }
                    }
                }
                catch (Exception) { }
                finally { try { p.Dispose(); } catch (Exception) { } }
            }
            try { Microsoft.Win32.Registry.CurrentUser.DeleteSubKeyTree(@"Software\Microsoft\Windows\CurrentVersion\Uninstall\ArtishaConnectDesktop", false); } catch (Exception) { }
            try {
                using (RegistryKey run = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Run", true)) {
                    if (run != null) run.DeleteValue("Artisha Connect", false);
                }
            } catch (Exception) { }
            foreach (string link in new string[] {
                Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory), "Artisha Connect.lnk"),
                Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Programs), "Artisha Connect.lnk") })
                try { if (File.Exists(link)) File.Delete(link); } catch (Exception) { }

            string appdata = Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData);
            string local = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
            foreach (string dir in new string[] {
                Path.Combine(appdata, "ArtishaConnect"), Path.Combine(appdata, "ArtishaConnectLab"),
                Path.Combine(local, "ArtishaConnectLab"), Path.Combine(local, "ArtishaConnectMemProbeTest") })
            {
                try { if (Directory.Exists(dir) && !String.Equals(Path.GetFullPath(dir).TrimEnd('\\'), installDir, StringComparison.OrdinalIgnoreCase)) Directory.Delete(dir, true); } catch (Exception) { }
            }
            try { if (Directory.Exists(installDir)) Directory.Delete(installDir, true); } catch (Exception) { }
            if (Directory.Exists(installDir))
            {
                string cmd = "/c ping 127.0.0.1 -n 3 >nul & rmdir /s /q \"" + installDir + "\"";
                ProcessStartInfo si = new ProcessStartInfo("cmd.exe", cmd) { UseShellExecute = false, CreateNoWindow = true, WindowStyle = ProcessWindowStyle.Hidden };
                Process.Start(si);
            }
            return 0;
        }
        catch (Exception e)
        {
            if (!silent) MessageBox.Show("Не удалось полностью удалить приложение: " + e.Message, "Artisha Connect · Удаление", MessageBoxButtons.OK, MessageBoxIcon.Error);
            return 1;
        }
    }
}
