using System.Security.AccessControl;
using System.Security.Principal;
using System.Threading;

namespace Infinity.WindowsCompanion.Security;

/// <summary>
/// Cross-process wake-up for the Windows service after local-console certificate revocation.
/// The event carries no identity data; the service re-reads the protected authorization registry
/// and revokes only fingerprints whose approval has actually disappeared.
/// Only LocalSystem and elevated Administrators can wait on or signal this global event.
/// </summary>
public static class DeviceRevocationSignal
{
    private const string EventName = @"Global\INFINITY.WindowsCompanion.DeviceRevocation";

    public static EventWaitHandle CreateListener()
    {
        if (!OperatingSystem.IsWindows())
            throw new PlatformNotSupportedException("The revocation signal is Windows-only.");

        var security = CreateRestrictedSecurity();
        EventWaitHandle? handle = null;
        try
        {
            // The supplied DACL is applied atomically on first creation. If an older,
            // permissive event already exists, replace its DACL before returning a handle.
            handle = EventWaitHandleAcl.Create(
                false, EventResetMode.AutoReset, EventName, out _, security);
            handle.SetAccessControl(security);
            ValidateRestrictedSecurity(handle.GetAccessControl());
            return handle;
        }
        catch
        {
            handle?.Dispose();
            throw;
        }
    }

    public static void NotifyService()
    {
        if (!OperatingSystem.IsWindows()) return;
        try
        {
            // The caller only needs Modify to signal; it does not receive wait or ACL rights.
            using var signal = EventWaitHandleAcl.OpenExisting(EventName, EventWaitHandleRights.Modify);
            signal.Set();
        }
        catch (WaitHandleCannotBeOpenedException)
        {
            // No service listener exists; no in-process tunnel or transfer can be active.
        }
    }

    private static EventWaitHandleSecurity CreateRestrictedSecurity()
    {
        var security = new EventWaitHandleSecurity();
        security.SetAccessRuleProtection(isProtected: true, preserveInheritance: false);
        security.AddAccessRule(new EventWaitHandleAccessRule(
            new SecurityIdentifier(WellKnownSidType.LocalSystemSid, null),
            EventWaitHandleRights.FullControl,
            AccessControlType.Allow));
        security.AddAccessRule(new EventWaitHandleAccessRule(
            new SecurityIdentifier(WellKnownSidType.BuiltinAdministratorsSid, null),
            EventWaitHandleRights.FullControl,
            AccessControlType.Allow));
        return security;
    }

    private static void ValidateRestrictedSecurity(EventWaitHandleSecurity security)
    {
        if (!security.AreAccessRulesProtected)
            throw new UnauthorizedAccessException("The global revocation event DACL is not protected.");

        var rules = security.GetAccessRules(
                includeExplicit: true,
                includeInherited: true,
                targetType: typeof(SecurityIdentifier))
            .Cast<EventWaitHandleAccessRule>()
            .ToArray();
        var system = new SecurityIdentifier(WellKnownSidType.LocalSystemSid, null);
        var administrators = new SecurityIdentifier(WellKnownSidType.BuiltinAdministratorsSid, null);

        if (rules.Length != 2 ||
            rules.Any(rule => rule.IsInherited ||
                              rule.AccessControlType != AccessControlType.Allow ||
                              rule.EventWaitHandleRights != EventWaitHandleRights.FullControl) ||
            !rules.Any(rule => rule.IdentityReference.Equals(system)) ||
            !rules.Any(rule => rule.IdentityReference.Equals(administrators)))
        {
            throw new UnauthorizedAccessException(
                "The global revocation event must grant FullControl only to LocalSystem and Administrators.");
        }
    }
}
