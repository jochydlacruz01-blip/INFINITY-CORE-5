using System.Diagnostics;
using System.IO;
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
    string? DnsName,
    IReadOnlyList<IPAddress> Addresses);

public static class TailscaleDiscovery
{
    private static readonly TimeSpan DefaultTimeout = TimeSpan.FromSeconds(12);

    /// <summary>
    /// Resolves the installed CLI from its normal Windows install locations or PATH.
    /// A caller may supply an explicit executable path for controlled deployments.
    /// </summary>
    public static string ResolveExecutablePath(string? executable = null)
    {
        if (!string.IsNullOrWhiteSpace(executable) &&
            (Path.IsPathRooted(executable) || executable.Contains(Path.DirectorySeparatorChar)))
        {
            var explicitPath = Path.GetFullPath(executable);
            if (File.Exists(explicitPath)) return explicitPath;
            throw new FileNotFoundException("The configured Tailscale CLI was not found.", explicitPath);
        }

        var candidates = new List<string>();
        if (!string.IsNullOrWhiteSpace(executable))
            candidates.Add(executable);

        foreach (var folder in new[]
        {
            Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles),
            Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86)
        }.Where(path => !string.IsNullOrWhiteSpace(path)))
        {
            candidates.Add(Path.Combine(folder, "Tailscale", "tailscale.exe"));
        }

        foreach (var pathEntry in (Environment.GetEnvironmentVariable("PATH") ?? string.Empty)
                     .Split(Path.PathSeparator, StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
        {
            candidates.Add(Path.Combine(pathEntry.Trim('"'), "tailscale.exe"));
        }

        var resolved = candidates
            .Where(candidate => !string.IsNullOrWhiteSpace(candidate))
            .Select(candidate => Path.GetFullPath(candidate))
            .FirstOrDefault(File.Exists);

        return resolved ?? throw new FileNotFoundException(
            "Tailscale is not installed or its command-line client could not be located.");
    }

    public static async Task<TailscaleNodeStatus> DiscoverLocalNodeAsync(
        string? executable = null,
        TimeSpan? timeout = null,
        CancellationToken cancellationToken = default)
    {
        var executablePath = ResolveExecutablePath(executable);
        using var process = new Process
        {
            StartInfo = new ProcessStartInfo
            {
                FileName = executablePath,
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
                "Tailscale is installed but its local client could not be started.", error);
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
            var dnsName = NormalizeDnsName(ReadString(self, "DNSName"));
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

            return new TailscaleNodeStatus(backendState!, hostName, dnsName, addresses);
        }
        catch (JsonException error)
        {
            throw new InvalidOperationException("Tailscale returned malformed status data.", error);
        }
    }

    private static string? NormalizeDnsName(string? value)
    {
        if (string.IsNullOrWhiteSpace(value)) return null;
        var candidate = value.Trim().TrimEnd('.').ToLowerInvariant();
        if (candidate.Length is < 1 or > 253 || IPAddress.TryParse(candidate, out _)) return null;
        var labels = candidate.Split('.');
        if (labels.Any(label => label.Length is < 1 or > 63 ||
            label[0] == '-' || label[^1] == '-' ||
            label.Any(character => !(character is >= 'a' and <= 'z' or >= '0' and <= '9' or '-'))))
            return null;
        return candidate;
    }

    private static string? ReadString(JsonElement element, string propertyName) =>
        element.TryGetProperty(propertyName, out var value) &&
        value.ValueKind == JsonValueKind.String
            ? value.GetString()
            : null;
}
