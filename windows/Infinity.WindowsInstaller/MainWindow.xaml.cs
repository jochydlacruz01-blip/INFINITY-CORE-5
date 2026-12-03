using System.Collections.ObjectModel;
using System.Diagnostics;
using System.IO;
using System.Text.Json;
using System.Windows;
using System.Windows.Media;
using Infinity.WindowsInstaller.Core;

namespace Infinity.WindowsInstaller;

public sealed class PreflightCheck
{
    public string Icon { get; init; } = "•";
    public string Title { get; init; } = "";
    public string Detail { get; init; } = "";
    public string Status { get; init; } = "";
    public Brush StatusBrush { get; init; } = Brushes.LightGray;
}

public partial class MainWindow : Window
{
    private readonly ObservableCollection<PreflightCheck> checks = new();

    public MainWindow()
    {
        InitializeComponent();
        ChecksList.ItemsSource = checks;
        Loaded += async (_, _) => await RunPreflightAsync();
    }

    private async Task RunPreflightAsync()
    {
        RescanButton.IsEnabled = false;
        NextButton.IsEnabled = false;
        OverallStatus.Text = "Comprobando requisitos…";
        checks.Clear();

        var osSupported = OperatingSystem.IsWindowsVersionAtLeast(10, 0, 19041);
        var root = Path.GetPathRoot(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles));
        var drive = string.IsNullOrWhiteSpace(root) ? null : new DriveInfo(root);
        var evaluation = PreflightRequirementEvaluator.Evaluate(
            osSupported,
            Environment.Is64BitOperatingSystem,
            drive?.AvailableFreeSpace ?? 0);
        foreach (var requirement in evaluation.Requirements)
        {
            checks.Add(new PreflightCheck
            {
                Icon = requirement.IsSatisfied ? "✓" : "!",
                Title = requirement.Title,
                Detail = requirement.Detail,
                Status = requirement.IsSatisfied ? "CORRECTO" : "REQUERIDO",
                StatusBrush = requirement.IsSatisfied ? Brushes.LightGreen : Brushes.Orange
            });
        }

        var tailscaleReady = false;
        var tailscale = FindTailscale();
        if (tailscale is null)
        {
            TailscaleDetail.Text = "Tailscale no está instalado. Puedes abrir su página oficial, instalarlo con su asistente gráfico e iniciar sesión en la misma red privada que usarás en tu tablet.";
            TailscaleDownloadButton.Visibility = Visibility.Visible;
            checks.Add(new PreflightCheck { Icon = "○", Title = "Tailscale", Detail = "Pendiente: instala Tailscale e inicia sesión en la misma red privada de tu tablet.", Status = "PENDIENTE", StatusBrush = Brushes.Goldenrod });
        }
        else
        {
            var state = await ReadTailscaleStateAsync(tailscale);
            tailscaleReady = state.IsReady;
            TailscaleDetail.Text = state.Detail;
            TailscaleDownloadButton.Visibility = Visibility.Collapsed;
            checks.Add(new PreflightCheck
            {
                Icon = tailscaleReady ? "✓" : "○",
                Title = "Tailscale",
                Detail = state.Detail,
                Status = tailscaleReady ? "CONECTADO" : "PENDIENTE",
                StatusBrush = tailscaleReady ? Brushes.LightGreen : Brushes.Goldenrod
            });
        }

        var ready = evaluation.CanContinue && tailscaleReady;
        NextButton.IsEnabled = ready;
        OverallStatus.Text = !evaluation.CanContinue
            ? "Este equipo no cumple uno o más requisitos básicos. Corrige los elementos marcados antes de continuar."
            : !tailscaleReady
                ? "Conecta Tailscale e inicia sesión en la misma red privada que utilizarás en tu tablet. Después pulsa «Volver a comprobar»."
                : "Requisitos básicos y conectividad privada confirmados. La instalación de servicios y el emparejamiento se habilitarán en una etapa posterior validada.";
        OverallStatus.Foreground = ready ? Brushes.LightGreen : Brushes.Orange;
        RescanButton.IsEnabled = true;
    }

    private static string? FindTailscale()
    {
        var candidates = new[]
        {
            Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "Tailscale", "tailscale.exe"),
            Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86), "Tailscale", "tailscale.exe")
        };
        return candidates.FirstOrDefault(File.Exists) ??
               (Environment.GetEnvironmentVariable("PATH") ?? "")
                   .Split(Path.PathSeparator, StringSplitOptions.RemoveEmptyEntries)
                   .Select(path => Path.Combine(path.Trim(), "tailscale.exe"))
                   .FirstOrDefault(File.Exists);
    }

    private static async Task<TailscalePreflightStatus> ReadTailscaleStateAsync(string executable)
    {
        using var process = new Process
        {
            StartInfo = new ProcessStartInfo
            {
                FileName = executable,
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true
            }
        };
        process.StartInfo.ArgumentList.Add("status");
        process.StartInfo.ArgumentList.Add("--json");
        try
        {
            if (!process.Start())
                return new TailscalePreflightStatus(false, "Tailscale está instalado, pero no se pudo iniciar el cliente local.");
            using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(8));
            var outputTask = process.StandardOutput.ReadToEndAsync(timeout.Token);
            await process.WaitForExitAsync(timeout.Token);
            var json = await outputTask;
            if (process.ExitCode != 0)
                return new TailscalePreflightStatus(false, "Tailscale está instalado. Inicia sesión y conecta este PC a tu red privada.");
            return TailscalePreflightEvaluator.EvaluateJson(json);
        }
        catch (Exception error) when (error is OperationCanceledException or IOException or JsonException or InvalidOperationException or System.ComponentModel.Win32Exception)
        {
            try { if (!process.HasExited) process.Kill(entireProcessTree: true); } catch (InvalidOperationException) { }
            return new TailscalePreflightStatus(false, "No se pudo confirmar la conexión de Tailscale. Comprueba su aplicación y vuelve a intentarlo.");
        }
    }

    private async void Rescan_Click(object sender, RoutedEventArgs e) => await RunPreflightAsync();

    private void TailscaleDownload_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            Process.Start(new ProcessStartInfo("https://tailscale.com/download/windows")
            {
                UseShellExecute = true
            });
        }
        catch (Exception error) when (error is InvalidOperationException or System.ComponentModel.Win32Exception)
        {
            MessageBox.Show(this,
                "No se pudo abrir el navegador. Visita https://tailscale.com/download/windows desde tu navegador e instala Tailscale con su asistente oficial.",
                "INFINITY CONNECT · Tailscale", MessageBoxButton.OK, MessageBoxImage.Information);
        }
    }

    private void Next_Click(object sender, RoutedEventArgs e)
    {
        MessageBox.Show(this,
            "La comprobación inicial está lista. La instalación de servicios, certificados y reglas de firewall se incorporará después de completar y validar el paquete MSI y sus acciones privilegiadas. No se ha cambiado la configuración de Windows.",
            "INFINITY CONNECT · Siguiente etapa", MessageBoxButton.OK, MessageBoxImage.Information);
    }

    private void Cancel_Click(object sender, RoutedEventArgs e) => Close();
}
