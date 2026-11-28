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
if ([string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable("INFINITY_COMPANION_CERT_PASSWORD", "Machine"))) { throw "Provision INFINITY_COMPANION_CERT_PASSWORD in the protected machine/service environment before installation." }
if (-not (Test-Path -LiteralPath $CertificateDirectory -PathType Container)) { throw "CertificateDirectory must exist and contain the Companion PFX and trusted CA certificate." }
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
& sc.exe description $serviceName "INFINITY secure Windows Companion control plane"
& sc.exe sidtype $serviceName unrestricted | Out-Null
& sc.exe failure $serviceName reset= 86400 actions= restart/5000/restart/15000/none/0 | Out-Null
Get-NetFirewallRule -DisplayName $firewallRule -ErrorAction SilentlyContinue | Remove-NetFirewallRule -ErrorAction SilentlyContinue
New-NetFirewallRule -DisplayName $firewallRule -Direction Inbound -Action Allow -Protocol TCP -LocalPort $Port -RemoteAddress $AllowedRemoteAddress -Profile Private,Domain -Program $installedExecutable | Out-Null
Write-Output "Service installed: $serviceName"
Write-Output "Executable: $installedExecutable"
Write-Output "Certificate read ACL: $CertificateDirectory"
Write-Output "Registry write ACL: $RegistryDirectory"
Write-Output "Inbound firewall: TCP/$Port limited to $($AllowedRemoteAddress -join ', ') on Private/Domain profiles."
Write-Warning "The Companion currently grants identity.read only. Do not open this port on Public profiles or forward it from the Internet."
Write-Warning "Verify certificate and registry ACLs before starting the service. No service start or network connection was performed by this script."
