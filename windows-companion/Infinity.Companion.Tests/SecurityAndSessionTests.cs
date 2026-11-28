using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using Xunit;

public sealed class DeviceRegistryTests
{
    [Fact]
    public void AdministratorApprovedDeviceIsPinnedToExactCertificate()
    {
        const string deviceId = "tablet-001";
        using var approvedCertificate = CreateClientCertificate(deviceId);
        using var replacementCertificate = CreateClientCertificate(deviceId);
        var path = NewRegistryPath();
        try
        {
            var registry = new DeviceRegistry(path);
            registry.Approve(deviceId, approvedCertificate);

            Assert.True(registry.TryAuthorize(deviceId, approvedCertificate, out var record));
            Assert.NotNull(record);
            Assert.Equal(deviceId, record!.DeviceId);
            Assert.Equal(
                Convert.ToHexString(SHA256.HashData(approvedCertificate.RawData)),
                record.CertificateSha256);

            Assert.False(registry.TryAuthorize(deviceId, replacementCertificate, out _));
        }
        finally
        {
            DeleteRegistryDirectory(path);
        }
    }

    [Fact]
    public void RevocationSurvivesRestart()
    {
        const string deviceId = "tablet-002";
        using var certificate = CreateClientCertificate(deviceId);
        var path = NewRegistryPath();
        try
        {
            var firstProcessRegistry = new DeviceRegistry(path);
            firstProcessRegistry.Approve(deviceId, certificate);
            Assert.True(firstProcessRegistry.TryAuthorize(deviceId, certificate, out _));
            Assert.True(firstProcessRegistry.Revoke(deviceId));

            // A service restart must not silently re-authorize a revoked device.
            var restartedRegistry = new DeviceRegistry(path);
            Assert.True(restartedRegistry.IsRevoked(deviceId));
            Assert.False(restartedRegistry.TryAuthorize(deviceId, certificate, out _));
        }
        finally
        {
            DeleteRegistryDirectory(path);
        }
    }

    [Fact]
    public void UnknownDeviceCannotEnrollItself()
    {
        const string deviceId = "unapproved-tablet";
        using var certificate = CreateClientCertificate(deviceId);
        var path = NewRegistryPath();
        try
        {
            var registry = new DeviceRegistry(path);
            Assert.False(registry.TryAuthorize(deviceId, certificate, out _));
        }
        finally
        {
            DeleteRegistryDirectory(path);
        }
    }

    private static X509Certificate2 CreateClientCertificate(string commonName)
    {
        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var request = new CertificateRequest(
            $"CN={commonName}",
            key,
            HashAlgorithmName.SHA256);
        var usages = new OidCollection { new Oid("1.3.6.1.5.5.7.3.2") };
        request.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(usages, critical: true));
        request.CertificateExtensions.Add(new X509BasicConstraintsExtension(false, false, 0, true));
        return request.CreateSelfSigned(
            DateTimeOffset.UtcNow.AddMinutes(-1),
            DateTimeOffset.UtcNow.AddDays(30));
    }

    private static string NewRegistryPath() =>
        Path.Combine(Path.GetTempPath(), "infinity-companion-tests", Guid.NewGuid().ToString("N"), "devices.json");

    private static void DeleteRegistryDirectory(string registryPath)
    {
        var directory = Path.GetDirectoryName(registryPath);
        if (directory is not null && Directory.Exists(directory))
            Directory.Delete(directory, recursive: true);
    }
}

public sealed class IdentitySessionStoreTests
{
    [Fact]
    public void SessionRequiresCorrectTokenAndMonotonicHeartbeat()
    {
        var store = new IdentitySessionStore();
        var session = store.Create("tablet-003");

        Assert.Equal(43, session.Token.Length);
        Assert.True(store.TryGet(session.SessionId, session.Token, out var found));
        Assert.Same(session, found);
        Assert.False(store.TryGet(session.SessionId, new string('A', 43), out _));

        Assert.True(store.Renew(session, 10));
        Assert.False(store.Renew(session, 10));
        Assert.False(store.Renew(session, 9));
        Assert.True(store.Renew(session, 11));
    }

    [Fact]
    public void RevokingDeviceInvalidatesAllItsSessions()
    {
        var store = new IdentitySessionStore();
        var first = store.Create("tablet-004");
        var second = store.Create("tablet-004");
        var otherDevice = store.Create("tablet-005");

        store.RevokeDevice("tablet-004");

        Assert.False(store.TryGet(first.SessionId, first.Token, out _));
        Assert.False(store.TryGet(second.SessionId, second.Token, out _));
        Assert.True(store.TryGet(otherDevice.SessionId, otherDevice.Token, out _));
    }
}

public sealed class WindowsRdpHostDiagnosticsTests
{
    [Fact]
    public void WindowsHomeIsNeverAcceptedAsAnRdpHost()
    {
        var status = WindowsRdpHostDiagnostics.Evaluate(
            "Windows Home",
            new WindowsRdpHostDiagnostics.Inputs("Core", true, true, true));

        Assert.False(status.IsSupportedWindowsEdition);
        Assert.False(status.ReadyForFutureRelay);
        Assert.Contains(status.Blockers, blocker => blocker.Contains("Home"));
    }

    [Fact]
    public void ProEditionRequiresRdpNlaAndLocalListener()
    {
        var status = WindowsRdpHostDiagnostics.Evaluate(
            "Windows Pro",
            new WindowsRdpHostDiagnostics.Inputs("Professional", true, true, true));

        Assert.True(status.IsSupportedWindowsEdition);
        Assert.True(status.ReadyForFutureRelay);
        Assert.Empty(status.Blockers);
    }

    [Fact]
    public void DisabledNlaBlocksFutureRelayEvenWhenRdpListenerIsPresent()
    {
        var status = WindowsRdpHostDiagnostics.Evaluate(
            "Windows Pro",
            new WindowsRdpHostDiagnostics.Inputs("Professional", true, false, true));

        Assert.False(status.ReadyForFutureRelay);
        Assert.Contains(status.Blockers, blocker => blocker.Contains("NLA"));
    }
}
