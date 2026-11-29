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
}
