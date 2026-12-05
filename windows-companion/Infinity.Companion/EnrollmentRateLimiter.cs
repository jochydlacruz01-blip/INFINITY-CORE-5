internal sealed class EnrollmentRateLimiter
{
    private const int MaxTrackedKeys = 2048;
    private readonly object _gate = new();
    private readonly Dictionary<string, Bucket> _buckets = new(StringComparer.Ordinal);
    private readonly TimeProvider _timeProvider;

    public EnrollmentRateLimiter(TimeProvider? timeProvider = null) =>
        _timeProvider = timeProvider ?? TimeProvider.System;

    public bool TryAcquire(string scope, string clientKey, int limit, TimeSpan window)
    {
        if (string.IsNullOrWhiteSpace(scope) || string.IsNullOrWhiteSpace(clientKey) ||
            scope.Length > 32 || clientKey.Length > 128 || limit < 1 ||
            window <= TimeSpan.Zero || window > TimeSpan.FromHours(24))
            return false;

        var key = scope + ":" + clientKey;
        var now = _timeProvider.GetUtcNow();
        lock (_gate)
        {
            if (!_buckets.TryGetValue(key, out var bucket))
            {
                if (_buckets.Count >= MaxTrackedKeys)
                {
                    foreach (var expired in _buckets.Where(pair => now >= pair.Value.ResetAtUtc)
                                 .Select(pair => pair.Key).ToArray())
                        _buckets.Remove(expired);
                    if (_buckets.Count >= MaxTrackedKeys) return false;
                }
                bucket = new Bucket(now, now.Add(window), 0);
                _buckets.Add(key, bucket);
            }
            else if (now >= bucket.ResetAtUtc)
            {
                bucket = new Bucket(now, now.Add(window), 0);
                _buckets[key] = bucket;
            }
            else if (now < bucket.StartedAtUtc)
            {
                return false;
            }

            if (bucket.Count >= limit) return false;
            bucket.Count++;
            return true;
        }
    }

    internal static bool IsPrivateBindAddress(System.Net.IPAddress address)
    {
        if (System.Net.IPAddress.IsLoopback(address) ||
            address.AddressFamily == System.Net.Sockets.AddressFamily.InterNetworkV6 && address.IsIPv4MappedToIPv6)
            return false;
        var bytes = address.GetAddressBytes();
        if (address.AddressFamily == System.Net.Sockets.AddressFamily.InterNetwork)
        {
            var a = bytes[0];
            var b = bytes[1];
            return a == 10 || (a == 172 && b is >= 16 and <= 31) ||
                   (a == 192 && b == 168) || (a == 100 && b is >= 64 and <= 127);
        }
        return address.AddressFamily == System.Net.Sockets.AddressFamily.InterNetworkV6 &&
               (bytes[0] & 0xFE) == 0xFC;
    }

    private sealed class Bucket(DateTimeOffset startedAtUtc, DateTimeOffset resetAtUtc, int count)
    {
        public DateTimeOffset StartedAtUtc { get; } = startedAtUtc;
        public DateTimeOffset ResetAtUtc { get; } = resetAtUtc;
        public int Count { get; set; } = count;
    }
}
