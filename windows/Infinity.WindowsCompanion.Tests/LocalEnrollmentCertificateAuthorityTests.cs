using System.Security.Cryptography;
using Infinity.WindowsCompanion.Security;
using Xunit;

namespace Infinity.WindowsCompanion.Tests;

public sealed class LocalEnrollmentCertificateAuthorityTests
{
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
