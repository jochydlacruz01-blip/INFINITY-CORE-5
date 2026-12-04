using System.Net;
using System.Text;
using Infinity.WindowsCompanion.Ai;
using Xunit;

namespace Infinity.WindowsCompanion.Tests;

public sealed class GeminiAiServiceTests
{
    [Fact]
    public async Task SendsApiKeyOnlyInHeaderAndExtractsCandidateText()
    {
        HttpRequestMessage? captured = null;
        var handler = new StubHandler(request =>
        {
            captured = request;
            return new HttpResponseMessage(HttpStatusCode.OK)
            {
                Content = new StringContent(
                    """{"candidates":[{"content":{"parts":[{"text":"Hola desde Gemini."}]}}]}""",
                    Encoding.UTF8, "application/json")
            };
        });
        var service = new GeminiAiService(new HttpClient(handler),
            () => "test-secret-not-for-logs", () => "gemini-2.5-flash");

        var answer = await service.GenerateAsync("Hola", CancellationToken.None);

        Assert.Equal("Hola desde Gemini.", answer);
        Assert.NotNull(captured);
        Assert.True(captured!.Headers.Contains("x-goog-api-key"));
        Assert.DoesNotContain("test-secret-not-for-logs", captured.RequestUri!.ToString());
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

    private sealed class StubHandler(Func<HttpRequestMessage, HttpResponseMessage> responder) : HttpMessageHandler
    {
        protected override Task<HttpResponseMessage> SendAsync(
            HttpRequestMessage request, CancellationToken cancellationToken) =>
            Task.FromResult(responder(request));
    }
}
