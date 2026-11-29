using System.ComponentModel;
using System.Net;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Security.Principal;
using System.ServiceProcess;
using System.Text.Json;

namespace Infinity.ServiceIdentityProbe;

internal static class Program
{
    private static int Main(string[] args)
    {
        if (!OperatingSystem.IsWindows()) return 2;
        try
        {
            ServiceBase.Run(new ProbeService(ProbeOptions.Parse(args)));
            return 0;
        }
        catch
        {
            return 3;
        }
    }
}

internal sealed record ProbeOptions(
    string ServiceName,
    string RootDirectory,
    string ResultsPath,
    string EventName,
    string ServiceSid,
    string ProgramFilesTestDirectory)
{
    public static ProbeOptions Parse(string[] args)
    {
        string Read(string key)
        {
            var index = Array.IndexOf(args, key);
            if (index < 0 || index + 1 >= args.Length || string.IsNullOrWhiteSpace(args[index + 1]))
                throw new ArgumentException($"Missing required argument: {key}");
            return args[index + 1];
        }

        return new ProbeOptions(
            Read("--service-name"),
            Read("--root"),
            Read("--results"),
            Read("--event-name"),
            Read("--service-sid"),
            Read("--program-files-test"));
    }
}

internal sealed class ProbeService : ServiceBase
{
    private const int TokenRestrictedSids = 11;
    private readonly ProbeOptions _options;

    public ProbeService(ProbeOptions options)
    {
        _options = options;
        ServiceName = options.ServiceName;
        AutoLog = false;
        CanStop = true;
    }

    protected override void OnStart(string[] args) => _ = Task.Run(RunProbe);

    private void RunProbe()
    {
        var checks = new Dictionary<string, bool>(StringComparer.Ordinal);
        var details = new Dictionary<string, string>(StringComparer.Ordinal);
        string? userSidValue = null;
        bool? isAdministrator = null;
        var isInteractive = Environment.UserInteractive;
        var restrictedSids = new HashSet<string>(StringComparer.Ordinal);

        try
        {
            using var identity = WindowsIdentity.GetCurrent();
            userSidValue = identity.User?.Value;
            var serviceSid = new SecurityIdentifier(_options.ServiceSid);
            var groups = identity.Groups?.OfType<SecurityIdentifier>().ToArray()
                ?? Array.Empty<SecurityIdentifier>();
            var principal = new WindowsPrincipal(identity);
            isAdministrator = principal.IsInRole(WindowsBuiltInRole.Administrator);

            Check("non_system", () => userSidValue is not null &&
                !new SecurityIdentifier(userSidValue).IsWellKnown(WellKnownSidType.LocalSystemSid), checks, details);
            Check("non_admin", () => isAdministrator == false, checks, details);
            Check("non_interactive", () => !isInteractive, checks, details);
            Check("service_sid_present", () =>
                string.Equals(userSidValue, serviceSid.Value, StringComparison.Ordinal) ||
                groups.Any(group => group.Equals(serviceSid)), checks, details);

            try
            {
                restrictedSids = ReadRestrictedSids(identity.Token);
                Check("restricted_service_sid_present", () => restrictedSids.Contains(serviceSid.Value), checks, details);
                Check("write_restricted_sid_present", () => restrictedSids.Contains("S-1-5-33"), checks, details);
            }
            catch (Exception error)
            {
                checks["restricted_service_sid_present"] = false;
                checks["write_restricted_sid_present"] = false;
                details["restricted_token"] = error.Message;
            }

            var configFile = Path.Combine(_options.RootDirectory, "Configuration", "config.txt");
            Check("config_read", () => File.ReadAllText(configFile) == "infinity-probe-config", checks, details);
            CheckDenied("config_write_denied", () => File.WriteAllText(
                Path.Combine(_options.RootDirectory, "Configuration", "write-denied.txt"), "must-not-write"), checks, details);

            var auditFile = Path.Combine(_options.RootDirectory, "Audit", "probe.log");
            Check("audit_modify", () =>
            {
                File.AppendAllText(auditFile, "first\n");
                File.AppendAllText(auditFile, "second\n");
                var content = File.ReadAllText(auditFile);
                File.Delete(auditFile);
                return content.Contains("second", StringComparison.Ordinal);
            }, checks, details);

            var transferFile = Path.Combine(_options.RootDirectory, "Transfers", "probe.bin");
            Check("transfer_full_control", () =>
            {
                File.WriteAllBytes(transferFile, new byte[] { 1, 2, 3, 4 });
                var content = File.ReadAllBytes(transferFile);
                File.Delete(transferFile);
                return content.SequenceEqual(new byte[] { 1, 2, 3, 4 });
            }, checks, details);

            CheckDenied("private_key_denied", () => _ = File.ReadAllText(
                Path.Combine(_options.RootDirectory, "Private", "ca-private.key")), checks, details);
            CheckDenied("shared_parent_write_denied", () => File.WriteAllText(
                Path.Combine(_options.RootDirectory, "parent-write-denied.txt"), "must-not-write"), checks, details);
            Check("program_files_read", () => File.ReadAllText(
                Path.Combine(_options.ProgramFilesTestDirectory, "program.marker")) == "program-read-only", checks, details);
            CheckDenied("program_files_write_denied", () => File.WriteAllText(
                Path.Combine(_options.ProgramFilesTestDirectory, "write-denied.txt"), "must-not-write"), checks, details);
            Check("binary_directory_read", () => File.ReadAllText(
                Path.Combine(AppContext.BaseDirectory, "probe.marker")) == "binary-read-only", checks, details);
            CheckDenied("binary_directory_write_denied", () => File.WriteAllText(
                Path.Combine(AppContext.BaseDirectory, "write-denied.txt"), "must-not-write"), checks, details);

            Check("loopback_network_bind", () =>
            {
                using var listener = new TcpListener(IPAddress.Loopback, 0);
                listener.Start();
                listener.Stop();
                return true;
            }, checks, details);

            var resultsDirectory = Path.GetDirectoryName(_options.ResultsPath)
                ?? throw new InvalidOperationException("Results path has no directory.");
            Check("global_event_create_and_admin_signal", () =>
                CreateGlobalEventAndWait(_options.EventName, serviceSid, resultsDirectory), checks, details);
        }
        catch (Exception error)
        {
            details["fatal"] = error.ToString();
        }

        var allPassed = checks.Count > 0 && checks.Values.All(value => value) && !details.ContainsKey("fatal");
        var report = new
        {
            checks,
            details,
            token = new
            {
                userSid = userSidValue,
                isAdministrator,
                userInteractive = isInteractive,
                restrictedSids = restrictedSids.OrderBy(value => value, StringComparer.Ordinal).ToArray()
            }
        };

        try
        {
            var resultsDirectory = Path.GetDirectoryName(_options.ResultsPath)
                ?? throw new InvalidOperationException("Results path has no directory.");
            Directory.CreateDirectory(resultsDirectory);
            var temporaryPath = _options.ResultsPath + ".tmp";
            File.WriteAllText(temporaryPath, JsonSerializer.Serialize(report, new JsonSerializerOptions { WriteIndented = true }));
            File.Move(temporaryPath, _options.ResultsPath, overwrite: true);
            ExitCode = allPassed ? 0 : 1;
        }
        catch
        {
            ExitCode = 2;
        }

        Stop();
    }

    private static void Check(string name, Func<bool> action,
        IDictionary<string, bool> checks, IDictionary<string, string> details)
    {
        try
        {
            var passed = action();
            checks[name] = passed;
            if (!passed) details[name] = "The security assertion returned false.";
        }
        catch (Exception error)
        {
            checks[name] = false;
            details[name] = error.Message;
        }
    }

    private static void CheckDenied(string name, Action action,
        IDictionary<string, bool> checks, IDictionary<string, string> details)
    {
        try
        {
            action();
            checks[name] = false;
            details[name] = "The restricted service token unexpectedly completed an operation.";
        }
        catch (UnauthorizedAccessException)
        {
            checks[name] = true;
        }
        catch (IOException error) when ((error.HResult & 0xFFFF) == 5)
        {
            checks[name] = true;
        }
        catch (Exception error)
        {
            checks[name] = false;
            details[name] = error.Message;
        }
    }

    private const int ErrorAlreadyExists = 183;
    private const uint WaitObject0 = 0;
    private const uint WaitFailed = 0xFFFFFFFF;

    private static bool CreateGlobalEventAndWait(string eventName, SecurityIdentifier serviceSid, string resultsDirectory)
    {
        const uint sddlRevision = 1;
        const uint waitMilliseconds = 15000;
        var sddl = $"D:P(A;;0x00100002;;;SY)(A;;0x00100002;;;BA)(A;;0x00100002;;;{serviceSid.Value})";
        if (!ConvertStringSecurityDescriptorToSecurityDescriptor(sddl, sddlRevision, out var descriptor, out _))
            throw new Win32Exception(Marshal.GetLastWin32Error(), "Could not build the global event DACL.");

        IntPtr eventHandle = IntPtr.Zero;
        try
        {
            var attributes = new SecurityAttributes
            {
                Length = Marshal.SizeOf<SecurityAttributes>(),
                SecurityDescriptor = descriptor,
                InheritHandle = false
            };
            eventHandle = CreateEvent(ref attributes, false, false, eventName);
            var createError = Marshal.GetLastWin32Error();
            if (eventHandle == IntPtr.Zero)
                throw new Win32Exception(createError, "The restricted service token could not create a Global event.");
            if (createError == ErrorAlreadyExists)
                throw new InvalidOperationException("A Global event with the probe name already existed.");

            File.WriteAllText(Path.Combine(resultsDirectory, "ready.flag"), "ready");
            var waitResult = WaitForSingleObject(eventHandle, waitMilliseconds);
            if (waitResult == WaitFailed)
                throw new Win32Exception(Marshal.GetLastWin32Error(), "The restricted service token could not wait on its Global event.");
            return waitResult == WaitObject0;
        }
        finally
        {
            if (eventHandle != IntPtr.Zero) _ = CloseHandle(eventHandle);
            _ = LocalFree(descriptor);
        }
    }

    private static HashSet<string> ReadRestrictedSids(IntPtr token)
    {
        _ = GetTokenInformation(token, TokenRestrictedSids, IntPtr.Zero, 0, out var requiredLength);
        if (requiredLength <= 0)
            throw new Win32Exception(Marshal.GetLastWin32Error(), "Could not query the restricted service token.");

        var buffer = Marshal.AllocHGlobal(requiredLength);
        try
        {
            if (!GetTokenInformation(token, TokenRestrictedSids, buffer, requiredLength, out _))
                throw new Win32Exception(Marshal.GetLastWin32Error(), "Could not read restricted service token SIDs.");

            var count = Marshal.ReadInt32(buffer);
            var offset = Marshal.OffsetOf<TokenGroupsHeader>(nameof(TokenGroupsHeader.FirstGroup)).ToInt32();
            var stride = Marshal.SizeOf<SidAndAttributes>();
            var result = new HashSet<string>(StringComparer.Ordinal);
            for (var index = 0; index < count; index++)
            {
                var entry = IntPtr.Add(buffer, offset + index * stride);
                var sidPointer = Marshal.ReadIntPtr(entry);
                if (sidPointer != IntPtr.Zero)
                    result.Add(new SecurityIdentifier(sidPointer).Value);
            }
            return result;
        }
        finally
        {
            Marshal.FreeHGlobal(buffer);
        }
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct SecurityAttributes
    {
        public int Length;
        public IntPtr SecurityDescriptor;
        [MarshalAs(UnmanagedType.Bool)]
        public bool InheritHandle;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct SidAndAttributes
    {
        public IntPtr Sid;
        public uint Attributes;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct TokenGroupsHeader
    {
        public uint GroupCount;
        public SidAndAttributes FirstGroup;
    }

    [DllImport("advapi32.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool GetTokenInformation(IntPtr tokenHandle, int tokenInformationClass,
        IntPtr tokenInformation, int tokenInformationLength, out int returnLength);

    [DllImport("advapi32.dll", CharSet = CharSet.Unicode, SetLastError = true,
        EntryPoint = "ConvertStringSecurityDescriptorToSecurityDescriptorW")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool ConvertStringSecurityDescriptorToSecurityDescriptor(
        string stringSecurityDescriptor, uint stringSDRevision, out IntPtr securityDescriptor, out uint securityDescriptorSize);

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true, EntryPoint = "CreateEventW")]
    private static extern IntPtr CreateEvent(ref SecurityAttributes eventAttributes,
        [MarshalAs(UnmanagedType.Bool)] bool manualReset, [MarshalAs(UnmanagedType.Bool)] bool initialState, string name);

    [DllImport("kernel32.dll", SetLastError = true, EntryPoint = "WaitForSingleObject")]
    private static extern uint WaitForSingleObject(IntPtr handle, uint milliseconds);

    [DllImport("kernel32.dll", SetLastError = true, EntryPoint = "CloseHandle")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool CloseHandle(IntPtr handle);

    [DllImport("kernel32.dll", EntryPoint = "LocalFree")]
    private static extern IntPtr LocalFree(IntPtr memory);
}
