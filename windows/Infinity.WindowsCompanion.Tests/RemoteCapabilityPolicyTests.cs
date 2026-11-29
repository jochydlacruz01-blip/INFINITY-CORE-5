using Infinity.WindowsCompanion.Security;
using Xunit;

namespace Infinity.WindowsCompanion.Tests;

public sealed class RemoteCapabilityPolicyTests
{
    [Fact]
    public void AllRemoteCapabilitiesAreDisabledByDefault()
    {
        var policy = RemoteCapabilityPolicy.FromValues(null, null, null);
        Assert.False(policy.RemoteDisplayEnabled);
        Assert.False(policy.RemoteInputEnabled);
        Assert.False(policy.FileTransferEnabled);
        Assert.Equal(new[] { "identity.read" }, policy.GetAllowedCapabilities());
    }

    [Fact]
    public void DisplayAndInputMustBeEnabledTogether()
    {
        var partial = RemoteCapabilityPolicy.FromValues("true", "false", null);
        Assert.False(partial.RemoteDisplayEnabled);
        Assert.False(partial.RemoteInputEnabled);

        var enabled = RemoteCapabilityPolicy.FromValues("true", "true", null);
        Assert.True(enabled.RemoteDisplayEnabled);
        Assert.True(enabled.RemoteInputEnabled);
        Assert.Contains("remote.display", enabled.GetAllowedCapabilities());
        Assert.Contains("remote.input", enabled.GetAllowedCapabilities());
    }

    [Fact]
    public void PerDeviceGrantsAreIntersectedWithTheMachineWideCeiling()
    {
        var machine = RemoteCapabilityPolicy.FromValues("true", "true", "true").GetAllowedCapabilities();
        var tabletA = new HashSet<string>(StringComparer.Ordinal)
        {
            "remote.display", "remote.input"
        };
        var tabletB = new HashSet<string>(StringComparer.Ordinal)
        {
            "file.transfer"
        };

        var effectiveA = RemoteCapabilityPolicy.IntersectForDevice(machine, tabletA);
        var effectiveB = RemoteCapabilityPolicy.IntersectForDevice(machine, tabletB);

        Assert.Contains("identity.read", effectiveA);
        Assert.Contains("remote.display", effectiveA);
        Assert.Contains("remote.input", effectiveA);
        Assert.DoesNotContain("file.transfer", effectiveA);
        Assert.Contains("identity.read", effectiveB);
        Assert.Contains("file.transfer", effectiveB);
        Assert.DoesNotContain("remote.display", effectiveB);
        Assert.DoesNotContain("remote.input", effectiveB);
    }

    [Fact]
    public void DeviceGrantCannotOverrideDisabledMachinePolicyOrGrantLegacyRemoteAccess()
    {
        var machine = RemoteCapabilityPolicy.FromValues("false", "true", null).GetAllowedCapabilities();
        var device = new HashSet<string>(StringComparer.Ordinal)
        {
            "remote.display", "remote.input", "file.transfer"
        };

        var effective = RemoteCapabilityPolicy.IntersectForDevice(machine, device);

        Assert.Equal(new[] { "identity.read" }, effective);
        Assert.Equal(
            new[] { "identity.read" },
            RemoteCapabilityPolicy.IntersectForDevice(
                RemoteCapabilityPolicy.FromValues("true", "true", "true").GetAllowedCapabilities(),
                new HashSet<string>(StringComparer.Ordinal)));
    }

    [Fact]
    public void FileTransferIsIndependentAndRequiresExplicitTrue()
    {
        var policy = RemoteCapabilityPolicy.FromValues("TRUE", "true", "true");
        Assert.True(policy.FileTransferEnabled);
        Assert.Contains("file.transfer", policy.GetAllowedCapabilities());

        var invalid = RemoteCapabilityPolicy.FromValues("yes", "true", "1");
        Assert.False(invalid.FileTransferEnabled);
        Assert.False(invalid.RemoteDisplayEnabled);
        Assert.False(invalid.RemoteInputEnabled);
    }
}
