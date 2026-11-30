# INFINITY CONNECT — Simplified Setup and One-Tap Connection V1

Status: implementation contract / acceptance plan. This document does not claim that the installer, Tailscale provisioning, discovery, or physical connection is already implemented.

## Product requirement

A normal user must never need to open PowerShell, Command Prompt, Windows Terminal, type a command, copy an IP address, or enter a port to install, pair, reconnect, or disconnect INFINITY CONNECT.

The only expected user actions are:

- First use: install the Windows Companion with a graphical installer, install/open the Android app, scan one QR code, and approve the tablet on Windows.
- Later use: open INFINITY CONNECT and press **Conectar a mi PC**.
- End a session: press **Desconectar**.
- Optional: enable automatic reconnection or revoke a tablet from a graphical device-management screen.

An administrator consent prompt (UAC) and a Tailscale sign-in/authorization screen may appear during first-time setup. These are legitimate OS/network trust boundaries and must not be bypassed or hidden.

## Simplified Android experience

The default screen has one paired-PC card with:

- Friendly PC name and stable Companion device ID (shortened for display).
- A truthful state: PC reconocida / Buscando / Disponible / PC apagada o sin red / Conectando / Conectada.
- Primary action **Conectar a mi PC**.
- **Desconectar** only while a session is active.
- Optional automatic reconnect toggle, disabled by default until physical acceptance tests pass.
- Secondary entry to **Modo avanzado** and **Administrar dispositivos**.

The normal screen must not show editable host, port, certificate pin, VPN address, RDP username, or low-level transport fields. Those belong in Advanced Mode and first-run diagnostics only. The saved PC identity must come from the verified QR enrollment record, not from an untrusted LAN broadcast.

## Windows graphical installer requirements

Deliver a signed, versioned Windows installer (x64 first; ARM64 only if a supported Windows ARM target is explicitly tested) that:

1. Detects Windows edition, architecture, .NET/runtime prerequisites, existing Companion installation, and pending reboot conditions.
2. Shows a human-readable setup wizard with progress, cancellation, clear errors, and a final health summary.
3. Installs the Windows Companion service and desktop administration UI.
4. Creates/provisions the server identity and enrollment CA locally with private keys protected by Windows certificate storage/ACLs. Never asks the user to export private keys or paste secrets into a terminal.
5. Installs or detects the official Tailscale client. If the PC is not authenticated to the user's tailnet, open the official graphical sign-in/authorization flow and wait for the user to complete it.
6. Discovers the assigned Tailscale interface/address programmatically. Never assume an IP address or ask the user to type one in Simplified Mode.
7. Configures the Companion listener and firewall only for the selected private Tailscale interface/address and Companion port. Do not create router forwarding or public firewall rules.
8. Keeps Windows RDP bound to 127.0.0.1:3389; never expose TCP 3389 to LAN or Internet as part of this setup.
9. Starts the service, verifies service health, TLS identity, tailnet reachability, and local RDP availability, then displays the QR for the Android tablet.
10. Supports repair, upgrade, and uninstall with explicit preservation/deletion choices for trusted devices, CA material, and audit data.

PowerShell may be used internally by a signed installer/helper only if unavoidable, with no visible console and no command entry by the user. Prefer native Windows APIs and service/installer APIs. No connection operation may depend on PowerShell being opened manually.

## Secure first pairing

- Windows generates a short-lived signed challenge QR containing only the Companion identity, enrollment challenge, and CA public certificate/fingerprint.
- Android verifies the signature and CA fingerprint before creating a non-exportable Android Keystore key and proof-of-possession request.
- Windows verifies the request, challenge expiry, proof-of-possession, and replay state; shows a local approval prompt with tablet identity and fingerprint.
- Only explicit local approval issues and activates the client certificate.
- The resulting Android profile stores the verified PC identity, certificate, private-key alias, server trust pin, and stable Companion ID securely.
- QR data must not be treated as a source of trusted VPN endpoint or TLS hostname unless those values are cryptographically covered and independently validated.

## One-tap reconnection and device recognition

On app launch, Android loads the verified paired-PC record and checks the private transport without asking for endpoint data:

1. Confirm the Android device certificate/key is present and not revoked locally.
2. Confirm Tailscale is installed, authenticated, and connected (via supported Android integration/status API; never scrape UI or require shell commands).
3. Resolve the paired Windows Companion through a stable, authenticated identity-to-tailnet endpoint mapping. Do not rely on unauthenticated UDP discovery or a hard-coded IP.
4. Probe TLS 1.3 with mutual certificate authentication and validate the expected Companion device ID plus pinned server identity.
5. Report availability honestly. A failed probe must not be displayed as a recognized/online PC.
6. On tap, request explicit remote-session consent, establish a short-lived authorized session, then open the localhost-only RDP relay and native FreeRDP display.
7. Reconnect only for transient network/service failures, with bounded backoff and no retry after user cancellation, certificate errors, revocation, or policy denial.
8. On disconnect, close the RDP relay, WebSocket, session, and input state. Revocation must invalidate active sessions and future handshakes.

## Advanced Mode

Advanced Mode may expose endpoint diagnostics, manual VPN selection, certificate details, and connection logs. It is secondary and must not be required for standard setup or reconnection. It must never provide a control to expose public RDP/3389.

## Required validation gates

Do not mark this feature complete or publish a general-use APK until all applicable gates pass:

- Automated Windows Companion tests and Android unit/instrumentation tests.
- Installer clean-install, upgrade, repair, cancellation, rollback, and uninstall tests on Windows 10 Pro and Windows 11 Pro.
- Tailscale first-login and already-authenticated flows using official supported clients.
- Tablet on LTE and PC on a different Internet connection; no shared LAN assumption.
- Wrong CA, wrong server pin, wrong Companion ID, expired QR, replayed request, unpaired tablet, blocked/revoked tablet, and expired session all fail closed.
- Network scan confirms no public TCP/3389 exposure; Windows RDP remains localhost-only.
- Actual Samsung Galaxy Tab S7 FE LTE ↔ Windows 10 Pro test: scan QR, approve, close/reopen app, one-tap connect, display/input, disconnect, reconnect, and revoke.
- Capture exact commit SHA, workflow run, test totals, artifact names/hashes, and physical-test outcome. A successful compile is not proof of physical interoperability.

## Current known gaps at time of writing

- The current Windows service installer is a PowerShell script requiring an elevated PowerShell 7.4 session and manual bind address, PFX path/password, and device GUID. This fails the simplified setup requirement.
- The current WPF Companion console exposes QR generation and device administration, but it is not yet a first-run installer wizard and does not enforce automatic Tailscale provisioning/discovery.
- The Android Connect panel still contains manually editable PC profiles (host/port) and is not yet a one-tap paired-PC home screen.
- The repository documentation currently describes manual endpoint/certificate setup. That must be replaced only after the graphical flow is implemented and validated.
- QR enrollment source exists, but a physical QR pairing and remote desktop acceptance test has not yet been completed.

## Implementation order

1. Windows installer/bootstrapper and graphical first-run setup, retaining the current secure service and default-deny policy.
2. Official Tailscale installation/authentication handoff and private-interface discovery, with no user-entered IP/port in Simplified Mode.
3. Android verified paired-PC profile and truthful online/offline recognition.
4. One-tap session creation, disconnect, bounded reconnect, and device revocation UI.
5. End-to-end security tests and physical acceptance on the target tablet and Windows PC.
