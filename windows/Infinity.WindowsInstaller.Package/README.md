# INFINITY CONNECT — MSI payload package

This WiX Toolset 5 package creates a per-machine x64 MSI containing the already-published Windows Companion service binaries, administration desktop, and graphical setup preflight wizard.

## Build

Run after the three self-contained publish steps from the repository root:

```powershell
dotnet build .\windows\Infinity.WindowsInstaller.Package\Infinity.WindowsInstaller.Package.wixproj --configuration Release
```

The WiX project reads the three publish directories under `artifacts/` and emits an MSI somewhere under `windows/Infinity.WindowsInstaller.Package/bin/`; CI discovers the generated package recursively so platform-specific output folders are supported.

## Deliberate first-stage boundary

This MSI installs application payload files and a Start Menu shortcut only. It does **not** register or start the Windows service, create certificates, change firewall/network settings, install Tailscale, or approve an Android device. Those privileged provisioning actions remain disabled until the GUI provisioning flow, rollback behavior, and security tests are implemented and reviewed in a later pack.

The MSI is not a claim of end-to-end remote desktop readiness. RDP display/input and file transfer remain default-deny, and cross-network operation still requires a separately validated private VPN.
