using System.Net;
using Infinity.WindowsCompanion.Security;
using Xunit;

namespace Infinity.WindowsCompanion.Tests;

public sealed class CompanionSettingsTests
{
    [Fact]
    public void EnrollmentPortUsesTheNextPortAfterPrimaryApi()
    {
        var settings = CreateSettings(7443);

        Assert.Equal(7444, settings.EnrollmentPort);
    }

    [Fact]
    public void EnrollmentPortRejectsInvalidPrimaryPort()
    {
        var settings = CreateSettings(65535);

        Assert.Throws<InvalidOperationException>(() => _ = settings.EnrollmentPort);
    }

    private static CompanionSettings CreateSettings(int port) =>
        new(IPAddress.Loopback, port, Guid.NewGuid().ToString("D"), "certificate.pfx", "not-used-in-test");
}
