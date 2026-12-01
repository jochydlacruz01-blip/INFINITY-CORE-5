# INFINITY CONNECT — Windows host and Companion setup

## Compatibility

The supported host is Windows 10/11 Pro, Enterprise or Education. Windows Home cannot host Microsoft's built-in RDP sessions. The INFINITY Companion is a separate .NET 8 Windows service; it does not replace the Windows RDP host.

## 1. Prepare the built-in RDP host

Run `tools/windows/Prepare-InfinityRdpHost.ps1` from an elevated Windows PowerShell 5.1 console on a trusted private LAN. The script:
- rejects Windows Home and unsupported Windows editions;
- requires an existing Private network profile and does not silently change it;
- enables RDP and Network Level Authentication (NLA);
- enables only built-in Remote Desktop firewall rules on the Private profile and restricts them to `LocalSubnet`;
- does not create broad firewall rules, configure router forwarding or expose TCP 3389 to the Internet.

Use `-WhatIf` first. To turn RDP back off, run `tools/windows/Disable-InfinityRdpHost.ps1` elevated.

## 2. Configure the Windows Companion

The Companion listens on a deliberately selected private LAN/VPN interface. The main API defaults to TCP 7443 and requires mTLS; the isolated server-auth-only enrollment listener uses the next port (TCP 7444 by default) and is restricted to signed enrollment submissions. It requires:
- `INFINITY_BIND_ADDRESS`: the PC's private/VPN interface IP; public addresses are rejected;
- `INFINITY_PORT`: optional, defaults to 7443;
- `INFINITY_DEVICE_ID`: a stable non-empty GUID for this PC;
- `INFINITY_SERVER_CERTIFICATE_PFX`: path to a server-authentication PFX;
- `INFINITY_SERVER_CERTIFICATE_PASSWORD`: PFX password.

The PFX must be current, contain a private key and meet the Companion server-certificate policy. Do not put the PFX password in source control, scripts, command-line arguments, chat, or ordinary configuration files. Protect the PFX and the mechanism that supplies its password with Windows ACLs restricted to the service identity and local administrators. The repository does not yet provide a production installer or a hardened secret-provisioning UI; service installation and secret storage remain operator-controlled deployment steps.

**Android trust requirement:** the server certificate chain must terminate at a CA trusted by the Android system trust store, and its Subject Alternative Name must match the exact host entered in INFINITY CONNECT. Android performs normal PKIX and hostname validation in addition to the SHA-256 pin; the pin does not bypass either check. For VPN access, prefer a private-DNS FQDN covered by the certificate. If the app connects to an IP literal, the certificate must contain that exact IP address as an IP SAN. A self-signed or otherwise Android-untrusted server certificate will be rejected by the current client.

Build/test/publish the Windows Companion from GitHub Actions artifact `INFINITY-WINDOWS-COMPANION-win-x64`. The current workflow runs .NET tests and publishes the Windows x64 Companion; it does not generate an Android APK. Install the published files as a Windows service using an administrator-approved deployment procedure. The service name is `INFINITY Windows Companion`.

## 3. Enroll the Android tablet

Run the Companion's local certificate-authority commands from an elevated Windows console:
1. `Infinity.WindowsCompanion.exe --initialize-enrollment-ca` — initialize the local enrollment CA and record the printed CA SHA-256 pin.
2. `Infinity.WindowsCompanion.exe --server-cert-sha256` — record the server certificate pin and Companion device ID.
3. In Android, scan the signed QR V2 shown by Windows; it contains the signed MagicDNS locator, main port, server-certificate pin and CA pin.
4. Android creates its P-256 key in Android Keystore, signs the CSR proof-of-possession and sends the bounded request to the isolated HTTPS enrollment listener on port `INFINITY_PORT + 1`.
5. The request appears in the Windows Companion local pending queue. Review and approve or reject it only from the local Windows console; no remote approval endpoint exists.
6. After local approval, Android checks the request state and downloads the public certificate chain. The private key never leaves Android Keystore.
7. Android validates the chain against the QR-pinned CA, checks EKU/key usage and confirms the leaf public key matches its non-exportable key, then installs it.
8. Android connects to the main API on the signed primary port and verifies the Windows identity over TLS 1.3 mTLS. The offline `.infpair` export/import flow remains available as a fallback.

To revoke a device, run `--revoke-client-cert <SHA256>` from the elevated local console. The Companion rechecks authorization and revokes the device's active sessions.

## 4. Remote desktop and file transfer policy

The RDP tunnel does not accept an arbitrary destination. Windows Companion forwards only to `127.0.0.1:3389`, and Android binds its local FreeRDP relay only to `127.0.0.1`. TCP 3389 must never be published to the public Internet.

Remote desktop requires both Windows environment variables:
- `INFINITY_ENABLE_REMOTE_DISPLAY=true`
- `INFINITY_ENABLE_REMOTE_INPUT=true`

File transfer is independently controlled by:
- `INFINITY_ENABLE_FILE_TRANSFER=true`

All are disabled unless explicitly set to the literal value `true`. Changing them requires restarting the Companion. Android also has hard-coded feature gates for remote desktop and file transfer; both remain false until the physical interoperability/security checklist passes. Do not enable either side before the tests are complete.

File transfer is limited to 50 MiB per file and a bounded per-device storage quota. Files are stored in the Companion-managed `ProgramData\INFINITY\WindowsCompanion\Transfers` area, not written to arbitrary Windows folders. The transfer root and per-device folders use protected NTFS ACLs limited to SYSTEM, Administrators and the service identity; broad Users/Everyone access is not granted. Android uses SAF for user-selected source and destination documents.

## 5. Network model

- Same LAN: use the PC's private interface address.
- Different networks: use a separately configured private VPN/overlay and use the VPN address.
- Recommended low-operations option: Tailscale on both Windows and Android, signed into the same private tailnet. It attempts direct WireGuard connectivity and falls back to encrypted DERP relay when NAT prevents direct connectivity; relays forward encrypted packets and cannot read remote desktop traffic.
- The Android endpoint policy accepts private LAN/VPN IP addresses and signed Tailscale MagicDNS `.ts.net` names only when DNS resolves exclusively to Tailscale IPv4 `100.64.0.0/10` or Tailscale IPv6 `fd7a:115c:a1e0::/48`. TLS still requires normal Android PKIX/hostname validation and the QR-signed leaf-certificate SHA-256 pin.
- Bind `INFINITY Windows Companion` to the PC's Tailscale interface address. The install script creates two separate inbound rules for the main mTLS API (`INFINITY_PORT`) and the isolated enrollment listener (`INFINITY_PORT + 1`), both scoped to the same local interface and remote tailnet range. Restrict the remote scope to the tablet's tailnet address where possible.
- Keep RDP reachable only through the Companion's loopback connection to `127.0.0.1:3389`. Do not add a public RDP rule.
- Never configure router port forwarding or UPnP for TCP 3389 or the Companion endpoint.
- Do not bind the Companion to a public interface.

## 6. Required physical validation

Before enabling the Android feature gates, test on the actual Samsung tablet and Windows PC:
1. CSR creation, certificate installation and Android Keystore private-key use.
2. TLS 1.3 mTLS handshake, server pin, hostname and expected device ID.
3. Wrong/expired/revoked client certificate rejection.
4. RDP NLA login and exact RDP certificate SHA-256 pin.
5. Live screen frames, orientation/resolution changes and memory limits.
6. Keyboard hardware events, Unicode text, mouse click/drag and release on disconnect.
7. Session expiry, explicit revocation and certificate revocation during an active tunnel.
8. Bidirectional file transfer, SHA-256, interrupted transfers, quotas and per-device isolation.
9. Same-LAN and VPN operation without public TCP 3389 exposure.

A green CI workflow or successful TCP probe does not prove a working remote desktop session. Until the physical checklist passes, the remote desktop and file-transfer UI remains blocked by design.
