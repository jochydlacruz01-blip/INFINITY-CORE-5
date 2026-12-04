using System.Net;
using System.Text;
using System.Text.Json;
using Infinity.WindowsCompanion.Ai;
using Xunit;

namespace Infinity.WindowsCompanion.Tests;

public sealed class GeminiAiServiceTests
{
    [Fact]
    public async Task SendsApiKeyOnlyInHeaderAndExtractsInteractionsModelOutput()
    {
        Uri? capturedUri = null;
        string? capturedApiKey = null;
        string? capturedBody = null;
        var handler = new StubHandler(request =>
        {
            capturedUri = request.RequestUri;
            capturedApiKey = request.Headers.GetValues("x-goog-api-key").Single();
            capturedBody = request.Content!.ReadAsStringAsync().GetAwaiter().GetResult();
            return new HttpResponseMessage(HttpStatusCode.OK)
            {
                Content = new StringContent(
                    """{"status":"completed","steps":[{"type":"thought","signature":"ignored"},{"type":"model_output","content":[{"type":"text","text":"Hola desde Gemini."}]}]}""",
                    Encoding.UTF8, "application/json")
            };
        });
        var service = new GeminiAiService(new HttpClient(handler),
            () => "test-secret-not-for-logs", () => "gemini-3.8-flash");

        var answer = await service.GenerateAsync("Hola", CancellationToken.None);

        Assert.Equal("Hola desde Gemini.", answer);
        Assert.Equal("https://generativelanguage.googleapis.com/v1beta/interactions", capturedUri!.ToString());
        Assert.Equal("test-secret-not-for-logs", capturedApiKey);
        Assert.DoesNotContain("test-secret-not-for-logs", capturedUri.ToString());
        using var body = JsonDocument.Parse(capturedBody!);
        Assert.Equal("gemini-3.8-flash", body.RootElement.GetProperty("model").GetString());
        Assert.Equal("Hola", body.RootElement.GetProperty("input").GetString());
        Assert.False(body.RootElement.GetProperty("store").GetBoolean());
    }

    [Fact]
    public async Task RejectsMissingApiKeyBeforeNetworkRequest()
    {
        var handler = new StubHandler(_ => throw new Xunit.Sdk.XunitException("Network must not be called."));
        var service = new GeminiAiService(new HttpClient(handler), () => null);

        await Assert.ThrowsAsync<InvalidOperationException>(
            () => service.GenerateAsync("Hola", CancellationToken.None));
    }

    [Theory]
    [InlineData("")]
    [InlineData("   ")]
    public async Task RejectsEmptyPrompt(string prompt)
    {
        var service = new GeminiAiService(new HttpClient(new StubHandler(_ =>
            throw new Xunit.Sdk.XunitException("Network must not be called."))), () => "test-key");

        await Assert.ThrowsAsync<ArgumentException>(
            () => service.GenerateAsync(prompt, CancellationToken.None));
    }

    [Fact]
    public async Task RejectsInteractionsWithoutModelOutput()
    {
        var handler = new StubHandler(_ => new HttpResponseMessage(HttpStatusCode.OK)
        {
            Content = new StringContent(
                """{"status":"completed","steps":[{"type":"thought","signature":"ignored"}]}""",
                Encoding.UTF8, "application/json")
        });
        var service = new GeminiAiService(new HttpClient(handler), () => "test-key");

        await Assert.ThrowsAsync<InvalidDataException>(
            () => service.GenerateAsync("Hola", CancellationToken.None));
    }

    [Fact]
    public async Task RejectsIncompleteInteractions()
    {
        var handler = new StubHandler(_ => new HttpResponseMessage(HttpStatusCode.OK)
        {
            Content = new StringContent(
                """{"status":"incomplete","steps":[{"type":"model_output","content":[{"type":"text","text":"partial"}]}]}""",
                Encoding.UTF8, "application/json")
        });
        var service = new GeminiAiService(new HttpClient(handler), () => "test-key");

        await Assert.ThrowsAsync<InvalidDataException>(
            () => service.GenerateAsync("Hola", CancellationToken.None));
    }

    private sealed class StubHandler(Func<HttpRequestMessage, HttpResponseMessage> responder) : HttpMessageHandler
    {
        protected override Task<HttpResponseMessage> SendAsync(
            HttpRequestMessage request, CancellationToken cancellationToken) =>
            Task.FromResult(responder(request));
    }
}
