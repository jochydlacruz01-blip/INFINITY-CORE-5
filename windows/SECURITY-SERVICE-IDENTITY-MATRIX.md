# INFINITY Windows Companion — Service identity access matrix

**Status:** design and source audit only. The service remains `LocalSystem`, manual-start and stopped by default. This document does not authorize installation, service start, remote capability activation, or a production identity change.

## Runtime access traced to source

| Resource | Runtime call path | Actual operation | Current ACL / dependency | Least-privilege target |
|---|---|---|---|---|
| Machine authorization registry: `HKLM\\SOFTWARE\\INFINITY\\WindowsCompanion\\AuthorizedDevices` | `AuthorizedDeviceStore.IsAuthorized`, `IsFingerprintAuthorized`, `IsFingerprintRevoked` | Read values during TLS client-certificate validation and revocation monitoring. `RevokeAuthenticatedDevice` also writes a status value. | Protected DACL: SYSTEM + Administrators FullControl; BUILTIN\\Users ReadKey. | Service SID ReadKey only. Keep writes to SYSTEM/Administrators unless the remote self-revocation design is changed. |
| Device metadata registry: `...\\AuthorizedDeviceMetadata` | `ReadMetadata`, `TouchLastSeen`, `WriteMetadata` | Read and update last-seen timestamp, throttled to once per minute per device. | Same protected DACL as authorization registry. | Service SID ReadKey + SetValue; no CreateSubKey/Delete/ChangePermissions/TakeOwnership. SYSTEM/Administrators FullControl. |
| TLS PFX and DPAPI password file | `CompanionSettings.LoadFromEnvironment`, `ReadProtectedPasswordFile`, startup certificate load | Read PFX and DPAPI ciphertext; decrypt machine-scope DPAPI and import key ephemerally. No file writes. | Both currently under ProgramData data root, ACL SYSTEM/Administrators FullControl. | Service SID Read only. SYSTEM/Administrators retain write/replace. DPAPI LocalMachine is machine-bound, not user-bound; the file ACL remains a critical boundary. |
| TLS server private key | Startup `X509Certificate2` import with `EphemeralKeySet` | Private key is loaded from the PFX for the running process; no persistent machine-key ACL is required by this import path. | PFX file protected by data-root ACL. | Service SID can read PFX but cannot modify source PFX/password files. Do not grant enrollment-CA key access. |
| Enrollment CA public certificate | `ValidateClientCertificateChain` → `LoadAuthorityPublicCertificate` → `LocalMachine\\My` | Read public certificate and validate client chain. | LocalMachine personal store; source path does not request the CA private key for validation. | Read public certificate only. |
| Enrollment CA private key | `Initialize`, `IssueClientCertificate`, `LoadAuthority` | Local-console initialization/signing/export administration; not required by the HTTP service validation path. | CNG machine-key file protected to SYSTEM + Administrators. | Never grant service SID access. Preserve exact two-principal ACL and non-exportable key. |
| Transfer store | `SecureFileTransferStore` constructor, save/list/find/open/delete/reconcile | Create/read/write/rename/delete transfer data and metadata; reconcile incomplete files at startup. | Protected directory ACL created by process identity plus SYSTEM + Administrators. Installer's parent data-root ACL is SYSTEM + Administrators. | Service SID FullControl only on the Transfers subtree; SYSTEM/Administrators FullControl. No broad Users/Authenticated Users/Everyone. Provision before service startup. |
| Audit log | `InfinityAuditLog.Write` | Create directory/file, append, flush, rotate current log to previous, delete previous log during rotation. | Uses the shared ProgramData WindowsCompanion root; currently inherits SYSTEM/Administrators ACL. | Dedicated Audit directory: service SID Modify (create/append/rename/delete for rotation), SYSTEM/Administrators FullControl. Do not grant Modify on the shared root containing PFX/config. |
| Global revocation event | `DeviceRevocationSignal.CreateListener`, `NotifyService` | Service creates/opens and waits; stop callback signals; elevated console opens existing event and calls Set. | Default event security descriptor; access depends on creator token/default DACL and is not explicitly provisioned. | Explicit event DACL for SYSTEM, Administrators and service SID. Service: Modify/Synchronize as required; console admins: Modify/Synchronize. Reject all other principals. |
| Program Files binaries | Service executable and loaded assemblies | Read/execute only. | Standard Program Files ACL; installer writes while elevated. | Service SID ReadAndExecute only; SYSTEM/Administrators modify. Never grant service write to binaries or install root. |
| Machine environment configuration | `Environment.GetEnvironmentVariable` via process environment block | Read bind address, port, device ID, PFX path/password-file path and capability flags. | SCM supplies machine environment at process start; no runtime writes. | No service registry write permission. Installer/admins only change machine environment. |
| Network listener | Kestrel binds configured address and port (default 7443) | Listen on the explicitly configured private/VPN address. | TCP port is unprivileged (>1024); no special local admin privilege is required for bind. | No local admin membership or network-management privilege. Firewall changes remain installer/admin-only. |
| Service Control Manager | `UseWindowsService` host | Run as a service and receive lifecycle notifications. | Installer creates/configures service as LocalSystem; recovery configured by installer. | SCM grants service logon; only SYSTEM/Administrators may change service config, binary path, account, recovery or start type. |

## Material blockers before changing identity

1. **Remote self-revocation currently writes the main authorization registry.** Registry ACLs cannot safely grant “write only the caller's own fingerprint value” to a process identity. Granting the service SID SetValue on the whole authorization key would let a compromised service process change every device's state. Before migration, either move terminal revocation to the elevated local console and make the remote endpoint session-only, or design and review a separate brokered revocation mechanism. Do not grant broad write access as a shortcut.
2. **Audit and PFX share the same ProgramData parent.** Giving the service Modify on that parent to support audit rotation would also expose the PFX/password files to modification. Split the paths into read-only Configuration and writable Audit/Transfers directories, then migrate existing installations safely.
3. **The named event has no explicit security descriptor.** Define and test the event DACL before changing its creator identity; otherwise the admin console may no longer be able to signal the service.
4. **Transfer ACL creation uses the process's current user SID.** This is suitable for a service only after the service SID is explicitly provisioned and the ACL is verified on the actual service-created directory. The installer must provision parent/traverse and child ACLs before first service start.
5. **Machine-scope DPAPI is not a per-account authorization boundary.** Protect the ciphertext file with the service SID Read and SYSTEM/Administrators Modify; never rely on DPAPI LocalMachine alone to isolate the password.

## Candidate identity and permission model

Candidate for a later, separately validated migration: virtual service account `NT SERVICE\\INFINITY Windows Companion` with the service SID enabled in the service token. It must not be a local administrator. Keep the service SID unrestricted initially (not a restricted service token) until .NET hosting, TLS key import, file I/O, named event access and networking have been validated. No extra user rights or privileges should be added unless a failing, reproducible test proves they are required.

Target ACLs:

- Authorization registry: service SID ReadKey; SYSTEM/Administrators FullControl.
- Metadata registry: service SID ReadKey + SetValue; SYSTEM/Administrators FullControl.
- PFX and DPAPI ciphertext: service SID Read; SYSTEM/Administrators FullControl.
- Enrollment CA public certificate: service read only; enrollment CA private key remains SYSTEM/Administrators only.
- Transfers: service SID FullControl on the dedicated Transfers subtree; SYSTEM/Administrators FullControl.
- Audit: service SID Modify on dedicated Audit subtree; SYSTEM/Administrators FullControl.
- Revocation event: explicit service/admin/system DACL with only the minimum event rights.
- Program Files: service ReadAndExecute; SYSTEM/Administrators FullControl.
- SCM configuration and machine environment: SYSTEM/Administrators only.

## Required validation gates

1. Unit tests assert exact protected DACLs, including every Allow and Deny ACE; tests must fail on an unexpected SID, broad group, extra right, or unprotected inheritance.
2. Windows CI tests verify service-SID translation and access decisions against each proposed resource ACL. A test that only inspects source text or runs as an administrator is not proof of effective access under the candidate token.
3. Windows CI exercises PFX read + DPAPI decrypt, public CA chain validation without private-key access, registry read/write boundaries, transfer create/read/delete, audit append/rotation, and admin-to-service event signaling under the candidate identity.
4. Confirm service binary/configuration cannot be replaced or changed by the service identity; confirm the CA private key cannot be opened by it.
5. Only after all gates pass may a separate change switch the service account. Keep manual startup and all remote capabilities default-deny. Do not install or start the service on a user's PC as part of this source/CI phase.

## Current decision

**Keep LocalSystem unchanged for now.** The installer continues to configure manual startup and leave the service stopped unless explicitly requested. This matrix is a source-derived permission plan, not evidence of successful access under a virtual service account.