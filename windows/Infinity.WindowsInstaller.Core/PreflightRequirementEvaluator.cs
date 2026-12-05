namespace Infinity.WindowsInstaller.Core;

public sealed record PreflightRequirement(string Title, string Detail, bool IsSatisfied);

public sealed record PreflightEvaluation(
    IReadOnlyList<PreflightRequirement> Requirements,
    bool CanContinue);

public static class PreflightRequirementEvaluator
{
    public const long MinimumFreeDiskBytes = 1024L * 1024L * 1024L;

    public static PreflightEvaluation Evaluate(
        bool supportedOperatingSystem,
        bool is64BitOperatingSystem,
        long availableFreeBytes)
    {
        var safeFreeBytes = Math.Max(0, availableFreeBytes);
        var freeGigabytes = safeFreeBytes / 1024d / 1024d / 1024d;
        var requirements = new[]
        {
            new PreflightRequirement(
                "Sistema operativo",
                "Windows 10 2004 o posterior / Windows 11",
                supportedOperatingSystem),
            new PreflightRequirement(
                "Arquitectura",
                is64BitOperatingSystem ? "Windows x64" : "Se requiere Windows de 64 bits",
                is64BitOperatingSystem),
            new PreflightRequirement(
                "Espacio disponible",
                $"{freeGigabytes:F1} GB libres · se requiere al menos 1 GB",
                safeFreeBytes >= MinimumFreeDiskBytes)
        };

        return new PreflightEvaluation(
            requirements,
            requirements.All(requirement => requirement.IsSatisfied));
    }
}
