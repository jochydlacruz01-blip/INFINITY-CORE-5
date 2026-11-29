using System.Net;
using System.Net.Sockets;
using System.Net.WebSockets;
using System.Security.Cryptography;
using System.Text;
using System.Security.Authentication;
using System.Security.Cryptography.X509Certificates;
using System.Security.Principal;
using Infinity.WindowsCompanion.Security;
using Microsoft.AspNetCore.Server.Kestrel.Https;
using System.Runtime.Versioning;

[assembly: SupportedOSPlatform("windows")]

if (!OperatingSystem.IsWindows())
    throw new PlatformNotSupportedException("INFINITY Windows Companion runs only on Windows.");

if (args.Length == 1 && args[0] == "--server-cert-sha256")
{
    var serverSettings = CompanionSettings.LoadFromEnvironment();
    using var configuredCertificate = new X509Certificate2(
        serverSettings.ServerCertificatePath,
        serverSettings.ServerCertificatePassword,
        X509KeyStorageFlags.MachineKeySet | X509KeyStorageFlags.EphemeralKeySet);
    serverSettings = serverSettings with { ServerCertificatePassword = string.Empty };
    if (!CertificatePinning.IsUsableServerCertificate(configuredCertificate))
        throw new InvalidOperationException("The configured Windows TLS server certificate is unusable.");
    Console.WriteLine($"Windows Companion server certificate SHA-256: {CertificatePinning.ComputeSha256Pin(configuredCertificate)}");
    Console.WriteLine($"Windows Companion device ID: {serverSettings.DeviceId}");
    return;
}
if (args.Length == 1 && args[0] == "--initialize-enrollment-ca")
{
    var thumbprint = LocalEnrollmentCertificateAuthority.Initialize();
    Console.WriteLine($"INFINITY enrollment CA initialized. Windows certificate thumbprint: {thumbprint}");
    using var authority = new X509Certificate2(LocalEnrollmentCertificateAuthority.ExportAuthorityCertificate());
    Console.WriteLine($"Android CA SHA-256 pin: {CertificatePinning.ComputeSha256Pin(authority)}");
    return;
}
if (args.Length == 2 && args[0] == "--export-enrollment-ca")
{
    var certificateBytes = LocalEnrollmentCertificateAuthority.ExportAuthorityCertificate();
    File.WriteAllBytes(Path.GetFullPath(args[1]), certificateBytes);
    using var authority = new X509Certificate2(certificateBytes);
    Console.WriteLine($"Enrollment CA exported. SHA-256: {CertificatePinning.ComputeSha256Pin(authority)}");
    return;
}
if (args.Length == 4 && args[0] == "--issue-client-csr")
{
    var csrPath = Path.GetFullPath(args[1]);
    var chainPath = Path.GetFullPath(args[2]);
    var deviceId = args[3];
    var csrInfo = new FileInfo(csrPath);
    if (!csrInfo.Exists || csrInfo.Length is <= 0 or > 16384)
        throw new InvalidOperationException("CSR file must exist and be no larger than 16 KiB.");
    var issued = LocalEnrollmentCertificateAuthority.IssueClientCertificate(
        File.ReadAllBytes(csrPath), deviceId);
    File.WriteAllBytes(chainPath, issued.CertificateChainDer);
    var clientCertificatePath = chainPath + ".client.cer";
    File.WriteAllBytes(clientCertificatePath, issued.ClientCertificateDer);
    Console.WriteLine($"Client certificate issued for device: {deviceId}");
    Console.WriteLine($"Client SHA-256: {issued.ClientCertificateSha256}");
    Console.WriteLine($"CA SHA-256 pin for Android: {issued.AuthoritySha256}");
    Console.WriteLine($"Certificate chain: {chainPath}");
    Console.WriteLine($"Client certificate for local approval: {clientCertificatePath}");
    Console.WriteLine("Issuance does not itself authorize the device; approve it separately after reviewing the identity.");
    return;
}
if (args.Length == 2 && args[0] == "--approve-client-cert")
{
    if (!OperatingSystem.IsWindows()) throw new PlatformNotSupportedException("Windows is required.");
    var approvedPin = AuthorizedDeviceStore.ApproveFromLocalConsole(args[1]);
    Console.WriteLine($"Approved Android client certificate SHA-256: {approvedPin}");
    return;
}
if (args.Length == 3 && args[0] == "--set-device-capabilities")
{
    if (!OperatingSystem.IsWindows()) throw new PlatformNotSupportedException("Windows is required.");
    var capabilities = args[2].Length == 0
        ? Array.Empty<string>()
        : args[2].Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
    var updated = AuthorizedDeviceStore.SetCapabilitiesFromLocalConsole(args[1], capabilities);
    Console.WriteLine(updated
        ? $"Per-device capabilities updated for {args[1]}: {(capabilities.Length == 0 ? "none" : string.Join(",", capabilities))}"
        : "No approved device matched this fingerprint.");
    return;
}
if (args.Length == 2 && args[0] == "--clear-device-capabilities")
{
    if (!OperatingSystem.IsWindows()) throw new PlatformNotSupportedException("Windows is required.");
    var updated = AuthorizedDeviceStore.SetCapabilitiesFromLocalConsole(args[1], Array.Empty<string>());
    Console.WriteLine(updated ? "All remote capabilities cleared for this device." : "No approved device matched this fingerprint.");
    return;
}
if (args.Length == 2 && args[0] == "--revoke-client-cert")
{
    if (!OperatingSystem.IsWindows()) throw new PlatformNotSupportedException("Windows is required.");
    var revoked = AuthorizedDeviceStore.RevokeFromLocalConsole(args[1]);
    Console.WriteLine(revoked ? "Device certificate revoked." : "No matching authorized device was found.");
    return;
}
if (args.Length == 1 && args[0] == "--list-authorized-devices")
{
    var deviceStore = new AuthorizedDeviceStore();
    var devices = deviceStore.ListAuthorizedDevices();
    Console.WriteLine("STATUS\tDEVICE_ID\tFINGERPRINT\tLAST_SEEN_UTC\tGRANTED_CAPABILITIES");
    foreach (var device in devices)
        Console.WriteLine($"{device.Status}\t{device.DeviceId}\t{device.Fingerprint}\t{device.LastSeenUtc ?? "never"}\t{string.Join(",", deviceStore.GetGrantedCapabilities(device.Fingerprint).OrderBy(value => value, StringComparer.Ordinal))}");
    return;
}
if (args.Length == 2 && args[0] == "--block-client-cert")
{
    var blocked = AuthorizedDeviceStore.BlockFromLocalConsole(args[1]);
    Console.WriteLine(blocked ? "Device blocked; active sessions are being cancelled." : "No approved device matched this fingerprint.");
    return;
}
if (args.Length == 2 && args[0] == "--enable-client-cert")
{
    var enabled = AuthorizedDeviceStore.EnableFromLocalConsole(args[1]);
    Console.WriteLine(enabled ? "Previously blocked device re-enabled." : "No blocked device matched this fingerprint. Revoked certificates cannot be re-enabled.");
    return;
}

using var runtimeIdentity = WindowsIdentity.GetCurrent();
var runtimePrincipal = new WindowsPrincipal(runtimeIdentity);
CompanionServiceIdentity.EnsureLeastPrivilegeRuntimeIdentity(
    runtimeIdentity.User,
    runtimeIdentity.Groups?.OfType<SecurityIdentifier>(),
    Environment.UserInteractive,
    runtimePrincipal.IsInRole(WindowsBuiltInRole.Administrator),
    CompanionServiceIdentity.GetServiceSid());

var settings = CompanionSettings.LoadFromEnvironment();
var authorizedDevices = new AuthorizedDeviceStore();
using var serverCertificate = new X509Certificate2(
    settings.ServerCertificatePath,
    settings.ServerCertificatePassword,
    X509KeyStorageFlags.MachineKeySet | X509KeyStorageFlags.EphemeralKeySet);
settings = settings with { ServerCertificatePassword = string.Empty };

if (!CertificatePinning.IsUsableServerCertificate(serverCertificate))
{
    throw new InvalidOperationException("The configured server certificate is unusable or outside its validity period.");
}

var builder = WebApplication.CreateBuilder(args);
builder.Host.UseWindowsService(options => options.ServiceName = "INFINITY Windows Companion");
builder.WebHost.ConfigureKestrel(options =>
{
    options.Listen(settings.BindAddress, settings.Port, listen =>
    {
        listen.UseHttps(https =>
        {
            https.ServerCertificate = serverCertificate;
            https.SslProtocols = SslProtocols.Tls13;
            https.ClientCertificateMode = ClientCertificateMode.RequireCertificate;
            https.ClientCertificateValidation = (certificate, _, _) =>
                certificate is not null &&
                authorizedDevices.IsAuthorized(certificate);
        });
    });
});

var app = builder.Build();
app.UseWebSockets();
var rdpTunnelGate = new SemaphoreSlim(1, 1);
var authorizedSessions = new AuthorizedSessionStore();
var capabilityPolicy = RemoteCapabilityPolicy.LoadFromEnvironment();
var auditLog = new InfinityAuditLog();
var fileTransferStore = new SecureFileTransferStore();
var operationRegistry = new DeviceOperationRegistry();
using var deviceRevocationSignal = DeviceRevocationSignal.CreateListener();
using var stopRevocationMonitor = app.Lifetime.ApplicationStopping.Register(() => deviceRevocationSignal.Set());
bool IsFingerprintAuthorizedForMonitor(string fingerprint)
{
    try { return authorizedDevices.IsFingerprintAuthorized(fingerprint); }
    catch (Exception) { return false; }
}

bool IsFingerprintRevokedForMonitor(string fingerprint)
{
    try { return authorizedDevices.IsFingerprintRevoked(fingerprint); }
    catch (Exception) { return false; }
}

IReadOnlySet<string> GetDeviceGrantsForMonitor(string fingerprint)
{
    try { return authorizedDevices.GetGrantedCapabilities(fingerprint); }
    catch (Exception) { return new HashSet<string>(StringComparer.Ordinal); }
}

var revocationMonitor = Task.Run(() =>
{
    while (!app.Lifetime.ApplicationStopping.IsCancellationRequested)
    {
        try
        {
            // The named event is the fast path. A short timed audit is the fail-safe if the
            // local-console process cannot open the global event because of Windows object ACLs.
            deviceRevocationSignal.WaitOne(TimeSpan.FromSeconds(2));
            if (app.Lifetime.ApplicationStopping.IsCancellationRequested) break;

            // Expired sessions must revoke their operation leases too; otherwise a WebSocket
            // established before the 15-minute deadline could outlive its bearer authorization.
            foreach (var expiredSession in authorizedSessions.DrainExpiredSessions())
            {
                var cancelled = operationRegistry.RevokeSession(
                    expiredSession.ClientFingerprint, expiredSession.SessionId);
                auditLog.TryWrite(
                    "session.expired",
                    expiredSession.ClientFingerprint,
                    expiredSession.SessionId,
                    cancelled ? "active-operations-cancelled" : "expired");
            }

            foreach (var activeSession in authorizedSessions.ActiveSessions)
            {
                if (!IsFingerprintAuthorizedForMonitor(activeSession.ClientFingerprint)) continue;
                var deviceGrants = GetDeviceGrantsForMonitor(activeSession.ClientFingerprint);
                var machineGrants = capabilityPolicy.GetAllowedCapabilities();
                var lostGrant = activeSession.Capabilities.Any(capability =>
                    capability != "identity.read" &&
                    (!deviceGrants.Contains(capability) || !machineGrants.Contains(capability)));
                if (!lostGrant) continue;

                // A permission change invalidates every session and operation for that device.
                // This is intentionally stricter than revoking only one capability: no stale
                // session token can retain a subset of privileges after an admin edit.
                var revokedSessions = authorizedSessions.RevokeDevice(activeSession.ClientFingerprint);
                var cancelled = operationRegistry.DeactivateDevice(activeSession.ClientFingerprint);
                auditLog.TryWrite(
                    "device.capabilities-revoked",
                    activeSession.ClientFingerprint,
                    activeSession.SessionId,
                    "revoked",
                    $"sessions={revokedSessions};operations-cancelled={cancelled}");
            }

            foreach (var deviceFingerprint in authorizedSessions.ActiveDeviceFingerprints
                         .Concat(operationRegistry.ActiveDeviceFingerprints)
                         .Distinct(StringComparer.Ordinal))
            {
                if (IsFingerprintAuthorizedForMonitor(deviceFingerprint)) continue;
                var terminalRevocation = IsFingerprintRevokedForMonitor(deviceFingerprint);
                var revokedSessions = authorizedSessions.RevokeDevice(deviceFingerprint);
                var cancelled = terminalRevocation
                    ? operationRegistry.RevokeDevice(deviceFingerprint)
                    : operationRegistry.DeactivateDevice(deviceFingerprint);
                auditLog.TryWrite(
                    terminalRevocation ? "device.revocation-signalled" : "device.block-signalled",
                    deviceFingerprint,
                    null,
                    terminalRevocation ? "revoked" : "denied",
                    $"sessions={revokedSessions};operations-cancelled={cancelled}");
            }
        }
        catch (Exception)
        {
            // Any unexpected monitor failure triggers a fail-closed sweep. Audit storage
            // and Registry reads are best-effort here; neither may terminate this watchdog.
            var affectedDevices = new HashSet<string>(StringComparer.Ordinal);
            try { affectedDevices.UnionWith(authorizedSessions.ActiveDeviceFingerprints); }
            catch (Exception) { }
            try { affectedDevices.UnionWith(operationRegistry.ActiveDeviceFingerprints); }
            catch (Exception) { }

            foreach (var fingerprint in affectedDevices)
            {
                try { authorizedSessions.RevokeDevice(fingerprint); }
                catch (Exception) { }
                try { operationRegistry.DeactivateDevice(fingerprint); }
                catch (Exception) { }
            }

            auditLog.TryWrite("monitor.fail-closed", null, null, "failed");
            Thread.Sleep(TimeSpan.FromMilliseconds(500));
        }
    }
});

// Re-check authorization on every HTTP request, not only at the TLS handshake.
// This makes certificate revocation effective on the next request of an existing TLS connection.
app.Use(async (context, next) =>
{
    var clientCertificate = await context.Connection.GetClientCertificateAsync();
    if (clientCertificate is null)
    {
        auditLog.Write("request.missing-certificate", null, null, "denied");
        context.Response.StatusCode = StatusCodes.Status401Unauthorized;
        return;
    }

    var fingerprint = CertificatePinning.ComputeSha256Pin(clientCertificate);
    if (!authorizedDevices.IsAuthorized(clientCertificate))
    {
        authorizedSessions.RevokeDevice(fingerprint);
        if (authorizedDevices.IsFingerprintRevoked(fingerprint))
            operationRegistry.RevokeDevice(fingerprint);
        else
            operationRegistry.DeactivateDevice(fingerprint);
        auditLog.Write("request.device-denied", fingerprint, null, "denied");
        context.Response.StatusCode = StatusCodes.Status401Unauthorized;
        return;
    }

    // Re-read the authoritative Registry authorization while holding the operation
    // admission lock. A stale certificate check must never clear a terminal tombstone.
    if (!operationRegistry.ActivateDeviceIfAuthorized(
            fingerprint, () => authorizedDevices.IsFingerprintAuthorized(fingerprint)))
    {
        authorizedSessions.RevokeDevice(fingerprint);
        if (authorizedDevices.IsFingerprintRevoked(fingerprint))
            operationRegistry.RevokeDevice(fingerprint);
        else
            operationRegistry.DeactivateDevice(fingerprint);
        auditLog.Write("request.device-denied", fingerprint, null, "denied");
        context.Response.StatusCode = StatusCodes.Status401Unauthorized;
        return;
    }

    authorizedDevices.TouchLastSeen(fingerprint);
    auditLog.Write("request.authenticated", fingerprint, null, "allowed");
    await next();
});

app.MapGet("/v1/identity", async (HttpContext context) =>
{
    var clientCertificate = await context.Connection.GetClientCertificateAsync();
    if (clientCertificate is null) return Results.Unauthorized();
    var fingerprint = CertificatePinning.ComputeSha256Pin(clientCertificate);
    var deviceGrants = authorizedDevices.GetGrantedCapabilities(fingerprint);
    var effectiveCapabilities = RemoteCapabilityPolicy.IntersectForDevice(
        capabilityPolicy.GetAllowedCapabilities(), deviceGrants);
    return Results.Ok(new CompanionIdentity(
        settings.DeviceId,
        "INFINITY Windows Companion",
        "1.0.0",
        "TLS 1.3 mutual certificate authentication",
        "Remote capabilities require machine policy, per-device administrator grants and Android consent",
        effectiveCapabilities.OrderBy(value => value, StringComparer.Ordinal).ToArray()));
});

app.MapGet("/v1/device/self", async (HttpContext context) =>
{
    var clientCertificate = await context.Connection.GetClientCertificateAsync();
    if (clientCertificate is null) return Results.Unauthorized();
    var fingerprint = CertificatePinning.ComputeSha256Pin(clientCertificate);
    var device = authorizedDevices.GetDevice(fingerprint);
    return device is null ? Results.Unauthorized() : Results.Ok(device);
});

app.MapDelete("/v1/device/self", async (HttpContext context) =>
{
    var clientCertificate = await context.Connection.GetClientCertificateAsync();
    if (clientCertificate is null) return Results.Unauthorized();
    var fingerprint = CertificatePinning.ComputeSha256Pin(clientCertificate);
    // Permanent authorization changes are deliberately local-console-only.
    // The service identity must never receive write access to the global authorization key.
    auditLog.Write("device.self-revocation-rejected", fingerprint, null, "denied",
        "local-admin-console-required");
    return Results.Problem(
        "Permanent device revocation must be performed from the elevated Windows administration console.",
        statusCode: StatusCodes.Status403Forbidden);
});

app.MapPost("/v1/sessions", async (HttpContext context, SessionCreateRequest request) =>
{
    var clientCertificate = await context.Connection.GetClientCertificateAsync();
    if (clientCertificate is null) return Results.Unauthorized();
    var fingerprint = CertificatePinning.ComputeSha256Pin(clientCertificate);

    if (!request.Consent)
    {
        auditLog.Write("session.consent-denied", fingerprint, null, "denied");
        return Results.StatusCode(StatusCodes.Status403Forbidden);
    }

    try
    {
        var deviceGrants = authorizedDevices.GetGrantedCapabilities(fingerprint);
        var effectiveCapabilities = RemoteCapabilityPolicy.IntersectForDevice(
            capabilityPolicy.GetAllowedCapabilities(), deviceGrants);
        var grant = authorizedSessions.Create(
            fingerprint,
            request.Consent,
            request.RequestedCapabilities ?? Array.Empty<string>(),
            effectiveCapabilities);
        try
        {
            operationRegistry.ActivateSession(fingerprint, grant.SessionId);
            auditLog.Write("session.created", fingerprint, grant.SessionId, "allowed");
        }
        catch
        {
            authorizedSessions.Revoke(grant.SessionId, fingerprint);
            operationRegistry.RevokeSession(fingerprint, grant.SessionId);
            throw;
        }
        return Results.Ok(grant);
    }
    catch (UnauthorizedAccessException)
    {
        auditLog.Write("session.capability-denied", fingerprint, null, "denied");
        return Results.StatusCode(StatusCodes.Status403Forbidden);
    }
    catch (InvalidOperationException)
    {
        auditLog.Write("session.limit-reached", fingerprint, null, "failed");
        return Results.Problem("The session limit has been reached.", statusCode: StatusCodes.Status503ServiceUnavailable);
    }
});

app.MapGet("/v1/sessions/{sessionId}", async (HttpContext context, string sessionId) =>
{
    var clientCertificate = await context.Connection.GetClientCertificateAsync();
    if (clientCertificate is null) return Results.Unauthorized();
    var fingerprint = CertificatePinning.ComputeSha256Pin(clientCertificate);
    var token = ReadBearerToken(context);
    if (token is null || !authorizedSessions.IsAuthorized(sessionId, token, fingerprint, "identity.read"))
    {
        auditLog.Write("session.validation-denied", fingerprint, null, "denied");
        return Results.Unauthorized();
    }
    return Results.Ok(new { sessionId, active = true, capability = "identity.read" });
});

app.MapPost("/v1/sessions/{sessionId}/heartbeat", async (HttpContext context, string sessionId) =>
{
    var clientCertificate = await context.Connection.GetClientCertificateAsync();
    if (clientCertificate is null) return Results.Unauthorized();
    var fingerprint = CertificatePinning.ComputeSha256Pin(clientCertificate);
    var token = ReadBearerToken(context);
    SessionHeartbeatRequest? heartbeat = null;
    try { heartbeat = await context.Request.ReadFromJsonAsync<SessionHeartbeatRequest>(); }
    catch (System.Text.Json.JsonException) { }
    var expiresAt = token is null || heartbeat is null
        ? null
        : authorizedSessions.Heartbeat(sessionId, token, fingerprint, heartbeat.Sequence, heartbeat.UserActivity);
    if (expiresAt is null)
    {
        auditLog.Write("session.heartbeat-denied", fingerprint, sessionId, "denied");
        return Results.Unauthorized();
    }

    auditLog.Write("session.heartbeat", fingerprint, sessionId, "renewed");
    return Results.Ok(new { sessionId, active = true, expiresAtUtc = expiresAt.Value });
});

app.MapDelete("/v1/sessions/{sessionId}", async (HttpContext context, string sessionId) =>
{
    var clientCertificate = await context.Connection.GetClientCertificateAsync();
    if (clientCertificate is null) return Results.Unauthorized();
    var fingerprint = CertificatePinning.ComputeSha256Pin(clientCertificate);
    var token = ReadBearerToken(context);
    if (token is null) return Results.Unauthorized();

    var revocation = authorizedSessions.RevokeAuthenticated(sessionId, token, fingerprint);
    if (revocation == AuthorizedSessionStore.SessionRevocationResult.Unauthorized)
        return Results.Unauthorized();

    // Close residual operation leases even if the authorization grant already expired or
    // a previous DELETE completed before its response reached the Android client.
    var operationRevoked = operationRegistry.RevokeSession(fingerprint, sessionId);
    auditLog.Write("session.revoked", fingerprint, sessionId,
        revocation == AuthorizedSessionStore.SessionRevocationResult.Revoked || operationRevoked
            ? "revoked" : "already-inactive");
    return Results.NoContent();
});

app.MapPost("/v1/files", async (HttpContext context) =>
{
    var clientCertificate = await context.Connection.GetClientCertificateAsync();
    if (clientCertificate is null) return Results.Unauthorized();
    var fingerprint = CertificatePinning.ComputeSha256Pin(clientCertificate);
    var sessionId = context.Request.Headers["X-INFINITY-Session-ID"].ToString();
    var token = ReadBearerToken(context);
    if (token is null || !authorizedSessions.IsAuthorized(sessionId, token, fingerprint, "file.transfer"))
    {
        auditLog.Write("file.upload-denied", fingerprint, null, "denied");
        return Results.StatusCode(StatusCodes.Status403Forbidden);
    }

    if (context.Request.ContentLength is not long length ||
        length < 0 || length > SecureFileTransferStore.MaximumFileBytes)
        return Results.StatusCode(StatusCodes.Status413PayloadTooLarge);

    var fileName = ReadEncodedFileName(context);
    var expectedHash = context.Request.Headers["X-INFINITY-File-SHA256"].ToString();
    if (fileName is null || CertificatePinning.NormalizeSha256Pin(expectedHash) is null)
        return Results.BadRequest("A valid filename and SHA-256 digest are required.");

    DeviceOperationRegistry.OperationLease uploadOperation;
    try { uploadOperation = operationRegistry.BeginOperation(fingerprint, sessionId, context.RequestAborted); }
    catch (OperationCanceledException) { return Results.Unauthorized(); }

    using (uploadOperation)
    try
    {
        var receipt = await fileTransferStore.SaveAsync(
            context.Request.Body,
            fingerprint,
            fileName,
            length,
            expectedHash,
            uploadOperation.Token);
        try
        {
            auditLog.Write("file.uploaded", fingerprint, sessionId, "allowed");
        }
        catch
        {
            fileTransferStore.Delete(receipt.FileId, fingerprint);
            throw;
        }
        return Results.Ok(receipt);
    }
    catch (InvalidDataException)
    {
        auditLog.Write("file.upload-failed", fingerprint, sessionId, "failed");
        return Results.BadRequest("The file failed filename, size or content validation.");
    }
    catch (CryptographicException)
    {
        auditLog.Write("file.upload-failed", fingerprint, sessionId, "failed");
        return Results.BadRequest("The uploaded file digest is invalid.");
    }
    catch (OperationCanceledException) when (!context.RequestAborted.IsCancellationRequested)
    {
        auditLog.Write("file.upload-cancelled", fingerprint, sessionId, "revoked");
        return Results.Unauthorized();
    }
});

app.MapGet("/v1/files", async (HttpContext context) =>
{
    var clientCertificate = await context.Connection.GetClientCertificateAsync();
    if (clientCertificate is null) return Results.Unauthorized();
    var fingerprint = CertificatePinning.ComputeSha256Pin(clientCertificate);
    var sessionId = context.Request.Headers["X-INFINITY-Session-ID"].ToString();
    var token = ReadBearerToken(context);
    if (token is null || !authorizedSessions.IsAuthorized(sessionId, token, fingerprint, "file.transfer"))
    {
        auditLog.Write("file.list-denied", fingerprint, null, "denied");
        return Results.StatusCode(StatusCodes.Status403Forbidden);
    }

    DeviceOperationRegistry.OperationLease listOperation;
    try { listOperation = operationRegistry.BeginOperation(fingerprint, sessionId, context.RequestAborted); }
    catch (OperationCanceledException) { return Results.Unauthorized(); }

    try
    {
        using (listOperation)
        {
            listOperation.Token.ThrowIfCancellationRequested();
            var files = fileTransferStore.List(fingerprint);
            listOperation.Token.ThrowIfCancellationRequested();
            auditLog.Write("file.listed", fingerprint, sessionId, "allowed");
            return Results.Ok(files);
        }
    }
    catch (OperationCanceledException) when (!context.RequestAborted.IsCancellationRequested)
    {
        auditLog.Write("file.list-cancelled", fingerprint, sessionId, "revoked");
        return Results.Unauthorized();
    }
});

app.MapGet("/v1/files/{fileId}", async (HttpContext context, string fileId) =>
{
    var clientCertificate = await context.Connection.GetClientCertificateAsync();
    if (clientCertificate is null) return Results.Unauthorized();
    var fingerprint = CertificatePinning.ComputeSha256Pin(clientCertificate);
    var sessionId = context.Request.Headers["X-INFINITY-Session-ID"].ToString();
    var token = ReadBearerToken(context);
    if (token is null || !authorizedSessions.IsAuthorized(sessionId, token, fingerprint, "file.transfer"))
    {
        auditLog.Write("file.download-denied", fingerprint, null, "denied");
        return Results.StatusCode(StatusCodes.Status403Forbidden);
    }

    DeviceOperationRegistry.OperationLease downloadOperation;
    try { downloadOperation = operationRegistry.BeginOperation(fingerprint, sessionId, context.RequestAborted); }
    catch (OperationCanceledException) { return Results.Unauthorized(); }

    using (downloadOperation)
    {
        var metadata = fileTransferStore.Find(fileId, fingerprint);
        if (metadata is null) return Results.NotFound();
        await using var file = await fileTransferStore.OpenReadVerifiedAsync(metadata, downloadOperation.Token);
        if (file is null) return Results.NotFound();
        context.Response.StatusCode = StatusCodes.Status200OK;
        context.Response.ContentType = "application/octet-stream";
        context.Response.ContentLength = metadata.Length;
        context.Response.Headers["X-INFINITY-File-SHA256"] = metadata.Sha256;
        context.Response.Headers["X-INFINITY-File-Name"] =
            Convert.ToBase64String(Encoding.UTF8.GetBytes(metadata.FileName))
                .TrimEnd('=').Replace('+', '-').Replace('/', '_');
        context.Response.Headers["Content-Disposition"] =
            $"attachment; filename*=UTF-8''{Uri.EscapeDataString(metadata.FileName)}";
        await file.CopyToAsync(context.Response.Body, 64 * 1024, downloadOperation.Token);
        auditLog.Write("file.downloaded", fingerprint, sessionId, "allowed");
        return Results.StatusCode(StatusCodes.Status200OK);
    }
});

app.MapDelete("/v1/files/{fileId}", async (HttpContext context, string fileId) =>
{
    var clientCertificate = await context.Connection.GetClientCertificateAsync();
    if (clientCertificate is null) return Results.Unauthorized();
    var fingerprint = CertificatePinning.ComputeSha256Pin(clientCertificate);
    var sessionId = context.Request.Headers["X-INFINITY-Session-ID"].ToString();
    var token = ReadBearerToken(context);
    if (token is null || !authorizedSessions.IsAuthorized(sessionId, token, fingerprint, "file.transfer"))
    {
        auditLog.Write("file.delete-denied", fingerprint, null, "denied");
        return Results.StatusCode(StatusCodes.Status403Forbidden);
    }

    DeviceOperationRegistry.OperationLease deleteOperation;
    try { deleteOperation = operationRegistry.BeginOperation(fingerprint, sessionId, context.RequestAborted); }
    catch (OperationCanceledException) { return Results.Unauthorized(); }

    try
    {
        using (deleteOperation)
        {
            deleteOperation.Token.ThrowIfCancellationRequested();
            var deleted = await fileTransferStore.DeleteAsync(fileId, fingerprint, deleteOperation.Token);
            var deletionFailed = !deleted && fileTransferStore.Find(fileId, fingerprint) is not null;
            auditLog.Write(
                "file.deleted",
                fingerprint,
                sessionId,
                deleted ? "deleted" : deletionFailed ? "filesystem-delete-failed" : "not-found");
            return deleted
                ? Results.NoContent()
                : deletionFailed ? Results.Conflict() : Results.NotFound();
        }
    }
    catch (OperationCanceledException) when (!context.RequestAborted.IsCancellationRequested)
    {
        auditLog.Write("file.delete-cancelled", fingerprint, sessionId, "revoked");
        return Results.Unauthorized();
    }
});

app.MapGet("/v1/tunnel/rdp", async (HttpContext context) =>
{
    if (!context.WebSockets.IsWebSocketRequest)
    {
        context.Response.StatusCode = StatusCodes.Status400BadRequest;
        return;
    }

    var clientCertificate = await context.Connection.GetClientCertificateAsync();
    if (clientCertificate is null)
    {
        context.Response.StatusCode = StatusCodes.Status401Unauthorized;
        return;
    }

    var fingerprint = CertificatePinning.ComputeSha256Pin(clientCertificate);
    var sessionId = context.Request.Query["sessionId"].ToString();
    var token = ReadBearerToken(context);
    if (token is null ||
        !authorizedSessions.IsAuthorized(sessionId, token, fingerprint, "remote.display") ||
        !authorizedSessions.IsAuthorized(sessionId, token, fingerprint, "remote.input"))
    {
        auditLog.Write("tunnel.capability-denied", fingerprint, null, "denied");
        context.Response.StatusCode = StatusCodes.Status403Forbidden;
        return;
    }

    DeviceOperationRegistry.OperationLease tunnelOperation;
    try { tunnelOperation = operationRegistry.BeginOperation(fingerprint, sessionId, context.RequestAborted); }
    catch (OperationCanceledException)
    {
        context.Response.StatusCode = StatusCodes.Status401Unauthorized;
        return;
    }

    using (tunnelOperation)
    {
        try
        {
            if (!await rdpTunnelGate.WaitAsync(0, tunnelOperation.Token))
            {
                context.Response.StatusCode = StatusCodes.Status429TooManyRequests;
                return;
            }
        }
        catch (OperationCanceledException)
        {
            context.Response.StatusCode = StatusCodes.Status401Unauthorized;
            return;
        }

        try
        {
            using var rdpClient = new TcpClient(AddressFamily.InterNetwork) { NoDelay = true };
            try
            {
                await rdpClient.ConnectAsync(IPAddress.Loopback, 3389, tunnelOperation.Token);
            }
            catch (SocketException)
            {
                auditLog.Write("tunnel.rdp-unavailable", fingerprint, sessionId, "failed");
                context.Response.StatusCode = StatusCodes.Status503ServiceUnavailable;
                return;
            }

            tunnelOperation.Token.ThrowIfCancellationRequested();
            // Revocation can race between the RDP connect and WebSocket upgrade. Abort both the
            // pending HTTP upgrade and the loopback socket until the active WebSocket binding exists.
            using var pendingHandshakeRevocation = TunnelRevocationBinding.BindPendingHandshake(
                tunnelOperation.Token, context, rdpClient);
            using var webSocket = await context.WebSockets.AcceptWebSocketAsync();
            using var tunnelCancellation = CancellationTokenSource.CreateLinkedTokenSource(
                context.RequestAborted, tunnelOperation.Token);
            using var closeResources = TunnelRevocationBinding.Bind(tunnelCancellation.Token, webSocket, rdpClient);
            pendingHandshakeRevocation.Dispose();
            var rdpStream = rdpClient.GetStream();
            auditLog.Write("tunnel.started", fingerprint, sessionId, "allowed");

            var androidToRdp = PumpWebSocketToRdpAsync(webSocket, rdpStream, tunnelCancellation.Token);
            var rdpToAndroid = PumpRdpToWebSocketAsync(rdpStream, webSocket, tunnelCancellation.Token);
            await Task.WhenAny(androidToRdp, rdpToAndroid);
            tunnelCancellation.Cancel();
            webSocket.Abort();
            rdpClient.Close();

            try
            {
                await Task.WhenAll(androidToRdp, rdpToAndroid);
            }
            catch (OperationCanceledException) { }
            catch (IOException) { }
            catch (WebSocketException) { }
            catch (ObjectDisposedException) { }
            catch (SocketException) { }

            auditLog.Write("tunnel.ended", fingerprint, sessionId, "allowed");
        }
        catch (Exception) when (tunnelOperation.Token.IsCancellationRequested)
        {
            // Includes cancellation during the pending WebSocket upgrade, which may surface as
            // an IOException/WebSocketException after HttpContext.Abort rather than OCE.
            auditLog.Write("tunnel.revoked", fingerprint, sessionId, "revoked");
            if (!context.RequestAborted.IsCancellationRequested && !context.Response.HasStarted)
                context.Response.StatusCode = StatusCodes.Status401Unauthorized;
        }
        finally
        {
            rdpTunnelGate.Release();
        }
    }

});

await app.RunAsync();
await revocationMonitor;

static string? ReadBearerToken(HttpContext context)
{
    var header = context.Request.Headers["Authorization"].ToString();
    return header.StartsWith("Bearer ", StringComparison.OrdinalIgnoreCase)
        ? header["Bearer ".Length..].Trim()
        : null;
}

static string? ReadEncodedFileName(HttpContext context)
{
    var encoded = context.Request.Headers["X-INFINITY-File-Name"].ToString();
    if (encoded.Length is < 1 or > 684 ||
        encoded.Any(character => !(character is >= 'A' and <= 'Z' or >= 'a' and <= 'z' or >= '0' and <= '9' or '-' or '_')))
        return null;
    try
    {
        var normalized = encoded.Replace('-', '+').Replace('_', '/');
        normalized += new string('=', (4 - normalized.Length % 4) % 4);
        var bytes = Convert.FromBase64String(normalized);
        try { return new UTF8Encoding(false, true).GetString(bytes); }
        finally { CryptographicOperations.ZeroMemory(bytes); }
    }
    catch (FormatException)
    {
        return null;
    }
    catch (DecoderFallbackException)
    {
        return null;
    }
}

static async Task PumpWebSocketToRdpAsync(
    WebSocket webSocket,
    Stream rdpStream,
    CancellationToken cancellationToken)
{
    var buffer = new byte[32 * 1024];
    while (!cancellationToken.IsCancellationRequested)
    {
        var result = await webSocket.ReceiveAsync(buffer.AsMemory(), cancellationToken);
        if (result.MessageType == WebSocketMessageType.Close) return;
        if (result.MessageType != WebSocketMessageType.Binary)
            throw new WebSocketException(WebSocketError.InvalidMessageType);
        await rdpStream.WriteAsync(buffer.AsMemory(0, result.Count), cancellationToken);
    }
}

static async Task PumpRdpToWebSocketAsync(
    Stream rdpStream,
    WebSocket webSocket,
    CancellationToken cancellationToken)
{
    var buffer = new byte[32 * 1024];
    while (!cancellationToken.IsCancellationRequested)
    {
        var count = await rdpStream.ReadAsync(buffer.AsMemory(), cancellationToken);
        if (count == 0) return;
        await webSocket.SendAsync(
            buffer.AsMemory(0, count),
            WebSocketMessageType.Binary,
            endOfMessage: true,
            cancellationToken);
    }
}

internal sealed record SessionCreateRequest(bool Consent, string[]? RequestedCapabilities);
internal sealed record SessionHeartbeatRequest(long Sequence, bool UserActivity);

internal sealed record CompanionIdentity(
    string DeviceId,
    string Product,
    string Version,
    string TransportSecurity,
    string Capability,
    string[] AllowedCapabilities);
