using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using Infinity.WindowsCompanion.Security;
using Xunit;

namespace Infinity.WindowsCompanion.Tests;

public sealed class LocalEnrollmentCertificateAuthorityTests
{
    [Fact]
    public void CreatesAuthorityDirectlyWithNonExportableMachineScopedCngKey()
    {
        if (!OperatingSystem.IsWindows()) return;

        var keyName = $"INFINITY-TEST-ECDSA-CA-{Guid.NewGuid():N}";
        try
        {
            using var authority = LocalEnrollmentCertificateAuthority.CreateMachineAuthorityCertificate(
                "CN=INFINITY direct CNG test authority", keyName);
            Assert.True(authority.HasPrivateKey);
            Assert.Equal(authority.Subject, authority.Issuer);
            Assert.True(authority.Extensions.OfType<X509BasicConstraintsExtension>()
                .Single().CertificateAuthority);

            using var privateKey = authority.GetECDsaPrivateKey();
            var cngPrivateKey = Assert.IsType<ECDsaCng>(privateKey);
            Assert.True(cngPrivateKey.Key.IsMachineKey);
            Assert.Equal(CngExportPolicies.None, cngPrivateKey.Key.ExportPolicy);
            Assert.True(CertificatePinning.IsValidSha256Pin(CertificatePinning.ComputeSha256Pin(authority)));
        }
        finally
        {
            try
            {
                using var persistedKey = CngKey.Open(
                    keyName, CngProvider.MicrosoftSoftwareKeyStorageProvider, CngKeyOpenOptions.MachineKey);
                persistedKey.Delete();
            }
            catch (CryptographicException)
            {
                // The key may not have been created if initialization failed early.
            }
        }
    }

    [Fact]
    public void AcceptsOnlyNonExportableMachineScopedWindowsCngPrivateKeys()
    {
        if (!OperatingSystem.IsWindows()) return;

        var protectedKeyName = $"INFINITY-TEST-ECDSA-{Guid.NewGuid():N}";
        var protectedParameters = new CngKeyCreationParameters
        {
            KeyCreationOptions = CngKeyCreationOptions.MachineKey,
            Provider = CngProvider.MicrosoftSoftwareKeyStorageProvider,
            ExportPolicy = CngExportPolicies.None,
            KeyUsage = CngKeyUsages.Signing
        };
        var protectedKey = CngKey.Create(CngAlgorithm.ECDsaP384, protectedKeyName, protectedParameters);
        try
        {
            Assert.True(protectedKey.IsMachineKey);
            using (var protectedEcdsa = new ECDsaCng(protectedKey))
                LocalEnrollmentCertificateAuthority.ValidateNonExportablePrivateKey(protectedEcdsa);
        }
        finally
        {
            protectedKey.Delete();
            protectedKey.Dispose();
        }

        var exportableKeyName = $"INFINITY-TEST-ECDSA-EXPORTABLE-{Guid.NewGuid():N}";
        var exportableParameters = new CngKeyCreationParameters
        {
            KeyCreationOptions = CngKeyCreationOptions.MachineKey,
            Provider = CngProvider.MicrosoftSoftwareKeyStorageProvider,
            ExportPolicy = CngExportPolicies.AllowExport,
            KeyUsage = CngKeyUsages.Signing
        };
        var exportableKey = CngKey.Create(CngAlgorithm.ECDsaP384, exportableKeyName, exportableParameters);
        try
        {
            using var exportableEcdsa = new ECDsaCng(exportableKey);
            Assert.Throws<CryptographicException>(() =>
                LocalEnrollmentCertificateAuthority.ValidateNonExportablePrivateKey(exportableEcdsa));
        }
        finally
        {
            exportableKey.Delete();
            exportableKey.Dispose();
        }

        var userKeyName = $"INFINITY-TEST-ECDSA-USER-{Guid.NewGuid():N}";
        var userParameters = new CngKeyCreationParameters
        {
            KeyCreationOptions = CngKeyCreationOptions.None,
            Provider = CngProvider.MicrosoftSoftwareKeyStorageProvider,
            ExportPolicy = CngExportPolicies.None,
            KeyUsage = CngKeyUsages.Signing
        };
        using var userKey = CngKey.Create(CngAlgorithm.ECDsaP384, userKeyName, userParameters);
        using var userEcdsa = new ECDsaCng(userKey);
        Assert.Throws<CryptographicException>(() =>
            LocalEnrollmentCertificateAuthority.ValidateNonExportablePrivateKey(userEcdsa));
    }
}
