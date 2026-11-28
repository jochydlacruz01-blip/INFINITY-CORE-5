using System.Net.Sockets;
using Microsoft.Win32;

internal static class WindowsRdpHostDiagnostics
{
    internal sealed record Inputs(
        string EditionId,
        bool RemoteDesktopEnabled,
        bool NetworkLevelAuthenticationEnabled,
        bool LoopbackListenerAvailable);

    internal sealed record Status(
        string ProductName,
        string EditionId,
        bool IsSupportedWindowsEdition,
        bool RemoteDesktopEnabled,
        bool NetworkLevelAuthenticationEnabled,
        bool LoopbackListenerAvailable,
        bool ReadyForFutureRelay,
        string[] Blockers);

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
        var inputs = new Inputs(
            editionId,
            RemoteDesktopEnabled: denyConnections == 0,
            NetworkLevelAuthenticationEnabled: nla == 1,
            LoopbackListenerAvailable: await IsLoopbackListenerAvailableAsync(cancellationToken));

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

        return new Status(
            productName,
            edition,
            supportedEdition,
            inputs.RemoteDesktopEnabled,
            inputs.NetworkLevelAuthenticationEnabled,
            inputs.LoopbackListenerAvailable,
            blockers.Count == 0,
            blockers.ToArray());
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
