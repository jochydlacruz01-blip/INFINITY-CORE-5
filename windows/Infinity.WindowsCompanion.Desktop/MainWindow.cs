using System.Diagnostics;
using System.IO;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Windows.Media.Imaging;
using QRCoder;
using System.Text.RegularExpressions;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Threading;
using Infinity.WindowsCompanion.Security;
using Microsoft.Win32;

namespace Infinity.WindowsCompanion.Desktop;

public sealed class MainWindow : Window
{
    private const string ServiceName = "INFINITY Windows Companion";
    private readonly DataGrid devices = new()
    {
        AutoGenerateColumns = true,
        IsReadOnly = true,
        SelectionMode = DataGridSelectionMode.Single,
        Margin = new Thickness(0, 12, 0, 0),
        Background = new SolidColorBrush(Color.FromRgb(17, 27, 45)),
        Foreground = Brushes.White,
        RowBackground = new SolidColorBrush(Color.FromRgb(23, 32, 51)),
        AlternatingRowBackground = new SolidColorBrush(Color.FromRgb(27, 41, 64)),
        BorderThickness = new Thickness(0)
    };
    private readonly TextBlock serviceState = new() { FontSize = 16, FontWeight = FontWeights.SemiBold };
    private readonly TextBlock configState = new() { Foreground = Brushes.LightGray, Margin = new Thickness(0, 5, 0, 0) };
    private readonly TextBlock tailscaleState = new()
    {
        Foreground = Brushes.LightGray,
        TextWrapping = TextWrapping.Wrap,
        Margin = new Thickness(0, 6, 0, 0)
    };
    private readonly TextBlock feedback = new() { Foreground = Brushes.LightGray, Margin = new Thickness(0, 12, 0, 0), TextWrapping = TextWrapping.Wrap };
    private readonly DispatcherTimer timer = new() { Interval = TimeSpan.FromSeconds(8) };
    private bool refreshing;

    public MainWindow()
    {
        Title = "INFINITY Windows Companion";
        Width = 1180;
        Height = 760;
        MinWidth = 900;
        MinHeight = 620;
        WindowStartupLocation = WindowStartupLocation.CenterScreen;
        Background = new SolidColorBrush(Color.FromRgb(11, 18, 32));
        Foreground = Brushes.White;

        var root = new Grid { Margin = new Thickness(22) };
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });

        var header = new DockPanel();
        var titleStack = new StackPanel();
        titleStack.Children.Add(new TextBlock { Text = "INFINITY", Foreground = Brushes.DeepSkyBlue, FontWeight = FontWeights.Bold, FontSize = 13 });
        titleStack.Children.Add(new TextBlock { Text = "WINDOWS COMPANION", FontSize = 27, FontWeight = FontWeights.SemiBold });
        header.Children.Add(titleStack);
        Grid.SetRow(header, 0);
        root.Children.Add(header);

        var toolbar = new WrapPanel { Margin = new Thickness(0, 14, 0, 8) };
        AddButton(toolbar, "Actualizar", RefreshAsync);
        AddButton(toolbar, "Iniciar servicio", () => ControlServiceAsync("start"), Color.FromRgb(0, 115, 105));
        AddButton(toolbar, "Detener servicio", () => ControlServiceAsync("stop"), Color.FromRgb(150, 65, 65));
        AddButton(toolbar, "Inicializar CA", InitializeEnrollmentCaAsync);
        AddButton(toolbar, "Generar QR firmado", GeneratePairingQrAsync);
        AddButton(toolbar, "Revisar solicitud Android", ImportPairingRequestAsync);
        Grid.SetRow(toolbar, 1);
        root.Children.Add(toolbar);

        var networkPanel = new StackPanel
        {
            Margin = new Thickness(0, 8, 0, 12),
            Background = new SolidColorBrush(Color.FromRgb(17, 27, 45))
        };
        networkPanel.Children.Add(new TextBlock
        {
            Text = "RED PRIVADA · TAILSCALE",
            Foreground = Brushes.DeepSkyBlue,
            FontWeight = FontWeights.SemiBold,
            Margin = new Thickness(10, 8, 10, 0)
        });
        tailscaleState.Text = "Comprobando el estado local de Tailscale…";
        networkPanel.Children.Add(tailscaleState);
        Grid.SetRow(networkPanel, 2);
        root.Children.Add(networkPanel);

        Grid.SetRow(devices, 3);
        root.Children.Add(devices);
        feedback.Text = "INFINITY CONNECT listo para revisar el estado local.";
        Grid.SetRow(feedback, 4);
        root.Children.Add(feedback);
        Content = root;

        Loaded += async (_, _) => await RefreshAsync();
        timer.Tick += async (_, _) => await RefreshAsync();
        timer.Start();
    }

    private static void AddButton(Panel panel, string label, Func<Task> action, Color? background = null)
    {
        var button = new Button
        {
            Content = label,
            Margin = new Thickness(4),
            Padding = new Thickness(12, 8, 12, 8),
            Foreground = Brushes.White,
            Background = new SolidColorBrush(background ?? Color.FromRgb(38, 54, 80)),
            BorderBrush = new SolidColorBrush(Color.FromRgb(64, 85, 117)),
            Cursor = System.Windows.Input.Cursors.Hand
        };
        button.Click += async (_, _) => await action();
        panel.Children.Add(button);
    }

    private async Task RefreshAsync()
    {
        if (refreshing) return;
        refreshing = true;
        try
        {
            var deviceTask = Task.Run(() => new AuthorizedDeviceStore().ListAuthorizedDevices());
            var serviceTask = QueryServiceAsync();
            var currentDevices = await deviceTask;
            var service = await serviceTask;
            devices.ItemsSource = currentDevices;
            serviceState.Text = $"Servicio: {service.State}";
            configState.Text = ConfigurationSummary();
            try
            {
                var node = await TailscaleDiscovery.DiscoverLocalNodeAsync();
                var dnsLine = node.DnsName is null ? "MagicDNS: no disponible" : $"MagicDNS: {node.DnsName}";
                tailscaleState.Text = $"Conectado · {node.HostName}\n{dnsLine}\nDirecciones privadas: {string.Join(", ", node.Addresses)}";
                tailscaleState.Foreground = Brushes.LightGreen;
            }
            catch (Exception networkError) when (
                networkError is FileNotFoundException ||
                networkError is InvalidOperationException ||
                networkError is TimeoutException ||
                networkError is System.ComponentModel.Win32Exception)
            {
                tailscaleState.Text = $"No disponible: {networkError.Message}";
                tailscaleState.Foreground = Brushes.Orange;
            }
            feedback.Text = $"Dispositivos: {currentDevices.Count} · Última actualización: {DateTimeOffset.Now:T}";
        }
        catch (Exception error)
        {
            feedback.Text = $"No se pudo actualizar el panel: {error.Message}";
        }
        finally
        {
            refreshing = false;
        }
    }

    private static string ConfigurationSummary()
    {
        var address = Environment.GetEnvironmentVariable("INFINITY_BIND_ADDRESS");
        var port = Environment.GetEnvironmentVariable("INFINITY_PORT") ?? "7443";
        var deviceId = Environment.GetEnvironmentVariable("INFINITY_DEVICE_ID");
        var certificate = Environment.GetEnvironmentVariable("INFINITY_SERVER_CERTIFICATE_PFX");
        var secretFile = Environment.GetEnvironmentVariable("INFINITY_SERVER_CERTIFICATE_PASSWORD_FILE");
        var configured = !string.IsNullOrWhiteSpace(address) &&
                         !string.IsNullOrWhiteSpace(deviceId) &&
                         !string.IsNullOrWhiteSpace(certificate) &&
                         !string.IsNullOrWhiteSpace(secretFile);
        var capabilities = string.Join(", ",
            RemoteCapabilityPolicy.LoadFromEnvironment().GetAllowedCapabilities()
                .OrderBy(value => value, StringComparer.Ordinal));
        return configured
            ? $"Configuración presente · {address}:{port} · ID {deviceId} · secreto protegido por DPAPI · permisos activos: {capabilities}"
            : $"Configuración incompleta · ejecutar Install-INFINITYCompanion.ps1 como administrador · permisos actuales: {capabilities}";
    }

    private static async Task<(string State, string Output)> QueryServiceAsync()
    {
        var result = await RunScAsync("query", ServiceName);
        if (result.ExitCode != 0) return ("No instalado / inaccesible", result.Output);
        var state = Regex.Match(result.Output, @"STATE\s*:\s*\d+\s+(\w+)", RegexOptions.IgnoreCase);
        return (state.Success ? state.Groups[1].Value : "Desconocido", result.Output);
    }

    private static async Task<(int ExitCode, string Output)> RunScAsync(params string[] arguments)
    {
        using var process = new Process
        {
            StartInfo = new ProcessStartInfo
            {
                FileName = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.System), "sc.exe"),
                UseShellExecute = false,
                CreateNoWindow = true,
                WindowStyle = ProcessWindowStyle.Hidden,
                RedirectStandardOutput = true,
                RedirectStandardError = true
            }
        };
        foreach (var argument in arguments) process.StartInfo.ArgumentList.Add(argument);
        process.Start();
        var outputTask = process.StandardOutput.ReadToEndAsync();
        var errorTask = process.StandardError.ReadToEndAsync();
        await process.WaitForExitAsync();
        return (process.ExitCode, (await outputTask) + (await errorTask));
    }

    private Task InitializeEnrollmentCaAsync() => RunAdminActionAsync(
        "Autoridad local lista. La clave de firma permanece en el almacén de certificados de Windows.",
        () => Task.Run(() => LocalEnrollmentCertificateAuthority.Initialize()));

    private async Task GeneratePairingQrAsync()
    {
        byte[]? caDer = null;
        byte[]? challengeJson = null;
        byte[]? descriptorBytes = null;
        byte[]? png = null;
        try
        {
            var settings = CompanionSettings.LoadFromEnvironment();
            if (!Guid.TryParseExact(settings.DeviceId, "D", out var companionId) || companionId == Guid.Empty)
                throw new InvalidOperationException("INFINITY_DEVICE_ID debe ser un GUID válido configurado por el instalador.");

            var node = await TailscaleDiscovery.DiscoverLocalNodeAsync();
            var dnsName = PairingConnectionDescriptorV2.NormalizeDnsHost(node.DnsName)
                ?? throw new InvalidOperationException(
                    "Tailscale está conectado, pero no informó un MagicDNS válido terminado en .ts.net. Revisa MagicDNS y vuelve a intentar.");

            using var serverCertificate = new X509Certificate2(
                settings.ServerCertificatePath,
                settings.ServerCertificatePassword,
                X509KeyStorageFlags.EphemeralKeySet);
            if (!CertificatePinning.IsUsableServerCertificate(serverCertificate))
                throw new CryptographicException("El certificado TLS configurado no es válido para autenticar el servidor.");

            var pairing = LocalEnrollmentCertificateAuthority.CreatePairingChallenge(companionId);
            caDer = pairing.CaCertificateDer;
            challengeJson = PairingChallengeV1.Serialize(pairing.Challenge);
            descriptorBytes = LocalEnrollmentCertificateAuthority.CreatePairingConnectionDescriptor(
                pairing.Challenge, dnsName, settings.Port, serverCertificate);

            var qrPayload = Encoding.UTF8.GetString(challengeJson) + "\n" +
                            EncodeBase64Url(caDer) + "\n" +
                            EncodeBase64Url(descriptorBytes);
            using var generator = new QRCodeGenerator();
            using var qrData = generator.CreateQrCode(qrPayload, QRCodeGenerator.ECCLevel.Q);
            png = new PngByteQRCode(qrData).GetGraphic(8);
            var bitmap = new BitmapImage();
            using (var stream = new MemoryStream(png))
            {
                bitmap.BeginInit();
                bitmap.CacheOption = BitmapCacheOption.OnLoad;
                bitmap.StreamSource = stream;
                bitmap.EndInit();
                bitmap.Freeze();
            }

            var image = new System.Windows.Controls.Image
            {
                Source = bitmap,
                Width = 340,
                Height = 340,
                Stretch = System.Windows.Media.Stretch.Uniform,
                Margin = new Thickness(12)
            };
            var details = new StackPanel { Margin = new Thickness(16) };
            details.Children.Add(image);
            details.Children.Add(new TextBlock
            {
                Text = $"PC: {companionId:D}\nConexión privada: {dnsName}:{settings.Port}\n" +
                       $"Huella SHA-256 del certificado TLS:\n{CertificatePinning.ComputeSha256Pin(serverCertificate)}\n" +
                       $"Huella SHA-256 de la CA:\n{pairing.Challenge.CaSha256}\n\n" +
                       $"Vence: {DateTimeOffset.FromUnixTimeMilliseconds(pairing.Challenge.ExpiresAtUnixMs):O}\n\n" +
                       "El QR contiene un localizador MagicDNS firmado. No contiene contraseñas, tokens ni claves privadas. " +
                       "La identidad del PC se confirma mediante el pin TLS y el certificado de cliente.",
                TextWrapping = TextWrapping.Wrap,
                Foreground = Brushes.White,
                Margin = new Thickness(8)
            });
            var qrWindow = new Window
            {
                Title = "INFINITY CONNECT — QR seguro V2",
                Owner = this,
                Width = 470,
                Height = 680,
                WindowStartupLocation = WindowStartupLocation.CenterOwner,
                Background = new SolidColorBrush(Color.FromRgb(11, 18, 32)),
                Foreground = Brushes.White,
                Content = details
            };
            qrWindow.ShowDialog();
            feedback.Text = "QR seguro V2 generado. Incluye MagicDNS, puerto y pin TLS firmados; caduca junto con el desafío en cinco minutos.";
        }
        catch (Exception error)
        {
            feedback.Text = $"No se pudo generar el QR V2: {error.Message}";
            MessageBox.Show(this, error.Message, "INFINITY CONNECT", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
        finally
        {
            if (caDer is not null) CryptographicOperations.ZeroMemory(caDer);
            if (challengeJson is not null) CryptographicOperations.ZeroMemory(challengeJson);
            if (descriptorBytes is not null) CryptographicOperations.ZeroMemory(descriptorBytes);
            if (png is not null) CryptographicOperations.ZeroMemory(png);
        }
    }

    private Task ImportPairingRequestAsync()
    {
        var dialog = new OpenFileDialog
        {
            Title = "Importar solicitud firmada desde Android",
            Filter = "INFINITY pairing request (*.infpair)|*.infpair|JSON (*.json)|*.json",
            CheckFileExists = true
        };
        if (dialog.ShowDialog(this) != true) return Task.CompletedTask;

        try
        {
            var info = new FileInfo(dialog.FileName);
            if (!info.Exists || info.Length is <= 0 or > PairingRequestV1.MaximumRequestBytes)
                throw new InvalidOperationException("El archivo de solicitud está vacío o supera 32 KiB.");
            var caDer = LocalEnrollmentCertificateAuthority.ExportAuthorityCertificate();
            PairingRequestV1.VerifiedRequest verified;
            try
            {
                verified = PairingRequestV1.VerifyAndConsume(
                    File.ReadAllBytes(dialog.FileName),
                    caDer,
                    Guid.Parse(Environment.GetEnvironmentVariable("INFINITY_DEVICE_ID") ?? string.Empty),
                    new PairingReplayStore(),
                    DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
            }
            finally
            {
                CryptographicOperations.ZeroMemory(caDer);
            }

            var details =
                $"Dispositivo Android: {verified.AndroidDeviceId:D}\n" +
                $"Solicitud: {verified.RequestId:D}\n" +
                $"CSR SHA-256: {verified.CsrSha256}\n" +
                $"Clave pública SHA-256: {verified.PublicKeySha256}\n" +
                $"Vence: {DateTimeOffset.FromUnixTimeMilliseconds(verified.ChallengeExpiresAtUnixMs):O}\n\n" +
                "¿Apruebas emitir una identidad para este dispositivo? Si rechazas, el desafío queda consumido y habrá que generar un QR nuevo.";
            if (MessageBox.Show(this, details, "Aprobar dispositivo INFINITY CONNECT",
                    MessageBoxButton.YesNo, MessageBoxImage.Question) != MessageBoxResult.Yes)
            {
                feedback.Text = "Solicitud rechazada. El desafío fue consumido; genera un QR nuevo para reintentar.";
                return Task.CompletedTask;
            }

            var issued = LocalEnrollmentCertificateAuthority.IssueClientCertificate(
                verified.CsrDer,
                verified.AndroidDeviceId.ToString("D"));
            var save = new SaveFileDialog
            {
                Title = "Guardar cadena de certificado para Android",
                FileName = $"infinity-{verified.AndroidDeviceId:D}.infchain",
                Filter = "INFINITY certificate chain (*.infchain)|*.infchain",
                AddExtension = true,
                OverwritePrompt = true
            };
            if (save.ShowDialog(this) != true)
            {
                feedback.Text = "Exportación cancelada. El desafío ya fue consumido; genera un QR nuevo para reintentar.";
                return Task.CompletedTask;
            }

            var approved = false;
            try
            {
                var secondConfirmation = MessageBox.Show(
                    this,
                    $"Se emitirá un certificado cliente válido por 90 días para {verified.AndroidDeviceId:D}.\n\n" +
                    $"Huella SHA-256: {issued.ClientCertificateSha256}\n\n" +
                    "Confirma la aprobación local del dispositivo.",
                    "Confirmar autorización INFINITY CONNECT",
                    MessageBoxButton.YesNo,
                    MessageBoxImage.Warning);
                if (secondConfirmation != MessageBoxResult.Yes)
                {
                    feedback.Text = "Aprobación cancelada. El desafío fue consumido; genera un QR nuevo para reintentar.";
                    return Task.CompletedTask;
                }

                new AuthorizedDeviceStore().ApproveFromLocalConsole(
                    verified.AndroidDeviceId,
                    issued.ClientCertificateSha256,
                    verified.PublicKeySha256);
                approved = true;
                try
                {
                    File.WriteAllBytes(save.FileName, issued.CertificateChainDer);
                }
                catch (Exception exportError)
                {
                    try
                    {
                        new AuthorizedDeviceStore().Revoke(
                            verified.AndroidDeviceId,
                            issued.ClientCertificateSha256,
                            "Certificate export failed");
                    }
                    catch (Exception revokeError)
                    {
                        throw new AggregateException(
                            "Falló la exportación de la cadena y también la revocación de seguridad.",
                            exportError, revokeError);
                    }
                    throw new InvalidOperationException(
                        "No se pudo exportar la cadena; se revocó el certificado emitido.",
                        exportError);
                }
                feedback.Text = $"Dispositivo {verified.AndroidDeviceId:D} aprobado localmente. Importa la cadena guardada en Android.";
            }
            finally
            {
                CryptographicOperations.ZeroMemory(issued.ClientCertificateDer);
                CryptographicOperations.ZeroMemory(issued.CertificateChainDer);
                CryptographicOperations.ZeroMemory(verified.CsrDer);
            }
        }
        catch (Exception error)
        {
            feedback.Text = $"No se pudo aprobar la solicitud: {error.Message}";
            MessageBox.Show(this, error.Message, "INFINITY CONNECT", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
        return Task.CompletedTask;
    }

    private Task RunAdminActionAsync(string success, Func<Task> action)
    {
        try
        {
            return action().ContinueWith(task => Dispatcher.Invoke(() =>
            {
                if (task.IsFaulted)
                {
                    var error = task.Exception?.GetBaseException() ?? new InvalidOperationException("Unknown error.");
                    feedback.Text = $"Operación no completada: {error.Message}";
                    MessageBox.Show(this, error.Message, "INFINITY Windows Companion", MessageBoxButton.OK, MessageBoxImage.Warning);
                }
                else
                {
                    feedback.Text = success;
                }
            }));
        }
        catch (Exception error)
        {
            feedback.Text = $"Operación no completada: {error.Message}";
            MessageBox.Show(this, error.Message, "INFINITY Windows Companion", MessageBoxButton.OK, MessageBoxImage.Warning);
            return Task.CompletedTask;
        }
    }
    
    private static string EncodeBase64Url(byte[] bytes) =>
        Convert.ToBase64String(bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_');
}
