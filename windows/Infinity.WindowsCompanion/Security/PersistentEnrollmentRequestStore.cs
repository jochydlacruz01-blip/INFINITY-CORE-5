using System.Security.AccessControl;
using System.Security.Cryptography;
using System.Security.Principal;
using System.Runtime.Versioning;
using Microsoft.Win32;

namespace Infinity.WindowsCompanion.Security;

public sealed class EnrollmentRequestConflictException(string message) : CryptographicException(message);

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
            foreach (var existingName in root.GetSubKeyNames())
            {
                using var existing = root.OpenSubKey(existingName, writable: false);
                if (existing is null) continue;
                var existingDeviceId = existing.GetValue("androidDeviceId") as string;
                var existingState = existing.GetValue("state") as string;
                if (string.Equals(existingName, request.RequestId.ToString("N"), StringComparison.OrdinalIgnoreCase) ||
                    (string.Equals(existingDeviceId, request.AndroidDeviceId.ToString("D"), StringComparison.OrdinalIgnoreCase) &&
                     string.Equals(existingState, RequestState.Pending.ToString(), StringComparison.Ordinal)))
                    throw new EnrollmentRequestConflictException("This Android device already has a pending enrollment request.");
            }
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

    public sealed record CertificateIssuanceIntent(
        Guid RequestId,
        string CsrSha256,
        string AuthoritySha256,
        string SerialNumberHex,
        long NotBeforeUnixMs,
        long NotAfterUnixMs,
        long CreatedAtUnixMs);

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
        ValidateIssuedMaterial(clientCertificateDer, certificateChainDer,
            clientCertificateSha256, authoritySha256, issuedAtUnixMs);
        if (!IsSha256(csrSha256)) throw new CryptographicException("CSR hash is invalid.");

        var saved = false;
        WithExclusiveRoot(root =>
        {
            using var entry = root.OpenSubKey(requestId.ToString("N"), writable: true);
            if (entry is null) throw new InvalidOperationException("Enrollment request does not exist.");
            if (!string.Equals(entry.GetValue("state") as string, RequestState.Pending.ToString(), StringComparison.Ordinal))
                throw new InvalidOperationException("Only a pending enrollment request can store issued certificate material.");
            if (!string.Equals(entry.GetValue("csrSha256") as string, csrSha256, StringComparison.OrdinalIgnoreCase))
                throw new CryptographicException("Issued certificate does not match the persisted CSR.");

            if (entry.GetValue("issuedClientCertificateDer") is string ||
                entry.GetValue("issuedCertificateChainDer") is string)
            {
                var existing = ReadIssuedCertificateFromEntry(entry, requestId);
                try
                {
                    if (!string.Equals(existing.ClientCertificateSha256, clientCertificateSha256, StringComparison.OrdinalIgnoreCase) ||
                        !string.Equals(existing.AuthoritySha256, authoritySha256, StringComparison.OrdinalIgnoreCase) ||
                        !string.Equals(existing.CsrSha256, csrSha256, StringComparison.OrdinalIgnoreCase) ||
                        !CryptographicOperations.FixedTimeEquals(SHA256.HashData(existing.ClientCertificateDer), SHA256.HashData(clientCertificateDer)) ||
                        !CryptographicOperations.FixedTimeEquals(SHA256.HashData(existing.CertificateChainDer), SHA256.HashData(certificateChainDer)))
                        throw new CryptographicException("A different certificate is already bound to this enrollment request.");
                }
                finally
                {
                    CryptographicOperations.ZeroMemory(existing.ClientCertificateDer);
                    CryptographicOperations.ZeroMemory(existing.CertificateChainDer);
                }
                return;
            }

            entry.SetValue("issuedCsrSha256", csrSha256.ToUpperInvariant(), RegistryValueKind.String);
            entry.SetValue("issuedClientCertificateSha256", clientCertificateSha256.ToUpperInvariant(), RegistryValueKind.String);
            entry.SetValue("issuedAuthoritySha256", authoritySha256.ToUpperInvariant(), RegistryValueKind.String);
            entry.SetValue("issuedCertificateChainSha256", Convert.ToHexString(SHA256.HashData(certificateChainDer)), RegistryValueKind.String);
            entry.SetValue("issuedAtUnixMs", issuedAtUnixMs, RegistryValueKind.QWord);
            entry.SetValue("issuedClientCertificateDer", Convert.ToBase64String(clientCertificateDer), RegistryValueKind.String);
            entry.SetValue("issuedCertificateChainDer", Convert.ToBase64String(certificateChainDer), RegistryValueKind.String);
            entry.Flush();
            root.Flush();
            saved = true;
        });
        return saved;
    }

    /// <summary>
    /// Serializes certificate creation and persistence under the machine-wide enrollment mutex.
    /// The only certificate that can be approved is the one committed to this request's durable slot.
    /// A process crash before that commit can leave an unapproved CA-issued orphan, but it cannot
    /// authorize it or replace a previously persisted identity on retry.
    /// </summary>
    public IssuedCertificateRecord GetOrCreateIssuedCertificate(
        Guid requestId,
        string expectedCsrSha256,
        Func<ReadOnlyMemory<byte>, IssuedCertificateRecord> issue)
    {
        if (requestId == Guid.Empty) throw new ArgumentException("Request ID is required.", nameof(requestId));
        if (!IsSha256(expectedCsrSha256)) throw new CryptographicException("Expected CSR hash is invalid.");
        ArgumentNullException.ThrowIfNull(issue);
        IssuedCertificateRecord? result = null;
        WithExclusiveRoot(root =>
        {
            using var entry = root.OpenSubKey(requestId.ToString("N"), writable: true);
            if (entry is null) throw new InvalidOperationException("Enrollment request does not exist.");
            if (!string.Equals(entry.GetValue("state") as string, RequestState.Pending.ToString(), StringComparison.Ordinal))
                throw new InvalidOperationException("Only a pending enrollment request can issue or recover a certificate.");
            if (!string.Equals(entry.GetValue("csrSha256") as string, expectedCsrSha256, StringComparison.OrdinalIgnoreCase))
                throw new CryptographicException("The selected request no longer matches its persisted CSR hash.");

            if (entry.GetValue("issuedClientCertificateDer") is string ||
                entry.GetValue("issuedCertificateChainDer") is string)
            {
                result = ReadIssuedCertificateFromEntry(entry, requestId);
                return;
            }

            var csrText = entry.GetValue("csrDer") as string
                ?? throw new CryptographicException("Persisted enrollment CSR is missing.");
            byte[] csr;
            try { csr = Convert.FromBase64String(csrText); }
            catch (FormatException error) { throw new CryptographicException("Persisted enrollment CSR is malformed.", error); }
            try
            {
                if (csr.Length is <= 0 or > MaximumCsrBytes ||
                    !CryptographicOperations.FixedTimeEquals(SHA256.HashData(csr), Convert.FromHexString(expectedCsrSha256)))
                    throw new CryptographicException("Persisted enrollment CSR failed its integrity check.");

                var issued = issue(csr);
                var keepIssuedBuffers = false;
                try
                {
                    if (issued.RequestId != requestId ||
                        !string.Equals(issued.CsrSha256, expectedCsrSha256, StringComparison.OrdinalIgnoreCase))
                        throw new CryptographicException("Issuer returned a certificate bound to a different enrollment request.");
                    ValidateIssuedMaterial(issued.ClientCertificateDer, issued.CertificateChainDer,
                        issued.ClientCertificateSha256, issued.AuthoritySha256, issued.IssuedAtUnixMs);

                    entry.SetValue("issuedCsrSha256", issued.CsrSha256.ToUpperInvariant(), RegistryValueKind.String);
                    entry.SetValue("issuedClientCertificateSha256", issued.ClientCertificateSha256.ToUpperInvariant(), RegistryValueKind.String);
                    entry.SetValue("issuedAuthoritySha256", issued.AuthoritySha256.ToUpperInvariant(), RegistryValueKind.String);
                    entry.SetValue("issuedCertificateChainSha256", Convert.ToHexString(SHA256.HashData(issued.CertificateChainDer)), RegistryValueKind.String);
                    entry.SetValue("issuedAtUnixMs", issued.IssuedAtUnixMs, RegistryValueKind.QWord);
                    entry.SetValue("issuedClientCertificateDer", Convert.ToBase64String(issued.ClientCertificateDer), RegistryValueKind.String);
                    entry.SetValue("issuedCertificateChainDer", Convert.ToBase64String(issued.CertificateChainDer), RegistryValueKind.String);
                    entry.Flush();
                    root.Flush();
                    result = issued;
                    keepIssuedBuffers = true;
                }
                finally
                {
                    if (!keepIssuedBuffers)
                    {
                        CryptographicOperations.ZeroMemory(issued.ClientCertificateDer);
                        CryptographicOperations.ZeroMemory(issued.CertificateChainDer);
                    }
                }
            }
            finally { CryptographicOperations.ZeroMemory(csr); }
        });
        return result ?? throw new CryptographicException("The issued certificate could not be persisted or recovered.");
    }

    /// <summary>
    /// Creates and durably flushes the immutable inputs needed to reproduce an RSA-PKCS#1-v1.5
    /// client certificate byte-for-byte after a process interruption. The authority key and CSR
    /// are pinned by hash; serial and validity bounds are written before the signing callback runs.
    /// </summary>
    public IssuedCertificateRecord GetOrCreateIssuedCertificateWithIntent(
        Guid requestId,
        string expectedCsrSha256,
        string expectedAuthoritySha256,
        Func<ReadOnlyMemory<byte>, CertificateIssuanceIntent, IssuedCertificateRecord> issue)
    {
        if (requestId == Guid.Empty) throw new ArgumentException("Request ID is required.", nameof(requestId));
        if (!IsSha256(expectedCsrSha256) || !IsSha256(expectedAuthoritySha256))
            throw new CryptographicException("CSR or authority SHA-256 is invalid.");
        ArgumentNullException.ThrowIfNull(issue);
        IssuedCertificateRecord? result = null;
        WithExclusiveRoot(root =>
        {
            using var entry = root.OpenSubKey(requestId.ToString("N"), writable: true);
            if (entry is null) throw new InvalidOperationException("Enrollment request does not exist.");
            if (!string.Equals(entry.GetValue("state") as string, RequestState.Pending.ToString(), StringComparison.Ordinal))
                throw new InvalidOperationException("Only a pending enrollment request can issue or recover a certificate.");
            if (!string.Equals(entry.GetValue("csrSha256") as string, expectedCsrSha256, StringComparison.OrdinalIgnoreCase))
                throw new CryptographicException("The selected request no longer matches its persisted CSR hash.");

            var hasIssuedMaterial =
                entry.GetValue("issuedClientCertificateDer") is not null ||
                entry.GetValue("issuedCertificateChainDer") is not null ||
                entry.GetValue("issuedClientCertificateSha256") is not null ||
                entry.GetValue("issuedCertificateChainSha256") is not null;
            if (HasRegistryFlag(entry, "issuedCertificateCommitted"))
            {
                result = ReadIssuedCertificateFromEntry(entry, requestId);
                EnsureExpectedAuthority(result, expectedAuthoritySha256);
                return;
            }

            if (HasRegistryFlag(entry, "issuedCertificateWriteStarted"))
            {
                // The write-start marker is flushed before any certificate fields. Without the
                // commit marker, a crash may have left partial DER/metadata; deterministic RSA
                // issuance reconstructs the same bytes from the already-committed intent.
                ClearIssuedCertificateWrite(entry);
                entry.Flush();
            }
            else if (hasIssuedMaterial)
            {
                // Upgrade a complete legacy certificate written before commit markers existed.
                // An incomplete legacy record is ambiguous and fails closed rather than replacing it.
                result = ReadIssuedCertificateFromEntry(entry, requestId);
                EnsureExpectedAuthority(result, expectedAuthoritySha256);
                entry.SetValue("issuedCertificateCommitted", 1, RegistryValueKind.DWord);
                entry.Flush();
                root.Flush();
                return;
            }

            var csrText = entry.GetValue("csrDer") as string
                ?? throw new CryptographicException("Persisted enrollment CSR is missing.");
            byte[] csr;
            try { csr = Convert.FromBase64String(csrText); }
            catch (FormatException error) { throw new CryptographicException("Persisted enrollment CSR is malformed.", error); }
            try
            {
                if (csr.Length is <= 0 or > MaximumCsrBytes ||
                    !CryptographicOperations.FixedTimeEquals(SHA256.HashData(csr), Convert.FromHexString(expectedCsrSha256)))
                    throw new CryptographicException("Persisted enrollment CSR failed its integrity check.");

                var intent = ReadOrCreateIssuanceIntent(entry, requestId, expectedCsrSha256, expectedAuthoritySha256);
                var issued = issue(csr, intent);
                var keepIssuedBuffers = false;
                try
                {
                    if (issued.RequestId != requestId ||
                        !string.Equals(issued.CsrSha256, expectedCsrSha256, StringComparison.OrdinalIgnoreCase) ||
                        !string.Equals(issued.AuthoritySha256, intent.AuthoritySha256, StringComparison.OrdinalIgnoreCase) ||
                        issued.IssuedAtUnixMs != intent.CreatedAtUnixMs)
                        throw new CryptographicException("Issuer returned a certificate that does not match its durable issuance intent.");
                    ValidateIssuedMaterial(issued.ClientCertificateDer, issued.CertificateChainDer,
                        issued.ClientCertificateSha256, issued.AuthoritySha256, issued.IssuedAtUnixMs);

                    entry.SetValue("issuedCertificateWriteStarted", 1, RegistryValueKind.DWord);
                    entry.Flush();
                    entry.SetValue("issuedCsrSha256", issued.CsrSha256.ToUpperInvariant(), RegistryValueKind.String);
                    entry.SetValue("issuedClientCertificateSha256", issued.ClientCertificateSha256.ToUpperInvariant(), RegistryValueKind.String);
                    entry.SetValue("issuedAuthoritySha256", issued.AuthoritySha256.ToUpperInvariant(), RegistryValueKind.String);
                    entry.SetValue("issuedCertificateChainSha256", Convert.ToHexString(SHA256.HashData(issued.CertificateChainDer)), RegistryValueKind.String);
                    entry.SetValue("issuedAtUnixMs", issued.IssuedAtUnixMs, RegistryValueKind.QWord);
                    entry.SetValue("issuedClientCertificateDer", Convert.ToBase64String(issued.ClientCertificateDer), RegistryValueKind.String);
                    entry.SetValue("issuedCertificateChainDer", Convert.ToBase64String(issued.CertificateChainDer), RegistryValueKind.String);
                    entry.Flush();
                    entry.SetValue("issuedCertificateCommitted", 1, RegistryValueKind.DWord);
                    entry.Flush();
                    root.Flush();
                    result = issued;
                    keepIssuedBuffers = true;
                }
                finally
                {
                    if (!keepIssuedBuffers)
                    {
                        CryptographicOperations.ZeroMemory(issued.ClientCertificateDer);
                        CryptographicOperations.ZeroMemory(issued.CertificateChainDer);
                    }
                }
            }
            finally { CryptographicOperations.ZeroMemory(csr); }
        });
        return result ?? throw new CryptographicException("The issued certificate could not be persisted or recovered.");
    }

    private static void EnsureExpectedAuthority(IssuedCertificateRecord issued, string expectedAuthoritySha256)
    {
        if (string.Equals(issued.AuthoritySha256, expectedAuthoritySha256, StringComparison.OrdinalIgnoreCase))
            return;
        CryptographicOperations.ZeroMemory(issued.ClientCertificateDer);
        CryptographicOperations.ZeroMemory(issued.CertificateChainDer);
        throw new CryptographicException("Persisted certificate belongs to a different enrollment authority.");
    }

    private static CertificateIssuanceIntent ReadOrCreateIssuanceIntent(
        RegistryKey entry, Guid requestId, string csrSha256, string authoritySha256)
    {
        var serialText = entry.GetValue("issuanceIntentSerialNumberHex") as string;
        var intentCsr = entry.GetValue("issuanceIntentCsrSha256") as string;
        var intentAuthority = entry.GetValue("issuanceIntentAuthoritySha256") as string;
        var notBefore = entry.GetValue("issuanceIntentNotBeforeUnixMs") is long before ? before : -1;
        var notAfter = entry.GetValue("issuanceIntentNotAfterUnixMs") is long after ? after : -1;
        var createdAt = entry.GetValue("issuanceIntentCreatedAtUnixMs") is long created ? created : -1;
        var committed = HasRegistryFlag(entry, "issuanceIntentCommitted");
        var hasAnyIntent = serialText is not null || intentCsr is not null || intentAuthority is not null ||
                           notBefore >= 0 || notAfter >= 0 || createdAt >= 0 ||
                           HasRegistryFlag(entry, "issuanceIntentWriteStarted") || committed;

        if (hasAnyIntent && !committed)
        {
            // No signing callback is entered until the commit marker has been flushed. Any
            // uncommitted fields therefore represent an interrupted intent write, not a signed cert.
            ClearIssuanceIntent(entry);
            entry.Flush();
            serialText = null;
            intentCsr = null;
            intentAuthority = null;
            notBefore = -1;
            notAfter = -1;
            createdAt = -1;
            hasAnyIntent = false;
        }

        if (committed)
        {
            if (serialText is null || !string.Equals(intentCsr, csrSha256, StringComparison.OrdinalIgnoreCase) ||
                !string.Equals(intentAuthority, authoritySha256, StringComparison.OrdinalIgnoreCase) ||
                notBefore < 0 || notAfter <= notBefore || createdAt < 0)
                throw new CryptographicException("Committed certificate issuance intent is incomplete or bound to different inputs.");
            byte[] serial;
            try { serial = Convert.FromHexString(serialText); }
            catch (FormatException error) { throw new CryptographicException("Persisted certificate serial is malformed.", error); }
            try
            {
                if (serial.Length != 16 || (serial[0] & 0x80) != 0 || serial.All(value => value == 0))
                    throw new CryptographicException("Persisted certificate serial is invalid.");
            }
            finally { CryptographicOperations.ZeroMemory(serial); }
            return new CertificateIssuanceIntent(requestId, csrSha256.ToUpperInvariant(),
                authoritySha256.ToUpperInvariant(), serialText.ToUpperInvariant(), notBefore, notAfter, createdAt);
        }

        var serialNumber = RandomNumberGenerator.GetBytes(16);
        serialNumber[0] &= 0x7F;
        if (serialNumber.All(value => value == 0)) serialNumber[^1] = 1;
        var now = DateTimeOffset.UtcNow;
        var intent = new CertificateIssuanceIntent(requestId, csrSha256.ToUpperInvariant(),
            authoritySha256.ToUpperInvariant(), Convert.ToHexString(serialNumber),
            now.AddMinutes(-2).ToUnixTimeMilliseconds(), now.AddDays(90).ToUnixTimeMilliseconds(),
            now.ToUnixTimeMilliseconds());
        CryptographicOperations.ZeroMemory(serialNumber);

        entry.SetValue("issuanceIntentWriteStarted", 1, RegistryValueKind.DWord);
        entry.Flush();
        entry.SetValue("issuanceIntentCsrSha256", intent.CsrSha256, RegistryValueKind.String);
        entry.SetValue("issuanceIntentAuthoritySha256", intent.AuthoritySha256, RegistryValueKind.String);
        entry.SetValue("issuanceIntentSerialNumberHex", intent.SerialNumberHex, RegistryValueKind.String);
        entry.SetValue("issuanceIntentNotBeforeUnixMs", intent.NotBeforeUnixMs, RegistryValueKind.QWord);
        entry.SetValue("issuanceIntentNotAfterUnixMs", intent.NotAfterUnixMs, RegistryValueKind.QWord);
        entry.SetValue("issuanceIntentCreatedAtUnixMs", intent.CreatedAtUnixMs, RegistryValueKind.QWord);
        entry.Flush();
        entry.SetValue("issuanceIntentCommitted", 1, RegistryValueKind.DWord);
        entry.Flush();
        return intent;
    }

    private static bool HasRegistryFlag(RegistryKey entry, string name) =>
        entry.GetValue(name) is int value && value == 1;

    private static void ClearIssuanceIntent(RegistryKey entry)
    {
        foreach (var name in new[]
        {
            "issuanceIntentWriteStarted", "issuanceIntentCommitted",
            "issuanceIntentCsrSha256", "issuanceIntentAuthoritySha256",
            "issuanceIntentSerialNumberHex", "issuanceIntentNotBeforeUnixMs",
            "issuanceIntentNotAfterUnixMs", "issuanceIntentCreatedAtUnixMs"
        })
            entry.DeleteValue(name, throwOnMissingValue: false);
    }

    private static void ClearIssuedCertificateWrite(RegistryKey entry)
    {
        foreach (var name in new[]
        {
            "issuedCertificateWriteStarted", "issuedCertificateCommitted",
            "issuedCsrSha256", "issuedClientCertificateSha256", "issuedAuthoritySha256",
            "issuedCertificateChainSha256", "issuedAtUnixMs",
            "issuedClientCertificateDer", "issuedCertificateChainDer"
        })
            entry.DeleteValue(name, throwOnMissingValue: false);
    }

    public bool HasIssuedCertificate(Guid requestId)
    {
        if (requestId == Guid.Empty) throw new ArgumentException("Request ID is required.", nameof(requestId));
        var found = false;
        WithExclusiveRoot(root =>
        {
            using var entry = root.OpenSubKey(requestId.ToString("N"), writable: false);
            found = entry?.GetValue("issuedClientCertificateDer") is string &&
                    entry.GetValue("issuedCertificateChainDer") is string;
        });
        return found;
    }

    private static void ValidateIssuedMaterial(
        byte[] certificateDer, byte[] chainDer, string certificateHash, string authorityHash, long issuedAtUnixMs)
    {
        if (!IsSha256(certificateHash) || !IsSha256(authorityHash) ||
            certificateDer.Length is <= 0 or > 16 * 1024 ||
            chainDer.Length is <= 0 or > 64 * 1024 || issuedAtUnixMs < 0 ||
            !CryptographicOperations.FixedTimeEquals(SHA256.HashData(certificateDer), Convert.FromHexString(certificateHash)))
            throw new CryptographicException("Issued certificate metadata or public DER material is invalid.");
    }

    private static IssuedCertificateRecord ReadIssuedCertificateFromEntry(RegistryKey entry, Guid requestId)
    {
        var csrHash = entry.GetValue("issuedCsrSha256") as string;
        var clientHash = entry.GetValue("issuedClientCertificateSha256") as string;
        var authorityHash = entry.GetValue("issuedAuthoritySha256") as string;
        var certificateText = entry.GetValue("issuedClientCertificateDer") as string;
        var chainText = entry.GetValue("issuedCertificateChainDer") as string;
        if (!IsSha256(csrHash) || !IsSha256(clientHash) || !IsSha256(authorityHash) ||
            !string.Equals(entry.GetValue("csrSha256") as string, csrHash, StringComparison.OrdinalIgnoreCase) ||
            !long.TryParse(entry.GetValue("issuedAtUnixMs")?.ToString(), out var issuedAt) ||
            string.IsNullOrEmpty(certificateText) || string.IsNullOrEmpty(chainText))
            throw new CryptographicException("Persisted issued certificate metadata is malformed.");

        byte[] certificateDer;
        byte[] chainDer;
        try { certificateDer = Convert.FromBase64String(certificateText); }
        catch (FormatException error) { throw new CryptographicException("Persisted issued certificate DER is malformed.", error); }
        try { chainDer = Convert.FromBase64String(chainText); }
        catch (FormatException error)
        {
            CryptographicOperations.ZeroMemory(certificateDer);
            throw new CryptographicException("Persisted issued certificate chain is malformed.", error);
        }

        try
        {
            ValidateIssuedMaterial(certificateDer, chainDer, clientHash!, authorityHash!, issuedAt);
            var actualChainHash = Convert.ToHexString(SHA256.HashData(chainDer));
            var storedChainHash = entry.GetValue("issuedCertificateChainSha256") as string;
            if (storedChainHash is null)
            {
                // Upgrade older durable records without changing their certificate identity.
                entry.SetValue("issuedCertificateChainSha256", actualChainHash, RegistryValueKind.String);
                entry.Flush();
            }
            else if (!IsSha256(storedChainHash) ||
                     !CryptographicOperations.FixedTimeEquals(Convert.FromHexString(storedChainHash), Convert.FromHexString(actualChainHash)))
                throw new CryptographicException("Persisted certificate-chain integrity check failed.");

            return new IssuedCertificateRecord(requestId, csrHash!, clientHash!, authorityHash!,
                issuedAt, certificateDer, chainDer);
        }
        catch
        {
            CryptographicOperations.ZeroMemory(certificateDer);
            CryptographicOperations.ZeroMemory(chainDer);
            throw;
        }
    }

    public IssuedCertificateRecord? GetIssuedCertificate(Guid requestId)
    {
        if (requestId == Guid.Empty) throw new ArgumentException("Request ID is required.", nameof(requestId));
        IssuedCertificateRecord? result = null;
        WithExclusiveRoot(root =>
        {
            using var entry = root.OpenSubKey(requestId.ToString("N"), writable: true);
            if (entry is null) return;
            if (entry.GetValue("issuedClientCertificateDer") is null &&
                entry.GetValue("issuedCertificateChainDer") is null &&
                entry.GetValue("issuedClientCertificateSha256") is null) return;
            result = ReadIssuedCertificateFromEntry(entry, requestId);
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
            if (state == RequestState.Approved)
            {
                // A request without any issued-certificate material cannot be approved.
                // Partial or malformed material still fails closed in the integrity reader.
                var hasIssuedMaterial =
                    entry.GetValue("issuedClientCertificateDer") is not null ||
                    entry.GetValue("issuedCertificateChainDer") is not null ||
                    entry.GetValue("issuedClientCertificateSha256") is not null ||
                    entry.GetValue("issuedCertificateChainSha256") is not null;
                if (!hasIssuedMaterial) return;

                var issued = ReadIssuedCertificateFromEntry(entry, requestId);
                CryptographicOperations.ZeroMemory(issued.ClientCertificateDer);
                CryptographicOperations.ZeroMemory(issued.CertificateChainDer);
            }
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
