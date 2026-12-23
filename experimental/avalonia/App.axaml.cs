using Avalonia;
using Avalonia.Controls.ApplicationLifetimes;
using Avalonia.Markup.Xaml;

namespace ArtishaConnectLab;

public partial class App : Application
{
    public override void Initialize() => AvaloniaXamlLoader.Load(this);
    public override void OnFrameworkInitializationCompleted()
    {
        if (ApplicationLifetime is IClassicDesktopStyleApplicationLifetime desktop)
        {
            var args = Environment.GetCommandLineArgs();
            var store = LabStore.OpenDefault(args.Contains("--demo"));
            ThemeManager.Apply(store.Data.Settings.ThemeMode, store.Data.Settings.ExperimentalDesign);
            var window = new MainWindow(store);
            desktop.MainWindow = window;
            desktop.Exit += (_, _) => window.Shutdown();
            var ri = Array.IndexOf(args, "--render");
            if (ri >= 0 && ri + 1 < args.Length) window.BeginRender(args[ri + 1]);
        }
        base.OnFrameworkInitializationCompleted();
    }
}
