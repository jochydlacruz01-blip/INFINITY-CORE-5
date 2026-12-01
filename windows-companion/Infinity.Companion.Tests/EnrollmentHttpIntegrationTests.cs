using System.Net;
using System.Net.Sockets;
using System.Net.Security;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Hosting;
using Microsoft.AspNetCore.Http;
using Xunit;

public sealed class EnrollmentHttpIntegrationTests
{
    [Fact]
    public async Task PendingDownloadIs409AndApprovedDownloadReturnsExactStoredChain()
    {
        await using var host = await TestHost.StartAsync();
        var requestId = host.CreatePendingRequest();
        using var client = host.CreateEnrollmentClient();

        var pending = await client.GetAsync($"/v1/enrollment/requests/{requestId:D}/certificate");
        Assert.Equal(HttpStatusCode.Conflict, pending.StatusCode);
        var pendingBody = await pending.Content.ReadAsByteArrayAsync();
        Assert.False(pendingBody.SequenceEqual(host.ApprovedChainMarker));
        Assert.Equal("application/json", pending.Content.Headers.ContentType?.MediaType);

        var expectedChain = host.ApprovedChainMarker;
        Assert.True(host.Store.Approve(requestId, expectedChain));

        var approved = await client.GetAsync($"/v1/enrollment/requests/{requestId:D}/certificate");
        Assert.Equal(HttpStatusCode.OK, approved.StatusCode);
        Assert.Equal("application/pkix-cert", approved.Content.Headers.ContentType?.MediaType);
        Assert.Equal(expectedChain, await approved.Content.ReadAsByteArrayAsync());
        Assert.Equal("no-store", approved.Headers.CacheControl?.ToString());
    }

    [Fact]
    public async Task RejectedAndExpiredRequestsReturn410WithoutCertificateMaterial()
    {
        await using var host = await TestHost.StartAsync();
        using var client = host.CreateEnrollmentClient();

        var rejectedId = host.CreatePendingRequest();
        Assert.True(host.Store.Reject(rejectedId));
        var rejected = await client.GetAsync($"/v1/enrollment/requests/{rejectedId:D}/certificate");
        Assert.Equal(HttpStatusCode.Gone, rejected.StatusCode);
        Assert.False((await rejected.Content.ReadAsByteArrayAsync()).SequenceEqual(host.ApprovedChainMarker));

        var expiredId = host.CreatePendingRequest(TimeSpan.FromMinutes(1));
        host.Time.Advance(TimeSpan.FromMinutes(2));
        var expired = await client.GetAsync($"/v1/enrollment/requests/{expiredId:D}/certificate");
        Assert.Equal(HttpStatusCode.Gone, expired.StatusCode);
        Assert.False((await expired.Content.ReadAsByteArrayAsync()).SequenceEqual(host.ApprovedChainMarker));
    }

    [Fact]
    public async Task EnrollmentAndMtlsListenersRejectEachOthersRoutes()
    {
        await using var host = await TestHost.StartAsync();
        using var enrollmentClient = host.CreateEnrollmentClient();
        using var mtlsClient = host.CreateMtlsRouteClient(host.ApprovedClientCertificate);

        var identityOnEnrollment = await enrollmentClient.GetAsync("/v1/identity");
        Assert.Equal(HttpStatusCode.NotFound, identityOnEnrollment.StatusCode);

        var enrollmentOnMtls = await mtlsClient.PostAsync(
            "/v1/enrollment/requests",
            new StringContent("{}", System.Text.Encoding.UTF8, "application/json"));
        Assert.Equal(HttpStatusCode.NotFound, enrollmentOnMtls.StatusCode);

        var identityOnMtls = await mtlsClient.GetAsync("/v1/identity");
        Assert.Equal(HttpStatusCode.OK, identityOnMtls.StatusCode);
    }

    [Fact]
    public async Task ProductionStyleHttpsListenersNegotiateTls13AndEnforceClientCertificates()
    {
        await using var host = await TestHost.StartAsync();

        using var enrollmentClient = host.CreateEnrollmentClient();
        var enrollmentResponse = await enrollmentClient.GetAsync("/v1/identity");
        Assert.Equal(HttpStatusCode.NotFound, enrollmentResponse.StatusCode);

        using var approvedClient = host.CreateMtlsRouteClient(host.ApprovedClientCertificate);
        var identity = await approvedClient.GetAsync("/v1/identity");
        Assert.Equal(HttpStatusCode.OK, identity.StatusCode);

        using var missingCertificateClient = host.CreateMtlsRouteClient(null);
        await Assert.ThrowsAnyAsync<Exception>(() => missingCertificateClient.GetAsync("/v1/identity"));

        using var untrustedClient = host.CreateMtlsRouteClient(host.UntrustedClientCertificate);
        await Assert.ThrowsAnyAsync<Exception>(() => untrustedClient.GetAsync("/v1/identity"));
    }

    [Fact]
    public async Task MtlsHandshakeAcceptsRegisteredClientCertificate()
    {
        await using var host = await TestHost.StartAsync();
        var result = await host.RunMtlsHandshakeAsync(host.ApprovedClientCertificate);

        Assert.True(result.Accepted, result.Error);
        Assert.Equal(SslProtocols.Tls12, result.Protocol);
    }

    [Fact]
    public async Task MtlsHandshakeRejectsMissingClientCertificate()
    {
        await using var host = await TestHost.StartAsync();
        var result = await host.RunMtlsHandshakeAsync(null);

        Assert.False(result.Accepted);
    }

    [Fact]
    public async Task MtlsHandshakeRejectsUntrustedClientCertificate()
    {
        await using var host = await TestHost.StartAsync();
        var result = await host.RunMtlsHandshakeAsync(host.UntrustedClientCertificate);

        Assert.False(result.Accepted);
        Assert.True(result.PolicyRejected, result.Error);
    }

    private sealed class TestHost : IAsyncDisposable
    {
        private readonly WebApplication _app;
        private readonly string _temporaryDirectory;
        private readonly X509Certificate2 _ca;
        private readonly X509Certificate2 _serverCertificate;
        private readonly X509Certificate2 _approvedClientCertificate;
        private readonly X509Certificate2 _untrustedClientCertificate;
        private readonly ClientCertificatePolicy _certificatePolicy;

        private TestHost(
            WebApplication app,
            string temporaryDirectory,
            X509Certificate2 ca,
            X509Certificate2 serverCertificate,
            X509Certificate2 approvedClientCertificate,
            X509Certificate2 untrustedClientCertificate,
            ClientCertificatePolicy certificatePolicy,
            EnrollmentRequestStore store,
            ManualTimeProvider time,
            int enrollmentPort,
            int mtlsPort)
        {
            _app = app;
            _temporaryDirectory = temporaryDirectory;
            _ca = ca;
            _serverCertificate = serverCertificate;
            _approvedClientCertificate = approvedClientCertificate;
            _untrustedClientCertificate = untrustedClientCertificate;
            _certificatePolicy = certificatePolicy;
            Store = store;
            Time = time;
            EnrollmentPort = enrollmentPort;
            MtlsPort = mtlsPort;
        }

        public EnrollmentRequestStore Store { get; }
        public ManualTimeProvider Time { get; }
        public int EnrollmentPort { get; }
        public int MtlsPort { get; }
        public X509Certificate2 ApprovedClientCertificate => _approvedClientCertificate;
        public X509Certificate2 UntrustedClientCertificate => _untrustedClientCertificate;
        public byte[] ApprovedChainMarker { get; } =
            new byte[] { 0x30, 0x82, 0x01, 0x0A, 0x49, 0x4E, 0x46, 0x49, 0x4E, 0x49, 0x54, 0x59 };

        public static async Task<TestHost> StartAsync()
        {
            var now = DateTimeOffset.UtcNow;
            var time = new ManualTimeProvider(now);
            var temporaryDirectory = Path.Combine(
                Path.GetTempPath(), "infinity-connect-http-tests", Guid.NewGuid().ToString("N"));
            Directory.CreateDirectory(temporaryDirectory);

            using var caKey = ECDsa.Create(ECCurve.NamedCurves.nistP256);
            var caRequest = new CertificateRequest("CN=INFINITY-HTTP-TEST-CA", caKey, HashAlgorithmName.SHA256);
            caRequest.CertificateExtensions.Add(new X509BasicConstraintsExtension(true, true, 0, true));
            caRequest.CertificateExtensions.Add(new X509KeyUsageExtension(
                X509KeyUsageFlags.KeyCertSign | X509KeyUsageFlags.CrlSign, true));
            caRequest.CertificateExtensions.Add(new X509SubjectKeyIdentifierExtension(caRequest.PublicKey, false));
            var ca = caRequest.CreateSelfSigned(now.AddDays(-1), now.AddDays(30));

            using var serverKey = RSA.Create(2048);
            var serverRequest = new CertificateRequest(
                "CN=localhost", serverKey, HashAlgorithmName.SHA256, RSASignaturePadding.Pkcs1);
            serverRequest.CertificateExtensions.Add(new X509BasicConstraintsExtension(false, false, 0, true));
            serverRequest.CertificateExtensions.Add(new X509KeyUsageExtension(
                X509KeyUsageFlags.DigitalSignature | X509KeyUsageFlags.KeyEncipherment, true));
            var serverEku = new OidCollection { new("1.3.6.1.5.5.7.3.1") };
            serverRequest.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(serverEku, true));
            var san = new SubjectAlternativeNameBuilder();
            san.AddDnsName("localhost");
            san.AddIpAddress(IPAddress.Loopback);
            serverRequest.CertificateExtensions.Add(san.Build());
            using var generatedServerCertificate =
                serverRequest.CreateSelfSigned(now.AddMinutes(-5), now.AddDays(7));
            var serverCertificate = PersistPrivateKey(generatedServerCertificate);
            if (!serverCertificate.HasPrivateKey)
                throw new InvalidOperationException("The test TLS server certificate has no private key.");

            const string approvedDeviceId = "tablet-http-test";
            var approvedClientCertificate = CreateClientCertificate(ca, approvedDeviceId, now);
            using var rogueCaKey = ECDsa.Create(ECCurve.NamedCurves.nistP256);
            var rogueCaRequest = new CertificateRequest(
                "CN=UNTRUSTED-TEST-CA", rogueCaKey, HashAlgorithmName.SHA256);
            rogueCaRequest.CertificateExtensions.Add(new X509BasicConstraintsExtension(true, true, 0, true));
            rogueCaRequest.CertificateExtensions.Add(new X509KeyUsageExtension(X509KeyUsageFlags.KeyCertSign, true));
            using var rogueCa = rogueCaRequest.CreateSelfSigned(now.AddDays(-1), now.AddDays(30));
            var untrustedClientCertificate = CreateClientCertificate(rogueCa, "rogue-client", now);

            var registry = new DeviceRegistry(Path.Combine(temporaryDirectory, "devices.json"));
            registry.Approve(approvedDeviceId, approvedClientCertificate);
            var caSha256 = CompanionCrypto.Sha256(ca.RawData);
            var certificatePolicy = new ClientCertificatePolicy(ca, caSha256, registry);
            if (!certificatePolicy.Validate(approvedClientCertificate))
                throw new InvalidOperationException("Generated approved client certificate failed production policy validation.");

            var store = new EnrollmentRequestStore(Path.Combine(temporaryDirectory, "requests.json"), time);
            var enrollmentPort = GetFreePort();
            var mtlsPort = GetFreePort();
            while (mtlsPort == enrollmentPort) mtlsPort = GetFreePort();

            var builder = WebApplication.CreateBuilder(new WebApplicationOptions
            {
                EnvironmentName = "Development",
                ContentRootPath = AppContext.BaseDirectory
            });
            builder.WebHost.ConfigureKestrel(options =>
            {
                options.AddServerHeader = false;
                options.Listen(IPAddress.Loopback, mtlsPort, listen =>
                {
                    listen.UseHttps(https =>
                    {
                        https.ServerCertificate = serverCertificate;
                        https.SslProtocols = SslProtocols.Tls13;
                        https.ClientCertificateMode =
                            Microsoft.AspNetCore.Server.Kestrel.Https.ClientCertificateMode.RequireCertificate;
                        https.ClientCertificateValidation = (certificate, _, _) =>
                            certificate is not null && certificatePolicy.Validate(certificate);
                    });
                });
                options.Listen(IPAddress.Loopback, enrollmentPort, listen =>
                {
                    listen.UseHttps(https =>
                    {
                        https.ServerCertificate = serverCertificate;
                        https.SslProtocols = SslProtocols.Tls13;
                        https.ClientCertificateMode =
                            Microsoft.AspNetCore.Server.Kestrel.Https.ClientCertificateMode.NoCertificate;
                    });
                });
            });

            var app = builder.Build();
            app.UseMiddleware<ListenerIsolationMiddleware>(enrollmentPort, true);
            EnrollmentEndpointMapping.Map(app, store, new EnrollmentRateLimiter(time),
                ca, caSha256, Guid.NewGuid());
            app.MapGet("/v1/identity", () => Results.Ok(new { status = "authenticated" }));
            await app.StartAsync();

            return new TestHost(app, temporaryDirectory, ca, serverCertificate,
                approvedClientCertificate, untrustedClientCertificate, certificatePolicy,
                store, time, enrollmentPort, mtlsPort);
        }

        public Guid CreatePendingRequest(TimeSpan? lifetime = null)
        {
            var id = Guid.NewGuid();
            var now = Time.GetUtcNow();
            var challenge = System.Text.Encoding.UTF8.GetBytes("{}");
            var csr = new byte[] { 0x30, 0x01, 0x00 };
            var proof = new byte[8];
            var nonce = RandomNumberGenerator.GetBytes(32);
            var created = Store.TryCreatePending(id, "android-http-test", challenge, csr, proof, nonce,
                now.AddMinutes(4), now.Add(lifetime ?? TimeSpan.FromHours(1)));
            Assert.True(created);
            return id;
        }

        public HttpClient CreateEnrollmentClient() => CreateHttpsClient(EnrollmentPort, null);
        public HttpClient CreateMtlsRouteClient(X509Certificate2? certificate = null) =>
            CreateHttpsClient(MtlsPort, certificate);

        private HttpClient CreateHttpsClient(int port, X509Certificate2? clientCertificate)
        {
            var handler = new HttpClientHandler
            {
                SslProtocols = SslProtocols.Tls13,
                ServerCertificateCustomValidationCallback = (_, certificate, _, errors) =>
                    certificate is not null &&
                    (errors & SslPolicyErrors.RemoteCertificateNameMismatch) == 0 &&
                    string.Equals(certificate.GetCertHashString(), _serverCertificate.GetCertHashString(),
                        StringComparison.OrdinalIgnoreCase)
            };
            if (clientCertificate is not null)
                handler.ClientCertificates.Add(clientCertificate);
            return new HttpClient(handler)
            {
                BaseAddress = new Uri($"https://localhost:{port}"),
                Timeout = TimeSpan.FromSeconds(10)
            };
        }

        public async Task<(bool Accepted, SslProtocols Protocol, string Error, bool PolicyRejected)> RunMtlsHandshakeAsync(
            X509Certificate2? clientCertificate)
        {
            var listener = new TcpListener(IPAddress.Loopback, 0);
            listener.Start();
            var port = ((IPEndPoint)listener.LocalEndpoint).Port;

            var serverTask = Task.Run(async () =>
            {
                using var accepted = await listener.AcceptTcpClientAsync();
                var policyRejected = false;
                using var ssl = new SslStream(accepted.GetStream(), leaveInnerStreamOpen: false,
                    (_, certificate, _, _) =>
                    {
                        if (certificate is null)
                        {
                            policyRejected = true;
                            return false;
                        }
                        using var presented = new X509Certificate2(certificate);
                        var valid = _certificatePolicy.Validate(presented);
                        if (!valid) policyRejected = true;
                        return valid;
                    });
                try
                {
                    await ssl.AuthenticateAsServerAsync(new SslServerAuthenticationOptions
                    {
                        ServerCertificate = _serverCertificate,
                        ClientCertificateRequired = true,
                        EnabledSslProtocols = SslProtocols.Tls12
                    });
                    return (true, ssl.SslProtocol, "", policyRejected);
                }
                catch (Exception ex) when (ex is AuthenticationException or IOException)
                {
                    return (false, SslProtocols.None, ex.GetType().Name + ": " + ex.Message, policyRejected);
                }
            });

            try
            {
                using var client = new TcpClient();
                await client.ConnectAsync(IPAddress.Loopback, port);
                using var ssl = new SslStream(client.GetStream(), leaveInnerStreamOpen: false,
                    (_, _, _, _) => true);
                var certificates = new X509CertificateCollection();
                if (clientCertificate is not null) certificates.Add(clientCertificate);
                var clientError = "";
                try
                {
                    await ssl.AuthenticateAsClientAsync(new SslClientAuthenticationOptions
                    {
                        TargetHost = "localhost",
                        ClientCertificates = certificates,
                        EnabledSslProtocols = SslProtocols.Tls12
                    });
                }
                catch (Exception ex) when (ex is AuthenticationException or IOException)
                {
                    clientError = ex.GetType().Name + ": " + ex.Message;
                }

                var result = await serverTask.WaitAsync(TimeSpan.FromSeconds(10));
                var combinedError = string.Join(" | ", new[] { result.Item3, clientError }.Where(value => !string.IsNullOrWhiteSpace(value)));
                return (result.Item1, result.Item2, combinedError, result.Item4);
            }
            finally
            {
                listener.Stop();
            }
        }

        private static HttpClient CreateHttpClient(int port) => new()
        {
            BaseAddress = new Uri($"http://127.0.0.1:{port}"),
            Timeout = TimeSpan.FromSeconds(10)
        };

        public async ValueTask DisposeAsync()
        {
            await _app.StopAsync();
            await _app.DisposeAsync();
            _approvedClientCertificate.Dispose();
            _untrustedClientCertificate.Dispose();
            _serverCertificate.Dispose();
            _ca.Dispose();
            if (Directory.Exists(_temporaryDirectory))
                Directory.Delete(_temporaryDirectory, recursive: true);
        }

        private static X509Certificate2 CreateClientCertificate(
            X509Certificate2 issuer,
            string deviceId,
            DateTimeOffset now)
        {
            using var key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
            var request = new CertificateRequest($"CN={deviceId}", key, HashAlgorithmName.SHA256);
            request.CertificateExtensions.Add(new X509BasicConstraintsExtension(false, false, 0, true));
            request.CertificateExtensions.Add(new X509KeyUsageExtension(X509KeyUsageFlags.DigitalSignature, true));
            var eku = new OidCollection { new("1.3.6.1.5.5.7.3.2") };
            request.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(eku, true));
            request.CertificateExtensions.Add(new X509SubjectKeyIdentifierExtension(request.PublicKey, false));
            using var publicCertificate = request.Create(
                issuer, now.AddMinutes(-5), now.AddDays(7), RandomNumberGenerator.GetBytes(16));
            using var certificateWithKey = publicCertificate.CopyWithPrivateKey(key);
            return PersistPrivateKey(certificateWithKey);
        }

        private static X509Certificate2 PersistPrivateKey(X509Certificate2 certificate)
        {
            const string password = "infinity-test-key-storage";
            var pfx = certificate.Export(X509ContentType.Pfx, password);
            try
            {
                return new X509Certificate2(
                    pfx, password,
                    X509KeyStorageFlags.UserKeySet | X509KeyStorageFlags.PersistKeySet |
                    X509KeyStorageFlags.Exportable);
            }
            finally
            {
                CryptographicOperations.ZeroMemory(pfx);
            }
        }

        private static int GetFreePort()
        {
            using var listener = new TcpListener(IPAddress.Loopback, 0);
            listener.Start();
            return ((IPEndPoint)listener.LocalEndpoint).Port;
        }
    }

    private sealed class ManualTimeProvider(DateTimeOffset now) : TimeProvider
    {
        private DateTimeOffset _now = now;
        public override DateTimeOffset GetUtcNow() => _now;
        public void Advance(TimeSpan amount) => _now = _now.Add(amount);
    }
}
