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
    private static DataGrid CreateReadOnlyGrid() => new()
    {
        AutoGenerateColumns = true,
        IsReadOnly = true,
        SelectionMode = DataGridSelectionMode.Single,
        Margin = new Thickness(0, 8, 0, 0),
        Background = new SolidColorBrush(Color.FromRgb(17, 27, 45)),
        Foreground = Brushes.White,
        RowBackground = new SolidColorBrush(Color.FromRgb(23, 32, 51)),
        AlternatingRowBackground = new SolidColorBrush(Color.FromRgb(27, 41, 64)),
        BorderThickness = new Thickness(0)
    };
    private readonly DataGrid devices = CreateReadOnlyGrid();
    private readonly DataGrid pendingRequests = CreateReadOnlyGrid();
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
        titleStack.Children.Add(new TextBlock { Text = "Panel local de seguridad y administración del equipo", Foreground = Brushes.LightGray });
        header.Children.Add(titleStack);
        var statusStack = new StackPanel { HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Center };
        statusStack.Children.Add(serviceState);
        statusStack.Children.Add(configState);
        DockPanel.SetDock(statusStack, Dock.Right);
        header.Children.Add(statusStack);
        root.Children.Add(header);

        var toolbar = new WrapPanel { Margin = new Thickness(0, 18, 0, 14), Background = new SolidColorBrush(Color.FromRgb(23, 32, 51)) };
        AddButton(toolbar, "Actualizar", RefreshAsync);
        AddButton(toolbar, "Detectar Tailscale", RefreshAsync);
        AddButton(toolbar, "Iniciar servicio", StartServiceAsync);
        AddButton(toolbar, "Detener servicio", StopServiceAsync);
        AddButton(toolbar, "Inicializar CA local", InitializeEnrollmentCaAsync);
        AddButton(toolbar, "Generar QR firmado", GeneratePairingQrAsync);
        AddButton(toolbar, "Revisar solicitud Android", ImportPairingRequestAsync);
        AddButton(toolbar, "Reanudar solicitud pendiente", ResumeSelectedPendingRequestAsync, Color.FromRgb(24, 91, 112));
        AddButton(toolbar, "Rechazar solicitud pendiente", RejectSelectedPendingRequestAsync, Color.FromRgb(115, 42, 52));
        AddButton(toolbar, "Bloquear", BlockAsync);
        AddButton(toolbar, "Habilitar", EnableAsync);
        AddButton(toolbar, "Revocar definitivamente", RevokeAsync, Color.FromRgb(115, 42, 52));
        Grid.SetRow(toolbar, 1);
        root.Children.Add(toolbar);

        var networkCard = new Border
        {
            Background = new SolidColorBrush(Color.FromRgb(23, 32, 51)),
            BorderBrush = new SolidColorBrush(Color.FromRgb(42, 62, 91)),
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(10),
            Padding = new Thickness(14),
            Margin = new Thickness(0, 0, 0, 12)
        };
        var networkPanel = new StackPanel();
        networkPanel.Children.Add(new TextBlock
        {
            Text = "RED PRIVADA · TAILSCALE",
            FontWeight = FontWeights.SemiBold,
            Foreground = Brushes.DeepSkyBlue
        });
        tailscaleState.Text = "Comprobando el estado local de Tailscale…";
        networkPanel.Children.Add(tailscaleState);
        networkPanel.Children.Add(new TextBlock
        {
            Text = "Las direcciones detectadas son referencias de transporte; no autentican la PC ni sustituyen el emparejamiento.",
            Foreground = Brushes.Gray,
            TextWrapping = TextWrapping.Wrap,
            Margin = new Thickness(0, 5, 0, 0)
        });
        networkCard.Child = networkPanel;
        Grid.SetRow(networkCard, 2);
        root.Children.Add(networkCard);

        var enrollmentPanel = new Grid();
        enrollmentPanel.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        enrollmentPanel.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        enrollmentPanel.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        var devicesPanel = new DockPanel();
        var devicesTitle = new TextBlock
        {
            Text = "DISPOSITIVOS AUTORIZADOS",
            Foreground = Brushes.DeepSkyBlue,
            FontWeight = FontWeights.SemiBold
        };
        DockPanel.SetDock(devicesTitle, Dock.Top);
        devicesPanel.Children.Add(devicesTitle);
        devicesPanel.Children.Add(devices);
        Grid.SetRow(devicesPanel, 0);
        enrollmentPanel.Children.Add(devicesPanel);
        var divider = new Border
        {
            Height = 1,
            Background = new SolidColorBrush(Color.FromRgb(42, 62, 91)),
            Margin = new Thickness(0, 10, 0, 10)
        };
        Grid.SetRow(divider, 1);
        enrollmentPanel.Children.Add(divider);
        var pendingPanel = new DockPanel();
        var pendingTitle = new TextBlock
        {
            Text = "SOLICITUDES DE EMPAREJAMIENTO PENDIENTES · ALMACENAMIENTO LOCAL PROTEGIDO",
            Foreground = Brushes.DeepSkyBlue,
            FontWeight = FontWeights.SemiBold
        };
        DockPanel.SetDock(pendingTitle, Dock.Top);
        pendingPanel.Children.Add(pendingTitle);
        pendingPanel.Children.Add(pendingRequests);
        Grid.SetRow(pendingPanel, 2);
        enrollmentPanel.Children.Add(pendingPanel);
        Grid.SetRow(enrollmentPanel, 3);
        root.Children.Add(enrollmentPanel);
        feedback.Text = "La administración local requiere privilegios de administrador. Las funciones remotas permanecen deshabilitadas hasta superar la aceptación física.";
        Grid.SetRow(feedback, 4);
        root.Children.Add(feedback);
        Content = root;

        timer.Tick += async (_, _) => await RefreshAsync();
        Loaded += async (_, _) => { timer.Start(); await RefreshAsync(); };
        Closed += (_, _) => timer.Stop();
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
            var requestTask = Task.Run(() => ListPendingEnrollmentRows());
            var serviceTask = QueryServiceAsync();
            var currentDevices = await deviceTask;
            var currentRequests = await requestTask;
            var service = await serviceTask;
            devices.ItemsSource = currentDevices;
            pendingRequests.ItemsSource = currentRequests;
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
            feedback.Text = $"Dispositivos autorizados: {currentDevices.Count} · Solicitudes pendientes: {currentRequests.Length} · Actualizado: {DateTimeOffset.Now:T}";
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

    private static PendingEnrollmentRow[] ListPendingEnrollmentRows()
    {
        var store = new PersistentEnrollmentRequestStore();
        var requests = store.List();
        try
        {
            return requests
                .Where(request => request.State == PersistentEnrollmentRequestStore.RequestState.Pending)
                .Select(request => new PendingEnrollmentRow(
                    request.RequestId, request.AndroidDeviceId, request.CsrSha256,
                    request.PublicKeySha256,
                    DateTimeOffset.FromUnixTimeMilliseconds(request.ReceivedAtUnixMs).ToLocalTime().ToString("g"),
                    store.HasIssuedCertificate(request.RequestId)))
                .ToArray();
        }
        finally
        {
            foreach (var request in requests)
                CryptographicOperations.ZeroMemory(request.CsrDer);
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
        var match = Regex.Match(result.Output, @"STATE\s*:\s*\d+\s+(\w+)", RegexOptions.IgnoreCase);
        return (match.Success ? match.Groups[1].Value : "desconocido", result.Output);
    }

    private static async Task<(int ExitCode, string Output)> RunScAsync(params string[] arguments)
    {
        using var process = new Process
        {
            StartInfo = new ProcessStartInfo
            {
                FileName = "sc.exe",
                UseShellExecute = false,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                CreateNoWindow = true
            }
        };
        foreach (var argument in arguments) process.StartInfo.ArgumentList.Add(argument);
        if (!process.Start()) throw new InvalidOperationException("No se pudo iniciar Service Control Manager.");
        var stdout = process.StandardOutput.ReadToEndAsync();
        var stderr = process.StandardError.ReadToEndAsync();
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(15));
        try { await process.WaitForExitAsync(timeout.Token); }
        catch (OperationCanceledException)
        {
            try { process.Kill(entireProcessTree: true); } catch (InvalidOperationException) { }
            throw new TimeoutException("La operación del servicio excedió 15 segundos.");
        }
        return (process.ExitCode, (await stdout) + (await stderr));
    }

    private sealed record PendingEnrollmentRow(
        Guid RequestId, Guid AndroidDeviceId, string CsrSha256, string PublicKeySha256, string ReceivedLocal,
        bool CertificateAlreadyIssued);

    private async Task ResumeSelectedPendingRequestAsync()
    {
        if (pendingRequests.SelectedItem is not PendingEnrollmentRow selected)
        {
            feedback.Text = "Selecciona una solicitud pendiente.";
            return;
        }

        var queue = new PersistentEnrollmentRequestStore();
        byte[]? certificateDer = null;
        byte[]? chainDer = null;
        string? certificateHash = null;
        string? authorityHash = null;
        string? temporaryCertificate = null;
        string? temporaryChain = null;
        byte[]? requestCsrToClear = null;
        try
        {
            var request = (await Task.Run(() => queue.List()))
                .SingleOrDefault(item => item.RequestId == selected.RequestId)
                ?? throw new InvalidOperationException("La solicitud ya no existe en la cola local.");
            requestCsrToClear = request.CsrDer;
            if (request.State != PersistentEnrollmentRequestStore.RequestState.Pending)
                throw new InvalidOperationException("La solicitud ya no está pendiente.");

            var expectedClientAuthoritySha256 = LocalEnrollmentRsaCertificateAuthority.GetAuthoritySha256();
            var persisted = await Task.Run(() => queue.GetOrCreateIssuedCertificateWithIntent(
                request.RequestId, request.CsrSha256, expectedClientAuthoritySha256,
                (csr, intent) =>
                {
                    var issued = LocalEnrollmentRsaCertificateAuthority.IssueClientCertificate(
                        csr, request.AndroidDeviceId.ToString("D"), intent);
                    return new PersistentEnrollmentRequestStore.IssuedCertificateRecord(
                        request.RequestId, request.CsrSha256, issued.ClientCertificateSha256,
                        issued.AuthoritySha256, intent.CreatedAtUnixMs,
                        issued.ClientCertificateDer, issued.CertificateChainDer);
                }));
            certificateDer = persisted.ClientCertificateDer;
            chainDer = persisted.CertificateChainDer;
            certificateHash = persisted.ClientCertificateSha256;
            authorityHash = persisted.AuthoritySha256;

            var save = new SaveFileDialog
            {
                Title = "Guardar cadena de certificado para Android",
                FileName = $"infinity-{request.AndroidDeviceId:D}.chain.der",
                Filter = "Cadena X.509 DER (*.der)|*.der",
                AddExtension = true,
                OverwritePrompt = true
            };
            if (save.ShowDialog(this) != true)
            {
                feedback.Text = "Operación cancelada. El certificado emitido permanece guardado para reanudarla.";
                return;
            }

            temporaryCertificate = Path.Combine(Path.GetTempPath(), $"infinity-{Guid.NewGuid():N}.cer");
            var destinationDirectory = Path.GetDirectoryName(save.FileName)
                ?? throw new InvalidOperationException("No se pudo resolver la carpeta de exportación.");
            temporaryChain = Path.Combine(destinationDirectory, $".infinity-{Guid.NewGuid():N}.pending");
            await File.WriteAllBytesAsync(temporaryCertificate, certificateDer);
            await File.WriteAllBytesAsync(temporaryChain, chainDer);

            var approval = MessageBox.Show(this,
                $"Solicitud pendiente recuperada para {request.AndroidDeviceId:D}.\n\n" +
                $"CSR SHA-256: {request.CsrSha256}\nCertificado SHA-256: {certificateHash}\n" +
                $"CA SHA-256: {authorityHash}\n\n¿Confirmas autorizar este certificado en este PC?",
                "Recuperación y aprobación local INFINITY CONNECT",
                MessageBoxButton.YesNo, MessageBoxImage.Warning);
            if (approval != MessageBoxResult.Yes)
            {
                feedback.Text = "Sin autorización. La solicitud y el certificado permanecen pendientes para otra revisión local.";
                return;
            }

            var authorizedPin = AuthorizedDeviceStore.ApproveFromLocalConsole(temporaryCertificate);
            try
            {
                await Task.Run(() => File.Move(temporaryChain, save.FileName, overwrite: true));
            }
            catch (Exception exportError)
            {
                try
                {
                    if (!AuthorizedDeviceStore.RevokeFromLocalConsole(authorizedPin))
                        throw new InvalidOperationException("No se pudo confirmar la revocación del certificado.");
                }
                catch (Exception revokeError)
                {
                    throw new AggregateException("Falló la exportación y también la revocación de seguridad.",
                        exportError, revokeError);
                }
                throw;
            }

            if (!await Task.Run(() => queue.SetState(request.RequestId,
                PersistentEnrollmentRequestStore.RequestState.Approved)))
            {
                if (!AuthorizedDeviceStore.RevokeFromLocalConsole(authorizedPin))
                    throw new InvalidOperationException("La solicitud no pudo cerrarse y no se pudo confirmar la revocación.");
                throw new InvalidOperationException("No se pudo cerrar la solicitud como aprobada; el certificado fue revocado.");
            }

            feedback.Text = $"Solicitud {request.RequestId:D} recuperada y dispositivo autorizado localmente.";
            await RefreshAsync();
        }
        catch (Exception error)
        {
            feedback.Text = $"No se pudo reanudar la solicitud: {error.Message}";
            MessageBox.Show(this, error.Message, "INFINITY CONNECT — Recuperación no completada",
                MessageBoxButton.OK, MessageBoxImage.Warning);
        }
        finally
        {
            if (requestCsrToClear is not null) CryptographicOperations.ZeroMemory(requestCsrToClear);
            if (temporaryCertificate is not null) try { File.Delete(temporaryCertificate); } catch (IOException) { }
            if (temporaryChain is not null) try { File.Delete(temporaryChain); } catch (IOException) { }
            if (certificateDer is not null) CryptographicOperations.ZeroMemory(certificateDer);
            if (chainDer is not null) CryptographicOperations.ZeroMemory(chainDer);
        }
    }

    private Task RejectSelectedPendingRequestAsync()
    {
        if (pendingRequests.SelectedItem is not PendingEnrollmentRow selected)
        {
            feedback.Text = "Selecciona una solicitud pendiente.";
            return Task.CompletedTask;
        }
        if (MessageBox.Show(this,
            $"¿Rechazar definitivamente la solicitud {selected.RequestId:D} del dispositivo {selected.AndroidDeviceId:D}?\n\nEl desafío original ya fue consumido y no podrá reutilizarse.",
            "Rechazar solicitud INFINITY CONNECT", MessageBoxButton.YesNo, MessageBoxImage.Warning) != MessageBoxResult.Yes)
            return Task.CompletedTask;

        try
        {
            var changed = new PersistentEnrollmentRequestStore().SetState(
                selected.RequestId, PersistentEnrollmentRequestStore.RequestState.Rejected);
            feedback.Text = changed
                ? "Solicitud rechazada localmente. No se emitió ni autorizó ningún certificado."
                : "La solicitud ya no está pendiente; actualiza el panel.";
            return RefreshAsync();
        }
        catch (Exception error)
        {
            feedback.Text = $"No se pudo rechazar la solicitud: {error.Message}";
            return Task.CompletedTask;
        }
    }

    private AuthorizedDeviceStore.AuthorizedDeviceInfo? SelectedDevice() =>
        devices.SelectedItem as AuthorizedDeviceStore.AuthorizedDeviceInfo;

    private async Task RunAdminActionAsync(string success, Func<Task> action)
    {
        try
        {
            await action();
            feedback.Text = success;
            await RefreshAsync();
        }
        catch (Exception error)
        {
            feedback.Text = $"Operación no completada: {error.Message}";
            MessageBox.Show(this, error.Message, "INFINITY Windows Companion", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
    }


    private Task InitializeEnrollmentCaAsync() => RunAdminActionAsync(
        "Autoridades ECDSA de emparejamiento y RSA de certificados cliente inicializadas en Windows.",
        () => Task.Run(() =>
        {
            var pairingPin = LocalEnrollmentCertificateAuthority.Initialize();
            var clientPin = LocalEnrollmentRsaCertificateAuthority.Initialize();
            return $"CA de emparejamiento ECDSA: {pairingPin}\nCA de certificados cliente RSA: {clientPin}";
        }));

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
            var dnsName = PairingConnectionDescriptorV3.NormalizeDnsHost(node.DnsName)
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
            descriptorBytes = LocalEnrollmentCertificateAuthority.CreatePairingConnectionDescriptorV3(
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
                Text = $"PC: {companionId:D}\\nConexión privada: {dnsName}:{settings.Port}\\n" +
                       $"Huella SHA-256 del certificado TLS:\\n{CertificatePinning.ComputeSha256Pin(serverCertificate)}\\n" +
                       $"CA de emparejamiento ECDSA SHA-256:\\n{pairing.Challenge.CaSha256}\\n" +
                       $"CA cliente RSA SHA-256:\\n{LocalEnrollmentRsaCertificateAuthority.GetAuthoritySha256()}\\n\\n" +
                       $"Vence: {DateTimeOffset.FromUnixTimeMilliseconds(pairing.Challenge.ExpiresAtUnixMs):O}\\n\\n" +
                       "El QR contiene un localizador MagicDNS firmado. No contiene contraseñas, tokens ni claves privadas. " +
                       "La identidad del PC se confirma mediante el pin TLS y el certificado de cliente.",
                TextWrapping = TextWrapping.Wrap,
                Foreground = Brushes.White,
                Margin = new Thickness(8)
            });
            var qrWindow = new Window
            {
                Title = "INFINITY CONNECT — QR seguro V3",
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
        var open = new OpenFileDialog
        {
            Title = "Importar solicitud firmada desde Android",
            Filter = "INFINITY pairing request (*.infpair)|*.infpair|JSON (*.json)|*.json",
            CheckFileExists = true,
            Multiselect = false
        };
        if (open.ShowDialog(this) != true) return Task.CompletedTask;
        try
        {
            var companionText = Environment.GetEnvironmentVariable("INFINITY_DEVICE_ID");
            if (!Guid.TryParseExact(companionText, "D", out var companionId) || companionId == Guid.Empty)
                throw new InvalidOperationException("INFINITY_DEVICE_ID no está configurado correctamente.");
            var info = new FileInfo(open.FileName);
            if (!info.Exists || info.Length is <= 0 or > PairingRequestV1.MaximumRequestBytes)
                throw new InvalidOperationException("La solicitud debe medir entre 1 y 32 KiB.");
            var caDer = LocalEnrollmentCertificateAuthority.ExportAuthorityCertificate();
            PairingRequestV1.VerifiedRequest verified;
            try
            {
                verified = PairingRequestV1.VerifyAndConsume(
                    File.ReadAllBytes(open.FileName),
                    caDer,
                    companionId,
                    new PairingReplayStore(),
                    DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
            }
            finally { CryptographicOperations.ZeroMemory(caDer); }

            // Persist the cryptographically verified request before any interactive UI.
            // The original five-minute challenge is already consumed; recovery uses the durable queue.
            var enrollmentQueue = new PersistentEnrollmentRequestStore();
            try
            {
                enrollmentQueue.SavePending(verified, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
            }
            catch
            {
                CryptographicOperations.ZeroMemory(verified.CsrDer);
                throw;
            }

            var confirmation =
                $"Se verificó la solicitud y se consumió su desafío de un solo uso.\n\n" +
                $"ID Android: {verified.AndroidDeviceId:D}\n" +
                $"Solicitud: {verified.RequestId:D}\n" +
                $"SHA-256 del CSR: {verified.CsrSha256}\n" +
                $"SHA-256 de la clave pública: {verified.PublicKeySha256}\n" +
                $"Vence: {DateTimeOffset.FromUnixTimeMilliseconds(verified.ChallengeExpiresAtUnixMs):O}\n\n" +
                "¿Apruebas emitir una identidad para este dispositivo? La solicitud verificada quedará guardada para recuperación local.";
            if (MessageBox.Show(this, confirmation, "Aprobación local INFINITY CONNECT",
                MessageBoxButton.YesNo, MessageBoxImage.Warning) != MessageBoxResult.Yes)
            {
                try { enrollmentQueue.SetState(verified.RequestId, PersistentEnrollmentRequestStore.RequestState.Rejected); }
                finally { CryptographicOperations.ZeroMemory(verified.CsrDer); }
                feedback.Text = "Solicitud rechazada localmente. El desafío permanece consumido.";
                return Task.CompletedTask;
            }

            var save = new SaveFileDialog
            {
                Title = "Guardar cadena de certificado para Android",
                FileName = $"infinity-{verified.AndroidDeviceId:D}.chain.der",
                Filter = "Cadena X.509 DER (*.der)|*.der",
                AddExtension = true,
                OverwritePrompt = true
            };
            if (save.ShowDialog(this) != true)
            {
                CryptographicOperations.ZeroMemory(verified.CsrDer);
                feedback.Text = "Exportación cancelada. La solicitud verificada permanece pendiente y puede recuperarse desde la cola local.";
                return Task.CompletedTask;
            }

            PersistentEnrollmentRequestStore.IssuedCertificateRecord issued;
            try
            {
                var expectedClientAuthoritySha256 = LocalEnrollmentRsaCertificateAuthority.GetAuthoritySha256();
                issued = enrollmentQueue.GetOrCreateIssuedCertificateWithIntent(
                    verified.RequestId, verified.CsrSha256, expectedClientAuthoritySha256,
                    (csr, intent) =>
                    {
                        var generated = LocalEnrollmentRsaCertificateAuthority.IssueClientCertificate(
                            csr, verified.AndroidDeviceId.ToString("D"), intent);
                        return new PersistentEnrollmentRequestStore.IssuedCertificateRecord(
                            verified.RequestId, verified.CsrSha256, generated.ClientCertificateSha256,
                            generated.AuthoritySha256, intent.CreatedAtUnixMs,
                            generated.ClientCertificateDer, generated.CertificateChainDer);
                    });
            }
            finally { CryptographicOperations.ZeroMemory(verified.CsrDer); }

            var temporaryCertificate = Path.Combine(Path.GetTempPath(), $"infinity-{Guid.NewGuid():N}.cer");
            var destinationDirectory = Path.GetDirectoryName(save.FileName)
                ?? throw new InvalidOperationException("No se pudo resolver la carpeta de exportación.");
            var temporaryChain = Path.Combine(destinationDirectory, $".infinity-{Guid.NewGuid():N}.pending");
            try
            {
                File.WriteAllBytes(temporaryCertificate, issued.ClientCertificateDer);
                // Stage beside the destination; do not overwrite an existing file until approval succeeds.
                File.WriteAllBytes(temporaryChain, issued.CertificateChainDer);
                var finalApproval =
                    $"Windows generó el certificado cliente para {verified.AndroidDeviceId:D}.\n\n" +
                    $"Huella SHA-256 del certificado: {issued.ClientCertificateSha256}\n" +
                    $"Huella SHA-256 de la clave pública: {verified.PublicKeySha256}\n\n" +
                    "¿Confirmas la autorización de este certificado en este PC?";
                if (MessageBox.Show(this, finalApproval, "Confirmación final de autorización",
                    MessageBoxButton.YesNo, MessageBoxImage.Warning) != MessageBoxResult.Yes)
                {
                    enrollmentQueue.SetState(verified.RequestId, PersistentEnrollmentRequestStore.RequestState.Rejected);
                    feedback.Text = "Certificado emitido pero NO autorizado. La solicitud quedó cerrada localmente; no se instaló en Android.";
                    return Task.CompletedTask;
                }

                AuthorizedDeviceStore.ApproveFromLocalConsole(temporaryCertificate);
                try
                {
                    File.Move(temporaryChain, save.FileName, overwrite: true);
                }
                catch (Exception exportError)
                {
                    try
                    {
                        if (!AuthorizedDeviceStore.RevokeFromLocalConsole(issued.ClientCertificateSha256))
                            throw new InvalidOperationException("No se pudo confirmar la revocación del certificado recién autorizado.");
                    }
                    catch (Exception revokeError)
                    {
                        throw new AggregateException(
                            "Falló la exportación de la cadena y también la revocación de seguridad.",
                            exportError, revokeError);
                    }
                    throw;
                }

                if (!enrollmentQueue.SetState(verified.RequestId, PersistentEnrollmentRequestStore.RequestState.Approved))
                {
                    AuthorizedDeviceStore.RevokeFromLocalConsole(issued.ClientCertificateSha256);
                    throw new InvalidOperationException("No se pudo cerrar la solicitud como aprobada; el certificado recién autorizado fue revocado por seguridad.");
                }
                feedback.Text = $"Dispositivo {verified.AndroidDeviceId:D} aprobado localmente. Importa la cadena guardada en Android.";
                MessageBox.Show(this,
                    $"Emparejamiento aprobado.\n\nCadena exportada: {save.FileName}\nHuella del certificado: {issued.ClientCertificateSha256}",
                    "INFINITY CONNECT", MessageBoxButton.OK, MessageBoxImage.Information);
            }
            finally
            {
                try { File.Delete(temporaryCertificate); } catch (IOException) { }
                try { File.Delete(temporaryChain); } catch (IOException) { }
                CryptographicOperations.ZeroMemory(issued.ClientCertificateDer);
                CryptographicOperations.ZeroMemory(issued.CertificateChainDer);
            }
        }
        catch (Exception error)
        {
            feedback.Text = $"Solicitud rechazada: {error.Message}";
            MessageBox.Show(this, error.Message, "INFINITY CONNECT — Solicitud no aprobada",
                MessageBoxButton.OK, MessageBoxImage.Warning);
        }
        return Task.CompletedTask;
    }

    private static string EncodeBase64Url(ReadOnlySpan<byte> value) =>
        Convert.ToBase64String(value).TrimEnd('=').Replace('+', '-').Replace('/', '_');

    private Task BlockAsync()
    {
        var device = SelectedDevice();
        if (device is null) { feedback.Text = "Selecciona un dispositivo."; return Task.CompletedTask; }
        if (MessageBox.Show(this, $"¿Bloquear temporalmente {device.DeviceId}?", "Confirmar bloqueo", MessageBoxButton.YesNo, MessageBoxImage.Question) != MessageBoxResult.Yes)
            return Task.CompletedTask;
        return RunAdminActionAsync("Dispositivo bloqueado; las sesiones activas se cancelan.", () =>
            Task.Run(() => AuthorizedDeviceStore.BlockFromLocalConsole(device.Fingerprint)));
    }

    private Task EnableAsync()
    {
        var device = SelectedDevice();
        if (device is null) { feedback.Text = "Selecciona un dispositivo."; return Task.CompletedTask; }
        return RunAdminActionAsync("Dispositivo habilitado. Los certificados revocados no se pueden reactivar.", () =>
            Task.Run(() => AuthorizedDeviceStore.EnableFromLocalConsole(device.Fingerprint)));
    }

    private Task RevokeAsync()
    {
        var device = SelectedDevice();
        if (device is null) { feedback.Text = "Selecciona un dispositivo."; return Task.CompletedTask; }
        if (MessageBox.Show(this, $"La revocación es definitiva para este certificado. ¿Revocar {device.DeviceId}?", "Confirmar revocación", MessageBoxButton.YesNo, MessageBoxImage.Warning) != MessageBoxResult.Yes)
            return Task.CompletedTask;
        return RunAdminActionAsync("Certificado revocado; las sesiones y operaciones activas se cancelan.", () =>
            Task.Run(() => AuthorizedDeviceStore.RevokeFromLocalConsole(device.Fingerprint)));
    }

    private Task StartServiceAsync() => RunAdminActionAsync(
        "Solicitud de inicio enviada al Service Control Manager.",
        async () =>
        {
            var result = await RunScAsync("start", ServiceName);
            if (result.ExitCode != 0 && !result.Output.Contains("1056", StringComparison.Ordinal))
                throw new InvalidOperationException(result.Output);
        });

    private Task StopServiceAsync()
    {
        if (MessageBox.Show(this, "Detener el servicio desconectará las sesiones activas.", "Confirmar cierre", MessageBoxButton.YesNo, MessageBoxImage.Warning) != MessageBoxResult.Yes)
            return Task.CompletedTask;
        return RunAdminActionAsync(
            "Solicitud de detención enviada; el servicio cerrará sus sesiones activas.",
            async () =>
            {
                var result = await RunScAsync("stop", ServiceName);
                if (result.ExitCode != 0 && !result.Output.Contains("1062", StringComparison.Ordinal))
                    throw new InvalidOperationException(result.Output);
            });
    }
}
