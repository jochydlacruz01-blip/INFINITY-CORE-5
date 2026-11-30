# INFINITY Windows Companion — source milestone

Windows-side control plane for PROJECT INFINITY CONNECT. This .NET 8 Windows service
is separate from the Android client. This milestone is source code only, not a production
remote desktop release.

## Security contract

- HTTPS with TLS 1.3 and mandatory mutual TLS.
- Server PFX password is loaded from a service-specific Windows service environment value.
- Android validates the exact Windows server leaf SHA-256 fingerprint confirmed by the
  user, then performs PKIX path validation to that pinned leaf. This permits private
  self-managed certificates without trusting arbitrary public or user-installed roots.
  HTTPS hostname/IP SAN verification remains enabled.
- Client certificates must chain to the configured SHA-256-pinned local CA root, be valid,
  use EC P-256, permit Digital Signature and TLS Client Authentication, and match an
  exact certificate SHA-256 fingerprint explicitly approved by the administrator.
  Matching a CN alone is never sufficient.
- Device approvals and revocations are persisted in a versioned JSON registry.
  Self-revocation immediately removes the device and all its live sessions. Because this
  local CA does not publish CRLs, the registry's exact-fingerprint allowlist is the
  online revocation authority. Replacing the root CA pin invalidates the entire old CA.
- Sessions use random 256-bit bearer tokens, constant-time token comparison, a 15-minute
  lifetime, monotonic activity heartbeats and fail-closed in-memory state. Each grant is
  bound to the exact approved client-certificate SHA-256 fingerprint, not only its device ID.
- Listener defaults to TCP 7443. Restrict firewall access to Private/Domain profiles and
  approved LAN/VPN address ranges. Never expose TCP 3389 or this service to the Internet.
- Responses use Cache-Control: no-store.
- Android remote desktop and file-transfer feature gates remain disabled.

## Current API

| Endpoint | Behavior |
| --- | --- |
| GET /v1/identity | Authenticated Companion identity; identity.read only |
| GET /v1/device/self | Authenticated device certificate status |
| DELETE /v1/device/self | Revokes the current device and terminates its sessions |
| GET /v1/host/rdp-preflight | Authenticated Windows edition, RDP, NLA, listener and RDP certificate SHA-256 diagnostics |
| POST /v1/sessions | Explicit-consent identity-only session |
| POST /v1/sessions/{id}/heartbeat | Renews only with fresh sequence and user activity |
| DELETE /v1/sessions/{id} | Revokes the caller session |
| GET /v1/tunnel/rdp | Deliberately returns 503; relay is not enabled |
| /v1/files and /v1/files/{id} | Deliberately return 503; transfer is not enabled |

Windows Home is reported as unsupported for hosting RDP. Host preflight is diagnostic only;
it does not enable RDP or accept remote control.

## File sandbox source milestone (still disabled)

The Windows source now includes a per-device storage sandbox and guarded API handlers.
The compile-time `FileTransferPolicy.Enabled` constant is `false`, and
`FileTransfer:Enabled` in appsettings is also `false`. Both conditions must be true
before the handlers can perform storage operations; the current build therefore returns
HTTP 503 for every file endpoint. No Android file-transfer capability is issued.

Sandbox design:
- Device directories are derived from the approved client certificate SHA-256 fingerprint;
  re-enrollment with a new certificate receives a separate storage namespace. Client input
  is never used as a filesystem path. File identifiers are server-generated canonical GUIDs in D format, matching Android UUID validation.
- A device receives a default 500 MiB storage quota, at most 100 files and a 50 MiB
  maximum per file. The upload limit is also enforced while streaming, including requests
  without Content-Length.
- SHA-256 is computed while streaming into a unique temporary file and compared in
  constant time with the required `X-INFINITY-File-SHA256` header.
- File bytes and metadata are flushed before same-directory atomic rename. If metadata
  publication fails, the published blob is removed. Temporary files are cleaned on normal
  failure; orphaned blobs and upload temporaries after process/power loss remain quota-accounted.
- Downloads re-check length and SHA-256 before returning bytes. Metadata, blobs, and
  device directories reject reparse points; files belonging to another device are never
  resolved through the requesting device's directory.
- Per-device in-process locks serialize quota accounting and mutations. Storage root and
  quota values are administrator configuration, not request parameters. The installer
  applies a storage ACL granting LocalService Modify and SYSTEM/Administrators FullControl;
  its `-StorageDirectory` must match `FileTransfer:StorageRoot` in appsettings.
- If the feature is ever considered for activation, every operation requires an active
  session carrying the separately consented `file.transfer` capability and the
  `X-INFINITY-Session-ID` header. Uploads also provide `X-INFINITY-File-Name` (base64url)
  and `X-INFINITY-File-SHA256`; downloads return those metadata headers. The capability
  is rejected while either disabled gate remains false.

This is a source implementation, not an enabled transfer feature. Before any activation,
the API still needs an explicit session capability and consent flow, audit retention policy,
malware/content scanning decision, crash-recovery review, Windows ACL verification, and
automated .NET build/test evidence. Do not change either disabled switch as part of review.

## Network reachability

The Companion does not create a VPN or relay by itself. Android and Windows must already
share a private LAN/VPN route. When the tablet uses LTE and the PC is on another network,
both devices must be joined to the same approved private VPN overlay and the Android app
must use the PC's numeric private/VPN address. The client intentionally rejects public
addresses, DNS names and loopback. Set Install-Companion.ps1 -AllowedRemoteAddress to the
exact VPN subnet(s) when LocalSubnet is not sufficient. Never forward ports 7443 or 3389
from the public Internet.

## Build source

On a Windows machine with the .NET 8 SDK:

```powershell
dotnet restore .\Infinity.Companion.Tests\Infinity.Companion.Tests.csproj
dotnet test .\Infinity.Companion.Tests\Infinity.Companion.Tests.csproj --configuration Release
dotnet build .\Infinity.Companion\Infinity.Companion.csproj --configuration Release
dotnet publish .\Infinity.Companion\Infinity.Companion.csproj --configuration Release -o .\publish
```

The commands are documented but have not been executed in this environment because
the .NET SDK and PowerShell are unavailable here. No build or test pass is claimed.

## Create and use a private local CA

Run PowerShell 7 or later on the Windows PC. Keep the CA PFX offline and protected:

```powershell
.\scripts\Initialize-LocalCa.ps1 -ExecutablePath .\publish\Infinity.Companion.exe -OutputDirectory C:\secure\INFINITY-CA
```

The script creates:
- infinity-local-root-ca.pfx — private signing key; keep offline.
- infinity-local-root-ca.cer — public root certificate; copy to the Windows Companion cert directory.

Issue the Windows server certificate for the PC's numeric private LAN/VPN IP:

```powershell
.\scripts\Issue-ServerCertificate.ps1 -ExecutablePath .\publish\Infinity.Companion.exe -CaPfxPath C:\secure\INFINITY-CA\infinity-local-root-ca.pfx -PrivateHostIp 192.168.1.20
```

Record the printed server leaf SHA-256 fingerprint, then configure appsettings.json
without hand-editing the CA fingerprint:

```powershell
.\scripts\Configure-Companion.ps1 -AppSettingsPath .\publish\appsettings.json -CaCertificatePath C:\ProgramData\INFINITY\certs\infinity-local-root-ca.cer -ServerCertificatePath C:\ProgramData\INFINITY\certs\companion-server.pfx
```

The script validates the root CA constraints and writes the exact DER SHA-256 pin,
server PFX path and protected registry path.

Issue a certificate for an Android CSR exported by INFINITY CONNECT:

```powershell
.\scripts\Issue-AndroidCertificate.ps1 -ExecutablePath .\publish\Infinity.Companion.exe -CaPfxPath C:\secure\INFINITY-CA\infinity-local-root-ca.pfx -CsrPath C:\secure\tablet.csr -DeviceId tablet-device-id
```

The output includes android-client.cer and android-client-chain.der. Import the DER chain
into Android. The Android installer verifies the leaf public key matches its non-exportable
Keystore key and checks the root fingerprint entered by the user.

Approve the exact issued leaf certificate on Windows:

```powershell
.\scripts\Manage-Device.ps1 -Action Approve -DeviceId tablet-device-id -CertificatePath .\issued-device\android-client.cer -ClientCaCertificatePath C:\secure\INFINITY-CA\infinity-local-root-ca.cer
.\scripts\Manage-Device.ps1 -Action List
.\scripts\Manage-Device.ps1 -Action Revoke -DeviceId tablet-device-id
# Explicitly re-enroll a revoked device only after issuing a new certificate
.\scripts\Manage-Device.ps1 -Action ReEnroll -DeviceId tablet-device-id -CertificatePath .\issued-device\android-client.cer -ClientCaCertificatePath C:\secure\INFINITY-CA\infinity-local-root-ca.cer
```

The server checks the certificate chain, root pin and exact leaf fingerprint at TLS
handshake. Administrator registry changes require a Companion service restart.
Device self-revocation is immediate and terminates active sessions.

Obtain the separate Windows RDP certificate fingerprint for the Android RDP pin field:

```powershell
.\scripts\Get-RdpServerCertificate.ps1 -OutputCertificatePath C:\secure\windows-rdp-server.cer
```

Use the printed SHA-256 fingerprint in the RDP certificate field. This is separate from
the Companion HTTPS server pin.

## Restricted service installation

Copy the public CA certificate and server PFX into the configured certificate directory.
Publish and review the service binaries, then run scripts/Install-Companion.ps1 from an
elevated PowerShell 7 session. The installer creates a LocalService Windows service,
sets the server PFX password in its protected service-specific environment (not machine-wide),
applies least-privilege read access to certificates and write access to the registry,
disables inbound allow rules for direct RDP port 3389, and creates a Companion firewall
rule restricted to Private/Domain profiles and the supplied remote-address list
(LocalSubnet by default). It requires Windows Firewall enabled with inbound default Block.
It does not start the service or perform a network check.

## Remaining work before remote desktop can be enabled

- RDP WebSocket data plane, remote session capability grants and per-session loopback-only relay.
- Secure remote display/input pipeline and hard teardown on timeout, revoke or app exit.
- File sandbox automated validation, explicit session capability/consent, scanning policy and audit trail.
- Automated .NET build/test execution and source-only CI verification.
- Security review of local CA key custody, service ACLs, certificate pin rotation and firewall deployment.

This is not production-ready remote access software. Keep remote desktop and file transfer
disabled, do not expose the service to untrusted networks, and do not treat preflight
readiness as proof of a working remote session.
