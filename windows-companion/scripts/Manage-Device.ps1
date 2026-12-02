[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [ValidateSet("Approve", "ReEnroll", "Revoke", "List")]
    [string]$Action,

    [string]$DeviceId,
    [string]$CertificatePath,
    [string]$ClientCaCertificatePath,
    [string]$RegistryPath = "$env:ProgramData\INFINITY\data\devices.json"
)

$ErrorActionPreference = "Stop"
if ($PSVersionTable.PSVersion.Major -lt 7) {
    throw "PowerShell 7 or later is required."
}

function Assert-Administrator {
    $identity = [Security.Principal.WindowsIdentity]::GetCurrent()
    $principal = [Security.Principal.WindowsPrincipal]::new($identity)
    if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
        throw "Run this device administration command from an elevated PowerShell session."
    }
}

function Assert-DeviceId {
    param([Parameter(Mandatory = $true)][string]$Value)

    if ([string]::IsNullOrWhiteSpace($Value) -or
        $Value.Length -gt 64 -or
        $Value -notmatch '^[A-Za-z0-9._-]{1,64}$') {
        throw "Device ID must be 1-64 ASCII letters, digits, dot, underscore or hyphen."
    }
}

function Save-Registry {
    param([Parameter(Mandatory = $true)][object]$Document)

    $directory = Split-Path -Parent $RegistryPath
    if ([string]::IsNullOrWhiteSpace($directory)) {
        throw "RegistryPath must include a parent directory."
    }

    New-Item -ItemType Directory -Force -Path $directory | Out-Null
    $temporary = "$RegistryPath.$([Guid]::NewGuid().ToString('N')).tmp"
    try {
        $json = ConvertTo-Json -InputObject $Document -Depth 8
        [IO.File]::WriteAllText($temporary, $json, [Text.UTF8Encoding]::new($false))

        if (Test-Path -LiteralPath $RegistryPath -PathType Leaf) {
            [IO.File]::Replace($temporary, $RegistryPath, $null, $true)
        }
        else {
            [IO.File]::Move($temporary, $RegistryPath)
        }
    }
    finally {
        if (Test-Path -LiteralPath $temporary) {
            Remove-Item -LiteralPath $temporary -Force
        }
    }
}

function Read-Registry {
    if (-not (Test-Path -LiteralPath $RegistryPath -PathType Leaf)) {
        return [pscustomobject]@{
            SchemaVersion = 1
            Approved = @()
            Revoked = @()
        }
    }

    $file = Get-Item -LiteralPath $RegistryPath
    if ($file.Length -gt 1048576) {
        throw "Device registry exceeds the 1 MiB safety limit. No changes were made."
    }

    try {
        $document = Get-Content -LiteralPath $RegistryPath -Raw | ConvertFrom-Json -ErrorAction Stop
    }
    catch {
        throw "Device registry JSON is corrupt. No changes were made. Details: $($_.Exception.Message)"
    }

    if ($null -eq $document -or $document.SchemaVersion -ne 1) {
        throw "Unsupported device registry schema. No changes were made."
    }
    if ($null -eq $document.Approved -or $null -eq $document.Revoked) {
        throw "Device registry is missing Approved or Revoked collections. No changes were made."
    }

    $approved = @($document.Approved)
    $revoked = @($document.Revoked)
    if ($approved.Count -gt 1024 -or $revoked.Count -gt 4096) {
        throw "Device registry exceeds the supported device or revocation limit. No changes were made."
    }

    $approvedIds = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
    foreach ($entry in $approved) {
        if ($null -eq $entry -or
            [string]::IsNullOrWhiteSpace([string]$entry.DeviceId) -or
            [string]$entry.DeviceId -notmatch '^[A-Za-z0-9._-]{1,64}$' -or
            [string]$entry.CertificateSha256 -notmatch '^(?i)[0-9a-f]{64}$' -or
            -not $approvedIds.Add([string]$entry.DeviceId)) {
            throw "Device registry contains an invalid or duplicate approved entry. No changes were made."
        }
    }

    $revokedIds = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
    foreach ($id in $revoked) {
        if ([string]::IsNullOrWhiteSpace([string]$id) -or
            [string]$id -notmatch '^[A-Za-z0-9._-]{1,64}$' -or
            -not $revokedIds.Add([string]$id)) {
            throw "Device registry contains an invalid or duplicate revoked entry. No changes were made."
        }
        if ($approvedIds.Contains([string]$id)) {
            throw "Device registry marks the same device as approved and revoked. No changes were made."
        }
    }

    return [pscustomobject]@{
        SchemaVersion = 1
        Approved = $approved
        Revoked = $revoked
    }
}

function Get-ValidatedCertificateFingerprint {
    if ([string]::IsNullOrWhiteSpace($CertificatePath) -or
        -not (Test-Path -LiteralPath $CertificatePath -PathType Leaf)) {
        throw "CertificatePath must point to the issued Android client certificate (.cer)."
    }
    if ([string]::IsNullOrWhiteSpace($ClientCaCertificatePath) -or
        -not (Test-Path -LiteralPath $ClientCaCertificatePath -PathType Leaf)) {
        throw "ClientCaCertificatePath must point to the trusted client CA root certificate."
    }

    $certificate = [Security.Cryptography.X509Certificates.X509Certificate2]::new($CertificatePath)
    try {
        $now = [DateTime]::UtcNow
        if ($now -lt $certificate.NotBefore.ToUniversalTime() -or
            $now -gt $certificate.NotAfter.ToUniversalTime()) {
            throw "The client certificate is not currently valid."
        }

        $commonName = $certificate.GetNameInfo(
            [Security.Cryptography.X509Certificates.X509NameType]::SimpleName,
            $false
        )
        if ($commonName -cne $DeviceId) {
            throw "Certificate subject name does not exactly match the requested DeviceId."
        }

        $hasClientAuth = $false
        foreach ($extension in $certificate.Extensions) {
            if ($extension -is [Security.Cryptography.X509Certificates.X509EnhancedKeyUsageExtension]) {
                foreach ($oid in $extension.EnhancedKeyUsages) {
                    if ($oid.Value -eq "1.3.6.1.5.5.7.3.2") {
                        $hasClientAuth = $true
                    }
                }
            }
        }
        if (-not $hasClientAuth) {
            throw "Certificate must contain the TLS Client Authentication EKU."
        }

        $publicKey = $certificate.GetECDsaPublicKey()
        try {
            if ($null -eq $publicKey -or $publicKey.KeySize -ne 256) {
                throw "Client certificate must use an EC P-256 public key."
            }
        }
        finally {
            if ($null -ne $publicKey) {
                $publicKey.Dispose()
            }
        }

        $digitalSignature = $false
        foreach ($extension in $certificate.Extensions) {
            if ($extension -is [Security.Cryptography.X509Certificates.X509KeyUsageExtension] -and
                $extension.KeyUsages.HasFlag([Security.Cryptography.X509Certificates.X509KeyUsageFlags]::DigitalSignature)) {
                $digitalSignature = $true
            }
        }
        if (-not $digitalSignature) {
            throw "Client certificate must permit digital signatures."
        }

        $clientCa = [Security.Cryptography.X509Certificates.X509Certificate2]::new($ClientCaCertificatePath)
        $chain = $null
        try {
            $chain = [Security.Cryptography.X509Certificates.X509Chain]::new()
            $chain.ChainPolicy.TrustMode = [Security.Cryptography.X509Certificates.X509ChainTrustMode]::CustomRootTrust
            $chain.ChainPolicy.CustomTrustStore.Add($clientCa)
            $chain.ChainPolicy.RevocationMode = [Security.Cryptography.X509Certificates.X509RevocationMode]::NoCheck
            if (-not $chain.Build($certificate)) {
                throw "Client certificate does not chain to the configured trusted CA root."
            }
        }
        finally {
            if ($null -ne $chain) {
                $chain.Dispose()
            }
            $clientCa.Dispose()
        }

        return [Convert]::ToHexString(
            [Security.Cryptography.SHA256]::HashData($certificate.RawData)
        )
    }
    finally {
        $certificate.Dispose()
    }
}

Assert-Administrator
$requestedAction = $Action
$document = Read-Registry
$approved = @($document.Approved)
$revoked = @($document.Revoked)

switch ($requestedAction) {
    "List" {
        [pscustomobject]@{
            Approved = $approved
            Revoked = $revoked
            RegistryPath = $RegistryPath
        } | Format-List
        return
    }

    "Revoke" {
        Assert-DeviceId -Value $DeviceId

        if ($revoked -cnotcontains $DeviceId -and $revoked.Count -ge 4096) {
            throw "The device revocation registry has reached its 4096-entry limit."
        }

        $approved = @($approved | Where-Object { $_.DeviceId -cne $DeviceId })
        if ($revoked -cnotcontains $DeviceId) {
            $revoked += $DeviceId
        }

        Save-Registry ([pscustomobject]@{
            SchemaVersion = 1
            Approved = $approved
            Revoked = $revoked
        })

        Write-Output "REVOKED: $DeviceId"
        Write-Warning "Restart the INFINITY Windows Companion service to load this administrator change. Device self-revocation is immediate."
        return
    }

    { $_ -in @("Approve", "ReEnroll") } {
        Assert-DeviceId -Value $DeviceId
        $wasRevoked = $revoked -ccontains $DeviceId

        if ($requestedAction -eq "Approve" -and $wasRevoked) {
            throw "Device is revoked. Use the explicit ReEnroll action with a newly issued certificate."
        }
        if ($requestedAction -eq "ReEnroll" -and -not $wasRevoked) {
            throw "ReEnroll is only valid for a currently revoked device."
        }

        # Validate the new certificate completely before changing the registry.
        $fingerprint = Get-ValidatedCertificateFingerprint

        if ($requestedAction -eq "ReEnroll") {
            $revoked = @($revoked | Where-Object { $_ -cne $DeviceId })
        }

        $existing = @($approved | Where-Object { $_.DeviceId -ceq $DeviceId })
        if ($existing.Count -eq 0 -and $approved.Count -ge 1024) {
            throw "The device registry has reached its 1024-device limit."
        }

        $approved = @($approved | Where-Object { $_.DeviceId -cne $DeviceId })
        $timestamp = [DateTimeOffset]::UtcNow.ToString("O")
        $approved += [pscustomobject]@{
            DeviceId = $DeviceId
            CertificateSha256 = $fingerprint
            ApprovedAtUtc = $timestamp
            LastSeenUtc = $timestamp
        }

        Save-Registry ([pscustomobject]@{
            SchemaVersion = 1
            Approved = $approved
            Revoked = $revoked
        })

        Write-Output "$($requestedAction.ToUpperInvariant()): $DeviceId"
        Write-Output "Certificate SHA-256: $fingerprint"
        Write-Warning "Restart the INFINITY Windows Companion service to load this administrator change."
        return
    }
}
