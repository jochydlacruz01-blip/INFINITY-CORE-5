using System.Diagnostics;
using System.Net;
using System.Text.Json;

namespace Infinity.WindowsCompanion.Security;

/// <summary>
/// Reads the local Tailscale client status without displaying a console or asking
/// the user to enter an address. The returned address is a transport hint only;
/// it is never an identity or an authentication decision.
/// </summary>
public sealed record TailscaleNodeStatus(
    string BackendState,
    string HostName,
    IReadOnlyList<IPAddress> Addresses);

public static class TailscaleDiscovery
{
    private static readonly TimeSpan DefaultTimeout = TimeSpan.FromSeconds(12);

    public static async Task<TailscaleNodeStatus> DiscoverLocalNodeAsync(
        string executable = "tailscale.exe",
        TimeSpan? timeout = null,
        CancellationToken cancellationToken = default)
    {
        if (string.IsNullOrWhiteSpace(executable))
            throw new ArgumentException("A Tailscale executable path is required.", nameof(executable));

        using var process = new Process
        {
            StartInfo = new ProcessStartInfo
            {
                FileName = executable,
                UseShellExecute = false,
                CreateNoWindow = true,
                WindowStyle = ProcessWindowStyle.Hidden,
                RedirectStandardOutput = true,
                RedirectStandardError = true
            }
        };
        process.StartInfo.ArgumentList.Add("status");
        process.StartInfo.ArgumentList.Add("--json");

        try
        {
            if (!process.Start())
                throw new InvalidOperationException("The Tailscale client could not be started.");
        }
        catch (System.ComponentModel.Win32Exception error)
        {
            throw new InvalidOperationException(
                "Tailscale is not installed or its local client could not be found.", error);
        }

        var stdoutTask = process.StandardOutput.ReadToEndAsync(cancellationToken);
        var stderrTask = process.StandardError.ReadToEndAsync(cancellationToken);
        using var linked = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        linked.CancelAfter(timeout ?? DefaultTimeout);
        try
        {
            await process.WaitForExitAsync(linked.Token).ConfigureAwait(false);
        }
        catch (OperationCanceledException)
        {
            try { process.Kill(entireProcessTree: true); }
            catch (InvalidOperationException) { }
            if (cancellationToken.IsCancellationRequested) throw;
            throw new TimeoutException("Tailscale status did not respond within the allowed time.");
        }

        var output = await stdoutTask.ConfigureAwait(false);
        var errorOutput = await stderrTask.ConfigureAwait(false);
        if (process.ExitCode != 0)
            throw new InvalidOperationException(
                string.IsNullOrWhiteSpace(errorOutput)
                    ? "Tailscale could not report its connection status."
                    : $"Tailscale status failed: {errorOutput.Trim()}");

        return ParseStatus(output);
    }

    public static TailscaleNodeStatus ParseStatus(string json)
    {
        if (string.IsNullOrWhiteSpace(json))
            throw new InvalidOperationException("Tailscale returned an empty status response.");

        try
        {
            using var document = JsonDocument.Parse(json);
            var root = document.RootElement;
            var backendState = ReadString(root, "BackendState");
            if (!string.Equals(backendState, "Running", StringComparison.OrdinalIgnoreCase))
                throw new InvalidOperationException(
                    $"Tailscale is not connected (state: {backendState ?? "unknown"}).");

            if (!root.TryGetProperty("Self", out var self) ||
                self.ValueKind != JsonValueKind.Object)
                throw new InvalidOperationException("Tailscale did not report the local device.");

            var hostName = ReadString(self, "HostName") ?? string.Empty;
            if (!self.TryGetProperty("TailscaleIPs", out var addressesElement) ||
                addressesElement.ValueKind != JsonValueKind.Array)
                throw new InvalidOperationException("Tailscale did not report private node addresses.");

            var addresses = new List<IPAddress>();
            foreach (var item in addressesElement.EnumerateArray())
            {
                if (item.ValueKind != JsonValueKind.String ||
                    !IPAddress.TryParse(item.GetString(), out var address))
                    continue;
                if (NetworkAddressPolicy.IsAllowedBindAddress(address) &&
                    !IPAddress.IsLoopback(address) &&
                    !addresses.Contains(address))
                    addresses.Add(address);
            }

            if (addresses.Count == 0)
                throw new InvalidOperationException(
                    "No usable private Tailscale address was found. Check that the device is connected to its tailnet.");

            return new TailscaleNodeStatus(backendState!, hostName, addresses);
        }
        catch (JsonException error)
        {
            throw new InvalidOperationException("Tailscale returned malformed status data.", error);
        }
    }

    private static string? ReadString(JsonElement element, string propertyName) =>
        element.TryGetProperty(propertyName, out var value) &&
        value.ValueKind == JsonValueKind.String
            ? value.GetString()
            : null;
}
