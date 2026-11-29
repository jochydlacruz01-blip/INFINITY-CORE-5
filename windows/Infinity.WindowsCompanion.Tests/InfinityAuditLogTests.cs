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
    [Theory]
    [InlineData("sessions=0;operations-cancelled=0")]
    [InlineData("sessions=12;operations-cancelled=True")]
    [InlineData(null)]
    public void AcceptsBoundedStructuredAuditDetails(string? details)
    {
        Assert.True(InfinityAuditLog.IsValidDetails(details));
    }

    [Theory]
    [InlineData("contains spaces")]
    [InlineData("line1\nline2")]
    public void RejectsMalformedAuditDetails(string details)
    {
        Assert.False(InfinityAuditLog.IsValidDetails(details));
    }

    [Fact]
    public void RejectsEmptyAndOverlongAuditDetails()
    {
        Assert.False(InfinityAuditLog.IsValidDetails(""));
        Assert.False(InfinityAuditLog.IsValidDetails(new string('a', 129)));
    }
}
