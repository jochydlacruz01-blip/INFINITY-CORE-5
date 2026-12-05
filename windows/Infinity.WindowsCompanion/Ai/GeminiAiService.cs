using System.Net.Http.Json;
using System.Text;
using System.Text.Json;

namespace Infinity.WindowsCompanion.Ai;

/// <summary>Server-side Gemini client. API credentials are read only from the Windows process environment.</summary>
public sealed class GeminiAiService
{
    public const int MaximumPromptCharacters = 8_000;
    private const int MaximumResponseBytes = 256 * 1024;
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

        using var request = new HttpRequestMessage(HttpMethod.Post, Endpoint);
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
        using var response = await httpClient.SendAsync(
            request, HttpCompletionOption.ResponseHeadersRead, timeout.Token);

        if (!response.IsSuccessStatusCode)
        {
            // Do not include provider response bodies or credentials in exceptions/logs.
            throw new HttpRequestException(
                $"Gemini service returned HTTP {(int)response.StatusCode}.",
                null,
                response.StatusCode);
        }

        if (response.Content.Headers.ContentLength is long length && length > MaximumResponseBytes)
            throw new InvalidDataException("Gemini response exceeded the supported size.");

        await using var stream = await response.Content.ReadAsStreamAsync(timeout.Token);
        using var buffer = new MemoryStream();
        var chunk = new byte[8 * 1024];
        while (true)
        {
            var read = await stream.ReadAsync(chunk, timeout.Token);
            if (read == 0) break;
            if (buffer.Length + read > MaximumResponseBytes)
                throw new InvalidDataException("Gemini response exceeded the supported size.");
            await buffer.WriteAsync(chunk.AsMemory(0, read), timeout.Token);
        }

        using var document = JsonDocument.Parse(buffer.ToArray(), new JsonDocumentOptions { MaxDepth = 32 });
        var answer = ExtractOutputText(document.RootElement);
        if (string.IsNullOrWhiteSpace(answer))
            throw new InvalidDataException("Gemini returned an empty answer.");
        return answer.Length <= 20_000 ? answer : answer[..20_000];
    }

    private static string ExtractOutputText(JsonElement root)
    {
        // The Interactions REST API returns steps[].model_output.content[].text.
        // output_text is accepted as a forward-compatible convenience field when present.
        if (root.TryGetProperty("output_text", out var outputText) &&
            outputText.ValueKind == JsonValueKind.String)
            return outputText.GetString() ?? string.Empty;

        if (root.TryGetProperty("status", out var status) &&
            status.ValueKind == JsonValueKind.String &&
            status.GetString() is "failed" or "cancelled" or "incomplete")
            throw new InvalidDataException("Gemini interaction did not complete successfully.");

        if (!root.TryGetProperty("steps", out var steps) || steps.ValueKind != JsonValueKind.Array)
            throw new InvalidDataException("Gemini response did not contain interaction output steps.");

        var output = new StringBuilder();
        foreach (var step in steps.EnumerateArray())
        {
            if (!step.TryGetProperty("type", out var stepType) ||
                stepType.ValueKind != JsonValueKind.String ||
                stepType.GetString() != "model_output")
                continue;
            if (!step.TryGetProperty("content", out var content) || content.ValueKind != JsonValueKind.Array)
                continue;

            foreach (var part in content.EnumerateArray())
            {
                if (part.TryGetProperty("type", out var partType) &&
                    partType.ValueKind == JsonValueKind.String &&
                    partType.GetString() == "text" &&
                    part.TryGetProperty("text", out var text) &&
                    text.ValueKind == JsonValueKind.String)
                {
                    output.Append(text.GetString());
                    if (output.Length > 20_000) return output.ToString(0, 20_000);
                }
            }
        }

        return output.ToString();
    }
}
