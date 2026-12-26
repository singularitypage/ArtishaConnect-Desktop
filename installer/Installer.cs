// Artisha Connect — standalone Windows installer with a classic destination-folder wizard.
// Extracts the embedded app-image payload directly into the chosen folder (no system TEMP), creates
// shortcuts and an Add/Remove Programs entry. Built by build.ps1 -Installer with the .NET Framework
// 4 csc.exe; requires no runtime install beyond .NET Framework 4.8 present in Windows 10/11.
using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Security.Principal;
using System.Text;
using System.Windows.Forms;
using Microsoft.Win32;

[assembly: AssemblyTitle("Artisha Connect Setup")]
[assembly: AssemblyProduct("Artisha Connect")]
[assembly: AssemblyCompany("Artisha Studio")]
[assembly: AssemblyCopyright("© 2026 Artisha Studio")]

namespace ArtishaInstall {
    static class Program {
        const string AppName = "Artisha Connect";
        const string UninstallKey = @"Software\Microsoft\Windows\CurrentVersion\Uninstall\ArtishaConnectDesktop";

        static int Main(string[] args) {
            bool quiet = false, noLaunch = false, desktop = true, startMenu = true, autoUpdate = false;
            string target = null;
            string previewDir = null;
            int waitPid = 0;
            foreach (string a in args) {
                string low = a.ToLowerInvariant();
                if (low == "/quiet" || low == "/s" || low == "/silent") quiet = true;
                else if (low == "/nolaunch") noLaunch = true;
                else if (low == "/nodesktop") desktop = false;
                else if (low == "/nostartmenu") startMenu = false;
                else if (low == "/autoupdate") autoUpdate = true;
                else if (low.StartsWith("/pid=")) { int.TryParse(a.Substring(5).Trim('"'), out waitPid); }
                else if (low.StartsWith("/dir=")) { target = a.Substring(5).Trim('"'); }
                else if (low.StartsWith("/preview=")) { previewDir = a.Substring(9).Trim('"'); }
            }
            if (autoUpdate) quiet = true;
            string version = InstallerInfo.Version;
            string existing = ExistingInstallLocation();
            if (target == null && existing != null) target = existing;

            if (previewDir != null) {
                try {
                    Application.EnableVisualStyles();
                    Application.SetCompatibleTextRenderingDefault(false);
                    InstallUi.RenderPreviews(previewDir, version, target ?? DefaultUiTarget(), existing != null);
                    return 0;
                } catch (Exception ex) {
                    Console.Error.WriteLine("Installer preview failed: " + ex);
                    return 1;
                }
            }

            if (!quiet) {
                Application.EnableVisualStyles();
                Application.SetCompatibleTextRenderingDefault(false);
                string initial = target ?? DefaultUiTarget();
                using (InstallerForm form = new InstallerForm(version, initial, existing != null)) {
                    if (form.ShowDialog() != DialogResult.OK) return 1;
                    target = form.SelectedPath;
                    desktop = form.DesktopShortcut;
                    startMenu = form.StartMenuShortcut;
                }
            }

            bool quietFallbackAllowed = false;
            if (target == null) {
                // Preserve the old silent-install default (per-user LocalAppData). The visible wizard
                // defaults to Program Files instead.
                target = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), AppName);
                quietFallbackAllowed = true;
            }
            try {
                target = NormalizeTarget(target);
            } catch (Exception ex) {
                ShowFailure(quiet, "Некорректная папка установки", ex.Message);
                return 1;
            }
            if (IsDriveRoot(target)) {
                ShowFailure(quiet, "Некорректная папка установки", "Выберите отдельную папку, а не корень диска.");
                return 1;
            }
            // In automatic-update mode the installer was started before the running client closed.
            // Give its shutdown hook time to restore the proxy/stop sing-box, then remove any
            // lingering app or engine processes from this installation folder so files are never
            // locked. Manual installs also close a running copy of the app automatically instead
            // of asking the user to do it first.
            if (autoUpdate && waitPid > 0) WaitForUpdaterExit(waitPid, 15000);
            StopRunningTargetProcesses(target, waitPid);

            bool needsElevation;
            string error;
            if (!TryPrepareTarget(target, out needsElevation, out error)) {
                if (quietFallbackAllowed && !IsAdministrator()) {
                    // Restricted sandbox / broken LocalAppData ACL: old fallback beside the setup EXE.
                    string beside = Path.Combine(Path.GetDirectoryName(Application.ExecutablePath) ?? Environment.CurrentDirectory, AppName);
                    Console.Error.WriteLine("LocalAppData недоступна (" + error + "); установка в " + beside);
                    target = Path.GetFullPath(beside);
                    if (!TryPrepareTarget(target, out needsElevation, out error)) {
                        ShowFailure(quiet, "Недоступна папка установки " + target, error);
                        return 1;
                    }
                } else if (needsElevation && !IsAdministrator()) {
                    if (!quiet) {
                        DialogResult answer = MessageBox.Show(
                            "Для установки в эту папку нужны права администратора:\n\n" + target +
                            "\n\nЗапустить установщик от имени администратора?",
                            AppName + " — контроль учётных записей", MessageBoxButtons.YesNo, MessageBoxIcon.Warning);
                        if (answer != DialogResult.Yes) return 1;
                    }
                    int elevatedCode = RunElevated(target, desktop, startMenu, quiet, noLaunch);
                    if (elevatedCode != 0) return elevatedCode;
                    if (!quiet) {
                        using (InstallProgressForm done = new InstallProgressForm(version, target, desktop, startMenu, noLaunch, true)) {
                            done.ShowDialog();
                            return !noLaunch && done.LaunchRequested ? LaunchApp(target, false) : 0;
                        }
                    }
                    return noLaunch ? 0 : LaunchApp(target, true);
                } else {
                    ShowFailure(quiet, "Недоступна папка установки " + target, error);
                    return 1;
                }
            }

            try {
                if (!quiet) {
                    using (InstallProgressForm progress = new InstallProgressForm(version, target, desktop, startMenu, noLaunch, false)) {
                        progress.ShowDialog();
                        if (!progress.Installed) return 1;
                        return !noLaunch && progress.LaunchRequested ? LaunchApp(target, false) : 0;
                    }
                }
                ExtractPayload(target);
                WriteUninstaller(target, version);
                try { RunPostInstall(target, version, desktop, startMenu); }
                catch (Exception ex) { Console.Error.WriteLine("Post-install integration skipped: " + ex.Message); }
                return noLaunch ? 0 : LaunchApp(target, true);
            } catch (Exception ex) {
                try { Console.Error.WriteLine("Artisha Connect installer: " + ex); } catch (Exception) {}
                if (!quiet) MessageBox.Show("Не удалось установить " + AppName + ": " + ex.Message +
                    "\n\nПовторите установку. Установщик сам закрывает запущенную копию приложения.",
                    AppName + " — ошибка установки", MessageBoxButtons.OK, MessageBoxIcon.Error);
                return 1;
            }
        }

        static void ShowSuccess(string target, string version, bool noLaunch) {
            MessageBox.Show(
                AppName + " " + version + " установлен." +
                "\n\nПапка установки: " + target +
                "\nЗапуск: " + Path.Combine(target, AppName + ".exe") +
                (noLaunch ? "" : "\n\nПриложение сейчас запустится."),
                AppName, MessageBoxButtons.OK, MessageBoxIcon.Information);
        }

        static void ShowFailure(bool quiet, string title, string detail) {
            try { Console.Error.WriteLine("Artisha Connect installer: " + title + ": " + detail); } catch (Exception) {}
            if (!quiet) MessageBox.Show(title + ": " + detail, AppName + " — ошибка установки", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }

        static int LaunchApp(string target, bool quiet) {
            try {
                Process.Start(new ProcessStartInfo {
                    FileName = Path.Combine(target, AppName + ".exe"),
                    WorkingDirectory = target,
                    UseShellExecute = true
                });
                return 0;
            } catch (Exception ex) {
                if (!quiet) MessageBox.Show("Не удалось запустить приложение: " + ex.Message, AppName, MessageBoxButtons.OK, MessageBoxIcon.Warning);
                else Console.Error.WriteLine("Could not launch Artisha Connect: " + ex.Message);
                return 2;
            }
        }

        static void WaitForUpdaterExit(int pid, int timeoutMs) {
            try {
                using (Process process = Process.GetProcessById(pid)) {
                    if (!process.HasExited) process.WaitForExit(timeoutMs);
                }
            } catch (Exception) {}
        }

        static void StopRunningTargetProcesses(string target, int preferredPid) {
            string prefix = target.TrimEnd('\\', '/') + Path.DirectorySeparatorChar;
            string appExe = Path.Combine(target, AppName + ".exe");
            for (int round = 0; round < 3; round++) {
                bool found = false;
                foreach (string name in new string[] { AppName, "sing-box" }) {
                    Process[] processes;
                    try { processes = Process.GetProcessesByName(name); } catch (Exception) { continue; }
                    foreach (Process process in processes) {
                        try {
                            if (process.HasExited) continue;
                            string path = null;
                            try { path = process.MainModule.FileName; } catch (Exception) {}
                            bool sameTarget = path != null && (string.Equals(path, appExe, StringComparison.OrdinalIgnoreCase) || path.StartsWith(prefix, StringComparison.OrdinalIgnoreCase));
                            bool samePid = process.Id == preferredPid;
                            if (!sameTarget && !samePid) continue;
                            found = true;
                            try { process.Kill(); process.WaitForExit(5000); } catch (Exception) {}
                        } finally { process.Dispose(); }
                    }
                }
                if (!found) break;
                System.Threading.Thread.Sleep(400);
            }
        }

        static string ExistingInstallLocation() {
            try {
                using (RegistryKey key = Registry.CurrentUser.OpenSubKey(UninstallKey)) {
                    if (key == null) return null;
                    string value = key.GetValue("InstallLocation") as string;
                    if (string.IsNullOrWhiteSpace(value)) return null;
                    value = value.Trim().Trim('"');
                    if (value.IndexOfAny(Path.GetInvalidPathChars()) >= 0) return null;
                    return Path.GetFullPath(value);
                }
            } catch (Exception) { return null; }
        }

        static string DefaultUiTarget() {
            string programFiles = Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles);
            if (!string.IsNullOrWhiteSpace(programFiles)) return Path.Combine(programFiles, AppName);
            return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), AppName);
        }

        internal static string NormalizeTarget(string raw) {
            string value = (raw ?? "").Trim().Trim('"');
            if (value.Length == 0) throw new Exception("Папка установки не указана");
            if (!Path.IsPathRooted(value)) throw new Exception("Укажите полный путь, например C:\\Program Files\\Artisha Connect");
            string full = Path.GetFullPath(value);
            if (full.Length > 3) full = full.TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar);
            return full;
        }

        internal static bool IsDriveRoot(string path) {
            string root = Path.GetPathRoot(path);
            if (root == null) return false;
            return string.Equals(path.TrimEnd('\\', '/'), root.TrimEnd('\\', '/'), StringComparison.OrdinalIgnoreCase);
        }

        static bool TryPrepareTarget(string target, out bool needsElevation, out string error) {
            needsElevation = false;
            error = null;
            try {
                Directory.CreateDirectory(target);
                string probe = Path.Combine(target, ".artisha-write-test-" + Guid.NewGuid().ToString("N") + ".tmp");
                File.WriteAllText(probe, "probe");
                File.Delete(probe);
                return true;
            } catch (UnauthorizedAccessException ex) {
                needsElevation = true; error = ex.Message; return false;
            } catch (System.Security.SecurityException ex) {
                needsElevation = true; error = ex.Message; return false;
            } catch (Exception ex) {
                error = ex.Message;
                if (!IsAdministrator() && (target.StartsWith(Environment.GetFolderPath(Environment.SpecialFolder.Windows), StringComparison.OrdinalIgnoreCase) ||
                    target.StartsWith(Environment.GetEnvironmentVariable("ProgramFiles") ?? "\u0000", StringComparison.OrdinalIgnoreCase))) needsElevation = true;
                return false;
            }
        }

        static bool IsAdministrator() {
            try {
                using (WindowsIdentity identity = WindowsIdentity.GetCurrent()) {
                    return new WindowsPrincipal(identity).IsInRole(WindowsBuiltInRole.Administrator);
                }
            } catch (Exception) { return false; }
        }

        static int RunElevated(string target, bool desktop, bool startMenu, bool quiet, bool noLaunch) {
            try {
                string arguments = "/quiet /nolaunch /elevated /dir=\"" + target + "\"" +
                    (desktop ? "" : " /nodesktop") + (startMenu ? "" : " /nostartmenu");
                ProcessStartInfo info = new ProcessStartInfo {
                    FileName = Application.ExecutablePath,
                    Arguments = arguments,
                    Verb = "runas",
                    UseShellExecute = true
                };
                using (Process child = Process.Start(info)) {
                    if (child == null) { ShowFailure(quiet, "Не удалось запустить установщик от администратора", "Процесс не создан"); return 1; }
                    if (!child.WaitForExit(180000)) {
                        try { child.Kill(); } catch (Exception) {}
                        ShowFailure(quiet, "Установка не завершилась", "Превышено время ожидания установщика от администратора");
                        return 1;
                    }
                    if (child.ExitCode != 0) {
                        ShowFailure(quiet, "Установка от администратора не удалась", "Код завершения: " + child.ExitCode);
                        return child.ExitCode;
                    }
                    return 0;
                }
            } catch (Exception ex) {
                ShowFailure(quiet, "Не удалось запросить права администратора", ex.Message);
                return 1;
            }
        }

        internal static void ExtractPayload(string target) { ExtractPayload(target, null); }

        internal static void ExtractPayload(string target, Action<int, int, string> progress) {
            Assembly asm = Assembly.GetExecutingAssembly();
            using (Stream payload = asm.GetManifestResourceStream("payload.zip")) {
                if (payload == null) throw new Exception("В установщике отсутствует встроенный payload.zip");
                using (ZipArchive zip = new ZipArchive(payload, ZipArchiveMode.Read)) {
                    string fullTarget = Path.GetFullPath(target);
                    if (!fullTarget.EndsWith(Path.DirectorySeparatorChar.ToString())) fullTarget += Path.DirectorySeparatorChar;
                    int index = 0, total = zip.Entries.Count;
                    foreach (ZipArchiveEntry entry in zip.Entries) {
                        if (string.IsNullOrEmpty(entry.Name)) continue;
                        string relative = entry.FullName.Replace('/', Path.DirectorySeparatorChar).Replace('\\', Path.DirectorySeparatorChar);
                        string destination = Path.GetFullPath(Path.Combine(target, relative));
                        if (!destination.StartsWith(fullTarget, StringComparison.OrdinalIgnoreCase)) throw new Exception("Некорректный путь в установочном архиве");
                        string parent = Path.GetDirectoryName(destination);
                        if (!Directory.Exists(parent)) Directory.CreateDirectory(parent);
                        using (Stream input = entry.Open())
                        using (FileStream output = new FileStream(destination, FileMode.Create, FileAccess.Write, FileShare.None)) {
                            input.CopyTo(output);
                        }
                        index++;
                        if (progress != null) progress(index, total, relative);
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

        internal static void WriteUninstaller(string target, string version) {
            string ps = "$ErrorActionPreference='SilentlyContinue'\n" +
                "$dir = Split-Path -Parent $MyInvocation.MyCommand.Path\n" +
                "Remove-Item (Join-Path ([Environment]::GetFolderPath('Desktop')) 'Artisha Connect.lnk') -Force\n" +
                "Remove-Item (Join-Path ([Environment]::GetFolderPath('Programs')) 'Artisha Connect.lnk') -Force\n" +
                "Remove-Item 'HKCU:\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\ArtishaConnectDesktop' -Recurse -Force\n" +
                "Remove-ItemProperty -Path 'HKCU:\\Software\\Microsoft\\Windows\\CurrentVersion\\Run' -Name 'Artisha Connect' -Force\n" +
                "$parent = Split-Path -Parent $dir\n" +
                "Start-Process -FilePath 'cmd.exe' -WindowStyle Hidden -ArgumentList '/c','ping 127.0.0.1 -n 2 >nul & rmdir /s /q \"" + target.Replace("\"", "\"\"") + "\"'\n";
            File.WriteAllText(Path.Combine(target, "uninstall.ps1"), ps, new UTF8Encoding(true));
            string cmd = "@echo off\r\npowershell.exe -NoProfile -ExecutionPolicy Bypass -File \"%~dp0uninstall.ps1\"\r\n";
            File.WriteAllText(Path.Combine(target, "Uninstall Artisha Connect.cmd"), cmd, Encoding.ASCII);
        }

        static string Ps(string value) { return "'" + value.Replace("'", "''") + "'"; }

        internal static void RunPostInstall(string target, string version, bool desktop, bool startMenu) {
            string exe = Path.Combine(target, AppName + ".exe");
            string icon = Path.Combine(target, "app", "resources", "app.ico");
            StringBuilder ps = new StringBuilder();
            ps.Append("$ErrorActionPreference='SilentlyContinue'\n");
            if (desktop || startMenu) {
                ps.Append("$sh=New-Object -ComObject WScript.Shell\n");
                ps.Append("$dirs=@(");
                if (desktop) ps.Append("[Environment]::GetFolderPath('Desktop')");
                if (desktop && startMenu) ps.Append(",");
                if (startMenu) ps.Append("[Environment]::GetFolderPath('Programs')");
                ps.Append(")\n");
                ps.Append("foreach($dir in $dirs){\n");
                ps.Append("  $link=Join-Path $dir 'Artisha Connect.lnk'\n");
                ps.Append("  $s=$sh.CreateShortcut($link)\n");
                ps.Append("  $s.TargetPath=" + Ps(exe) + "\n");
                ps.Append("  $s.WorkingDirectory=" + Ps(target) + "\n");
                ps.Append("  $s.IconLocation=" + Ps(icon + ",0") + "\n");
                ps.Append("  $s.Description='Artisha Connect — прокси-клиент для Windows'\n");
                ps.Append("  $s.Save()\n");
                ps.Append("}\n");
            }
            ps.Append("$key='HKCU:\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\ArtishaConnectDesktop'\n");
            ps.Append("New-Item -Path $key -Force | Out-Null\n");
            ps.Append("$size=[int]((Get-ChildItem " + Ps(target) + " -Recurse -File | Measure-Object Length -Sum).Sum / 1024)\n");
            ps.Append("Set-ItemProperty -Path $key -Name DisplayName -Value " + Ps(AppName + " " + version) + "\n");
            ps.Append("Set-ItemProperty -Path $key -Name DisplayVersion -Value " + Ps(version) + "\n");
            ps.Append("Set-ItemProperty -Path $key -Name Publisher -Value 'Artisha Studio'\n");
            ps.Append("Set-ItemProperty -Path $key -Name InstallLocation -Value " + Ps(target) + "\n");
            ps.Append("Set-ItemProperty -Path $key -Name DisplayIcon -Value " + Ps(icon + ",0") + "\n");
            ps.Append("Set-ItemProperty -Path $key -Name UninstallString -Value " + Ps(Path.Combine(target, "ArtishaUninstall.exe")) + "\n");
            ps.Append("Set-ItemProperty -Path $key -Name QuietUninstallString -Value " + Ps("\"" + Path.Combine(target, "ArtishaUninstall.exe") + "\" --silent") + "\n");
            ps.Append("Set-ItemProperty -Path $key -Name NoModify -Value 1 -Type DWord\n");
            ps.Append("Set-ItemProperty -Path $key -Name NoRepair -Value 1 -Type DWord\n");
            ps.Append("Set-ItemProperty -Path $key -Name EstimatedSize -Value $size -Type DWord\n");
            string file = Path.Combine(target, "install-links.ps1");
            File.WriteAllText(file, ps.ToString(), new UTF8Encoding(true));
            ProcessStartInfo info = new ProcessStartInfo("powershell.exe", "-NoProfile -ExecutionPolicy Bypass -File \"" + file + "\"");
            info.UseShellExecute = false; info.CreateNoWindow = true; info.RedirectStandardError = true; info.RedirectStandardOutput = true;
            using (Process p = Process.Start(info)) {
                string err = p.StandardError.ReadToEnd();
                p.WaitForExit(20000);
                if (p.ExitCode != 0) Console.Error.WriteLine("Post-install integration failed: " + err);
            }
            try { File.Delete(file); } catch (Exception) {}
        }
    }
}
