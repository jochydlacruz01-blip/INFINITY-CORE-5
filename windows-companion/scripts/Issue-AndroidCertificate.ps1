[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$ExecutablePath,
    [Parameter(Mandatory = $true)]
    [string]$CaPfxPath,
    [Parameter(Mandatory = $true)]
    [string]$CsrPath,
    [Parameter(Mandatory = $true)]
    [string]$DeviceId,
    [string]$OutputDirectory = ".\issued-device"
)
$ErrorActionPreference = "Stop"
if ($PSVersionTable.PSVersion.Major -lt 7) { throw "PowerShell 7 or later is required." }
if (-not (Test-Path -LiteralPath $ExecutablePath -PathType Leaf)) { throw "Published INFINITY Companion executable was not found." }
if (-not (Test-Path -LiteralPath $CaPfxPath -PathType Leaf)) { throw "Offline local CA PFX was not found." }
if (-not (Test-Path -LiteralPath $CsrPath -PathType Leaf)) { throw "Android CSR file was not found." }
if ($DeviceId -notmatch '^[A-Za-z0-9._-]{1,64}$') { throw "DeviceId is invalid." }
$secure = Read-Host "Unlock the offline INFINITY CA PFX" -AsSecureString
$bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
try {
    $plain = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr)
    [Environment]::SetEnvironmentVariable("INFINITY_COMPANION_CA_PASSWORD", $plain, "Process")
    & $ExecutablePath --issue-client-csr $CaPfxPath $CsrPath $DeviceId $OutputDirectory
    if ($LASTEXITCODE -ne 0) { throw "Android client certificate issuance failed." }
} finally {
    [Environment]::SetEnvironmentVariable("INFINITY_COMPANION_CA_PASSWORD", $null, "Process")
    if ($null -ne $bstr) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
    $plain = $null
}
Write-Warning "Review the device ID and leaf fingerprint, then approve the exact issued certificate with Manage-Device.ps1."
