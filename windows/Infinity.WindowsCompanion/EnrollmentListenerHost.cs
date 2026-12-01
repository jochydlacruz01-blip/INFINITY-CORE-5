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

        return app;
    }
}
