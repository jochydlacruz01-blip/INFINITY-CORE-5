using System.Collections.ObjectModel;
using System.Diagnostics;
using System.IO;
using System.Text.Json;
using System.Windows;
using System.Windows.Media;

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
        AddCheck("Sistema operativo", $"{Environment.OSVersion.VersionString} · Windows 10 2004 o posterior / Windows 11", osSupported);
        AddCheck("Arquitectura", Environment.Is64BitOperatingSystem ? "Windows x64" : "Se requiere Windows de 64 bits", Environment.Is64BitOperatingSystem);

        var root = Path.GetPathRoot(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles));
        var drive = string.IsNullOrWhiteSpace(root) ? null : new DriveInfo(root);
        var freeGb = drive?.AvailableFreeSpace / 1024d / 1024d / 1024d ?? 0;
        AddCheck("Espacio disponible", $"{freeGb:F1} GB libres · se recomiendan al menos 1 GB", freeGb >= 1);

        var tailscale = FindTailscale();
        if (tailscale is null)
        {
            TailscaleDetail.Text = "No se encontró Tailscale. El asistente podrá ofrecer su instalación oficial en una etapa posterior.";
            checks.Add(new PreflightCheck { Icon = "○", Title = "Tailscale", Detail = "No instalado; no bloquea esta comprobación inicial.", Status = "PENDIENTE", StatusBrush = Brushes.Goldenrod });
        }
        else
        {
            var state = await ReadTailscaleStateAsync(tailscale);
            TailscaleDetail.Text = state ?? "Tailscale detectado; no fue posible confirmar todavía el estado de la red privada.";
            checks.Add(new PreflightCheck { Icon = "✓", Title = "Tailscale", Detail = tailscale, Status = "DETECTADO", StatusBrush = Brushes.LightGreen });
        }

        var ready = osSupported && Environment.Is64BitOperatingSystem && freeGb >= 1;
        NextButton.IsEnabled = ready;
        OverallStatus.Text = ready
            ? "Comprobaciones básicas superadas. La instalación y la configuración de red se habilitarán en la siguiente etapa validada."
            : "Este equipo no cumple uno o más requisitos básicos. Corrige los elementos marcados antes de continuar.";
        OverallStatus.Foreground = ready ? Brushes.LightGreen : Brushes.Orange;
        RescanButton.IsEnabled = true;
    }

    private void AddCheck(string title, string detail, bool passed) =>
        checks.Add(new PreflightCheck
        {
            Icon = passed ? "✓" : "!",
            Title = title,
            Detail = detail,
            Status = passed ? "CORRECTO" : "REQUERIDO",
            StatusBrush = passed ? Brushes.LightGreen : Brushes.Orange
        });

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

    private static async Task<string?> ReadTailscaleStateAsync(string executable)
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
            if (!process.Start()) return null;
            using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(8));
            var outputTask = process.StandardOutput.ReadToEndAsync(timeout.Token);
            await process.WaitForExitAsync(timeout.Token);
            var json = await outputTask;
            if (process.ExitCode != 0) return "Instalado; inicia sesión o conecta el dispositivo desde la aplicación oficial de Tailscale.";
            using var document = JsonDocument.Parse(json);
            var state = document.RootElement.TryGetProperty("BackendState", out var value) ? value.GetString() : null;
            return state == "Running" ? "Conectado a la red privada." : $"Estado de Tailscale: {state ?? "desconocido"}.";
        }
        catch (Exception error) when (error is OperationCanceledException or IOException or JsonException or InvalidOperationException)
        {
            try { if (!process.HasExited) process.Kill(entireProcessTree: true); } catch (InvalidOperationException) { }
            return "Tailscale detectado; estado no confirmado (tiempo de espera o respuesta no válida).";
        }
    }

    private async void Rescan_Click(object sender, RoutedEventArgs e) => await RunPreflightAsync();

    private void Next_Click(object sender, RoutedEventArgs e)
    {
        MessageBox.Show(this,
            "La comprobación inicial está lista. La instalación de servicios, certificados y reglas de firewall se incorporará después de completar y validar el paquete MSI y sus acciones privilegiadas. No se ha cambiado la configuración de Windows.",
            "INFINITY CONNECT · Siguiente etapa", MessageBoxButton.OK, MessageBoxImage.Information);
    }

    private void Cancel_Click(object sender, RoutedEventArgs e) => Close();
}
