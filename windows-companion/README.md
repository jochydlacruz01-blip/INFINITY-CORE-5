# INFINITY Windows Companion — source milestone

This project is the Windows-side control-plane foundation for PROJECT INFINITY CONNECT.
It is a Windows .NET 8 service and is intentionally kept separate from the Android app.

## Security contract

- HTTPS only, TLS 1.3 only, and mutual TLS is mandatory.
- The server certificate is loaded from a PFX whose password is supplied through
  `INFINITY_COMPANION_CERT_PASSWORD`; do not put the password in source control.
- Client certificates must chain to the configured, SHA-256-pinned CA, be currently
  valid, carry the TLS Client Authentication EKU, and have a CN and exact certificate SHA-256 fingerprint explicitly approved in the
  persistent device registry. A matching CN alone is never sufficient.
- The service binds its listener to the Windows host interfaces on port 7443 by default.
  Restrict inbound firewall access to the private LAN/VPN interface and authorized
  client address ranges. Never publish TCP 3389 or this service directly to the Internet.
- Session bearer tokens are random 256-bit values, returned once, compared in
  constant time, and expire after 15 minutes. Session state is memory-only: service
  restart invalidates all outstanding tokens (fail closed).
- Device approvals and revocations are stored in a versioned JSON registry. The
  administrator tool validates certificate CN, validity, client-auth EKU and CA chain
  before recording the exact certificate fingerprint. Device self-revocation immediately
  removes every active session for that device.
- Heartbeats require monotonically increasing sequence numbers and an explicit
  user-activity signal.
- Responses are marked `Cache-Control: no-store`.

## Implemented API in this milestone

| Endpoint | Behavior |
| --- | --- |
| `GET /v1/identity` | Returns the authenticated Windows Companion identity and `identity.read` only |
| `GET /v1/device/self` | Returns the authenticated certificate/device status |
| `POST /v1/sessions` | Creates a 15-minute identity-only session after explicit consent |
| `POST /v1/sessions/{id}/heartbeat` | Renews a session only for a fresh sequence and active user |
| `DELETE /v1/sessions/{id}` | Revokes the caller's session |
| `GET /v1/tunnel/rdp` | Deliberately returns 503; RDP relay is not enabled |
| `/v1/files` | Deliberately returns 503; file transfer is not enabled |

Remote display, remote input, file transfer, and the WebSocket RDP relay are deliberately
not granted by this milestone. The Android client also has independent feature gates.
Do not change those gates to true until Windows-side authorization, tunnel lifecycle,
certificate revocation, file sandboxing (if enabled), and the separately authorized
physical interoperability/security acceptance have been completed.

## Configuration

Copy `appsettings.json` to the deployment directory and set:

1. `ServerCertificatePath`: a PFX with a server-auth certificate and private key.
2. `ClientCaCertificatePath`: the exact CA certificate used to issue Android client certificates.
3. `ClientCaSha256`: SHA-256 fingerprint of that CA certificate's DER bytes.
4. `AllowedDeviceIds`: explicit Android identity CN values approved by the Windows administrator.
5. Set `INFINITY_COMPANION_CERT_PASSWORD` in the service account's protected environment.

The sample configuration contains placeholders and an empty allowlist. It will not accept
any Android device until an administrator provisions certificates and explicitly approves
a device ID. The CSR issuance/revocation administration workflow is not part of this
initial source milestone and must be completed before deployment.

## Build and service installation

Build source only from a Windows machine with the .NET 8 SDK:

```powershell
dotnet restore .\Infinity.Companion.csproj
dotnet build .\Infinity.Companion.csproj --configuration Release --no-restore
```

No APK, Android package, installer, or signed release artifact is produced by this project.
For service installation, publish/deploy the reviewed service binaries to a protected
Program Files directory, grant read access to the service identity for certificate files,
set the password in a protected service environment, and install the executable with
Windows Service Control Manager. Do not run the service under an administrator account
unless a reviewed operational requirement demands it.

## Not yet complete

- Administrator-mediated CSR issuance, device approval, certificate renewal and revocation.
- Persistent, audited device registry and revocation checking (CRL/OCSP).
- Windows RDP relay/WebSocket data plane and per-session loopback-only RDP connection.
- Remote display/input capability authorization and hard session teardown.
- Sandboxed file transfer, quotas, malware scanning policy and audit trail.
- Automated .NET unit tests and source-only CI verification.

This is a source foundation, not a production-ready remote access server. Do not expose it
to untrusted networks or enable the Android remote-desktop feature gate based on this
milestone alone.

## Device administration

Run PowerShell 7 or later as Administrator:

```powershell
.\scripts\Manage-Device.ps1 -Action List
.\scripts\Manage-Device.ps1 -Action Approve -DeviceId tablet-device-id -CertificatePath C:\secure\tablet-client.cer -ClientCaCertificatePath C:\secure\infinity-client-ca.cer
.\scripts\Manage-Device.ps1 -Action Revoke -DeviceId tablet-device-id
```

Approval records the exact certificate SHA-256 fingerprint. The server checks both the
CA chain and approved fingerprint during TLS client-certificate validation. After an
administrator-side registry change, restart the Companion service to load the updated
registry. Device self-revocation is immediate and terminates all sessions.

## Restricted service installation

Publish and review the service binaries on Windows, then run
scripts/Install-Companion.ps1 from an elevated PowerShell 7 session. The installer
creates a LocalService Windows service and a firewall rule restricted to Private/Domain
profiles and the supplied remote-address list (LocalSubnet by default). Grant the service
identity read access to the certificate and registry directories. Do not add a Public
profile rule, router port-forward, or Internet exposure.