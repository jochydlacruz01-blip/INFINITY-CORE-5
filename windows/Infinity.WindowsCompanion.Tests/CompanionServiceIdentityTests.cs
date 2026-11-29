using System.Security.Principal;
using Infinity.WindowsCompanion.Security;
using Xunit;

namespace Infinity.WindowsCompanion.Tests;

public sealed class CompanionServiceIdentityTests
{
    private const string TestServiceSidValue = "S-1-5-80-123456789-234567890-345678901-456789012-567890123";

    [Fact]
    public void AcceptsNonInteractiveNonAdminTokenContainingServiceSid()
    {
        if (!OperatingSystem.IsWindows()) return;
        var serviceSid = new SecurityIdentifier(TestServiceSidValue);
        CompanionServiceIdentity.EnsureLeastPrivilegeRuntimeIdentity(
            serviceSid, Array.Empty<SecurityIdentifier>(), false, false, serviceSid);
    }

    [Fact]
    public void AcceptsDedicatedNonSystemAccountWhenServiceSidIsAnEnabledGroup()
    {
        if (!OperatingSystem.IsWindows()) return;
        var serviceSid = new SecurityIdentifier(TestServiceSidValue);
        var userSid = new SecurityIdentifier(WellKnownSidType.LocalServiceSid, null);
        CompanionServiceIdentity.EnsureLeastPrivilegeRuntimeIdentity(
            userSid, new[] { serviceSid }, false, false, serviceSid);
    }

    [Fact]
    public void RejectsLocalSystemEvenWhenServiceSidIsPresent()
    {
        if (!OperatingSystem.IsWindows()) return;
        var serviceSid = new SecurityIdentifier(TestServiceSidValue);
        var systemSid = new SecurityIdentifier(WellKnownSidType.LocalSystemSid, null);
        Assert.Throws<UnauthorizedAccessException>(() =>
            CompanionServiceIdentity.EnsureLeastPrivilegeRuntimeIdentity(
                systemSid, new[] { serviceSid }, false, false, serviceSid));
    }

    [Fact]
    public void RejectsInteractiveProcessEvenWhenServiceSidIsPresent()
    {
        if (!OperatingSystem.IsWindows()) return;
        var serviceSid = new SecurityIdentifier(TestServiceSidValue);
        Assert.Throws<UnauthorizedAccessException>(() =>
            CompanionServiceIdentity.EnsureLeastPrivilegeRuntimeIdentity(
                serviceSid, Array.Empty<SecurityIdentifier>(), true, false, serviceSid));
    }

    [Fact]
    public void RejectsAdministratorTokenEvenWhenServiceSidIsPresent()
    {
        if (!OperatingSystem.IsWindows()) return;
        var serviceSid = new SecurityIdentifier(TestServiceSidValue);
        Assert.Throws<UnauthorizedAccessException>(() =>
            CompanionServiceIdentity.EnsureLeastPrivilegeRuntimeIdentity(
                serviceSid, Array.Empty<SecurityIdentifier>(), false, true, serviceSid));
    }

    [Fact]
    public void RejectsTokenWithoutTheCompanionServiceSid()
    {
        if (!OperatingSystem.IsWindows()) return;
        var serviceSid = new SecurityIdentifier(TestServiceSidValue);
        var userSid = new SecurityIdentifier(WellKnownSidType.LocalServiceSid, null);
        Assert.Throws<UnauthorizedAccessException>(() =>
            CompanionServiceIdentity.EnsureLeastPrivilegeRuntimeIdentity(
                userSid, Array.Empty<SecurityIdentifier>(), false, false, serviceSid));
    }
}
