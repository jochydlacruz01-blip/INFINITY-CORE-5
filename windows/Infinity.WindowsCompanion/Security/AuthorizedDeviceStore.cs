using System.Security.Cryptography.X509Certificates;
using System.Security.AccessControl;
using System.Runtime.Versioning;
using System.Text.Json;
using Microsoft.Win32;
using System.Security.Principal;

namespace Infinity.WindowsCompanion.Security;

/// <summary>
/// Machine-wide authorization registry. SYSTEM and Administrators manage approvals;
/// the Companion service receives read-only access to approvals and write-only-by-value
/// access to terminal self-revocation tombstones and last-seen metadata.
/// </summary>
[SupportedOSPlatform("windows")]
public sealed class AuthorizedDeviceStore
{
    private const string RegistryPath = @"SOFTWARE\INFINITY\WindowsCompanion\AuthorizedDevices";
    private const string MetadataPath = @"SOFTWARE\INFINITY\WindowsCompanion\AuthorizedDeviceMetadata";
    private const string RevocationPath = @"SOFTWARE\INFINITY\WindowsCompanion\AuthorizedDeviceRevocations";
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

    public void ValidateRuntimeAccess()
    {
        if (!OperatingSystem.IsWindows())
            throw new PlatformNotSupportedException("The authorization registry is Windows-only.");

        using var authorization = Registry.LocalMachine.OpenSubKey(RegistryPath, writable: false)
            ?? throw new UnauthorizedAccessException("The Companion service cannot read the authorization registry.");
        using var metadata = Registry.LocalMachine.OpenSubKey(MetadataPath, writable: false)
            ?? throw new UnauthorizedAccessException("The Companion service cannot read device metadata.");
        using var revocations = Registry.LocalMachine.OpenSubKey(RevocationPath, writable: false)
            ?? throw new UnauthorizedAccessException("The Companion service cannot read device revocations.");

        _ = authorization.GetValueNames().Length;
        _ = metadata.GetValueNames().Length;
        _ = revocations.GetValueNames().Length;
    }

    public bool IsFingerprintAuthorized(string fingerprint)
    {
        if (!OperatingSystem.IsWindows()) return false;
        var pin = CertificatePinning.NormalizeSha256Pin(fingerprint);
        if (pin is null) return false;
        using var key = Registry.LocalMachine.OpenSubKey(RegistryPath, writable: false);
        return string.Equals(key?.GetValue(pin) as string, "approved", StringComparison.Ordinal) &&
            !IsFingerprintRevoked(pin);
    }

    public bool IsFingerprintRevoked(string fingerprint)
    {
        if (!OperatingSystem.IsWindows()) return false;
        var pin = CertificatePinning.NormalizeSha256Pin(fingerprint);
        if (pin is null) return false;
        using (var key = Registry.LocalMachine.OpenSubKey(RegistryPath, writable: false))
        {
            if (string.Equals(key?.GetValue(pin) as string, "revoked", StringComparison.Ordinal))
                return true;
        }
        using var revocations = Registry.LocalMachine.OpenSubKey(RevocationPath, writable: false);
        return string.Equals(revocations?.GetValue(pin) as string, "revoked", StringComparison.Ordinal);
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
            if (IsFingerprintRevoked(fingerprint)) status = "revoked";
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
        WriteMetadata(pin, metadata with { LastSeenUtc = now.ToString("O") });
    }

    public static string ApproveFromLocalConsole(string certificatePath)
    {
        EnsureElevatedWindowsAdministrator();
        using var certificate = new X509Certificate2(
            Path.GetFullPath(certificatePath), (string?)null, X509KeyStorageFlags.EphemeralKeySet);
        ValidateClientCertificate(certificate);
        var pin = CertificatePinning.ComputeSha256Pin(certificate);
        using var revocations = OpenWritableRevocationKey();
        using var metadataKey = OpenWritableMetadataKey();
        using var key = OpenWritableAuthorizationKey();
        var existing = key.GetValue(pin) as string;
        if (string.Equals(existing, "revoked", StringComparison.Ordinal) ||
            new AuthorizedDeviceStore().IsFingerprintRevoked(pin))
            throw new InvalidOperationException("A revoked certificate cannot be re-enabled; issue a new certificate.");
        var now = DateTimeOffset.UtcNow.ToString("O");
        WriteMetadata(pin, new AuthorizedDeviceInfo(
            pin,
            certificate.GetNameInfo(X509NameType.SimpleName, false),
            certificate.Subject,
            certificate.SerialNumber,
            certificate.NotBefore.ToUniversalTime().ToString("O"),
            certificate.NotAfter.ToUniversalTime().ToString("O"),
            now,
            null,
            "approved"));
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

    /// <summary>Revokes only the fingerprint bound to the caller's authenticated mTLS certificate.</summary>
    public bool RevokeAuthenticatedDevice(string fingerprint)
    {
        var pin = CertificatePinning.NormalizeSha256Pin(fingerprint);
        if (pin is null || !IsFingerprintAuthorized(pin)) return false;
        using var key = Registry.LocalMachine.OpenSubKey(
            RevocationPath,
            RegistryKeyPermissionCheck.ReadWriteSubTree,
            RegistryRights.ReadKey | RegistryRights.SetValue);
        if (key is null) return false;
        key.SetValue(pin, "revoked", RegistryValueKind.String);
        key.Flush();
        DeviceRevocationSignal.NotifyService();
        return true;
    }

    private static bool SetStatusFromLocalConsole(
        string fingerprint, IReadOnlyCollection<string> expectedStatuses, string newStatus, string auditEvent)
    {
        var pin = CertificatePinning.NormalizeSha256Pin(fingerprint)
            ?? throw new ArgumentException("A SHA-256 certificate fingerprint is required.", nameof(fingerprint));
        using var key = OpenWritableAuthorizationKey();
        var current = key.GetValue(pin) as string;
        if (current is null || !expectedStatuses.Contains(current, StringComparer.Ordinal)) return false;
        // Authorization state is the security source of truth. Persist it before
        // notifying the service; metadata is descriptive and ListAuthorizedDevices
        // overlays this authoritative status when reading records.
        key.SetValue(pin, newStatus, RegistryValueKind.String);
        key.Flush();
        if (newStatus == "revoked")
        {
            using var revocations = OpenWritableRevocationKey();
            revocations.SetValue(pin, "revoked", RegistryValueKind.String);
            revocations.Flush();
        }
        DeviceRevocationSignal.NotifyService();
        new InfinityAuditLog().Write(auditEvent, pin, null, newStatus == "revoked" ? "revoked" : "allowed");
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

    private static void WriteMetadata(string fingerprint, AuthorizedDeviceInfo metadata)
    {
        using var key = Registry.LocalMachine.OpenSubKey(
            MetadataPath,
            RegistryKeyPermissionCheck.ReadWriteSubTree,
            RegistryRights.ReadKey | RegistryRights.SetValue);
        if (key is null) return;
        key.SetValue(fingerprint, JsonSerializer.Serialize(metadata), RegistryValueKind.String);
        key.Flush();
    }

    public static void InitializeAuthorizationStore()
    {
        EnsureElevatedWindowsAdministrator();
        using var authorization = OpenWritableAuthorizationKey();
        using var metadata = OpenWritableMetadataKey();
        using var revocations = OpenWritableRevocationKey();
        authorization.Flush();
        metadata.Flush();
        revocations.Flush();
    }

    private static RegistryKey OpenWritableRevocationKey() => OpenWritableKey(RevocationPath);

    private static RegistryKey OpenWritableAuthorizationKey() => OpenWritableKey(RegistryPath);
    private static RegistryKey OpenWritableMetadataKey() => OpenWritableKey(MetadataPath);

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
        var serviceSid = WindowsServiceSecurity.TryGetServiceSid();
        if (serviceSid is not null)
        {
            var serviceRights = path == RegistryPath
                ? RegistryRights.ReadKey
                : RegistryRights.ReadKey | RegistryRights.SetValue;
            security.AddAccessRule(new RegistryAccessRule(
                serviceSid, serviceRights, AccessControlType.Allow));
        }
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
