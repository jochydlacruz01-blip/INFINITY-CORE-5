using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text.Json;
using Xunit;

public sealed class DeviceRegistryPersistenceIndependentTests
{
    [Fact]
    public void ApprovedDeviceSurvivesRegistryReconstruction()
    {
        using var client = CreateClient("persisted-tablet");
        var path = NewPath();
        try
        {
            new DeviceRegistry(path).Approve("persisted-tablet", client);

            var reloaded = new DeviceRegistry(path);
            Assert.True(reloaded.TryGet("persisted-tablet", client, out var record));
            Assert.NotNull(record);
            Assert.Equal("persisted-tablet", record!.DeviceId);
            Assert.Equal(Convert.ToHexString(SHA256.HashData(client.RawData)), record.CertificateSha256);
        }
        finally { DeleteDirectory(path); }
    }

    [Fact]
    public void RevocationSurvivesRegistryReconstructionAndBlocksReapproval()
    {
        using var client = CreateClient("revoked-tablet");
        var path = NewPath();
        try
        {
            var first = new DeviceRegistry(path);
            first.Approve("revoked-tablet", client);
            Assert.True(first.Revoke("revoked-tablet"));

            var reloaded = new DeviceRegistry(path);
            Assert.True(reloaded.IsRevoked("revoked-tablet"));
            Assert.False(reloaded.TryGet("revoked-tablet", client, out _));
            Assert.Throws<InvalidOperationException>(() => reloaded.Approve("revoked-tablet", client));
        }
        finally { DeleteDirectory(path); }
    }

    [Fact]
    public void UnsupportedRegistrySchemaIsRejected()
    {
        var path = NewPath();
        try
        {
            Write(path, """{"SchemaVersion":99,"Approved":[],"Revoked":[]}""");
            Assert.Throws<InvalidDataException>(() => new DeviceRegistry(path));
        }
        finally { DeleteDirectory(path); }
    }

    [Fact]
    public void CorruptJsonIsRejectedInsteadOfStartingWithAnEmptyRegistry()
    {
        var path = NewPath();
        try
        {
            Write(path, """{"SchemaVersion":1,"Approved":[broken],"Revoked":[]}""");
            Assert.Throws<JsonException>(() => new DeviceRegistry(path));
        }
        finally { DeleteDirectory(path); }
    }

    [Fact]
    public void NullDeviceIdentifierInPersistedRecordIsRejectedAsInvalidData()
    {
        var path = NewPath();
        try
        {
            Write(path, """{"SchemaVersion":1,"Approved":[{"DeviceId":null,"CertificateSha256":"0000000000000000000000000000000000000000000000000000000000000000","ApprovedAtUtc":"2026-01-01T00:00:00+00:00","LastSeenUtc":"2026-01-01T00:00:00+00:00"}],"Revoked":[]}""");
            Assert.Throws<InvalidDataException>(() => new DeviceRegistry(path));
        }
        finally { DeleteDirectory(path); }
    }

    [Fact]
    public void DuplicateApprovedDeviceIdentifiersAreRejected()
    {
        var path = NewPath();
        try
        {
            const string record = """{"DeviceId":"duplicate-tablet","CertificateSha256":"0000000000000000000000000000000000000000000000000000000000000000","ApprovedAtUtc":"2026-01-01T00:00:00+00:00","LastSeenUtc":"2026-01-01T00:00:00+00:00"}""";
            Write(path, $$"""{"SchemaVersion":1,"Approved":[{{record}},{{record}}],"Revoked":[]}""");
            Assert.Throws<InvalidDataException>(() => new DeviceRegistry(path));
        }
        finally { DeleteDirectory(path); }
    }

    [Fact]
    public void DeviceCannotBeBothApprovedAndRevokedInPersistedRegistry()
    {
        var path = NewPath();
        try
        {
            const string record = """{"DeviceId":"conflicted-tablet","CertificateSha256":"0000000000000000000000000000000000000000000000000000000000000000","ApprovedAtUtc":"2026-01-01T00:00:00+00:00","LastSeenUtc":"2026-01-01T00:00:00+00:00"}""";
            Write(path, $$"""{"SchemaVersion":1,"Approved":[{{record}}],"Revoked":["conflicted-tablet"]}""");
            Assert.Throws<InvalidDataException>(() => new DeviceRegistry(path));
        }
        finally { DeleteDirectory(path); }
    }

    [Fact]
    public void OversizedRegistryIsRejectedBeforeDeserialization()
    {
        var path = NewPath();
        try
        {
            Write(path, new string(' ', 1024 * 1024 + 1));
            Assert.Throws<InvalidDataException>(() => new DeviceRegistry(path));
        }
        finally { DeleteDirectory(path); }
    }

    private static X509Certificate2 CreateClient(string deviceId)
    {
        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var request = new CertificateRequest($"CN={deviceId}", key, HashAlgorithmName.SHA256);
        request.CertificateExtensions.Add(new X509BasicConstraintsExtension(false, false, 0, true));
        request.CertificateExtensions.Add(new X509KeyUsageExtension(X509KeyUsageFlags.DigitalSignature, true));
        return request.CreateSelfSigned(DateTimeOffset.UtcNow.AddMinutes(-1), DateTimeOffset.UtcNow.AddDays(2));
    }

    private static string NewPath() =>
        Path.Combine(Path.GetTempPath(), "infinity-registry-persistence-tests", Guid.NewGuid().ToString("N"), "devices.json");

    private static void Write(string path, string content)
    {
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        File.WriteAllText(path, content);
    }

    private static void DeleteDirectory(string path)
    {
        var directory = Path.GetDirectoryName(path);
        if (directory is not null && Directory.Exists(directory))
            Directory.Delete(directory, recursive: true);
    }
}
