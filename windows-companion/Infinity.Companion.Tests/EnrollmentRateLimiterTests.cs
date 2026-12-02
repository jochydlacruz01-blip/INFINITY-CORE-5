using System.Net;
using Xunit;

public sealed class EnrollmentRateLimiterTests
{
    [Fact]
    public void EnforcesLimitUntilWindowExpires()
    {
        var time = new ManualTimeProvider(DateTimeOffset.Parse("2026-11-30T20:00:00Z"));
        var limiter = new EnrollmentRateLimiter(time);
        Assert.True(limiter.TryAcquire("submit", "100.64.0.2", 2, TimeSpan.FromMinutes(10)));
        Assert.True(limiter.TryAcquire("submit", "100.64.0.2", 2, TimeSpan.FromMinutes(10)));
        Assert.False(limiter.TryAcquire("submit", "100.64.0.2", 2, TimeSpan.FromMinutes(10)));
        time.Advance(TimeSpan.FromMinutes(10));
        Assert.True(limiter.TryAcquire("submit", "100.64.0.2", 2, TimeSpan.FromMinutes(10)));
    }

    [Fact]
    public void ScopesAndClientsHaveIndependentCounters()
    {
        var limiter = new EnrollmentRateLimiter();
        Assert.True(limiter.TryAcquire("submit", "100.64.0.2", 1, TimeSpan.FromMinutes(1)));
        Assert.False(limiter.TryAcquire("submit", "100.64.0.2", 1, TimeSpan.FromMinutes(1)));
        Assert.True(limiter.TryAcquire("poll", "100.64.0.2", 1, TimeSpan.FromMinutes(1)));
        Assert.True(limiter.TryAcquire("submit", "100.64.0.3", 1, TimeSpan.FromMinutes(1)));
    }

    [Theory]
    [InlineData("10.10.0.1", true)]
    [InlineData("172.20.0.1", true)]
    [InlineData("192.168.1.10", true)]
    [InlineData("100.100.10.5", true)]
    [InlineData("8.8.8.8", false)]
    [InlineData("127.0.0.1", false)]
    [InlineData("::1", false)]
    [InlineData("fc00::1", true)]
    [InlineData("fe80::1", false)]
    public void OnlyPrivateVpnOrLanAddressesMayBind(string address, bool expected)
    {
        Assert.Equal(expected, EnrollmentRateLimiter.IsPrivateBindAddress(IPAddress.Parse(address)));
    }

    private sealed class ManualTimeProvider(DateTimeOffset now) : TimeProvider
    {
        private DateTimeOffset _now = now;
        public override DateTimeOffset GetUtcNow() => _now;
        public void Advance(TimeSpan amount) => _now = _now.Add(amount);
    }
}
