using System.Buffers.Binary;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text.Json;

internal sealed record EnrollmentPairingChallengeV1(
    int ProtocolVersion,
    Guid RequestId,
    Guid CompanionDeviceId,
    long IssuedAtUnixMs,
    long ExpiresAtUnixMs,
    byte[] Nonce,
    byte[] CaSha256,
    byte[] Signature)
{
    internal const int MaxPayloadBytes = 4096;
    internal const long MaxLifetimeMillis = 300_000;
    private const string Domain = "INFINITY-CONNECT-PAIRING-CHALLENGE-V1\0";
    private static readonly string[] ExpectedFields =
    {
        "protocolVersion", "requestId", "companionDeviceId", "issuedAtUnixMs",
        "expiresAtUnixMs", "nonce", "caSha256", "signature"
    };

    public static EnrollmentPairingChallengeV1? Parse(ReadOnlySpan<byte> payload)
    {
        if (payload.IsEmpty || payload.Length > MaxPayloadBytes) return null;
        try
        {
            using var document = JsonDocument.Parse(payload.ToArray(), new JsonDocumentOptions
            {
                AllowTrailingCommas = false,
                CommentHandling = JsonCommentHandling.Disallow,
                MaxDepth = 2
            });
            var root = document.RootElement;
            if (root.ValueKind != JsonValueKind.Object) return null;
            var values = new Dictionary<string, JsonElement>(StringComparer.Ordinal);
            foreach (var property in root.EnumerateObject())
            {
                if (!values.TryAdd(property.Name, property.Value)) return null;
            }
            if (values.Count != ExpectedFields.Length ||
                ExpectedFields.Any(field => !values.ContainsKey(field))) return null;

            if (!values["protocolVersion"].TryGetInt32(out var version) || version != 1 ||
                !TryCanonicalUuid(values["requestId"], out var requestId) ||
                !TryCanonicalUuid(values["companionDeviceId"], out var companionId) ||
                !values["issuedAtUnixMs"].TryGetInt64(out var issued) ||
                !values["expiresAtUnixMs"].TryGetInt64(out var expires))
                return null;

            var nonceText = GetString(values["nonce"]);
            var pinText = GetString(values["caSha256"]);
            var signatureText = GetString(values["signature"]);
            if (nonceText is null || pinText is null || signatureText is null ||
                pinText.Length != 64 || pinText.Any(c => c is not (>= '0' and <= '9') and not (>= 'A' and <= 'F')))
                return null;

            var nonce = DecodeBase64Url(nonceText, 32, 32);
            var signature = DecodeBase64Url(signatureText, 8, 104);
            var pin = Convert.FromHexString(pinText);
            if (nonce is null || signature is null || pin.Length != 32 ||
                requestId == Guid.Empty || companionId == Guid.Empty ||
                issued < 0 || expires <= issued || expires - issued > MaxLifetimeMillis)
                return null;

            return new EnrollmentPairingChallengeV1(
                version, requestId, companionId, issued, expires, nonce, pin, signature);
        }
        catch (JsonException) { return null; }
        catch (FormatException) { return null; }
        catch (InvalidOperationException) { return null; }
    }

    public bool Verify(
        X509Certificate2 pinnedCa,
        string expectedCaSha256,
        Guid expectedCompanionId,
        DateTimeOffset nowUtc,
        long allowedFutureClockSkewMillis = 30_000)
    {
        if (pinnedCa is null || expectedCompanionId == Guid.Empty ||
            ProtocolVersion != 1 || RequestId == Guid.Empty ||
            CompanionDeviceId != expectedCompanionId ||
            Nonce.Length != 32 || CaSha256.Length != 32 ||
            Signature.Length is < 8 or > 104 ||
            IssuedAtUnixMs < 0 || ExpiresAtUnixMs <= IssuedAtUnixMs ||
            ExpiresAtUnixMs - IssuedAtUnixMs > MaxLifetimeMillis ||
            allowedFutureClockSkewMillis < 0)
            return false;

        var nowMillis = nowUtc.ToUnixTimeMilliseconds();
        if (IssuedAtUnixMs > nowMillis &&
            IssuedAtUnixMs - nowMillis > allowedFutureClockSkewMillis)
            return false;
        if (nowMillis >= ExpiresAtUnixMs) return false;

        var actualPin = Convert.ToHexString(SHA256.HashData(pinnedCa.RawData));
        var normalizedPin = CompanionCrypto.NormalizeSha256(expectedCaSha256);
        if (normalizedPin is null ||
            !CompanionCrypto.FixedTimeHexEquals(normalizedPin, actualPin) ||
            !CryptographicOperations.FixedTimeEquals(CaSha256, Convert.FromHexString(actualPin)))
            return false;

        var constraints = pinnedCa.Extensions.OfType<X509BasicConstraintsExtension>().FirstOrDefault();
        var usage = pinnedCa.Extensions.OfType<X509KeyUsageExtension>().FirstOrDefault();
        if (constraints?.CertificateAuthority != true ||
            usage is null || !usage.KeyUsages.HasFlag(X509KeyUsageFlags.KeyCertSign) ||
            nowUtc.UtcDateTime < pinnedCa.NotBefore.ToUniversalTime() ||
            nowUtc.UtcDateTime > pinnedCa.NotAfter.ToUniversalTime())
            return false;

        using var key = pinnedCa.GetECDsaPublicKey();
        if (key is null || key.KeySize != 256) return false;
        try
        {
            return key.VerifyData(
                SignatureInput(this), Signature,
                HashAlgorithmName.SHA256,
                DSASignatureFormat.Rfc3279DerSequence);
        }
        catch (CryptographicException) { return false; }
    }

    internal static byte[] SignatureInput(EnrollmentPairingChallengeV1 challenge)
    {
        var domain = System.Text.Encoding.ASCII.GetBytes(Domain);
        var request = Convert.FromHexString(challenge.RequestId.ToString("N"));
        var companion = Convert.FromHexString(challenge.CompanionDeviceId.ToString("N"));
        var result = new byte[domain.Length + 2 + 16 + 16 + 8 + 8 + 32 + 32];
        var offset = 0;
        domain.CopyTo(result, offset); offset += domain.Length;
        BinaryPrimitives.WriteUInt16BigEndian(result.AsSpan(offset, 2), checked((ushort)challenge.ProtocolVersion));
        offset += 2;
        request.CopyTo(result, offset); offset += 16;
        companion.CopyTo(result, offset); offset += 16;
        BinaryPrimitives.WriteInt64BigEndian(result.AsSpan(offset, 8), challenge.IssuedAtUnixMs);
        offset += 8;
        BinaryPrimitives.WriteInt64BigEndian(result.AsSpan(offset, 8), challenge.ExpiresAtUnixMs);
        offset += 8;
        challenge.Nonce.CopyTo(result, offset); offset += 32;
        challenge.CaSha256.CopyTo(result, offset);
        return result;
    }

    private static string? GetString(JsonElement element) =>
        element.ValueKind == JsonValueKind.String ? element.GetString() : null;

    private static bool TryCanonicalUuid(JsonElement element, out Guid value)
    {
        value = Guid.Empty;
        var text = GetString(element);
        return text is { Length: 36 } && text == text.ToLowerInvariant() &&
            Guid.TryParseExact(text, "D", out value) && value.ToString("D") == text;
    }

    private static byte[]? DecodeBase64Url(string text, int minBytes, int maxBytes)
    {
        if (string.IsNullOrEmpty(text) || text.Length > 140 ||
            text.Any(c => !(c is >= 'A' and <= 'Z') && !(c is >= 'a' and <= 'z') &&
                          !(c is >= '0' and <= '9') && c is not '-' and not '_'))
            return null;
        var base64 = text.Replace('-', '+').Replace('_', '/');
        base64 += new string('=', (4 - base64.Length % 4) % 4);
        var bytes = Convert.FromBase64String(base64);
        var canonical = Convert.ToBase64String(bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_');
        return bytes.Length is >= 1 && bytes.Length >= minBytes && bytes.Length <= maxBytes &&
               canonical == text ? bytes : null;
    }
}

internal static class EnrollmentProofV1
{
    private const int MaxCsrBytes = 16 * 1024;
    private const string Domain = "INFINITY-CONNECT-ENROLLMENT-PROOF-V1\0";

    public static bool Verify(
        EnrollmentPairingChallengeV1 challenge,
        string deviceId,
        ReadOnlySpan<byte> csrDer,
        ReadOnlySpan<byte> proofSignature)
    {
        if (string.IsNullOrWhiteSpace(deviceId) ||
            !Guid.TryParseExact(deviceId, "D", out var androidDeviceId) ||
            androidDeviceId == Guid.Empty || androidDeviceId.ToString("D") != deviceId ||
            csrDer.IsEmpty || csrDer.Length > MaxCsrBytes ||
            proofSignature.Length is < 8 or > 256)
            return false;

        try
        {
            var csr = CertificateRequest.LoadSigningRequest(
                csrDer.ToArray(), HashAlgorithmName.SHA256);
            if (!string.Equals(
                    csr.SubjectName.Name,
                    new X500DistinguishedName($"CN={deviceId}").Name,
                    StringComparison.OrdinalIgnoreCase) ||
                csr.PublicKey.Oid.Value != "1.2.840.10045.2.1")
                return false;

            var spki = csr.PublicKey.ExportSubjectPublicKeyInfo();
            using var publicKey = ECDsa.Create();
            publicKey.ImportSubjectPublicKeyInfo(spki, out var consumed);
            if (consumed != spki.Length || publicKey.KeySize != 256) return false;

            var challengeInput = EnrollmentPairingChallengeV1.SignatureInput(challenge);
            var csrHash = SHA256.HashData(csrDer);
            var domain = System.Text.Encoding.ASCII.GetBytes(Domain);
            var transcript = new byte[domain.Length + challengeInput.Length + 16 + csrHash.Length];
            var offset = 0;
            domain.CopyTo(transcript, offset); offset += domain.Length;
            challengeInput.CopyTo(transcript, offset); offset += challengeInput.Length;
            Convert.FromHexString(androidDeviceId.ToString("N")).CopyTo(transcript, offset);
            offset += 16;
            csrHash.CopyTo(transcript, offset);

            return publicKey.VerifyData(
                transcript, proofSignature,
                HashAlgorithmName.SHA256,
                DSASignatureFormat.Rfc3279DerSequence);
        }
        catch (Exception ex) when (ex is CryptographicException or ArgumentException or InvalidOperationException)
        {
            return false;
        }
    }
}
