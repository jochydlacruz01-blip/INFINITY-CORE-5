[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$CsrPath,
    [Parameter(Mandatory = $true)]
    [string]$CaConfig,
    [Parameter(Mandatory = $true)]
    [string]$TrustedRootCaPath,
    [string]$Template = "INFINITY-Client",
    [string]$OutputDirectory = ".\issued-device"
)
$ErrorActionPreference = "Stop"
if ($PSVersionTable.PSVersion.Major -lt 7) { throw "PowerShell 7 or later is required." }
if (-not (Test-Path -LiteralPath $CsrPath -PathType Leaf)) { throw "CSR file was not found." }
if (-not (Test-Path -LiteralPath $TrustedRootCaPath -PathType Leaf)) { throw "Trusted root CA certificate was not found." }
if ([string]::IsNullOrWhiteSpace($CaConfig)) { throw "A complete AD CS CA configuration string is required." }
New-Item -ItemType Directory -Force -Path $OutputDirectory | Out-Null
$leafPath = Join-Path $OutputDirectory "android-client.cer"
$chainPath = Join-Path $OutputDirectory "android-client-chain.der"
$fullResponsePath = Join-Path $OutputDirectory "ca-response.rsp"

& certreq.exe -submit -config $CaConfig -attrib "CertificateTemplate:$Template" $CsrPath $leafPath $chainPath $fullResponsePath
if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $leafPath)) {
    throw "AD CS did not issue the Android client certificate. Check CA policy and the $Template certificate template."
}

$leaf = [Security.Cryptography.X509Certificates.X509Certificate2]::new($leafPath)
$root = [Security.Cryptography.X509Certificates.X509Certificate2]::new($TrustedRootCaPath)
try {
    $cn = $leaf.GetNameInfo([Security.Cryptography.X509Certificates.X509NameType]::SimpleName, $false)
    $clientAuth = $false
    foreach ($extension in $leaf.Extensions) {
        if ($extension -is [Security.Cryptography.X509Certificates.X509EnhancedKeyUsageExtension]) {
            foreach ($oid in $extension.EnhancedKeyUsages) {
                if ($oid.Value -eq "1.3.6.1.5.5.7.3.2") { $clientAuth = $true }
            }
        }
    }
    if (-not $clientAuth) { throw "Issued certificate does not permit TLS client authentication." }
    $digitalSignature = $false
    foreach ($extension in $leaf.Extensions) {
        if ($extension -is [Security.Cryptography.X509Certificates.X509KeyUsageExtension] -and
            $extension.KeyUsages.HasFlag([Security.Cryptography.X509Certificates.X509KeyUsageFlags]::DigitalSignature)) {
            $digitalSignature = $true
        }
    }
    if (-not $digitalSignature) { throw "Issued certificate does not permit digital signatures." }
    $publicKey = $leaf.GetECDsaPublicKey()
    try {
        if ($null -eq $publicKey -or $publicKey.KeySize -ne 256) {
            throw "Issued certificate must use an EC P-256 public key."
        }
    } finally {
        if ($null -ne $publicKey) { $publicKey.Dispose() }
    }
    $chain = [Security.Cryptography.X509Certificates.X509Chain]::new()
    try {
        $chain.ChainPolicy.TrustMode = [Security.Cryptography.X509Certificates.X509ChainTrustMode]::CustomRootTrust
        $chain.ChainPolicy.CustomTrustStore.Add($root)
        $chain.ChainPolicy.RevocationMode = [Security.Cryptography.X509Certificates.X509RevocationMode]::NoCheck
        if (-not $chain.Build($leaf)) {
            $status = ($chain.ChainStatus | ForEach-Object { $_.StatusInformation.Trim() }) -join "; "
            throw "Issued certificate chain is not valid under the configured root CA: $status"
        }
        if ($chain.ChainElements.Count -gt 4) { throw "Certificate chain exceeds the Android client's four-certificate limit." }
        $derBundle = [IO.MemoryStream]::new()
        try {
            foreach ($element in $chain.ChainElements) {
                $raw = $element.Certificate.RawData
                $derBundle.Write($raw, 0, $raw.Length)
            }
            [IO.File]::WriteAllBytes($chainPath, $derBundle.ToArray())
        } finally {
            $derBundle.Dispose()
        }
    } finally {
        $chain.Dispose()
    }
    $fingerprint = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($leaf.RawData))
    Write-Output "Issued certificate CN: $cn"
    Write-Output "Leaf SHA-256: $fingerprint"
    Write-Output "Trusted CA SHA-256: $([Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($root.RawData)))"
    Write-Output "Android import bundle: $chainPath"
    Write-Output "Administrator approval input: $leafPath"
    Write-Warning "Before approving, confirm the CN matches the device ID shown in INFINITY CONNECT."
} finally {
    $leaf.Dispose()
    $root.Dispose()
}
