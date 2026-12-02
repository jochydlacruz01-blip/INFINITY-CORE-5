[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$ExecutablePath,
    [string]$OutputDirectory = "$env:USERPROFILE\INFINITY-CA"
)
$ErrorActionPreference = "Stop"
if ($PSVersionTable.PSVersion.Major -lt 7) { throw "PowerShell 7 or later is required." }
if (-not (Test-Path -LiteralPath $ExecutablePath -PathType Leaf)) { throw "Published INFINITY Companion executable was not found." }
New-Item -ItemType Directory -Force -Path $OutputDirectory | Out-Null
$pfxPath = Join-Path $OutputDirectory "infinity-local-root-ca.pfx"
$cerPath = Join-Path $OutputDirectory "infinity-local-root-ca.cer"
$secure = Read-Host "Create a strong password for the offline INFINITY CA PFX" -AsSecureString
if ($secure.Length -lt 16) { throw "Use a CA PFX password with at least 16 characters." }
$bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
try {
    $plain = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr)
    [Environment]::SetEnvironmentVariable("INFINITY_COMPANION_CA_PASSWORD", $plain, "Process")
    & $ExecutablePath --create-local-ca $pfxPath $cerPath
    if ($LASTEXITCODE -ne 0) { throw "Local CA creation failed." }
} finally {
    [Environment]::SetEnvironmentVariable("INFINITY_COMPANION_CA_PASSWORD", $null, "Process")
    if ($null -ne $bstr) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
    $plain = $null
}
Write-Warning "Move the CA PFX to offline protected storage after issuing the server and Android certificates. Never copy the CA private key into the Companion service directory."
