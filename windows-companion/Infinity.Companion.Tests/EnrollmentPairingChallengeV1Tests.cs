using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using Xunit;

public sealed class EnrollmentPairingChallengeV1Tests
{
    [Fact]
    public void ValidP256SignedChallengeIsAccepted()
    {
        using var ca = CreateCa();
        using var key = ca.GetECDsaPrivateKey()!;
        var challenge = CreateChallenge(ca, key);
        Assert.True(challenge.Verify(ca, CompanionCrypto.Sha256(ca.RawData),
            challenge.CompanionDeviceId, DateTimeOffset.FromUnixTimeMilliseconds(challenge.IssuedAtUnixMs + 1000)));
    }

    [Fact]
    public void TamperedNonceAndWrongCompanionAreRejected()
    {
        using var ca = CreateCa();
        using var key = ca.GetECDsaPrivateKey()!;
        var challenge = CreateChallenge(ca, key);
        var changed = challenge with { Nonce = RandomNumberGenerator.GetBytes(32) };
        var now = DateTimeOffset.FromUnixTimeMilliseconds(challenge.IssuedAtUnixMs + 1000);
        Assert.False(changed.Verify(ca, CompanionCrypto.Sha256(ca.RawData), challenge.CompanionDeviceId, now));
        Assert.False(challenge.Verify(ca, CompanionCrypto.Sha256(ca.RawData), Guid.NewGuid(), now));
    }

    [Fact]
    public void ExpiredChallengeAndWrongCaPinAreRejected()
    {
        using var ca = CreateCa();
        using var key = ca.GetECDsaPrivateKey()!;
        var challenge = CreateChallenge(ca, key);
        Assert.False(challenge.Verify(ca, new string('A', 64), challenge.CompanionDeviceId,
            DateTimeOffset.FromUnixTimeMilliseconds(challenge.ExpiresAtUnixMs)));
    }

    [Fact]
    public void ParserRejectsDuplicateUnknownAndOversizedFields()
    {
        using var ca = CreateCa();
        using var key = ca.GetECDsaPrivateKey()!;
        var challenge = CreateChallenge(ca, key);
        var json = ToJson(challenge);
        Assert.Null(EnrollmentPairingChallengeV1.Parse(Encoding.UTF8.GetBytes(json.Replace("\"protocolVersion\":1,", "\"protocolVersion\":1,\"protocolVersion\":1,"))));
        Assert.Null(EnrollmentPairingChallengeV1.Parse(Encoding.UTF8.GetBytes(json.Replace("\"signature\":", "\"extra\":\"x\",\"signature\":"))));
        Assert.Null(EnrollmentPairingChallengeV1.Parse(new byte[EnrollmentPairingChallengeV1.MaxPayloadBytes + 1]));
    }

    [Fact]
    public void ProofOfPossessionRequiresMatchingP256CsrKey()
    {
        using var ca = CreateCa();
        using var caKey = ca.GetECDsaPrivateKey()!;
        using var deviceKey = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var deviceId = Guid.NewGuid().ToString("D");
        var challenge = CreateChallenge(ca, caKey);
        var request = new CertificateRequest($"CN={deviceId}", deviceKey, HashAlgorithmName.SHA256);
        var csr = request.CreateSigningRequest();
        var challengeInput = EnrollmentPairingChallengeV1.SignatureInput(challenge);
        var csrHash = SHA256.HashData(csr);
        var domain = Encoding.ASCII.GetBytes("INFINITY-CONNECT-ENROLLMENT-PROOF-V1\0");
        var transcript = domain.Concat(challengeInput)
            .Concat(Convert.FromHexString(Guid.ParseExact(deviceId, "D").ToString("N")))
            .Concat(csrHash).ToArray();
        var proof = deviceKey.SignData(transcript, HashAlgorithmName.SHA256, DSASignatureFormat.Rfc3279DerSequence);

        Assert.True(EnrollmentProofV1.Verify(challenge, deviceId, csr, proof));
        Assert.False(EnrollmentProofV1.Verify(challenge, "another-device", csr, proof));
    }

    private static X509Certificate2 CreateCa()
    {
        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var request = new CertificateRequest("CN=INFINITY-TEST-CA", key, HashAlgorithmName.SHA256);
        request.CertificateExtensions.Add(new X509BasicConstraintsExtension(true, true, 0, true));
        request.CertificateExtensions.Add(new X509KeyUsageExtension(X509KeyUsageFlags.KeyCertSign | X509KeyUsageFlags.CrlSign, true));
        return request.CreateSelfSigned(DateTimeOffset.UtcNow.AddMinutes(-1), DateTimeOffset.UtcNow.AddDays(30));
    }

    private static EnrollmentPairingChallengeV1 CreateChallenge(X509Certificate2 ca, ECDsa key)
    {
        var now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        var challenge = new EnrollmentPairingChallengeV1(1, Guid.NewGuid(), Guid.NewGuid(),
            now, now + 60_000, RandomNumberGenerator.GetBytes(32),
            SHA256.HashData(ca.RawData), new byte[8]);
        var signature = key.SignData(EnrollmentPairingChallengeV1.SignatureInput(challenge),
            HashAlgorithmName.SHA256, DSASignatureFormat.Rfc3279DerSequence);
        return challenge with { Signature = signature };
    }

    private static string ToJson(EnrollmentPairingChallengeV1 c) =>
        $$"""{"protocolVersion":1,"requestId":"{{c.RequestId:D}}","companionDeviceId":"{{c.CompanionDeviceId:D}}","issuedAtUnixMs":{{c.IssuedAtUnixMs}},"expiresAtUnixMs":{{c.ExpiresAtUnixMs}},"nonce":"{{Convert.ToBase64String(c.Nonce).TrimEnd('=').Replace('+','-').Replace('/','_')}}","caSha256":"{{Convert.ToHexString(c.CaSha256)}}","signature":"{{Convert.ToBase64String(c.Signature).TrimEnd('=').Replace('+','-').Replace('/','_')}}"}""";
}
