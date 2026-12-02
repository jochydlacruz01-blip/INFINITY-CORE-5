using System.Net;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text.RegularExpressions;
using System.Text.Json;

internal static class CertificateAuthorityCommands
{
    private const string ClientAuthOid = "1.3.6.1.5.5.7.3.2";
    private const string ServerAuthOid = "1.3.6.1.5.5.7.3.1";
    private const string EcPublicKeyOid = "1.2.840.10045.2.1";

    public static void CreateLocalCa(string[] args)
    {
        if (args.Length != 2)
            throw new ArgumentException("Usage: --create-local-ca <ca.pfx> <ca.cer>");
        var pfxPath = args[0];
        var cerPath = args[1];
        var password = Environment.GetEnvironmentVariable("INFINITY_COMPANION_CA_PASSWORD");
        if (string.IsNullOrEmpty(password))
            throw new InvalidOperationException("INFINITY_COMPANION_CA_PASSWORD must be set in the administrator process.");

        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var request = new CertificateRequest(
            new X500DistinguishedName("CN=INFINITY-LOCAL-ROOT-CA"),
            key,
            HashAlgorithmName.SHA256);
        request.CertificateExtensions.Add(new X509BasicConstraintsExtension(true, true, 0, true));
        request.CertificateExtensions.Add(new X509KeyUsageExtension(
            X509KeyUsageFlags.KeyCertSign | X509KeyUsageFlags.CrlSign, true));
        request.CertificateExtensions.Add(new X509SubjectKeyIdentifierExtension(request.PublicKey, false));

        var notBefore = DateTimeOffset.UtcNow.AddMinutes(-2);
        var notAfter = DateTimeOffset.UtcNow.AddYears(10);
        using var ca = request.CreateSelfSigned(notBefore, notAfter);
        Directory.CreateDirectory(Path.GetDirectoryName(Path.GetFullPath(pfxPath))!);
        Directory.CreateDirectory(Path.GetDirectoryName(Path.GetFullPath(cerPath))!);
        File.WriteAllBytes(pfxPath, ca.Export(X509ContentType.Pfx, password));
        File.WriteAllBytes(cerPath, ca.Export(X509ContentType.Cert));
        Console.WriteLine($"Created local CA: {ca.Subject}");
        Console.WriteLine($"CA SHA-256: {CompanionCrypto.Sha256(ca.RawData)}");
        Console.WriteLine($"CA PFX (keep offline): {pfxPath}");
        Console.WriteLine($"CA public certificate: {cerPath}");
    }

    public static void CreateEnrollmentChallenge(string[] args)
    {
        if (args.Length is < 3 or > 4)
            throw new ArgumentException("Usage: --create-enrollment-challenge <ca.pfx> <companion-device-id> <output.json> [lifetime-seconds]");
        var caPath = args[0];
        if (!Guid.TryParseExact(args[1], "D", out var companionId) ||
            companionId == Guid.Empty || companionId.ToString("D") != args[1])
            throw new ArgumentException("Companion device ID must be a canonical non-empty UUID.");
        var lifetimeSeconds = args.Length == 4 && int.TryParse(args[3], out var parsed)
            ? parsed : args.Length == 3 ? 300 : 0;
        if (lifetimeSeconds is < 30 or > 300)
            throw new ArgumentOutOfRangeException(nameof(args), "Challenge lifetime must be between 30 and 300 seconds.");

        using var ca = LoadCa(caPath);
        using var caKey = ca.GetECDsaPrivateKey()
            ?? throw new InvalidOperationException("The offline CA must have an ECDSA private key.");
        var issuedAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        var challenge = new EnrollmentPairingChallengeV1(
            1, Guid.NewGuid(), companionId, issuedAt,
            checked(issuedAt + lifetimeSeconds * 1000L),
            RandomNumberGenerator.GetBytes(32),
            SHA256.HashData(ca.RawData),
            Array.Empty<byte>());
        var signature = caKey.SignData(
            EnrollmentPairingChallengeV1.SignatureInput(challenge),
            HashAlgorithmName.SHA256,
            DSASignatureFormat.Rfc3279DerSequence);

        static string Base64Url(byte[] bytes) =>
            Convert.ToBase64String(bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_');
        var payload = JsonSerializer.SerializeToUtf8Bytes(new
        {
            protocolVersion = 1,
            requestId = challenge.RequestId.ToString("D"),
            companionDeviceId = challenge.CompanionDeviceId.ToString("D"),
            issuedAtUnixMs = challenge.IssuedAtUnixMs,
            expiresAtUnixMs = challenge.ExpiresAtUnixMs,
            nonce = Base64Url(challenge.Nonce),
            caSha256 = Convert.ToHexString(challenge.CaSha256),
            signature = Base64Url(signature)
        }, new JsonSerializerOptions { WriteIndented = true });

        var outputPath = Path.GetFullPath(args[2]);
        Directory.CreateDirectory(Path.GetDirectoryName(outputPath)!);
        File.WriteAllBytes(outputPath, payload);
        CryptographicOperations.ZeroMemory(payload);
        CryptographicOperations.ZeroMemory(signature);
        Console.WriteLine($"Created one-time enrollment challenge: {challenge.RequestId:D}");
        Console.WriteLine($"Companion ID: {challenge.CompanionDeviceId:D}");
        Console.WriteLine($"Expires UTC: {DateTimeOffset.FromUnixTimeMilliseconds(challenge.ExpiresAtUnixMs):O}");
        Console.WriteLine($"Challenge file: {outputPath}");
        Console.WriteLine("The CA private key was used only by this administrator command and is not loaded by the Windows service.");
    }


    public static void ListEnrollmentRequests(string[] args)
    {
        if (args.Length != 1)
            throw new ArgumentException("Usage: --list-enrollment-requests <request-store.json>");
        var store = new EnrollmentRequestStore(args[0]);
        Console.WriteLine("REQUEST ID | DEVICE ID | STATUS | CSR SHA-256 | EXPIRES UTC");
        foreach (var item in store.List())
            Console.WriteLine($"{item.RequestId:D} | {item.DeviceId} | {item.Status} | {item.CsrSha256} | {item.ExpiresAtUtc:O}");
    }

    public static void ApproveEnrollmentRequest(string[] args)
    {
        if (args.Length != 5)
            throw new ArgumentException("Usage: --approve-enrollment-request <request-store.json> <request-id> <companion-device-id> <ca.pfx> <device-registry.json>");
        if (!Guid.TryParseExact(args[1], "D", out var requestId) ||
            requestId == Guid.Empty || requestId.ToString("D") != args[1])
            throw new ArgumentException("Enrollment request ID must be a canonical non-empty UUID.");
        if (!Guid.TryParseExact(args[2], "D", out var companionId) ||
            companionId == Guid.Empty || companionId.ToString("D") != args[2])
            throw new ArgumentException("Companion device ID must be a canonical non-empty UUID.");

        var store = new EnrollmentRequestStore(args[0]);
        if (!store.TryGetPendingMaterial(requestId, out var material) || material is null)
            throw new InvalidOperationException("The enrollment request is missing, expired, or no longer pending.");

        byte[]? certificateChain = null;
        try
        {
            using var ca = LoadCa(args[3]);
            using var caKey = ca.GetECDsaPrivateKey()
                ?? throw new InvalidOperationException("The offline CA must have an ECDSA private key.");
            var challenge = EnrollmentPairingChallengeV1.Parse(material.ChallengePayload)
                ?? throw new InvalidDataException("Stored signed pairing challenge is invalid.");
            if (challenge.RequestId != requestId || challenge.CompanionDeviceId != companionId)
                throw new InvalidDataException("Stored challenge does not match the requested Companion or request ID.");
            var issuedAt = DateTimeOffset.FromUnixTimeMilliseconds(challenge.IssuedAtUnixMs);
            if (!challenge.Verify(ca, CompanionCrypto.Sha256(ca.RawData), companionId, issuedAt))
                throw new CryptographicException("Stored pairing challenge signature or CA trust is invalid.");
            if (!EnrollmentProofV1.Verify(challenge, material.DeviceId, material.CsrDer, material.ProofSignature))
                throw new CryptographicException("Android proof-of-possession verification failed.");

            var csr = CertificateRequest.LoadSigningRequest(material.CsrDer, HashAlgorithmName.SHA256);
            if (csr.PublicKey.Oid.Value != EcPublicKeyOid)
                throw new InvalidDataException("Only an EC P-256 CSR can be approved.");
            using (var publicKey = ECDsa.Create())
            {
                var spki = csr.PublicKey.ExportSubjectPublicKeyInfo();
                publicKey.ImportSubjectPublicKeyInfo(spki, out var consumed);
                if (consumed != spki.Length || publicKey.KeySize != 256)
                    throw new InvalidDataException("The CSR public key is not valid P-256.");
            }

            var certificateRequest = new CertificateRequest(csr.SubjectName, csr.PublicKey, HashAlgorithmName.SHA256);
            certificateRequest.CertificateExtensions.Add(new X509BasicConstraintsExtension(false, false, 0, true));
            certificateRequest.CertificateExtensions.Add(new X509KeyUsageExtension(X509KeyUsageFlags.DigitalSignature, true));
            certificateRequest.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(
                new OidCollection { new Oid(ClientAuthOid) }, true));
            certificateRequest.CertificateExtensions.Add(new X509SubjectKeyIdentifierExtension(certificateRequest.PublicKey, false));

            var notBefore = DateTimeOffset.UtcNow.AddMinutes(-2);
            var notAfter = Min(DateTimeOffset.UtcNow.AddDays(365), new DateTimeOffset(ca.NotAfter.ToUniversalTime()));
            if (notAfter <= notBefore.AddDays(30))
                throw new InvalidOperationException("The local CA expires too soon to issue a client certificate.");

            using var leaf = certificateRequest.Create(
                ca.SubjectName,
                X509SignatureGenerator.CreateForECDsa(caKey),
                notBefore,
                notAfter,
                CreateSerialNumber());
            certificateChain = leaf.RawData.Concat(ca.RawData).ToArray();

            var registry = new DeviceRegistry(args[4]);
            registry.Approve(material.DeviceId, leaf);
            if (!store.Approve(requestId, certificateChain))
                throw new InvalidOperationException("The request could not be committed as approved; no certificate will be downloadable.");

            Console.WriteLine($"Approved enrollment request: {requestId:D}");
            Console.WriteLine($"Device ID: {material.DeviceId}");
            Console.WriteLine($"Client certificate SHA-256: {CompanionCrypto.Sha256(leaf.RawData)}");
            Console.WriteLine("The client certificate is now available through the enrollment listener.");
        }
        finally
        {
            CryptographicOperations.ZeroMemory(material.ChallengePayload);
            CryptographicOperations.ZeroMemory(material.CsrDer);
            CryptographicOperations.ZeroMemory(material.ProofSignature);
            if (certificateChain is not null) CryptographicOperations.ZeroMemory(certificateChain);
        }
    }

    public static void IssueClient(string[] args)
    {
        if (args.Length != 4)
            throw new ArgumentException("Usage: --issue-client-csr <ca.pfx> <csr.der> <device-id> <output-directory>");
        var caPath = args[0];
        var csrPath = args[1];
        var deviceId = args[2];
        var outputDirectory = args[3];
        ValidateDeviceId(deviceId);
        if (!File.Exists(caPath) || !File.Exists(csrPath))
            throw new FileNotFoundException("The CA PFX or Android CSR file was not found.");

        var csrBytes = File.ReadAllBytes(csrPath);
        if (csrBytes.Length is 0 or > 16 * 1024)
            throw new InvalidDataException("The Android CSR exceeds the 16 KiB limit.");

        var csr = CertificateRequest.LoadSigningRequest(csrBytes, HashAlgorithmName.SHA256);
        if (!string.Equals(
                csr.SubjectName.Name,
                new X500DistinguishedName($"CN={deviceId}").Name,
                StringComparison.OrdinalIgnoreCase))
            throw new InvalidDataException("CSR subject CN does not exactly match the requested Android device ID.");
        if (csr.PublicKey.Oid.Value != EcPublicKeyOid)
            throw new InvalidDataException("Only an EC public key is accepted for Android enrollment.");

        using (var publicKey = ECDsa.Create())
        {
            publicKey.ImportSubjectPublicKeyInfo(csr.PublicKey.ExportSubjectPublicKeyInfo(), out var consumed);
            if (consumed != csr.PublicKey.ExportSubjectPublicKeyInfo().Length || publicKey.KeySize != 256)
                throw new InvalidDataException("Android CSR must contain a valid P-256 public key.");
        }

        using var ca = LoadCa(caPath);
        using var caKey = ca.GetECDsaPrivateKey()
            ?? throw new InvalidOperationException("The local CA must use an ECDSA private key.");
        var request = new CertificateRequest(csr.SubjectName, csr.PublicKey, HashAlgorithmName.SHA256);
        request.CertificateExtensions.Add(new X509BasicConstraintsExtension(false, false, 0, true));
        request.CertificateExtensions.Add(new X509KeyUsageExtension(X509KeyUsageFlags.DigitalSignature, true));
        request.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(
            new OidCollection { new Oid(ClientAuthOid) }, true));
        request.CertificateExtensions.Add(new X509SubjectKeyIdentifierExtension(request.PublicKey, false));

        var notBefore = DateTimeOffset.UtcNow.AddMinutes(-2);
        var notAfter = Min(DateTimeOffset.UtcNow.AddDays(365), new DateTimeOffset(ca.NotAfter.ToUniversalTime()));
        if (notAfter <= notBefore.AddDays(30))
            throw new InvalidOperationException("The local CA expires too soon to issue a client certificate.");

        using var leaf = request.Create(
            ca.SubjectName,
            X509SignatureGenerator.CreateForECDsa(caKey),
            notBefore,
            notAfter,
            CreateSerialNumber());

        Directory.CreateDirectory(outputDirectory);
        var leafPath = Path.Combine(outputDirectory, "android-client.cer");
        var chainPath = Path.Combine(outputDirectory, "android-client-chain.der");
        File.WriteAllBytes(leafPath, leaf.Export(X509ContentType.Cert));
        File.WriteAllBytes(chainPath, leaf.RawData.Concat(ca.RawData).ToArray());

        Console.WriteLine($"Issued device: {deviceId}");
        Console.WriteLine($"Leaf SHA-256: {CompanionCrypto.Sha256(leaf.RawData)}");
        Console.WriteLine($"CA SHA-256: {CompanionCrypto.Sha256(ca.RawData)}");
        Console.WriteLine($"Android certificate chain: {chainPath}");
        Console.WriteLine($"Administrator approval certificate: {leafPath}");
        CryptographicOperations.ZeroMemory(csrBytes);
    }

    public static void IssueServer(string[] args)
    {
        if (args.Length != 4)
            throw new ArgumentException("Usage: --issue-server-certificate <ca.pfx> <private-ip> <server.pfx> <server.cer>");
        var caPath = args[0];
        var hostValue = args[1];
        var pfxPath = args[2];
        var cerPath = args[3];
        if (!File.Exists(caPath))
            throw new FileNotFoundException("The local CA PFX was not found.");
        if (!IPAddress.TryParse(hostValue, out var address) || !IsPrivateEndpoint(address))
            throw new ArgumentException("Server certificate SAN must be a numeric private LAN/VPN IP address.");

        var password = Environment.GetEnvironmentVariable("INFINITY_COMPANION_CERT_PASSWORD");
        if (string.IsNullOrEmpty(password) || password.Length < 16)
            throw new InvalidOperationException("INFINITY_COMPANION_CERT_PASSWORD must contain at least 16 characters for server PFX export.");

        using var ca = LoadCa(caPath);
        using var caKey = ca.GetECDsaPrivateKey()
            ?? throw new InvalidOperationException("The local CA must use an ECDSA private key.");
        using var serverKey = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var request = new CertificateRequest(
            new X500DistinguishedName("CN=INFINITY Windows Companion"),
            serverKey,
            HashAlgorithmName.SHA256);
        var san = new SubjectAlternativeNameBuilder();
        san.AddIpAddress(address);
        request.CertificateExtensions.Add(san.Build(critical: true));
        request.CertificateExtensions.Add(new X509BasicConstraintsExtension(false, false, 0, true));
        request.CertificateExtensions.Add(new X509KeyUsageExtension(X509KeyUsageFlags.DigitalSignature, true));
        request.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(
            new OidCollection { new Oid(ServerAuthOid) }, true));
        request.CertificateExtensions.Add(new X509SubjectKeyIdentifierExtension(request.PublicKey, false));

        var notBefore = DateTimeOffset.UtcNow.AddMinutes(-2);
        var notAfter = Min(DateTimeOffset.UtcNow.AddDays(180), new DateTimeOffset(ca.NotAfter.ToUniversalTime()));
        if (notAfter <= notBefore.AddDays(30))
            throw new InvalidOperationException("The local CA expires too soon to issue a server certificate.");

        using var publicCertificate = request.Create(
            ca.SubjectName,
            X509SignatureGenerator.CreateForECDsa(caKey),
            notBefore,
            notAfter,
            CreateSerialNumber());
        using var serverCertificate = publicCertificate.CopyWithPrivateKey(serverKey);

        Directory.CreateDirectory(Path.GetDirectoryName(Path.GetFullPath(pfxPath))!);
        Directory.CreateDirectory(Path.GetDirectoryName(Path.GetFullPath(cerPath))!);
        File.WriteAllBytes(pfxPath, serverCertificate.Export(X509ContentType.Pfx, password));
        File.WriteAllBytes(cerPath, serverCertificate.Export(X509ContentType.Cert));
        Console.WriteLine($"Server certificate SHA-256: {CompanionCrypto.Sha256(serverCertificate.RawData)}");
        Console.WriteLine($"Server SAN IP: {address}");
        Console.WriteLine($"Server PFX: {pfxPath}");
    }

    private static X509Certificate2 LoadCa(string path)
    {
        var password = Environment.GetEnvironmentVariable("INFINITY_COMPANION_CA_PASSWORD");
        if (string.IsNullOrEmpty(password))
            throw new InvalidOperationException("INFINITY_COMPANION_CA_PASSWORD must be set in the administrator process.");
        var ca = new X509Certificate2(
            path, password,
            X509KeyStorageFlags.MachineKeySet | X509KeyStorageFlags.EphemeralKeySet);
        var basicConstraints = ca.Extensions.OfType<X509BasicConstraintsExtension>().FirstOrDefault();
        var keyUsage = ca.Extensions.OfType<X509KeyUsageExtension>().FirstOrDefault();
        var now = DateTime.UtcNow;
        if (!ca.HasPrivateKey || basicConstraints?.CertificateAuthority != true ||
            keyUsage is null || !keyUsage.KeyUsages.HasFlag(X509KeyUsageFlags.KeyCertSign) ||
            ca.SubjectName.RawData.Length == 0 ||
            !ca.SubjectName.RawData.SequenceEqual(ca.IssuerName.RawData) ||
            now < ca.NotBefore.ToUniversalTime() || now > ca.NotAfter.ToUniversalTime())
        {
            ca.Dispose();
            throw new InvalidDataException("The signing certificate is not a valid CA with a private key and keyCertSign usage.");
        }
        using var key = ca.GetECDsaPrivateKey();
        if (key is null || key.KeySize != 256)
        {
            ca.Dispose();
            throw new InvalidDataException("The local CA must use an ECDSA P-256 private key.");
        }
        return ca;
    }

    private static void ValidateDeviceId(string deviceId)
    {
        if (!Regex.IsMatch(deviceId, "^[A-Za-z0-9._-]{1,64}$", RegexOptions.CultureInvariant))
            throw new ArgumentException("Device ID must contain 1-64 ASCII letters, digits, dot, underscore or hyphen.");
    }

    private static bool IsPrivateEndpoint(IPAddress address)
    {
        var bytes = address.GetAddressBytes();
        if (address.AddressFamily == System.Net.Sockets.AddressFamily.InterNetwork)
        {
            var a = bytes[0];
            var b = bytes[1];
            return a == 10 || (a == 172 && b is >= 16 and <= 31) ||
                (a == 192 && b == 168) || (a == 100 && b is >= 64 and <= 127);
        }
        return address.AddressFamily == System.Net.Sockets.AddressFamily.InterNetworkV6 &&
            (bytes[0] & 0xFE) == 0xFC;
    }

    private static byte[] CreateSerialNumber()
    {
        var serial = RandomNumberGenerator.GetBytes(16);
        serial[0] &= 0x7F;
        if (serial.All(value => value == 0)) serial[^1] = 1;
        return serial;
    }

    private static DateTimeOffset Min(DateTimeOffset left, DateTimeOffset right) =>
        left <= right ? left : right;
}
