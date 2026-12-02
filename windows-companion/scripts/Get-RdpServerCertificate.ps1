[CmdletBinding()]
param(
    [string]$OutputCertificatePath = ".\windows-rdp-server.cer"
)
$ErrorActionPreference = "Stop"
if ($PSVersionTable.PSVersion.Major -lt 7) { throw "PowerShell 7 or later is required." }

$rdpKey = [Microsoft.Win32.Registry]::LocalMachine.OpenSubKey(
    "SYSTEM\CurrentControlSet\Control\Terminal Server\WinStations\RDP-Tcp",
    $false
)
if ($null -eq $rdpKey) { throw "Windows RDP-Tcp registry configuration was not found." }
try {
    $rawThumbprint = $rdpKey.GetValue("SSLCertificateSHA1Hash")
} finally {
    $rdpKey.Dispose()
}
if ($null -eq $rawThumbprint) {
    throw "Windows has not configured an RDP server certificate thumbprint."
}
if ($rawThumbprint -is [byte[]]) {
    $thumbprint = [Convert]::ToHexString($rawThumbprint)
} else {
    $thumbprint = ([string]$rawThumbprint -replace '[^0-9A-Fa-f]', '').ToUpperInvariant()
}
if ($thumbprint.Length -ne 40) { throw "Windows RDP server certificate thumbprint is malformed." }

$stores = @(
    [Security.Cryptography.X509Certificates.X509Store]::new("Remote Desktop", [Security.Cryptography.X509Certificates.StoreLocation]::LocalMachine),
    [Security.Cryptography.X509Certificates.X509Store]::new([Security.Cryptography.X509Certificates.StoreName]::My, [Security.Cryptography.X509Certificates.StoreLocation]::LocalMachine)
)
$certificate = $null
try {
    foreach ($store in $stores) {
        $store.Open([Security.Cryptography.X509Certificates.OpenFlags]::ReadOnly)
        $matches = $store.Certificates.Find(
            [Security.Cryptography.X509Certificates.X509FindType]::FindByThumbprint,
            $thumbprint,
            $false
        )
        if ($matches.Count -gt 0) {
            $certificate = $matches[0]
            break
        }
    }
    if ($null -eq $certificate) { throw "The certificate referenced by RDP-Tcp was not found in the Remote Desktop or LocalMachine\My store." }

    $now = [DateTime]::UtcNow
    if ($now -lt $certificate.NotBefore.ToUniversalTime() -or $now -gt $certificate.NotAfter.ToUniversalTime()) {
        throw "The Windows RDP server certificate is outside its validity period."
    }
    $serverAuth = $false
    foreach ($extension in $certificate.Extensions) {
        if ($extension -is [Security.Cryptography.X509Certificates.X509EnhancedKeyUsageExtension]) {
            foreach ($oid in $extension.EnhancedKeyUsages) {
                if ($oid.Value -eq "1.3.6.1.5.5.7.3.1") { $serverAuth = $true }
            }
        }
    }
    if (-not $serverAuth) { throw "The Windows RDP certificate does not contain Server Authentication EKU." }

    $sha256 = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($certificate.RawData))
    $directory = Split-Path -Parent ([IO.Path]::GetFullPath($OutputCertificatePath))
    if (-not [string]::IsNullOrWhiteSpace($directory)) { New-Item -ItemType Directory -Force -Path $directory | Out-Null }
    [IO.File]::WriteAllBytes($OutputCertificatePath, $certificate.Export([Security.Cryptography.X509Certificates.X509ContentType]::Cert))

    Write-Output "RDP certificate subject: $($certificate.Subject)"
    Write-Output "RDP certificate SHA-256: $sha256"
    Write-Output "Valid until UTC: $($certificate.NotAfter.ToUniversalTime().ToString('O'))"
    Write-Output "Exported certificate: $([IO.Path]::GetFullPath($OutputCertificatePath))"
} finally {
    if ($null -ne $certificate) { $certificate.Dispose() }
    foreach ($store in $stores) { $store.Dispose() }
}
