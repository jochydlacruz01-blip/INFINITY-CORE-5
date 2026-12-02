using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Security.Cryptography.X509Certificates;

internal static class EnrollmentEndpointMapping
{
    private const int MaxSubmissionBytes = 32 * 1024;

    public static void Map(
        WebApplication app,
        EnrollmentRequestStore store,
        EnrollmentRateLimiter rateLimiter,
        X509Certificate2 trustedCa,
        string trustedCaSha256,
        Guid companionDeviceId)
    {
        var audit = app.Logger;
        app.MapPost("/v1/enrollment/requests", async (HttpContext context) =>
        {
            var remoteKey = context.Connection.RemoteIpAddress?.ToString() ?? "unknown";
            if (!rateLimiter.TryAcquire("submit", remoteKey, 8, TimeSpan.FromMinutes(10)))
                return Results.StatusCode(StatusCodes.Status429TooManyRequests);
            if (context.Request.ContentType is null ||
                !context.Request.ContentType.StartsWith("application/json", StringComparison.OrdinalIgnoreCase))
                return Results.StatusCode(StatusCodes.Status415UnsupportedMediaType);

            var body = await ReadBoundedBodyAsync(context.Request, MaxSubmissionBytes, context.RequestAborted);
            if (body is null) return Results.StatusCode(StatusCodes.Status413PayloadTooLarge);

            byte[]? challengePayload = null;
            byte[]? csrDer = null;
            byte[]? proof = null;
            try
            {
                using var document = JsonDocument.Parse(body, new JsonDocumentOptions
                {
                    AllowTrailingCommas = false,
                    CommentHandling = JsonCommentHandling.Disallow,
                    MaxDepth = 4
                });
                if (document.RootElement.ValueKind != JsonValueKind.Object)
                    return Results.BadRequest(new { error = "invalid_enrollment_payload" });

                var fields = new Dictionary<string, JsonElement>(StringComparer.Ordinal);
                foreach (var property in document.RootElement.EnumerateObject())
                    if (!fields.TryAdd(property.Name, property.Value))
                        return Results.BadRequest(new { error = "duplicate_enrollment_field" });

                if (fields.Count != 4 ||
                    !fields.ContainsKey("challenge") ||
                    !fields.ContainsKey("deviceId") ||
                    !fields.ContainsKey("csrDer") ||
                    !fields.ContainsKey("proofSignature") ||
                    fields["challenge"].ValueKind != JsonValueKind.Object ||
                    fields["deviceId"].ValueKind != JsonValueKind.String ||
                    fields["csrDer"].ValueKind != JsonValueKind.String ||
                    fields["proofSignature"].ValueKind != JsonValueKind.String)
                    return Results.BadRequest(new { error = "invalid_enrollment_payload" });

                challengePayload = Encoding.UTF8.GetBytes(fields["challenge"].GetRawText());
                var challenge = EnrollmentPairingChallengeV1.Parse(challengePayload);
                var deviceId = fields["deviceId"].GetString();
                if (challenge is null || string.IsNullOrWhiteSpace(deviceId) ||
                    !TryDecodeBase64Url(fields["csrDer"].GetString(), EnrollmentRequestStore.MaxCsrBytes, out var decodedCsr) ||
                    !TryDecodeBase64Url(fields["proofSignature"].GetString(), EnrollmentRequestStore.MaxProofBytes, out var decodedProof) ||
                    decodedProof.Length < 8)
                    return Results.BadRequest(new { error = "invalid_enrollment_material" });
                csrDer = decodedCsr;
                proof = decodedProof;

                // Exact retries are recognized before challenge-expiry validation. The stored
                // submission fingerprint proves this exact challenge/CSR/proof/nonce was verified
                // on its first accepted POST; altered replays still fail closed.
                if (store.TryMatchExistingSubmission(
                        challenge.RequestId, deviceId, challengePayload, csrDer, proof,
                        challenge.Nonce, out var existing))
                {
                    return Results.Json(new
                    {
                        requestId = challenge.RequestId.ToString("D"),
                        status = "pending",
                        expiresAtUtc = existing!.ExpiresAtUtc.ToString("O"),
                        pollAfterSeconds = 3
                    }, statusCode: StatusCodes.Status202Accepted);
                }

                var now = DateTimeOffset.UtcNow;
                if (!challenge.Verify(trustedCa, trustedCaSha256, companionDeviceId, now))
                    return Results.BadRequest(new { error = "pairing_challenge_rejected" });
                if (!EnrollmentProofV1.Verify(challenge, deviceId, csrDer, proof))
                    return Results.Unauthorized();

                var challengeExpires = DateTimeOffset.FromUnixTimeMilliseconds(challenge.ExpiresAtUnixMs);
                var requestExpires = now.AddHours(EnrollmentRequestStore.MaxPendingRequestLifetimeHours);
                if (!store.TryCreatePending(
                        challenge.RequestId, deviceId, challengePayload, csrDer, proof,
                        challenge.Nonce, challengeExpires, requestExpires))
                    return Results.Conflict(new { error = "challenge_replayed_or_enrollment_limit_reached" });

                audit.LogInformation(
                    "CONNECT enrollment accepted RequestId={RequestId} DeviceId={DeviceId} CsrSha256={CsrSha256} RemoteAddress={RemoteAddress}",
                    challenge.RequestId, deviceId, Convert.ToHexString(SHA256.HashData(csrDer)),
                    context.Connection.RemoteIpAddress?.ToString() ?? "unknown");
                return Results.Json(new
                {
                    requestId = challenge.RequestId.ToString("D"),
                    status = "pending",
                    expiresAtUtc = requestExpires.ToString("O"),
                    pollAfterSeconds = 3
                }, statusCode: StatusCodes.Status202Accepted);
            }
            catch (JsonException)
            {
                return Results.BadRequest(new { error = "invalid_enrollment_json" });
            }
            catch (ArgumentException)
            {
                return Results.BadRequest(new { error = "invalid_enrollment_material" });
            }
            finally
            {
                CryptographicOperations.ZeroMemory(body);
                if (challengePayload is not null) CryptographicOperations.ZeroMemory(challengePayload);
                if (csrDer is not null) CryptographicOperations.ZeroMemory(csrDer);
                if (proof is not null) CryptographicOperations.ZeroMemory(proof);
            }
        });

        app.MapGet("/v1/enrollment/requests/{requestId}", (HttpContext context, string requestId) =>
        {
            var remoteKey = context.Connection.RemoteIpAddress?.ToString() ?? "unknown";
            if (!rateLimiter.TryAcquire("poll", remoteKey, 60, TimeSpan.FromMinutes(1)))
                return Results.StatusCode(StatusCodes.Status429TooManyRequests);
            if (!Guid.TryParseExact(requestId, "D", out var id) ||
                id == Guid.Empty || id.ToString("D") != requestId)
                return Results.BadRequest(new { error = "invalid_request_id" });
            var request = store.Get(id);
            if (request is null) return Results.NotFound();
            return Results.Json(new
            {
                requestId = request.RequestId.ToString("D"),
                deviceId = request.DeviceId,
                csrSha256 = request.CsrSha256,
                status = request.Status.ToString().ToLowerInvariant(),
                createdAtUtc = request.CreatedAtUtc.ToString("O"),
                expiresAtUtc = request.ExpiresAtUtc.ToString("O"),
                decidedAtUtc = request.DecidedAtUtc?.ToString("O")
            });
        });

        app.MapGet("/v1/enrollment/requests/{requestId}/certificate", (HttpContext context, string requestId) =>
        {
            var remoteKey = context.Connection.RemoteIpAddress?.ToString() ?? "unknown";
            if (!rateLimiter.TryAcquire("certificate", remoteKey, 10, TimeSpan.FromMinutes(1)))
                return Results.StatusCode(StatusCodes.Status429TooManyRequests);
            if (!Guid.TryParseExact(requestId, "D", out var id) ||
                id == Guid.Empty || id.ToString("D") != requestId)
                return Results.BadRequest(new { error = "invalid_request_id" });
            var request = store.Get(id);
            if (request is null) return Results.NotFound();
            if (request.Status != EnrollmentRequestStatus.Approved)
            {
                audit.LogWarning(
                    "CONNECT certificate download denied RequestId={RequestId} Status={Status} RemoteAddress={RemoteAddress}",
                    id, request.Status, context.Connection.RemoteIpAddress?.ToString() ?? "unknown");
                return request.Status == EnrollmentRequestStatus.Pending
                    ? Results.Conflict(new { error = "administrator_approval_pending" })
                    : Results.StatusCode(StatusCodes.Status410Gone);
            }
            var certificateChain = store.GetApprovedCertificateChain(id);
            if (certificateChain is null)
                return Results.Problem("Approved certificate material is unavailable.", statusCode: 500);
            context.Response.Headers.CacheControl = "no-store";
            audit.LogInformation(
                "CONNECT approved certificate downloaded RequestId={RequestId} DeviceId={DeviceId} ChainSha256={ChainSha256} RemoteAddress={RemoteAddress}",
                id, request.DeviceId, Convert.ToHexString(SHA256.HashData(certificateChain)),
                context.Connection.RemoteIpAddress?.ToString() ?? "unknown");
            return Results.File(certificateChain, "application/pkix-cert",
                fileDownloadName: $"infinity-{id:D}-client-chain.der");
        });
    }

    private static async Task<byte[]?> ReadBoundedBodyAsync(
        HttpRequest request, int maximumBytes, CancellationToken cancellationToken)
    {
        if (request.ContentLength is > MaxSubmissionBytes) return null;
        using var output = new MemoryStream();
        var buffer = new byte[4096];
        try
        {
            while (true)
            {
                var remainingWithOverflowByte = maximumBytes + 1 - (int)output.Length;
                if (remainingWithOverflowByte <= 0) return null;
                var read = await request.Body.ReadAsync(
                    buffer.AsMemory(0, Math.Min(buffer.Length, remainingWithOverflowByte)),
                    cancellationToken);
                if (read == 0) break;
                if (output.Length + read > maximumBytes) return null;
                output.Write(buffer, 0, read);
            }
            return output.ToArray();
        }
        finally { CryptographicOperations.ZeroMemory(buffer); }
    }

    private static bool TryDecodeBase64Url(string? text, int maximumBytes, out byte[] bytes)
    {
        bytes = Array.Empty<byte>();
        if (string.IsNullOrEmpty(text) || text.Length > ((maximumBytes + 2) / 3) * 4 ||
            text.Any(c => !(c is >= 'A' and <= 'Z') && !(c is >= 'a' and <= 'z') &&
                          !(c is >= '0' and <= '9') && c is not '-' and not '_'))
            return false;
        try
        {
            var base64 = text.Replace('-', '+').Replace('_', '/');
            base64 += new string('=', (4 - base64.Length % 4) % 4);
            var decoded = Convert.FromBase64String(base64);
            var canonical = Convert.ToBase64String(decoded).TrimEnd('=').Replace('+', '-').Replace('/', '_');
            if (decoded.Length is < 1 || decoded.Length > maximumBytes || canonical != text)
            {
                CryptographicOperations.ZeroMemory(decoded);
                return false;
            }
            bytes = decoded;
            return true;
        }
        catch (FormatException) { return false; }
    }
}
