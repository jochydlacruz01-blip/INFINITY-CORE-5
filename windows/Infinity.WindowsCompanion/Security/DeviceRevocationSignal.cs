using System.ComponentModel;
using System.Runtime.InteropServices;
using Microsoft.Win32.SafeHandles;
using System.Security.Principal;

namespace Infinity.WindowsCompanion.Security;

/// <summary>
/// Cross-process wake-up for the Windows service after local-console certificate revocation.
/// The event carries no identity data; the service re-reads the protected authorization registry
/// and revokes only fingerprints whose approval has actually disappeared.
/// </summary>
public static class DeviceRevocationSignal
{
    private const string EventName = @"Global\INFINITY.WindowsCompanion.DeviceRevocation";
    private const uint EventModifyState = 0x0002;
    private const uint ErrorFileNotFound = 2;
    private const uint ErrorAlreadyExists = 183;
    private const uint SddlRevision = 1;

    public static EventWaitHandle CreateListener()
    {
        if (!OperatingSystem.IsWindows())
            throw new PlatformNotSupportedException("The revocation signal is Windows-only.");

        var serviceSid = CompanionServiceIdentity.GetServiceSid();
        var securitySddl = BuildSecurityDescriptorSddl(serviceSid);
        if (!ConvertStringSecurityDescriptorToSecurityDescriptor(
                securitySddl, SddlRevision, out var descriptor, out _))
            throw new Win32Exception(Marshal.GetLastWin32Error(), "Could not create the revocation event security descriptor.");

        try
        {
            var attributes = new SecurityAttributes
            {
                Length = Marshal.SizeOf<SecurityAttributes>(),
                SecurityDescriptor = descriptor,
                InheritHandle = false
            };
            var nativeHandle = CreateEvent(ref attributes, false, false, EventName);
            var createError = Marshal.GetLastWin32Error();
            if (nativeHandle == IntPtr.Zero)
                throw new Win32Exception(createError, "Could not create the secured revocation event.");
            if (createError == ErrorAlreadyExists)
            {
                _ = CloseNativeHandle(nativeHandle);
                throw new InvalidOperationException(
                    "A global revocation event already exists before the service listener was created; refusing a potentially pre-created event.");
            }

            var listener = new EventWaitHandle(false, EventResetMode.AutoReset);
            listener.SafeWaitHandle = new SafeWaitHandle(nativeHandle, ownsHandle: true);
            return listener;
        }
        finally
        {
            _ = LocalFree(descriptor);
        }
    }

    public static void NotifyService()
    {
        if (!OperatingSystem.IsWindows()) return;

        var nativeHandle = OpenEvent(EventModifyState, false, EventName);
        if (nativeHandle == IntPtr.Zero)
        {
            var error = Marshal.GetLastWin32Error();
            if (error == ErrorFileNotFound) return;
            throw new Win32Exception(error, "Could not open the secured revocation event.");
        }

        using var signal = new EventWaitHandle(false, EventResetMode.AutoReset);
        signal.SafeWaitHandle = new SafeWaitHandle(nativeHandle, ownsHandle: true);
        if (!SetNativeEvent(nativeHandle))
            throw new Win32Exception(Marshal.GetLastWin32Error(), "Could not signal device revocation.");
    }

    [System.Runtime.Versioning.SupportedOSPlatform("windows")]
    internal static string BuildSecurityDescriptorSddl(SecurityIdentifier serviceSid)
    {
        ArgumentNullException.ThrowIfNull(serviceSid);
        // EVENT_MODIFY_STATE | SYNCHRONIZE only. The protected DACL excludes inherited
        // grants and admits only SYSTEM, local Administrators and this service SID.
        const string rights = "0x00100002";
        return $"D:P(A;;{rights};;;SY)(A;;{rights};;;BA)(A;;{rights};;;{serviceSid.Value})";
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct SecurityAttributes
    {
        public int Length;
        public IntPtr SecurityDescriptor;
        [MarshalAs(UnmanagedType.Bool)]
        public bool InheritHandle;
    }

    [DllImport("advapi32.dll", CharSet = CharSet.Unicode, SetLastError = true,
        EntryPoint = "ConvertStringSecurityDescriptorToSecurityDescriptorW")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool ConvertStringSecurityDescriptorToSecurityDescriptor(
        string stringSecurityDescriptor,
        uint stringSDRevision,
        out IntPtr securityDescriptor,
        out uint securityDescriptorSize);

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true,
        EntryPoint = "CreateEventW")]
    private static extern IntPtr CreateEvent(
        ref SecurityAttributes eventAttributes,
        [MarshalAs(UnmanagedType.Bool)] bool manualReset,
        [MarshalAs(UnmanagedType.Bool)] bool initialState,
        string name);

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true,
        EntryPoint = "OpenEventW")]
    private static extern IntPtr OpenEvent(
        uint desiredAccess,
        [MarshalAs(UnmanagedType.Bool)] bool inheritHandle,
        string name);

    [DllImport("kernel32.dll", SetLastError = true, EntryPoint = "SetEvent")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool SetNativeEvent(IntPtr eventHandle);

    [DllImport("kernel32.dll", EntryPoint = "LocalFree")]
    private static extern IntPtr LocalFree(IntPtr memory);

    [DllImport("kernel32.dll", SetLastError = true, EntryPoint = "CloseHandle")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool CloseNativeHandle(IntPtr handle);
}
