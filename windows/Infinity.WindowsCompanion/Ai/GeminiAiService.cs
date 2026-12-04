using System.Net.Http.Json;
using System.Text.Json;

namespace Infinity.WindowsCompanion.Ai;

/// <summary>Server-side Gemini client. API credentials are read only from the Windows process environment.</summary>
public sealed class GeminiAiService
{
    public const int MaximumPromptCharacters = 8_000;
    private static readonly Uri Endpoint = new("https://generativelanguage.googleapis.com/v1beta/models/");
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
        if (string.IsNullOrWhiteSpace(model)) model = "gemini-2.5-flash";
        if (model.Length > 80 || model.Any(character =>
                !(char.IsAsciiLetterOrDigit(character) || character is '-' or '_' or '.')))
            throw new InvalidOperationException("The configured Gemini model name is invalid.");

        var requestUri = new Uri($"{Endpoint}{Uri.EscapeDataString(model)}:generateContent");
        using var request = new HttpRequestMessage(HttpMethod.Post, requestUri);
        request.Headers.TryAddWithoutValidation("x-goog-api-key", apiKey);
        request.Headers.Accept.ParseAdd("application/json");
        request.Content = JsonContent.Create(new
        {
            contents = new[]
            {
                new { role = "user", parts = new[] { new { text = prompt } } }
            },
            generationConfig = new { maxOutputTokens = 1024, temperature = 0.4 }
        });

        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        timeout.CancelAfter(TimeSpan.FromSeconds(45));
        using var response = await httpClient.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, timeout.Token);
        if (!response.IsSuccessStatusCode)
            throw new HttpRequestException($"Gemini service returned HTTP {(int)response.StatusCode}.");

        await using var stream = await response.Content.ReadAsStreamAsync(timeout.Token);
        using var document = await JsonDocument.ParseAsync(stream, cancellationToken: timeout.Token);
        if (!document.RootElement.TryGetProperty("candidates", out var candidates) ||
            candidates.ValueKind != JsonValueKind.Array || candidates.GetArrayLength() == 0 ||
            !candidates[0].TryGetProperty("content", out var content) ||
            !content.TryGetProperty("parts", out var parts) || parts.ValueKind != JsonValueKind.Array)
            throw new InvalidDataException("Gemini returned no candidate text.");

        var answer = string.Join("\n", parts.EnumerateArray()
            .Where(part => part.TryGetProperty("text", out _))
            .Select(part => part.GetProperty("text").GetString())
            .Where(value => !string.IsNullOrWhiteSpace(value)));
        if (string.IsNullOrWhiteSpace(answer))
            throw new InvalidDataException("Gemini returned an empty answer.");
        return answer.Length <= 20_000 ? answer : answer[..20_000];
    }
}
