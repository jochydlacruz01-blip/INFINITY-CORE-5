using System.Security.Cryptography;

namespace Infinity.WindowsCompanion.Security;

/// <summary>Validates and durably queues a signed Android enrollment request before local approval.</summary>
public static class EnrollmentRequestIntake
{
    public sealed record AcceptedRequest(Guid RequestId, Guid AndroidDeviceId, string CsrSha256, long ReceivedAtUnixMs);

    public static AcceptedRequest Accept(
        ReadOnlyMemory<byte> encodedRequest,
        ReadOnlyMemory<byte> caCertificateDer,
        Guid expectedCompanionId,
        PairingReplayStore replayStore,
        PersistentEnrollmentRequestStore requestStore,
        long nowUnixMs)
    {
        ArgumentNullException.ThrowIfNull(replayStore);
        ArgumentNullException.ThrowIfNull(requestStore);
        if (encodedRequest.IsEmpty || encodedRequest.Length > PairingRequestV1.MaximumRequestBytes)
            throw new CryptographicException("The online enrollment request is empty or exceeds 32 KiB.");
        if (expectedCompanionId == Guid.Empty || nowUnixMs < 0)
            throw new CryptographicException("The expected Companion identity or clock is invalid.");

        var verified = PairingRequestV1.VerifyAndConsume(
            encodedRequest,
            caCertificateDer,
            expectedCompanionId,
            replayStore,
            nowUnixMs,
            persistBeforeReplayCommit: request => requestStore.SavePending(request, nowUnixMs));
        try
        {
            return new AcceptedRequest(verified.RequestId, verified.AndroidDeviceId,
                verified.CsrSha256, nowUnixMs);
        }
        finally
        {
            CryptographicOperations.ZeroMemory(verified.CsrDer);
        }
    }
}
