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

public sealed class DeviceRegistryLoadValidationTests
{
    [Fact]
    public void DuplicateApprovedDeviceEntriesAreRejected()
    {
        var path = NewRegistryPath();
        try
        {
            var entry = """
                {"DeviceId":"tablet-duplicate","CertificateSha256":"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA","ApprovedAtUtc":"2026-01-01T00:00:00+00:00","LastSeenUtc":"2026-01-01T00:00:00+00:00"}
                """;
            WriteRegistryFile(path,
                "{\"SchemaVersion\":1,\"Approved\":[" + entry + "," + entry + "],\"Revoked\":[]}");
            Assert.Throws<InvalidDataException>(() => new DeviceRegistry(path));
        }
        finally { DeleteRegistryDirectory(path); }
    }

    [Fact]
    public void DeviceCannotBeBothApprovedAndRevokedInPersistedRegistry()
    {
        var path = NewRegistryPath();
        try
        {
            const string entry = """
                {"DeviceId":"tablet-conflict","CertificateSha256":"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA","ApprovedAtUtc":"2026-01-01T00:00:00+00:00","LastSeenUtc":"2026-01-01T00:00:00+00:00"}
                """;
            WriteRegistryFile(path,
                "{\"SchemaVersion\":1,\"Approved\":[" + entry + "],\"Revoked\":[\"tablet-conflict\"]}");
            Assert.Throws<InvalidDataException>(() => new DeviceRegistry(path));
        }
        finally { DeleteRegistryDirectory(path); }
    }

    [Fact]
    public void NullApprovedEntryIsRejectedInsteadOfCrashingDuringRegistryLoad()
    {
        var path = NewRegistryPath();
        try
        {
            WriteRegistryFile(path, "{\"SchemaVersion\":1,\"Approved\":[null],\"Revoked\":[]}");
            Assert.Throws<InvalidDataException>(() => new DeviceRegistry(path));
        }
        finally { DeleteRegistryDirectory(path); }
    }

    private static string NewRegistryPath() =>
        Path.Combine(Path.GetTempPath(), "infinity-registry-load-tests", Guid.NewGuid().ToString("N"), "devices.json");

    private static void WriteRegistryFile(string path, string contents)
    {
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        File.WriteAllText(path, contents);
    }

    private static void DeleteRegistryDirectory(string path)
    {
        var directory = Path.GetDirectoryName(path);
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
    public void SessionGrantRetainsExactClientCertificateFingerprint()
    {
        var store = new IdentitySessionStore();
        var fingerprint = new string('B', 64);
        var session = store.Create("tablet-bound", new[] { "identity.read" }, fingerprint);

        Assert.Equal(fingerprint, session.CertificateSha256);
        Assert.Null(store.Create("tablet-unbound").CertificateSha256);
    }

    [Fact]
    public void RevokingDeviceInvalidatesAllItsSessions()
    {
        var store = new IdentitySessionStore();
        var first = store.Create("tablet-004");
        var second = store.Create("tablet-004");
        var otherDevice = store.Create("tablet-005");

        store.RevokeDevice("tablet-004");

        Assert.True(first.IsExpired);
        Assert.True(second.IsExpired);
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
        var rdpCertificate = new WindowsRdpHostDiagnostics.RdpServerCertificateInfo(
            new string('A', 64),
            "CN=Windows RDP",
            DateTimeOffset.UtcNow.AddDays(-1),
            DateTimeOffset.UtcNow.AddDays(30));
        var status = WindowsRdpHostDiagnostics.Evaluate(
            "Windows Pro",
            new WindowsRdpHostDiagnostics.Inputs("Professional", true, true, true, rdpCertificate));

        Assert.True(status.IsSupportedWindowsEdition);
        Assert.True(status.ReadyForFutureRelay);
        Assert.Equal(new string('A', 64), status.RdpServerCertificateSha256);
        Assert.Empty(status.Blockers);
    }


    [Fact]
    public void MissingRdpServerCertificateBlocksFutureRelay()
    {
        var status = WindowsRdpHostDiagnostics.Evaluate(
            "Windows Pro",
            new WindowsRdpHostDiagnostics.Inputs("Professional", true, true, true));

        Assert.False(status.ReadyForFutureRelay);
        Assert.Contains(status.Blockers, blocker => blocker.Contains("certificate"));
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

[CollectionDefinition("LocalCaEnvironment", DisableParallelization = true)]
public sealed class LocalCaEnvironmentCollection { }

[Collection("LocalCaEnvironment")]
public sealed class CertificateAuthorityCommandTests
{
    [Fact]
    public void LocalCaIssuesBoundClientAndPrivateIpServerCertificates()
    {
        var directory = Path.Combine(Path.GetTempPath(), "infinity-ca-tests", Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(directory);
        var caPfx = Path.Combine(directory, "root.pfx");
        var caCer = Path.Combine(directory, "root.cer");
        var csrPath = Path.Combine(directory, "android.csr");
        var clientOutput = Path.Combine(directory, "client");
        var serverPfx = Path.Combine(directory, "server.pfx");
        var serverCer = Path.Combine(directory, "server.cer");
        var previousCaPassword = Environment.GetEnvironmentVariable("INFINITY_COMPANION_CA_PASSWORD");
        var previousServerPassword = Environment.GetEnvironmentVariable("INFINITY_COMPANION_CERT_PASSWORD");

        try
        {
            Environment.SetEnvironmentVariable("INFINITY_COMPANION_CA_PASSWORD", "test-ca-password-0123456789");
            Environment.SetEnvironmentVariable("INFINITY_COMPANION_CERT_PASSWORD", "test-server-password-0123456789");
            CertificateAuthorityCommands.CreateLocalCa(new[] { caPfx, caCer });

            const string deviceId = "tablet-ca-test";
            using var clientKey = ECDsa.Create(ECCurve.NamedCurves.nistP256);
            var csr = new CertificateRequest($"CN={deviceId}", clientKey, HashAlgorithmName.SHA256)
                .CreateSigningRequest();
            File.WriteAllBytes(csrPath, csr);

            CertificateAuthorityCommands.IssueClient(new[] { caPfx, csrPath, deviceId, clientOutput });
            var issuedClientPath = Path.Combine(clientOutput, "android-client.cer");
            var issuedChainPath = Path.Combine(clientOutput, "android-client-chain.der");
            Assert.True(File.Exists(issuedClientPath));
            Assert.True(File.Exists(issuedChainPath));

            using var root = new X509Certificate2(caCer);
            using var client = new X509Certificate2(issuedClientPath);
            using var chain = new X509Chain();
            chain.ChainPolicy.TrustMode = X509ChainTrustMode.CustomRootTrust;
            chain.ChainPolicy.CustomTrustStore.Add(root);
            chain.ChainPolicy.RevocationMode = X509RevocationMode.NoCheck;
            Assert.True(chain.Build(client));
            Assert.Equal(deviceId, client.GetNameInfo(X509NameType.SimpleName, false));
            Assert.Contains("1.3.6.1.5.5.7.3.2", client.Extensions
                .OfType<X509EnhancedKeyUsageExtension>()
                .SelectMany(extension => extension.EnhancedKeyUsages.Cast<Oid>())
                .Select(oid => oid.Value));

            CertificateAuthorityCommands.IssueServer(new[] { caPfx, "192.168.10.25", serverPfx, serverCer });
            using var server = new X509Certificate2(
                serverPfx,
                "test-server-password-0123456789",
                X509KeyStorageFlags.EphemeralKeySet);
            Assert.True(server.HasPrivateKey);
            Assert.Contains("1.3.6.1.5.5.7.3.1", server.Extensions
                .OfType<X509EnhancedKeyUsageExtension>()
                .SelectMany(extension => extension.EnhancedKeyUsages.Cast<Oid>())
                .Select(oid => oid.Value));
        }
        finally
        {
            Environment.SetEnvironmentVariable("INFINITY_COMPANION_CA_PASSWORD", previousCaPassword);
            Environment.SetEnvironmentVariable("INFINITY_COMPANION_CERT_PASSWORD", previousServerPassword);
            if (Directory.Exists(directory)) Directory.Delete(directory, recursive: true);
        }
    }
}

public sealed class RemoteDesktopSafetyGateTests
{
    [Fact]
    public void RemoteDesktopRemainsHardDisabledInSourceMilestone()
    {
        Assert.False(RemoteDesktopPolicy.Enabled);
        var store = new IdentitySessionStore();
        var session = store.Create("tablet-remote-gate");

        Assert.Contains("identity.read", session.Capabilities);
        Assert.DoesNotContain("remote.display", session.Capabilities);
        Assert.DoesNotContain("remote.input", session.Capabilities);
    }
}
