using System.Threading;

namespace Infinity.WindowsCompanion.Security;

/// <summary>
/// Cross-process wake-up for the Windows service after local-console certificate revocation.
/// The event carries no identity data; the service re-reads the protected authorization registry
/// and revokes only fingerprints whose approval has actually disappeared.
/// </summary>
public static class DeviceRevocationSignal
{
    private const string EventName = @"Global\INFINITY.WindowsCompanion.DeviceRevocation";

    public static EventWaitHandle CreateListener()
    {
        if (!OperatingSystem.IsWindows())
            throw new PlatformNotSupportedException("The revocation signal is Windows-only.");
        try
        {
            return new EventWaitHandle(false, EventResetMode.AutoReset, EventName);
        }
        catch (UnauthorizedAccessException)
        {
            // The event is only a wake-up optimization. Registry reconciliation remains
            // authoritative and runs on a short interval if the global object is restricted.
            return new EventWaitHandle(false, EventResetMode.AutoReset);
        }
        catch (System.Security.SecurityException)
        {
            return new EventWaitHandle(false, EventResetMode.AutoReset);
        }
    }

    public static void NotifyService()
    {
        if (!OperatingSystem.IsWindows()) return;
        try
        {
            using var signal = EventWaitHandle.OpenExisting(EventName);
            signal.Set();
        }
        catch (WaitHandleCannotBeOpenedException)
        {
            // No service listener exists; no in-process tunnel or transfer can be active.
        }
        catch (UnauthorizedAccessException)
        {
            // The service's timed authorization reconciliation is the fail-safe path.
        }
        catch (System.Security.SecurityException)
        {
            // The service's timed authorization reconciliation is the fail-safe path.
        }
    }
}
