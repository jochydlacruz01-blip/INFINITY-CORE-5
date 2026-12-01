using System.Collections.Concurrent;
using System.Security.Cryptography;
using System.Text.Json;

internal sealed class FileTransferSandbox
{
    internal const long MaxFileBytes = 50L * 1024 * 1024;
    internal const long DefaultDeviceQuotaBytes = 500L * 1024 * 1024;
    internal const int DefaultMaxFilesPerDevice = 100;

    internal sealed record FileMetadata(
        string FileId,
        string FileName,
        long Length,
        string Sha256,
        DateTimeOffset CreatedAtUtc);

    internal sealed record StoreResult(string FileId, string FileName, long Length, string Sha256, DateTimeOffset CreatedAtUtc);

    private readonly string _root;
    private readonly long _quotaBytes;
    private readonly int _maxFilesPerDevice;
    private readonly ConcurrentDictionary<string, SemaphoreSlim> _locks = new(StringComparer.Ordinal);
    private static readonly JsonSerializerOptions JsonOptions = new(JsonSerializerDefaults.Web);

    public FileTransferSandbox(string root, long quotaBytes = DefaultDeviceQuotaBytes,
        int maxFilesPerDevice = DefaultMaxFilesPerDevice)
    {
        if (string.IsNullOrWhiteSpace(root)) throw new ArgumentException("A sandbox root is required.", nameof(root));
        if (quotaBytes < 1 || quotaBytes > 10L * 1024 * 1024 * 1024)
            throw new ArgumentOutOfRangeException(nameof(quotaBytes));
        if (maxFilesPerDevice is < 1 or > 1000) throw new ArgumentOutOfRangeException(nameof(maxFilesPerDevice));
        _root = Path.GetFullPath(root);
        _quotaBytes = quotaBytes;
        _maxFilesPerDevice = maxFilesPerDevice;
        Directory.CreateDirectory(_root);
        RejectReparsePoint(_root);
    }

    public async Task<StoreResult> StoreAsync(string deviceId, string fileName, Stream source, string expectedSha256,
        CancellationToken cancellationToken)
    {
        ValidateDeviceId(deviceId);
        ValidateFileName(fileName);
        var expected = CompanionCrypto.NormalizeSha256(expectedSha256)
            ?? throw new InvalidDataException("A valid expected SHA-256 digest is required.");
        ArgumentNullException.ThrowIfNull(source);

        var deviceDirectory = GetDeviceDirectory(deviceId);
        var gate = _locks.GetOrAdd(deviceId, _ => new SemaphoreSlim(1, 1));
        await gate.WaitAsync(cancellationToken);
        try
        {
            EnsureSafeDirectory(deviceDirectory);
            var current = ReadUsage(deviceDirectory);
            if (current.FileCount >= _maxFilesPerDevice)
                throw new InvalidOperationException("The per-device file-count quota has been reached.");

            var fileId = Guid.NewGuid().ToString("D");
            var blobPath = Path.Combine(deviceDirectory, fileId + ".blob");
            var metadataPath = Path.Combine(deviceDirectory, fileId + ".json");
            var temporaryBlob = Path.Combine(deviceDirectory, "." + fileId + "." + Guid.NewGuid().ToString("N") + ".tmp");
            var temporaryMetadata = Path.Combine(deviceDirectory, "." + fileId + "." + Guid.NewGuid().ToString("N") + ".meta.tmp");
            long length = 0;
            string digest;
            try
            {
                using var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
                await using (var output = new FileStream(temporaryBlob, FileMode.CreateNew, FileAccess.Write,
                    FileShare.None, 64 * 1024, FileOptions.Asynchronous | FileOptions.SequentialScan))
                {
                    var buffer = new byte[64 * 1024];
                    while (true)
                    {
                        var read = await source.ReadAsync(buffer.AsMemory(), cancellationToken);
                        if (read == 0) break;
                        length = checked(length + read);
                        if (length > MaxFileBytes)
                            throw new InvalidDataException("The maximum file size is 50 MiB.");
                        if (length > _quotaBytes - current.TotalBytes)
                            throw new InvalidOperationException("The per-device storage quota would be exceeded.");
                        hash.AppendData(buffer, 0, read);
                        await output.WriteAsync(buffer.AsMemory(0, read), cancellationToken);
                    }
                    await output.FlushAsync(cancellationToken);
                    output.Flush(flushToDisk: true);
                }

                digest = Convert.ToHexString(hash.GetHashAndReset());
                if (!CompanionCrypto.FixedTimeHexEquals(expected, digest))
                    throw new InvalidDataException("Uploaded content does not match the supplied SHA-256 digest.");

                var created = DateTimeOffset.UtcNow;
                var metadata = new FileMetadata(fileId, fileName, length, digest, created);
                var metadataBytes = System.Text.Encoding.UTF8.GetBytes(JsonSerializer.Serialize(metadata, JsonOptions));
                await using (var metadataOutput = new FileStream(temporaryMetadata, FileMode.CreateNew,
                    FileAccess.Write, FileShare.None, 4096, FileOptions.Asynchronous | FileOptions.WriteThrough))
                {
                    await metadataOutput.WriteAsync(metadataBytes, cancellationToken);
                    await metadataOutput.FlushAsync(cancellationToken);
                    metadataOutput.Flush(flushToDisk: true);
                }

                File.Move(temporaryBlob, blobPath);
                try { File.Move(temporaryMetadata, metadataPath); }
                catch
                {
                    if (File.Exists(blobPath)) File.Delete(blobPath);
                    throw;
                }
                return new StoreResult(fileId, fileName, length, digest, created);
            }
            finally
            {
                TryDelete(temporaryBlob);
                TryDelete(temporaryMetadata);
            }
        }
        finally { gate.Release(); }
    }

    public async Task<IReadOnlyList<FileMetadata>> ListAsync(string deviceId, CancellationToken cancellationToken)
    {
        ValidateDeviceId(deviceId);
        var directory = GetDeviceDirectory(deviceId);
        var gate = _locks.GetOrAdd(deviceId, _ => new SemaphoreSlim(1, 1));
        await gate.WaitAsync(cancellationToken);
        try
        {
            if (!Directory.Exists(directory)) return Array.Empty<FileMetadata>();
            EnsureSafeDirectory(directory);
            var results = new List<FileMetadata>();
            foreach (var path in Directory.EnumerateFiles(directory, "*.json", SearchOption.TopDirectoryOnly))
            {
                cancellationToken.ThrowIfCancellationRequested();
                var metadata = await ReadMetadataAsync(path, cancellationToken);
                var blob = GetBlobPath(directory, metadata.FileId);
                if (!File.Exists(blob)) throw new InvalidDataException("Sandbox metadata references a missing file.");
                RejectReparsePoint(blob);
                var info = new FileInfo(blob);
                if (info.Length != metadata.Length) throw new InvalidDataException("Sandbox file length does not match its metadata.");
                results.Add(metadata);
            }
            return results.OrderByDescending(item => item.CreatedAtUtc).ToArray();
        }
        finally { gate.Release(); }
    }

    public async Task<(Stream Content, FileMetadata Metadata)> OpenReadAsync(string deviceId, string fileId,
        CancellationToken cancellationToken)
    {
        ValidateDeviceId(deviceId);
        ValidateFileId(fileId);
        var directory = GetDeviceDirectory(deviceId);
        var gate = _locks.GetOrAdd(deviceId, _ => new SemaphoreSlim(1, 1));
        await gate.WaitAsync(cancellationToken);
        try
        {
            EnsureSafeDirectory(directory);
            var metadata = await ReadMetadataAsync(Path.Combine(directory, fileId + ".json"), cancellationToken);
            var blob = GetBlobPath(directory, fileId);
            RejectReparsePoint(blob);
            var content = new FileStream(blob, FileMode.Open, FileAccess.Read, FileShare.Read,
                64 * 1024, FileOptions.Asynchronous | FileOptions.SequentialScan);
            try
            {
                if (content.Length != metadata.Length) throw new InvalidDataException("Sandbox file length verification failed.");
                var actual = Convert.ToHexString(await SHA256.HashDataAsync(content, cancellationToken));
                if (!CompanionCrypto.FixedTimeHexEquals(metadata.Sha256, actual))
                    throw new InvalidDataException("Sandbox file SHA-256 verification failed.");
                content.Position = 0;
                return (content, metadata);
            }
            catch
            {
                await content.DisposeAsync();
                throw;
            }
        }
        finally { gate.Release(); }
    }

    public async Task<bool> DeleteAsync(string deviceId, string fileId, CancellationToken cancellationToken)
    {
        ValidateDeviceId(deviceId);
        ValidateFileId(fileId);
        var directory = GetDeviceDirectory(deviceId);
        var gate = _locks.GetOrAdd(deviceId, _ => new SemaphoreSlim(1, 1));
        await gate.WaitAsync(cancellationToken);
        try
        {
            if (!Directory.Exists(directory)) return false;
            EnsureSafeDirectory(directory);
            var metadataPath = Path.Combine(directory, fileId + ".json");
            var blobPath = GetBlobPath(directory, fileId);
            if (!File.Exists(metadataPath) || !File.Exists(blobPath)) return false;
            RejectReparsePoint(metadataPath);
            RejectReparsePoint(blobPath);
            _ = await ReadMetadataAsync(metadataPath, cancellationToken);
            // Remove the visible index first. If the process stops between deletes, the
            // remaining orphan blob is invisible but remains quota-accounted.
            File.Delete(metadataPath);
            File.Delete(blobPath);
            return true;
        }
        finally { gate.Release(); }
    }

    private (int FileCount, long TotalBytes) ReadUsage(string directory)
    {
        var count = 0;
        long total = 0;
        foreach (var path in Directory.EnumerateFiles(directory, "*", SearchOption.TopDirectoryOnly))
        {
            var name = Path.GetFileName(path);
            var isBlob = name.EndsWith(".blob", StringComparison.Ordinal);
            var isTemporary = name.EndsWith(".tmp", StringComparison.Ordinal);
            if (!isBlob && !isTemporary) continue;
            RejectReparsePoint(path);
            var info = new FileInfo(path);
            if (isBlob || (isTemporary && !name.EndsWith(".meta.tmp", StringComparison.Ordinal)))
                count++;
            total = checked(total + info.Length);
        }
        if (total > _quotaBytes) throw new InvalidDataException("Existing sandbox data or abandoned temporary uploads exceed the configured device quota.");
        return (count, total);
    }

    private async Task<FileMetadata> ReadMetadataAsync(string path, CancellationToken cancellationToken)
    {
        RejectReparsePoint(path);
        await using var input = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read,
            4096, FileOptions.Asynchronous | FileOptions.SequentialScan);
        if (input.Length is <= 0 or > 4096) throw new InvalidDataException("Sandbox metadata size is invalid.");
        FileMetadata metadata;
        try
        {
            metadata = await JsonSerializer.DeserializeAsync<FileMetadata>(input, JsonOptions, cancellationToken)
                ?? throw new InvalidDataException("Sandbox metadata is empty.");
        }
        catch (JsonException ex) { throw new InvalidDataException("Sandbox metadata JSON is malformed.", ex); }
        try { ValidateFileId(metadata.FileId); }
        catch (ArgumentException ex) { throw new InvalidDataException("Sandbox metadata contains an invalid file identifier.", ex); }
        try { ValidateFileName(metadata.FileName); }
        catch (InvalidDataException ex) { throw new InvalidDataException("Sandbox metadata contains an unsafe file name.", ex); }
        if (!string.Equals(Path.GetFileNameWithoutExtension(path), metadata.FileId, StringComparison.Ordinal) ||
            metadata.Length < 0 || metadata.Length > MaxFileBytes ||
            CompanionCrypto.NormalizeSha256(metadata.Sha256) is null || metadata.CreatedAtUtc == default)
            throw new InvalidDataException("Sandbox metadata fields are invalid.");
        return metadata;
    }

    private string GetDeviceDirectory(string deviceId)
    {
        var key = Convert.ToHexString(SHA256.HashData(System.Text.Encoding.UTF8.GetBytes(deviceId)));
        return Path.Combine(_root, key);
    }

    private string GetBlobPath(string directory, string fileId) =>
        Path.GetFullPath(Path.Combine(directory, fileId + ".blob"));

    private void EnsureSafeDirectory(string directory)
    {
        var full = Path.GetFullPath(directory);
        if (!full.StartsWith(_root + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase))
            throw new InvalidDataException("Sandbox path escaped its configured root.");
        Directory.CreateDirectory(full);
        RejectReparsePoint(_root);
        RejectReparsePoint(full);
    }

    private static void RejectReparsePoint(string path)
    {
        var attributes = File.GetAttributes(path);
        if ((attributes & FileAttributes.ReparsePoint) != 0)
            throw new InvalidDataException("Sandbox paths cannot contain symbolic links or reparse points.");
    }

    private static void ValidateFileName(string fileName)
    {
        if (string.IsNullOrWhiteSpace(fileName) || fileName.Length > 128 ||
            fileName is "." or ".." ||
            fileName.Any(character => char.IsControl(character) || character is '/' or '\\' or ':' or '<' or '>' or '"' or '|' or '?' or '*') ||
            fileName.EndsWith(' ') || fileName.EndsWith('.'))
            throw new InvalidDataException("File name is invalid.");
        var stem = fileName.Split('.')[0].TrimEnd(' ', '.');
        if (new[] { "CON", "PRN", "AUX", "NUL" }.Contains(stem, StringComparer.OrdinalIgnoreCase) ||
            (stem.Length == 4 && (stem.StartsWith("COM", StringComparison.OrdinalIgnoreCase) ||
             stem.StartsWith("LPT", StringComparison.OrdinalIgnoreCase)) && stem[3] is >= '1' and <= '9'))
            throw new InvalidDataException("File name is reserved by Windows.");
    }

    private static void ValidateDeviceId(string deviceId)
    {
        if (string.IsNullOrWhiteSpace(deviceId) || deviceId.Length > 64 ||
            deviceId.Any(character => !(char.IsAsciiLetterOrDigit(character) || character is '.' or '_' or '-')))
            throw new ArgumentException("Device ID is invalid.", nameof(deviceId));
    }

    private static void ValidateFileId(string fileId)
    {
        if (!Guid.TryParseExact(fileId, "D", out var parsed) ||
            !string.Equals(parsed.ToString("D"), fileId, StringComparison.Ordinal))
            throw new ArgumentException("File ID must be a canonical GUID in D format.", nameof(fileId));
    }

    private static void TryDelete(string path)
    {
        try { if (File.Exists(path)) File.Delete(path); } catch (IOException) { }
    }
}

internal static class FileTransferPolicy
{
    // Keep disabled until source review, automated validation and explicit user acceptance finish.
    public static readonly bool Enabled = false;
}
