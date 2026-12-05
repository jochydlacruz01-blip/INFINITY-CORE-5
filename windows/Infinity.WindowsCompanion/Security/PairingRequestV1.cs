using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Runtime.Versioning;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace Infinity.WindowsCompanion.Security;

/// <summary>Strict verifier for the offline Android .infpair request package v1.</summary>
[SupportedOSPlatform("windows")]
public static class PairingRequestV1
{
    public const int MaximumRequestBytes = 32 * 1024;
    private static readonly HashSet<string> RequestFields =
        new(StringComparer.Ordinal) { "protocolVersion", "challenge", "androidDeviceId", "csrDer", "proofSignature" };
    private static readonly HashSet<string> ChallengeFields =
        new(StringComparer.Ordinal) { "protocolVersion", "requestId", "companionDeviceId", "issuedAtUnixMs",
            "expiresAtUnixMs", "nonce", "caSha256", "signature" };

    public sealed record VerifiedRequest(
        Guid RequestId,
        Guid AndroidDeviceId,
        byte[] CsrDer,
        string CsrSha256,
        string PublicKeySha256,
        long ChallengeExpiresAtUnixMs);

    public static VerifiedRequest VerifyAndConsume(
        ReadOnlyMemory<byte> encodedRequest,
        ReadOnlyMemory<byte> caCertificateDer,
        Guid expectedCompanionId,
        PairingReplayStore replayStore,
        long nowUnixMs,
        Action<VerifiedRequest>? persistBeforeReplayCommit = null)
    {
        ArgumentNullException.ThrowIfNull(replayStore);
        if (encodedRequest.IsEmpty || encodedRequest.Length > MaximumRequestBytes)
            throw new CryptographicException("The pairing request is empty or exceeds 32 KiB.");
        if (caCertificateDer.IsEmpty || caCertificateDer.Length > 64 * 1024)
            throw new CryptographicException("The local enrollment CA certificate is invalid.");

        using var document = JsonDocument.Parse(encodedRequest, new JsonDocumentOptions
        {
            AllowTrailingCommas = false,
            CommentHandling = JsonCommentHandling.Disallow,
            MaxDepth = 4
        });
        var root = document.RootElement;
        RequireExactObject(root, RequestFields);
        if (root.GetProperty("protocolVersion").GetInt32() != 1)
            throw new CryptographicException("Unsupported pairing request protocol version.");

        var challenge = ParseChallenge(root.GetProperty("challenge"));
        var androidIdText = root.GetProperty("androidDeviceId").GetString()
            ?? throw new CryptographicException("Android device ID is missing.");
        if (!Guid.TryParseExact(androidIdText, "D", out var androidDeviceId) ||
            androidDeviceId == Guid.Empty ||
            !string.Equals(androidIdText, androidDeviceId.ToString("D"), StringComparison.Ordinal))
            throw new CryptographicException("Android device ID must be a canonical non-empty UUID.");

        var csrDer = DecodeBase64Url(root.GetProperty("csrDer").GetString(), 1, 16 * 1024);
        var proofSignature = DecodeBase64Url(root.GetProperty("proofSignature").GetString(), 8, 104);
        try
        {
            using var caCertificate = new X509Certificate2(caCertificateDer.ToArray());
            var constraints = caCertificate.Extensions.OfType<X509BasicConstraintsExtension>().SingleOrDefault();
            var keyUsage = caCertificate.Extensions.OfType<X509KeyUsageExtension>().SingleOrDefault();
            if (constraints?.CertificateAuthority != true || keyUsage is null ||
                !keyUsage.KeyUsages.HasFlag(X509KeyUsageFlags.KeyCertSign) ||
                nowUnixMs < new DateTimeOffset(caCertificate.NotBefore.ToUniversalTime()).ToUnixTimeMilliseconds() ||
                nowUnixMs > new DateTimeOffset(caCertificate.NotAfter.ToUniversalTime()).ToUnixTimeMilliseconds())
                throw new CryptographicException("The local enrollment CA certificate is not valid for signing.");

            using var caPublicKey = caCertificate.GetECDsaPublicKey()
                ?? throw new CryptographicException("The local enrollment CA must use ECDSA.");
            if (!PairingChallengeV1.Verify(challenge, caPublicKey, caCertificate.RawData,
                expectedCompanionId, nowUnixMs))
                throw new CryptographicException("The Windows signed pairing challenge is invalid or expired.");

            using var validatedCsr = CertificateSigningRequestValidator.Validate(csrDer);
            var expectedSubject = $"CN={androidDeviceId:D}";
            if (!string.Equals(validatedCsr.Subject.Name, expectedSubject, StringComparison.Ordinal))
                throw new CryptographicException("CSR subject does not match the Android device ID.");
            var publicKeyDer = validatedCsr.PublicKey.ExportSubjectPublicKeyInfo();
            try
            {
                var transcript = EnrollmentProofV1.BuildSignatureInput(
                    PairingChallengeV1.GetSignatureInput(
                        challenge,
                        DecodeBase64Url(challenge.Nonce, 32, 32),
                        Convert.FromHexString(challenge.CaSha256)),
                    androidDeviceId,
                    csrDer);
                try
                {
                    if (!validatedCsr.PublicKey.VerifyData(
                        transcript, proofSignature, HashAlgorithmName.SHA256,
                        DSASignatureFormat.Rfc3279DerSequence))
                        throw new CryptographicException("Android enrollment proof signature is invalid.");
                }
                finally { CryptographicOperations.ZeroMemory(transcript); }

                var nonce = DecodeBase64Url(challenge.Nonce, 32, 32);
                try
                {
                    var verified = new VerifiedRequest(
                        Guid.ParseExact(challenge.RequestId, "D"),
                        androidDeviceId,
                        csrDer,
                        Convert.ToHexString(SHA256.HashData(csrDer)),
                        Convert.ToHexString(SHA256.HashData(publicKeyDer)),
                        challenge.ExpiresAtUnixMs);
                    if (!replayStore.TryConsume(
                        verified.RequestId,
                        nonce,
                        challenge.ExpiresAtUnixMs,
                        nowUnixMs,
                        () => persistBeforeReplayCommit?.Invoke(verified)))
                        throw new CryptographicException("Pairing challenge was already consumed or replay protection is unavailable.");
                    return verified;
                }
                finally { CryptographicOperations.ZeroMemory(nonce); }
            }
            finally { CryptographicOperations.ZeroMemory(publicKeyDer); }
        }
        finally { CryptographicOperations.ZeroMemory(proofSignature); }
    }

    private static PairingChallengeV1.Challenge ParseChallenge(JsonElement element)
    {
        RequireExactObject(element, ChallengeFields);
        var challenge = new PairingChallengeV1.Challenge(
            element.GetProperty("protocolVersion").GetInt32(),
            RequiredString(element, "requestId"),
            RequiredString(element, "companionDeviceId"),
            element.GetProperty("issuedAtUnixMs").GetInt64(),
            element.GetProperty("expiresAtUnixMs").GetInt64(),
            RequiredString(element, "nonce"),
            RequiredString(element, "caSha256"),
            RequiredString(element, "signature"));
        return challenge;
    }

    private static string RequiredString(JsonElement element, string property) =>
        element.GetProperty(property).GetString()
        ?? throw new CryptographicException($"Pairing request field '{property}' must be a string.");

    private static void RequireExactObject(JsonElement element, HashSet<string> expected)
    {
        if (element.ValueKind != JsonValueKind.Object)
            throw new CryptographicException("Pairing request contains an invalid JSON object.");
        var seen = new HashSet<string>(StringComparer.Ordinal);
        foreach (var property in element.EnumerateObject())
        {
            if (!expected.Contains(property.Name) || !seen.Add(property.Name))
                throw new CryptographicException("Pairing request contains unknown or duplicate fields.");
        }
        if (!seen.SetEquals(expected))
            throw new CryptographicException("Pairing request is missing required fields.");
    }

    private static byte[] DecodeBase64Url(string? value, int minimum, int maximum)
    {
        if (string.IsNullOrEmpty(value) || value.Length > ((maximum * 4 + 2) / 3) ||
            value.Contains('=') || value.Any(character =>
                !(character is >= 'A' and <= 'Z' or >= 'a' and <= 'z' or
                    >= '0' and <= '9' or '-' or '_')))
            throw new CryptographicException("Pairing request contains malformed base64url data.");
        try
        {
            var normalized = value.Replace('-', '+').Replace('_', '/');
            normalized += new string('=', (4 - normalized.Length % 4) % 4);
            var bytes = Convert.FromBase64String(normalized);
            if (bytes.Length < minimum || bytes.Length > maximum ||
                EncodeBase64Url(bytes) != value)
            {
                CryptographicOperations.ZeroMemory(bytes);
                throw new CryptographicException("Pairing request contains non-canonical base64url data.");
            }
            return bytes;
        }
        catch (FormatException error)
        {
            throw new CryptographicException("Pairing request contains malformed base64url data.", error);
        }
    }

    private static string EncodeBase64Url(ReadOnlySpan<byte> bytes) =>
        Convert.ToBase64String(bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_');
}
