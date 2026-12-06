using System.Runtime.Versioning;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Security.Principal;

namespace Infinity.WindowsCompanion.Security;

/// <summary>
/// Independent RSA client-enrollment authority. The existing ECDSA root remains the
/// pairing/challenge authority; this root signs client certificates with deterministic
/// RSA PKCS#1 v1.5 signatures so an interrupted issuance can be reproduced byte-for-byte.
/// </summary>
[SupportedOSPlatform("windows")]
public static class LocalEnrollmentRsaCertificateAuthority
{
    private const string AuthoritySubject = "CN=INFINITY CONNECT Local Client Enrollment RSA CA";
    private const string KeyName = "INFINITY-Connect-Client-Enrollment-RSA-CA-v1";
    private const string ClientAuthenticationOid = "1.3.6.1.5.5.7.3.2";
    private const int MinimumRsaKeySize = 3072;
    private const int MaximumCsrBytes = 16 * 1024;

    public static string Initialize()
    {
        EnsureElevatedAdministrator();
        using var store = OpenMachinePersonalStore(OpenFlags.ReadWrite);
        var matches = FindAuthorityCertificates(store);
        if (matches.Count > 1)
        {
            foreach (var certificate in matches) certificate.Dispose();
            throw new InvalidOperationException("Multiple INFINITY RSA enrollment authorities exist; refusing ambiguous signing.");
        }
        if (matches.Count == 1)
        {
            using var existing = matches[0];
            ValidateAuthority(existing, requirePrivateKey: true);
            return CertificatePinning.ComputeSha256Pin(existing);
        }

        using var authority = CreateMachineAuthorityCertificate(AuthoritySubject, KeyName);
        store.Add(authority);
        return CertificatePinning.ComputeSha256Pin(authority);
    }

    public static byte[] ExportAuthorityCertificate()
    {
        using var authority = LoadAuthority(requirePrivateKey: false);
        return authority.Export(X509ContentType.Cert);
    }

    public static string GetAuthoritySha256()
    {
        using var authority = LoadAuthority(requirePrivateKey: false);
        return CertificatePinning.ComputeSha256Pin(authority);
    }

    public static LocalEnrollmentCertificateAuthority.IssuedClientCertificate IssueClientCertificate(
        ReadOnlyMemory<byte> encodedCsr,
        string deviceId,
        PersistentEnrollmentRequestStore.CertificateIssuanceIntent intent)
    {
        EnsureElevatedAdministrator();
        using var authority = LoadAuthority(requirePrivateKey: true);
        using var signingKey = authority.GetRSAPrivateKey()
            ?? throw new CryptographicException("The local RSA enrollment signing key is unavailable.");
        ValidateNonExportablePrivateKey(signingKey);
        return CreateClientCertificate(encodedCsr, deviceId, authority, signingKey, intent);
    }

    /// <summary>
    /// Pure certificate-construction path shared by production and deterministic-signature tests.
    /// RSA PKCS#1 v1.5 is deterministic when the CSR, issuer key, serial, validity and extensions match.
    /// </summary>
    internal static LocalEnrollmentCertificateAuthority.IssuedClientCertificate CreateClientCertificate(
        ReadOnlyMemory<byte> encodedCsr,
        string deviceId,
        X509Certificate2 authority,
        RSA authoritySigningKey,
        PersistentEnrollmentRequestStore.CertificateIssuanceIntent intent)
    {
        ArgumentNullException.ThrowIfNull(authority);
        ArgumentNullException.ThrowIfNull(authoritySigningKey);
        ArgumentNullException.ThrowIfNull(intent);
        if (deviceId.Length is < 1 or > 64 || deviceId.Any(character =>
            !(character is >= 'A' and <= 'Z' or >= 'a' and <= 'z' or >= '0' and <= '9' or '.' or '_' or '-')))
            throw new ArgumentException("Device ID must contain 1-64 ASCII letters, digits, dot, underscore or dash.", nameof(deviceId));
        if (encodedCsr.IsEmpty || encodedCsr.Length > MaximumCsrBytes)
            throw new CryptographicException("The CSR is empty or exceeds 16 KiB.");
        if (authoritySigningKey.KeySize < MinimumRsaKeySize)
            throw new CryptographicException("The client enrollment authority RSA key is too small.");
        if (intent.RequestId == Guid.Empty ||
            !CertificatePinning.IsValidSha256Pin(intent.CsrSha256) ||
            !CertificatePinning.IsValidSha256Pin(intent.AuthoritySha256) ||
            !string.Equals(intent.AuthoritySha256, CertificatePinning.ComputeSha256Pin(authority), StringComparison.OrdinalIgnoreCase) ||
            !CryptographicOperations.FixedTimeEquals(
                SHA256.HashData(encodedCsr.Span), Convert.FromHexString(intent.CsrSha256)))
            throw new CryptographicException("The deterministic issuance intent is not bound to this CSR and RSA authority.");

        var notBefore = DateTimeOffset.FromUnixTimeMilliseconds(intent.NotBeforeUnixMs);
        var notAfter = DateTimeOffset.FromUnixTimeMilliseconds(intent.NotAfterUnixMs);
        if (intent.NotBeforeUnixMs < 0 || intent.NotAfterUnixMs <= intent.NotBeforeUnixMs ||
            intent.NotAfterUnixMs - intent.NotBeforeUnixMs > (long)TimeSpan.FromDays(90).TotalMilliseconds + 120_000L)
            throw new CryptographicException("The deterministic certificate validity window is invalid.");

        using var validated = CertificateSigningRequestValidator.Validate(encodedCsr);
        if (!string.Equals(validated.Subject.Name, $"CN={deviceId}", StringComparison.Ordinal))
            throw new CryptographicException("CSR subject does not match the locally confirmed device ID.");

        using var authorityPublicKey = authority.GetRSAPublicKey()
            ?? throw new CryptographicException("The client enrollment authority certificate is not RSA.");
        var privateParameters = authoritySigningKey.ExportParameters(false);
        var publicParameters = authorityPublicKey.ExportParameters(false);
        try
        {
            if (!CryptographicOperations.FixedTimeEquals(privateParameters.Modulus!, publicParameters.Modulus!) ||
                !CryptographicOperations.FixedTimeEquals(privateParameters.Exponent!, publicParameters.Exponent!))
                throw new CryptographicException("The RSA signing key does not match the persisted authority certificate.");
        }
        finally
        {
            CryptographicOperations.ZeroMemory(privateParameters.Modulus!);
            CryptographicOperations.ZeroMemory(privateParameters.Exponent!);
            CryptographicOperations.ZeroMemory(publicParameters.Modulus!);
            CryptographicOperations.ZeroMemory(publicParameters.Exponent!);
        }

        var request = new CertificateRequest(validated.Subject, validated.PublicKey, HashAlgorithmName.SHA256);
        request.CertificateExtensions.Add(new X509BasicConstraintsExtension(false, false, 0, critical: true));
        request.CertificateExtensions.Add(new X509KeyUsageExtension(
            X509KeyUsageFlags.DigitalSignature, critical: true));
        request.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(
            new OidCollection { new Oid(ClientAuthenticationOid) }, critical: true));
        request.CertificateExtensions.Add(new X509SubjectKeyIdentifierExtension(request.PublicKey, critical: false));

        byte[] serial;
        try { serial = Convert.FromHexString(intent.SerialNumberHex); }
        catch (FormatException error) { throw new CryptographicException("The persisted deterministic serial number is malformed.", error); }
        if (serial.Length != 16 || (serial[0] & 0x80) != 0 || serial.All(value => value == 0))
        {
            CryptographicOperations.ZeroMemory(serial);
            throw new CryptographicException("The persisted deterministic serial number is invalid.");
        }

        using var issued = request.Create(
            authority.SubjectName,
            X509SignatureGenerator.CreateForRSA(authoritySigningKey, RSASignaturePadding.Pkcs1),
            notBefore,
            notAfter,
            serial);
        CryptographicOperations.ZeroMemory(serial);

        var leafDer = issued.RawData;
        var chainDer = new byte[leafDer.Length + authority.RawData.Length];
        Buffer.BlockCopy(leafDer, 0, chainDer, 0, leafDer.Length);
        Buffer.BlockCopy(authority.RawData, 0, chainDer, leafDer.Length, authority.RawData.Length);
        return new LocalEnrollmentCertificateAuthority.IssuedClientCertificate(
            leafDer,
            chainDer,
            CertificatePinning.ComputeSha256Pin(issued),
            CertificatePinning.ComputeSha256Pin(authority));
    }

    internal static void ValidateNonExportablePrivateKey(RSA privateKey)
    {
        if (privateKey is not RSACng cngKey ||
            cngKey.Key.ExportPolicy != CngExportPolicies.None ||
            !cngKey.Key.IsMachineKey)
            throw new CryptographicException(
                "The INFINITY RSA enrollment CA private key must be a non-exportable machine-scoped Windows CNG key.");
    }

    internal static X509Certificate2 CreateMachineAuthorityCertificate(string subject, string keyName)
    {
        if (string.IsNullOrWhiteSpace(subject) || string.IsNullOrWhiteSpace(keyName) || keyName.Length > 128)
            throw new ArgumentException("A valid RSA authority subject and CNG key name are required.");

        using var key = OpenOrCreateMachineSigningKey(keyName);
        using var signingKey = new RSACng(key);
        if (signingKey.KeySize < MinimumRsaKeySize)
            throw new CryptographicException("The INFINITY RSA enrollment key must be at least 3072 bits.");
        var request = new CertificateRequest(
            subject, signingKey, HashAlgorithmName.SHA256, RSASignaturePadding.Pkcs1);
        request.CertificateExtensions.Add(new X509BasicConstraintsExtension(true, false, 0, critical: true));
        request.CertificateExtensions.Add(new X509KeyUsageExtension(
            X509KeyUsageFlags.KeyCertSign | X509KeyUsageFlags.CrlSign, critical: true));
        request.CertificateExtensions.Add(new X509SubjectKeyIdentifierExtension(request.PublicKey, critical: false));

        var authority = request.CreateSelfSigned(
            DateTimeOffset.UtcNow.AddMinutes(-5), DateTimeOffset.UtcNow.AddYears(10));
        try
        {
            ValidateAuthority(authority, requirePrivateKey: true, expectedKeyName: keyName);
            return authority;
        }
        catch
        {
            authority.Dispose();
            throw;
        }
    }

    private static CngKey OpenOrCreateMachineSigningKey(string keyName)
    {
        try
        {
            return CngKey.Open(keyName, CngProvider.MicrosoftSoftwareKeyStorageProvider, CngKeyOpenOptions.MachineKey);
        }
        catch (CryptographicException)
        {
            var parameters = new CngKeyCreationParameters
            {
                Provider = CngProvider.MicrosoftSoftwareKeyStorageProvider,
                KeyCreationOptions = CngKeyCreationOptions.MachineKey,
                ExportPolicy = CngExportPolicies.None,
                KeyUsage = CngKeyUsages.Signing
            };
            parameters.Parameters.Add(new CngProperty(
                "Length", BitConverter.GetBytes(MinimumRsaKeySize), CngPropertyOptions.Persist));
            return CngKey.Create(CngAlgorithm.Rsa, keyName, parameters);
        }
    }

    private static X509Certificate2 LoadAuthority(bool requirePrivateKey)
    {
        using var store = OpenMachinePersonalStore(OpenFlags.ReadOnly);
        var matches = FindAuthorityCertificates(store);
        if (matches.Count != 1)
        {
            foreach (var certificate in matches) certificate.Dispose();
            throw new InvalidOperationException("INFINITY RSA enrollment CA is not initialized or is ambiguous. Run the local CA initialization.");
        }
        var result = matches[0];
        try
        {
            ValidateAuthority(result, requirePrivateKey);
            return new X509Certificate2(result);
        }
        finally { result.Dispose(); }
    }

    private static X509Certificate2Collection FindAuthorityCertificates(X509Store store)
    {
        var found = store.Certificates.Find(
            X509FindType.FindBySubjectDistinguishedName, AuthoritySubject, validOnly: false);
        var exact = new X509Certificate2Collection();
        foreach (var certificate in found)
        {
            if (string.Equals(certificate.Subject, AuthoritySubject, StringComparison.Ordinal))
                exact.Add(new X509Certificate2(certificate));
        }
        foreach (var certificate in found) certificate.Dispose();
        return exact;
    }

    private static void ValidateAuthority(
        X509Certificate2 certificate,
        bool requirePrivateKey,
        string expectedKeyName = KeyName)
    {
        var now = DateTime.UtcNow;
        var constraints = certificate.Extensions.OfType<X509BasicConstraintsExtension>().SingleOrDefault();
        var usage = certificate.Extensions.OfType<X509KeyUsageExtension>().SingleOrDefault();
        if (constraints?.CertificateAuthority != true || constraints.PathLengthConstraint != 0 ||
            usage is null || !usage.KeyUsages.HasFlag(X509KeyUsageFlags.KeyCertSign) ||
            now < certificate.NotBefore.ToUniversalTime() || now > certificate.NotAfter.ToUniversalTime() ||
            certificate.Subject != certificate.Issuer)
            throw new CryptographicException("The stored INFINITY RSA enrollment CA is invalid or unusable.");

        using var publicKey = certificate.GetRSAPublicKey()
            ?? throw new CryptographicException("The stored INFINITY enrollment authority must use RSA.");
        if (publicKey.KeySize < MinimumRsaKeySize)
            throw new CryptographicException("The stored INFINITY RSA enrollment authority is too small.");
        using (var chain = new X509Chain())
        {
            chain.ChainPolicy.TrustMode = X509ChainTrustMode.CustomRootTrust;
            chain.ChainPolicy.CustomTrustStore.Add(certificate);
            chain.ChainPolicy.RevocationMode = X509RevocationMode.NoCheck;
            chain.ChainPolicy.VerificationFlags = X509VerificationFlags.NoFlag;
            chain.ChainPolicy.DisableCertificateDownloads = true;
            if (!chain.Build(certificate))
                throw new CryptographicException("The stored INFINITY RSA enrollment CA self-signature is invalid.");
        }

        if (!requirePrivateKey) return;
        using var signingKey = certificate.GetRSAPrivateKey()
            ?? throw new CryptographicException("The stored INFINITY RSA enrollment private key is unavailable.");
        ValidateNonExportablePrivateKey(signingKey);
        if (signingKey is not RSACng cng || !cng.Key.IsMachineKey ||
            !string.Equals(cng.Key.KeyName, expectedKeyName, StringComparison.Ordinal))
            throw new CryptographicException("The INFINITY RSA enrollment key must be the expected machine-scoped CNG key.");

        var challenge = RandomNumberGenerator.GetBytes(32);
        var signature = signingKey.SignData(challenge, HashAlgorithmName.SHA256, RSASignaturePadding.Pkcs1);
        try
        {
            if (!publicKey.VerifyData(challenge, signature, HashAlgorithmName.SHA256, RSASignaturePadding.Pkcs1))
                throw new CryptographicException("The INFINITY RSA enrollment private key does not match its certificate.");
        }
        finally
        {
            CryptographicOperations.ZeroMemory(challenge);
            CryptographicOperations.ZeroMemory(signature);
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
            throw new UnauthorizedAccessException("Run RSA enrollment CA operations from an elevated Windows administrator context.");
    }
}
