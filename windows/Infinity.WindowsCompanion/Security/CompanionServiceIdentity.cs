using System.Security.Principal;
using System.Runtime.Versioning;

namespace Infinity.WindowsCompanion.Security;

/// <summary>
/// Resolves the SCM-assigned service SID used for narrowly scoped runtime ACLs.
/// The SCM-assigned SID is resolved from the registered NT SERVICE account name. A process-local AppContext override is reserved for unit tests.
/// </summary>
[SupportedOSPlatform("windows")]
internal static class CompanionServiceIdentity
{
    private const string ServiceName = "INFINITY Windows Companion";

    public static SecurityIdentifier GetServiceSid()
    {
        var testOverride = AppContext.GetData("INFINITY_TEST_SERVICE_SID") as string;
        if (!string.IsNullOrWhiteSpace(testOverride))
            return new SecurityIdentifier(testOverride);

        try
        {
            return (SecurityIdentifier)new NTAccount("NT SERVICE", ServiceName)
                .Translate(typeof(SecurityIdentifier));
        }
        catch (IdentityNotMappedException exception)
        {
            throw new InvalidOperationException(
                "The INFINITY Windows Companion service SID is unavailable. Install the service and run its SID provisioning step first.",
                exception);
        }
    }

    /// <summary>
    /// Refuses to host the network endpoint from LocalSystem, an interactive process,
    /// an administrator token, or a token that does not contain this service's SID.
    /// Local-console administrative CLI commands return before this guard is reached.
    /// </summary>
    internal static void EnsureLeastPrivilegeRuntimeIdentity(
        SecurityIdentifier? userSid,
        IEnumerable<SecurityIdentifier>? groupSids,
        bool isInteractive,
        bool isAdministrator,
        SecurityIdentifier expectedServiceSid)
    {
        ArgumentNullException.ThrowIfNull(expectedServiceSid);
        if (userSid is null || userSid.IsWellKnown(WellKnownSidType.LocalSystemSid))
            throw new UnauthorizedAccessException(
                "INFINITY Windows Companion refuses to host its network endpoint as LocalSystem.");
        if (isInteractive)
            throw new UnauthorizedAccessException(
                "INFINITY Windows Companion must be started by the Windows Service Control Manager.");
        if (isAdministrator)
            throw new UnauthorizedAccessException(
                "INFINITY Windows Companion must not run with an administrator token.");

        var hasServiceSid = userSid.Equals(expectedServiceSid) ||
            (groupSids?.Any(group => group.Equals(expectedServiceSid)) ?? false);
        if (!hasServiceSid)
            throw new UnauthorizedAccessException(
                "The runtime token does not contain the INFINITY Windows Companion service SID.");
    }
}
