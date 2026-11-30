using System.IO;

internal sealed class CrossProcessFileLock : IDisposable
{
    private const int Attempts = 200;
    private const int RetryDelayMilliseconds = 25;
    private readonly FileStream _stream;

    private CrossProcessFileLock(FileStream stream) => _stream = stream;

    public static CrossProcessFileLock Acquire(string dataFilePath)
    {
        var fullPath = Path.GetFullPath(dataFilePath);
        var directory = Path.GetDirectoryName(fullPath)
            ?? throw new InvalidOperationException("A data file directory is required for cross-process locking.");
        Directory.CreateDirectory(directory);
        var lockPath = fullPath + ".lock";

        for (var attempt = 0; attempt < Attempts; attempt++)
        {
            try
            {
                return new CrossProcessFileLock(new FileStream(
                    lockPath, FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.None,
                    bufferSize: 1, FileOptions.None));
            }
            catch (IOException) when (attempt < Attempts - 1)
            {
                Thread.Sleep(RetryDelayMilliseconds);
            }
        }

        throw new TimeoutException("Timed out waiting for the INFINITY shared data-file lock.");
    }

    public void Dispose() => _stream.Dispose();
}
