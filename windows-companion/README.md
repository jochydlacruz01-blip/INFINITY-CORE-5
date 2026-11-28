# INFINITY Windows Companion — source milestone

Windows-side control plane for PROJECT INFINITY CONNECT. This .NET 8 Windows service
is separate from the Android client. This milestone is source code only, not a production
remote desktop release.

## Security contract

- HTTPS with TLS 1.3 and mandatory mutual TLS.
- Server PFX password is read from INFINITY_COMPANION_CERT_PASSWORD; never store it in source.
- Client certificates must chain to the configured SHA-256-pinned root CA, be valid,
  use EC P-256, permit Digital Signature and TLS Client Authentication, and match an
  exact certificate SHA-256 fingerprint explicitly approved by the administrator.
  Matching a CN alone is never sufficient.
- Device approvals and revocations are persisted in a versioned JSON registry.
  Self-revocation immediately removes the device and all its live sessions.
- Sessions use random 256-bit bearer tokens, constant-time token comparison, a 15-minute
  lifetime, monotonic activity heartbeats and fail-closed in-memory state.
- Listener defaults to TCP 7443. Restrict firewall access to Private/Domain profiles and
  the approved LAN/VPN address ranges. Never expose TCP 3389 or this service to the Internet.
- Responses use Cache-Control: no-store.
- The Android client has separate remote desktop and file-transfer feature gates; keep
  them disabled until the Windows data plane and authorized physical acceptance are complete.

## Current API

| Endpoint | Behavior |
| --- | --- |
| GET /v1/identity | Authenticated Companion identity; identity.read only |
| GET /v1/device/self | Authenticated device certificate status |
| DELETE /v1/device/self | Revokes the current device and terminates its sessions |
| GET /v1/host/rdp-preflight | Authenticated Windows edition, RDP, NLA and loopback-listener diagnostics |
| POST /v1/sessions | Explicit-consent identity-only session |
| POST /v1/sessions/{id}/heartbeat | Renews only with fresh sequence and user activity |
| DELETE /v1/sessions/{id} | Revokes the caller session |
| GET /v1/tunnel/rdp | Deliberately returns 503; relay is not enabled |
| /v1/files | Deliberately returns 503; file transfer is not enabled |

Windows Home is reported as unsupported for hosting RDP. The host preflight is diagnostic
only; it does not enable RDP or accept remote control.

## Configuration

Copy appsettings.json to the protected deployment directory and set:

1. ServerCertificatePath: PFX with server-auth EKU and private key.
2. ClientCaCertificatePath: DER-encoded trusted root CA certificate.
3. ClientCaSha256: SHA-256 fingerprint of that CA certificate DER bytes.
4. DeviceRegistryPath: protected persistent device registry path.
5. INFINITY_COMPANION_CERT_PASSWORD in the protected machine/service environment.

The sample configuration contains placeholders and an empty registry. It accepts no
Android device until the CA issues a client certificate and an administrator approves
that exact certificate fingerprint.

## Android certificate issuance and approval

The Android app creates a non-exportable P-256 key and exports a signed PKCS#10 CSR.
The Windows CA must use an AD CS certificate template configured for:
- ECDSA P-256 subject public keys and SHA-256 signatures.
- TLS Client Authentication EKU.
- Digital Signature key usage.
- Subject supplied in the request, with administrator-controlled issuance.
- No private-key archival.

Run PowerShell 7 or later from a secured Windows administration workstation:

```powershell
# Issue a certificate and export the bounded leaf-to-root DER chain for Android.
.\scripts\Issue-AndroidCertificate.ps1 -CsrPath C:\secure\tablet.csr -CaConfig "CAHOST\\CA-NAME" -TrustedRootCaPath C:\secure\infinity-client-ca.cer

# Inspect the persistent registry.
.\scripts\Manage-Device.ps1 -Action List

# Approve the exact certificate fingerprint after confirming the device ID.
.\scripts\Manage-Device.ps1 -Action Approve -DeviceId tablet-device-id -CertificatePath .\issued-device\android-client.cer -ClientCaCertificatePath C:\secure\infinity-client-ca.cer

# Revoke a device.
.\scripts\Manage-Device.ps1 -Action Revoke -DeviceId tablet-device-id
```

Import android-client-chain.der into the Android app. The app verifies the leaf public key
matches its non-exportable Keystore key and verifies the chain against the independently
entered CA fingerprint. The administrator script independently validates the issued
certificate and chain before pinning its leaf fingerprint. Administrator registry changes
require a Companion service restart; device self-revocation is immediate.

## Build, tests and service installation

On a Windows machine with the .NET 8 SDK:

```powershell
dotnet restore .\Infinity.Companion.Tests\Infinity.Companion.Tests.csproj
dotnet test .\Infinity.Companion.Tests\Infinity.Companion.Tests.csproj --configuration Release
dotnet build .\Infinity.Companion\Infinity.Companion.csproj --configuration Release
```

These commands are documented but have not been executed in this environment because
the .NET SDK and PowerShell are unavailable here. No test pass or build success is claimed.

Publish and review the Windows service binaries, then run scripts/Install-Companion.ps1
from elevated PowerShell 7. It creates the LocalService service and a firewall rule
restricted to Private/Domain profiles and the supplied remote-address list (LocalSubnet
by default). Grant the service identity read access to the PFX, CA certificate and
registry directory. The installer does not start the service or perform a network check.

## Remaining work before remote desktop can be enabled

- Automated certificate renewal. The CA must publish reachable CRLs/OCSP endpoints; the Companion performs online chain revocation checking and fails closed if status cannot be established.
- RDP WebSocket data plane, session capability grants and per-session loopback-only relay.
- Secure remote display/input pipeline and hard teardown on timeout, revoke or app exit.
- Sandboxed file transfer, quotas, scanning policy and audit trail.
- Automated .NET build/test execution and source-only CI verification.
- Security review of service ACLs, certificate lifecycle and Windows firewall deployment.

This is not production-ready remote access software. Keep remote desktop and file transfer
disabled, do not expose the service to untrusted networks, and do not treat preflight
readiness as proof of a working remote session.
