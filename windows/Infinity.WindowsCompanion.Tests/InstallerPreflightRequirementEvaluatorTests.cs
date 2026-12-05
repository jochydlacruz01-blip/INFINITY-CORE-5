using Infinity.WindowsInstaller.Core;
using Xunit;

namespace Infinity.WindowsCompanion.Tests;

public sealed class InstallerPreflightRequirementEvaluatorTests
{
    [Fact]
    public void AllowsContinuationWhenEveryRequirementPasses()
    {
        var result = PreflightRequirementEvaluator.Evaluate(
            supportedOperatingSystem: true,
            is64BitOperatingSystem: true,
            availableFreeBytes: PreflightRequirementEvaluator.MinimumFreeDiskBytes);

        Assert.True(result.CanContinue);
        Assert.Equal(3, result.Requirements.Count);
        Assert.All(result.Requirements, requirement => Assert.True(requirement.IsSatisfied));
    }

    [Theory]
    [InlineData(false, true, 2L * 1024 * 1024 * 1024)]
    [InlineData(true, false, 2L * 1024 * 1024 * 1024)]
    [InlineData(true, true, 1024L * 1024 * 1024 - 1)]
    [InlineData(false, false, 0)]
    public void BlocksContinuationWhenAnyRequirementFails(
        bool supportedOperatingSystem,
        bool is64BitOperatingSystem,
        long availableFreeBytes)
    {
        var result = PreflightRequirementEvaluator.Evaluate(
            supportedOperatingSystem,
            is64BitOperatingSystem,
            availableFreeBytes);

        Assert.False(result.CanContinue);
        Assert.Contains(result.Requirements, requirement => !requirement.IsSatisfied);
    }

    [Fact]
    public void TreatsNegativeFreeSpaceAsZero()
    {
        var result = PreflightRequirementEvaluator.Evaluate(
            supportedOperatingSystem: true,
            is64BitOperatingSystem: true,
            availableFreeBytes: -1);

        Assert.False(result.CanContinue);
        Assert.Contains(result.Requirements,
            requirement => requirement.Title == "Espacio disponible" && !requirement.IsSatisfied);
    }
}
