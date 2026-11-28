using Xunit;
using System.Security.Cryptography;

public sealed class FileTransferSandboxTests
{
    [Fact]
    public async Task StoredFilesAreVisibleOnlyToTheirOwningDevice()
    {
        var root = NewRoot();
        try
        {
            var sandbox = new FileTransferSandbox(root);
            var bytes = System.Text.Encoding.UTF8.GetBytes("private tablet data");
            var stored = await sandbox.StoreAsync("tablet-a", "sample.bin", new MemoryStream(bytes),
                Convert.ToHexString(SHA256.HashData(bytes)), CancellationToken.None);

            var ownerFiles = await sandbox.ListAsync("tablet-a", CancellationToken.None);
            var otherFiles = await sandbox.ListAsync("tablet-b", CancellationToken.None);

            Assert.Single(ownerFiles);
            Assert.Equal(stored.FileId, ownerFiles[0].FileId);
            Assert.Equal("sample.bin", ownerFiles[0].FileName);
            Assert.Empty(otherFiles);
            await Assert.ThrowsAsync<FileNotFoundException>(() =>
                sandbox.OpenReadAsync("tablet-b", stored.FileId, CancellationToken.None));
        }
        finally { DeleteRoot(root); }
    }

    [Fact]
    public async Task UploadWithWrongSha256IsRejectedAndTemporaryDataIsRemoved()
    {
        var root = NewRoot();
        try
        {
            var sandbox = new FileTransferSandbox(root);
            var bytes = new byte[] { 1, 2, 3, 4 };
            await Assert.ThrowsAsync<InvalidDataException>(() => sandbox.StoreAsync(
                "tablet-hash", "sample.bin", new MemoryStream(bytes), new string('0', 64), CancellationToken.None));

            var files = await sandbox.ListAsync("tablet-hash", CancellationToken.None);
            Assert.Empty(files);
            Assert.Empty(Directory.EnumerateFiles(root, "*", SearchOption.AllDirectories));
        }
        finally { DeleteRoot(root); }
    }

    [Fact]
    public async Task DownloadRecomputesSha256AndRejectsTamperedContent()
    {
        var root = NewRoot();
        try
        {
            var sandbox = new FileTransferSandbox(root);
            var bytes = new byte[] { 10, 20, 30 };
            var stored = await sandbox.StoreAsync("tablet-integrity", "sample.bin", new MemoryStream(bytes),
                Convert.ToHexString(SHA256.HashData(bytes)), CancellationToken.None);
            var blob = Directory.EnumerateFiles(root, stored.FileId + ".blob", SearchOption.AllDirectories).Single();
            await File.WriteAllBytesAsync(blob, new byte[] { 99, 98, 97 });

            await Assert.ThrowsAsync<InvalidDataException>(() =>
                sandbox.OpenReadAsync("tablet-integrity", stored.FileId, CancellationToken.None));
        }
        finally { DeleteRoot(root); }
    }

    [Fact]
    public async Task PerDeviceFileCountQuotaIsEnforcedWithoutAffectingOtherDevices()
    {
        var root = NewRoot();
        try
        {
            var sandbox = new FileTransferSandbox(root, maxFilesPerDevice: 1);
            var bytes = new byte[] { 7 };
            var digest = Convert.ToHexString(SHA256.HashData(bytes));
            await sandbox.StoreAsync("tablet-quota-a", "sample.bin", new MemoryStream(bytes), digest, CancellationToken.None);

            await Assert.ThrowsAsync<InvalidOperationException>(() => sandbox.StoreAsync(
                "tablet-quota-a", "sample.bin", new MemoryStream(bytes), digest, CancellationToken.None));
            var secondDevice = await sandbox.StoreAsync(
                "tablet-quota-b", "sample.bin", new MemoryStream(bytes), digest, CancellationToken.None);

            Assert.NotNull(secondDevice.FileId);
        }
        finally { DeleteRoot(root); }
    }

    [Fact]
    public async Task DeleteRemovesOnlyTheSelectedDeviceFile()
    {
        var root = NewRoot();
        try
        {
            var sandbox = new FileTransferSandbox(root);
            var bytes = new byte[] { 4, 5, 6 };
            var digest = Convert.ToHexString(SHA256.HashData(bytes));
            var first = await sandbox.StoreAsync("tablet-delete-a", "sample.bin", new MemoryStream(bytes), digest, CancellationToken.None);
            var second = await sandbox.StoreAsync("tablet-delete-b", "sample.bin", new MemoryStream(bytes), digest, CancellationToken.None);

            Assert.True(await sandbox.DeleteAsync("tablet-delete-a", first.FileId, CancellationToken.None));
            Assert.Empty(await sandbox.ListAsync("tablet-delete-a", CancellationToken.None));
            Assert.Single(await sandbox.ListAsync("tablet-delete-b", CancellationToken.None));
            Assert.False(await sandbox.DeleteAsync("tablet-delete-a", second.FileId, CancellationToken.None));
        }
        finally { DeleteRoot(root); }
    }

    [Fact]
    public async Task DeviceAndFileIdentifiersCannotInjectFilesystemPaths()
    {
        var root = NewRoot();
        try
        {
            var sandbox = new FileTransferSandbox(root);
            await Assert.ThrowsAsync<ArgumentException>(() =>
                sandbox.ListAsync("../other-device", CancellationToken.None));
            await Assert.ThrowsAsync<ArgumentException>(() =>
                sandbox.OpenReadAsync("tablet-safe", "..\\secret", CancellationToken.None));
        }
        finally { DeleteRoot(root); }
    }

    [Fact]
    public async Task PerDeviceByteQuotaIsEnforcedDuringStreaming()
    {
        var root = NewRoot();
        try
        {
            var sandbox = new FileTransferSandbox(root, quotaBytes: 3);
            var first = new byte[] { 1, 2, 3 };
            await sandbox.StoreAsync("tablet-byte-quota", "sample.bin", new MemoryStream(first),
                Convert.ToHexString(SHA256.HashData(first)), CancellationToken.None);

            var extra = new byte[] { 4 };
            await Assert.ThrowsAsync<InvalidOperationException>(() => sandbox.StoreAsync(
                "tablet-byte-quota", "sample.bin", new MemoryStream(extra),
                Convert.ToHexString(SHA256.HashData(extra)), CancellationToken.None));
            Assert.Single(await sandbox.ListAsync("tablet-byte-quota", CancellationToken.None));
        }
        finally { DeleteRoot(root); }
    }

    [Fact]
    public async Task ListingRejectsCorruptedPersistedMetadata()
    {
        var root = NewRoot();
        try
        {
            var sandbox = new FileTransferSandbox(root);
            var bytes = new byte[] { 1, 4, 9 };
            var stored = await sandbox.StoreAsync("tablet-corrupt-meta", "sample.bin",
                new MemoryStream(bytes), Convert.ToHexString(SHA256.HashData(bytes)), CancellationToken.None);
            var metadataPath = Directory.EnumerateFiles(root, stored.FileId + ".json", SearchOption.AllDirectories).Single();
            await File.WriteAllTextAsync(metadataPath, "{ not-json");

            await Assert.ThrowsAsync<System.Text.Json.JsonException>(() =>
                sandbox.ListAsync("tablet-corrupt-meta", CancellationToken.None));
        }
        finally { DeleteRoot(root); }
    }

    [Fact]
    public async Task AbandonedTemporaryUploadsRemainAccountedAgainstQuota()
    {
        var root = NewRoot();
        try
        {
            var deviceKey = Convert.ToHexString(SHA256.HashData(
                System.Text.Encoding.UTF8.GetBytes("tablet-orphan")));
            var deviceDirectory = Path.Combine(root, deviceKey);
            Directory.CreateDirectory(deviceDirectory);
            await File.WriteAllBytesAsync(Path.Combine(deviceDirectory, ".abandoned.upload.tmp"),
                new byte[] { 1, 2, 3, 4 });

            var sandbox = new FileTransferSandbox(root, quotaBytes: 3);
            var bytes = new byte[] { 5 };
            await Assert.ThrowsAsync<InvalidDataException>(() => sandbox.StoreAsync(
                "tablet-orphan", "sample.bin", new MemoryStream(bytes),
                Convert.ToHexString(SHA256.HashData(bytes)), CancellationToken.None));
        }
        finally { DeleteRoot(root); }
    }

    [Fact]
    public async Task OriginalFilenameIsPreservedButPathAndReservedNamesAreRejected()
    {
        var root = NewRoot();
        try
        {
            var sandbox = new FileTransferSandbox(root);
            var bytes = new byte[] { 8, 9 };
            var digest = Convert.ToHexString(SHA256.HashData(bytes));
            var stored = await sandbox.StoreAsync("tablet-filename", "quarterly report.pdf",
                new MemoryStream(bytes), digest, CancellationToken.None);
            Assert.Equal("quarterly report.pdf", stored.FileName);
            Assert.Equal("quarterly report.pdf",
                Assert.Single(await sandbox.ListAsync("tablet-filename", CancellationToken.None)).FileName);

            await Assert.ThrowsAsync<InvalidDataException>(() => sandbox.StoreAsync(
                "tablet-filename", "..\\outside.txt", new MemoryStream(bytes), digest, CancellationToken.None));
            await Assert.ThrowsAsync<InvalidDataException>(() => sandbox.StoreAsync(
                "tablet-filename", "CON.txt", new MemoryStream(bytes), digest, CancellationToken.None));
        }
        finally { DeleteRoot(root); }
    }

    [Fact]
    public void FileTransferFeatureGateRemainsDisabled()
    {
        Assert.False(FileTransferPolicy.Enabled);
    }

    private static string NewRoot() =>
        Path.Combine(Path.GetTempPath(), "infinity-file-sandbox-tests", Guid.NewGuid().ToString("N"));

    private static void DeleteRoot(string root)
    {
        if (Directory.Exists(root)) Directory.Delete(root, recursive: true);
    }
}
