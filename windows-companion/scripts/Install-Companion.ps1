[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$ExecutablePath,
    [string]$InstallDirectory = "$env:ProgramFiles\INFINITY\Companion",
    [string]$CertificateDirectory = "$env:ProgramData\INFINITY\certs",
    [string]$RegistryDirectory = "$env:ProgramData\INFINITY\data",
    [string[]]$AllowedRemoteAddress = @("LocalSubnet"),
    [int]$Port = 7443
)
$ErrorActionPreference = "Stop"
$serviceName = "INFINITYWindowsCompanion"
$firewallRule = "INFINITY Windows Companion HTTPS"
$identity = [Security.Principal.WindowsIdentity]::GetCurrent()
$principal = [Security.Principal.WindowsPrincipal]::new($identity)
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { throw "Run installation from an elevated PowerShell session." }
if ($Port -lt 1024 -or $Port -gt 65535) { throw "Port must be between 1024 and 65535." }
if (-not (Test-Path -LiteralPath $ExecutablePath -PathType Leaf)) { throw "ExecutablePath must point to the reviewed published Windows Companion executable." }
if (-not (Test-Path -LiteralPath $CertificateDirectory -PathType Container)) { throw "CertificateDirectory must exist and contain the Companion PFX and trusted CA certificate." }
if (-not (Test-Path -LiteralPath (Join-Path $CertificateDirectory "companion-server.pfx") -PathType Leaf)) { throw "companion-server.pfx is missing from CertificateDirectory." }
if (-not (Test-Path -LiteralPath (Join-Path $CertificateDirectory "infinity-local-root-ca.cer") -PathType Leaf)) { throw "infinity-local-root-ca.cer is missing from CertificateDirectory." }
New-Item -ItemType Directory -Force -Path $InstallDirectory | Out-Null
New-Item -ItemType Directory -Force -Path $RegistryDirectory | Out-Null
$sourceDirectory = Split-Path -Parent (Resolve-Path -LiteralPath $ExecutablePath)
Copy-Item -Path (Join-Path $sourceDirectory "*") -Destination $InstallDirectory -Recurse -Force
$serviceAccount = "NT AUTHORITY\LOCAL SERVICE"
$acl = Get-Acl -LiteralPath $InstallDirectory
$rule = [Security.AccessControl.FileSystemAccessRule]::new($serviceAccount,[Security.AccessControl.FileSystemRights]::ReadAndExecute,[Security.AccessControl.InheritanceFlags]::ContainerInherit -bor [Security.AccessControl.InheritanceFlags]::ObjectInherit,[Security.AccessControl.PropagationFlags]::None,[Security.AccessControl.AccessControlType]::Allow)
$acl.SetAccessRule($rule)
Set-Acl -LiteralPath $InstallDirectory -AclObject $acl
$installedExecutable = Join-Path $InstallDirectory (Split-Path -Leaf $ExecutablePath)
$existing = Get-Service -Name $serviceName -ErrorAction SilentlyContinue
if ($null -ne $existing) {
    Stop-Service -Name $serviceName -Force -ErrorAction SilentlyContinue
    & sc.exe delete $serviceName | Out-Null
    Start-Sleep -Seconds 2
}
$binaryPath = '"' + $installedExecutable + '"'
& sc.exe create $serviceName binPath= $binaryPath start= auto obj= $serviceAccount
if ($LASTEXITCODE -ne 0) { throw "Windows Service Control Manager could not create the Companion service." }

$securePassword = Read-Host "Enter the Windows Companion server PFX password" -AsSecureString
if ($securePassword.Length -lt 16) { throw "Server PFX password must contain at least 16 characters." }
$passwordBstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($securePassword)
try {
    $plainPassword = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($passwordBstr)
    $serviceRegistryPath = "HKLM:\SYSTEM\CurrentControlSet\Services\$serviceName"
    New-ItemProperty -Path $serviceRegistryPath -Name Environment -PropertyType MultiString -Value @("INFINITY_COMPANION_CERT_PASSWORD=$plainPassword") -Force | Out-Null
} finally {
    if ($null -ne $passwordBstr) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($passwordBstr) }
    $plainPassword = $null
}

# Protect the service-specific environment value from standard local users.
$serviceRegistryAcl = Get-Acl -LiteralPath $serviceRegistryPath
$serviceRegistryAcl.SetAccessRuleProtection($true, $false)
foreach ($existingRule in @($serviceRegistryAcl.Access)) {
    $serviceRegistryAcl.RemoveAccessRuleSpecific($existingRule)
}
$systemRegistryRule = [Security.AccessControl.RegistryAccessRule]::new("SYSTEM",[Security.AccessControl.RegistryRights]::FullControl,[Security.AccessControl.InheritanceFlags]::ContainerInherit,[Security.AccessControl.PropagationFlags]::None,[Security.AccessControl.AccessControlType]::Allow)
$adminRegistryRule = [Security.AccessControl.RegistryAccessRule]::new("BUILTIN\Administrators",[Security.AccessControl.RegistryRights]::FullControl,[Security.AccessControl.InheritanceFlags]::ContainerInherit,[Security.AccessControl.PropagationFlags]::None,[Security.AccessControl.AccessControlType]::Allow)
$serviceRegistryAcl.AddAccessRule($systemRegistryRule)
$serviceRegistryAcl.AddAccessRule($adminRegistryRule)
Set-Acl -LiteralPath $serviceRegistryPath -AclObject $serviceRegistryAcl
& sc.exe description $serviceName "INFINITY secure Windows Companion control plane"
& sc.exe sidtype $serviceName unrestricted | Out-Null
& sc.exe failure $serviceName reset= 86400 actions= restart/5000/restart/15000/none/0 | Out-Null
Get-NetFirewallRule -DisplayName $firewallRule -ErrorAction SilentlyContinue | Remove-NetFirewallRule -ErrorAction SilentlyContinue
New-NetFirewallRule -DisplayName $firewallRule -Direction Inbound -Action Allow -Protocol TCP -LocalPort $Port -RemoteAddress $AllowedRemoteAddress -Profile Private,Domain -Program $installedExecutable | Out-Null

# Block direct inbound RDP from every network profile. The Companion relay targets
# 127.0.0.1:3389; no inbound RDP firewall rule is required for loopback traffic.
foreach ($displayName in @("INFINITY block direct RDP TCP", "INFINITY block direct RDP UDP")) {
    Get-NetFirewallRule -DisplayName $displayName -ErrorAction SilentlyContinue |
        Remove-NetFirewallRule -ErrorAction SilentlyContinue
}
New-NetFirewallRule -DisplayName "INFINITY block direct RDP TCP" -Direction Inbound -Action Block -Protocol TCP -LocalPort 3389 -Profile Any | Out-Null
New-NetFirewallRule -DisplayName "INFINITY block direct RDP UDP" -Direction Inbound -Action Block -Protocol UDP -LocalPort 3389 -Profile Any | Out-Null
Write-Output "Service installed: $serviceName"
Write-Output "Executable: $installedExecutable"
Write-Output "Certificate read ACL: $CertificateDirectory"
Write-Output "Registry write ACL: $RegistryDirectory"
Write-Output "Inbound firewall: TCP/$Port restricted to approved LAN/VPN ranges; direct TCP/UDP 3389 blocked."
Write-Warning "The Companion currently grants identity.read only. Do not open this port on Public profiles or forward it from the Internet."
Write-Warning "Verify certificate and registry ACLs before starting the service. No service start or network connection was performed by this script."
