[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$ExecutablePath,
    [Parameter(Mandatory = $true)]
    [string]$CaPfxPath,
    [Parameter(Mandatory = $true)]
    [string]$PrivateHostIp,
    [string]$OutputDirectory = "$env:ProgramData\INFINITY\certs"
)
$ErrorActionPreference = "Stop"
if ($PSVersionTable.PSVersion.Major -lt 7) { throw "PowerShell 7 or later is required." }
if (-not (Test-Path -LiteralPath $ExecutablePath -PathType Leaf)) { throw "Published INFINITY Companion executable was not found." }
if (-not (Test-Path -LiteralPath $CaPfxPath -PathType Leaf)) { throw "Offline local CA PFX was not found." }
New-Item -ItemType Directory -Force -Path $OutputDirectory | Out-Null
$pfxPath = Join-Path $OutputDirectory "companion-server.pfx"
$cerPath = Join-Path $OutputDirectory "companion-server.cer"
$caSecure = Read-Host "Unlock the offline INFINITY CA PFX" -AsSecureString
$serverSecure = Read-Host "Set a strong password for the Windows Companion server PFX" -AsSecureString
if ($serverSecure.Length -lt 16) { throw "Use a server PFX password with at least 16 characters." }
$caBstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($caSecure)
$serverBstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($serverSecure)
try {
    $caPlain = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($caBstr)
    $serverPlain = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($serverBstr)
    [Environment]::SetEnvironmentVariable("INFINITY_COMPANION_CA_PASSWORD", $caPlain, "Process")
    [Environment]::SetEnvironmentVariable("INFINITY_COMPANION_CERT_PASSWORD", $serverPlain, "Process")
    & $ExecutablePath --issue-server-certificate $CaPfxPath $PrivateHostIp $pfxPath $cerPath
    if ($LASTEXITCODE -ne 0) { throw "Windows server certificate issuance failed." }
} finally {
    [Environment]::SetEnvironmentVariable("INFINITY_COMPANION_CA_PASSWORD", $null, "Process")
    [Environment]::SetEnvironmentVariable("INFINITY_COMPANION_CERT_PASSWORD", $null, "Process")
    if ($null -ne $caBstr) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($caBstr) }
    if ($null -ne $serverBstr) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($serverBstr) }
    $caPlain = $null
    $serverPlain = $null
}
Write-Warning "Record the printed server certificate SHA-256 fingerprint for the Android INFINITY CONNECT pin."
Write-Warning "Keep the CA PFX offline. Only the server PFX and public CA certificate belong on the Windows host."
