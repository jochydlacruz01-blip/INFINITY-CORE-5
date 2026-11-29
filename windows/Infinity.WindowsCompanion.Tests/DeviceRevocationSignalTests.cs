using System.Security.AccessControl;
using System.Security.Principal;
using Infinity.WindowsCompanion.Security;
using Xunit;

namespace Infinity.WindowsCompanion.Tests;

public sealed class DeviceRevocationSignalTests
{
    private const string TestServiceSid = "S-1-5-80-123456789-234567890-345678901-456789012-567890123";

    static DeviceRevocationSignalTests()
    {
        Environment.SetEnvironmentVariable("INFINITY_SERVICE_SID", TestServiceSid);
    }

    [Fact]
    public void EventDaclIsProtectedAndGrantsOnlyModifyAndSynchronizeToApprovedPrincipals()
    {
        if (!OperatingSystem.IsWindows()) return;
        var serviceSid = new SecurityIdentifier(TestServiceSid);
        var descriptor = new RawSecurityDescriptor(
            DeviceRevocationSignal.BuildSecurityDescriptorSddl(serviceSid));
        Assert.True((descriptor.ControlFlags & ControlFlags.DiscretionaryAclProtected) != 0);

        var aces = Assert.IsType<RawAcl>(descriptor.DiscretionaryAcl)
            .Cast<CommonAce>()
            .ToArray();
        Assert.Equal(3, aces.Length);
        var expectedSids = new HashSet<string>(StringComparer.Ordinal)
        {
            new SecurityIdentifier(WellKnownSidType.LocalSystemSid, null).Value,
            new SecurityIdentifier(WellKnownSidType.BuiltinAdministratorsSid, null).Value,
            serviceSid.Value
        };
        Assert.True(expectedSids.SetEquals(aces.Select(ace => ace.SecurityIdentifier.Value)));
        Assert.All(aces, ace =>
        {
            Assert.Equal(AceQualifier.AccessAllowed, ace.AceQualifier);
            Assert.Equal(0x00100002, ace.AccessMask);
        });
    }

    [Fact]
    public void LocalConsoleSignalWakesServiceListenerAcrossNamedEventHandle()
    {
        using var listener = DeviceRevocationSignal.CreateListener();

        DeviceRevocationSignal.NotifyService();

        Assert.True(listener.WaitOne(TimeSpan.FromSeconds(2)));
    }
}
