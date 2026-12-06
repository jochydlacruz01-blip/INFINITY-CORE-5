using System.Security.Authentication;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Threading.RateLimiting;
using Infinity.WindowsCompanion.Security;
using Microsoft.AspNetCore.RateLimiting;
using Microsoft.AspNetCore.Server.Kestrel.Https;

namespace Infinity.WindowsCompanion;

/// <summary>
/// Isolated server-auth-only HTTPS listener. It has no routes into the mTLS application
/// and accepts only signed enrollment submissions for local review.
/// </summary>
public static class EnrollmentListenerHost
{
    public static WebApplication Build(CompanionSettings settings, X509Certificate2 serverCertificate)
    {
        ArgumentNullException.ThrowIfNull(settings);
        ArgumentNullException.ThrowIfNull(serverCertificate);
        if (settings.EnrollmentPort is < 1024 or > 65535 ||
            settings.EnrollmentPort == settings.Port ||
            !CertificatePinning.IsUsableServerCertificate(serverCertificate))
            throw new InvalidOperationException("The isolated enrollment listener configuration is invalid.");

        var builder = WebApplication.CreateBuilder();
        builder.WebHost.ConfigureKestrel(options =>
        {
            options.Limits.MaxRequestBodySize = PairingRequestV1.MaximumRequestBytes;
            options.Limits.RequestHeadersTimeout = TimeSpan.FromSeconds(10);
            options.Limits.KeepAliveTimeout = TimeSpan.FromSeconds(20);
            options.Limits.MaxConcurrentConnections = 64;
            options.Listen(settings.BindAddress, settings.EnrollmentPort, listen =>
            {
                listen.UseHttps(https =>
                {
                    https.ServerCertificate = serverCertificate;
                    https.SslProtocols = SslProtocols.Tls13;
                    https.ClientCertificateMode = ClientCertificateMode.NoCertificate;
                });
            });
        });
        builder.Services.AddRateLimiter(options =>
        {
            options.RejectionStatusCode = StatusCodes.Status429TooManyRequests;
            options.AddPolicy("enrollment-intake", context =>
                RateLimitPartition.GetFixedWindowLimiter(
                    context.Connection.RemoteIpAddress?.ToString() ?? "unknown",
                    _ => new FixedWindowRateLimiterOptions
                    {
                        AutoReplenishment = true,
                        PermitLimit = 5,
                        Window = TimeSpan.FromMinutes(1),
                        QueueLimit = 0
                    }));
        });

        var app = builder.Build();
        app.UseRateLimiter();
        app.MapPost("/v1/enrollment/requests", async (HttpContext context) =>
        {
            if (!string.Equals(context.Request.ContentType?.Split(';')[0].Trim(),
                    "application/json", StringComparison.OrdinalIgnoreCase))
                return Results.StatusCode(StatusCodes.Status415UnsupportedMediaType);
            var contentLength = context.Request.ContentLength;
            if (contentLength is null)
                return Results.StatusCode(StatusCodes.Status411LengthRequired);
            if (contentLength <= 0)
                return Results.BadRequest("The enrollment request body is empty.");
            if (contentLength > PairingRequestV1.MaximumRequestBytes)
                return Results.StatusCode(StatusCodes.Status413PayloadTooLarge);
            var length = checked((int)contentLength.Value);

            byte[]? payload = null;
            byte[]? caDer = null;
            try
            {
                using var timeout = CancellationTokenSource.CreateLinkedTokenSource(context.RequestAborted);
                timeout.CancelAfter(TimeSpan.FromSeconds(15));
                payload = new byte[(int)length];
                var offset = 0;
                while (offset < payload.Length)
                {
                    var read = await context.Request.Body.ReadAsync(
                        payload.AsMemory(offset, payload.Length - offset), timeout.Token);
                    if (read == 0) return Results.BadRequest("The enrollment request body is truncated.");
                    offset += read;
                }

                caDer = LocalEnrollmentCertificateAuthority.ExportAuthorityCertificate();
                var companionId = Guid.ParseExact(settings.DeviceId, "D");
                var accepted = EnrollmentRequestIntake.Accept(
                    payload, caDer, companionId,
                    new PairingReplayStore(), new PersistentEnrollmentRequestStore(),
                    DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
                return Results.Accepted(value: new
                {
                    requestId = accepted.RequestId,
                    androidDeviceId = accepted.AndroidDeviceId,
                    state = "pending",
                    receivedAtUnixMs = accepted.ReceivedAtUnixMs
                });
            }
            catch (OperationCanceledException) when (context.RequestAborted.IsCancellationRequested)
            {
                return Results.Empty;
            }
            catch (OperationCanceledException)
            {
                return Results.StatusCode(StatusCodes.Status408RequestTimeout);
            }
            catch (EnrollmentRequestConflictException)
            {
                return Results.Conflict(new { state = "pending" });
            }
            catch (CryptographicException)
            {
                return Results.BadRequest("The signed enrollment request is invalid, expired, or already consumed.");
            }
            catch (InvalidOperationException)
            {
                return Results.StatusCode(StatusCodes.Status503ServiceUnavailable);
            }
            catch (FileNotFoundException)
            {
                return Results.StatusCode(StatusCodes.Status503ServiceUnavailable);
            }
            finally
            {
                if (payload is not null) CryptographicOperations.ZeroMemory(payload);
                if (caDer is not null) CryptographicOperations.ZeroMemory(caDer);
            }
        }).RequireRateLimiting("enrollment-intake");


        // These read-only endpoints expose state only for the matching request/device pair.
        // The certificate endpoint releases public DER only after the Windows desktop has
        // completed its local approval and the durable request state is Approved.
        app.MapGet("/v1/enrollment/requests/{requestId:guid}", (HttpContext context, Guid requestId) =>
        {
            if (!Guid.TryParseExact(context.Request.Query["androidDeviceId"], "D", out var androidId) ||
                androidId == Guid.Empty)
                return Results.BadRequest("A canonical Android device ID is required.");

            var store = new PersistentEnrollmentRequestStore();
            var requests = store.List();
            try
            {
                var request = requests.SingleOrDefault(item => item.RequestId == requestId);
                if (request is null || request.AndroidDeviceId != androidId)
                    return Results.NotFound();
                return Results.Ok(new
                {
                    requestId = request.RequestId,
                    androidDeviceId = request.AndroidDeviceId,
                    state = request.State.ToString().ToLowerInvariant(),
                    csrSha256 = request.CsrSha256,
                    receivedAtUnixMs = request.ReceivedAtUnixMs
                });
            }
            finally
            {
                foreach (var request in requests)
                    CryptographicOperations.ZeroMemory(request.CsrDer);
            }
        }).RequireRateLimiting("enrollment-intake");

        app.MapGet("/v1/enrollment/requests/{requestId:guid}/certificate", (
            HttpContext context, Guid requestId) =>
        {
            if (!Guid.TryParseExact(context.Request.Query["androidDeviceId"], "D", out var androidId) ||
                androidId == Guid.Empty)
                return Results.BadRequest("A canonical Android device ID is required.");
            var expectedCsrHash = context.Request.Query["csrSha256"].ToString();
            if (expectedCsrHash.Length != 64 ||
                expectedCsrHash.Any(character => !(character is >= '0' and <= '9' or >= 'a' and <= 'f' or >= 'A' and <= 'F')))
                return Results.BadRequest("A valid CSR SHA-256 is required.");

            var store = new PersistentEnrollmentRequestStore();
            var requests = store.List();
            try
            {
                var request = requests.SingleOrDefault(item => item.RequestId == requestId);
                if (request is null || request.AndroidDeviceId != androidId ||
                    !string.Equals(request.CsrSha256, expectedCsrHash, StringComparison.OrdinalIgnoreCase))
                    return Results.NotFound();
                if (request.State != PersistentEnrollmentRequestStore.RequestState.Approved)
                    return Results.StatusCode(StatusCodes.Status409Conflict);

                var issued = store.GetIssuedCertificate(requestId);
                if (issued is null) return Results.StatusCode(StatusCodes.Status503ServiceUnavailable);
                try
                {
                    var caDer = LocalEnrollmentRsaCertificateAuthority.ExportAuthorityCertificate();
                    try
                    {
                        if (!string.Equals(issued.AuthoritySha256,
                                Convert.ToHexString(SHA256.HashData(caDer)), StringComparison.OrdinalIgnoreCase) ||
                            issued.CertificateChainDer.Length > 64 * 1024 ||
                            issued.ClientCertificateDer.Length is <= 0 or > 16 * 1024 ||
                            !CryptographicOperations.FixedTimeEquals(
                                SHA256.HashData(issued.ClientCertificateDer),
                                Convert.FromHexString(issued.ClientCertificateSha256)))
                            return Results.StatusCode(StatusCodes.Status503ServiceUnavailable);

                        using var leaf = new X509Certificate2(issued.ClientCertificateDer);
                        using var root = new X509Certificate2(caDer);
                        if (!leaf.RawData.AsSpan().SequenceEqual(
                                issued.CertificateChainDer.AsSpan(0, leaf.RawData.Length)) ||
                            !root.RawData.AsSpan().SequenceEqual(
                                issued.CertificateChainDer.AsSpan(leaf.RawData.Length)) ||
                            issued.CertificateChainDer.Length != leaf.RawData.Length + root.RawData.Length ||
                            !string.Equals(leaf.Subject, $"CN={androidId:D}", StringComparison.Ordinal))
                            return Results.StatusCode(StatusCodes.Status503ServiceUnavailable);

                        var eku = leaf.Extensions.OfType<X509EnhancedKeyUsageExtension>().SingleOrDefault();
                        var keyUsage = leaf.Extensions.OfType<X509KeyUsageExtension>().SingleOrDefault();
                        if (eku is null || !eku.EnhancedKeyUsages.Cast<Oid>()
                                .Any(oid => oid.Value == "1.3.6.1.5.5.7.3.2") ||
                            keyUsage is null || !keyUsage.KeyUsages.HasFlag(X509KeyUsageFlags.DigitalSignature))
                            return Results.StatusCode(StatusCodes.Status503ServiceUnavailable);

                        using var chain = new X509Chain();
                        chain.ChainPolicy.TrustMode = X509ChainTrustMode.CustomRootTrust;
                        chain.ChainPolicy.CustomTrustStore.Add(root);
                        chain.ChainPolicy.RevocationMode = X509RevocationMode.NoCheck;
                        if (!chain.Build(leaf))
                            return Results.StatusCode(StatusCodes.Status503ServiceUnavailable);

                        return Results.Bytes(issued.CertificateChainDer.ToArray(), "application/octet-stream");
                    }
                    finally { CryptographicOperations.ZeroMemory(caDer); }
                }
                finally
                {
                    CryptographicOperations.ZeroMemory(issued.ClientCertificateDer);
                    CryptographicOperations.ZeroMemory(issued.CertificateChainDer);
                }
            }
            finally
            {
                foreach (var request in requests)
                    CryptographicOperations.ZeroMemory(request.CsrDer);
            }
        }).RequireRateLimiting("enrollment-intake");

        return app;
    }
}
