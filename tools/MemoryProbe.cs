// Artisha Connect — tiny GUI-subsystem helper for real Windows process memory.
// Built with .NET Framework csc by build.ps1. Java starts it with the current app PIDs and reads
// WorkingSet64 (the value shown by Windows Task Manager) as three ASCII lines on stdout.
using System;
using System.Diagnostics;

using System.Reflection;
[assembly: AssemblyCompany("Artisha Studio")]
[assembly: AssemblyProduct("Artisha Connect")]
[assembly: AssemblyTitle("Artisha Connect Memory Probe")]
static class MemoryProbe {
    static int Main(string[] args) {
        long workingSet = 0, privateBytes = 0;
        int count = 0;
        foreach (string arg in args) {
            int pid;
            if (!int.TryParse(arg, out pid)) continue;
            try {
                using (Process p = Process.GetProcessById(pid)) {
                    if (p.HasExited) continue;
                    workingSet += p.WorkingSet64;
                    privateBytes += p.PrivateMemorySize64;
                    count++;
                }
            } catch (Exception) { }
        }
        Console.WriteLine(workingSet);
        Console.WriteLine(privateBytes);
        Console.WriteLine(count);
        return 0;
    }
}
