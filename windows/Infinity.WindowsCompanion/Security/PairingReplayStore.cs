using System.Security.Cryptography;
using System.Security.AccessControl;
using System.Security.Principal;
using Microsoft.Win32;
using System.Runtime.Versioning;

namespace Infinity.WindowsCompanion.Security;

/// <summary>
/// Machine-wide, durable one-time challenge consumption. A protected HKLM key and named mutex
/// make consumption atomic across processes and persistent across Companion restarts.
/// </summary>
[SupportedOSPlatform("windows")]
public sealed class PairingReplayStore
{
    private const string DefaultRegistryPath = @"SOFTWARE\INFINITY\WindowsCompanion\PairingReplay";
    private const string MutexName = @"Global\INFINITY.WindowsCompanion.PairingReplay.v1";
    private const int MaximumEntries = 4096;
    private static readonly TimeSpan RetentionAfterExpiry = TimeSpan.FromDays(1);
    private readonly string registryPath;

    public PairingReplayStore(string? registryPathOverride = null)
    {
        registryPath = string.IsNullOrWhiteSpace(registryPathOverride)
            ? DefaultRegistryPath
            : registryPathOverride;
        if (!registryPath.StartsWith(@"SOFTWARE\INFINITY\", StringComparison.Ordinal))
            throw new ArgumentException("Replay registry path must remain under the INFINITY software key.", nameof(registryPathOverride));
    }

    public bool TryConsume(Guid requestId, ReadOnlySpan<byte> nonce, long expiresAtUnixMs, long nowUnixMs) =>
        TryConsume(requestId, nonce, expiresAtUnixMs, nowUnixMs, beforeReplayCommit: null);

    /// <summary>
    /// Checks replay state and runs the durable request-persistence callback while holding
    /// the machine-wide replay mutex, before committing nonce consumption. If the process
    /// stops after the callback, the pending request remains recoverable; retrying the same
    /// signed request is rejected by its durable request ID rather than losing the enrollment.
    /// </summary>
    public bool TryConsume(
        Guid requestId,
        ReadOnlySpan<byte> nonce,
        long expiresAtUnixMs,
        long nowUnixMs,
        Action? beforeReplayCommit)
    {
        if (!OperatingSystem.IsWindows()) throw new PlatformNotSupportedException("Pairing replay protection requires Windows.");
        if (requestId == Guid.Empty || nonce.Length != 32 || nowUnixMs < 0 ||
            expiresAtUnixMs <= nowUnixMs || expiresAtUnixMs - nowUnixMs > PairingChallengeV1.MaximumLifetimeMilliseconds)
            return false;

        var nonceHash = SHA256.HashData(nonce);
        var nonceHashText = Convert.ToHexString(nonceHash);
        CryptographicOperations.ZeroMemory(nonceHash);
        using var mutex = new Mutex(false, MutexName);
        var acquired = false;
        try
        {
            try { acquired = mutex.WaitOne(TimeSpan.FromSeconds(10)); }
            catch (AbandonedMutexException) { acquired = true; }
            if (!acquired) throw new TimeoutException("Pairing replay store is busy; refusing the request.");

            using var root = OpenWritableKey();
            var now = DateTimeOffset.FromUnixTimeMilliseconds(nowUnixMs);
            foreach (var childName in root.GetSubKeyNames())
            {
                using var child = root.OpenSubKey(childName, writable: true);
                if (child is null) continue;
                var storedExpiry = child.GetValue("expiresAtUnixMs") as long?;
                if (storedExpiry is long expiry &&
                    now - DateTimeOffset.FromUnixTimeMilliseconds(expiry) > RetentionAfterExpiry)
                {
                    child.Dispose();
                    root.DeleteSubKeyTree(childName, throwOnMissingSubKey: false);
                    continue;
                }
                var storedHash = child.GetValue("nonceSha256") as string;
                if (string.Equals(childName, requestId.ToString("N"), StringComparison.OrdinalIgnoreCase) ||
                    (storedHash is not null && FixedTimeHexEquals(storedHash, nonceHashText)))
                    return false;
            }

            var names = root.GetSubKeyNames();
            if (names.Length >= MaximumEntries) return false;

            // Persist the verified enrollment before consuming its challenge. The callback
            // runs only after replay checks while this mutex excludes competing submissions.
            // If a crash occurs after the callback, the request queue itself prevents replay
            // from creating a second identity and Windows can resume the saved request.
            beforeReplayCommit?.Invoke();

            using var entry = root.CreateSubKey(requestId.ToString("N"), writable: true)
                ?? throw new InvalidOperationException("Could not persist the consumed pairing challenge.");
            entry.SetValue("nonceSha256", nonceHashText, RegistryValueKind.String);
            entry.SetValue("expiresAtUnixMs", expiresAtUnixMs, RegistryValueKind.QWord);
            entry.SetValue("consumedAtUnixMs", nowUnixMs, RegistryValueKind.QWord);
            entry.Flush();
            root.Flush();
            return true;
        }
        finally
        {
            if (acquired) mutex.ReleaseMutex();
        }
    }

    private static bool FixedTimeHexEquals(string left, string right)
    {
        try
        {
            var leftBytes = Convert.FromHexString(left);
            var rightBytes = Convert.FromHexString(right);
            try { return leftBytes.Length == 32 && rightBytes.Length == 32 &&
                CryptographicOperations.FixedTimeEquals(leftBytes, rightBytes); }
            finally
            {
                CryptographicOperations.ZeroMemory(leftBytes);
                CryptographicOperations.ZeroMemory(rightBytes);
            }
        }
        catch (FormatException) { return false; }
    }

    private RegistryKey OpenWritableKey()
    {
        var security = new RegistrySecurity();
        security.SetAccessRuleProtection(isProtected: true, preserveInheritance: false);
        security.AddAccessRule(new RegistryAccessRule(
            new SecurityIdentifier(WellKnownSidType.LocalSystemSid, null),
            RegistryRights.FullControl, AccessControlType.Allow));
        security.AddAccessRule(new RegistryAccessRule(
            new SecurityIdentifier(WellKnownSidType.BuiltinAdministratorsSid, null),
            RegistryRights.FullControl, AccessControlType.Allow));
        var key = Registry.LocalMachine.CreateSubKey(
            registryPath, RegistryKeyPermissionCheck.ReadWriteSubTree, RegistryOptions.None, security)
            ?? throw new InvalidOperationException("Could not open the machine pairing replay registry.");
        key.SetAccessControl(security);
        return key;
    }
}
