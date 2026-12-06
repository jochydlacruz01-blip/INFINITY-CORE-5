using System.Buffers.Binary;
using System.Net;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;

namespace Infinity.WindowsCompanion.Security;

/// <summary>
/// V3 signed QR locator. The existing ECDSA authority signs the descriptor and challenge;
/// a separately pinned RSA authority is named for deterministic client-certificate issuance.
/// </summary>
public static class PairingConnectionDescriptorV3
{
    private static readonly byte[] Magic = "INFCQR03"u8.ToArray();
    private static readonly byte[] Domain = "INFINITY-CONNECT-QR-LOCATOR-V3\\0"u8.ToArray();
    private const ushort Version = 3;
    private const int MaximumEncodedBytes = 1024;

    public sealed record Descriptor(
        Guid RequestId,
        Guid CompanionDeviceId,
        long IssuedAtUnixMs,
        long ExpiresAtUnixMs,
        string Host,
        int Port,
        byte[] ServerCertificateSha256,
        byte[] PairingAuthoritySha256,
        byte[] ClientAuthoritySha256);

    public static byte[] Create(
        ECDsa signingKey,
        PairingChallengeV1.Challenge challenge,
        string host,
        int port,
        string serverCertificateSha256,
        string clientAuthoritySha256)
    {
        ArgumentNullException.ThrowIfNull(signingKey);
        ArgumentNullException.ThrowIfNull(challenge);
        if (signingKey.KeySize != 384)
            throw new CryptographicException("QR V3 signing requires ECDSA P-384.");
        if (!Guid.TryParseExact(challenge.RequestId, "D", out var requestId) ||
            !Guid.TryParseExact(challenge.CompanionDeviceId, "D", out var companionId) ||
            requestId == Guid.Empty || companionId == Guid.Empty)
            throw new CryptographicException("The V1 pairing challenge identifiers are invalid.");
        if (challenge.IssuedAtUnixMs < 0 || challenge.ExpiresAtUnixMs <= challenge.IssuedAtUnixMs ||
            challenge.ExpiresAtUnixMs - challenge.IssuedAtUnixMs > PairingChallengeV1.MaximumLifetimeMilliseconds)
            throw new CryptographicException("The V1 pairing challenge lifetime is invalid.");

        var normalizedHost = NormalizeDnsHost(host)
            ?? throw new ArgumentException("The QR locator must use a valid Tailscale MagicDNS hostname.", nameof(host));
        if (port is < 1024 or > 65535) throw new ArgumentOutOfRangeException(nameof(port));
        var serverPin = DecodePin(serverCertificateSha256, nameof(serverCertificateSha256));
        var pairingPin = DecodePin(challenge.CaSha256, nameof(challenge.CaSha256));
        var clientPin = DecodePin(clientAuthoritySha256, nameof(clientAuthoritySha256));
        var hostBytes = Encoding.ASCII.GetBytes(normalizedHost);
        if (hostBytes.Length is < 1 or > 253)
            throw new ArgumentException("The QR locator hostname is outside the supported length.", nameof(host));

        var unsigned = new byte[Magic.Length + 2 + 16 + 16 + 8 + 8 + 2 + 2 +
                                hostBytes.Length + 32 + 32 + 32];
        var offset = 0;
        Magic.CopyTo(unsigned, offset); offset += 8;
        BinaryPrimitives.WriteUInt16BigEndian(unsigned.AsSpan(offset, 2), Version); offset += 2;
        GuidBytes(requestId).CopyTo(unsigned, offset); offset += 16;
        GuidBytes(companionId).CopyTo(unsigned, offset); offset += 16;
        BinaryPrimitives.WriteInt64BigEndian(unsigned.AsSpan(offset, 8), challenge.IssuedAtUnixMs); offset += 8;
        BinaryPrimitives.WriteInt64BigEndian(unsigned.AsSpan(offset, 8), challenge.ExpiresAtUnixMs); offset += 8;
        BinaryPrimitives.WriteUInt16BigEndian(unsigned.AsSpan(offset, 2), (ushort)port); offset += 2;
        BinaryPrimitives.WriteUInt16BigEndian(unsigned.AsSpan(offset, 2), (ushort)hostBytes.Length); offset += 2;
        hostBytes.CopyTo(unsigned, offset); offset += hostBytes.Length;
        serverPin.CopyTo(unsigned, offset); offset += 32;
        pairingPin.CopyTo(unsigned, offset); offset += 32;
        clientPin.CopyTo(unsigned, offset);

        var signatureInput = new byte[Domain.Length + unsigned.Length];
        Domain.CopyTo(signatureInput, 0);
        unsigned.CopyTo(signatureInput, Domain.Length);
        var signature = signingKey.SignData(signatureInput, HashAlgorithmName.SHA384,
            DSASignatureFormat.Rfc3279DerSequence);
        try
        {
            if (signature.Length is < 8 or > 104)
                throw new CryptographicException("The QR V3 signature has an invalid size.");
            var result = new byte[unsigned.Length + 2 + signature.Length];
            unsigned.CopyTo(result, 0);
            BinaryPrimitives.WriteUInt16BigEndian(result.AsSpan(unsigned.Length, 2), (ushort)signature.Length);
            signature.CopyTo(result, unsigned.Length + 2);
            if (result.Length > MaximumEncodedBytes)
                throw new CryptographicException("The QR V3 locator exceeds its size limit.");
            return result;
        }
        finally
        {
            CryptographicOperations.ZeroMemory(serverPin);
            CryptographicOperations.ZeroMemory(pairingPin);
            CryptographicOperations.ZeroMemory(clientPin);
            CryptographicOperations.ZeroMemory(signatureInput);
            CryptographicOperations.ZeroMemory(signature);
        }
    }

    public static bool TryParseAndVerify(
        ReadOnlySpan<byte> encoded,
        X509Certificate2 pairingAuthorityCertificate,
        PairingChallengeV1.Challenge challenge,
        long nowUnixMs,
        out Descriptor? descriptor)
    {
        descriptor = null;
        const int minimumLength = 8 + 2 + 16 + 16 + 8 + 8 + 2 + 2 + 1 + 32 + 32 + 32 + 2 + 8;
        if (encoded.Length is < minimumLength or > MaximumEncodedBytes || nowUnixMs < 0)
            return false;
        try
        {
            var offset = 0;
            if (!encoded[..8].SequenceEqual(Magic)) return false;
            offset += 8;
            if (BinaryPrimitives.ReadUInt16BigEndian(encoded.Slice(offset, 2)) != Version) return false;
            offset += 2;
            var requestId = GuidFromBytes(encoded.Slice(offset, 16)); offset += 16;
            var companionId = GuidFromBytes(encoded.Slice(offset, 16)); offset += 16;
            var issued = BinaryPrimitives.ReadInt64BigEndian(encoded.Slice(offset, 8)); offset += 8;
            var expires = BinaryPrimitives.ReadInt64BigEndian(encoded.Slice(offset, 8)); offset += 8;
            var port = BinaryPrimitives.ReadUInt16BigEndian(encoded.Slice(offset, 2)); offset += 2;
            var hostLength = BinaryPrimitives.ReadUInt16BigEndian(encoded.Slice(offset, 2)); offset += 2;
            if (hostLength is < 1 or > 253 || offset + hostLength + 98 > encoded.Length) return false;
            var hostText = Encoding.ASCII.GetString(encoded.Slice(offset, hostLength));
            offset += hostLength;
            var serverPin = encoded.Slice(offset, 32).ToArray(); offset += 32;
            var pairingPin = encoded.Slice(offset, 32).ToArray(); offset += 32;
            var clientPin = encoded.Slice(offset, 32).ToArray(); offset += 32;
            var unsignedLength = offset;
            var signatureLength = BinaryPrimitives.ReadUInt16BigEndian(encoded.Slice(offset, 2)); offset += 2;
            if (signatureLength is < 8 or > 104 || offset + signatureLength != encoded.Length) return false;
            var signature = encoded.Slice(offset, signatureLength).ToArray();

            if (requestId == Guid.Empty || companionId == Guid.Empty ||
                !Guid.TryParseExact(challenge.RequestId, "D", out var challengeRequest) ||
                !Guid.TryParseExact(challenge.CompanionDeviceId, "D", out var challengeCompanion) ||
                requestId != challengeRequest || companionId != challengeCompanion ||
                issued != challenge.IssuedAtUnixMs || expires != challenge.ExpiresAtUnixMs ||
                port is < 1024 or > 65535 || NormalizeDnsHost(hostText) != hostText ||
                expires <= issued || expires - issued > PairingChallengeV1.MaximumLifetimeMilliseconds ||
                (issued > nowUnixMs && issued - nowUnixMs > 30_000) || nowUnixMs >= expires)
                return false;

            var expectedPairingPin = DecodePin(challenge.CaSha256, nameof(challenge.CaSha256));
            try
            {
                if (!CryptographicOperations.FixedTimeEquals(pairingPin, expectedPairingPin) ||
                    !CryptographicOperations.FixedTimeEquals(
                        SHA256.HashData(pairingAuthorityCertificate.RawData), expectedPairingPin))
                    return false;
                using var key = pairingAuthorityCertificate.GetECDsaPublicKey();
                if (key is null || key.KeySize != 384) return false;
                var input = new byte[Domain.Length + unsignedLength];
                Domain.CopyTo(input, 0);
                encoded[..unsignedLength].CopyTo(input.AsSpan(Domain.Length));
                var valid = key.VerifyData(input, signature, HashAlgorithmName.SHA384,
                    DSASignatureFormat.Rfc3279DerSequence);
                CryptographicOperations.ZeroMemory(input);
                if (!valid) return false;
            }
            finally { CryptographicOperations.ZeroMemory(expectedPairingPin); }

            descriptor = new Descriptor(requestId, companionId, issued, expires, hostText,
                port, serverPin, pairingPin, clientPin);
            return true;
        }
        catch (Exception error) when (error is ArgumentException or CryptographicException or
                                      InvalidOperationException or OverflowException or IndexOutOfRangeException)
        {
            return false;
        }
    }

    public static string? NormalizeDnsHost(string? value)
    {
        if (string.IsNullOrWhiteSpace(value)) return null;
        var host = value.Trim().TrimEnd('.').ToLowerInvariant();
        if (host.Length is < 7 or > 253 || !host.EndsWith(".ts.net", StringComparison.Ordinal))
            return null;
        if (IPAddress.TryParse(host, out _)) return null;
        var labels = host.Split('.');
        if (labels.Length < 3 || labels.Any(label => label.Length is < 1 or > 63 ||
            label[0] == '-' || label[^1] == '-' ||
            label.Any(character => !(character is >= 'a' and <= 'z' or >= '0' and <= '9' or '-'))))
            return null;
        return host;
    }

    private static byte[] DecodePin(string value, string name)
    {
        var normalized = CertificatePinning.NormalizeSha256Pin(value);
        if (normalized is null) throw new ArgumentException("A SHA-256 certificate pin is required.", name);
        return Convert.FromHexString(normalized);
    }

    private static byte[] GuidBytes(Guid value) => Convert.FromHexString(value.ToString("N"));
    private static Guid GuidFromBytes(ReadOnlySpan<byte> value) =>
        Guid.ParseExact(Convert.ToHexString(value), "N");
}
