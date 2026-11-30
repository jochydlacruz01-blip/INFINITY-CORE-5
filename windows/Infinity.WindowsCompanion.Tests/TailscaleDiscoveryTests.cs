using Infinity.WindowsCompanion.Security;
using Xunit;

namespace Infinity.WindowsCompanion.Tests;

public sealed class TailscaleDiscoveryTests
{
    [Fact]
    public void ParsesRunningNodeAndReturnsOnlyPrivateTailnetAddresses()
    {
        const string json = """
        {
          "BackendState": "Running",
          "Self": {
            "HostName": "infinity-pc",
            "TailscaleIPs": [
              "100.101.22.33",
              "fd7a:115c:a1e0::1234",
              "8.8.8.8",
              "169.254.1.2",
              "100.101.22.33"
            ]
          }
        }
        """;

        var result = TailscaleDiscovery.ParseStatus(json);

        Assert.Equal("Running", result.BackendState);
        Assert.Equal("infinity-pc", result.HostName);
        Assert.Equal(2, result.Addresses.Count);
        Assert.Contains(result.Addresses, address => address.ToString() == "100.101.22.33");
        Assert.Contains(result.Addresses, address => address.ToString() == "fd7a:115c:a1e0::1234");
    }

    [Theory]
    [InlineData("Stopped")]
    [InlineData("NeedsLogin")]
    [InlineData("NoState")]
    public void RejectsNodesThatAreNotRunning(string state)
    {
        var json = $$"""
        {
          "BackendState": "{{state}}",
          "Self": { "HostName": "infinity-pc", "TailscaleIPs": ["100.101.22.33"] }
        }
        """;

        Assert.Throws<InvalidOperationException>(() => TailscaleDiscovery.ParseStatus(json));
    }

    [Fact]
    public void RejectsMissingLocalNodeAndMissingUsableAddresses()
    {
        Assert.Throws<InvalidOperationException>(() =>
            TailscaleDiscovery.ParseStatus("""{"BackendState":"Running"}"""));

        Assert.Throws<InvalidOperationException>(() =>
            TailscaleDiscovery.ParseStatus("""
            {
              "BackendState": "Running",
              "Self": { "HostName": "infinity-pc", "TailscaleIPs": ["8.8.8.8", "169.254.1.2"] }
            }
            """));
    }

    [Fact]
    public void RejectsMalformedJson()
    {
        Assert.Throws<InvalidOperationException>(() => TailscaleDiscovery.ParseStatus("{not-json"));
    }
}
