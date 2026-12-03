using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text.Json;
using Microsoft.Win32;
using Infinity.WindowsCompanion.Security;
using Xunit;

namespace Infinity.WindowsCompanion.Tests;

public sealed class PairingRequestV1Tests : IDisposable
{
    private readonly string registryPath = $@"SOFTWARE\INFINITY\Tests\PairingReplay-{Guid.NewGuid():N}";
    private readonly string enrollmentRegistryPath = $@"SOFTWARE\INFINITY\Tests\EnrollmentQueue-{Guid.NewGuid():N}";

    [Fact]
    public void VerifiesSignedChallengeCsrAndProofThenRejectsReplayAcrossStoreInstances()
    {
        using var fixture = new Fixture();
        var payload = fixture.CreateRequest();
        var first = PairingRequestV1.VerifyAndConsume(
            payload, fixture.CaCertificate.RawData, fixture.CompanionId,
            new PairingReplayStore(registryPath), fixture.Now);
        Assert.Equal(fixture.AndroidDeviceId, first.AndroidDeviceId);
        Assert.Equal(Convert.ToHexString(SHA256.HashData(fixture.CsrDer)), first.CsrSha256);

        Assert.Throws<CryptographicException>(() => PairingRequestV1.VerifyAndConsume(
            payload, fixture.CaCertificate.RawData, fixture.CompanionId,
            new PairingReplayStore(registryPath), fixture.Now));
    }

    [Fact]
    public void OnlineIntakePersistsOnlyCryptographicallyVerifiedPendingRequests()
    {
        using var fixture = new Fixture();
        var payload = fixture.CreateRequest();
        var accepted = EnrollmentRequestIntake.Accept(
            payload, fixture.CaCertificate.RawData, fixture.CompanionId,
            new PairingReplayStore(registryPath),
            new PersistentEnrollmentRequestStore(enrollmentRegistryPath),
            fixture.Now);

        Assert.Equal(fixture.AndroidDeviceId, accepted.AndroidDeviceId);
        var rows = new PersistentEnrollmentRequestStore(enrollmentRegistryPath).List();
        try
        {
            var row = Assert.Single(rows);
            Assert.Equal(accepted.RequestId, row.RequestId);
            Assert.Equal(PersistentEnrollmentRequestStore.RequestState.Pending, row.State);
            Assert.Equal(Convert.ToHexString(SHA256.HashData(fixture.CsrDer)), row.CsrSha256);
            Assert.Equal(fixture.CsrDer, row.CsrDer);
        }
        finally
        {
            foreach (var row in rows) CryptographicOperations.ZeroMemory(row.CsrDer);
        }
    }

    [Fact]
    public void OnlineIntakeRejectsOversizeBeforeConsumingChallenge()
    {
        using var fixture = new Fixture();
        var payload = fixture.CreateRequest();
        var replay = new PairingReplayStore(registryPath);
        var queue = new PersistentEnrollmentRequestStore(enrollmentRegistryPath);
        Assert.Throws<CryptographicException>(() => EnrollmentRequestIntake.Accept(
            new byte[PairingRequestV1.MaximumRequestBytes + 1], fixture.CaCertificate.RawData,
            fixture.CompanionId, replay, queue, fixture.Now));
        var accepted = EnrollmentRequestIntake.Accept(
            payload, fixture.CaCertificate.RawData, fixture.CompanionId, replay, queue, fixture.Now);
        Assert.Equal(fixture.AndroidDeviceId, accepted.AndroidDeviceId);
    }

    [Fact]
    public void OnlineIntakeRejectsReplayAndDoesNotDuplicateQueueEntries()
    {
        using var fixture = new Fixture();
        var payload = fixture.CreateRequest();
        var replay = new PairingReplayStore(registryPath);
        var queue = new PersistentEnrollmentRequestStore(enrollmentRegistryPath);
        EnrollmentRequestIntake.Accept(payload, fixture.CaCertificate.RawData,
            fixture.CompanionId, replay, queue, fixture.Now);
        Assert.Throws<CryptographicException>(() => EnrollmentRequestIntake.Accept(
            payload, fixture.CaCertificate.RawData, fixture.CompanionId, replay, queue, fixture.Now));
        var rows = queue.List();
        try { Assert.Single(rows); }
        finally { foreach (var row in rows) CryptographicOperations.ZeroMemory(row.CsrDer); }
    }

    [Fact]
    public async Task ConcurrentSubmissionsConsumeChallengeExactlyOnce()
    {
        using var fixture = new Fixture();
        var payload = fixture.CreateRequest();
        var results = await Task.WhenAll(Enumerable.Range(0, 8).Select(_ => Task.Run(() =>
        {
            try
            {
                PairingRequestV1.VerifyAndConsume(
                    payload, fixture.CaCertificate.RawData, fixture.CompanionId,
                    new PairingReplayStore(registryPath), fixture.Now);
                return true;
            }
            catch (CryptographicException) { return false; }
        })));
        Assert.Equal(1, results.Count(value => value));
    }

    [Fact]
    public void RejectsAlteredProofAndMalformedOrDuplicateJsonFields()
    {
        using var fixture = new Fixture();
        var payload = fixture.CreateRequest();
        var json = System.Text.Encoding.UTF8.GetString(payload);
        var altered = json.Replace("\"proofSignature\":\"", "\"proofSignature\":\"A", StringComparison.Ordinal);
        Assert.Throws<CryptographicException>(() => PairingRequestV1.VerifyAndConsume(
            System.Text.Encoding.UTF8.GetBytes(altered), fixture.CaCertificate.RawData,
            fixture.CompanionId, new PairingReplayStore(registryPath), fixture.Now));

        var duplicate = json.Replace("\"protocolVersion\":1,", "\"protocolVersion\":1,\"protocolVersion\":1,", StringComparison.Ordinal);
        Assert.Throws<CryptographicException>(() => PairingRequestV1.VerifyAndConsume(
            System.Text.Encoding.UTF8.GetBytes(duplicate), fixture.CaCertificate.RawData,
            fixture.CompanionId, new PairingReplayStore(registryPath), fixture.Now));
    }

    [Fact]
    public void DurableQueueSurvivesInterruptionBeforeReplayCommitAndCanBeResumed()
    {
        using var fixture = new Fixture();
        var payload = fixture.CreateRequest();
        var replay = new PairingReplayStore(registryPath);
        var queue = new PersistentEnrollmentRequestStore(enrollmentRegistryPath);

        // Simulate the process stopping immediately after the durable queue write but
        // before the replay nonce is committed.
        Assert.Throws<InvalidOperationException>(() => PairingRequestV1.VerifyAndConsume(
            payload, fixture.CaCertificate.RawData, fixture.CompanionId, replay, fixture.Now,
            persistBeforeReplayCommit: request =>
            {
                queue.SavePending(request, fixture.Now);
                throw new InvalidOperationException("Simulated interruption after durable persistence.");
            }));

        var reopenedQueue = new PersistentEnrollmentRequestStore(enrollmentRegistryPath);
        var saved = Assert.Single(reopenedQueue.List());
        try
        {
            Assert.Equal(fixture.AndroidDeviceId, saved.AndroidDeviceId);
            Assert.Equal(PersistentEnrollmentRequestStore.RequestState.Pending, saved.State);
        }
        finally { CryptographicOperations.ZeroMemory(saved.CsrDer); }

        // Replaying the same signed request cannot create a second record; Windows can
        // resume the already-persisted request from its local approval panel.
        Assert.Throws<EnrollmentRequestConflictException>(() => EnrollmentRequestIntake.Accept(
            payload, fixture.CaCertificate.RawData, fixture.CompanionId,
            new PairingReplayStore(registryPath), reopenedQueue, fixture.Now));
        var rows = reopenedQueue.List();
        try
        {
            var only = Assert.Single(rows);
            Assert.Equal(PersistentEnrollmentRequestStore.RequestState.Pending, only.State);
        }
        finally { foreach (var row in rows) CryptographicOperations.ZeroMemory(row.CsrDer); }
    }

    public void Dispose()
    {
        try { Registry.LocalMachine.DeleteSubKeyTree(registryPath, throwOnMissingSubKey: false); }
        catch (UnauthorizedAccessException) { }
        try { Registry.LocalMachine.DeleteSubKeyTree(enrollmentRegistryPath, throwOnMissingSubKey: false); }
        catch (UnauthorizedAccessException) { }
    }

    private sealed class Fixture : IDisposable
    {
        private readonly ECDsa caKey = ECDsa.Create(ECCurve.NamedCurves.nistP384);
        private readonly ECDsa androidKey = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        public readonly Guid CompanionId = Guid.NewGuid();
        public readonly Guid AndroidDeviceId = Guid.NewGuid();
        public readonly long Now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        public readonly X509Certificate2 CaCertificate;
        public readonly byte[] CsrDer;

        public Fixture()
        {
            var caRequest = new CertificateRequest("CN=INFINITY Pairing Test CA", caKey, HashAlgorithmName.SHA384);
            caRequest.CertificateExtensions.Add(new X509BasicConstraintsExtension(true, false, 0, critical: true));
            caRequest.CertificateExtensions.Add(new X509KeyUsageExtension(
                X509KeyUsageFlags.KeyCertSign | X509KeyUsageFlags.CrlSign, critical: true));
            CaCertificate = caRequest.CreateSelfSigned(
                DateTimeOffset.UtcNow.AddMinutes(-2), DateTimeOffset.UtcNow.AddDays(1));
            var csrRequest = new CertificateRequest(
                $"CN={AndroidDeviceId:D}", androidKey, HashAlgorithmName.SHA256);
            CsrDer = csrRequest.CreateSigningRequest();
        }

        public byte[] CreateRequest()
        {
            var challenge = PairingChallengeV1.Create(
                caKey, CompanionId, CaCertificate.RawData, Now);
            var nonce = DecodeBase64Url(challenge.Nonce);
            var caHash = Convert.FromHexString(challenge.CaSha256);
            var challengeInput = PairingChallengeV1.GetSignatureInput(challenge, nonce, caHash);
            var transcript = EnrollmentProofV1.BuildSignatureInput(
                challengeInput, AndroidDeviceId, CsrDer);
            var proof = androidKey.SignData(
                transcript, HashAlgorithmName.SHA256, DSASignatureFormat.Rfc3279DerSequence);
            var request = JsonSerializer.SerializeToUtf8Bytes(new
            {
                protocolVersion = 1,
                challenge,
                androidDeviceId = AndroidDeviceId.ToString("D"),
                csrDer = EncodeBase64Url(CsrDer),
                proofSignature = EncodeBase64Url(proof)
            });
            CryptographicOperations.ZeroMemory(nonce);
            CryptographicOperations.ZeroMemory(caHash);
            CryptographicOperations.ZeroMemory(challengeInput);
            CryptographicOperations.ZeroMemory(transcript);
            CryptographicOperations.ZeroMemory(proof);
            return request;
        }

        public void Dispose()
        {
            caKey.Dispose();
            androidKey.Dispose();
            CaCertificate.Dispose();
            CryptographicOperations.ZeroMemory(CsrDer);
        }
    }

    private static byte[] DecodeBase64Url(string value)
    {
        var normalized = value.Replace('-', '+').Replace('_', '/');
        normalized += new string('=', (4 - normalized.Length % 4) % 4);
        return Convert.FromBase64String(normalized);
    }

    private static string EncodeBase64Url(ReadOnlySpan<byte> value) =>
        Convert.ToBase64String(value).TrimEnd('=').Replace('+', '-').Replace('/', '_');
}
