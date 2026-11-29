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
    internal const string EventName = @"Global\INFINITY.WindowsCompanion.DeviceRevocation";

    public static EventWaitHandle CreateListener()
    {
        if (!OperatingSystem.IsWindows())
            throw new PlatformNotSupportedException("The revocation signal is Windows-only.");

        var security = CreateRestrictedSecurity();
        var listener = EventWaitHandleAcl.Create(
            false, EventResetMode.AutoReset, EventName, out var createdNew, security);

        if (!createdNew)
        {
            // EventWaitHandleAcl applies the supplied DACL only when it creates the
            // kernel object. Never attach to a pre-existing name whose creator and
            // security descriptor have not been established.
            listener.Dispose();
            throw new InvalidOperationException(
                "The global revocation event already exists; refusing an untrusted event object.");
        }

        return listener;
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
