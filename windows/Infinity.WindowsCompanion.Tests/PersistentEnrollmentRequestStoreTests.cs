using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using Microsoft.Win32;
using Infinity.WindowsCompanion.Security;
using Xunit;

namespace Infinity.WindowsCompanion.Tests;

public sealed class PersistentEnrollmentRequestStoreTests : IDisposable
{
    private readonly string registryPath = $@"SOFTWARE\INFINITY\Tests\EnrollmentQueue-{Guid.NewGuid():N}";

    [Fact]
    public void PersistsVerifiedRequestAndRejectsApprovalWithoutIssuedCertificate()
    {
        var csr = RandomNumberGenerator.GetBytes(128);
        var request = new PairingRequestV1.VerifiedRequest(
            Guid.NewGuid(), Guid.NewGuid(), csr, Convert.ToHexString(SHA256.HashData(csr)),
            new string('A', 64), DateTimeOffset.UtcNow.AddMinutes(4).ToUnixTimeMilliseconds());
        var now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        var first = new PersistentEnrollmentRequestStore(registryPath);
        first.SavePending(request, now);

        var reopened = new PersistentEnrollmentRequestStore(registryPath);
        var stored = Assert.Single(reopened.List());
        Assert.Equal(request.RequestId, stored.RequestId);
        Assert.Equal(request.AndroidDeviceId, stored.AndroidDeviceId);
        Assert.Equal(PersistentEnrollmentRequestStore.RequestState.Pending, stored.State);
        Assert.Equal(csr, stored.CsrDer);

        Assert.False(reopened.SetState(request.RequestId, PersistentEnrollmentRequestStore.RequestState.Approved));
        Assert.True(first.SetState(request.RequestId, PersistentEnrollmentRequestStore.RequestState.Rejected));
        Assert.False(first.SetState(request.RequestId, PersistentEnrollmentRequestStore.RequestState.Approved));
        Assert.Throws<InvalidOperationException>(() =>
            first.GetOrCreateIssuedCertificate(request.RequestId, request.CsrSha256,
                _ => throw new InvalidOperationException("Rejected requests cannot issue certificates.")));
        var final = Assert.Single(first.List());
        Assert.Equal(PersistentEnrollmentRequestStore.RequestState.Rejected, final.State);
        CryptographicOperations.ZeroMemory(final.CsrDer);
        CryptographicOperations.ZeroMemory(stored.CsrDer);
        CryptographicOperations.ZeroMemory(csr);
    }

    [Fact]
    public void RejectsDuplicateRequestIdsAndTamperedCsrMetadata()
    {
        var csr = RandomNumberGenerator.GetBytes(64);
        var store = new PersistentEnrollmentRequestStore(registryPath);
        var request = new PairingRequestV1.VerifiedRequest(
            Guid.NewGuid(), Guid.NewGuid(), csr, Convert.ToHexString(SHA256.HashData(csr)),
            new string('B', 64), DateTimeOffset.UtcNow.AddMinutes(3).ToUnixTimeMilliseconds());
        store.SavePending(request, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
        Assert.Throws<EnrollmentRequestConflictException>(() =>
            store.SavePending(request, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()));
        var invalid = request with { CsrSha256 = new string('0', 64) };
        Assert.Throws<CryptographicException>(() =>
            new PersistentEnrollmentRequestStore(registryPath + "Other").SavePending(
                invalid, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()));
        CryptographicOperations.ZeroMemory(csr);
    }

    [Fact]
    public void PersistsIssuedCertificateAndMakesExactRetryIdempotent()
    {
        var csr = RandomNumberGenerator.GetBytes(96);
        var certificate = RandomNumberGenerator.GetBytes(512);
        var chain = RandomNumberGenerator.GetBytes(1024);
        var csrHash = Convert.ToHexString(SHA256.HashData(csr));
        var certificateHash = Convert.ToHexString(SHA256.HashData(certificate));
        var authorityHash = new string('C', 64);
        var request = new PairingRequestV1.VerifiedRequest(
            Guid.NewGuid(), Guid.NewGuid(), csr, csrHash, new string('D', 64),
            DateTimeOffset.UtcNow.AddMinutes(3).ToUnixTimeMilliseconds());
        var store = new PersistentEnrollmentRequestStore(registryPath);
        store.SavePending(request, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());

        Assert.True(store.SaveIssuedCertificate(request.RequestId, csrHash, certificate, chain,
            certificateHash, authorityHash, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()));
        var reopened = new PersistentEnrollmentRequestStore(registryPath);
        var persisted = Assert.IsType<PersistentEnrollmentRequestStore.IssuedCertificateRecord>(
            reopened.GetIssuedCertificate(request.RequestId));
        Assert.Equal(certificate, persisted.ClientCertificateDer);
        Assert.Equal(chain, persisted.CertificateChainDer);
        Assert.False(reopened.SaveIssuedCertificate(request.RequestId, csrHash, certificate, chain,
            certificateHash, authorityHash, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()));

        var replacement = RandomNumberGenerator.GetBytes(512);
        Assert.Throws<CryptographicException>(() => reopened.SaveIssuedCertificate(
            request.RequestId, csrHash, replacement, chain,
            Convert.ToHexString(SHA256.HashData(replacement)), authorityHash,
            DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()));

        CryptographicOperations.ZeroMemory(persisted.ClientCertificateDer);
        CryptographicOperations.ZeroMemory(persisted.CertificateChainDer);
        CryptographicOperations.ZeroMemory(csr);
        CryptographicOperations.ZeroMemory(certificate);
        CryptographicOperations.ZeroMemory(chain);
        CryptographicOperations.ZeroMemory(replacement);
    }

    [Fact]
    public async Task ConcurrentRecoveryUsesOnePersistedCertificateAndRejectsTerminalIssuance()
    {
        var csr = RandomNumberGenerator.GetBytes(96);
        var csrHash = Convert.ToHexString(SHA256.HashData(csr));
        var request = new PairingRequestV1.VerifiedRequest(
            Guid.NewGuid(), Guid.NewGuid(), csr, csrHash, new string('E', 64),
            DateTimeOffset.UtcNow.AddMinutes(3).ToUnixTimeMilliseconds());
        var store = new PersistentEnrollmentRequestStore(registryPath);
        store.SavePending(request, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
        var issueCount = 0;

        PersistentEnrollmentRequestStore.IssuedCertificateRecord Issue(ReadOnlyMemory<byte> persistedCsr)
        {
            Assert.Equal(csrHash, Convert.ToHexString(SHA256.HashData(persistedCsr.Span)));
            Interlocked.Increment(ref issueCount);
            Thread.Sleep(100);
            var certificate = RandomNumberGenerator.GetBytes(256);
            var chain = RandomNumberGenerator.GetBytes(512);
            return new PersistentEnrollmentRequestStore.IssuedCertificateRecord(
                request.RequestId, csrHash, Convert.ToHexString(SHA256.HashData(certificate)),
                new string('F', 64), DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), certificate, chain);
        }

        var results = await Task.WhenAll(Enumerable.Range(0, 8).Select(_ => Task.Run(() =>
            new PersistentEnrollmentRequestStore(registryPath)
                .GetOrCreateIssuedCertificate(request.RequestId, csrHash, Issue))));

        Assert.Equal(1, issueCount);
        Assert.Single(results.Select(item => item.ClientCertificateSha256).Distinct());
        var reopened = new PersistentEnrollmentRequestStore(registryPath);
        Assert.True(reopened.HasIssuedCertificate(request.RequestId));
        var persisted = Assert.IsType<PersistentEnrollmentRequestStore.IssuedCertificateRecord>(
            reopened.GetIssuedCertificate(request.RequestId));
        Assert.Equal(results[0].ClientCertificateSha256, persisted.ClientCertificateSha256);

        Assert.True(reopened.SetState(request.RequestId, PersistentEnrollmentRequestStore.RequestState.Approved));
        Assert.Throws<InvalidOperationException>(() =>
            reopened.GetOrCreateIssuedCertificate(request.RequestId, csrHash, Issue));
        Assert.False(reopened.SetState(request.RequestId, PersistentEnrollmentRequestStore.RequestState.Rejected));

        foreach (var item in results)
        {
            CryptographicOperations.ZeroMemory(item.ClientCertificateDer);
            CryptographicOperations.ZeroMemory(item.CertificateChainDer);
        }
        CryptographicOperations.ZeroMemory(persisted.ClientCertificateDer);
        CryptographicOperations.ZeroMemory(persisted.CertificateChainDer);
        CryptographicOperations.ZeroMemory(csr);
    }


    [Fact]
    public void RejectsTamperedPersistedCertificateChainAndKeepsRequestPending()
    {
        var csr = RandomNumberGenerator.GetBytes(96);
        var certificate = RandomNumberGenerator.GetBytes(256);
        var chain = RandomNumberGenerator.GetBytes(512);
        var csrHash = Convert.ToHexString(SHA256.HashData(csr));
        var request = new PairingRequestV1.VerifiedRequest(
            Guid.NewGuid(), Guid.NewGuid(), csr, csrHash, new string('1', 64),
            DateTimeOffset.UtcNow.AddMinutes(3).ToUnixTimeMilliseconds());
        var store = new PersistentEnrollmentRequestStore(registryPath);
        store.SavePending(request, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
        store.SaveIssuedCertificate(request.RequestId, csrHash, certificate, chain,
            Convert.ToHexString(SHA256.HashData(certificate)), new string('2', 64),
            DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());

        var tamperedChain = RandomNumberGenerator.GetBytes(512);
        using (var root = Registry.LocalMachine.OpenSubKey(registryPath, writable: true))
        using (var entry = root?.OpenSubKey(request.RequestId.ToString("N"), writable: true))
        {
            Assert.NotNull(entry);
            entry!.SetValue("issuedCertificateChainDer", Convert.ToBase64String(tamperedChain), RegistryValueKind.String);
            entry.Flush();
        }

        Assert.Throws<CryptographicException>(() => store.GetIssuedCertificate(request.RequestId));
        Assert.Throws<CryptographicException>(() =>
            store.SetState(request.RequestId, PersistentEnrollmentRequestStore.RequestState.Approved));
        var pending = Assert.Single(store.List());
        Assert.Equal(PersistentEnrollmentRequestStore.RequestState.Pending, pending.State);

        CryptographicOperations.ZeroMemory(pending.CsrDer);
        CryptographicOperations.ZeroMemory(csr);
        CryptographicOperations.ZeroMemory(certificate);
        CryptographicOperations.ZeroMemory(chain);
        CryptographicOperations.ZeroMemory(tamperedChain);
    }

    [Fact]
    public void RecoversAlreadyVerifiedRequestAfterOriginalChallengeExpires()
    {
        var csr = RandomNumberGenerator.GetBytes(96);
        var csrHash = Convert.ToHexString(SHA256.HashData(csr));
        var request = new PairingRequestV1.VerifiedRequest(
            Guid.NewGuid(), Guid.NewGuid(), csr, csrHash, new string('3', 64),
            DateTimeOffset.UtcNow.AddMinutes(2).ToUnixTimeMilliseconds());
        var store = new PersistentEnrollmentRequestStore(registryPath);
        store.SavePending(request, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());

        using (var root = Registry.LocalMachine.OpenSubKey(registryPath, writable: true))
        using (var entry = root?.OpenSubKey(request.RequestId.ToString("N"), writable: true))
        {
            Assert.NotNull(entry);
            entry!.SetValue("challengeExpiresAtUnixMs",
                DateTimeOffset.UtcNow.AddMinutes(-10).ToUnixTimeMilliseconds(), RegistryValueKind.QWord);
            entry.Flush();
        }

        var issueCount = 0;
        var issued = store.GetOrCreateIssuedCertificate(request.RequestId, csrHash, persistedCsr =>
        {
            Interlocked.Increment(ref issueCount);
            Assert.Equal(csrHash, Convert.ToHexString(SHA256.HashData(persistedCsr.Span)));
            var certificate = RandomNumberGenerator.GetBytes(256);
            var chain = RandomNumberGenerator.GetBytes(512);
            return new PersistentEnrollmentRequestStore.IssuedCertificateRecord(
                request.RequestId, csrHash, Convert.ToHexString(SHA256.HashData(certificate)),
                new string('4', 64), DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), certificate, chain);
        });

        Assert.Equal(1, issueCount);
        Assert.Equal(request.RequestId, issued.RequestId);
        Assert.Equal(PersistentEnrollmentRequestStore.RequestState.Pending,
            Assert.Single(store.List()).State);
        CryptographicOperations.ZeroMemory(issued.ClientCertificateDer);
        CryptographicOperations.ZeroMemory(issued.CertificateChainDer);
        CryptographicOperations.ZeroMemory(csr);
    }

    [Fact]
    public void RecoversTheSameIssuedCertificateAfterStoreReopenWithoutReissuing()
    {
        var csr = RandomNumberGenerator.GetBytes(96);
        var csrHash = Convert.ToHexString(SHA256.HashData(csr));
        var request = new PairingRequestV1.VerifiedRequest(
            Guid.NewGuid(), Guid.NewGuid(), csr, csrHash, new string('7', 64),
            DateTimeOffset.UtcNow.AddMinutes(3).ToUnixTimeMilliseconds());
        var firstStore = new PersistentEnrollmentRequestStore(registryPath);
        firstStore.SavePending(request, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
        var issueCount = 0;

        PersistentEnrollmentRequestStore.IssuedCertificateRecord Issue(ReadOnlyMemory<byte> persistedCsr)
        {
            Interlocked.Increment(ref issueCount);
            Assert.Equal(csrHash, Convert.ToHexString(SHA256.HashData(persistedCsr.Span)));
            var certificate = RandomNumberGenerator.GetBytes(256);
            var chain = RandomNumberGenerator.GetBytes(512);
            return new PersistentEnrollmentRequestStore.IssuedCertificateRecord(
                request.RequestId, csrHash, Convert.ToHexString(SHA256.HashData(certificate)),
                new string('8', 64), DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), certificate, chain);
        }

        var firstIssue = firstStore.GetOrCreateIssuedCertificate(request.RequestId, csrHash, Issue);
        var reopenedStore = new PersistentEnrollmentRequestStore(registryPath);
        var recovered = reopenedStore.GetOrCreateIssuedCertificate(request.RequestId, csrHash, _ =>
            throw new Xunit.Sdk.XunitException("A persisted certificate must be recovered, not reissued."));

        Assert.Equal(1, issueCount);
        Assert.Equal(firstIssue.ClientCertificateSha256, recovered.ClientCertificateSha256);
        Assert.Equal(firstIssue.AuthoritySha256, recovered.AuthoritySha256);
        Assert.Equal(firstIssue.ClientCertificateDer, recovered.ClientCertificateDer);
        Assert.Equal(firstIssue.CertificateChainDer, recovered.CertificateChainDer);
        Assert.Equal(PersistentEnrollmentRequestStore.RequestState.Pending,
            Assert.Single(reopenedStore.List()).State);

        CryptographicOperations.ZeroMemory(firstIssue.ClientCertificateDer);
        CryptographicOperations.ZeroMemory(firstIssue.CertificateChainDer);
        CryptographicOperations.ZeroMemory(recovered.ClientCertificateDer);
        CryptographicOperations.ZeroMemory(recovered.CertificateChainDer);
        CryptographicOperations.ZeroMemory(csr);
    }

    [Fact]
    public void PersistsIssuanceIntentBeforeSigningAndReusesItAfterInterruption()
    {
        var csr = RandomNumberGenerator.GetBytes(96);
        var csrHash = Convert.ToHexString(SHA256.HashData(csr));
        var authorityHash = new string('A', 64);
        var request = new PairingRequestV1.VerifiedRequest(
            Guid.NewGuid(), Guid.NewGuid(), csr, csrHash, new string('B', 64),
            DateTimeOffset.UtcNow.AddMinutes(3).ToUnixTimeMilliseconds());
        var store = new PersistentEnrollmentRequestStore(registryPath);
        store.SavePending(request, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());

        PersistentEnrollmentRequestStore.CertificateIssuanceIntent? firstIntent = null;
        var signingAttempts = 0;
        Assert.Throws<InvalidOperationException>(() => store.GetOrCreateIssuedCertificateWithIntent(
            request.RequestId, csrHash, authorityHash, (persistedCsr, intent) =>
            {
                firstIntent = intent;
                Assert.Equal(csrHash, Convert.ToHexString(SHA256.HashData(persistedCsr.Span)));
                Interlocked.Increment(ref signingAttempts);
                // Simulate process loss after the deterministic signature was produced but before
                // the certificate DER reached the durable issued-certificate registry values.
                _ = BuildDeterministicMaterial(intent);
                throw new InvalidOperationException("simulated interruption after signing");
            }));

        Assert.NotNull(firstIntent);
        Assert.Null(store.GetIssuedCertificate(request.RequestId));
        // Simulate interruption after the write-start marker and a partial DER write.
        using (var root = Registry.LocalMachine.OpenSubKey(registryPath, writable: true))
        using (var entry = root?.OpenSubKey(request.RequestId.ToString("N"), writable: true))
        {
            Assert.NotNull(entry);
            entry!.SetValue("issuedCertificateWriteStarted", 1, RegistryValueKind.DWord);
            entry.SetValue("issuedClientCertificateDer", "AA", RegistryValueKind.String);
            entry.Flush();
        }
        var reopened = new PersistentEnrollmentRequestStore(registryPath);
        var recovered = reopened.GetOrCreateIssuedCertificateWithIntent(
            request.RequestId, csrHash, authorityHash, (persistedCsr, intent) =>
            {
                Interlocked.Increment(ref signingAttempts);
                Assert.Equal(firstIntent, intent);
                Assert.Equal(csrHash, Convert.ToHexString(SHA256.HashData(persistedCsr.Span)));
                var material = BuildDeterministicMaterial(intent);
                var certificate = material[..32];
                var chain = material;
                return new PersistentEnrollmentRequestStore.IssuedCertificateRecord(
                    request.RequestId, csrHash, Convert.ToHexString(SHA256.HashData(certificate)),
                    authorityHash, intent.CreatedAtUnixMs, certificate, chain);
            });

        Assert.Equal(2, signingAttempts);
        Assert.Equal(firstIntent, new PersistentEnrollmentRequestStore.CertificateIssuanceIntent(
            recovered.RequestId, recovered.CsrSha256, recovered.AuthoritySha256,
            firstIntent!.SerialNumberHex, firstIntent.NotBeforeUnixMs, firstIntent.NotAfterUnixMs,
            firstIntent.CreatedAtUnixMs));
        var thirdOpen = new PersistentEnrollmentRequestStore(registryPath);
        var final = thirdOpen.GetOrCreateIssuedCertificateWithIntent(
            request.RequestId, csrHash, authorityHash, (_, _) =>
                throw new Xunit.Sdk.XunitException("A persisted certificate must be returned without another signature."));
        Assert.Equal(recovered.ClientCertificateDer, final.ClientCertificateDer);
        CryptographicOperations.ZeroMemory(recovered.ClientCertificateDer);
        CryptographicOperations.ZeroMemory(recovered.CertificateChainDer);
        CryptographicOperations.ZeroMemory(final.ClientCertificateDer);
        CryptographicOperations.ZeroMemory(final.CertificateChainDer);
        CryptographicOperations.ZeroMemory(csr);
    }

    [Fact]
    public void RecoversIdenticalRealRsaCertificateAfterSigningCrashBeforePersistence()
    {
        var deviceId = Guid.NewGuid();
        var companionId = Guid.NewGuid();
        var csrHash = string.Empty;
        byte[]? csr = null;
        byte[]? firstLeaf = null;
        byte[]? firstChain = null;

        using var clientKey = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        using var authorityKey = RSA.Create(3072);
        var authorityRequest = new CertificateRequest(
            "CN=INFINITY crash-recovery test RSA CA",
            authorityKey,
            HashAlgorithmName.SHA256,
            RSASignaturePadding.Pkcs1);
        authorityRequest.CertificateExtensions.Add(new X509BasicConstraintsExtension(true, false, 0, true));
        authorityRequest.CertificateExtensions.Add(new X509KeyUsageExtension(
            X509KeyUsageFlags.KeyCertSign | X509KeyUsageFlags.CrlSign, true));
        authorityRequest.CertificateExtensions.Add(new X509SubjectKeyIdentifierExtension(
            authorityRequest.PublicKey, critical: false));
        using var authority = authorityRequest.CreateSelfSigned(
            DateTimeOffset.UtcNow.AddMinutes(-5), DateTimeOffset.UtcNow.AddYears(1));
        var authorityHash = CertificatePinning.ComputeSha256Pin(authority);

        try
        {
            var csrRequest = new CertificateRequest(
                $"CN={deviceId:D}", clientKey, HashAlgorithmName.SHA256);
            csr = csrRequest.CreateSigningRequest();
            csrHash = Convert.ToHexString(SHA256.HashData(csr));
            var request = new PairingRequestV1.VerifiedRequest(
                Guid.NewGuid(), deviceId, csr, csrHash, authorityHash,
                DateTimeOffset.UtcNow.AddMinutes(3).ToUnixTimeMilliseconds());
            var firstStore = new PersistentEnrollmentRequestStore(registryPath);
            firstStore.SavePending(request, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());

            Assert.Throws<InvalidOperationException>(() =>
                firstStore.GetOrCreateIssuedCertificateWithIntent(
                    request.RequestId, csrHash, authorityHash, (persistedCsr, intent) =>
                    {
                        var signed = LocalEnrollmentRsaCertificateAuthority.CreateClientCertificate(
                            persistedCsr, deviceId.ToString("D"), authority, authorityKey, intent);
                        firstLeaf = signed.ClientCertificateDer.ToArray();
                        firstChain = signed.CertificateChainDer.ToArray();
                        CryptographicOperations.ZeroMemory(signed.ClientCertificateDer);
                        CryptographicOperations.ZeroMemory(signed.CertificateChainDer);
                        throw new InvalidOperationException("simulated process loss after RSA signing");
                    }));

            Assert.NotNull(firstLeaf);
            Assert.NotNull(firstChain);
            Assert.False(firstStore.HasIssuedCertificate(request.RequestId));

            var reopenedStore = new PersistentEnrollmentRequestStore(registryPath);
            var signingAttempts = 0;
            var recovered = reopenedStore.GetOrCreateIssuedCertificateWithIntent(
                request.RequestId, csrHash, authorityHash, (persistedCsr, intent) =>
                {
                    Interlocked.Increment(ref signingAttempts);
                    var signed = LocalEnrollmentRsaCertificateAuthority.CreateClientCertificate(
                        persistedCsr, deviceId.ToString("D"), authority, authorityKey, intent);
                    return new PersistentEnrollmentRequestStore.IssuedCertificateRecord(
                        request.RequestId, csrHash, signed.ClientCertificateSha256,
                        signed.AuthoritySha256, intent.CreatedAtUnixMs,
                        signed.ClientCertificateDer, signed.CertificateChainDer);
                });

            Assert.Equal(1, signingAttempts);
            Assert.Equal(firstLeaf, recovered.ClientCertificateDer);
            Assert.Equal(firstChain, recovered.CertificateChainDer);
            Assert.Equal(authorityHash, recovered.AuthoritySha256);
            using var leaf = new X509Certificate2(recovered.ClientCertificateDer);
            Assert.True(CertificatePinning.ValidatePkixChain(
                leaf, authority, CertificatePinning.ClientAuthenticationOid));

            var thirdStore = new PersistentEnrollmentRequestStore(registryPath);
            var final = thirdStore.GetOrCreateIssuedCertificateWithIntent(
                request.RequestId, csrHash, authorityHash, (_, _) =>
                    throw new Xunit.Sdk.XunitException("A committed certificate must not be signed again."));
            Assert.Equal(recovered.ClientCertificateDer, final.ClientCertificateDer);
            Assert.Equal(1, signingAttempts);

            CryptographicOperations.ZeroMemory(recovered.ClientCertificateDer);
            CryptographicOperations.ZeroMemory(recovered.CertificateChainDer);
            CryptographicOperations.ZeroMemory(final.ClientCertificateDer);
            CryptographicOperations.ZeroMemory(final.CertificateChainDer);
        }
        finally
        {
            if (csr is not null) CryptographicOperations.ZeroMemory(csr);
            if (firstLeaf is not null) CryptographicOperations.ZeroMemory(firstLeaf);
            if (firstChain is not null) CryptographicOperations.ZeroMemory(firstChain);
        }
    }

    [Fact]
    public void DiscardsAnUncommittedPartialIssuanceIntentBeforeAnySigningCanOccur()
    {
        var csr = RandomNumberGenerator.GetBytes(96);
        var csrHash = Convert.ToHexString(SHA256.HashData(csr));
        var authorityHash = new string('C', 64);
        var request = new PairingRequestV1.VerifiedRequest(
            Guid.NewGuid(), Guid.NewGuid(), csr, csrHash, new string('D', 64),
            DateTimeOffset.UtcNow.AddMinutes(3).ToUnixTimeMilliseconds());
        var store = new PersistentEnrollmentRequestStore(registryPath);
        store.SavePending(request, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
        using (var root = Registry.LocalMachine.OpenSubKey(registryPath, writable: true))
        using (var entry = root?.OpenSubKey(request.RequestId.ToString("N"), writable: true))
        {
            Assert.NotNull(entry);
            entry!.SetValue("issuanceIntentWriteStarted", 1, RegistryValueKind.DWord);
            entry.SetValue("issuanceIntentSerialNumberHex", new string('0', 32), RegistryValueKind.String);
            entry.Flush();
        }

        PersistentEnrollmentRequestStore.CertificateIssuanceIntent? generated = null;
        var result = store.GetOrCreateIssuedCertificateWithIntent(
            request.RequestId, csrHash, authorityHash, (_, intent) =>
            {
                generated = intent;
                var material = BuildDeterministicMaterial(intent);
                var certificate = material[..32];
                return new PersistentEnrollmentRequestStore.IssuedCertificateRecord(
                    request.RequestId, csrHash, Convert.ToHexString(SHA256.HashData(certificate)),
                    authorityHash, intent.CreatedAtUnixMs, certificate, material);
            });

        Assert.NotNull(generated);
        Assert.NotEqual(new string('0', 32), generated!.SerialNumberHex);
        Assert.Equal(1, generated.RequestId == result.RequestId ? 1 : 0);
        CryptographicOperations.ZeroMemory(result.ClientCertificateDer);
        CryptographicOperations.ZeroMemory(result.CertificateChainDer);
        CryptographicOperations.ZeroMemory(csr);
    }

    private static byte[] BuildDeterministicMaterial(
        PersistentEnrollmentRequestStore.CertificateIssuanceIntent intent)
    {
        var input = Encoding.UTF8.GetBytes(string.Join("|", new object?[]
        {
            intent.RequestId, intent.CsrSha256, intent.AuthoritySha256,
            intent.SerialNumberHex, intent.NotBeforeUnixMs, intent.NotAfterUnixMs
        }));
        try
        {
            var first = SHA256.HashData(input);
            var second = SHA256.HashData(first);
            var result = new byte[64];
            Buffer.BlockCopy(first, 0, result, 0, first.Length);
            Buffer.BlockCopy(second, 0, result, first.Length, second.Length);
            CryptographicOperations.ZeroMemory(first);
            CryptographicOperations.ZeroMemory(second);
            return result;
        }
        finally { CryptographicOperations.ZeroMemory(input); }
    }

    public void Dispose()
    {
        try { Registry.LocalMachine.DeleteSubKeyTree(registryPath, throwOnMissingSubKey: false); }
        catch (UnauthorizedAccessException) { }
    }
}
