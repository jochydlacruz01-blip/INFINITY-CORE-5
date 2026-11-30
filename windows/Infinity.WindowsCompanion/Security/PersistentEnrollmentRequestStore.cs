using System.Security.AccessControl;
using System.Security.Cryptography;
using System.Security.Principal;
using System.Runtime.Versioning;
using Microsoft.Win32;

namespace Infinity.WindowsCompanion.Security;

/// <summary>
/// Durable, machine-local store for cryptographically verified enrollment requests.
/// Only public CSR material and request metadata are persisted; private keys never leave Android.
/// </summary>
[SupportedOSPlatform("windows")]
public sealed class PersistentEnrollmentRequestStore
{
    private const string DefaultRegistryPath = @"SOFTWARE\INFINITY\WindowsCompanion\EnrollmentRequests";
    private const string MutexName = @"Global\INFINITY.WindowsCompanion.EnrollmentRequests.v1";
    private const int MaximumEntries = 256;
    private const int MaximumCsrBytes = 16 * 1024;
    private readonly string registryPath;

    public enum RequestState { Pending, Approved, Rejected }

    public sealed record EnrollmentRequest(
        Guid RequestId,
        Guid AndroidDeviceId,
        string CsrSha256,
        string PublicKeySha256,
        long ChallengeExpiresAtUnixMs,
        long ReceivedAtUnixMs,
        RequestState State,
        byte[] CsrDer);

    public PersistentEnrollmentRequestStore(string? registryPathOverride = null)
    {
        registryPath = string.IsNullOrWhiteSpace(registryPathOverride) ? DefaultRegistryPath : registryPathOverride;
        if (!registryPath.StartsWith(@"SOFTWARE\INFINITY\", StringComparison.Ordinal))
            throw new ArgumentException("Enrollment registry path must remain under the INFINITY software key.", nameof(registryPathOverride));
    }

    public void SavePending(PairingRequestV1.VerifiedRequest request, long nowUnixMs)
    {
        ArgumentNullException.ThrowIfNull(request);
        if (!OperatingSystem.IsWindows()) throw new PlatformNotSupportedException("Enrollment persistence requires Windows.");
        if (request.RequestId == Guid.Empty || request.AndroidDeviceId == Guid.Empty ||
            request.CsrDer is null || request.CsrDer.Length is <= 0 or > MaximumCsrBytes ||
            nowUnixMs < 0 || request.ChallengeExpiresAtUnixMs <= nowUnixMs ||
            !IsSha256(request.CsrSha256) || !IsSha256(request.PublicKeySha256) ||
            !CryptographicOperations.FixedTimeEquals(
                SHA256.HashData(request.CsrDer), Convert.FromHexString(request.CsrSha256)))
            throw new CryptographicException("Verified enrollment request metadata or CSR is invalid.");

        WithExclusiveRoot(root =>
        {
            using var existing = root.OpenSubKey(request.RequestId.ToString("N"), writable: false);
            if (existing is not null)
                throw new CryptographicException("Enrollment request ID already exists.");
            if (root.SubKeyCount >= MaximumEntries)
                throw new InvalidOperationException("Enrollment request queue is full; remove expired records before accepting more.");

            using var entry = root.CreateSubKey(request.RequestId.ToString("N"), writable: true)
                ?? throw new InvalidOperationException("Could not persist the enrollment request.");
            entry.SetValue("androidDeviceId", request.AndroidDeviceId.ToString("D"), RegistryValueKind.String);
            entry.SetValue("csrSha256", request.CsrSha256, RegistryValueKind.String);
            entry.SetValue("publicKeySha256", request.PublicKeySha256, RegistryValueKind.String);
            entry.SetValue("challengeExpiresAtUnixMs", request.ChallengeExpiresAtUnixMs, RegistryValueKind.QWord);
            entry.SetValue("receivedAtUnixMs", nowUnixMs, RegistryValueKind.QWord);
            entry.SetValue("state", RequestState.Pending.ToString(), RegistryValueKind.String);
            entry.SetValue("csrDer", Convert.ToBase64String(request.CsrDer), RegistryValueKind.String);
            entry.Flush();
            root.Flush();
        });
    }

    public IReadOnlyList<EnrollmentRequest> List()
    {
        if (!OperatingSystem.IsWindows()) throw new PlatformNotSupportedException("Enrollment persistence requires Windows.");
        var result = new List<EnrollmentRequest>();
        WithExclusiveRoot(root =>
        {
            foreach (var name in root.GetSubKeyNames())
            {
                if (!Guid.TryParseExact(name, "N", out var requestId)) continue;
                using var entry = root.OpenSubKey(name, writable: false);
                if (entry is null) continue;
                var deviceText = entry.GetValue("androidDeviceId") as string;
                var csrHash = entry.GetValue("csrSha256") as string;
                var publicHash = entry.GetValue("publicKeySha256") as string;
                var stateText = entry.GetValue("state") as string;
                var csrText = entry.GetValue("csrDer") as string;
                if (!Guid.TryParseExact(deviceText, "D", out var deviceId) || deviceId == Guid.Empty ||
                    csrHash is null || publicHash is null ||
                    !IsSha256(csrHash) || !IsSha256(publicHash) ||
                    !Enum.TryParse<RequestState>(stateText, ignoreCase: false, out var state) ||
                    !long.TryParse(entry.GetValue("challengeExpiresAtUnixMs")?.ToString(), out var expires) ||
                    !long.TryParse(entry.GetValue("receivedAtUnixMs")?.ToString(), out var received) ||
                    string.IsNullOrEmpty(csrText))
                    throw new CryptographicException("Enrollment queue contains a malformed record.");

                byte[] csr;
                try { csr = Convert.FromBase64String(csrText); }
                catch (FormatException error) { throw new CryptographicException("Enrollment queue CSR is malformed.", error); }
                if (csr.Length is <= 0 or > MaximumCsrBytes ||
                    !CryptographicOperations.FixedTimeEquals(SHA256.HashData(csr), Convert.FromHexString(csrHash)))
                {
                    CryptographicOperations.ZeroMemory(csr);
                    throw new CryptographicException("Enrollment queue CSR integrity check failed.");
                }
                result.Add(new EnrollmentRequest(requestId, deviceId, csrHash, publicHash,
                    expires, received, state, csr));
            }
        });
        return result.OrderBy(item => item.ReceivedAtUnixMs).ToArray();
    }

    public sealed record IssuedCertificateRecord(
        Guid RequestId,
        string CsrSha256,
        string ClientCertificateSha256,
        string AuthoritySha256,
        long IssuedAtUnixMs,
        byte[] ClientCertificateDer,
        byte[] CertificateChainDer);

    /// <summary>
    /// Durably records the public certificate material before local approval/export.
    /// Repeating the exact write is idempotent; a different certificate for the same
    /// request is rejected so recovery can never silently replace an issued identity.
    /// </summary>
    public bool SaveIssuedCertificate(
        Guid requestId,
        string csrSha256,
        byte[] clientCertificateDer,
        byte[] certificateChainDer,
        string clientCertificateSha256,
        string authoritySha256,
        long issuedAtUnixMs)
    {
        if (requestId == Guid.Empty) throw new ArgumentException("Request ID is required.", nameof(requestId));
        ArgumentNullException.ThrowIfNull(clientCertificateDer);
        ArgumentNullException.ThrowIfNull(certificateChainDer);
        if (!IsSha256(csrSha256) || !IsSha256(clientCertificateSha256) || !IsSha256(authoritySha256) ||
            clientCertificateDer.Length is <= 0 or > 16 * 1024 ||
            certificateChainDer.Length is <= 0 or > 64 * 1024 ||
            issuedAtUnixMs < 0 ||
            !CryptographicOperations.FixedTimeEquals(
                SHA256.HashData(clientCertificateDer), Convert.FromHexString(clientCertificateSha256)))
            throw new CryptographicException("Issued certificate metadata or public DER material is invalid.");

        var saved = false;
        WithExclusiveRoot(root =>
        {
            using var entry = root.OpenSubKey(requestId.ToString("N"), writable: true);
            if (entry is null) throw new InvalidOperationException("Enrollment request does not exist.");
            if (!string.Equals(entry.GetValue("state") as string, RequestState.Pending.ToString(), StringComparison.Ordinal))
                throw new InvalidOperationException("Only a pending enrollment request can store issued certificate material.");
            if (!string.Equals(entry.GetValue("csrSha256") as string, csrSha256, StringComparison.OrdinalIgnoreCase))
                throw new CryptographicException("Issued certificate does not match the persisted CSR.");

            var existingCertificate = entry.GetValue("issuedClientCertificateDer") as string;
            var existingChain = entry.GetValue("issuedCertificateChainDer") as string;
            if (existingCertificate is not null || existingChain is not null)
            {
                if (existingCertificate is null || existingChain is null ||
                    !string.Equals(entry.GetValue("issuedClientCertificateSha256") as string, clientCertificateSha256, StringComparison.OrdinalIgnoreCase) ||
                    !string.Equals(entry.GetValue("issuedAuthoritySha256") as string, authoritySha256, StringComparison.OrdinalIgnoreCase) ||
                    !CryptographicOperations.FixedTimeEquals(
                        SHA256.HashData(Convert.FromBase64String(existingCertificate)), SHA256.HashData(clientCertificateDer)) ||
                    !CryptographicOperations.FixedTimeEquals(
                        SHA256.HashData(Convert.FromBase64String(existingChain)), SHA256.HashData(certificateChainDer)))
                    throw new CryptographicException("A different certificate is already bound to this enrollment request.");
                return;
            }

            entry.SetValue("issuedCsrSha256", csrSha256.ToUpperInvariant(), RegistryValueKind.String);
            entry.SetValue("issuedClientCertificateSha256", clientCertificateSha256.ToUpperInvariant(), RegistryValueKind.String);
            entry.SetValue("issuedAuthoritySha256", authoritySha256.ToUpperInvariant(), RegistryValueKind.String);
            entry.SetValue("issuedAtUnixMs", issuedAtUnixMs, RegistryValueKind.QWord);
            entry.SetValue("issuedClientCertificateDer", Convert.ToBase64String(clientCertificateDer), RegistryValueKind.String);
            entry.SetValue("issuedCertificateChainDer", Convert.ToBase64String(certificateChainDer), RegistryValueKind.String);
            entry.Flush();
            root.Flush();
            saved = true;
        });
        return saved;
    }

    public IssuedCertificateRecord? GetIssuedCertificate(Guid requestId)
    {
        if (requestId == Guid.Empty) throw new ArgumentException("Request ID is required.", nameof(requestId));
        IssuedCertificateRecord? result = null;
        WithExclusiveRoot(root =>
        {
            using var entry = root.OpenSubKey(requestId.ToString("N"), writable: false);
            if (entry is null) return;
            var csrHash = entry.GetValue("issuedCsrSha256") as string;
            var clientHash = entry.GetValue("issuedClientCertificateSha256") as string;
            var authorityHash = entry.GetValue("issuedAuthoritySha256") as string;
            var certificateText = entry.GetValue("issuedClientCertificateDer") as string;
            var chainText = entry.GetValue("issuedCertificateChainDer") as string;
            if (csrHash is null && clientHash is null && authorityHash is null &&
                certificateText is null && chainText is null) return;
            if (!IsSha256(csrHash) || !IsSha256(clientHash) || !IsSha256(authorityHash) ||
                !string.Equals(entry.GetValue("csrSha256") as string, csrHash, StringComparison.OrdinalIgnoreCase) ||
                !long.TryParse(entry.GetValue("issuedAtUnixMs")?.ToString(), out var issuedAt) ||
                string.IsNullOrEmpty(certificateText) || string.IsNullOrEmpty(chainText))
                throw new CryptographicException("Persisted issued certificate metadata is malformed.");
            byte[] certificateDer;
            byte[] chainDer;
            try
            {
                certificateDer = Convert.FromBase64String(certificateText);
                chainDer = Convert.FromBase64String(chainText);
            }
            catch (FormatException error)
            {
                throw new CryptographicException("Persisted issued certificate DER is malformed.", error);
            }
            var validatedCsrHash = csrHash!;
            var validatedClientHash = clientHash!;
            var validatedAuthorityHash = authorityHash!;
            if (certificateDer.Length is <= 0 or > 16 * 1024 ||
                chainDer.Length is <= 0 or > 64 * 1024 ||
                !CryptographicOperations.FixedTimeEquals(SHA256.HashData(certificateDer), Convert.FromHexString(validatedClientHash)))
            {
                CryptographicOperations.ZeroMemory(certificateDer);
                CryptographicOperations.ZeroMemory(chainDer);
                throw new CryptographicException("Persisted issued certificate integrity check failed.");
            }
            result = new IssuedCertificateRecord(
                requestId, validatedCsrHash, validatedClientHash, validatedAuthorityHash, issuedAt, certificateDer, chainDer);
        });
        return result;
    }

    public bool SetState(Guid requestId, RequestState state)
    {
        if (requestId == Guid.Empty) throw new ArgumentException("Request ID is required.", nameof(requestId));
        if (state == RequestState.Pending) throw new ArgumentException("A terminal request state cannot return to Pending.", nameof(state));
        var updated = false;
        WithExclusiveRoot(root =>
        {
            using var entry = root.OpenSubKey(requestId.ToString("N"), writable: true);
            if (entry is null) return;
            var currentText = entry.GetValue("state") as string;
            if (!Enum.TryParse<RequestState>(currentText, out var current) || current != RequestState.Pending)
                return;
            entry.SetValue("state", state.ToString(), RegistryValueKind.String);
            entry.SetValue("updatedAtUnixMs", DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), RegistryValueKind.QWord);
            entry.Flush();
            root.Flush();
            updated = true;
        });
        return updated;
    }

    private void WithExclusiveRoot(Action<RegistryKey> action)
    {
        using var mutex = new Mutex(false, MutexName);
        var acquired = false;
        try
        {
            try { acquired = mutex.WaitOne(TimeSpan.FromSeconds(10)); }
            catch (AbandonedMutexException) { acquired = true; }
            if (!acquired) throw new TimeoutException("Enrollment request store is busy; refusing the operation.");
            using var root = OpenWritableRoot();
            action(root);
        }
        finally { if (acquired) mutex.ReleaseMutex(); }
    }

    private RegistryKey OpenWritableRoot()
    {
        var security = new RegistrySecurity();
        security.SetAccessRuleProtection(isProtected: true, preserveInheritance: false);
        security.AddAccessRule(new RegistryAccessRule(
            new SecurityIdentifier(WellKnownSidType.LocalSystemSid, null),
            RegistryRights.FullControl, AccessControlType.Allow));
        security.AddAccessRule(new RegistryAccessRule(
            new SecurityIdentifier(WellKnownSidType.BuiltinAdministratorsSid, null),
            RegistryRights.FullControl, AccessControlType.Allow));
        var key = Registry.LocalMachine.CreateSubKey(
            registryPath, RegistryKeyPermissionCheck.ReadWriteSubTree, RegistryOptions.None, security)
            ?? throw new InvalidOperationException("Could not open the machine enrollment request store.");
        key.SetAccessControl(security);
        return key;
    }

    private static bool IsSha256(string? value)
    {
        if (value is null || value.Length != 64) return false;
        try { return Convert.FromHexString(value).Length == 32; }
        catch (FormatException) { return false; }
    }
}
