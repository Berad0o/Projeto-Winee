// Winee.exe: starts main.py beside it. Built by core/autostart.py, so that Windows'
// list of startup apps shows "Winee" and its icon instead of "Python".
using System;
using System.Diagnostics;
using System.IO;
using System.Reflection;

[assembly: AssemblyTitle("Winee")]
[assembly: AssemblyProduct("Winee")]
[assembly: AssemblyDescription("Inicia a Winee")]
[assembly: AssemblyVersion("1.0.0.0")]

static class Launcher
{
    static int Main(string[] args)
    {
        string here = AppDomain.CurrentDomain.BaseDirectory;
        string python = args.Length > 0 && File.Exists(args[0]) ? args[0] : "pythonw.exe";
        try
        {
            Process.Start(new ProcessStartInfo(python, "\"" + Path.Combine(here, "main.py") + "\"")
            {
                WorkingDirectory = here,
                UseShellExecute = false
            });
            return 0;
        }
        catch (Exception e)
        {
            File.WriteAllText(Path.Combine(Path.GetTempPath(), "winee_inicio.log"), DateTime.Now + " " + python + ": " + e.Message);
            return 1;
        }
    }
}
