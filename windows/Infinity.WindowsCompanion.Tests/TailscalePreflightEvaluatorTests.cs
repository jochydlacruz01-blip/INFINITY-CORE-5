using Infinity.WindowsInstaller.Core;
using Xunit;

namespace Infinity.WindowsCompanion.Tests;

public sealed class TailscalePreflightEvaluatorTests
{
    [Fact]
    public void RequiresRunningTailnetMagicDnsAndPrivateAddress()
    {
        const string json = """
        {
          "BackendState": "Running",
          "Self": {
            "DNSName": "infinity-pc.tailnet-example.ts.net.",
            "TailscaleIPs": ["100.101.22.33"]
          }
        }
        """;

        var result = TailscalePreflightEvaluator.EvaluateJson(json);

        Assert.True(result.IsReady);
        Assert.Contains("infinity-pc.tailnet-example.ts.net", result.Detail);
    }

    [Fact]
    public void AcceptsTailscaleAllocatedIpv6Prefix()
    {
        const string json = """
        {
          "BackendState": "Running",
          "Self": {
            "DNSName": "infinity-pc.tailnet-example.ts.net",
            "TailscaleIPs": ["fd7a:115c:a1e0::1234"]
          }
        }
        """;

        Assert.True(TailscalePreflightEvaluator.EvaluateJson(json).IsReady);
    }

    [Theory]
    [InlineData("Stopped", "infinity-pc.tailnet.ts.net", "100.101.22.33")]
    [InlineData("NeedsLogin", "infinity-pc.tailnet.ts.net", "100.101.22.33")]
    [InlineData("Running", "", "100.101.22.33")]
    [InlineData("Running", "infinity-pc.tailnet.ts.net", "8.8.8.8")]
    [InlineData("Running", "infinity-pc.tailnet.ts.net", "169.254.1.2")]
    [InlineData("Running", "infinity-pc.tailnet.ts.net", "192.168.1.5")]
    [InlineData("Running", "infinity-pc.tailnet.ts.net", "fd12:3456:789a::1")]
    [InlineData("Running", "infinity-pc.tailnet.ts.net", "")]
    public void RejectsIncompleteOrUnsafeTailnetState(string state, string dnsName, string address)
    {
        var json = $$"""
        {
          "BackendState": "{{state}}",
          "Self": {
            "DNSName": "{{dnsName}}",
            "TailscaleIPs": ["{{address}}"]
          }
        }
        """;

        Assert.False(TailscalePreflightEvaluator.EvaluateJson(json).IsReady);
    }

    [Theory]
    [InlineData("infinity-pc.tailnet-example.ts.net.")]
    [InlineData("INFINITY-PC.TAILNET-EXAMPLE.TS.NET")]
    public void AcceptsCanonicalizableMagicDnsNames(string dnsName)
    {
        var json = $$"""
        {
          "BackendState": "Running",
          "Self": {
            "DNSName": "{{dnsName}}",
            "TailscaleIPs": ["100.64.0.1"]
          }
        }
        """;

        Assert.True(TailscalePreflightEvaluator.EvaluateJson(json).IsReady);
    }

    [Fact]
    public void RejectsMalformedJsonAndMissingNode()
    {
        Assert.False(TailscalePreflightEvaluator.EvaluateJson("{broken").IsReady);
        Assert.False(TailscalePreflightEvaluator.EvaluateJson("""{"BackendState":"Running"}""").IsReady);
    }
}
