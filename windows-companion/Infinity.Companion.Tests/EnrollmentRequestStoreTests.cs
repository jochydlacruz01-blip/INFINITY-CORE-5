using System.Security.Cryptography;
using System.Text;
using Xunit;

public sealed class EnrollmentRequestStoreTests
{
    [Fact]
    public void PendingRequestAndConsumedNonceSurviveRestart()
    {
        var path = NewPath();
        var time = new ManualTimeProvider(DateTimeOffset.Parse("2026-11-30T20:00:00Z"));
        var id = Guid.NewGuid();
        var nonce = RandomNumberGenerator.GetBytes(32);
        var csr = new byte[] { 1, 2, 3, 4 };
        var proof = new byte[] { 5, 6, 7, 8, 9, 10, 11, 12 };
        try
        {
            var first = new EnrollmentRequestStore(path, time);
            Assert.True(first.TryCreatePending(id, "tablet-001", Encoding.UTF8.GetBytes("{}"), csr, proof, nonce, time.GetUtcNow().AddMinutes(5), time.GetUtcNow().AddHours(24)));
            var restarted = new EnrollmentRequestStore(path, time);
            Assert.Equal(EnrollmentRequestStatus.Pending, restarted.Get(id)!.Status);
            Assert.Single(restarted.List());
            Assert.False(restarted.TryCreatePending(Guid.NewGuid(), "tablet-002", Encoding.UTF8.GetBytes("{}"), csr, proof, nonce,
                time.GetUtcNow().AddMinutes(5), time.GetUtcNow().AddHours(24)));
            Assert.True(restarted.TryGetPendingMaterial(id, out var material));
            Assert.Equal(Encoding.UTF8.GetBytes("{}"), material!.ChallengePayload);
            Assert.Equal(csr, material.CsrDer);
            Assert.Equal(proof, material.ProofSignature);
        }
        finally { DeletePath(path); }
    }

    [Fact]
    public void ExactSubmissionRetryMatchesAfterPairingChallengeExpires()
    {
        var path = NewPath();
        var time = new ManualTimeProvider(DateTimeOffset.Parse("2026-11-30T20:00:00Z"));
        var id = Guid.NewGuid();
        const string deviceId = "tablet-idempotent";
        var challenge = Encoding.UTF8.GetBytes("{\"challenge\":\"original\"}");
        var csr = new byte[] { 1, 3, 5, 7 };
        var proof = new byte[] { 2, 4, 6, 8, 10, 12, 14, 16 };
        var nonce = RandomNumberGenerator.GetBytes(32);
        try
        {
            var store = new EnrollmentRequestStore(path, time);
            Assert.True(store.TryCreatePending(id, deviceId, challenge, csr, proof, nonce,
                time.GetUtcNow().AddMinutes(5), time.GetUtcNow().AddHours(24)));
            Assert.True(store.TryCreatePending(id, deviceId, challenge, csr, proof, nonce,
                time.GetUtcNow().AddMinutes(5), time.GetUtcNow().AddHours(24)));

            time.Advance(TimeSpan.FromMinutes(6));
            Assert.True(store.TryMatchExistingSubmission(
                id, deviceId, challenge, csr, proof, nonce, out var snapshot));
            Assert.Equal(EnrollmentRequestStatus.Pending, snapshot!.Status);
            Assert.False(store.TryMatchExistingSubmission(
                id, deviceId, challenge, new byte[] { 1, 3, 5, 8 }, proof, nonce, out _));
            Assert.False(store.TryMatchExistingSubmission(
                Guid.NewGuid(), deviceId, challenge, csr, proof, nonce, out _));
        }
        finally { DeletePath(path); }
    }

    [Fact]
    public void SameRequestIdWithDifferentSubmissionIsRejected()
    {
        var path = NewPath();
        var time = new ManualTimeProvider(DateTimeOffset.Parse("2026-11-30T20:00:00Z"));
        var id = Guid.NewGuid();
        var challenge = Encoding.UTF8.GetBytes("{\"challenge\":\"original\"}");
        var nonce = RandomNumberGenerator.GetBytes(32);
        try
        {
            var store = new EnrollmentRequestStore(path, time);
            Assert.True(store.TryCreatePending(id, "tablet-idempotent-2", challenge,
                new byte[] { 1, 2, 3 }, new byte[8], nonce,
                time.GetUtcNow().AddMinutes(5), time.GetUtcNow().AddHours(24)));
            Assert.False(store.TryCreatePending(id, "tablet-idempotent-2", challenge,
                new byte[] { 1, 2, 4 }, new byte[8], nonce,
                time.GetUtcNow().AddMinutes(5), time.GetUtcNow().AddHours(24)));
        }
        finally { DeletePath(path); }
    }

    [Fact]
    public void ExpiredPendingRequestCannotBeApprovedOrDownloaded()
    {
        var path = NewPath();
        var time = new ManualTimeProvider(DateTimeOffset.Parse("2026-11-30T20:00:00Z"));
        var id = Guid.NewGuid();
        try
        {
            var store = new EnrollmentRequestStore(path, time);
            Assert.True(store.TryCreatePending(id, "tablet-003", Encoding.UTF8.GetBytes("{}"), new byte[] { 1 }, new byte[8],
                new byte[32], time.GetUtcNow().AddMinutes(5), time.GetUtcNow().AddMinutes(1)));
            time.Advance(TimeSpan.FromMinutes(2));
            Assert.Equal(EnrollmentRequestStatus.Expired, store.Get(id)!.Status);
            Assert.False(store.Approve(id, new byte[] { 1, 2, 3 }));
            Assert.Null(store.GetApprovedCertificateChain(id));
        }
        finally { DeletePath(path); }
    }

    [Fact]
    public void CertificateIsNotRetrievableUntilAdministratorApproves()
    {
        var path = NewPath();
        var time = new ManualTimeProvider(DateTimeOffset.Parse("2026-11-30T20:00:00Z"));
        var id = Guid.NewGuid();
        var certificate = new byte[] { 9, 8, 7, 6 };
        try
        {
            var store = new EnrollmentRequestStore(path, time);
            Assert.True(store.TryCreatePending(id, "tablet-004", Encoding.UTF8.GetBytes("{}"), new byte[] { 1 }, new byte[8],
                RandomNumberGenerator.GetBytes(32), time.GetUtcNow().AddMinutes(5), time.GetUtcNow().AddHours(24)));
            Assert.Null(store.GetApprovedCertificateChain(id));
            Assert.True(store.Approve(id, certificate));
            Assert.Equal(certificate, store.GetApprovedCertificateChain(id));
            Assert.False(store.Reject(id));
        }
        finally { DeletePath(path); }
    }

    [Fact]
    public void RejectErasesPendingCsrAndProofAndIsTerminal()
    {
        var path = NewPath();
        var time = new ManualTimeProvider(DateTimeOffset.Parse("2026-11-30T20:00:00Z"));
        var id = Guid.NewGuid();
        try
        {
            var store = new EnrollmentRequestStore(path, time);
            Assert.True(store.TryCreatePending(id, "tablet-005", Encoding.UTF8.GetBytes("{}"), new byte[] { 1, 2 }, new byte[8],
                RandomNumberGenerator.GetBytes(32), time.GetUtcNow().AddMinutes(5), time.GetUtcNow().AddHours(24)));
            Assert.True(store.Reject(id));
            Assert.False(store.TryGetPendingMaterial(id, out _));
            Assert.False(store.Approve(id, new byte[] { 1 }));
            Assert.Equal(EnrollmentRequestStatus.Rejected, new EnrollmentRequestStore(path, time).Get(id)!.Status);
        }
        finally { DeletePath(path); }
    }

    [Fact]
    public void InvalidOrOversizedEnrollmentMaterialIsRejected()
    {
        var path = NewPath();
        var time = new ManualTimeProvider(DateTimeOffset.Parse("2026-11-30T20:00:00Z"));
        try
        {
            var store = new EnrollmentRequestStore(path, time);
            var challengeExpires = time.GetUtcNow().AddMinutes(5);
            var requestExpires = time.GetUtcNow().AddHours(24);
            Assert.False(store.TryCreatePending(Guid.NewGuid(), "bad id", Encoding.UTF8.GetBytes("{}"), new byte[] { 1 }, new byte[8], new byte[32], challengeExpires, requestExpires));
            Assert.False(store.TryCreatePending(Guid.NewGuid(), "tablet-006", Encoding.UTF8.GetBytes("{}"), new byte[0], new byte[8], new byte[32], challengeExpires, requestExpires));
            Assert.False(store.TryCreatePending(Guid.NewGuid(), "tablet-006", Encoding.UTF8.GetBytes("{}"), new byte[] { 1 }, new byte[7], new byte[32], challengeExpires, requestExpires));
            Assert.False(store.TryCreatePending(Guid.NewGuid(), "tablet-006", Encoding.UTF8.GetBytes("{}"), new byte[] { 1 }, new byte[8], new byte[31], challengeExpires, requestExpires));
            Assert.False(store.TryCreatePending(Guid.NewGuid(), "tablet-006", Encoding.UTF8.GetBytes("{}"), new byte[] { 1 }, new byte[8], new byte[32], challengeExpires.AddSeconds(1), requestExpires));
            Assert.False(store.TryCreatePending(Guid.Empty, "tablet-006", Encoding.UTF8.GetBytes("{}"), new byte[] { 1 }, new byte[8], new byte[32], challengeExpires, requestExpires));
        }
        finally { DeletePath(path); }
    }


    [Fact]
    public void PendingRequestLimitIsEnforcedPerDevice()
    {
        var path = NewPath();
        var time = new ManualTimeProvider(DateTimeOffset.Parse("2026-11-30T20:00:00Z"));
        try
        {
            var store = new EnrollmentRequestStore(path, time);
            for (var i = 0; i < 5; i++)
                Assert.True(store.TryCreatePending(Guid.NewGuid(), "tablet-limit",
                    Encoding.UTF8.GetBytes("{}"), new byte[] { 1 }, new byte[8],
                    RandomNumberGenerator.GetBytes(32), time.GetUtcNow().AddMinutes(5),
                    time.GetUtcNow().AddHours(24)));
            Assert.False(store.TryCreatePending(Guid.NewGuid(), "tablet-limit",
                Encoding.UTF8.GetBytes("{}"), new byte[] { 1 }, new byte[8],
                RandomNumberGenerator.GetBytes(32), time.GetUtcNow().AddMinutes(5),
                time.GetUtcNow().AddHours(24)));
        }
        finally { DeletePath(path); }
    }

    [Fact]
    public void CorruptOrUnsupportedStoreIsRejected()
    {
        var path = NewPath();
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(path)!);
            File.WriteAllText(path, "{not-json");
            Assert.Throws<InvalidDataException>(() => new EnrollmentRequestStore(path));
        }
        finally { DeletePath(path); }
    }

    private static string NewPath() =>
        Path.Combine(Path.GetTempPath(), "infinity-enrollment-tests", Guid.NewGuid().ToString("N"), "requests.json");

    private static void DeletePath(string path)
    {
        var dir = Path.GetDirectoryName(path);
        if (dir is not null && Directory.Exists(dir)) Directory.Delete(dir, true);
    }

    private sealed class ManualTimeProvider(DateTimeOffset now) : TimeProvider
    {
        private DateTimeOffset _now = now;
        public override DateTimeOffset GetUtcNow() => _now;
        public void Advance(TimeSpan amount) => _now = _now.Add(amount);
    }
}
