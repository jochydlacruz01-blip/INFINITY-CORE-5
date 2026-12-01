using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using Infinity.WindowsCompanion.Security;
using Xunit;

namespace Infinity.WindowsCompanion.Tests;

public sealed class PairingConnectionDescriptorV2Tests
{
    [Fact]
    public void SignsAndVerifiesLocatorBoundToSingleChallenge()
    {
        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP384);
        using var certificate = CreateAuthorityCertificate(key);
        var caPin = CertificatePinning.ComputeSha256Pin(certificate);
        var challenge = PairingChallengeV1.Create(key, Guid.NewGuid(), certificate.RawData, 10_000);
        var serverPin = new string('A', 64);
        var encoded = PairingConnectionDescriptorV2.Create(
            key, challenge, "infinity-pc.tailnet.ts.net", 7443, serverPin);

        Assert.True(PairingConnectionDescriptorV2.TryParseAndVerify(
            encoded, certificate, challenge, 11_000, out var descriptor));
        Assert.NotNull(descriptor);
        Assert.Equal("infinity-pc.tailnet.ts.net", descriptor!.Host);
        Assert.Equal(7443, descriptor.Port);
        Assert.Equal(caPin, Convert.ToHexString(descriptor.AuthoritySha256));
        Assert.Equal(serverPin, Convert.ToHexString(descriptor.ServerCertificateSha256));
    }

    [Fact]
    public void RejectsTamperingWrongChallengeExpiredAndInvalidHost()
    {
        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP384);
        using var certificate = CreateAuthorityCertificate(key);
        var challenge = PairingChallengeV1.Create(key, Guid.NewGuid(), certificate.RawData, 20_000);
        var encoded = PairingConnectionDescriptorV2.Create(
            key, challenge, "infinity-pc.tailnet.ts.net", 7443, new string('B', 64));

        var tampered = encoded.ToArray();
        tampered[40] ^= 0x01;
        Assert.False(PairingConnectionDescriptorV2.TryParseAndVerify(
            tampered, certificate, challenge, 21_000, out _));
        Assert.False(PairingConnectionDescriptorV2.TryParseAndVerify(
            encoded, certificate, challenge with { RequestId = Guid.NewGuid().ToString("D") },
            21_000, out _));
        Assert.False(PairingConnectionDescriptorV2.TryParseAndVerify(
            encoded, certificate, challenge, challenge.ExpiresAtUnixMs, out _));
        Assert.Throws<ArgumentException>(() => PairingConnectionDescriptorV2.Create(
            key, challenge, "192.168.1.10", 7443, new string('B', 64)));
    }

    [Theory]
    [InlineData("host")]
    [InlineData("host/path.example")]
    [InlineData("bad..tailnet.ts.net")]
    [InlineData("-bad.tailnet.ts.net")]
    [InlineData("127.0.0.1")]
    [InlineData("example.com")]
    [InlineData("pc.tailnet.example")]
    public void RejectsNonTailscaleDnsLocator(string host)
    {
        Assert.Null(PairingConnectionDescriptorV2.NormalizeDnsHost(host));
    }

    private static X509Certificate2 CreateAuthorityCertificate(ECDsa key)
    {
        var request = new CertificateRequest(
            "CN=INFINITY CONNECT Test CA", key, HashAlgorithmName.SHA384);
        request.CertificateExtensions.Add(new X509BasicConstraintsExtension(true, false, 0, true));
        request.CertificateExtensions.Add(new X509KeyUsageExtension(
            X509KeyUsageFlags.KeyCertSign | X509KeyUsageFlags.CrlSign, true));
        return request.CreateSelfSigned(DateTimeOffset.UtcNow.AddMinutes(-1), DateTimeOffset.UtcNow.AddDays(1));
    }
}
