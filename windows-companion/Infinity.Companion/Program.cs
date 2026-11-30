using System.Collections.Concurrent;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Security.Authentication;
using System.Net;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;
using Microsoft.AspNetCore.Server.Kestrel.Https;

if (args.Length > 0 && args[0] == "--create-local-ca")
{
    CertificateAuthorityCommands.CreateLocalCa(args.Skip(1).ToArray());
    return;
}
if (args.Length > 0 && args[0] == "--create-enrollment-challenge")
{
    CertificateAuthorityCommands.CreateEnrollmentChallenge(args.Skip(1).ToArray());
    return;
}
if (args.Length > 0 && args[0] == "--list-enrollment-requests")
{
    CertificateAuthorityCommands.ListEnrollmentRequests(args.Skip(1).ToArray());
    return;
}
if (args.Length > 0 && args[0] == "--approve-enrollment-request")
{
    CertificateAuthorityCommands.ApproveEnrollmentRequest(args.Skip(1).ToArray());
    return;
}
if (args.Length > 0 && args[0] == "--issue-client-csr")
{
    CertificateAuthorityCommands.IssueClient(args.Skip(1).ToArray());
    return;
}
if (args.Length > 0 && args[0] == "--issue-server-certificate")
{
    CertificateAuthorityCommands.IssueServer(args.Skip(1).ToArray());
    return;
}

var builder = WebApplication.CreateBuilder(args);
builder.Host.UseWindowsService(options => options.ServiceName = "INFINITYWindowsCompanion");

var port = builder.Configuration.GetValue("Companion:Port", 7443);
if (port is < 1024 or > 65535) throw new InvalidOperationException("Companion:Port must be between 1024 and 65535.");
var enrollmentEnabled = builder.Configuration.GetValue<bool>("Enrollment:Enabled");
var enrollmentPort = builder.Configuration.GetValue("Enrollment:Port", 7444);
IPAddress? enrollmentBindAddress = null;
var enrollmentCompanionId = Guid.Empty;
EnrollmentRequestStore? enrollmentStore = null;
var enrollmentRateLimiter = new EnrollmentRateLimiter();
if (enrollmentEnabled)
{
    if (enrollmentPort is < 1024 or > 65535 || enrollmentPort == port)
        throw new InvalidOperationException("Enrollment:Port must be a separate port between 1024 and 65535.");
    var bindText = builder.Configuration["Enrollment:BindAddress"];
    if (!IPAddress.TryParse(bindText, out enrollmentBindAddress) ||
        !EnrollmentRateLimiter.IsPrivateBindAddress(enrollmentBindAddress!))
        throw new InvalidOperationException("Enrollment:BindAddress must be a private LAN/VPN IP address, never a public or loopback address.");
    var companionIdText = builder.Configuration["Enrollment:CompanionDeviceId"];
    if (!Guid.TryParseExact(companionIdText, "D", out enrollmentCompanionId) ||
        enrollmentCompanionId == Guid.Empty || enrollmentCompanionId.ToString("D") != companionIdText)
        throw new InvalidOperationException("Enrollment:CompanionDeviceId must be a canonical non-empty UUID.");
    var enrollmentStorePath = builder.Configuration["Enrollment:RequestStorePath"]
        ?? Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData),
            "INFINITY", "data", "enrollment-requests.json");
    enrollmentStore = new EnrollmentRequestStore(enrollmentStorePath);
}

var serverCertificatePath = builder.Configuration["Companion:ServerCertificatePath"]
    ?? throw new InvalidOperationException("Companion:ServerCertificatePath is required.");
var caCertificatePath = builder.Configuration["Companion:ClientCaCertificatePath"]
    ?? throw new InvalidOperationException("Companion:ClientCaCertificatePath is required.");
var expectedCaSha256 = CompanionCrypto.NormalizeSha256(builder.Configuration["Companion:ClientCaSha256"])
    ?? throw new InvalidOperationException("Companion:ClientCaSha256 must be a SHA-256 certificate fingerprint.");
var serverPassword = Environment.GetEnvironmentVariable("INFINITY_COMPANION_CERT_PASSWORD")
    ?? throw new InvalidOperationException("INFINITY_COMPANION_CERT_PASSWORD is required.");

using var serverCertificate = new X509Certificate2(
    serverCertificatePath,
    serverPassword,
    X509KeyStorageFlags.MachineKeySet | X509KeyStorageFlags.EphemeralKeySet);
using var clientCaCertificate = new X509Certificate2(caCertificatePath);
CompanionCertificateValidation.ValidateServerCertificate(serverCertificate);
CompanionCertificateValidation.ValidateClientCaCertificate(clientCaCertificate);

if (!CompanionCrypto.FixedTimeHexEquals(expectedCaSha256, CompanionCrypto.Sha256(clientCaCertificate.RawData)))
    throw new InvalidOperationException("Configured client CA certificate does not match its pinned SHA-256 fingerprint.");

var registryPath = builder.Configuration["Companion:DeviceRegistryPath"]
    ?? throw new InvalidOperationException("Companion:DeviceRegistryPath is required.");
var deviceRegistry = new DeviceRegistry(registryPath);
var certificatePolicy = new ClientCertificatePolicy(clientCaCertificate, expectedCaSha256, deviceRegistry);
var sessions = new IdentitySessionStore();

var fileStorageRoot = builder.Configuration["FileTransfer:StorageRoot"]
    ?? Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData), "INFINITY", "files");
var fileQuotaBytes = builder.Configuration.GetValue<long?>("FileTransfer:PerDeviceQuotaBytes")
    ?? FileTransferSandbox.DefaultDeviceQuotaBytes;
var fileMaxCount = builder.Configuration.GetValue<int?>("FileTransfer:MaxFilesPerDevice")
    ?? FileTransferSandbox.DefaultMaxFilesPerDevice;
var fileSandbox = new FileTransferSandbox(fileStorageRoot, fileQuotaBytes, fileMaxCount);
var fileTransferEnabled = FileTransferPolicy.Enabled &&
    builder.Configuration.GetValue<bool>("FileTransfer:Enabled");

builder.WebHost.ConfigureKestrel(options =>
{
    options.AddServerHeader = false;
    options.Limits.MaxRequestBodySize = FileTransferSandbox.MaxFileBytes;
    options.ListenAnyIP(port, listen =>
    {
        listen.UseHttps(https =>
        {
            https.ServerCertificate = serverCertificate;
            https.SslProtocols = SslProtocols.Tls13;
            https.ClientCertificateMode = ClientCertificateMode.RequireCertificate;
            https.ClientCertificateValidation = (certificate, _, _) =>
                certificate is not null && certificatePolicy.Validate(certificate);
        });
    });
    if (enrollmentEnabled)
    {
        options.Listen(enrollmentBindAddress!, enrollmentPort, listen =>
        {
            listen.UseHttps(https =>
            {
                https.ServerCertificate = serverCertificate;
                https.SslProtocols = SslProtocols.Tls13;
                https.ClientCertificateMode = ClientCertificateMode.NoCertificate;
            });
        });
    }
});

var app = builder.Build();
app.UseWebSockets(new WebSocketOptions { KeepAliveInterval = TimeSpan.FromSeconds(15) });
app.Use(async (context, next) =>
{
    var enrollmentListener = enrollmentEnabled && context.Connection.LocalPort == enrollmentPort;
    var enrollmentPath = context.Request.Path.StartsWithSegments("/v1/enrollment");
    if (enrollmentListener != enrollmentPath)
    {
        context.Response.StatusCode = StatusCodes.Status404NotFound;
        return;
    }
    await next();
});
app.Use(async (context, next) =>
{
    context.Response.Headers.CacheControl = "no-store";
    context.Response.Headers.Pragma = "no-cache";
    context.Response.Headers["X-Content-Type-Options"] = "nosniff";
    await next();
});

if (enrollmentEnabled)
    EnrollmentEndpointMapping.Map(app, enrollmentStore!, enrollmentRateLimiter,
        clientCaCertificate, expectedCaSha256, enrollmentCompanionId);

app.MapGet("/v1/identity", async (HttpContext context) =>
{
    var certificate = context.Connection.ClientCertificate;
    if (certificate is null || !certificatePolicy.TryGetApprovedDeviceId(certificate, out var deviceId))
        return Results.Unauthorized();

    var capabilities = new List<string> { "identity.read" };
    if (RemoteDesktopPolicy.Enabled)
    {
        var hostStatus = await WindowsRdpHostDiagnostics.InspectAsync(context.RequestAborted);
        if (hostStatus.ReadyForFutureRelay)
        {
            capabilities.Add("remote.display");
            capabilities.Add("remote.input");
        }
    }
    if (fileTransferEnabled) capabilities.Add("file.transfer");

    return Results.Json(new IdentityResponse(
        deviceId,
        "INFINITY Windows Companion",
        "0.11.0",
        "TLS 1.3 · mTLS",
        "identity.read",
        capabilities.ToArray()));
});

app.MapGet("/v1/device/self", (HttpContext context) =>
{
    var certificate = context.Connection.ClientCertificate;
    if (certificate is null || !certificatePolicy.TryGetApprovedDeviceId(certificate, out var deviceId))
        return Results.Unauthorized();

    if (!certificatePolicy.TryGetApprovedDeviceRecord(certificate, out var record) || record is null)
        return Results.Unauthorized();

    return Results.Json(new DeviceStatusResponse(
        CompanionCrypto.Sha256(certificate.RawData),
        deviceId,
        certificate.Subject,
        certificate.SerialNumber,
        "approved",
        record.ApprovedAtUtc.ToString("O"),
        record.LastSeenUtc.ToString("O"),
        new DateTimeOffset(certificate.NotBefore.ToUniversalTime()).ToString("O"),
        new DateTimeOffset(certificate.NotAfter.ToUniversalTime()).ToString("O")));
});

app.MapPost("/v1/sessions", async (HttpContext context, CreateSessionRequest request) =>
{
    var certificate = context.Connection.ClientCertificate;
    if (certificate is null || !certificatePolicy.TryGetApprovedDeviceId(certificate, out var deviceId))
        return Results.Unauthorized();
    if (!request.Consent || request.RequestedCapabilities is null ||
        request.RequestedCapabilities.Length is < 1 or > 4 ||
        request.RequestedCapabilities.Distinct(StringComparer.Ordinal).Count() != request.RequestedCapabilities.Length)
        return Results.BadRequest(new { error = "invalid_session_consent_or_capabilities" });

    var requested = new HashSet<string>(request.RequestedCapabilities, StringComparer.Ordinal);
    var identityOnly = requested.SetEquals(new[] { "identity.read" });
    var remoteDesktop = requested.SetEquals(new[] { "identity.read", "remote.display", "remote.input" });
    var fileTransfer = requested.SetEquals(new[] { "identity.read", "file.transfer" });
    if (!identityOnly && !remoteDesktop && !fileTransfer)
        return Results.Problem(
            title: "Capability not enabled",
            detail: "Only identity.read is currently granted. Remote desktop and file transfer require their separate disabled security gates.",
            statusCode: StatusCodes.Status403Forbidden);

    if (fileTransfer && !fileTransferEnabled)
        return Results.Problem(
            title: "File transfer unavailable",
            detail: "File transfer remains hard-disabled pending security review and explicit acceptance.",
            statusCode: StatusCodes.Status403Forbidden);

    if (remoteDesktop)
    {
        if (!RemoteDesktopPolicy.Enabled)
            return Results.Problem(
                title: "Remote desktop unavailable",
                detail: "Windows remote desktop remains hard-disabled pending security acceptance.",
                statusCode: StatusCodes.Status403Forbidden);

        var hostStatus = await WindowsRdpHostDiagnostics.InspectAsync(context.RequestAborted);
        if (!hostStatus.ReadyForFutureRelay)
            return Results.Json(hostStatus, statusCode: StatusCodes.Status409Conflict);
    }

    var grant = sessions.Create(deviceId, requested, CompanionCrypto.Sha256(certificate.RawData));
    return Results.Json(new SessionGrantResponse(
        grant.SessionId,
        grant.Token,
        grant.ExpiresAtUtc.ToString("O"),
        grant.Capabilities.OrderBy(value => value, StringComparer.Ordinal).ToArray()));
});

app.MapPost("/v1/sessions/{sessionId}/heartbeat", (HttpContext context, string sessionId, HeartbeatRequest request) =>
{
    if (!TryAuthorizeSession(context, sessions, deviceRegistry, sessionId, out var session))
        return Results.Unauthorized();
    if (!request.UserActivity || request.Sequence <= 0 || !sessions.Renew(session!, request.Sequence))
        return Results.Conflict(new { error = "heartbeat_rejected" });

    return Results.Json(new { sessionId, expiresAtUtc = session!.ExpiresAtUtc.ToString("O") });
});

app.MapDelete("/v1/sessions/{sessionId}", (HttpContext context, string sessionId) =>
{
    if (!TryAuthorizeSession(context, sessions, deviceRegistry, sessionId, out var session))
        return Results.Unauthorized();
    sessions.Revoke(session!);
    return Results.NoContent();
});

app.MapGet("/v1/host/rdp-preflight", async (HttpContext context) =>
{
    var certificate = context.Connection.ClientCertificate;
    if (certificate is null || !certificatePolicy.TryGetApprovedDeviceId(certificate, out _))
        return Results.Unauthorized();

    try
    {
        var status = await WindowsRdpHostDiagnostics.InspectAsync(context.RequestAborted);
        return Results.Json(status);
    }
    catch (PlatformNotSupportedException)
    {
        return Results.Problem(
            title: "Unsupported host operating system",
            detail: "The Windows RDP host diagnostics are available only on Windows.",
            statusCode: StatusCodes.Status501NotImplemented);
    }
});

app.MapDelete("/v1/device/self", (HttpContext context) =>
{
    var certificate = context.Connection.ClientCertificate;
    if (certificate is null || !certificatePolicy.TryGetApprovedDeviceId(certificate, out var deviceId))
        return Results.Unauthorized();
    deviceRegistry.Revoke(deviceId);
    sessions.RevokeDevice(deviceId);
    return Results.NoContent();
});

app.MapGet("/v1/tunnel/rdp", async (HttpContext context) =>
{
    if (!RemoteDesktopPolicy.Enabled)
    {
        context.Response.StatusCode = StatusCodes.Status503ServiceUnavailable;
        await context.Response.WriteAsJsonAsync(
            new { error = "remote_desktop_disabled", detail = "Windows remote desktop remains hard-disabled pending acceptance." },
            context.RequestAborted);
        return;
    }

    var sessionId = context.Request.Query["sessionId"].ToString();
    if (!TryAuthorizeSession(context, sessions, deviceRegistry, sessionId, out var session))
    {
        context.Response.StatusCode = StatusCodes.Status401Unauthorized;
        return;
    }
    if (!session!.Capabilities.Contains("remote.display") ||
        !session.Capabilities.Contains("remote.input"))
    {
        context.Response.StatusCode = StatusCodes.Status403Forbidden;
        return;
    }
    if (!context.WebSockets.IsWebSocketRequest)
    {
        context.Response.StatusCode = StatusCodes.Status400BadRequest;
        return;
    }

    var hostStatus = await WindowsRdpHostDiagnostics.InspectAsync(context.RequestAborted);
    if (!hostStatus.ReadyForFutureRelay)
    {
        context.Response.StatusCode = StatusCodes.Status409Conflict;
        await context.Response.WriteAsJsonAsync(hostStatus, context.RequestAborted);
        return;
    }

    await new WindowsRdpTunnelRelay().RunAsync(context, session!);
});

app.MapGet("/v1/files", async (HttpContext context) =>
{
    if (!fileTransferEnabled) return Results.Problem(
        title: "File transfer unavailable",
        detail: "File transfer remains hard-disabled pending security review and explicit acceptance.",
        statusCode: StatusCodes.Status503ServiceUnavailable);
    if (!TryAuthorizeFileTransfer(context, sessions, deviceRegistry, out var deviceId))
        return Results.Unauthorized();
    try { return Results.Json(await fileSandbox.ListAsync(deviceId, context.RequestAborted)); }
    catch (InvalidDataException) { return Results.Problem("Sandbox integrity validation failed.", statusCode: 500); }
});

app.MapPost("/v1/files", async (HttpContext context) =>
{
    if (!fileTransferEnabled) return Results.Problem(
        title: "File transfer unavailable",
        detail: "File transfer remains hard-disabled pending security review and explicit acceptance.",
        statusCode: StatusCodes.Status503ServiceUnavailable);
    if (!TryAuthorizeFileTransfer(context, sessions, deviceRegistry, out var deviceId))
        return Results.Unauthorized();
    if (context.Request.ContentLength is > FileTransferSandbox.MaxFileBytes)
        return Results.Problem("Maximum upload size is 50 MiB.", statusCode: 413);
    string fileName;
    try { fileName = DecodeFileNameHeader(context.Request.Headers["X-INFINITY-File-Name"].ToString()); }
    catch (InvalidDataException ex) { return Results.BadRequest(new { error = "invalid_file_name", detail = ex.Message }); }
    var expectedSha256 = context.Request.Headers["X-INFINITY-File-SHA256"].ToString();
    try
    {
        var stored = await fileSandbox.StoreAsync(deviceId, fileName, context.Request.Body, expectedSha256, context.RequestAborted);
        return Results.Ok(stored);
    }
    catch (InvalidDataException ex) { return Results.BadRequest(new { error = "upload_rejected", detail = ex.Message }); }
    catch (InvalidOperationException ex) { return Results.Conflict(new { error = "quota_or_policy_rejected", detail = ex.Message }); }
    catch (OverflowException) { return Results.Problem("Sandbox quota accounting overflowed.", statusCode: 500); }
});

app.MapGet("/v1/files/{fileId}", async (HttpContext context, string fileId) =>
{
    if (!fileTransferEnabled) return Results.Problem(
        title: "File transfer unavailable",
        detail: "File transfer remains hard-disabled pending security review and explicit acceptance.",
        statusCode: StatusCodes.Status503ServiceUnavailable);
    if (!TryAuthorizeFileTransfer(context, sessions, deviceRegistry, out var deviceId))
        return Results.Unauthorized();
    try
    {
        var opened = await fileSandbox.OpenReadAsync(deviceId, fileId, context.RequestAborted);
        context.Response.Headers["X-INFINITY-File-SHA256"] = opened.Metadata.Sha256;
        context.Response.Headers["X-INFINITY-File-Name"] = EncodeFileNameHeader(opened.Metadata.FileName);
        return Results.File(opened.Content, "application/octet-stream", fileDownloadName: opened.Metadata.FileName);
    }
    catch (FileNotFoundException) { return Results.NotFound(); }
    catch (ArgumentException) { return Results.BadRequest(new { error = "invalid_file_id" }); }
    catch (InvalidDataException) { return Results.Problem("Sandbox integrity validation failed.", statusCode: 500); }
});

app.MapDelete("/v1/files/{fileId}", async (HttpContext context, string fileId) =>
{
    if (!fileTransferEnabled) return Results.Problem(
        title: "File transfer unavailable",
        detail: "File transfer remains hard-disabled pending security review and explicit acceptance.",
        statusCode: StatusCodes.Status503ServiceUnavailable);
    if (!TryAuthorizeFileTransfer(context, sessions, deviceRegistry, out var deviceId))
        return Results.Unauthorized();
    try
    {
        return await fileSandbox.DeleteAsync(deviceId, fileId, context.RequestAborted)
            ? Results.NoContent() : Results.NotFound();
    }
    catch (ArgumentException) { return Results.BadRequest(new { error = "invalid_file_id" }); }
    catch (InvalidDataException) { return Results.Problem("Sandbox integrity validation failed.", statusCode: 500); }
});
app.Run();

static string DecodeFileNameHeader(string encoded)
{
    if (string.IsNullOrWhiteSpace(encoded) || encoded.Length > 512)
        throw new InvalidDataException("Encoded file name is missing or exceeds its limit.");
    try
    {
        var base64 = encoded.Replace('-', '+').Replace('_', '/');
        base64 += new string('=', (4 - base64.Length % 4) % 4);
        var bytes = Convert.FromBase64String(base64);
        try
        {
            if (bytes.Length is 0 or > 384) throw new InvalidDataException("File name exceeds its byte limit.");
            return new System.Text.UTF8Encoding(false, true).GetString(bytes);
        }
        finally { CryptographicOperations.ZeroMemory(bytes); }
    }
    catch (FormatException ex) { throw new InvalidDataException("Encoded file name is not valid base64url.", ex); }
    catch (System.Text.DecoderFallbackException ex) { throw new InvalidDataException("File name is not valid UTF-8.", ex); }
}

static string EncodeFileNameHeader(string fileName) =>
    Convert.ToBase64String(System.Text.Encoding.UTF8.GetBytes(fileName))
        .TrimEnd('=').Replace('+', '-').Replace('/', '_');

static bool TryAuthorizeFileTransfer(
    HttpContext context,
    IdentitySessionStore sessions,
    DeviceRegistry registry,
    out string deviceId)
{
    deviceId = "";
    var sessionId = context.Request.Headers["X-INFINITY-Session-ID"].ToString();
    if (!TryAuthorizeSession(context, sessions, registry, sessionId, out var session) ||
        session is null || !session.Capabilities.Contains("file.transfer") ||
        string.IsNullOrWhiteSpace(session.CertificateSha256))
        return false;
    deviceId = session.CertificateSha256;
    return true;
}

static bool TryAuthorizeSession(
    HttpContext context,
    IdentitySessionStore store,
    DeviceRegistry registry,
    string sessionId,
    out IdentitySessionStore.Session? session)
{
    session = null;
    var certificate = context.Connection.ClientCertificate;
    if (certificate is null) return false;
    var authorization = context.Request.Headers.Authorization.ToString();
    if (!authorization.StartsWith("Bearer ", StringComparison.Ordinal)) return false;
    var token = authorization["Bearer ".Length..].Trim();
    var deviceId = certificate.GetNameInfo(X509NameType.SimpleName, false);
    var certificateFingerprint = CompanionCrypto.Sha256(certificate.RawData);
    return registry.TryGet(deviceId, certificate, out _) &&
           store.TryGet(sessionId, token, out session) &&
           session is not null &&
           string.Equals(session.DeviceId, deviceId, StringComparison.Ordinal) &&
           session.CertificateSha256 is not null &&
           CompanionCrypto.FixedTimeHexEquals(session.CertificateSha256, certificateFingerprint);
}

internal sealed class ClientCertificatePolicy(
    X509Certificate2 trustedCa,
    string trustedCaSha256,
    DeviceRegistry registry)
{

    public bool Validate(X509Certificate2 certificate)
    {
        if (DateTime.UtcNow < certificate.NotBefore.ToUniversalTime() ||
            DateTime.UtcNow > certificate.NotAfter.ToUniversalTime()) return false;
        var deviceId = certificate.GetNameInfo(X509NameType.SimpleName, false);
        if (registry.IsRevoked(deviceId)) return false;

        using var clientPublicKey = certificate.GetECDsaPublicKey();
        if (clientPublicKey is null || clientPublicKey.KeySize != 256) return false;

        var digitalSignatureAllowed = certificate.Extensions
            .OfType<X509KeyUsageExtension>()
            .Any(extension => extension.KeyUsages.HasFlag(X509KeyUsageFlags.DigitalSignature));
        if (!digitalSignatureAllowed) return false;

        var clientAuth = certificate.Extensions
            .OfType<X509EnhancedKeyUsageExtension>()
            .SelectMany(extension => extension.EnhancedKeyUsages.Cast<Oid>())
            .Any(oid => oid.Value == "1.3.6.1.5.5.7.3.2");
        if (!clientAuth) return false;

        using var chain = new X509Chain();
        chain.ChainPolicy.TrustMode = X509ChainTrustMode.CustomRootTrust;
        chain.ChainPolicy.CustomTrustStore.Add(trustedCa);
        chain.ChainPolicy.RevocationMode = X509RevocationMode.NoCheck;
        chain.ChainPolicy.VerificationFlags = X509VerificationFlags.NoFlag;
        if (!chain.Build(certificate) || chain.ChainElements.Count == 0) return false;

        var root = chain.ChainElements[^1].Certificate;
        return CompanionCrypto.FixedTimeHexEquals(trustedCaSha256, CompanionCrypto.Sha256(root.RawData)) &&
               registry.TryAuthorize(deviceId, certificate, out _);
    }

    public bool TryGetApprovedDeviceId(X509Certificate2 certificate, out string deviceId)
    {
        deviceId = certificate.GetNameInfo(X509NameType.SimpleName, false);
        return Validate(certificate);
    }

    public bool TryGetApprovedDeviceRecord(
        X509Certificate2 certificate,
        out DeviceRegistry.DeviceRecord? record)
    {
        var deviceId = certificate.GetNameInfo(X509NameType.SimpleName, false);
        record = null;
        if (!Validate(certificate)) return false;
        return registry.TryGet(deviceId, certificate, out record);
    }
}

internal sealed class IdentitySessionStore
{
    internal sealed class Session(
        string sessionId,
        string deviceId,
        string token,
        DateTimeOffset expiresAtUtc,
        IEnumerable<string> capabilities,
        string? certificateSha256,
        TimeProvider timeProvider)
    {
        private readonly TimeProvider _timeProvider = timeProvider;
        public string SessionId { get; } = sessionId;
        public string DeviceId { get; } = deviceId;
        public string Token { get; } = token;
        public string? CertificateSha256 { get; } = certificateSha256;
        public IReadOnlySet<string> Capabilities { get; } =
            new HashSet<string>(capabilities, StringComparer.Ordinal);
        public DateTimeOffset ExpiresAtUtc { get; private set; } = expiresAtUtc;
        public long LastSequence { get; private set; }
        private bool _revoked;

        public bool IsExpired
        {
            get { lock (this) return _revoked || _timeProvider.GetUtcNow() >= ExpiresAtUtc; }
        }

        public void Revoke()
        {
            lock (this) _revoked = true;
        }

        public bool Renew(long sequence)
        {
            lock (this)
            {
                var now = _timeProvider.GetUtcNow();
                if (_revoked || now >= ExpiresAtUtc || sequence <= LastSequence) return false;
                LastSequence = sequence;
                ExpiresAtUtc = now.AddMinutes(15);
                return true;
            }
        }
    }

    private readonly ConcurrentDictionary<string, Session> _sessions = new(StringComparer.Ordinal);
    private readonly TimeProvider _timeProvider;

    public IdentitySessionStore(TimeProvider? timeProvider = null)
    {
        _timeProvider = timeProvider ?? TimeProvider.System;
    }

    public Session Create(string deviceId, IEnumerable<string>? capabilities = null, string? certificateSha256 = null)
    {
        var grantedCapabilities = capabilities?.Distinct(StringComparer.Ordinal).ToArray()
            ?? new[] { "identity.read" };
        if (certificateSha256 is not null && CompanionCrypto.NormalizeSha256(certificateSha256) is null)
            throw new ArgumentException("Session certificate fingerprint is invalid.", nameof(certificateSha256));
        var tokenBytes = RandomNumberGenerator.GetBytes(32);
        var token = Convert.ToBase64String(tokenBytes).TrimEnd('=').Replace('+', '-').Replace('/', '_');
        CryptographicOperations.ZeroMemory(tokenBytes);
        var session = new Session(
            Guid.NewGuid().ToString("D"), deviceId, token,
            _timeProvider.GetUtcNow().AddMinutes(15), grantedCapabilities, certificateSha256, _timeProvider);
        _sessions[session.SessionId] = session;
        return session;
    }

    public bool TryGet(string sessionId, string token, out Session? session)
    {
        session = null;
        if (!_sessions.TryGetValue(sessionId, out var candidate)) return false;
        var supplied = System.Text.Encoding.UTF8.GetBytes(token);
        var expected = System.Text.Encoding.UTF8.GetBytes(candidate.Token);
        var valid = supplied.Length == expected.Length &&
            CryptographicOperations.FixedTimeEquals(supplied, expected);
        CryptographicOperations.ZeroMemory(supplied);
        CryptographicOperations.ZeroMemory(expected);
        if (!valid) return false;
        if (candidate.IsExpired)
        {
            _sessions.TryRemove(sessionId, out _);
            return false;
        }
        session = candidate;
        return true;
    }

    public bool Renew(Session session, long sequence) => session.Renew(sequence);
    public void Revoke(Session session)
    {
        session.Revoke();
        _sessions.TryRemove(session.SessionId, out _);
    }

    public void RevokeDevice(string deviceId)
    {
        foreach (var pair in _sessions)
        {
            if (!string.Equals(pair.Value.DeviceId, deviceId, StringComparison.Ordinal)) continue;
            pair.Value.Revoke();
            _sessions.TryRemove(pair.Key, out _);
        }
    }
}

internal sealed record IdentityResponse(
    string DeviceId,
    string Product,
    string Version,
    string TransportSecurity,
    string Capability,
    string[] AllowedCapabilities);

internal sealed record DeviceStatusResponse(
    string Fingerprint,
    string DeviceId,
    string Subject,
    string SerialNumber,
    string Status,
    string ApprovedAtUtc,
    string LastSeenUtc,
    string NotBeforeUtc,
    string NotAfterUtc);

internal sealed record CreateSessionRequest(bool Consent, string[]? RequestedCapabilities);
internal sealed record SessionGrantResponse(string SessionId, string Token, string ExpiresAtUtc, string[] Capabilities);
internal sealed record HeartbeatRequest(long Sequence, bool UserActivity);

internal static class CompanionCrypto
{
    public static string Sha256(byte[] bytes) =>
        Convert.ToHexString(SHA256.HashData(bytes));

    public static string? NormalizeSha256(string? value)
    {
        if (string.IsNullOrWhiteSpace(value)) return null;
        var normalized = value.Replace(":", "", StringComparison.Ordinal)
            .Replace(" ", "", StringComparison.Ordinal).ToUpperInvariant();
        return normalized.Length == 64 && normalized.All(Uri.IsHexDigit) ? normalized : null;
    }

    public static bool FixedTimeHexEquals(string expected, string actual)
    {
        try
        {
            return CryptographicOperations.FixedTimeEquals(
                Convert.FromHexString(expected),
                Convert.FromHexString(actual));
        }
        catch (FormatException) { return false; }
    }
}

internal static class CompanionCertificateValidation
{
    public static void ValidateServerCertificate(X509Certificate2 certificate)
    {
        if (!certificate.HasPrivateKey)
            throw new InvalidOperationException("The HTTPS server certificate must include its private key.");
        var now = DateTime.UtcNow;
        if (now < certificate.NotBefore.ToUniversalTime() || now > certificate.NotAfter.ToUniversalTime())
            throw new InvalidOperationException("The HTTPS server certificate is outside its validity period.");
        var serverAuth = certificate.Extensions
            .OfType<X509EnhancedKeyUsageExtension>()
            .SelectMany(extension => extension.EnhancedKeyUsages.Cast<Oid>())
            .Any(oid => oid.Value == "1.3.6.1.5.5.7.3.1");
        if (!serverAuth)
            throw new InvalidOperationException("The HTTPS certificate must contain the TLS Server Authentication EKU.");
    }

    public static void ValidateClientCaCertificate(X509Certificate2 certificate)
    {
        var constraints = certificate.Extensions
            .OfType<X509BasicConstraintsExtension>()
            .FirstOrDefault();
        if (constraints is null || !constraints.CertificateAuthority)
            throw new InvalidOperationException("The trusted client certificate must be a CA root certificate.");
        var keyUsage = certificate.Extensions
            .OfType<X509KeyUsageExtension>()
            .FirstOrDefault();
        if (keyUsage is null || !keyUsage.KeyUsages.HasFlag(X509KeyUsageFlags.KeyCertSign))
            throw new InvalidOperationException("The trusted client CA must permit certificate signing.");
    }
}
