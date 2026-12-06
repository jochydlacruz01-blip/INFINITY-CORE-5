using System.Runtime.Versioning;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Security.Principal;

namespace Infinity.WindowsCompanion.Security;

/// <summary>
/// Local-console enrollment CA. Its signing key is imported as a non-exportable machine key
/// in the Windows LocalMachine\My certificate store. No network enrollment endpoint exists.
/// </summary>
[SupportedOSPlatform("windows")]
public sealed class LocalEnrollmentCertificateAuthority
{
    private const string AuthoritySubject = "CN=INFINITY CONNECT Local Enrollment CA";
    private const string PairingKeyName = "INFINITY-Connect-Pairing-ECDSA-CA-v1";
    private const string ClientAuthenticationOid = "1.3.6.1.5.5.7.3.2";
    private const int MaximumCsrBytes = 16 * 1024;
    private static readonly TimeSpan ClientCertificateLifetime = TimeSpan.FromDays(90);

    public static string Initialize()
    {
        EnsureElevatedAdministrator();
        using var store = OpenMachinePersonalStore(OpenFlags.ReadWrite);
        var existing = FindAuthorityCertificates(store);
        if (existing.Count > 1)
        {
            foreach (var certificate in existing) certificate.Dispose();
            throw new InvalidOperationException("Multiple INFINITY enrollment authorities exist; refusing ambiguous signing.");
        }
        if (existing.Count == 1)
        {
            using var authority = existing[0];
            ValidateAuthority(authority, requirePrivateKey: true);
            return authority.Thumbprint ?? throw new InvalidOperationException("The enrollment CA has no thumbprint.");
        }

        using var newAuthority = CreateMachineAuthorityCertificate(AuthoritySubject, PairingKeyName);
        store.Add(newAuthority);
        return newAuthority.Thumbprint
            ?? throw new InvalidOperationException("The enrollment CA thumbprint could not be read.");
    }

    /// <summary>Validates a device certificate using PKIX against the local enrollment CA.</summary>
    public static bool ValidateClientCertificateChain(X509Certificate2 clientCertificate)
    {
        ArgumentNullException.ThrowIfNull(clientCertificate);
        try
        {
            using var pairingAuthority = LoadAuthorityPublicCertificate();
            if (CertificatePinning.ValidatePkixChain(clientCertificate, pairingAuthority, ClientAuthenticationOid))
                return true;
        }
        catch (CryptographicException) { }
        catch (InvalidOperationException) { }

        try
        {
            using var clientAuthority = new X509Certificate2(LocalEnrollmentRsaCertificateAuthority.ExportAuthorityCertificate());
            return CertificatePinning.ValidatePkixChain(clientCertificate, clientAuthority, ClientAuthenticationOid);
        }
        catch (CryptographicException) { return false; }
        catch (InvalidOperationException) { return false; }
        catch (UnauthorizedAccessException) { return false; }
        catch (System.Security.SecurityException) { return false; }
    }

    public static byte[] ExportAuthorityCertificate()
    {
        using var authority = LoadAuthority();
        return authority.Export(X509ContentType.Cert);
    }

    /// <summary>Creates a short-lived challenge signed by the machine-stored CA key.</summary>
    public static (PairingChallengeV1.Challenge Challenge, byte[] CaCertificateDer) CreatePairingChallenge(
        Guid companionDeviceId,
        long? issuedAtUnixMs = null)
    {
        EnsureElevatedAdministrator();
        if (companionDeviceId == Guid.Empty)
            throw new ArgumentException("Companion device ID must be a non-empty UUID.", nameof(companionDeviceId));
        using var authority = LoadAuthority();
        ValidateAuthority(authority, requirePrivateKey: true);
        var caDer = authority.Export(X509ContentType.Cert);
        using var signingKey = authority.GetECDsaPrivateKey()
            ?? throw new CryptographicException("The local enrollment CA signing key is unavailable.");
        var challenge = PairingChallengeV1.Create(
            signingKey,
            companionDeviceId,
            caDer,
            issuedAtUnixMs ?? DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
        return (challenge, caDer);
    }

    /// <summary>
    /// Creates a locator signed by the same local CA and cryptographically bound to a live V1 challenge.
    /// The Tailscale DNS name is only a locator; the TLS certificate pin and client certificate remain
    /// the authentication identities. No secret or private key is encoded in the descriptor.
    /// </summary>
    /// <summary>Creates a V3 locator signed by the existing ECDSA pairing root and pinning the independent RSA client CA.</summary>
    public static byte[] CreatePairingConnectionDescriptorV3(
        PairingChallengeV1.Challenge challenge,
        string tailscaleDnsName,
        int port,
        X509Certificate2 serverCertificate)
    {
        EnsureElevatedAdministrator();
        ArgumentNullException.ThrowIfNull(challenge);
        ArgumentNullException.ThrowIfNull(serverCertificate);
        using var authority = LoadAuthority();
        ValidateAuthority(authority, requirePrivateKey: true);
        using var authorityPublicKey = authority.GetECDsaPublicKey()
            ?? throw new CryptographicException("The local pairing CA public key is unavailable.");
        var authorityDer = authority.Export(X509ContentType.Cert);
        var now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        if (!Guid.TryParseExact(challenge.CompanionDeviceId, "D", out var companionId) ||
            !PairingChallengeV1.Verify(challenge, authorityPublicKey, authorityDer, companionId, now))
            throw new CryptographicException("The pairing challenge is invalid, expired or not signed by this local ECDSA CA.");
        if (!CertificatePinning.IsUsableServerCertificate(serverCertificate))
            throw new CryptographicException("The configured TLS server certificate is invalid or lacks server-authentication usage.");
        var normalizedHost = PairingConnectionDescriptorV3.NormalizeDnsHost(tailscaleDnsName)
            ?? throw new CryptographicException("A valid Tailscale MagicDNS hostname ending in .ts.net is required.");
        var clientAuthorityPin = LocalEnrollmentRsaCertificateAuthority.GetAuthoritySha256();
        using var signingKey = authority.GetECDsaPrivateKey()
            ?? throw new CryptographicException("The local pairing CA signing key is unavailable.");
        return PairingConnectionDescriptorV3.Create(
            signingKey, challenge, normalizedHost, port,
            CertificatePinning.ComputeSha256Pin(serverCertificate), clientAuthorityPin);
    }

    public static byte[] CreatePairingConnectionDescriptor(
        PairingChallengeV1.Challenge challenge,
        string tailscaleDnsName,
        int port,
        X509Certificate2 serverCertificate)
    {
        EnsureElevatedAdministrator();
        ArgumentNullException.ThrowIfNull(challenge);
        ArgumentNullException.ThrowIfNull(serverCertificate);
        using var authority = LoadAuthority();
        ValidateAuthority(authority, requirePrivateKey: true);
        using var authorityPublicKey = authority.GetECDsaPublicKey()
            ?? throw new CryptographicException("The local enrollment CA public key is unavailable.");
        var authorityDer = authority.Export(X509ContentType.Cert);
        var now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        if (!Guid.TryParseExact(challenge.CompanionDeviceId, "D", out var companionId) ||
            !PairingChallengeV1.Verify(challenge, authorityPublicKey, authorityDer, companionId, now))
            throw new CryptographicException("The pairing challenge is invalid, expired or not signed by this local CA.");
        if (!CertificatePinning.IsUsableServerCertificate(serverCertificate))
            throw new CryptographicException("The configured TLS server certificate is invalid or lacks server-authentication usage.");
        var normalizedHost = PairingConnectionDescriptorV2.NormalizeDnsHost(tailscaleDnsName)
            ?? throw new CryptographicException("A valid Tailscale MagicDNS hostname ending in .ts.net is required.");
        using var signingKey = authority.GetECDsaPrivateKey()
            ?? throw new CryptographicException("The local enrollment CA signing key is unavailable.");
        return PairingConnectionDescriptorV2.Create(
            signingKey,
            challenge,
            normalizedHost,
            port,
            CertificatePinning.ComputeSha256Pin(serverCertificate));
    }

    public static IssuedClientCertificate IssueClientCertificate(
        ReadOnlyMemory<byte> encodedCsr,
        string deviceId)
    {
        EnsureElevatedAdministrator();
        if (deviceId.Length is < 1 or > 64 || deviceId.Any(character =>
            !(character is >= 'A' and <= 'Z' or >= 'a' and <= 'z' or >= '0' and <= '9' or '.' or '_' or '-')))
            throw new ArgumentException("Device ID must contain 1-64 ASCII letters, digits, dot, underscore or dash.", nameof(deviceId));
        if (encodedCsr.IsEmpty || encodedCsr.Length > MaximumCsrBytes)
            throw new CryptographicException("The CSR is empty or exceeds 16 KiB.");

        using var validated = CertificateSigningRequestValidator.Validate(encodedCsr);
        var expectedSubject = $"CN={deviceId}";
        if (!string.Equals(validated.Subject.Name, expectedSubject, StringComparison.Ordinal))
            throw new CryptographicException("CSR subject does not match the locally confirmed device ID.");

        using var authority = LoadAuthority();
        ValidateAuthority(authority, requirePrivateKey: true);
        using var authorityKey = authority.GetECDsaPrivateKey()
            ?? throw new CryptographicException("The enrollment CA private key is unavailable.");

        var request = new CertificateRequest(
            validated.Subject,
            validated.PublicKey,
            HashAlgorithmName.SHA256);
        request.CertificateExtensions.Add(new X509BasicConstraintsExtension(false, false, 0, critical: true));
        request.CertificateExtensions.Add(new X509KeyUsageExtension(
            X509KeyUsageFlags.DigitalSignature, critical: true));
        request.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(
            new OidCollection { new Oid(ClientAuthenticationOid) }, critical: true));
        request.CertificateExtensions.Add(new X509SubjectKeyIdentifierExtension(request.PublicKey, critical: false));

        var serialNumber = RandomNumberGenerator.GetBytes(16);
        serialNumber[0] &= 0x7F;
        if (serialNumber.All(value => value == 0)) serialNumber[^1] = 1;

        var now = DateTimeOffset.UtcNow;
        using var issued = request.Create(
            authority,
            now.AddMinutes(-2),
            now.Add(ClientCertificateLifetime),
            serialNumber);

        var chain = new byte[issued.RawData.Length + authority.RawData.Length];
        Buffer.BlockCopy(issued.RawData, 0, chain, 0, issued.RawData.Length);
        Buffer.BlockCopy(authority.RawData, 0, chain, issued.RawData.Length, authority.RawData.Length);

        return new IssuedClientCertificate(
            issued.Export(X509ContentType.Cert),
            chain,
            CertificatePinning.ComputeSha256Pin(issued),
            CertificatePinning.ComputeSha256Pin(authority));
    }

    private static X509Certificate2 LoadAuthorityPublicCertificate()
    {
        using var store = OpenMachinePersonalStore(OpenFlags.ReadOnly);
        var matches = FindAuthorityCertificates(store);
        if (matches.Count != 1)
        {
            foreach (var certificate in matches) certificate.Dispose();
            throw new InvalidOperationException("INFINITY enrollment CA is not initialized or is ambiguous.");
        }
        try
        {
            ValidateAuthority(matches[0], requirePrivateKey: false);
            return new X509Certificate2(matches[0].RawData);
        }
        finally
        {
            foreach (var certificate in matches) certificate.Dispose();
        }
    }

    private static X509Certificate2 LoadAuthority()
    {
        using var store = OpenMachinePersonalStore(OpenFlags.ReadOnly);
        var matches = FindAuthorityCertificates(store);
        if (matches.Count != 1)
        {
            foreach (var certificate in matches) certificate.Dispose();
            throw new InvalidOperationException("INFINITY enrollment CA is not initialized or is ambiguous. Run --initialize-enrollment-ca.");
        }
        var result = matches[0];
        try
        {
            ValidateAuthority(result, requirePrivateKey: true);
            return new X509Certificate2(result);
        }
        finally
        {
            result.Dispose();
        }
    }

    private static X509Certificate2Collection FindAuthorityCertificates(X509Store store)
    {
        var found = store.Certificates.Find(
            X509FindType.FindBySubjectDistinguishedName,
            AuthoritySubject,
            validOnly: false);
        var exact = new X509Certificate2Collection();
        foreach (var certificate in found)
        {
            if (string.Equals(certificate.Subject, AuthoritySubject, StringComparison.Ordinal))
                exact.Add(new X509Certificate2(certificate));
        }
        foreach (var certificate in found) certificate.Dispose();
        return exact;
    }

    private static void ValidateAuthority(X509Certificate2 certificate, bool requirePrivateKey)
    {
        var now = DateTime.UtcNow;
        var constraints = certificate.Extensions.OfType<X509BasicConstraintsExtension>().SingleOrDefault();
        var usage = certificate.Extensions.OfType<X509KeyUsageExtension>().SingleOrDefault();
        if (constraints?.CertificateAuthority != true ||
            usage is null ||
            !usage.KeyUsages.HasFlag(X509KeyUsageFlags.KeyCertSign) ||
            now < certificate.NotBefore.ToUniversalTime() ||
            now > certificate.NotAfter.ToUniversalTime() ||
            certificate.Subject != certificate.Issuer)
            throw new CryptographicException("The stored INFINITY enrollment CA is invalid or unusable.");
        using var publicKey = certificate.GetECDsaPublicKey()
            ?? throw new CryptographicException("The enrollment CA must use ECDSA.");
        if (requirePrivateKey)
        {
            using var signingKey = certificate.GetECDsaPrivateKey()
                ?? throw new CryptographicException("The enrollment CA private key is unavailable.");
            ValidateNonExportablePrivateKey(signingKey);
            var challenge = RandomNumberGenerator.GetBytes(32);
            var signature = signingKey.SignData(challenge, HashAlgorithmName.SHA384);
            try
            {
                if (!publicKey.VerifyData(challenge, signature, HashAlgorithmName.SHA384))
                    throw new CryptographicException("The enrollment CA private key does not match its certificate.");
            }
            finally
            {
                CryptographicOperations.ZeroMemory(challenge);
                CryptographicOperations.ZeroMemory(signature);
            }
        }
    }

    internal static void ValidateNonExportablePrivateKey(ECDsa privateKey)
    {
        // Windows Companion must never accept a software key whose export policy permits
        // private-key extraction. The CA is machine-scoped and used only for local signing.
        if (privateKey is not ECDsaCng cngKey ||
            cngKey.Key.ExportPolicy != CngExportPolicies.None ||
            !cngKey.Key.IsMachineKey)
            throw new CryptographicException(
                "The INFINITY enrollment CA private key must be a non-exportable machine-scoped Windows CNG key.");
    }

    internal static X509Certificate2 CreateMachineAuthorityCertificate(string subject, string keyName)
    {
        if (string.IsNullOrWhiteSpace(subject) || string.IsNullOrWhiteSpace(keyName) || keyName.Length > 128)
            throw new ArgumentException("A valid authority subject and CNG key name are required.");

        // Create the persistent machine CNG key directly. Never export a temporary PFX,
        // even in memory: the private key is non-exportable from the moment it is created.
        using var caKey = OpenOrCreateMachinePairingKey(keyName);
        using var signingKey = new ECDsaCng(caKey);
        var request = new CertificateRequest(subject, signingKey, HashAlgorithmName.SHA384);
        request.CertificateExtensions.Add(new X509BasicConstraintsExtension(true, false, 0, critical: true));
        request.CertificateExtensions.Add(new X509KeyUsageExtension(
            X509KeyUsageFlags.KeyCertSign | X509KeyUsageFlags.CrlSign, critical: true));
        request.CertificateExtensions.Add(new X509SubjectKeyIdentifierExtension(request.PublicKey, critical: false));

        var authority = request.CreateSelfSigned(
            DateTimeOffset.UtcNow.AddMinutes(-5),
            DateTimeOffset.UtcNow.AddYears(10));
        try
        {
            ValidateAuthority(authority, requirePrivateKey: true);
            return authority;
        }
        catch
        {
            authority.Dispose();
            throw;
        }
    }

    private static CngKey OpenOrCreateMachinePairingKey(string keyName)
    {
        var provider = CngProvider.MicrosoftSoftwareKeyStorageProvider;
        try
        {
            return CngKey.Open(keyName, provider, CngKeyOpenOptions.MachineKey);
        }
        catch (CryptographicException)
        {
            var parameters = new CngKeyCreationParameters
            {
                Provider = provider,
                KeyCreationOptions = CngKeyCreationOptions.MachineKey,
                ExportPolicy = CngExportPolicies.None,
                KeyUsage = CngKeyUsages.Signing
            };
            try
            {
                return CngKey.Create(CngAlgorithm.ECDsaP384, keyName, parameters);
            }
            catch (CryptographicException)
            {
                // Another elevated initializer may have created the persistent key concurrently.
                return CngKey.Open(keyName, provider, CngKeyOpenOptions.MachineKey);
            }
        }
    }

    private static X509Store OpenMachinePersonalStore(OpenFlags flags)
    {
        var store = new X509Store(StoreName.My, StoreLocation.LocalMachine);
        store.Open(flags);
        return store;
    }

    private static void EnsureElevatedAdministrator()
    {
        using var identity = WindowsIdentity.GetCurrent();
        if (!new WindowsPrincipal(identity).IsInRole(WindowsBuiltInRole.Administrator))
            throw new UnauthorizedAccessException("Run enrollment CA operations from an elevated Windows administrator console.");
    }

    public sealed record IssuedClientCertificate(
        byte[] ClientCertificateDer,
        byte[] CertificateChainDer,
        string ClientCertificateSha256,
        string AuthoritySha256);
}
