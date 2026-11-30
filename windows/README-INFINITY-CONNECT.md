# INFINITY CONNECT — Windows Companion

## Windows components

- Windows Service Control Manager host with controlled startup and graceful shutdown.
- WPF administrative console: service status/start/stop, device inventory, certificate approval, block, re-enable and terminal revocation.
- TLS 1.3 with mandatory client-certificate authentication.
- Local-console enrollment CA, CSR issuance, explicit device approval and certificate revocation.
- Machine authorization registry with SYSTEM/Administrators write ACLs.
- Short-lived in-memory sessions bound to an approved client certificate and explicit capabilities.
- Administrator-controlled, default-deny remote capability policy.
- RDP WebSocket tunnel upstream fixed to 127.0.0.1:3389.
- Managed file-transfer store with per-device ownership, size/hash validation and authenticated endpoints.
- Active operation leases cancelled on session/device revocation and expiry.
- Persistent bounded audit trail without bearer tokens, private keys, screen content or file contents.

These are source-level capabilities, not proof of physical interoperability or production readiness. The actual Samsung tablet ↔ Windows PC test matrix remains a release gate. Keep remote desktop and file transfer disabled until the exact Android/Windows SHAs pass physical validation.

## Build and test

Run from the repository root on Windows with .NET 8 SDK:

```powershell
dotnet test .\windows\Infinity.WindowsCompanion.Tests\Infinity.WindowsCompanion.Tests.csproj --configuration Release
dotnet publish .\windows\Infinity.WindowsCompanion\Infinity.WindowsCompanion.csproj --configuration Release --runtime win-x64 --self-contained true --output .\artifacts\infinity-windows-companion
dotnet publish .\windows\Infinity.WindowsCompanion.Desktop\Infinity.WindowsCompanion.Desktop.csproj --configuration Release --runtime win-x64 --self-contained true --output .\artifacts\infinity-windows-companion-desktop
dotnet publish .\windows\Infinity.WindowsInstaller\Infinity.WindowsInstaller.csproj --configuration Release --runtime win-x64 --self-contained true --output .\artifacts\infinity-windows-installer
dotnet build .\windows\Infinity.WindowsInstaller.Package\Infinity.WindowsInstaller.Package.wixproj --configuration Release
```

## MSI payload installer — first stage

The WiX Toolset 5 package `INFINITY-CONNECT-MSI-PAYLOAD-x64` installs the self-contained Windows Companion, administration desktop, graphical setup preflight wizard, and a Start Menu shortcut. It is a real Windows Installer package, but this first stage deliberately installs files only.

It does **not** yet register or start the Windows service, create or import certificates, change firewall/network settings, install Tailscale, or approve an Android device. Those privileged actions remain disabled until the graphical provisioning flow, rollback behavior, and security tests are implemented and reviewed in a later pack.

## Existing manual service deployment — advanced/testing only

The legacy scripts remain available for controlled engineering tests, not as the intended consumer installation experience. They require elevated PowerShell and must not be presented as the simplified installation route.

## Security boundary and remaining acceptance

- The current service host still uses LocalSystem; a dedicated virtual service identity is a hardening follow-up before broad production deployment.
- Local administrators and SYSTEM remain trusted principals. Keep the Windows host patched and limit local administrator access.
- Sessions are in-memory and intentionally not restored after service restart. Android must re-authenticate the pinned Windows identity and create a fresh session after restart.
- Remote display/input/file transfer remain default-deny.
- The legacy service script defaults its inbound firewall scope to the Tailscale IPv4 CGNAT range `100.64.0.0/10`, not `LocalSubnet`; this is necessary for a tablet and PC on different physical networks. Override the scope only for a deliberately reviewed private network. Do not expose TCP/3389 or a public Companion bind address.
- Cross-network access requires a separately validated private VPN; do not expose TCP/3389 or a public Companion bind address.
- The Galaxy Tab S7 FE LTE ↔ Windows 10 Pro physical acceptance test remains mandatory before release.
