using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using Xunit;

public sealed class ClientCertificatePolicyIndependentTests
{
    [Fact]
    public void ValidApprovedP256ClientCertificateIsAccepted()
    {
        using var root = CreateRoot();
        using var client = IssueClient(root, "tablet-policy-valid");
        var path = NewRegistryPath();
        try
        {
            var registry = new DeviceRegistry(path);
            registry.Approve("tablet-policy-valid", client);
            var policy = CreatePolicy(root, registry);

            Assert.True(policy.Validate(client));
            Assert.True(policy.TryGetApprovedDeviceId(client, out var deviceId));
            Assert.Equal("tablet-policy-valid", deviceId);
        }
        finally { DeleteRegistry(path); }
    }

    [Fact]
    public void ValidCertificateFromUntrustedCaIsRejectedEvenWhenDeviceIdIsApproved()
    {
        using var trustedRoot = CreateRoot();
        using var otherRoot = CreateRoot();
        using var client = IssueClient(otherRoot, "tablet-policy-wrong-ca");
        var path = NewRegistryPath();
        try
        {
            var registry = new DeviceRegistry(path);
            registry.Approve("tablet-policy-wrong-ca", client);
            Assert.False(CreatePolicy(trustedRoot, registry).Validate(client));
        }
        finally { DeleteRegistry(path); }
    }

    [Fact]
    public void ClientCertificateWithoutClientAuthenticationEkuIsRejected()
    {
        using var root = CreateRoot();
        using var client = IssueClient(root, "tablet-policy-no-client-eku", includeClientAuth: false);
        var path = NewRegistryPath();
        try
        {
            var registry = new DeviceRegistry(path);
            registry.Approve("tablet-policy-no-client-eku", client);
            Assert.False(CreatePolicy(root, registry).Validate(client));
        }
        finally { DeleteRegistry(path); }
    }

    [Fact]
    public void ClientCertificateWithoutDigitalSignatureUsageIsRejected()
    {
        using var root = CreateRoot();
        using var client = IssueClient(root, "tablet-policy-no-signature", allowDigitalSignature: false);
        var path = NewRegistryPath();
        try
        {
            var registry = new DeviceRegistry(path);
            registry.Approve("tablet-policy-no-signature", client);
            Assert.False(CreatePolicy(root, registry).Validate(client));
        }
        finally { DeleteRegistry(path); }
    }

    [Fact]
    public void RevokedCertificateIsRejectedAfterAdministratorRevocation()
    {
        using var root = CreateRoot();
        using var client = IssueClient(root, "tablet-policy-revoked");
        var path = NewRegistryPath();
        try
        {
            var registry = new DeviceRegistry(path);
            registry.Approve("tablet-policy-revoked", client);
            var policy = CreatePolicy(root, registry);
            Assert.True(policy.Validate(client));

            Assert.True(registry.Revoke("tablet-policy-revoked"));
            Assert.False(policy.Validate(client));
        }
        finally { DeleteRegistry(path); }
    }

    [Fact]
    public void ExpiredClientCertificateIsRejected()
    {
        using var root = CreateRoot();
        using var client = IssueClient(
            root,
            "tablet-policy-expired",
            notBefore: DateTimeOffset.UtcNow.AddDays(-10),
            notAfter: DateTimeOffset.UtcNow.AddDays(-1));
        var path = NewRegistryPath();
        try
        {
            var registry = new DeviceRegistry(path);
            registry.Approve("tablet-policy-expired", client);
            Assert.False(CreatePolicy(root, registry).Validate(client));
        }
        finally { DeleteRegistry(path); }
    }

    [Fact]
    public void ReplacementCertificateWithSameDeviceIdIsRejectedByExactFingerprintPin()
    {
        using var root = CreateRoot();
        using var approved = IssueClient(root, "tablet-policy-pinned");
        using var replacement = IssueClient(root, "tablet-policy-pinned");
        var path = NewRegistryPath();
        try
        {
            var registry = new DeviceRegistry(path);
            registry.Approve("tablet-policy-pinned", approved);
            var policy = CreatePolicy(root, registry);

            Assert.True(policy.Validate(approved));
            Assert.False(policy.Validate(replacement));
        }
        finally { DeleteRegistry(path); }
    }

    private static X509Certificate2 CreateRoot()
    {
        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var request = new CertificateRequest("CN=INFINITY-TEST-ROOT", key, HashAlgorithmName.SHA256);
        request.CertificateExtensions.Add(new X509BasicConstraintsExtension(true, true, 0, true));
        request.CertificateExtensions.Add(new X509KeyUsageExtension(
            X509KeyUsageFlags.KeyCertSign | X509KeyUsageFlags.CrlSign, true));
        request.CertificateExtensions.Add(new X509SubjectKeyIdentifierExtension(request.PublicKey, false));
        return request.CreateSelfSigned(DateTimeOffset.UtcNow.AddMinutes(-2), DateTimeOffset.UtcNow.AddDays(30));
    }

    private static X509Certificate2 IssueClient(
        X509Certificate2 root,
        string deviceId,
        bool includeClientAuth = true,
        bool allowDigitalSignature = true,
        DateTimeOffset? notBefore = null,
        DateTimeOffset? notAfter = null)
    {
        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        using var caKey = root.GetECDsaPrivateKey()
            ?? throw new InvalidOperationException("Test root private key is unavailable.");
        var request = new CertificateRequest($"CN={deviceId}", key, HashAlgorithmName.SHA256);
        request.CertificateExtensions.Add(new X509BasicConstraintsExtension(false, false, 0, true));
        request.CertificateExtensions.Add(new X509KeyUsageExtension(
            allowDigitalSignature ? X509KeyUsageFlags.DigitalSignature : X509KeyUsageFlags.KeyEncipherment,
            true));
        if (includeClientAuth)
            request.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(
                new OidCollection { new Oid("1.3.6.1.5.5.7.3.2") }, true));

        using var issued = request.Create(
            root.SubjectName,
            X509SignatureGenerator.CreateForECDsa(caKey),
            notBefore ?? DateTimeOffset.UtcNow.AddMinutes(-1),
            notAfter ?? DateTimeOffset.UtcNow.AddDays(10),
            RandomNumberGenerator.GetBytes(16));
        return new X509Certificate2(issued.Export(X509ContentType.Cert));
    }

    private static ClientCertificatePolicy CreatePolicy(X509Certificate2 root, DeviceRegistry registry) =>
        new(root, CompanionCrypto.Sha256(root.RawData), registry);

    private static string NewRegistryPath() =>
        Path.Combine(Path.GetTempPath(), "infinity-client-policy-tests", Guid.NewGuid().ToString("N"), "devices.json");

    private static void DeleteRegistry(string path)
    {
        var directory = Path.GetDirectoryName(path);
        if (directory is not null && Directory.Exists(directory))
            Directory.Delete(directory, recursive: true);
    }
}
