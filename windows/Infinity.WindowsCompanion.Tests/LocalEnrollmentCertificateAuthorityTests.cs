using System.Security.Cryptography;
using Infinity.WindowsCompanion.Security;
using Xunit;

namespace Infinity.WindowsCompanion.Tests;

public sealed class LocalEnrollmentCertificateAuthorityTests
{
    [Fact]
    public void AcceptsOnlyNonExportableWindowsCngPrivateKeys()
    {
        if (!OperatingSystem.IsWindows()) return;

        var protectedParameters = new CngKeyCreationParameters
        {
            ExportPolicy = CngExportPolicies.None,
            KeyUsage = CngKeyUsages.Signing
        };
        using var protectedKey = CngKey.Create(CngAlgorithm.ECDsaP384, null, protectedParameters);
        using var protectedEcdsa = new ECDsaCng(protectedKey);
        LocalEnrollmentCertificateAuthority.ValidateNonExportablePrivateKey(protectedEcdsa);

        var exportableParameters = new CngKeyCreationParameters
        {
            ExportPolicy = CngExportPolicies.AllowExport,
            KeyUsage = CngKeyUsages.Signing
        };
        using var exportableKey = CngKey.Create(CngAlgorithm.ECDsaP384, null, exportableParameters);
        using var exportableEcdsa = new ECDsaCng(exportableKey);
        Assert.Throws<CryptographicException>(() =>
            LocalEnrollmentCertificateAuthority.ValidateNonExportablePrivateKey(exportableEcdsa));
    }
}
