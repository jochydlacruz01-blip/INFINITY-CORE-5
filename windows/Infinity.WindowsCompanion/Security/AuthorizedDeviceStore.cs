using System.Security.Cryptography.X509Certificates;
using System.Security.AccessControl;
using System.Runtime.Versioning;
using System.Text.Json;
using Microsoft.Win32;
using System.Security.Principal;

namespace Infinity.WindowsCompanion.Security;

/// <summary>Machine-wide authorization registry. Only SYSTEM and Administrators can mutate it.
/// Revoked certificates remain as tombstones and can never be re-enabled.</summary>
[SupportedOSPlatform("windows")]
public sealed class AuthorizedDeviceStore
{
    private const string RegistryPath = @"SOFTWARE\INFINITY\WindowsCompanion\AuthorizedDevices";
    private const string MetadataPath = @"SOFTWARE\INFINITY\WindowsCompanion\AuthorizedDeviceMetadata";
    private const string CapabilitiesPath = @"SOFTWARE\INFINITY\WindowsCompanion\AuthorizedDeviceCapabilities";
    private static readonly TimeSpan LastSeenWriteInterval = TimeSpan.FromMinutes(1);

    public bool IsAuthorized(X509Certificate certificate)
    {
        if (!OperatingSystem.IsWindows()) return false;
        using var owned = new X509Certificate2(certificate);
        if (!CertificatePinning.HasEnhancedKeyUsage(owned, CertificatePinning.ClientAuthenticationOid) ||
            !CertificatePinning.AllowsDigitalSignature(owned) ||
            DateTime.UtcNow < owned.NotBefore.ToUniversalTime() ||
            DateTime.UtcNow > owned.NotAfter.ToUniversalTime() ||
            !LocalEnrollmentCertificateAuthority.ValidateClientCertificateChain(owned))
            return false;
        return IsFingerprintAuthorized(CertificatePinning.ComputeSha256Pin(owned));
    }

    public bool IsFingerprintAuthorized(string fingerprint)
    {
        if (!OperatingSystem.IsWindows()) return false;
        var pin = CertificatePinning.NormalizeSha256Pin(fingerprint);
        if (pin is null) return false;
        using var key = Registry.LocalMachine.OpenSubKey(RegistryPath, writable: false);
        return string.Equals(key?.GetValue(pin) as string, "approved", StringComparison.Ordinal);
    }

    public bool IsFingerprintRevoked(string fingerprint)
    {
        if (!OperatingSystem.IsWindows()) return false;
        var pin = CertificatePinning.NormalizeSha256Pin(fingerprint);
        if (pin is null) return false;
        using var key = Registry.LocalMachine.OpenSubKey(RegistryPath, writable: false);
        return string.Equals(key?.GetValue(pin) as string, "revoked", StringComparison.Ordinal);
    }

    public IReadOnlyList<AuthorizedDeviceInfo> ListAuthorizedDevices()
    {
        if (!OperatingSystem.IsWindows()) return Array.Empty<AuthorizedDeviceInfo>();
        using var key = Registry.LocalMachine.OpenSubKey(RegistryPath, writable: false);
        if (key is null) return Array.Empty<AuthorizedDeviceInfo>();
        var devices = new List<AuthorizedDeviceInfo>();
        foreach (var fingerprint in key.GetValueNames().OrderBy(value => value, StringComparer.Ordinal))
        {
            var status = key.GetValue(fingerprint) as string;
            if (status is not ("approved" or "blocked" or "revoked")) continue;
            var metadata = ReadMetadata(fingerprint);
            devices.Add(metadata is null
                ? new AuthorizedDeviceInfo(fingerprint, "unknown", "unknown", "", "", "", "", null, status)
                : metadata with { Status = status });
        }
        return devices;
    }

    public AuthorizedDeviceInfo? GetDevice(string fingerprint)
    {
        var pin = CertificatePinning.NormalizeSha256Pin(fingerprint);
        return pin is null ? null : ListAuthorizedDevices()
            .FirstOrDefault(device => string.Equals(device.Fingerprint, pin, StringComparison.Ordinal));
    }

    public void TouchLastSeen(string fingerprint)
    {
        if (!OperatingSystem.IsWindows()) return;
        var pin = CertificatePinning.NormalizeSha256Pin(fingerprint);
        if (pin is null || !IsFingerprintAuthorized(pin)) return;
        var metadata = ReadMetadata(pin);
        if (metadata is null) return;
        var now = DateTimeOffset.UtcNow;
        if (DateTimeOffset.TryParse(metadata.LastSeenUtc, out var previous) &&
            now - previous < LastSeenWriteInterval) return;
        // Runtime service access is limited to SetValue on the pre-provisioned metadata key.
        // Never recreate the key or rewrite its DACL from the request path.
        using var key = Registry.LocalMachine.OpenSubKey(MetadataPath, writable: true);
        if (key is null) return;
        key.SetValue(pin, JsonSerializer.Serialize(metadata with { LastSeenUtc = now.ToString("O") }), RegistryValueKind.String);
        key.Flush();
    }

    public static string ApproveFromLocalConsole(string certificatePath)
    {
        EnsureElevatedWindowsAdministrator();
        using var certificate = new X509Certificate2(
            Path.GetFullPath(certificatePath), (string?)null, X509KeyStorageFlags.EphemeralKeySet);
        ValidateClientCertificate(certificate);
        var pin = CertificatePinning.ComputeSha256Pin(certificate);
        using var key = OpenWritableAuthorizationKey();
        var existing = key.GetValue(pin) as string;
        if (string.Equals(existing, "revoked", StringComparison.Ordinal))
            throw new InvalidOperationException("A revoked certificate cannot be re-enabled; issue a new certificate.");
        var now = DateTimeOffset.UtcNow.ToString("O");
        WriteMetadataFromLocalConsole(pin, new AuthorizedDeviceInfo(
            pin,
            certificate.GetNameInfo(X509NameType.SimpleName, false),
            certificate.Subject,
            certificate.SerialNumber,
            certificate.NotBefore.ToUniversalTime().ToString("O"),
            certificate.NotAfter.ToUniversalTime().ToString("O"),
            now,
            null,
            "approved"));
        WriteCapabilitiesFromLocalConsole(pin, Array.Empty<string>());
        key.SetValue(pin, "approved", RegistryValueKind.String);
        key.Flush();
        DeviceRevocationSignal.NotifyService();
        return pin;
    }

    public static bool BlockFromLocalConsole(string fingerprint)
    {
        EnsureElevatedWindowsAdministrator();
        return SetStatusFromLocalConsole(fingerprint, new[] { "approved" }, "blocked", "device.blocked");
    }

    public static bool EnableFromLocalConsole(string fingerprint)
    {
        EnsureElevatedWindowsAdministrator();
        return SetStatusFromLocalConsole(fingerprint, new[] { "blocked" }, "approved", "device.enabled");
    }

    public static bool RevokeFromLocalConsole(string fingerprint)
    {
        EnsureElevatedWindowsAdministrator();
        return SetStatusFromLocalConsole(
            fingerprint, new[] { "approved", "blocked" }, "revoked", "device.revoked");
    }

    private static bool SetStatusFromLocalConsole(
        string fingerprint, IReadOnlyCollection<string> expectedStatuses, string newStatus, string auditEvent)
    {
        var pin = CertificatePinning.NormalizeSha256Pin(fingerprint)
            ?? throw new ArgumentException("A SHA-256 certificate fingerprint is required.", nameof(fingerprint));
        using var key = OpenWritableAuthorizationKey();
        var current = key.GetValue(pin) as string;
        if (current is null || !expectedStatuses.Contains(current, StringComparer.Ordinal)) return false;
        // Persist the restrictive authorization state first. This prevents a
        // concurrent capability grant from being written after a block/revocation
        // cleanup but before the status transition. Re-enabling always clears grants
        // before approval is restored, including after an interrupted prior block.
        if (newStatus == "approved")
            WriteCapabilitiesFromLocalConsole(pin, Array.Empty<string>());

        key.SetValue(pin, newStatus, RegistryValueKind.String);
        key.Flush();

        if (newStatus != "approved")
            WriteCapabilitiesFromLocalConsole(pin, Array.Empty<string>());
        DeviceRevocationSignal.NotifyService();
        new InfinityAuditLog().Write(auditEvent, pin, null, newStatus == "revoked" ? "revoked" : "allowed");
        return true;
    }

    /// <summary>Returns only explicitly granted per-device remote capabilities. Missing legacy metadata denies all remote access.</summary>
    public IReadOnlySet<string> GetGrantedCapabilities(string fingerprint)
    {
        var pin = CertificatePinning.NormalizeSha256Pin(fingerprint);
        if (pin is null || !IsFingerprintAuthorized(pin)) return new HashSet<string>(StringComparer.Ordinal);
        using var key = Registry.LocalMachine.OpenSubKey(CapabilitiesPath, writable: false);
        if (key?.GetValue(pin) is not string json) return new HashSet<string>(StringComparer.Ordinal);
        string[] grants;
        try { grants = JsonSerializer.Deserialize<string[]>(json) ?? Array.Empty<string>(); }
        catch (JsonException) { return new HashSet<string>(StringComparer.Ordinal); }
        var allowed = new HashSet<string>(StringComparer.Ordinal)
        {
            "remote.display", "remote.input", "file.transfer"
        };
        var hasDisplay = grants.Contains("remote.display", StringComparer.Ordinal);
        var hasInput = grants.Contains("remote.input", StringComparer.Ordinal);
        if (grants.Distinct(StringComparer.Ordinal).Count() != grants.Length ||
            grants.Any(value => !allowed.Contains(value)) ||
            hasDisplay != hasInput)
            return new HashSet<string>(StringComparer.Ordinal);
        return new HashSet<string>(grants, StringComparer.Ordinal);
    }

    /// <summary>Changes per-device grants from the elevated local administrator console only.</summary>
    public static bool SetCapabilitiesFromLocalConsole(string fingerprint, IEnumerable<string> capabilities)
    {
        EnsureElevatedWindowsAdministrator();
        ArgumentNullException.ThrowIfNull(capabilities);
        var pin = CertificatePinning.NormalizeSha256Pin(fingerprint)
            ?? throw new ArgumentException("A SHA-256 certificate fingerprint is required.", nameof(fingerprint));
        var grants = capabilities.ToArray();
        var allowed = new HashSet<string>(StringComparer.Ordinal)
        {
            "remote.display", "remote.input", "file.transfer"
        };
        if (grants.Distinct(StringComparer.Ordinal).Count() != grants.Length ||
            grants.Any(value => !allowed.Contains(value)))
            throw new ArgumentException("Only remote.display, remote.input and file.transfer may be granted.", nameof(capabilities));
        var hasDisplay = grants.Contains("remote.display", StringComparer.Ordinal);
        var hasInput = grants.Contains("remote.input", StringComparer.Ordinal);
        if (hasDisplay != hasInput)
            throw new ArgumentException("remote.display and remote.input must be granted together.", nameof(capabilities));

        using (var authorization = Registry.LocalMachine.OpenSubKey(RegistryPath, writable: false))
        {
            if (!string.Equals(authorization?.GetValue(pin) as string, "approved", StringComparison.Ordinal))
                return false;
        }
        var metadata = ReadMetadata(pin);
        if (metadata is null)
            throw new InvalidOperationException("Device metadata is missing; re-enroll and approve the device before granting capabilities.");

        WriteCapabilitiesFromLocalConsole(pin, grants);

        // A device may have been blocked or revoked after the initial approval check.
        // Re-read the authoritative status after writing; if approval was lost, erase
        // the just-written grants. Status transitions write their restrictive state
        // before cleanup, and re-enable clears grants before restoring approval.
        if (!new AuthorizedDeviceStore().IsFingerprintAuthorized(pin))
        {
            WriteCapabilitiesFromLocalConsole(pin, Array.Empty<string>());
            DeviceRevocationSignal.NotifyService();
            return false;
        }

        DeviceRevocationSignal.NotifyService();
        new InfinityAuditLog().Write(
            "device.capabilities-updated", pin, null, "allowed",
            grants.Length == 0 ? "remote-capabilities-cleared" : string.Join(";", grants.OrderBy(value => value, StringComparer.Ordinal).Select(value => value switch { "remote.display" => "remote-display", "remote.input" => "remote-input", "file.transfer" => "file-transfer", _ => throw new InvalidOperationException("Unexpected capability.") })));
        return true;
    }

    private static void ValidateClientCertificate(X509Certificate2 certificate)
    {
        if (!CertificatePinning.HasEnhancedKeyUsage(certificate, CertificatePinning.ClientAuthenticationOid) ||
            !CertificatePinning.AllowsDigitalSignature(certificate) ||
            DateTime.UtcNow < certificate.NotBefore.ToUniversalTime() ||
            DateTime.UtcNow > certificate.NotAfter.ToUniversalTime() ||
            !LocalEnrollmentCertificateAuthority.ValidateClientCertificateChain(certificate))
            throw new InvalidOperationException(
                "The certificate must be current, permit TLS client authentication and chain to the local INFINITY enrollment CA.");
    }

    private static AuthorizedDeviceInfo? ReadMetadata(string fingerprint)
    {
        using var key = Registry.LocalMachine.OpenSubKey(MetadataPath, writable: false);
        if (key?.GetValue(fingerprint) is not string json) return null;
        try { return JsonSerializer.Deserialize<AuthorizedDeviceInfo>(json); }
        catch (JsonException) { return null; }
    }

    private static void WriteMetadataFromLocalConsole(string fingerprint, AuthorizedDeviceInfo metadata)
    {
        using var key = OpenWritableMetadataKey();
        key.SetValue(fingerprint, JsonSerializer.Serialize(metadata), RegistryValueKind.String);
        key.Flush();
    }

    private static RegistryKey OpenWritableAuthorizationKey() => OpenWritableKey(RegistryPath);
    private static RegistryKey OpenWritableMetadataKey() => OpenWritableKey(MetadataPath);
    private static RegistryKey OpenWritableCapabilitiesKey() => OpenWritableKey(CapabilitiesPath);

    private static void WriteCapabilitiesFromLocalConsole(string fingerprint, IReadOnlyCollection<string> capabilities)
    {
        using var key = OpenWritableCapabilitiesKey();
        key.SetValue(fingerprint, JsonSerializer.Serialize(capabilities), RegistryValueKind.String);
        key.Flush();
    }

    private static RegistryKey OpenWritableKey(string path)
    {
        var security = new RegistrySecurity();
        security.SetAccessRuleProtection(isProtected: true, preserveInheritance: false);
        security.AddAccessRule(new RegistryAccessRule(
            new SecurityIdentifier(WellKnownSidType.LocalSystemSid, null),
            RegistryRights.FullControl, AccessControlType.Allow));
        security.AddAccessRule(new RegistryAccessRule(
            new SecurityIdentifier(WellKnownSidType.BuiltinAdministratorsSid, null),
            RegistryRights.FullControl, AccessControlType.Allow));
        security.AddAccessRule(new RegistryAccessRule(
            new SecurityIdentifier(WellKnownSidType.BuiltinUsersSid, null),
            RegistryRights.ReadKey, AccessControlType.Allow));
        var serviceSid = CompanionServiceIdentity.GetServiceSid();
        var serviceRights = string.Equals(path, RegistryPath, StringComparison.OrdinalIgnoreCase) ||
                            string.Equals(path, CapabilitiesPath, StringComparison.OrdinalIgnoreCase)
            ? RegistryRights.ReadKey
            : RegistryRights.ReadKey | RegistryRights.SetValue;
        security.AddAccessRule(new RegistryAccessRule(
            serviceSid, serviceRights, AccessControlType.Allow));
        var key = Registry.LocalMachine.CreateSubKey(
            path, RegistryKeyPermissionCheck.ReadWriteSubTree, RegistryOptions.None, security)
            ?? throw new InvalidOperationException("Could not open the machine device registry.");
        key.SetAccessControl(security);
        return key;
    }

    private static void EnsureElevatedWindowsAdministrator()
    {
        if (!OperatingSystem.IsWindows())
            throw new PlatformNotSupportedException("Device management is available only on Windows.");
        using var identity = WindowsIdentity.GetCurrent();
        if (!new WindowsPrincipal(identity).IsInRole(WindowsBuiltInRole.Administrator))
            throw new UnauthorizedAccessException("Run this command from an elevated Windows administrator console.");
    }

    public sealed record AuthorizedDeviceInfo(
        string Fingerprint,
        string DeviceId,
        string Subject,
        string SerialNumber,
        string NotBeforeUtc,
        string NotAfterUtc,
        string ApprovedAtUtc,
        string? LastSeenUtc,
        string Status);
}
