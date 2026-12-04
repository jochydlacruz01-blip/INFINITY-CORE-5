using System.Net.Http.Json;
using System.Text.Json;

namespace Infinity.WindowsCompanion.Ai;

/// <summary>Server-side Gemini client. API credentials are read only from the Windows process environment.</summary>
public sealed class GeminiAiService
{
    public const int MaximumPromptCharacters = 8_000;
    private static readonly Uri Endpoint = new("https://generativelanguage.googleapis.com/v1beta/interactions");
    private readonly HttpClient httpClient;
    private readonly Func<string?> apiKeyProvider;
    private readonly Func<string?> modelProvider;

    public GeminiAiService(
        HttpClient? httpClient = null,
        Func<string?>? apiKeyProvider = null,
        Func<string?>? modelProvider = null)
    {
        this.httpClient = httpClient ?? new HttpClient();
        this.apiKeyProvider = apiKeyProvider ?? (() => Environment.GetEnvironmentVariable("GEMINI_API_KEY"));
        this.modelProvider = modelProvider ?? (() => Environment.GetEnvironmentVariable("INFINITY_GEMINI_MODEL"));
    }

    public async Task<string> GenerateAsync(string prompt, CancellationToken cancellationToken)
    {
        if (string.IsNullOrWhiteSpace(prompt) || prompt.Length > MaximumPromptCharacters)
            throw new ArgumentException("The prompt must contain between 1 and 8000 characters.", nameof(prompt));

        var apiKey = apiKeyProvider();
        if (string.IsNullOrWhiteSpace(apiKey))
            throw new InvalidOperationException("Gemini is not configured on Windows.");

        var model = modelProvider();
        if (string.IsNullOrWhiteSpace(model)) model = "gemini-3.8-flash";
        if (model.Length > 80 || model.Any(character =>
                !(char.IsAsciiLetterOrDigit(character) || character is '-' or '_' or '.')))
            throw new InvalidOperationException("The configured Gemini model name is invalid.");

        var requestUri = Endpoint;
        using var request = new HttpRequestMessage(HttpMethod.Post, requestUri);
        request.Headers.TryAddWithoutValidation("x-goog-api-key", apiKey);
        request.Headers.Accept.ParseAdd("application/json");
        request.Content = JsonContent.Create(new
        {
            model,
            input = prompt,
            store = false
        });

        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        timeout.CancelAfter(TimeSpan.FromSeconds(45));
        using var response = await httpClient.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, timeout.Token);
        if (!response.IsSuccessStatusCode)
            throw new HttpRequestException($"Gemini service returned HTTP {(int)response.StatusCode}.");

        await using var stream = await response.Content.ReadAsStreamAsync(timeout.Token);
        using var document = await JsonDocument.ParseAsync(stream, cancellationToken: timeout.Token);
        if (!document.RootElement.TryGetProperty("output_text", out var outputText) ||
            outputText.ValueKind != JsonValueKind.String)
            throw new InvalidDataException("Gemini returned no output text.");

        var answer = outputText.GetString();
        if (string.IsNullOrWhiteSpace(answer))
            throw new InvalidDataException("Gemini returned an empty answer.");
        return answer.Length <= 20_000 ? answer : answer[..20_000];
    }
}
