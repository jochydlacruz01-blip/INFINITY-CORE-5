[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$ExecutablePath,
    [string]$InstallDirectory = "$env:ProgramFiles\INFINITY\Companion",
    [string]$CertificateDirectory = "$env:ProgramData\INFINITY\certs",
    [string]$RegistryDirectory = "$env:ProgramData\INFINITY\data",
    [string]$StorageDirectory = "$env:ProgramData\INFINITY\files",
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
if ($AllowedRemoteAddress -contains "Any" -or $AllowedRemoteAddress -contains "0.0.0.0/0" -or $AllowedRemoteAddress -contains "::/0") {
    throw "Companion firewall scope cannot be Any or a public all-address range. Specify exact LAN/VPN subnets."
}
$firewallProfiles = Get-NetFirewallProfile -Profile Domain,Private,Public
if ($firewallProfiles | Where-Object { -not $_.Enabled -or $_.DefaultInboundAction -ne "Block" }) {
    throw "Windows Firewall must be enabled with DefaultInboundAction=Block on Domain, Private and Public profiles."
}
if (-not (Test-Path -LiteralPath $ExecutablePath -PathType Leaf)) { throw "ExecutablePath must point to the reviewed published Windows Companion executable." }
if (-not (Test-Path -LiteralPath $CertificateDirectory -PathType Container)) { throw "CertificateDirectory must exist and contain the Companion PFX and trusted CA certificate." }
if (-not (Test-Path -LiteralPath (Join-Path $CertificateDirectory "companion-server.pfx") -PathType Leaf)) { throw "companion-server.pfx is missing from CertificateDirectory." }
if (-not (Test-Path -LiteralPath (Join-Path $CertificateDirectory "infinity-local-root-ca.cer") -PathType Leaf)) { throw "infinity-local-root-ca.cer is missing from CertificateDirectory." }
New-Item -ItemType Directory -Force -Path $InstallDirectory | Out-Null
New-Item -ItemType Directory -Force -Path $RegistryDirectory | Out-Null
New-Item -ItemType Directory -Force -Path $StorageDirectory | Out-Null
$storageAttributes = [IO.File]::GetAttributes((Resolve-Path -LiteralPath $StorageDirectory).Path)
if (($storageAttributes -band [IO.FileAttributes]::ReparsePoint) -ne 0) {
    throw "StorageDirectory cannot be a symbolic link or reparse point."
}
$sourceDirectory = Split-Path -Parent (Resolve-Path -LiteralPath $ExecutablePath)
Copy-Item -Path (Join-Path $sourceDirectory "*") -Destination $InstallDirectory -Recurse -Force
$serviceAccount = "NT AUTHORITY\LOCAL SERVICE"
$acl = Get-Acl -LiteralPath $InstallDirectory
$rule = [Security.AccessControl.FileSystemAccessRule]::new($serviceAccount,[Security.AccessControl.FileSystemRights]::ReadAndExecute,[Security.AccessControl.InheritanceFlags]::ContainerInherit -bor [Security.AccessControl.InheritanceFlags]::ObjectInherit,[Security.AccessControl.PropagationFlags]::None,[Security.AccessControl.AccessControlType]::Allow)
$acl.SetAccessRule($rule)
Set-Acl -LiteralPath $InstallDirectory -AclObject $acl

$certificateAcl = Get-Acl -LiteralPath $CertificateDirectory
$certificateReadRule = [Security.AccessControl.FileSystemAccessRule]::new($serviceAccount,[Security.AccessControl.FileSystemRights]::ReadAndExecute,[Security.AccessControl.InheritanceFlags]::ContainerInherit -bor [Security.AccessControl.InheritanceFlags]::ObjectInherit,[Security.AccessControl.PropagationFlags]::None,[Security.AccessControl.AccessControlType]::Allow)
$certificateAcl.SetAccessRule($certificateReadRule)
Set-Acl -LiteralPath $CertificateDirectory -AclObject $certificateAcl

$registryAcl = Get-Acl -LiteralPath $RegistryDirectory
$registryWriteRule = [Security.AccessControl.FileSystemAccessRule]::new($serviceAccount,[Security.AccessControl.FileSystemRights]::Modify,[Security.AccessControl.InheritanceFlags]::ContainerInherit -bor [Security.AccessControl.InheritanceFlags]::ObjectInherit,[Security.AccessControl.PropagationFlags]::None,[Security.AccessControl.AccessControlType]::Allow)
$registryAcl.SetAccessRule($registryWriteRule)
Set-Acl -LiteralPath $RegistryDirectory -AclObject $registryAcl

# File payloads are private to the service, SYSTEM and local administrators.
$storageAcl = Get-Acl -LiteralPath $StorageDirectory
$storageAcl.SetAccessRuleProtection($true, $false)
foreach ($existingRule in @($storageAcl.Access)) {
    $storageAcl.RemoveAccessRuleSpecific($existingRule)
}
$storageInheritance = [Security.AccessControl.InheritanceFlags]::ContainerInherit -bor [Security.AccessControl.InheritanceFlags]::ObjectInherit
$storageSystemRule = [Security.AccessControl.FileSystemAccessRule]::new("SYSTEM",[Security.AccessControl.FileSystemRights]::FullControl,$storageInheritance,[Security.AccessControl.PropagationFlags]::None,[Security.AccessControl.AccessControlType]::Allow)
$storageAdminRule = [Security.AccessControl.FileSystemAccessRule]::new("BUILTIN\Administrators",[Security.AccessControl.FileSystemRights]::FullControl,$storageInheritance,[Security.AccessControl.PropagationFlags]::None,[Security.AccessControl.AccessControlType]::Allow)
$storageServiceRule = [Security.AccessControl.FileSystemAccessRule]::new($serviceAccount,[Security.AccessControl.FileSystemRights]::Modify,$storageInheritance,[Security.AccessControl.PropagationFlags]::None,[Security.AccessControl.AccessControlType]::Allow)
$storageAcl.AddAccessRule($storageSystemRule)
$storageAcl.AddAccessRule($storageAdminRule)
$storageAcl.AddAccessRule($storageServiceRule)
Set-Acl -LiteralPath $StorageDirectory -AclObject $storageAcl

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

# Remove inbound allow rules for direct RDP. The Companion service itself connects only
# to 127.0.0.1:3389; do not create a network-facing allow rule for that port.
function Test-LocalPortIncludesRdp([object]$LocalPortValue) {
    foreach ($value in @($LocalPortValue)) {
        foreach ($token in ("$value" -split ",")) {
            $candidate = $token.Trim()
            if ($candidate -in @("Any", "*", "3389")) { return $true }
            if ($candidate -match '^(\d+)-(\d+)

Write-Output "Service installed: $serviceName"
Write-Output "Executable: $installedExecutable"
Write-Output "Certificate read ACL: $CertificateDirectory"
Write-Output "Registry write ACL: $RegistryDirectory"
Write-Output "Private file storage ACL: $StorageDirectory (LocalService Modify; SYSTEM/Administrators FullControl)"
Write-Output "Inbound firewall: TCP/$Port restricted to approved LAN/VPN ranges; inbound allow rules for TCP/UDP 3389 disabled."
Write-Warning "The Companion currently grants identity.read only. Do not open this port on Public profiles or forward it from the Internet."
Write-Warning "Verify certificate and registry ACLs before starting the service. No service start or network connection was performed by this script."
) {
                $first = [int]$Matches[1]
                $last = [int]$Matches[2]
                if ($first -le 3389 -and $last -ge 3389) { return $true }
            }
        }
    }
    return $false
}

$rdpAllowRules = Get-NetFirewallRule -Direction Inbound -Action Allow -Enabled True -ErrorAction SilentlyContinue
foreach ($rule in $rdpAllowRules) {
    $portFilters = @($rule | Get-NetFirewallPortFilter)
    $usesRdpPort = $false
    foreach ($filter in $portFilters) {
        if (Test-LocalPortIncludesRdp $filter.LocalPort) { $usesRdpPort = $true }
    }
    if ($usesRdpPort) { Disable-NetFirewallRule -InputObject $rule }
}

Write-Output "Service installed: $serviceName"
Write-Output "Executable: $installedExecutable"
Write-Output "Certificate read ACL: $CertificateDirectory"
Write-Output "Registry write ACL: $RegistryDirectory"
Write-Output "Inbound firewall: TCP/$Port restricted to approved LAN/VPN ranges; inbound allow rules for TCP/UDP 3389 disabled."
Write-Warning "The Companion currently grants identity.read only. Do not open this port on Public profiles or forward it from the Internet."
Write-Warning "Verify certificate and registry ACLs before starting the service. No service start or network connection was performed by this script."
