using System.Security.AccessControl;
using System.Security.Principal;
using Infinity.WindowsCompanion.Security;
using Xunit;

namespace Infinity.WindowsCompanion.Tests;

public sealed class DeviceRevocationSignalTests
{
    [Fact]
    public void LocalConsoleSignalWakesServiceListenerAcrossNamedEventHandle()
    {
        if (!OperatingSystem.IsWindows()) return;

        using var listener = DeviceRevocationSignal.CreateListener();

        DeviceRevocationSignal.NotifyService();

        Assert.True(listener.WaitOne(TimeSpan.FromSeconds(2)));
    }

    [Fact]
    public void GlobalRevocationEventUsesProtectedSystemAndAdministratorsOnlyDacl()
    {
        if (!OperatingSystem.IsWindows()) return;

        using var listener = DeviceRevocationSignal.CreateListener();
        var security = listener.GetAccessControl();
        Assert.True(security.AreAccessRulesProtected);

        var rules = security.GetAccessRules(
                includeExplicit: true,
                includeInherited: true,
                targetType: typeof(SecurityIdentifier))
            .Cast<EventWaitHandleAccessRule>()
            .ToArray();
        var system = new SecurityIdentifier(WellKnownSidType.LocalSystemSid, null);
        var administrators = new SecurityIdentifier(WellKnownSidType.BuiltinAdministratorsSid, null);

        Assert.Equal(2, rules.Length);
        Assert.All(rules, rule =>
        {
            Assert.False(rule.IsInherited);
            Assert.Equal(AccessControlType.Allow, rule.AccessControlType);
            Assert.Equal(EventWaitHandleRights.FullControl, rule.EventWaitHandleRights);
        });
        Assert.Contains(rules, rule => rule.IdentityReference.Equals(system));
        Assert.Contains(rules, rule => rule.IdentityReference.Equals(administrators));
    }
}
