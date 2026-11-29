using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Security.AccessControl;
using System.Security.Principal;
using Microsoft.Win32;
using Infinity.WindowsCompanion.Security;
using Xunit;

namespace Infinity.WindowsCompanion.Tests;

public sealed class AuthorizedDeviceStoreTests
{
    private const string TestServiceSid = "S-1-5-80-123456789-234567890-345678901-456789012-567890123";

    static AuthorizedDeviceStoreTests()
    {
        AppContext.SetData("INFINITY_TEST_SERVICE_SID", TestServiceSid);
    }

    [Fact]
    public void EnrollmentAuthorityPrivateKeyIsRestrictedToSystemAndAdministrators()
    {
        if (!OperatingSystem.IsWindows()) return;

        LocalEnrollmentCertificateAuthority.Initialize();
        using var store = new X509Store(StoreName.My, StoreLocation.LocalMachine);
        store.Open(OpenFlags.ReadOnly);
        var matches = store.Certificates.Find(
            X509FindType.FindBySubjectDistinguishedName,
            "CN=INFINITY CONNECT Local Enrollment CA",
            validOnly: false);
        try
        {
            var authority = Assert.Single(matches.Cast<X509Certificate2>());
            using var ecdsa = authority.GetECDsaPrivateKey();
            var cng = Assert.IsType<ECDsaCng>(ecdsa);
            var uniqueName = cng.Key.UniqueName
                ?? throw new CryptographicException("The enrollment CA machine key has no stable provider name.");
            var keyPath = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData),
                "Microsoft", "Crypto", "Keys", uniqueName);
            var keyFile = new FileInfo(keyPath);
            Assert.True(keyFile.Exists, "The persisted enrollment CA key file must exist.");

            var security = keyFile.GetAccessControl(AccessControlSections.Access);
            Assert.True(security.AreAccessRulesProtected);
            var rules = security.GetAccessRules(true, false, typeof(SecurityIdentifier))
                .Cast<FileSystemAccessRule>()
                .ToArray();
            var system = new SecurityIdentifier(WellKnownSidType.LocalSystemSid, null);
            var administrators = new SecurityIdentifier(WellKnownSidType.BuiltinAdministratorsSid, null);
            Assert.Contains(rules, rule => rule.IdentityReference == system &&
                (rule.FileSystemRights & FileSystemRights.FullControl) == FileSystemRights.FullControl);
            Assert.Contains(rules, rule => rule.IdentityReference == administrators &&
                (rule.FileSystemRights & FileSystemRights.FullControl) == FileSystemRights.FullControl);
            Assert.All(rules, rule => Assert.True(
                rule.IdentityReference == system || rule.IdentityReference == administrators,
                "Unexpected principal has access to the enrollment CA private key."));
            Assert.Equal(2, rules.Length);
        }
        finally
        {
            foreach (var certificate in matches) certificate.Dispose();
        }
    }

    [Fact]
    public void LocalApprovalPersistsAndRevocationBlocksTheNextAuthorizationCheck()
    {
        if (!OperatingSystem.IsWindows()) return;

        LocalEnrollmentCertificateAuthority.Initialize();
        using var certificate = CreateIssuedClientCertificate();
        var path = Path.Combine(Path.GetTempPath(), $"infinity-client-{Guid.NewGuid():N}.cer");
        var pin = CertificatePinning.ComputeSha256Pin(certificate);
        try
        {
            File.WriteAllBytes(path, certificate.Export(X509ContentType.Cert));
            var approvedPin = AuthorizedDeviceStore.ApproveFromLocalConsole(path);
            Assert.Equal(pin, approvedPin);

            var store = new AuthorizedDeviceStore();
            Assert.True(store.IsAuthorized(certificate));

            // Updating last-seen metadata must not recreate the key or rewrite its ACL.
            using var metadataBefore = Registry.LocalMachine.OpenSubKey(
                @"SOFTWARE\INFINITY\WindowsCompanion\AuthorizedDeviceMetadata", writable: false);
            Assert.NotNull(metadataBefore);
            var aclBefore = metadataBefore!.GetAccessControl(AccessControlSections.Access)
                .GetSecurityDescriptorSddlForm(AccessControlSections.Access);
            store.TouchLastSeen(pin);
            using var metadataAfter = Registry.LocalMachine.OpenSubKey(
                @"SOFTWARE\INFINITY\WindowsCompanion\AuthorizedDeviceMetadata", writable: false);
            Assert.NotNull(metadataAfter);
            var aclAfter = metadataAfter!.GetAccessControl(AccessControlSections.Access)
                .GetSecurityDescriptorSddlForm(AccessControlSections.Access);
            Assert.Equal(aclBefore, aclAfter);

            using (var registryKey = Registry.LocalMachine.OpenSubKey(
                @"SOFTWARE\\INFINITY\\WindowsCompanion\\AuthorizedDevices", writable: false))
            {
                Assert.NotNull(registryKey);
                AssertRegistryAcl(registryKey!, RegistryRights.ReadKey);
            }

            using (var metadataKey = Registry.LocalMachine.OpenSubKey(
                @"SOFTWARE\INFINITY\WindowsCompanion\AuthorizedDeviceMetadata", writable: false))
            {
                Assert.NotNull(metadataKey);
                AssertRegistryAcl(metadataKey!, RegistryRights.ReadKey | RegistryRights.SetValue);
            }

            // The service may update LastSeen metadata but must have read-only access
            // to the separate administrator-owned capability grant registry.
            using (var capabilitiesKey = Registry.LocalMachine.OpenSubKey(
                @"SOFTWARE\INFINITY\WindowsCompanion\AuthorizedDeviceCapabilities", writable: false))
            {
                Assert.NotNull(capabilitiesKey);
                AssertRegistryAcl(capabilitiesKey!, RegistryRights.ReadKey);
            }

            Assert.True(AuthorizedDeviceStore.RevokeFromLocalConsole(pin));
            Assert.False(store.IsAuthorized(certificate));
            Assert.False(AuthorizedDeviceStore.RevokeFromLocalConsole(pin));
        }
        finally
        {
            AuthorizedDeviceStore.RevokeFromLocalConsole(pin);
            File.Delete(path);
        }
    }

    [Fact]
    public void CertificateRotationRevokesOldPinWithoutAffectingNewApprovedCertificate()
    {
        if (!OperatingSystem.IsWindows()) return;

        LocalEnrollmentCertificateAuthority.Initialize();
        using var oldCertificate = CreateIssuedClientCertificate();
        using var newCertificate = CreateIssuedClientCertificate();
        var oldPath = Path.Combine(Path.GetTempPath(), $"infinity-old-{Guid.NewGuid():N}.cer");
        var newPath = Path.Combine(Path.GetTempPath(), $"infinity-new-{Guid.NewGuid():N}.cer");
        var oldPin = CertificatePinning.ComputeSha256Pin(oldCertificate);
        var newPin = CertificatePinning.ComputeSha256Pin(newCertificate);
        try
        {
            File.WriteAllBytes(oldPath, oldCertificate.Export(X509ContentType.Cert));
            File.WriteAllBytes(newPath, newCertificate.Export(X509ContentType.Cert));
            Assert.Equal(oldPin, AuthorizedDeviceStore.ApproveFromLocalConsole(oldPath));
            Assert.Equal(newPin, AuthorizedDeviceStore.ApproveFromLocalConsole(newPath));

            var store = new AuthorizedDeviceStore();
            Assert.True(store.IsAuthorized(oldCertificate));
            Assert.True(store.IsAuthorized(newCertificate));

            Assert.True(AuthorizedDeviceStore.RevokeFromLocalConsole(oldPin));
            Assert.False(store.IsAuthorized(oldCertificate));
            Assert.True(store.IsAuthorized(newCertificate));
        }
        finally
        {
            AuthorizedDeviceStore.RevokeFromLocalConsole(oldPin);
            AuthorizedDeviceStore.RevokeFromLocalConsole(newPin);
            File.Delete(oldPath);
            File.Delete(newPath);
        }
    }

    [Fact]
    public void ApprovalRejectsCertificateWithServerOnlyEku()
    {
        if (!OperatingSystem.IsWindows()) return;

        using var certificate = CreateCertificate(CertificatePinning.ServerAuthenticationOid);
        var path = Path.Combine(Path.GetTempPath(), $"infinity-server-{Guid.NewGuid():N}.cer");
        try
        {
            File.WriteAllBytes(path, certificate.Export(X509ContentType.Cert));
            Assert.Throws<InvalidOperationException>(() =>
                AuthorizedDeviceStore.ApproveFromLocalConsole(path));
        }
        finally
        {
            File.Delete(path);
        }
    }

    [Fact]
    public void ApprovalRejectsSelfSignedClientCertificateOutsideEnrollmentAuthority()
    {
        if (!OperatingSystem.IsWindows()) return;

        LocalEnrollmentCertificateAuthority.Initialize();
        using var certificate = CreateCertificate(CertificatePinning.ClientAuthenticationOid);
        var path = Path.Combine(Path.GetTempPath(), $"infinity-untrusted-{Guid.NewGuid():N}.cer");
        try
        {
            File.WriteAllBytes(path, certificate.Export(X509ContentType.Cert));
            Assert.Throws<InvalidOperationException>(() =>
                AuthorizedDeviceStore.ApproveFromLocalConsole(path));
        }
        finally
        {
            File.Delete(path);
        }
    }

    private static void AssertRegistryAcl(RegistryKey key, RegistryRights serviceRights)
    {
        var security = key.GetAccessControl(AccessControlSections.Access);
        Assert.True(security.AreAccessRulesProtected);

        var rules = security.GetAccessRules(true, false, typeof(SecurityIdentifier))
            .Cast<RegistryAccessRule>()
            .ToArray();
        var system = new SecurityIdentifier(WellKnownSidType.LocalSystemSid, null);
        var administrators = new SecurityIdentifier(WellKnownSidType.BuiltinAdministratorsSid, null);
        var users = new SecurityIdentifier(WellKnownSidType.BuiltinUsersSid, null);
        var serviceSid = new SecurityIdentifier(TestServiceSid);
        var expected = new HashSet<string>(StringComparer.Ordinal)
        {
            system.Value, administrators.Value, users.Value, serviceSid.Value
        };
        var actual = rules
            .Select(rule => ((SecurityIdentifier)rule.IdentityReference).Value)
            .ToHashSet(StringComparer.Ordinal);

        // Exact principal set and Allow-only rules reject unexpected grants and Deny ACEs.
        Assert.True(expected.SetEquals(actual));
        Assert.Equal(4, rules.Length);
        Assert.All(rules, rule => Assert.Equal(AccessControlType.Allow, rule.AccessControlType));
        Assert.Contains(rules, rule => rule.IdentityReference == system &&
            rule.RegistryRights == RegistryRights.FullControl);
        Assert.Contains(rules, rule => rule.IdentityReference == administrators &&
            rule.RegistryRights == RegistryRights.FullControl);
        Assert.Contains(rules, rule => rule.IdentityReference == users &&
            rule.RegistryRights == RegistryRights.ReadKey);
        Assert.Contains(rules, rule => rule.IdentityReference == serviceSid &&
            rule.RegistryRights == serviceRights);
    }

    private static X509Certificate2 CreateIssuedClientCertificate()
    {
        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var request = new CertificateRequest(
            "CN=infinity-authorized-device-test",
            key,
            HashAlgorithmName.SHA256);
        var csr = request.CreateSigningRequest();
        var issued = LocalEnrollmentCertificateAuthority.IssueClientCertificate(
            csr, "infinity-authorized-device-test");
        return new X509Certificate2(issued.ClientCertificateDer);
    }

    private static X509Certificate2 CreateCertificate(string ekuOid)
    {
        using var key = RSA.Create(2048);
        var request = new CertificateRequest(
            "CN=INFINITY authorized-device test",
            key,
            HashAlgorithmName.SHA256,
            RSASignaturePadding.Pkcs1);
        request.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(
            new OidCollection { new Oid(ekuOid) }, critical: true));
        request.CertificateExtensions.Add(new X509KeyUsageExtension(
            X509KeyUsageFlags.DigitalSignature, critical: true));
        return request.CreateSelfSigned(
            DateTimeOffset.UtcNow.AddMinutes(-1),
            DateTimeOffset.UtcNow.AddHours(1));
    }

    [Fact]
    public void DeviceCanBeListedBlockedAndReenabledButRevokedCertificateIsTerminal()
    {
        if (!OperatingSystem.IsWindows()) return;

        LocalEnrollmentCertificateAuthority.Initialize();
        using var certificate = CreateIssuedClientCertificate();
        var path = Path.Combine(Path.GetTempPath(), $"infinity-managed-{Guid.NewGuid():N}.cer");
        var pin = CertificatePinning.ComputeSha256Pin(certificate);
        try
        {
            File.WriteAllBytes(path, certificate.Export(X509ContentType.Cert));
            AuthorizedDeviceStore.ApproveFromLocalConsole(path);
            var store = new AuthorizedDeviceStore();
            var approved = store.GetDevice(pin);
            Assert.NotNull(approved);
            Assert.Equal("approved", approved!.Status);
            Assert.Equal("infinity-authorized-device-test", approved.DeviceId);
            Assert.Equal(pin, approved.Fingerprint);
            Assert.Contains(store.ListAuthorizedDevices(), item => item.Fingerprint == pin);

            Assert.True(AuthorizedDeviceStore.BlockFromLocalConsole(pin));
            Assert.False(store.IsAuthorized(certificate));
            Assert.Equal("blocked", store.GetDevice(pin)?.Status);

            Assert.True(AuthorizedDeviceStore.EnableFromLocalConsole(pin));
            Assert.True(store.IsAuthorized(certificate));
            Assert.Equal("approved", store.GetDevice(pin)?.Status);

            Assert.True(AuthorizedDeviceStore.RevokeFromLocalConsole(pin));
            Assert.False(store.IsAuthorized(certificate));
            Assert.Equal("revoked", store.GetDevice(pin)?.Status);
            Assert.False(AuthorizedDeviceStore.EnableFromLocalConsole(pin));
            Assert.False(AuthorizedDeviceStore.RevokeFromLocalConsole(pin));
        }
        finally
        {
            AuthorizedDeviceStore.RevokeFromLocalConsole(pin);
            File.Delete(path);
        }
    }

    [Fact]
    public void RemoteCapabilitiesRequireExplicitPerDeviceAdministratorGrantAndCanBeCleared()
    {
        if (!OperatingSystem.IsWindows()) return;

        LocalEnrollmentCertificateAuthority.Initialize();
        using var certificate = CreateIssuedClientCertificate();
        var path = Path.Combine(Path.GetTempPath(), $"infinity-capabilities-{Guid.NewGuid():N}.cer");
        var pin = CertificatePinning.ComputeSha256Pin(certificate);
        try
        {
            File.WriteAllBytes(path, certificate.Export(X509ContentType.Cert));
            Assert.Equal(pin, AuthorizedDeviceStore.ApproveFromLocalConsole(path));
            var store = new AuthorizedDeviceStore();

            // Newly approved and legacy devices have no remote capabilities by default.
            Assert.Empty(store.GetGrantedCapabilities(pin));
            Assert.True(AuthorizedDeviceStore.SetCapabilitiesFromLocalConsole(
                pin, new[] { "remote.display", "remote.input", "file.transfer" }));
            var granted = store.GetGrantedCapabilities(pin);
            Assert.Equal(3, granted.Count);
            Assert.Contains("remote.display", granted);
            Assert.Contains("remote.input", granted);
            Assert.Contains("file.transfer", granted);

            Assert.Throws<ArgumentException>(() =>
                AuthorizedDeviceStore.SetCapabilitiesFromLocalConsole(pin, new[] { "remote.display" }));
            Assert.Throws<ArgumentException>(() =>
                AuthorizedDeviceStore.SetCapabilitiesFromLocalConsole(pin, new[] { "unknown.capability" }));

            // Blocking clears grants; re-enabling the certificate never restores them.
            Assert.True(AuthorizedDeviceStore.BlockFromLocalConsole(pin));
            Assert.Empty(store.GetGrantedCapabilities(pin));
            Assert.True(AuthorizedDeviceStore.EnableFromLocalConsole(pin));
            Assert.Empty(store.GetGrantedCapabilities(pin));

            Assert.True(AuthorizedDeviceStore.SetCapabilitiesFromLocalConsole(pin, Array.Empty<string>()));
            Assert.Empty(store.GetGrantedCapabilities(pin));
        }
        finally
        {
            AuthorizedDeviceStore.RevokeFromLocalConsole(pin);
            File.Delete(path);
        }
    }

    [Fact]
    public void AuthenticatedDeviceCannotRevokeItsOwnAuthorization()
    {
        // Permanent device authorization changes are restricted to the elevated
        // Windows administration console. The runtime store must expose no
        // authenticated-device revocation method.
        Assert.Null(typeof(AuthorizedDeviceStore).GetMethod("RevokeAuthenticatedDevice"));
    }
}
