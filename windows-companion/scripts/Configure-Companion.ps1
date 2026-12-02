[CmdletBinding()]
param(
    [string]$AppSettingsPath = ".\appsettings.json",
    [Parameter(Mandatory = $true)]
    [string]$CaCertificatePath,
    [Parameter(Mandatory = $true)]
    [string]$ServerCertificatePath,
    [string]$DeviceRegistryPath = "$env:ProgramData\INFINITY\data\devices.json",
    [int]$Port = 7443
)
$ErrorActionPreference = "Stop"
if ($PSVersionTable.PSVersion.Major -lt 7) { throw "PowerShell 7 or later is required." }
if ($Port -lt 1024 -or $Port -gt 65535) { throw "Port must be between 1024 and 65535." }
if (-not (Test-Path -LiteralPath $AppSettingsPath -PathType Leaf)) { throw "appsettings.json was not found." }
if (-not (Test-Path -LiteralPath $CaCertificatePath -PathType Leaf)) { throw "Local CA certificate was not found." }
if (-not (Test-Path -LiteralPath $ServerCertificatePath -PathType Leaf)) { throw "Server PFX was not found." }

$ca = [Security.Cryptography.X509Certificates.X509Certificate2]::new($CaCertificatePath)
try {
    $basicConstraints = $ca.Extensions | Where-Object { $_ -is [Security.Cryptography.X509Certificates.X509BasicConstraintsExtension] } | Select-Object -First 1
    $keyUsage = $ca.Extensions | Where-Object { $_ -is [Security.Cryptography.X509Certificates.X509KeyUsageExtension] } | Select-Object -First 1
    if ($null -eq $basicConstraints -or -not $basicConstraints.CertificateAuthority -or
        $null -eq $keyUsage -or -not $keyUsage.KeyUsages.HasFlag([Security.Cryptography.X509Certificates.X509KeyUsageFlags]::KeyCertSign)) {
        throw "Configured root certificate is not a CA with keyCertSign usage."
    }
    $caSha256 = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($ca.RawData))
} finally {
    $ca.Dispose()
}

$config = Get-Content -LiteralPath $AppSettingsPath -Raw | ConvertFrom-Json -AsHashtable
if (-not $config.ContainsKey("Companion")) { $config["Companion"] = @{} }
$config.Companion.Port = $Port
$config.Companion.ServerCertificatePath = [IO.Path]::GetFullPath($ServerCertificatePath)
$config.Companion.ClientCaCertificatePath = [IO.Path]::GetFullPath($CaCertificatePath)
$config.Companion.ClientCaSha256 = $caSha256
$config.Companion.DeviceRegistryPath = [IO.Path]::GetFullPath($DeviceRegistryPath)

$temporary = "$AppSettingsPath.$([Guid]::NewGuid().ToString('N')).tmp"
try {
    $json = ConvertTo-Json -InputObject $config -Depth 16
    [IO.File]::WriteAllText($temporary, $json, [Text.UTF8Encoding]::new($false))
    [IO.File]::Move($temporary, $AppSettingsPath, $true)
} finally {
    if (Test-Path -LiteralPath $temporary) { Remove-Item -LiteralPath $temporary -Force }
}

Write-Output "Companion configuration updated: $([IO.Path]::GetFullPath($AppSettingsPath))"
Write-Output "Client CA SHA-256: $caSha256"
Write-Output "Server PFX: $([IO.Path]::GetFullPath($ServerCertificatePath))"
Write-Output "Device registry: $([IO.Path]::GetFullPath($DeviceRegistryPath))"
