using System.Net.Sockets;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using Microsoft.Win32;

internal static class WindowsRdpHostDiagnostics
{
    internal sealed record RdpServerCertificateInfo(
        string Sha256,
        string Subject,
        DateTimeOffset NotBeforeUtc,
        DateTimeOffset NotAfterUtc);

    internal sealed record Inputs(
        string EditionId,
        bool RemoteDesktopEnabled,
        bool NetworkLevelAuthenticationEnabled,
        bool LoopbackListenerAvailable,
        RdpServerCertificateInfo? RdpServerCertificate = null);

    internal sealed record Status(
        string ProductName,
        string EditionId,
        bool IsSupportedWindowsEdition,
        bool RemoteDesktopEnabled,
        bool NetworkLevelAuthenticationEnabled,
        bool LoopbackListenerAvailable,
        bool ReadyForFutureRelay,
        string[] Blockers,
        string? RdpServerCertificateSha256,
        string? RdpServerCertificateSubject,
        string? RdpServerCertificateNotAfterUtc);

    public static async Task<Status> InspectAsync(CancellationToken cancellationToken)
    {
        if (!OperatingSystem.IsWindows())
            throw new PlatformNotSupportedException("Windows RDP host diagnostics require Windows.");

        using var currentVersion = Registry.LocalMachine.OpenSubKey(
            @"SOFTWARE\Microsoft\Windows NT\CurrentVersion", writable: false);
        using var terminalServer = Registry.LocalMachine.OpenSubKey(
            @"SYSTEM\CurrentControlSet\Control\Terminal Server", writable: false);
        using var rdpTcp = Registry.LocalMachine.OpenSubKey(
            @"SYSTEM\CurrentControlSet\Control\Terminal Server\WinStations\RDP-Tcp", writable: false);

        var editionId = currentVersion?.GetValue("EditionID") as string ?? "Unknown";
        var productName = currentVersion?.GetValue("ProductName") as string ?? "Windows";
        var denyConnections = Convert.ToInt32(terminalServer?.GetValue("fDenyTSConnections", 1) ?? 1);
        var nla = Convert.ToInt32(rdpTcp?.GetValue("UserAuthentication", 0) ?? 0);
        var rdpCertificate = rdpTcp is null ? null : ReadRdpServerCertificate(rdpTcp);
        var inputs = new Inputs(
            editionId,
            RemoteDesktopEnabled: denyConnections == 0,
            NetworkLevelAuthenticationEnabled: nla == 1,
            LoopbackListenerAvailable: await IsLoopbackListenerAvailableAsync(cancellationToken),
            RdpServerCertificate: rdpCertificate);

        return Evaluate(productName, inputs);
    }

    internal static Status Evaluate(string productName, Inputs inputs)
    {
        var edition = inputs.EditionId.Trim();
        var supportedEdition = edition.StartsWith("Professional", StringComparison.OrdinalIgnoreCase) ||
            edition.StartsWith("Enterprise", StringComparison.OrdinalIgnoreCase) ||
            edition.StartsWith("Education", StringComparison.OrdinalIgnoreCase) ||
            edition.StartsWith("Server", StringComparison.OrdinalIgnoreCase);

        var blockers = new List<string>();
        if (!supportedEdition)
            blockers.Add("Windows Home or an unsupported edition cannot host the INFINITY RDP connection.");
        if (!inputs.RemoteDesktopEnabled)
            blockers.Add("Windows Remote Desktop is disabled by system configuration.");
        if (!inputs.NetworkLevelAuthenticationEnabled)
            blockers.Add("Network Level Authentication (NLA) must be enabled.");
        if (!inputs.LoopbackListenerAvailable)
            blockers.Add("The local RDP listener is not accepting connections on 127.0.0.1:3389.");
        if (inputs.RdpServerCertificate is null)
            blockers.Add("Windows RDP server certificate is not configured or could not be located.");
        else if (DateTimeOffset.UtcNow < inputs.RdpServerCertificate.NotBeforeUtc ||
                 DateTimeOffset.UtcNow > inputs.RdpServerCertificate.NotAfterUtc)
            blockers.Add("Windows RDP server certificate is outside its validity period.");

        return new Status(
            productName,
            edition,
            supportedEdition,
            inputs.RemoteDesktopEnabled,
            inputs.NetworkLevelAuthenticationEnabled,
            inputs.LoopbackListenerAvailable,
            blockers.Count == 0,
            blockers.ToArray(),
            inputs.RdpServerCertificate?.Sha256,
            inputs.RdpServerCertificate?.Subject,
            inputs.RdpServerCertificate?.NotAfterUtc.ToString("O"));
    }

    private static RdpServerCertificateInfo? ReadRdpServerCertificate(RegistryKey rdpTcp)
    {
        var rawThumbprint = rdpTcp.GetValue("SSLCertificateSHA1Hash");
        var thumbprint = rawThumbprint switch
        {
            byte[] bytes => Convert.ToHexString(bytes),
            string value => new string(value.Where(Uri.IsHexDigit).ToArray()).ToUpperInvariant(),
            _ => ""
        };
        if (thumbprint.Length != 40 || thumbprint.Any(character => !Uri.IsHexDigit(character)))
            return null;

        foreach (var storeName in new[] { "Remote Desktop", StoreName.My.ToString() })
        {
            try
            {
                using var store = new X509Store(storeName, StoreLocation.LocalMachine);
                store.Open(OpenFlags.ReadOnly | OpenFlags.OpenExistingOnly);
                var matches = store.Certificates.Find(
                    X509FindType.FindByThumbprint, thumbprint, validOnly: false);
                if (matches.Count == 0) continue;

                using var certificate = matches[0];
                var serverAuth = certificate.Extensions
                    .OfType<X509EnhancedKeyUsageExtension>()
                    .SelectMany(extension => extension.EnhancedKeyUsages.Cast<Oid>())
                    .Any(oid => oid.Value == "1.3.6.1.5.5.7.3.1");
                if (!serverAuth) continue;

                return new RdpServerCertificateInfo(
                    Convert.ToHexString(SHA256.HashData(certificate.RawData)),
                    certificate.Subject,
                    new DateTimeOffset(certificate.NotBefore.ToUniversalTime()),
                    new DateTimeOffset(certificate.NotAfter.ToUniversalTime()));
            }
            catch (CryptographicException) { }
            catch (ArgumentException) { }
        }
        return null;
    }

    private static async Task<bool> IsLoopbackListenerAvailableAsync(CancellationToken cancellationToken)
    {
        using var client = new TcpClient(AddressFamily.InterNetwork);
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        timeout.CancelAfter(TimeSpan.FromMilliseconds(700));
        try
        {
            await client.ConnectAsync(System.Net.IPAddress.Loopback, 3389, timeout.Token);
            return client.Connected;
        }
        catch (SocketException) { return false; }
        catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested) { return false; }
    }
}
