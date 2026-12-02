using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using Xunit;

public sealed class CrossProcessDataConsistencyTests
{
    [Fact]
    public void ServiceStoreObservesAdministratorApprovalFromAnotherStoreInstance()
    {
        var path = Path.Combine(Path.GetTempPath(), "infinity-shared-enrollment", Guid.NewGuid().ToString("N"), "requests.json");
        var now = DateTimeOffset.Parse("2026-11-30T20:00:00Z");
        var serviceStore = new EnrollmentRequestStore(path, new ManualTimeProvider(now));
        var administratorStore = new EnrollmentRequestStore(path, new ManualTimeProvider(now));
        var id = Guid.NewGuid();
        try
        {
            Assert.True(serviceStore.TryCreatePending(id, "tablet-shared",
                System.Text.Encoding.UTF8.GetBytes("{}"), new byte[] { 1 }, new byte[8],
                RandomNumberGenerator.GetBytes(32), now.AddMinutes(5), now.AddHours(24)));
            Assert.True(administratorStore.Approve(id, new byte[] { 9, 8, 7 }));
            Assert.Equal(EnrollmentRequestStatus.Approved, serviceStore.Get(id)!.Status);
            Assert.Equal(new byte[] { 9, 8, 7 }, serviceStore.GetApprovedCertificateChain(id));
        }
        finally { DeleteDirectory(path); }
    }

    [Fact]
    public void LongLivedDeviceRegistryObservesExternalApprovalAndRevocation()
    {
        var path = Path.Combine(Path.GetTempPath(), "infinity-shared-registry", Guid.NewGuid().ToString("N"), "devices.json");
        const string deviceId = "tablet-shared";
        using var certificate = CreateClientCertificate(deviceId);
        var serviceRegistry = new DeviceRegistry(path);
        var administratorRegistry = new DeviceRegistry(path);
        try
        {
            administratorRegistry.Approve(deviceId, certificate);
            Assert.True(serviceRegistry.TryAuthorize(deviceId, certificate, out _));
            Assert.True(administratorRegistry.Revoke(deviceId));
            Assert.True(serviceRegistry.IsRevoked(deviceId));
            Assert.False(serviceRegistry.TryAuthorize(deviceId, certificate, out _));
        }
        finally { DeleteDirectory(path); }
    }

    private static X509Certificate2 CreateClientCertificate(string deviceId)
    {
        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var request = new CertificateRequest($"CN={deviceId}", key, HashAlgorithmName.SHA256);
        request.CertificateExtensions.Add(new X509BasicConstraintsExtension(false, false, 0, true));
        request.CertificateExtensions.Add(new X509KeyUsageExtension(X509KeyUsageFlags.DigitalSignature, true));
        request.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(
            new OidCollection { new Oid("1.3.6.1.5.5.7.3.2") }, true));
        return request.CreateSelfSigned(DateTimeOffset.UtcNow.AddMinutes(-1), DateTimeOffset.UtcNow.AddDays(30));
    }

    private static void DeleteDirectory(string path)
    {
        var directory = Path.GetDirectoryName(path);
        if (directory is not null && Directory.Exists(directory)) Directory.Delete(directory, true);
    }

    private sealed class ManualTimeProvider(DateTimeOffset now) : TimeProvider
    {
        public override DateTimeOffset GetUtcNow() => now;
    }
}
