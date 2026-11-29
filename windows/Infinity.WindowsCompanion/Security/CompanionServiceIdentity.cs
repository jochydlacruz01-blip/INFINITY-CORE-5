using System.Security.Principal;
using System.Runtime.Versioning;

namespace Infinity.WindowsCompanion.Security;

/// <summary>
/// Resolves the SCM-assigned service SID used for narrowly scoped runtime ACLs.
/// The installer stores the SID returned by sc.exe showsid in the machine environment.
/// </summary>
[SupportedOSPlatform("windows")]
internal static class CompanionServiceIdentity
{
    private const string ServiceName = "INFINITY Windows Companion";

    public static SecurityIdentifier GetServiceSid()
    {
        var configuredSid = Environment.GetEnvironmentVariable("INFINITY_SERVICE_SID");
        if (!string.IsNullOrWhiteSpace(configuredSid))
        {
            try { return new SecurityIdentifier(configuredSid); }
            catch (ArgumentException exception)
            {
                throw new InvalidOperationException("INFINITY_SERVICE_SID is not a valid Windows SID.", exception);
            }
        }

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
