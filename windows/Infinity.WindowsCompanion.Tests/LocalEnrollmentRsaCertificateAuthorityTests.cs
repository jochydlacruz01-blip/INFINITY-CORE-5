using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using Infinity.WindowsCompanion.Security;
using Xunit;

namespace Infinity.WindowsCompanion.Tests;

public sealed class LocalEnrollmentRsaCertificateAuthorityTests
{
    [Fact]
    public void RequiresNonExportableRsaCngSigningKeys()
    {
        if (!OperatingSystem.IsWindows()) return;

        var protectedParameters = new CngKeyCreationParameters
        {
            ExportPolicy = CngExportPolicies.None,
            KeyUsage = CngKeyUsages.Signing
        };
        using var protectedKey = CngKey.Create(CngAlgorithm.Rsa, null, protectedParameters);
        using var protectedRsa = new RSACng(protectedKey);
        LocalEnrollmentRsaCertificateAuthority.ValidateNonExportablePrivateKey(protectedRsa);

        var exportableParameters = new CngKeyCreationParameters
        {
            ExportPolicy = CngExportPolicies.AllowExport,
            KeyUsage = CngKeyUsages.Signing
        };
        using var exportableKey = CngKey.Create(CngAlgorithm.Rsa, null, exportableParameters);
        using var exportableRsa = new RSACng(exportableKey);
        Assert.Throws<CryptographicException>(() =>
            LocalEnrollmentRsaCertificateAuthority.ValidateNonExportablePrivateKey(exportableRsa));
    }

    [Fact]
    public void RecreatesIdenticalClientCertificateFromTheSamePersistedRsaIssuanceIntent()
    {
        if (!OperatingSystem.IsWindows()) return;

        using var authorityKey = RSA.Create(3072);
        var authorityRequest = new CertificateRequest(
            "CN=INFINITY deterministic test RSA CA",
            authorityKey,
            HashAlgorithmName.SHA256,
            RSASignaturePadding.Pkcs1);
        authorityRequest.CertificateExtensions.Add(new X509BasicConstraintsExtension(true, false, 0, true));
        authorityRequest.CertificateExtensions.Add(new X509KeyUsageExtension(
            X509KeyUsageFlags.KeyCertSign | X509KeyUsageFlags.CrlSign, true));
        using var authority = authorityRequest.CreateSelfSigned(
            DateTimeOffset.UtcNow.AddMinutes(-5), DateTimeOffset.UtcNow.AddYears(1));

        using var clientKey = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var csrRequest = new CertificateRequest("CN=deterministic-device", clientKey, HashAlgorithmName.SHA256);
        var csr = csrRequest.CreateSigningRequest();
        var requestId = Guid.NewGuid();
        var csrHash = Convert.ToHexString(SHA256.HashData(csr));
        var authorityHash = CertificatePinning.ComputeSha256Pin(authority);
        var serial = RandomNumberGenerator.GetBytes(16);
        serial[0] &= 0x7F;
        if (serial.All(value => value == 0)) serial[^1] = 1;
        var now = DateTimeOffset.UtcNow;
        var intent = new PersistentEnrollmentRequestStore.CertificateIssuanceIntent(
            requestId, csrHash, authorityHash, Convert.ToHexString(serial),
            now.AddMinutes(-2).ToUnixTimeMilliseconds(),
            now.AddDays(90).ToUnixTimeMilliseconds(),
            now.ToUnixTimeMilliseconds());

        var first = LocalEnrollmentRsaCertificateAuthority.CreateClientCertificate(
            csr, "deterministic-device", authority, authorityKey, intent);
        var second = LocalEnrollmentRsaCertificateAuthority.CreateClientCertificate(
            csr, "deterministic-device", authority, authorityKey, intent);

        Assert.Equal(first.ClientCertificateDer, second.ClientCertificateDer);
        Assert.Equal(first.CertificateChainDer, second.CertificateChainDer);
        Assert.Equal(first.ClientCertificateSha256, second.ClientCertificateSha256);
        Assert.Equal(first.AuthoritySha256, second.AuthoritySha256);

        using var leaf = new X509Certificate2(first.ClientCertificateDer);
        Assert.Equal("CN=deterministic-device", leaf.Subject);
        Assert.Equal(authority.Subject, leaf.Issuer);
        Assert.Equal(intent.NotBeforeUnixMs / 1000, new DateTimeOffset(leaf.NotBefore.ToUniversalTime()).ToUnixTimeSeconds());
        Assert.Equal(intent.NotAfterUnixMs / 1000, new DateTimeOffset(leaf.NotAfter.ToUniversalTime()).ToUnixTimeSeconds());

        CryptographicOperations.ZeroMemory(csr);
        CryptographicOperations.ZeroMemory(serial);
        CryptographicOperations.ZeroMemory(first.ClientCertificateDer);
        CryptographicOperations.ZeroMemory(first.CertificateChainDer);
        CryptographicOperations.ZeroMemory(second.ClientCertificateDer);
        CryptographicOperations.ZeroMemory(second.CertificateChainDer);
    }
}
