using System.Buffers.Binary;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using Infinity.WindowsCompanion.Security;
using Xunit;

namespace Infinity.WindowsCompanion.Tests;

public sealed class PairingConnectionDescriptorV3Tests
{
    [Fact]
    public void SignsBothAuthorityPinsIntoTheV3Locator()
    {
        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP384);
        using var certificate = CreateAuthorityCertificate(key);
        var pairingPin = CertificatePinning.ComputeSha256Pin(certificate);
        var challenge = PairingChallengeV1.Create(key, Guid.NewGuid(), certificate.RawData, 30_000);
        var serverPin = new string('A', 64);
        var clientPin = new string('B', 64);
        var encoded = PairingConnectionDescriptorV3.Create(
            key, challenge, "infinity-pc.tailnet.ts.net", 7443, serverPin, clientPin);

        Assert.True(PairingConnectionDescriptorV3.TryParseAndVerify(
            encoded, certificate, challenge, 31_000, out var descriptor));
        Assert.NotNull(descriptor);
        Assert.Equal(pairingPin, Convert.ToHexString(descriptor!.PairingAuthoritySha256));
        Assert.Equal(clientPin, Convert.ToHexString(descriptor.ClientAuthoritySha256));
        Assert.Equal(serverPin, Convert.ToHexString(descriptor.ServerCertificateSha256));
        Assert.Equal((ushort)3, BinaryPrimitives.ReadUInt16BigEndian(encoded.AsSpan(8, 2)));
    }

    [Fact]
    public void RejectsTamperingOfEitherAuthorityPinAndWrongChallenge()
    {
        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP384);
        using var certificate = CreateAuthorityCertificate(key);
        var challenge = PairingChallengeV1.Create(key, Guid.NewGuid(), certificate.RawData, 40_000);
        var encoded = PairingConnectionDescriptorV3.Create(
            key, challenge, "infinity-pc.tailnet.ts.net", 7443,
            new string('C', 64), new string('D', 64));

        var tampered = encoded.ToArray();
        tampered[^10] ^= 0x01;
        Assert.False(PairingConnectionDescriptorV3.TryParseAndVerify(
            tampered, certificate, challenge, 41_000, out _));
        Assert.False(PairingConnectionDescriptorV3.TryParseAndVerify(
            encoded, certificate, challenge with { RequestId = Guid.NewGuid().ToString("D") },
            41_000, out _));
    }

    private static X509Certificate2 CreateAuthorityCertificate(ECDsa key)
    {
        var request = new CertificateRequest(
            "CN=INFINITY CONNECT Test Pairing CA", key, HashAlgorithmName.SHA384);
        request.CertificateExtensions.Add(new X509BasicConstraintsExtension(true, false, 0, true));
        request.CertificateExtensions.Add(new X509KeyUsageExtension(
            X509KeyUsageFlags.KeyCertSign | X509KeyUsageFlags.CrlSign, true));
        return request.CreateSelfSigned(DateTimeOffset.UtcNow.AddMinutes(-1), DateTimeOffset.UtcNow.AddDays(1));
    }
}
