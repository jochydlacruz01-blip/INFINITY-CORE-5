using System.Security.Cryptography;
using System.Text.Json;
using System.Security.Cryptography.X509Certificates;

internal sealed class DeviceRegistry
{
    private readonly object _sync = new();
    private readonly string _path;
    private readonly Dictionary<string, DeviceRecord> _approved = new(StringComparer.Ordinal);
    private readonly HashSet<string> _revoked = new(StringComparer.Ordinal);

    internal sealed record DeviceRecord(
        string DeviceId,
        string CertificateSha256,
        DateTimeOffset ApprovedAtUtc,
        DateTimeOffset LastSeenUtc);

    public sealed record RegistryDocument(
        int SchemaVersion,
        DeviceRecord[] Approved,
        string[] Revoked);

    public DeviceRegistry(string path)
    {
        if (string.IsNullOrWhiteSpace(path))
            throw new ArgumentException("A persistent device registry path is required.", nameof(path));

        _path = Path.GetFullPath(path);
        using var fileLock = CrossProcessFileLock.Acquire(_path);
        Reload();
    }

    // Used only by the local administrator provisioning workflow, never by a network endpoint.
    public void Approve(string deviceId, X509Certificate2 certificate)
    {
        if (!IsValidDeviceId(deviceId))
            throw new ArgumentException("Device ID is invalid.", nameof(deviceId));
        if (!string.Equals(certificate.GetNameInfo(X509NameType.SimpleName, false), deviceId, StringComparison.Ordinal))
            throw new ArgumentException("Certificate CN does not match the approved device ID.", nameof(certificate));
        var fingerprint = Convert.ToHexString(SHA256.HashData(certificate.RawData));
        lock (_sync)
        {
            using var fileLock = CrossProcessFileLock.Acquire(_path);
            Reload();
            if (_revoked.Contains(deviceId))
                throw new InvalidOperationException("Revoked devices require a separate explicit re-enrollment process.");
            if (!_approved.ContainsKey(deviceId) && _approved.Count >= 1024)
                throw new InvalidOperationException("The device registry has reached its 1024-device limit.");
            _approved[deviceId] = new DeviceRecord(
                deviceId, fingerprint, DateTimeOffset.UtcNow, DateTimeOffset.UtcNow);
            Persist();
        }
    }

    public bool TryAuthorize(string deviceId, X509Certificate2 certificate, out DeviceRecord? record)
    {
        record = null;
        if (!IsValidDeviceId(deviceId)) return false;
        var fingerprint = Convert.ToHexString(SHA256.HashData(certificate.RawData));

        lock (_sync)
        {
            using var fileLock = CrossProcessFileLock.Acquire(_path);
            Reload();
            if (_revoked.Contains(deviceId) || !_approved.TryGetValue(deviceId, out var existing))
                return false;

            if (existing.CertificateSha256.Length != 64 ||
                !FixedTimeHexEquals(existing.CertificateSha256, fingerprint))
                return false;

            var updated = existing with
            {
                CertificateSha256 = fingerprint,
                LastSeenUtc = DateTimeOffset.UtcNow
            };
            _approved[deviceId] = updated;
            Persist();
            record = updated;
            return true;
        }
    }

    public bool TryGet(string deviceId, X509Certificate2 certificate, out DeviceRecord? record)
    {
        record = null;
        var fingerprint = Convert.ToHexString(SHA256.HashData(certificate.RawData));
        lock (_sync)
        {
            using var fileLock = CrossProcessFileLock.Acquire(_path);
            Reload();
            if (!IsValidDeviceId(deviceId) || _revoked.Contains(deviceId) || !_approved.TryGetValue(deviceId, out var existing))
                return false;
            if (existing.CertificateSha256.Length != 64 ||
                !FixedTimeHexEquals(existing.CertificateSha256, fingerprint))
                return false;
            var updated = existing with { LastSeenUtc = DateTimeOffset.UtcNow };
            _approved[deviceId] = updated;
            Persist();
            record = updated;
            return true;
        }
    }

    public bool Revoke(string deviceId)
    {
        if (!IsValidDeviceId(deviceId)) return false;
        lock (_sync)
        {
            using var fileLock = CrossProcessFileLock.Acquire(_path);
            Reload();
            if (!_revoked.Contains(deviceId) && _revoked.Count >= 4096)
                throw new InvalidOperationException("The device revocation registry has reached its 4096-entry limit.");
            var existed = _approved.Remove(deviceId);
            _revoked.Add(deviceId);
            Persist();
            return existed;
        }
    }

    public bool IsRevoked(string deviceId)
    {
        lock (_sync)
        {
            using var fileLock = CrossProcessFileLock.Acquire(_path);
            Reload();
            return _revoked.Contains(deviceId);
        }
    }

    private void Reload()
    {
        _approved.Clear();
        _revoked.Clear();
        Load();
    }

    private void Load()
    {
        if (!File.Exists(_path)) return;
        if (new FileInfo(_path).Length > 1024 * 1024)
            throw new InvalidDataException("The INFINITY device registry exceeds the 1 MiB limit.");
        var json = File.ReadAllText(_path);
        var document = JsonSerializer.Deserialize<RegistryDocument>(json)
            ?? throw new InvalidDataException("The INFINITY device registry is invalid.");
        if (document.SchemaVersion != 1 || document.Approved is null || document.Revoked is null ||
            document.Approved.Length > 1024 || document.Revoked.Length > 4096)
            throw new InvalidDataException("The INFINITY device registry schema or size is invalid.");

        foreach (var item in document.Approved)
        {
            if (item is null || !IsValidDeviceId(item.DeviceId) ||
                NormalizeSha256(item.CertificateSha256) is null ||
                item.ApprovedAtUtc == default || item.LastSeenUtc == default ||
                !_approved.TryAdd(item.DeviceId, item))
                throw new InvalidDataException("The INFINITY device registry contains an invalid or duplicate approved device.");
        }
        foreach (var id in document.Revoked)
        {
            if (!IsValidDeviceId(id) || !_revoked.Add(id) || _approved.ContainsKey(id))
                throw new InvalidDataException("The INFINITY device registry contains an invalid, duplicate, or simultaneously approved and revoked device.");
        }
    }

    private void Persist()
    {
        var directory = Path.GetDirectoryName(_path)
            ?? throw new InvalidOperationException("Device registry directory is invalid.");
        Directory.CreateDirectory(directory);
        var document = new RegistryDocument(
            1,
            _approved.Values.OrderBy(item => item.DeviceId, StringComparer.Ordinal).ToArray(),
            _revoked.OrderBy(id => id, StringComparer.Ordinal).ToArray());
        var json = JsonSerializer.Serialize(document, new JsonSerializerOptions { WriteIndented = true });
        var temporary = _path + "." + Guid.NewGuid().ToString("N") + ".tmp";
        try
        {
            File.WriteAllText(temporary, json);
            File.Move(temporary, _path, overwrite: true);
        }
        finally
        {
            if (File.Exists(temporary)) File.Delete(temporary);
        }
    }

    private static bool IsValidDeviceId(string? value) =>
        !string.IsNullOrEmpty(value) && value.Length is >= 1 and <= 64 &&
        value.All(character => character is >= 'A' and <= 'Z' or >= 'a' and <= 'z' or
            >= '0' and <= '9' or '.' or '_' or '-');

    private static string? NormalizeSha256(string? value)
    {
        if (string.IsNullOrWhiteSpace(value)) return null;
        var normalized = value.Replace(":", "", StringComparison.Ordinal).Replace(" ", "", StringComparison.Ordinal);
        return normalized.Length == 64 && normalized.All(Uri.IsHexDigit) ? normalized : null;
    }

    private static bool FixedTimeHexEquals(string expected, string actual)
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
