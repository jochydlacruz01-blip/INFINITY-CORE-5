using System.Runtime.Versioning;
using System.Security.AccessControl;
using System.Security.Principal;
using Infinity.WindowsCompanion.Security;
using Xunit;

namespace Infinity.WindowsCompanion.Tests;

[SupportedOSPlatform("windows")]
public sealed class DeviceRevocationSignalTests
{
    [Fact]
    public void LocalConsoleSignalWakesServiceListenerAcrossNamedEventHandle()
    {
        using var listener = DeviceRevocationSignal.CreateListener();

        DeviceRevocationSignal.NotifyService();

        Assert.True(listener.WaitOne(TimeSpan.FromSeconds(2)));
    }

    [Fact]
    public void GlobalRevocationEventAllowsOnlySystemAndAdministrators()
    {
        using var listener = DeviceRevocationSignal.CreateListener();
        var security = EventWaitHandleAcl.GetAccessControl(listener);
        var rules = security.GetAccessRules(
            includeExplicit: true,
            includeInherited: true,
            targetType: typeof(SecurityIdentifier))
            .Cast<EventWaitHandleAccessRule>()
            .Where(rule => rule.AccessControlType == AccessControlType.Allow)
            .ToArray();

        var allowedSids = rules
            .Select(rule => ((SecurityIdentifier)rule.IdentityReference).Value)
            .ToHashSet(StringComparer.OrdinalIgnoreCase);
        var expectedSids = new[]
        {
            new SecurityIdentifier(WellKnownSidType.LocalSystemSid, null).Value,
            new SecurityIdentifier(WellKnownSidType.BuiltinAdministratorsSid, null).Value
        }.ToHashSet(StringComparer.OrdinalIgnoreCase);

        Assert.Equal(expectedSids, allowedSids);
        Assert.All(rules, rule => Assert.Equal(EventWaitHandleRights.FullControl, rule.EventWaitHandleRights));
    }
}
