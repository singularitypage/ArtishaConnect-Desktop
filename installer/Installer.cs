// Artisha Connect — standalone per-user Windows installer.
// Extracts the embedded app-image payload directly into %LOCALAPPDATA%\Artisha Connect (no system
// TEMP extraction like WiX Burn), creates shortcuts and an Add/Remove Programs entry.
// Built by build.ps1 -Installer with the .NET Framework 4 csc.exe; requires no runtime install
// beyond the .NET Framework 4.8 present in Windows 10/11.
using System;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Text;
using System.Windows.Forms;
using Microsoft.Win32;

namespace ArtishaInstall {
    static class Program {
        const string AppName = "Artisha Connect";
        const string UninstallKey = @"Software\Microsoft\Windows\CurrentVersion\Uninstall\ArtishaConnectDesktop";

        static int Main(string[] args) {
            bool quiet = false, noLaunch = false;
            string target = null;
            bool explicitTarget = false;
            foreach (string a in args) {
                string low = a.ToLowerInvariant();
                if (low == "/quiet" || low == "/s" || low == "/silent") quiet = true;
                else if (low == "/nolaunch") noLaunch = true;
                else if (low.StartsWith("/dir=")) { target = a.Substring(5).Trim('"'); explicitTarget = true; }
            }
            if (target == null) target = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), AppName);
            target = Path.GetFullPath(target);
            string version = InstallerInfo.Version;
            try { Directory.CreateDirectory(target); }
            catch (Exception ex) {
                if (explicitTarget) {
                    Console.Error.WriteLine("Artisha Connect installer: cannot use install dir " + target + ": " + ex.Message);
                    if (!quiet) MessageBox.Show("Недоступна папка установки " + target + ": " + ex.Message, AppName + " — ошибка установки", MessageBoxButtons.OK, MessageBoxIcon.Error);
                    return 1;
                }
                // Restricted environments (or a broken LocalAppData ACL) can deny writes there.
                // Fall back to a folder beside the setup EXE instead of aborting the installation.
                string beside = Path.Combine(Path.GetDirectoryName(Application.ExecutablePath) ?? Environment.CurrentDirectory, AppName);
                Console.Error.WriteLine("LocalAppData недоступна (" + ex.Message + "); установка в " + beside);
                target = Path.GetFullPath(beside);
                Directory.CreateDirectory(target);
            }
            if (!quiet) {
                DialogResult answer = MessageBox.Show(
                    "Установить " + AppName + " " + version + " для текущего пользователя?" +
                    "\n\nПапка установки: " + target +
                    "\nБудут созданы ярлыки на рабочем столе и в меню «Пуск»." +
                    "\n\nЕсли приложение уже запущено, сначала закройте его (включая значок в трее).",
                    AppName + " — установка", MessageBoxButtons.YesNo, MessageBoxIcon.Question);
                if (answer != DialogResult.Yes) return 1;
            }
            try {
                ExtractPayload(target);
                WriteUninstaller(target, version);
                try { RunPostInstall(target, version); } catch (Exception ex) { Console.Error.WriteLine("Post-install integration skipped: " + ex.Message); }
                if (!quiet) {
                    MessageBox.Show(AppName + " " + version + " установлен." +
                        "\n\nЗапустить: " + Path.Combine(target, AppName + ".exe"),
                        AppName, MessageBoxButtons.OK, MessageBoxIcon.Information);
                }
                if (!noLaunch) {
                    try {
                        Process.Start(new ProcessStartInfo {
                            FileName = Path.Combine(target, AppName + ".exe"),
                            WorkingDirectory = target,
                            UseShellExecute = true
                        });
                    } catch (Exception ex) {
                        if (!quiet) MessageBox.Show("Не удалось запустить приложение: " + ex.Message, AppName, MessageBoxButtons.OK, MessageBoxIcon.Warning);
                        return 2;
                    }
                }
                return 0;
            } catch (Exception ex) {
                try { Console.Error.WriteLine("Artisha Connect installer: " + ex); } catch (Exception) {}
                if (!quiet) MessageBox.Show("Не удалось установить " + AppName + ": " + ex.Message +
                    "\n\nЕсли приложение запущено, закройте его полностью (включая трей) и повторите установку.",
                    AppName + " — ошибка установки", MessageBoxButtons.OK, MessageBoxIcon.Error);
                return 1;
            }
        }

        static void ExtractPayload(string target) {
            Assembly asm = Assembly.GetExecutingAssembly();
            using (Stream payload = asm.GetManifestResourceStream("payload.zip")) {
                if (payload == null) throw new Exception("В установщике отсутствует встроенный payload.zip");
                using (ZipArchive zip = new ZipArchive(payload, ZipArchiveMode.Read)) {
                    string fullTarget = Path.GetFullPath(target);
                    if (!fullTarget.EndsWith(Path.DirectorySeparatorChar.ToString())) fullTarget += Path.DirectorySeparatorChar;
                    foreach (ZipArchiveEntry entry in zip.Entries) {
                        if (string.IsNullOrEmpty(entry.Name)) continue; // directory entry
                        string relative = entry.FullName.Replace('/', Path.DirectorySeparatorChar).Replace('\\', Path.DirectorySeparatorChar);
                        string destination = Path.GetFullPath(Path.Combine(target, relative));
                        if (!destination.StartsWith(fullTarget, StringComparison.OrdinalIgnoreCase)) throw new Exception("Некорректный путь в установочном архиве");
                        string parent = Path.GetDirectoryName(destination);
                        if (!Directory.Exists(parent)) Directory.CreateDirectory(parent);
                        using (Stream input = entry.Open())
                        using (FileStream output = new FileStream(destination, FileMode.Create, FileAccess.Write, FileShare.None)) {
                            input.CopyTo(output);
                        }
                    }
                }
            }
        }

        static void CreateShortcuts(string target) {
            string exe = Path.Combine(target, AppName + ".exe");
            string icon = Path.Combine(target, "app", "resources", "app.ico");
            Type shellType = Type.GetTypeFromProgID("WScript.Shell");
            if (shellType == null) return;
            object shell = Activator.CreateInstance(shellType);
            try {
                string desktop = Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory);
                string programs = Environment.GetFolderPath(Environment.SpecialFolder.Programs);
                try { MakeShortcut(shellType, shell, Path.Combine(desktop, AppName + ".lnk"), exe, target, icon, "Artisha Connect — прокси-клиент для Windows"); }
                catch (Exception ex) { Console.Error.WriteLine("Desktop shortcut skipped: " + ex.Message); }
                try { MakeShortcut(shellType, shell, Path.Combine(programs, AppName + ".lnk"), exe, target, icon, "Artisha Connect — прокси-клиент для Windows"); }
                catch (Exception ex) { Console.Error.WriteLine("Start menu shortcut skipped: " + ex.Message); }
            } finally {
                if (Marshal.IsComObject(shell)) Marshal.ReleaseComObject(shell);
            }
        }

        static void MakeShortcut(Type shellType, object shell, string link, string exe, string workdir, string icon, string description) {
            object shortcut = shellType.InvokeMember("CreateShortcut", BindingFlags.InvokeMethod, null, shell, new object[] { link });
            try {
                Type t = shortcut.GetType();
                t.InvokeMember("TargetPath", BindingFlags.SetProperty, null, shortcut, new object[] { exe });
                t.InvokeMember("WorkingDirectory", BindingFlags.SetProperty, null, shortcut, new object[] { workdir });
                t.InvokeMember("IconLocation", BindingFlags.SetProperty, null, shortcut, new object[] { icon + ",0" });
                t.InvokeMember("Description", BindingFlags.SetProperty, null, shortcut, new object[] { description });
                t.InvokeMember("Save", BindingFlags.InvokeMethod, null, shortcut, null);
            } finally {
                if (Marshal.IsComObject(shortcut)) Marshal.ReleaseComObject(shortcut);
            }
        }

        static void WriteUninstaller(string target, string version) {
            string ps = "$ErrorActionPreference='SilentlyContinue'\n" +
                "$dir = Split-Path -Parent $MyInvocation.MyCommand.Path\n" +
                "Remove-Item (Join-Path ([Environment]::GetFolderPath('Desktop')) 'Artisha Connect.lnk') -Force\n" +
                "Remove-Item (Join-Path ([Environment]::GetFolderPath('Programs')) 'Artisha Connect.lnk') -Force\n" +
                "Remove-Item 'HKCU:\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\ArtishaConnectDesktop' -Recurse -Force\n" +
                "$parent = Split-Path -Parent $dir\n" +
                "Start-Process -FilePath 'cmd.exe' -WindowStyle Hidden -ArgumentList '/c','ping 127.0.0.1 -n 2 >nul & rmdir /s /q \"" + target.Replace("\"", "\"\"") + "\"'\n";
            File.WriteAllText(Path.Combine(target, "uninstall.ps1"), ps, new UTF8Encoding(true));
            string cmd = "@echo off\r\npowershell.exe -NoProfile -ExecutionPolicy Bypass -File \"%~dp0uninstall.ps1\"\r\n";
            File.WriteAllText(Path.Combine(target, "Uninstall Artisha Connect.cmd"), cmd, Encoding.ASCII);
        }

        static string Ps(string value) { return "'" + value.Replace("'", "''") + "'"; }

        // Shortcuts and Add/Remove Programs are created by Windows PowerShell (WScript.Shell COM and
        // HKCU registry), which is available on every Windows 10/11 and avoids COM interop quirks.
        static void RunPostInstall(string target, string version) {
            string exe = Path.Combine(target, AppName + ".exe");
            string icon = Path.Combine(target, "app", "resources", "app.ico");
            string ps =
                "$ErrorActionPreference='SilentlyContinue'\n" +
                "$sh=New-Object -ComObject WScript.Shell\n" +
                "foreach($dir in @([Environment]::GetFolderPath('Desktop'),[Environment]::GetFolderPath('Programs'))){\n" +
                "  $link=Join-Path $dir 'Artisha Connect.lnk'\n" +
                "  $s=$sh.CreateShortcut($link)\n" +
                "  $s.TargetPath=" + Ps(exe) + "\n" +
                "  $s.WorkingDirectory=" + Ps(target) + "\n" +
                "  $s.IconLocation=" + Ps(icon + ",0") + "\n" +
                "  $s.Description='Artisha Connect — прокси-клиент для Windows'\n" +
                "  $s.Save()\n" +
                "}\n" +
                "$key='HKCU:\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\ArtishaConnectDesktop'\n" +
                "New-Item -Path $key -Force | Out-Null\n" +
                "$size=[int]((Get-ChildItem " + Ps(target) + " -Recurse -File | Measure-Object Length -Sum).Sum / 1024)\n" +
                "Set-ItemProperty -Path $key -Name DisplayName -Value " + Ps(AppName + " " + version) + "\n" +
                "Set-ItemProperty -Path $key -Name DisplayVersion -Value " + Ps(version) + "\n" +
                "Set-ItemProperty -Path $key -Name Publisher -Value 'Artisha'\n" +
                "Set-ItemProperty -Path $key -Name InstallLocation -Value " + Ps(target) + "\n" +
                "Set-ItemProperty -Path $key -Name DisplayIcon -Value " + Ps(icon + ",0") + "\n" +
                "Set-ItemProperty -Path $key -Name UninstallString -Value " + Ps("powershell.exe -NoProfile -ExecutionPolicy Bypass -File \"" + Path.Combine(target, "uninstall.ps1") + "\"") + "\n" +
                "Set-ItemProperty -Path $key -Name NoModify -Value 1 -Type DWord\n" +
                "Set-ItemProperty -Path $key -Name NoRepair -Value 1 -Type DWord\n" +
                "Set-ItemProperty -Path $key -Name EstimatedSize -Value $size -Type DWord\n";
            string file = Path.Combine(target, "install-links.ps1");
            File.WriteAllText(file, ps, new UTF8Encoding(true));
            ProcessStartInfo info = new ProcessStartInfo("powershell.exe", "-NoProfile -ExecutionPolicy Bypass -File \"" + file + "\"");
            info.UseShellExecute = false; info.CreateNoWindow = true; info.RedirectStandardError = true; info.RedirectStandardOutput = true;
            using (Process p = Process.Start(info)) {
                string err = p.StandardError.ReadToEnd();
                p.WaitForExit(20000);
                if (p.ExitCode != 0) Console.Error.WriteLine("Post-install integration failed: " + err);
            }
            try { File.Delete(file); } catch (Exception) {}
        }

        static void RegisterUninstall(string target, string version) {
            using (RegistryKey key = Registry.CurrentUser.CreateSubKey(UninstallKey)) {
                if (key == null) return;
                string exe = Path.Combine(target, AppName + ".exe");
                string icon = Path.Combine(target, "app", "resources", "app.ico");
                key.SetValue("DisplayName", AppName + " " + version);
                key.SetValue("DisplayVersion", version);
                key.SetValue("Publisher", "Artisha");
                key.SetValue("InstallLocation", target);
                key.SetValue("DisplayIcon", icon + ",0");
                key.SetValue("UninstallString", "powershell.exe -NoProfile -ExecutionPolicy Bypass -File \"" + Path.Combine(target, "uninstall.ps1") + "\"");
                key.SetValue("NoModify", 1, RegistryValueKind.DWord);
                key.SetValue("NoRepair", 1, RegistryValueKind.DWord);
                try {
                    long size = 0;
                    foreach (FileInfo f in new DirectoryInfo(target).GetFiles("*", SearchOption.AllDirectories)) size += f.Length;
                    key.SetValue("EstimatedSize", (int)(size / 1024), RegistryValueKind.DWord);
                } catch (Exception) {}
            }
        }
    }
}
