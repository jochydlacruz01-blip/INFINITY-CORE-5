using Xunit;
using Infinity.WindowsCompanion.Security;

namespace Infinity.WindowsCompanion.Tests;

public sealed class InfinityAuditLogTests
{
    [Theory]
    [InlineData("allowed")]
    [InlineData("denied")]
    [InlineData("revoked")]
    [InlineData("failed")]
    public void Accepts_the_four_canonical_outcomes(string outcome)
    {
        Assert.True(InfinityAuditLog.IsSupportedOutcome(outcome));
    }

    [Theory]
    [InlineData("renewed")]
    [InlineData("expired")]
    [InlineData("deleted")]
    [InlineData("not-found")]
    [InlineData("active-operations-cancelled")]
    [InlineData("sessions=1;operations-cancelled=True")]
    [InlineData("")]
    [InlineData(null)]
    public void Rejects_noncanonical_or_untrusted_outcomes(string? outcome)
    {
        Assert.False(InfinityAuditLog.IsSupportedOutcome(outcome));
    }
}
