using Xunit;

public sealed class IdentitySessionStoreIndependentTests
{
    [Fact]
    public void SessionExpiresAtItsFifteenMinuteLeaseBoundary()
    {
        var clock = new ManualTimeProvider(DateTimeOffset.Parse("2026-11-30T12:00:00Z"));
        var store = new IdentitySessionStore(clock);
        var created = store.Create("tablet-session-expiry", new[] { "identity.read" }, new string('A', 64));

        clock.Advance(TimeSpan.FromMinutes(14).Add(TimeSpan.FromSeconds(59)));
        Assert.True(store.TryGet(created.SessionId, created.Token, out var active));
        Assert.Same(created, active);

        clock.Advance(TimeSpan.FromSeconds(1));
        Assert.False(store.TryGet(created.SessionId, created.Token, out _));
    }

    [Fact]
    public void HeartbeatRenewsLeaseOnlyWithStrictlyIncreasingSequence()
    {
        var clock = new ManualTimeProvider(DateTimeOffset.Parse("2026-11-30T12:00:00Z"));
        var store = new IdentitySessionStore(clock);
        var session = store.Create("tablet-session-heartbeat");

        Assert.True(store.Renew(session, 1));
        var renewedExpiry = session.ExpiresAtUtc;
        Assert.False(store.Renew(session, 1));
        Assert.False(store.Renew(session, 0));
        Assert.Equal(renewedExpiry, session.ExpiresAtUtc);

        clock.Advance(TimeSpan.FromMinutes(14));
        Assert.True(store.Renew(session, 2));
        Assert.Equal(clock.GetUtcNow().AddMinutes(15), session.ExpiresAtUtc);
    }

    [Fact]
    public void ExpiredSessionCannotBeRenewed()
    {
        var clock = new ManualTimeProvider(DateTimeOffset.Parse("2026-11-30T12:00:00Z"));
        var store = new IdentitySessionStore(clock);
        var session = store.Create("tablet-session-no-resurrection");

        clock.Advance(TimeSpan.FromMinutes(15));
        Assert.False(store.Renew(session, 1));
        Assert.False(store.TryGet(session.SessionId, session.Token, out _));
    }

    [Fact]
    public void ExplicitRevocationInvalidatesPreviouslyIssuedToken()
    {
        var store = new IdentitySessionStore();
        var session = store.Create("tablet-session-revoked");

        Assert.True(store.TryGet(session.SessionId, session.Token, out _));
        store.Revoke(session);
        Assert.False(store.TryGet(session.SessionId, session.Token, out _));
    }

    [Fact]
    public void DeviceRevocationInvalidatesEverySessionForThatDeviceOnly()
    {
        var store = new IdentitySessionStore();
        var first = store.Create("tablet-session-device-revoked");
        var second = store.Create("tablet-session-device-revoked");
        var otherDevice = store.Create("tablet-session-other-device");

        store.RevokeDevice("tablet-session-device-revoked");

        Assert.False(store.TryGet(first.SessionId, first.Token, out _));
        Assert.False(store.TryGet(second.SessionId, second.Token, out _));
        Assert.True(store.TryGet(otherDevice.SessionId, otherDevice.Token, out _));
    }

    [Fact]
    public void IncorrectBearerTokenDoesNotResolveSession()
    {
        var store = new IdentitySessionStore();
        var session = store.Create("tablet-session-token-check");

        Assert.False(store.TryGet(session.SessionId, session.Token + "tampered", out _));
        Assert.True(store.TryGet(session.SessionId, session.Token, out _));
    }

    private sealed class ManualTimeProvider(DateTimeOffset initialUtc) : TimeProvider
    {
        private DateTimeOffset _now = initialUtc;

        public override DateTimeOffset GetUtcNow() => _now;

        public void Advance(TimeSpan amount) => _now = _now.Add(amount);
    }
}
