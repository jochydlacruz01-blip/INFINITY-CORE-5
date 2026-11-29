using Infinity.WindowsCompanion.Security;
using Xunit;

namespace Infinity.WindowsCompanion.Tests;

public sealed class InfinityAuditLogTests
{
    [Theory]
    [InlineData("allowed")]
    [InlineData("denied")]
    [InlineData("revoked")]
    [InlineData("failed")]
    [InlineData("active-operations-cancelled")]
    [InlineData("expired")]
    [InlineData("renewed")]
    [InlineData("already-inactive")]
    [InlineData("deleted")]
    [InlineData("filesystem-delete-failed")]
    [InlineData("not-found")]
    public void AcceptsEveryDefinedAuditOutcome(string outcome)
    {
        Assert.True(InfinityAuditLog.IsValidOutcome(outcome));
    }

    [Theory]
    [InlineData("")]
    [InlineData("Allowed")]
    [InlineData("unknown")]
    [InlineData("allowed ")]
    [InlineData("success")]
    public void RejectsUnknownOrNonCanonicalAuditOutcomes(string outcome)
    {
        Assert.False(InfinityAuditLog.IsValidOutcome(outcome));
    }
}
