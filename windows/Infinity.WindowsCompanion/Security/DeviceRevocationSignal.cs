using System.Security.AccessControl;
using System.Security.Principal;
using System.Threading;

namespace Infinity.WindowsCompanion.Security;

/// <summary>
/// Cross-process wake-up for the Windows service after local-console certificate revocation.
/// The event carries no identity data; the service re-reads the protected authorization registry.
/// Only LocalSystem and local administrators may open or signal this global event.
/// </summary>
public static class DeviceRevocationSignal
{
    private const string EventName = @"Global\INFINITY.WindowsCompanion.DeviceRevocation";

    public static EventWaitHandle CreateListener()
    {
        if (!OperatingSystem.IsWindows())
            throw new PlatformNotSupportedException("The revocation signal is Windows-only.");

        var security = CreateRestrictedSecurity();
        var listener = EventWaitHandleAcl.Create(
            false, EventResetMode.AutoReset, EventName, out _, security);

        try
        {
            // Re-apply the DACL even when the named object already existed. If another
            // process created it with an incompatible ACL, fail closed instead of
            // running with an attacker-controlled signal channel.
            EventWaitHandleAcl.SetAccessControl(listener, security);
            return listener;
        }
        catch
        {
            listener.Dispose();
            throw;
        }
    }

    public static void NotifyService()
    {
        if (!OperatingSystem.IsWindows()) return;

        try
        {
            // The console client needs only the modify right to signal the service.
            using var signal = EventWaitHandleAcl.OpenExisting(
                EventName, EventWaitHandleRights.Modify);
            signal.Set();
        }
        catch (WaitHandleCannotBeOpenedException)
        {
            // The service is stopped; its periodic authorization check is not running,
            // and there is no active service listener to wake.
        }
    }

    internal static EventWaitHandleSecurity CreateRestrictedSecurity()
    {
        var security = new EventWaitHandleSecurity();
        security.SetAccessRule(new EventWaitHandleAccessRule(
            new SecurityIdentifier(WellKnownSidType.LocalSystemSid, null),
            EventWaitHandleRights.Modify | EventWaitHandleRights.Synchronize,
            AccessControlType.Allow));
        security.SetAccessRule(new EventWaitHandleAccessRule(
            new SecurityIdentifier(WellKnownSidType.BuiltinAdministratorsSid, null),
            EventWaitHandleRights.Modify,
            AccessControlType.Allow));
        return security;
    }
}
