param([Parameter(Mandatory=$true)][string]$Exe)
$ErrorActionPreference = 'Stop'

Add-Type @'
using System;
using System.ComponentModel;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;

public static class ArtishaAdminManifest {
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    static extern IntPtr LoadLibraryEx(string lpFileName, IntPtr hFile, uint dwFlags);
    [DllImport("kernel32.dll", SetLastError = true)]
    static extern bool FreeLibrary(IntPtr hModule);
    [DllImport("kernel32.dll", SetLastError = true)]
    static extern IntPtr FindResource(IntPtr hModule, IntPtr lpName, IntPtr lpType);
    [DllImport("kernel32.dll", SetLastError = true)]
    static extern uint SizeofResource(IntPtr hModule, IntPtr hResInfo);
    [DllImport("kernel32.dll", SetLastError = true)]
    static extern IntPtr LoadResource(IntPtr hModule, IntPtr hResInfo);
    [DllImport("kernel32.dll", SetLastError = true)]
    static extern IntPtr LockResource(IntPtr hResData);
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    static extern IntPtr BeginUpdateResource(string lpFileName, bool bDeleteExistingResources);
    [DllImport("kernel32.dll", SetLastError = true)]
    static extern bool UpdateResource(IntPtr hUpdate, IntPtr lpType, IntPtr lpName, ushort wLanguage, [In] byte[] lpData, uint cbData);
    [DllImport("kernel32.dll", SetLastError = true)]
    static extern bool EndUpdateResource(IntPtr hUpdate, bool fDiscard);

    static string Win32(string what) { return what + " (Win32 " + Marshal.GetLastWin32Error() + ")"; }

    public static string ReadManifest(string path) {
        IntPtr module = LoadLibraryEx(path, IntPtr.Zero, 0x2);
        if (module == IntPtr.Zero) throw new IOException(Win32("LoadLibraryEx"));
        try {
            IntPtr info = FindResource(module, new IntPtr(1), new IntPtr(24));
            if (info == IntPtr.Zero) throw new IOException(Win32("RT_MANIFEST not found"));
            uint size = SizeofResource(module, info);
            IntPtr loaded = LoadResource(module, info);
            IntPtr data = LockResource(loaded);
            if (data == IntPtr.Zero || size == 0) throw new IOException("empty RT_MANIFEST");
            byte[] bytes = new byte[size];
            Marshal.Copy(data, bytes, 0, (int)size);
            return Encoding.UTF8.GetString(bytes);
        } finally { FreeLibrary(module); }
    }

    public static void RequireAdministrator(string path) {
        string manifest = ReadManifest(path);
        if (manifest.IndexOf("requireAdministrator", StringComparison.Ordinal) >= 0) return;
        if (manifest.IndexOf("asInvoker", StringComparison.Ordinal) < 0) throw new IOException("manifest has neither requireAdministrator nor asInvoker");
        string patched = manifest.Replace("level=\"asInvoker\"", "level=\"requireAdministrator\"");
        byte[] bytes = Encoding.UTF8.GetBytes(patched);
        File.SetAttributes(path, FileAttributes.Normal);
        IntPtr update = BeginUpdateResource(path, false);
        if (update == IntPtr.Zero) throw new IOException(Win32("BeginUpdateResource"));
        bool ok = UpdateResource(update, new IntPtr(24), new IntPtr(1), 1033, bytes, (uint)bytes.Length);
        if (!ok) { int err = Marshal.GetLastWin32Error(); EndUpdateResource(update, true); throw new IOException("UpdateResource (Win32 " + err + ")"); }
        if (!EndUpdateResource(update, false)) throw new IOException(Win32("EndUpdateResource"));
        string verify = ReadManifest(path);
        if (verify.IndexOf("requireAdministrator", StringComparison.Ordinal) < 0) throw new IOException("manifest verification failed");
    }
}
'@

if (-not (Test-Path -LiteralPath $Exe)) { throw "launcher not found: $Exe" }
[ArtishaAdminManifest]::RequireAdministrator((Resolve-Path -LiteralPath $Exe).Path)
if ([ArtishaAdminManifest]::ReadManifest((Resolve-Path -LiteralPath $Exe).Path) -notmatch 'level="requireAdministrator"') { throw 'requireAdministrator manifest missing' }
Write-Host "ADMIN_MANIFEST_OK: $Exe"
