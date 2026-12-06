using System.Net;
using System.Text.Json;

namespace Infinity.WindowsInstaller.Core;

public sealed record TailscalePreflightStatus(
    bool IsReady,
    string Detail,
    string? MagicDnsName = null,
    string? TailnetAddress = null);

/// <summary>
/// Requires a running tailnet connection, a Tailscale MagicDNS hostname and a private
/// Tailscale address before the Windows setup wizard enables its next step.
/// </summary>
public static class TailscalePreflightEvaluator
{
    public static TailscalePreflightStatus EvaluateJson(string json)
    {
        if (string.IsNullOrWhiteSpace(json))
            return NotReady("Tailscale no devolvió información de conexión.");

        try
        {
            using var document = JsonDocument.Parse(json);
            var root = document.RootElement;
            if (!TryReadString(root, "BackendState", out var backendState) ||
                !string.Equals(backendState, "Running", StringComparison.OrdinalIgnoreCase))
                return NotReady("Tailscale está instalado, pero no está conectado. Abre Tailscale e inicia sesión.");

            if (!root.TryGetProperty("Self", out var self) || self.ValueKind != JsonValueKind.Object)
                return NotReady("Tailscale no identificó este PC.");

            if (!TryReadString(self, "DNSName", out var dnsName) || !IsValidMagicDnsName(dnsName))
                return NotReady("Conexión detectada, pero MagicDNS no está disponible. Activa MagicDNS en tu red privada.");

            if (!self.TryGetProperty("TailscaleIPs", out var addresses) ||
                addresses.ValueKind != JsonValueKind.Array)
                return NotReady("No se encontró una dirección privada válida de Tailscale para este PC.");

            var tailnetAddress = addresses.EnumerateArray()
                .Where(IsPrivateTailscaleAddress)
                .Select(value => value.GetString())
                .FirstOrDefault(value => !string.IsNullOrWhiteSpace(value));
            if (tailnetAddress is null)
                return NotReady("No se encontró una dirección privada válida de Tailscale para este PC.");

            var canonicalDnsName = dnsName.Trim().TrimEnd('.').ToLowerInvariant();
            return new TailscalePreflightStatus(
                true,
                $"Conectado a la red privada. PC: {canonicalDnsName} · Dirección Tailscale: {tailnetAddress}",
                canonicalDnsName,
                tailnetAddress);
        }
        catch (JsonException)
        {
            return NotReady("Tailscale devolvió una respuesta no válida. Vuelve a comprobar la conexión.");
        }
    }

    private static bool TryReadString(JsonElement element, string name, out string value)
    {
        value = string.Empty;
        if (!element.TryGetProperty(name, out var property) || property.ValueKind != JsonValueKind.String)
            return false;
        value = property.GetString() ?? string.Empty;
        return !string.IsNullOrWhiteSpace(value);
    }

    private static bool IsValidMagicDnsName(string value)
    {
        var name = value.Trim().TrimEnd('.').ToLowerInvariant();
        const string requiredSuffix = ".ts.net";
        if (name.Length is < 10 or > 253 ||
            !name.EndsWith(requiredSuffix, StringComparison.Ordinal) ||
            IPAddress.TryParse(name, out _))
            return false;

        var labels = name.Split('.');
        // A valid Tailscale MagicDNS FQDN has a machine label, a tailnet label,
        // and the fixed ts.net suffix (for example: infinity-pc.example.ts.net).
        return labels.Length >= 4 && labels[^2] == "ts" && labels[^1] == "net" &&
               labels.All(label =>
                   label.Length is >= 1 and <= 63 &&
                   label[0] != '-' && label[^1] != '-' &&
                   label.All(character => character is >= 'a' and <= 'z' or >= '0' and <= '9' or '-'));
    }

    private static bool IsPrivateTailscaleAddress(JsonElement value)
    {
        if (value.ValueKind != JsonValueKind.String ||
            !IPAddress.TryParse(value.GetString(), out var address))
            return false;

        var bytes = address.GetAddressBytes();
        if (address.AddressFamily == System.Net.Sockets.AddressFamily.InterNetwork)
            return bytes[0] == 100 && bytes[1] is >= 64 and <= 127;

        // Tailscale's IPv6 allocation is fd7a:115c:a1e0::/48, not the
        // entire IPv6 Unique Local Address range (fc00::/7).
        return address.AddressFamily == System.Net.Sockets.AddressFamily.InterNetworkV6 &&
               bytes[0] == 0xFD &&
               bytes[1] == 0x7A &&
               bytes[2] == 0x11 &&
               bytes[3] == 0x5C &&
               bytes[4] == 0xA1 &&
               bytes[5] == 0xE0;
    }

    private static TailscalePreflightStatus NotReady(string detail) => new(false, detail);
}
