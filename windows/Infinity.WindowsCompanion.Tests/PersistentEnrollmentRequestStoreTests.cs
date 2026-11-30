using System.Security.Cryptography;
using Microsoft.Win32;
using Infinity.WindowsCompanion.Security;
using Xunit;

namespace Infinity.WindowsCompanion.Tests;

public sealed class PersistentEnrollmentRequestStoreTests : IDisposable
{
    private readonly string registryPath = $@"SOFTWARE\\INFINITY\\Tests\\EnrollmentQueue-{Guid.NewGuid():N}";

    [Fact]
    public void PersistsVerifiedRequestAcrossStoreInstancesAndEnforcesTerminalState()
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

        Assert.True(reopened.SetState(request.RequestId, PersistentEnrollmentRequestStore.RequestState.Approved));
        Assert.False(first.SetState(request.RequestId, PersistentEnrollmentRequestStore.RequestState.Rejected));
        var final = Assert.Single(first.List());
        Assert.Equal(PersistentEnrollmentRequestStore.RequestState.Approved, final.State);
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
        Assert.Throws<CryptographicException>(() =>
            store.SavePending(request, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()));
        var invalid = request with { CsrSha256 = new string('0', 64) };
        Assert.Throws<CryptographicException>(() =>
            new PersistentEnrollmentRequestStore(registryPath + "Other").SavePending(
                invalid, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()));
        CryptographicOperations.ZeroMemory(csr);
    }

    public void Dispose()
    {
        try { Registry.LocalMachine.DeleteSubKeyTree(registryPath, throwOnMissingSubKey: false); }
        catch (UnauthorizedAccessException) { }
    }
}
