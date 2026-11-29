using System.Text.Json;

namespace Infinity.WindowsCompanion.Security;

/// <summary>Bounded persistent audit trail; never records tokens, keys, screen data or file contents.</summary>
public sealed class InfinityAuditLog
{
    private const long MaximumLogBytes = 2 * 1024 * 1024;
    private static readonly object Gate = new();
    private static readonly HashSet<string> AllowedOutcomes = new(StringComparer.Ordinal)
    {
        "allowed",
        "denied",
        "revoked",
        "failed",
        "active-operations-cancelled",
        "expired",
        "renewed",
        "already-inactive",
        "deleted",
        "filesystem-delete-failed",
        "not-found"
    };
    private readonly string directoryPath;

    public InfinityAuditLog(string? directoryPath = null)
    {
        var configuredDirectory = directoryPath ??
            Environment.GetEnvironmentVariable("INFINITY_AUDIT_DIRECTORY");
        this.directoryPath = Path.GetFullPath(string.IsNullOrWhiteSpace(configuredDirectory)
            ? Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData),
                "INFINITY", "WindowsCompanion", "Audit")
            : configuredDirectory);
    }
    private string LogPath => Path.Combine(directoryPath, "audit.jsonl");
    private string PreviousLogPath => Path.Combine(directoryPath, "audit.previous.jsonl");

    public void Write(
        string eventCode,
        string? certificateSha256,
        string? sessionId,
        string outcome,
        string? details = null)
    {
        if (eventCode.Length is < 1 or > 48 ||
            eventCode.Any(character => !(character is >= 'a' and <= 'z' or '.' or '-')))
            throw new ArgumentException("Audit event code is invalid.", nameof(eventCode));
        if (!IsValidOutcome(outcome))
            throw new ArgumentException("Audit outcome is invalid.", nameof(outcome));
        if (!IsValidDetails(details))
            throw new ArgumentException("Audit details are invalid.", nameof(details));

        var normalizedFingerprint = certificateSha256 is null
            ? null
            : CertificatePinning.NormalizeSha256Pin(certificateSha256)
                ?? throw new ArgumentException("Audit certificate fingerprint is invalid.", nameof(certificateSha256));
        var normalizedSession = sessionId is null
            ? null
            : Guid.TryParseExact(sessionId, "D", out var parsed)
                ? parsed.ToString("D")
                : throw new ArgumentException("Audit session ID is invalid.", nameof(sessionId));

        var record = new AuditRecord(
            DateTimeOffset.UtcNow,
            eventCode,
            normalizedFingerprint,
            normalizedSession,
            outcome,
            details);
        var json = JsonSerializer.Serialize(record);

        lock (Gate)
        {
            Directory.CreateDirectory(directoryPath);
            if (File.Exists(LogPath) && new FileInfo(LogPath).Length >= MaximumLogBytes)
            {
                if (File.Exists(PreviousLogPath)) File.Delete(PreviousLogPath);
                File.Move(LogPath, PreviousLogPath);
            }

            using var stream = new FileStream(
                LogPath,
                FileMode.Append,
                FileAccess.Write,
                FileShare.Read,
                4096,
                FileOptions.WriteThrough);
            using var writer = new StreamWriter(stream);
            writer.WriteLine(json);
            writer.Flush();
            stream.Flush(flushToDisk: true);
        }
    }

    /// <summary>
    /// Best-effort audit write for security watchdogs. A storage failure must never
    /// interrupt revocation, cancellation, or other fail-closed enforcement.
    /// </summary>
    public bool TryWrite(
        string eventCode,
        string? certificateSha256,
        string? sessionId,
        string outcome,
        string? details = null)
    {
        try
        {
            Write(eventCode, certificateSha256, sessionId, outcome, details);
            return true;
        }
        catch (Exception)
        {
            return false;
        }
    }

    internal static bool IsValidOutcome(string outcome) =>
        !string.IsNullOrEmpty(outcome) && AllowedOutcomes.Contains(outcome);

    internal static bool IsValidDetails(string? details) =>
        details is null ||
        (details.Length is > 0 and <= 128 &&
         details.All(character =>
             char.IsAsciiLetterOrDigit(character) || character is '=' or ';' or '-' or '_'));

    private sealed record AuditRecord(
        DateTimeOffset TimestampUtc,
        string EventCode,
        string? CertificateSha256,
        string? SessionId,
        string Outcome,
        string? Details);
}
