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
if ($PSVersionTable.PSVersion.Major -lt 7) { throw "PowerShell 7 or later is required." }

function Assert-Administrator {
    $identity = [Security.Principal.WindowsIdentity]::GetCurrent()
    $principal = [Security.Principal.WindowsPrincipal]::new($identity)
    if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
        throw "Run this device administration command from an elevated PowerShell session."
    }
}

function Assert-DeviceId([string]$Value) {
    if ([string]::IsNullOrWhiteSpace($Value) -or
        $Value.Length -gt 64 -or
        $Value -notmatch '^[A-Za-z0-9._-]+$') {
        throw "Device ID must be 1-64 ASCII letters, digits, dot, underscore or hyphen."
    }
}

function Save-Registry($Document) {
    $directory = Split-Path -Parent $RegistryPath
    New-Item -ItemType Directory -Force -Path $directory | Out-Null
    $temporary = "$RegistryPath.$([Guid]::NewGuid().ToString('N')).tmp"
    try {
        $json = ConvertTo-Json -InputObject $Document -Depth 8
        [IO.File]::WriteAllText($temporary, $json, [Text.UTF8Encoding]::new($false))
        if (Test-Path -LiteralPath $RegistryPath) {
            [IO.File]::Replace($temporary, $RegistryPath, $null, $true)
        } else {
            [IO.File]::Move($temporary, $RegistryPath)
        }
    } finally {
        if (Test-Path -LiteralPath $temporary) {
            Remove-Item -LiteralPath $temporary -Force
        }
    }
}

Assert-Administrator

if (Test-Path -LiteralPath $RegistryPath) {
    $document = Get-Content -LiteralPath $RegistryPath -Raw | ConvertFrom-Json
    if ($document.SchemaVersion -ne 1) {
        throw "Unsupported device registry schema. No changes were made."
    }
} else {
    $document = [pscustomobject]@{
        SchemaVersion = 1
        Approved = @()
        Revoked = @()
    }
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
        [string]$entry.DeviceId -notmatch '^[A-Za-z0-9._-]{1,64}
if ($Action -eq "ReEnroll") {
    Assert-DeviceId $DeviceId
    $revoked = @($revoked | Where-Object { $_ -cne $DeviceId })
    $Action = "Approve"
}

switch ($Action) {
    "List" {
        [pscustomobject]@{
            Approved = $approved
            Revoked = $revoked
            RegistryPath = $RegistryPath
        } | Format-List
        return
    }

    "Approve" {
        Assert-DeviceId $DeviceId
        if ([string]::IsNullOrWhiteSpace($CertificatePath) -or
            -not (Test-Path -LiteralPath $CertificatePath -PathType Leaf)) {
            throw "CertificatePath must point to the issued Android client certificate (.cer)."
        }

        $certificate = [Security.Cryptography.X509Certificates.X509Certificate2]::new($CertificatePath)
        try {
            $now = [DateTime]::UtcNow
            if ($now -lt $certificate.NotBefore.ToUniversalTime() -or
                $now -gt $certificate.NotAfter.ToUniversalTime()) {
                throw "The client certificate is not currently valid."
            }
            $cn = $certificate.GetNameInfo(
                [Security.Cryptography.X509Certificates.X509NameType]::SimpleName,
                $false
            )
            if ($cn -cne $DeviceId) {
                throw "Certificate CN '$cn' does not exactly match requested DeviceId '$DeviceId'."
            }

            $hasClientAuth = $false
            foreach ($extension in $certificate.Extensions) {
                if ($extension -is [Security.Cryptography.X509Certificates.X509EnhancedKeyUsageExtension]) {
                    foreach ($oid in $extension.EnhancedKeyUsages) {
                        if ($oid.Value -eq "1.3.6.1.5.5.7.3.2") { $hasClientAuth = $true }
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
            } finally {
                if ($null -ne $publicKey) { $publicKey.Dispose() }
            }
            $digitalSignature = $false
            foreach ($extension in $certificate.Extensions) {
                if ($extension -is [Security.Cryptography.X509Certificates.X509KeyUsageExtension] -and
                    $extension.KeyUsages.HasFlag([Security.Cryptography.X509Certificates.X509KeyUsageFlags]::DigitalSignature)) {
                    $digitalSignature = $true
                }
            }
            if (-not $digitalSignature) { throw "Client certificate must permit digital signatures." }
            if ([string]::IsNullOrWhiteSpace($ClientCaCertificatePath) -or
                -not (Test-Path -LiteralPath $ClientCaCertificatePath -PathType Leaf)) {
                throw "ClientCaCertificatePath must point to the trusted client CA root certificate."
            }
            $clientCa = [Security.Cryptography.X509Certificates.X509Certificate2]::new($ClientCaCertificatePath)
            try {
                $chain = [Security.Cryptography.X509Certificates.X509Chain]::new()
                $chain.ChainPolicy.TrustMode = [Security.Cryptography.X509Certificates.X509ChainTrustMode]::CustomRootTrust
                $chain.ChainPolicy.CustomTrustStore.Add($clientCa)
                $chain.ChainPolicy.RevocationMode = [Security.Cryptography.X509Certificates.X509RevocationMode]::NoCheck
                if (-not $chain.Build($certificate)) {
                    throw "Client certificate does not chain to the configured trusted CA root."
                }
            } finally {
                if ($null -ne $chain) { $chain.Dispose() }
                $clientCa.Dispose()
            }

            $fingerprint = [Convert]::ToHexString(
                [Security.Cryptography.SHA256]::HashData($certificate.RawData)
            )
        } finally {
            $certificate.Dispose()
        }

        if ($revoked -ccontains $DeviceId) {
            throw "Device is revoked. Use the explicit ReEnroll action with a newly issued certificate."
        }

        if (-not ($approved | Where-Object { $_.DeviceId -ceq $DeviceId }) -and $approved.Count -ge 1024) {
            throw "The device registry has reached its 1024-device limit."
        }
        if ($requestedAction -eq "Approve" -and $revoked.Count -ge 4096 -and $revoked -cnotcontains $DeviceId) {
            throw "The device revocation registry has reached its 4096-entry limit."
        }
        $approved = @($approved | Where-Object { $_.DeviceId -cne $DeviceId })
        $approved += [pscustomobject]@{
            DeviceId = $DeviceId
            CertificateSha256 = $fingerprint
            ApprovedAtUtc = [DateTimeOffset]::UtcNow.ToString("O")
            LastSeenUtc = [DateTimeOffset]::UtcNow.ToString("O")
        }
        $document = [pscustomobject]@{
            SchemaVersion = 1
            Approved = $approved
            Revoked = $revoked
        }
        Save-Registry $document
        Write-Output "$($requestedAction.ToUpperInvariant()): $DeviceId"
        Write-Output "Certificate SHA-256: $fingerprint"
        Write-Warning "Restart the INFINITY Windows Companion service to load this administrator change."
    }

    "Revoke" {
        Assert-DeviceId $DeviceId
        if ($revoked -cnotcontains $DeviceId -and $revoked.Count -ge 4096) {
            throw "The device revocation registry has reached its 4096-entry limit."
        }
        $approved = @($approved | Where-Object { $_.DeviceId -cne $DeviceId })
        if ($revoked -cnotcontains $DeviceId) { $revoked += $DeviceId }
        $document = [pscustomobject]@{
            SchemaVersion = 1
            Approved = $approved
            Revoked = $revoked
        }
        Save-Registry $document
        Write-Output "REVOKED: $DeviceId"
        Write-Warning "Restart the INFINITY Windows Companion service to load this administrator change. Device self-revocation is immediate."
    }
}
 -or
        [string]$entry.CertificateSha256 -notmatch '^(?i)[0-9a-f]{64}
if ($Action -eq "ReEnroll") {
    Assert-DeviceId $DeviceId
    $revoked = @($revoked | Where-Object { $_ -cne $DeviceId })
    $Action = "Approve"
}

switch ($Action) {
    "List" {
        [pscustomobject]@{
            Approved = $approved
            Revoked = $revoked
            RegistryPath = $RegistryPath
        } | Format-List
        return
    }

    "Approve" {
        Assert-DeviceId $DeviceId
        if ([string]::IsNullOrWhiteSpace($CertificatePath) -or
            -not (Test-Path -LiteralPath $CertificatePath -PathType Leaf)) {
            throw "CertificatePath must point to the issued Android client certificate (.cer)."
        }

        $certificate = [Security.Cryptography.X509Certificates.X509Certificate2]::new($CertificatePath)
        try {
            $now = [DateTime]::UtcNow
            if ($now -lt $certificate.NotBefore.ToUniversalTime() -or
                $now -gt $certificate.NotAfter.ToUniversalTime()) {
                throw "The client certificate is not currently valid."
            }
            $cn = $certificate.GetNameInfo(
                [Security.Cryptography.X509Certificates.X509NameType]::SimpleName,
                $false
            )
            if ($cn -cne $DeviceId) {
                throw "Certificate CN '$cn' does not exactly match requested DeviceId '$DeviceId'."
            }

            $hasClientAuth = $false
            foreach ($extension in $certificate.Extensions) {
                if ($extension -is [Security.Cryptography.X509Certificates.X509EnhancedKeyUsageExtension]) {
                    foreach ($oid in $extension.EnhancedKeyUsages) {
                        if ($oid.Value -eq "1.3.6.1.5.5.7.3.2") { $hasClientAuth = $true }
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
            } finally {
                if ($null -ne $publicKey) { $publicKey.Dispose() }
            }
            $digitalSignature = $false
            foreach ($extension in $certificate.Extensions) {
                if ($extension -is [Security.Cryptography.X509Certificates.X509KeyUsageExtension] -and
                    $extension.KeyUsages.HasFlag([Security.Cryptography.X509Certificates.X509KeyUsageFlags]::DigitalSignature)) {
                    $digitalSignature = $true
                }
            }
            if (-not $digitalSignature) { throw "Client certificate must permit digital signatures." }
            if ([string]::IsNullOrWhiteSpace($ClientCaCertificatePath) -or
                -not (Test-Path -LiteralPath $ClientCaCertificatePath -PathType Leaf)) {
                throw "ClientCaCertificatePath must point to the trusted client CA root certificate."
            }
            $clientCa = [Security.Cryptography.X509Certificates.X509Certificate2]::new($ClientCaCertificatePath)
            try {
                $chain = [Security.Cryptography.X509Certificates.X509Chain]::new()
                $chain.ChainPolicy.TrustMode = [Security.Cryptography.X509Certificates.X509ChainTrustMode]::CustomRootTrust
                $chain.ChainPolicy.CustomTrustStore.Add($clientCa)
                $chain.ChainPolicy.RevocationMode = [Security.Cryptography.X509Certificates.X509RevocationMode]::NoCheck
                if (-not $chain.Build($certificate)) {
                    throw "Client certificate does not chain to the configured trusted CA root."
                }
            } finally {
                if ($null -ne $chain) { $chain.Dispose() }
                $clientCa.Dispose()
            }

            $fingerprint = [Convert]::ToHexString(
                [Security.Cryptography.SHA256]::HashData($certificate.RawData)
            )
        } finally {
            $certificate.Dispose()
        }

        if ($revoked -ccontains $DeviceId) {
            throw "Device is revoked. Use the explicit ReEnroll action with a newly issued certificate."
        }

        if (-not ($approved | Where-Object { $_.DeviceId -ceq $DeviceId }) -and $approved.Count -ge 1024) {
            throw "The device registry has reached its 1024-device limit."
        }
        if ($requestedAction -eq "Approve" -and $revoked.Count -ge 4096 -and $revoked -cnotcontains $DeviceId) {
            throw "The device revocation registry has reached its 4096-entry limit."
        }
        $approved = @($approved | Where-Object { $_.DeviceId -cne $DeviceId })
        $approved += [pscustomobject]@{
            DeviceId = $DeviceId
            CertificateSha256 = $fingerprint
            ApprovedAtUtc = [DateTimeOffset]::UtcNow.ToString("O")
            LastSeenUtc = [DateTimeOffset]::UtcNow.ToString("O")
        }
        $document = [pscustomobject]@{
            SchemaVersion = 1
            Approved = $approved
            Revoked = $revoked
        }
        Save-Registry $document
        Write-Output "$($requestedAction.ToUpperInvariant()): $DeviceId"
        Write-Output "Certificate SHA-256: $fingerprint"
        Write-Warning "Restart the INFINITY Windows Companion service to load this administrator change."
    }

    "Revoke" {
        Assert-DeviceId $DeviceId
        if ($revoked -cnotcontains $DeviceId -and $revoked.Count -ge 4096) {
            throw "The device revocation registry has reached its 4096-entry limit."
        }
        $approved = @($approved | Where-Object { $_.DeviceId -cne $DeviceId })
        if ($revoked -cnotcontains $DeviceId) { $revoked += $DeviceId }
        $document = [pscustomobject]@{
            SchemaVersion = 1
            Approved = $approved
            Revoked = $revoked
        }
        Save-Registry $document
        Write-Output "REVOKED: $DeviceId"
        Write-Warning "Restart the INFINITY Windows Companion service to load this administrator change. Device self-revocation is immediate."
    }
}
 -or
        -not $approvedIds.Add([string]$entry.DeviceId)) {
        throw "Device registry contains an invalid or duplicate approved entry. No changes were made."
    }
}
$revokedIds = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
foreach ($id in $revoked) {
    if ([string]::IsNullOrWhiteSpace([string]$id) -or
        [string]$id -notmatch '^[A-Za-z0-9._-]{1,64}
if ($Action -eq "ReEnroll") {
    Assert-DeviceId $DeviceId
    $revoked = @($revoked | Where-Object { $_ -cne $DeviceId })
    $Action = "Approve"
}

switch ($Action) {
    "List" {
        [pscustomobject]@{
            Approved = $approved
            Revoked = $revoked
            RegistryPath = $RegistryPath
        } | Format-List
        return
    }

    "Approve" {
        Assert-DeviceId $DeviceId
        if ([string]::IsNullOrWhiteSpace($CertificatePath) -or
            -not (Test-Path -LiteralPath $CertificatePath -PathType Leaf)) {
            throw "CertificatePath must point to the issued Android client certificate (.cer)."
        }

        $certificate = [Security.Cryptography.X509Certificates.X509Certificate2]::new($CertificatePath)
        try {
            $now = [DateTime]::UtcNow
            if ($now -lt $certificate.NotBefore.ToUniversalTime() -or
                $now -gt $certificate.NotAfter.ToUniversalTime()) {
                throw "The client certificate is not currently valid."
            }
            $cn = $certificate.GetNameInfo(
                [Security.Cryptography.X509Certificates.X509NameType]::SimpleName,
                $false
            )
            if ($cn -cne $DeviceId) {
                throw "Certificate CN '$cn' does not exactly match requested DeviceId '$DeviceId'."
            }

            $hasClientAuth = $false
            foreach ($extension in $certificate.Extensions) {
                if ($extension -is [Security.Cryptography.X509Certificates.X509EnhancedKeyUsageExtension]) {
                    foreach ($oid in $extension.EnhancedKeyUsages) {
                        if ($oid.Value -eq "1.3.6.1.5.5.7.3.2") { $hasClientAuth = $true }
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
            } finally {
                if ($null -ne $publicKey) { $publicKey.Dispose() }
            }
            $digitalSignature = $false
            foreach ($extension in $certificate.Extensions) {
                if ($extension -is [Security.Cryptography.X509Certificates.X509KeyUsageExtension] -and
                    $extension.KeyUsages.HasFlag([Security.Cryptography.X509Certificates.X509KeyUsageFlags]::DigitalSignature)) {
                    $digitalSignature = $true
                }
            }
            if (-not $digitalSignature) { throw "Client certificate must permit digital signatures." }
            if ([string]::IsNullOrWhiteSpace($ClientCaCertificatePath) -or
                -not (Test-Path -LiteralPath $ClientCaCertificatePath -PathType Leaf)) {
                throw "ClientCaCertificatePath must point to the trusted client CA root certificate."
            }
            $clientCa = [Security.Cryptography.X509Certificates.X509Certificate2]::new($ClientCaCertificatePath)
            try {
                $chain = [Security.Cryptography.X509Certificates.X509Chain]::new()
                $chain.ChainPolicy.TrustMode = [Security.Cryptography.X509Certificates.X509ChainTrustMode]::CustomRootTrust
                $chain.ChainPolicy.CustomTrustStore.Add($clientCa)
                $chain.ChainPolicy.RevocationMode = [Security.Cryptography.X509Certificates.X509RevocationMode]::NoCheck
                if (-not $chain.Build($certificate)) {
                    throw "Client certificate does not chain to the configured trusted CA root."
                }
            } finally {
                if ($null -ne $chain) { $chain.Dispose() }
                $clientCa.Dispose()
            }

            $fingerprint = [Convert]::ToHexString(
                [Security.Cryptography.SHA256]::HashData($certificate.RawData)
            )
        } finally {
            $certificate.Dispose()
        }

        if ($revoked -ccontains $DeviceId) {
            throw "Device is revoked. Use the explicit ReEnroll action with a newly issued certificate."
        }

        if (-not ($approved | Where-Object { $_.DeviceId -ceq $DeviceId }) -and $approved.Count -ge 1024) {
            throw "The device registry has reached its 1024-device limit."
        }
        if ($requestedAction -eq "Approve" -and $revoked.Count -ge 4096 -and $revoked -cnotcontains $DeviceId) {
            throw "The device revocation registry has reached its 4096-entry limit."
        }
        $approved = @($approved | Where-Object { $_.DeviceId -cne $DeviceId })
        $approved += [pscustomobject]@{
            DeviceId = $DeviceId
            CertificateSha256 = $fingerprint
            ApprovedAtUtc = [DateTimeOffset]::UtcNow.ToString("O")
            LastSeenUtc = [DateTimeOffset]::UtcNow.ToString("O")
        }
        $document = [pscustomobject]@{
            SchemaVersion = 1
            Approved = $approved
            Revoked = $revoked
        }
        Save-Registry $document
        Write-Output "$($requestedAction.ToUpperInvariant()): $DeviceId"
        Write-Output "Certificate SHA-256: $fingerprint"
        Write-Warning "Restart the INFINITY Windows Companion service to load this administrator change."
    }

    "Revoke" {
        Assert-DeviceId $DeviceId
        if ($revoked -cnotcontains $DeviceId -and $revoked.Count -ge 4096) {
            throw "The device revocation registry has reached its 4096-entry limit."
        }
        $approved = @($approved | Where-Object { $_.DeviceId -cne $DeviceId })
        if ($revoked -cnotcontains $DeviceId) { $revoked += $DeviceId }
        $document = [pscustomobject]@{
            SchemaVersion = 1
            Approved = $approved
            Revoked = $revoked
        }
        Save-Registry $document
        Write-Output "REVOKED: $DeviceId"
        Write-Warning "Restart the INFINITY Windows Companion service to load this administrator change. Device self-revocation is immediate."
    }
}
 -or
        -not $revokedIds.Add([string]$id) -or $approvedIds.Contains([string]$id)) {
        throw "Device registry contains an invalid, duplicate, or conflicting revocation. No changes were made."
    }
}
$requestedAction = $Action
if ($Action -eq "ReEnroll") {
    Assert-DeviceId $DeviceId
    $revoked = @($revoked | Where-Object { $_ -cne $DeviceId })
    $Action = "Approve"
}

switch ($Action) {
    "List" {
        [pscustomobject]@{
            Approved = $approved
            Revoked = $revoked
            RegistryPath = $RegistryPath
        } | Format-List
        return
    }

    "Approve" {
        Assert-DeviceId $DeviceId
        if ([string]::IsNullOrWhiteSpace($CertificatePath) -or
            -not (Test-Path -LiteralPath $CertificatePath -PathType Leaf)) {
            throw "CertificatePath must point to the issued Android client certificate (.cer)."
        }

        $certificate = [Security.Cryptography.X509Certificates.X509Certificate2]::new($CertificatePath)
        try {
            $now = [DateTime]::UtcNow
            if ($now -lt $certificate.NotBefore.ToUniversalTime() -or
                $now -gt $certificate.NotAfter.ToUniversalTime()) {
                throw "The client certificate is not currently valid."
            }
            $cn = $certificate.GetNameInfo(
                [Security.Cryptography.X509Certificates.X509NameType]::SimpleName,
                $false
            )
            if ($cn -cne $DeviceId) {
                throw "Certificate CN '$cn' does not exactly match requested DeviceId '$DeviceId'."
            }

            $hasClientAuth = $false
            foreach ($extension in $certificate.Extensions) {
                if ($extension -is [Security.Cryptography.X509Certificates.X509EnhancedKeyUsageExtension]) {
                    foreach ($oid in $extension.EnhancedKeyUsages) {
                        if ($oid.Value -eq "1.3.6.1.5.5.7.3.2") { $hasClientAuth = $true }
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
            } finally {
                if ($null -ne $publicKey) { $publicKey.Dispose() }
            }
            $digitalSignature = $false
            foreach ($extension in $certificate.Extensions) {
                if ($extension -is [Security.Cryptography.X509Certificates.X509KeyUsageExtension] -and
                    $extension.KeyUsages.HasFlag([Security.Cryptography.X509Certificates.X509KeyUsageFlags]::DigitalSignature)) {
                    $digitalSignature = $true
                }
            }
            if (-not $digitalSignature) { throw "Client certificate must permit digital signatures." }
            if ([string]::IsNullOrWhiteSpace($ClientCaCertificatePath) -or
                -not (Test-Path -LiteralPath $ClientCaCertificatePath -PathType Leaf)) {
                throw "ClientCaCertificatePath must point to the trusted client CA root certificate."
            }
            $clientCa = [Security.Cryptography.X509Certificates.X509Certificate2]::new($ClientCaCertificatePath)
            try {
                $chain = [Security.Cryptography.X509Certificates.X509Chain]::new()
                $chain.ChainPolicy.TrustMode = [Security.Cryptography.X509Certificates.X509ChainTrustMode]::CustomRootTrust
                $chain.ChainPolicy.CustomTrustStore.Add($clientCa)
                $chain.ChainPolicy.RevocationMode = [Security.Cryptography.X509Certificates.X509RevocationMode]::NoCheck
                if (-not $chain.Build($certificate)) {
                    throw "Client certificate does not chain to the configured trusted CA root."
                }
            } finally {
                if ($null -ne $chain) { $chain.Dispose() }
                $clientCa.Dispose()
            }

            $fingerprint = [Convert]::ToHexString(
                [Security.Cryptography.SHA256]::HashData($certificate.RawData)
            )
        } finally {
            $certificate.Dispose()
        }

        if ($revoked -ccontains $DeviceId) {
            throw "Device is revoked. Use the explicit ReEnroll action with a newly issued certificate."
        }

        if (-not ($approved | Where-Object { $_.DeviceId -ceq $DeviceId }) -and $approved.Count -ge 1024) {
            throw "The device registry has reached its 1024-device limit."
        }
        if ($requestedAction -eq "Approve" -and $revoked.Count -ge 4096 -and $revoked -cnotcontains $DeviceId) {
            throw "The device revocation registry has reached its 4096-entry limit."
        }
        $approved = @($approved | Where-Object { $_.DeviceId -cne $DeviceId })
        $approved += [pscustomobject]@{
            DeviceId = $DeviceId
            CertificateSha256 = $fingerprint
            ApprovedAtUtc = [DateTimeOffset]::UtcNow.ToString("O")
            LastSeenUtc = [DateTimeOffset]::UtcNow.ToString("O")
        }
        $document = [pscustomobject]@{
            SchemaVersion = 1
            Approved = $approved
            Revoked = $revoked
        }
        Save-Registry $document
        Write-Output "$($requestedAction.ToUpperInvariant()): $DeviceId"
        Write-Output "Certificate SHA-256: $fingerprint"
        Write-Warning "Restart the INFINITY Windows Companion service to load this administrator change."
    }

    "Revoke" {
        Assert-DeviceId $DeviceId
        if ($revoked -cnotcontains $DeviceId -and $revoked.Count -ge 4096) {
            throw "The device revocation registry has reached its 4096-entry limit."
        }
        $approved = @($approved | Where-Object { $_.DeviceId -cne $DeviceId })
        if ($revoked -cnotcontains $DeviceId) { $revoked += $DeviceId }
        $document = [pscustomobject]@{
            SchemaVersion = 1
            Approved = $approved
            Revoked = $revoked
        }
        Save-Registry $document
        Write-Output "REVOKED: $DeviceId"
        Write-Warning "Restart the INFINITY Windows Companion service to load this administrator change. Device self-revocation is immediate."
    }
}
