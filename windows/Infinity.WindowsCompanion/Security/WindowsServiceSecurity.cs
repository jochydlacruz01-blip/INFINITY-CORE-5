using System.Security.Principal;

namespace Infinity.WindowsCompanion.Security;

/// <summary>
/// Identifies the Companion's dedicated service SID. The service runs as the low-privilege
/// LocalService account; its unique SID is used to grant access only to this service.
/// </summary>
internal static class WindowsServiceSecurity
{
    public const string ServiceName = "INFINITY Windows Companion";

    public static SecurityIdentifier? TryGetServiceSid()
    {
        if (!OperatingSystem.IsWindows()) return null;
        try
        {
            return (SecurityIdentifier)new NTAccount("NT SERVICE", ServiceName)
                .Translate(typeof(SecurityIdentifier));
        }
        catch (IdentityNotMappedException)
        {
            return null;
        }
    }

    public static void EnsureRestrictedServiceIdentity()
    {
        if (Environment.UserInteractive) return;

        using var identity = WindowsIdentity.GetCurrent();
        var localServiceSid = new SecurityIdentifier(WellKnownSidType.LocalServiceSid, null);
        if (identity.User is null || !localServiceSid.Equals(identity.User))
            throw new UnauthorizedAccessException(
                "INFINITY Companion service must run as NT AUTHORITY\\LocalService.");

        var serviceSid = TryGetServiceSid()
            ?? throw new UnauthorizedAccessException(
                "INFINITY Companion service SID is unavailable. Configure SCM sidtype unrestricted.");

        if (identity.Groups is null || !identity.Groups.Contains(serviceSid))
            throw new UnauthorizedAccessException(
                "INFINITY Companion service token does not contain its enabled service SID.");
    }
}
