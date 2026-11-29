#requires -Version 7.4
#requires -RunAsAdministrator
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$PublishDirectory,
    [Parameter(Mandatory)][string]$ServerCertificatePfx,
    [Parameter(Mandatory)][string]$BindAddress,
    [Parameter(Mandatory)][guid]$DeviceId,
    [ValidateRange(1024, 65535)][int]$Port = 7443,
    [string]$CertificateHostName,
    [string]$RemoteAddress = "LocalSubnet",
    [switch]$StartService
)

$ErrorActionPreference = "Stop"

function Resolve-RestrictedRemoteAddress([string]$Value) {
    $entries = @($Value -split "," | ForEach-Object { $_.Trim() } | Where-Object { $_.Length -gt 0 })
    if ($entries.Count -eq 0) { throw "RemoteAddress must contain LocalSubnet or explicit private/VPN IP addresses." }

    $validated = [System.Collections.Generic.List[string]]::new()
    foreach ($entry in $entries) {
        if ($entry -ieq "LocalSubnet") {
            $validated.Add("LocalSubnet")
            continue
        }
        if ($entry -match "/") {
            throw "RemoteAddress CIDR ranges are not accepted by this installer. Supply LocalSubnet or explicit private/VPN IP addresses."
        }

        $remoteIp = $null
        if (-not [System.Net.IPAddress]::TryParse($entry, [ref]$remoteIp)) {
            throw "RemoteAddress entry '$entry' is invalid. DNS names and broad firewall aliases are not accepted."
        }
        $bytes = $remoteIp.GetAddressBytes()
        $isPrivate = [System.Net.IPAddress]::IsLoopback($remoteIp)
        if ($remoteIp.AddressFamily -eq [System.Net.Sockets.AddressFamily]::InterNetwork) {
            $isPrivate = $bytes[0] -eq 10 -or
                ($bytes[0] -eq 172 -and $bytes[1] -ge 16 -and $bytes[1] -le 31) -or
                ($bytes[0] -eq 192 -and $bytes[1] -eq 168) -or
                ($bytes[0] -eq 100 -and $bytes[1] -ge 64 -and $bytes[1] -le 127)
        } elseif ($remoteIp.AddressFamily -eq [System.Net.Sockets.AddressFamily]::InterNetworkV6) {
            $isPrivate = ($bytes[0] -band 0xFE) -eq 0xFC
        }
        if (-not $isPrivate) {
            throw "RemoteAddress '$entry' is not a private/VPN address. Public, loopback, link-local and unspecified scopes are rejected."
        }
        $validated.Add($remoteIp.ToString())
    }
    return ,$validated.ToArray()
}
$serviceName = "INFINITY Windows Companion"
$firewallRule = "INFINITY Windows Companion HTTPS"
$installRoot = Join-Path $env:ProgramFiles "INFINITY\Windows Companion"
$dataRoot = Join-Path $env:ProgramData "INFINITY\WindowsCompanion"
$configRoot = Join-Path $dataRoot "Configuration"
$auditRoot = Join-Path $dataRoot "Audit"
$transferRoot = Join-Path $dataRoot "Transfers"
$exeName = "Infinity.WindowsCompanion.exe"

function Invoke-Sc([string[]]$Arguments) {
    & sc.exe @Arguments
    if ($LASTEXITCODE -ne 0) { throw "sc.exe failed ($LASTEXITCODE): $($Arguments -join ' ')" }
}

function Remove-ExistingFirewallRule([string]$DisplayName) {
    if ([string]::IsNullOrWhiteSpace($DisplayName)) {
        throw "A firewall display name is required for safe cleanup."
    }
    try {
        $matchingRules = @(Get-NetFirewallRule -ErrorAction Stop | Where-Object { $_.DisplayName -ieq $DisplayName })
        if ($matchingRules.Count -gt 0) {
            $matchingRules | Remove-NetFirewallRule -ErrorAction Stop
        }
        $remainingRules = @(Get-NetFirewallRule -ErrorAction Stop | Where-Object { $_.DisplayName -ieq $DisplayName })
        if ($remainingRules.Count -gt 0) {
            throw "One or more matching inbound firewall rules remain after removal."
        }
    } catch {
        throw "Could not verify/remove inbound firewall rule '$DisplayName': $($_.Exception.Message)"
    }
}

# First neutralize any older installation, before PFX validation or file replacement.
# Attempt both service shutdown and firewall cleanup even if one operation fails.
$deactivationFailures = [System.Collections.Generic.List[string]]::new()
$existingService = Get-Service -Name $serviceName -ErrorAction SilentlyContinue
if ($null -ne $existingService) {
    try {
        Invoke-Sc @("config", $serviceName, "start=", "disabled")
    } catch {
        $deactivationFailures.Add("disable service: $($_.Exception.Message)")
    }
    try {
        if ($existingService.Status -eq "StopPending") {
            $existingService.WaitForStatus("Stopped", [TimeSpan]::FromSeconds(30))
        } elseif ($existingService.Status -ne "Stopped") {
            Stop-Service -Name $serviceName -Force
            $existingService.WaitForStatus("Stopped", [TimeSpan]::FromSeconds(30))
        }
    } catch {
        $deactivationFailures.Add("stop service: $($_.Exception.Message)")
    }
}
try {
    Remove-ExistingFirewallRule -DisplayName $firewallRule
} catch {
    $deactivationFailures.Add("remove inbound firewall rule: $($_.Exception.Message)")
}
if ($deactivationFailures.Count -gt 0) {
    throw "Refusing installation because the previous Companion instance could not be fully neutralized: $($deactivationFailures -join '; ')"
}

# LocalSystem is not approved for activation. If requested, leave the old instance
# disabled/stopped with its inbound firewall rule removed, then refuse installation.
if ($StartService) {
    throw "INFINITY Companion activation is blocked: the existing service was disabled/stopped and its inbound firewall rule was verified removed. LocalSystem is not an approved runtime identity; complete real SCM-token least-privilege validation before enabling service startup."
}

$validatedRemoteAddresses = Resolve-RestrictedRemoteAddress -Value $RemoteAddress
$address = [System.Net.IPAddress]::Parse($BindAddress)
$octets = $address.GetAddressBytes()
$privateAddress = [System.Net.IPAddress]::IsLoopback($address)
if ($address.AddressFamily -eq [System.Net.Sockets.AddressFamily]::InterNetwork) {
    $privateAddress = $privateAddress -or $octets[0] -eq 10 -or
        ($octets[0] -eq 172 -and $octets[1] -ge 16 -and $octets[1] -le 31) -or
        ($octets[0] -eq 192 -and $octets[1] -eq 168) -or
        ($octets[0] -eq 100 -and $octets[1] -ge 64 -and $octets[1] -le 127)
} elseif ($address.AddressFamily -eq [System.Net.Sockets.AddressFamily]::InterNetworkV6) {
    $privateAddress = $privateAddress -or (($octets[0] -band 0xFE) -eq 0xFC)
}
if (-not $privateAddress) { throw "BindAddress must be loopback, RFC1918, CGNAT or IPv6 ULA. Public and link-local addresses are rejected." }
if ($DeviceId -eq [guid]::Empty) { throw "DeviceId must be a non-empty GUID." }
if (-not [System.Net.IPAddress]::IsLoopback($address) -and
    -not (Get-NetIPAddress -IPAddress $BindAddress -ErrorAction SilentlyContinue)) {
    throw "BindAddress is not assigned to a local network interface."
}
if ([string]::IsNullOrWhiteSpace($CertificateHostName)) { $CertificateHostName = $BindAddress }

$publish = (Resolve-Path -LiteralPath $PublishDirectory).Path
$sourceExe = Join-Path $publish $exeName
if (-not (Test-Path -LiteralPath $sourceExe -PathType Leaf)) { throw "Published executable not found: $sourceExe" }
$pfxSource = (Resolve-Path -LiteralPath $ServerCertificatePfx).Path
if (-not (Test-Path -LiteralPath $pfxSource -PathType Leaf)) { throw "PFX file not found." }

$pfxTarget = Join-Path $configRoot "server.pfx"

# The password is encrypted with machine-scope DPAPI; plaintext is never written to the registry or disk.
$protectedAssembly = Join-Path $publish "System.Security.Cryptography.ProtectedData.dll"
if (Test-Path -LiteralPath $protectedAssembly) { Add-Type -Path $protectedAssembly }
$securePassword = Read-Host "PFX password (stored only as machine-DPAPI ciphertext)" -AsSecureString
$pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($securePassword)
$passwordBytes = $null
$protectedBytes = $null
$plainPassword = $null
try {
    $plainPassword = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer)
    $passwordBytes = [Text.UTF8Encoding]::new($false, $true).GetBytes($plainPassword)
    $certificate = [System.Security.Cryptography.X509Certificates.X509Certificate2]::new(
        $pfxSource,
        $plainPassword,
        [System.Security.Cryptography.X509Certificates.X509KeyStorageFlags]::EphemeralKeySet)
    try {
        $ekuRaw = $certificate.Extensions | Where-Object { $_.Oid.Value -eq "2.5.29.37" } | Select-Object -First 1
        $sanRaw = $certificate.Extensions | Where-Object { $_.Oid.Value -eq "2.5.29.17" } | Select-Object -First 1
        if ($null -eq $ekuRaw -or $null -eq $sanRaw) {
            throw "PFX certificate must contain serverAuth EKU and subjectAltName."
        }
        $eku = [System.Security.Cryptography.X509Certificates.X509EnhancedKeyUsageExtension]::new($ekuRaw, $ekuRaw.Critical)
        $serverEku = @($eku.EnhancedKeyUsages | Where-Object { $_.Value -eq "1.3.6.1.5.5.7.3.1" }).Count -gt 0
        $keyUsageRaw = $certificate.Extensions | Where-Object { $_.Oid.Value -eq "2.5.29.15" } | Select-Object -First 1
        $allowsDigitalSignature = $true
        if ($null -ne $keyUsageRaw) {
            $keyUsage = [System.Security.Cryptography.X509Certificates.X509KeyUsageExtension]::new($keyUsageRaw, $keyUsageRaw.Critical)
            $allowsDigitalSignature = $keyUsage.KeyUsages.HasFlag([System.Security.Cryptography.X509Certificates.X509KeyUsageFlags]::DigitalSignature)
        }
        $san = [System.Security.Cryptography.X509Certificates.X509SubjectAlternativeNameExtension]::new($sanRaw, $sanRaw.Critical)
        $expectedIp = $null
        $hostMatches = $false
        if ([System.Net.IPAddress]::TryParse($CertificateHostName, [ref]$expectedIp)) {
            $hostMatches = @($san.EnumerateIPAddresses() | ForEach-Object { $_.ToString() }) -contains $expectedIp.ToString()
        } else {
            $hostMatches = @($san.EnumerateDnsNames()) -contains $CertificateHostName
        }
        $ecdsaPublicKey = [System.Security.Cryptography.X509Certificates.ECDsaCertificateExtensions]::GetECDsaPublicKey($certificate)
        $rsaPublicKey = [System.Security.Cryptography.X509Certificates.RSACertificateExtensions]::GetRSAPublicKey($certificate)
        try {
            $strongPublicKey = ($null -ne $ecdsaPublicKey -and $ecdsaPublicKey.KeySize -ge 256) -or
                ($null -ne $rsaPublicKey -and $rsaPublicKey.KeySize -ge 2048)
        } finally {
            if ($null -ne $ecdsaPublicKey) { $ecdsaPublicKey.Dispose() }
            if ($null -ne $rsaPublicKey) { $rsaPublicKey.Dispose() }
        }
        $weakSignatureOids = @("1.2.840.113549.1.1.4", "1.2.840.113549.1.1.5", "1.2.840.10045.4.1")
        $strongSignature = $certificate.SignatureAlgorithm.Value -notin $weakSignatureOids

        $now = [DateTime]::UtcNow
        if (-not $certificate.HasPrivateKey -or
            $now -lt $certificate.NotBefore.ToUniversalTime() -or
            $now -gt $certificate.NotAfter.ToUniversalTime() -or
            -not $serverEku -or -not $allowsDigitalSignature -or -not $hostMatches -or
            -not $strongPublicKey -or -not $strongSignature) {
            throw "PFX must contain a current TLS server certificate/private key with serverAuth EKU, digitalSignature usage, SAN matching CertificateHostName, ECDSA >= 256 or RSA >= 2048, and a non-SHA1/MD5 signature."
        }
        Write-Host "TLS server certificate SHA-256: $($certificate.GetCertHashString([System.Security.Cryptography.HashAlgorithmName]::SHA256))"
    } finally {
        $certificate.Dispose()
    }

    # Do not persist an unvalidated PFX or install binaries until the supplied certificate
    # has passed password, private-key, validity, EKU, key-usage and SAN checks.
    New-Item -ItemType Directory -Force -Path $installRoot, $dataRoot, $configRoot, $auditRoot, $transferRoot | Out-Null

    # Keep the shared parent non-writable by the service. Each runtime data class has
    # its own protected ACL so later service-SID grants cannot expose the PFX/DPAPI files.
    foreach ($directory in @($dataRoot, $configRoot, $auditRoot, $transferRoot)) {
        & icacls.exe $directory /inheritance:r /grant:r "*S-1-5-18:(OI)(CI)F" "*S-1-5-32-544:(OI)(CI)F" | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "Could not secure Companion data directory ACL: $directory" }
    }
    Copy-Item -Path (Join-Path $publish "*") -Destination $installRoot -Recurse -Force
    Copy-Item -LiteralPath $pfxSource -Destination $pfxTarget -Force

    $protectedBytes = [System.Security.Cryptography.ProtectedData]::Protect(
        $passwordBytes, $null, [System.Security.Cryptography.DataProtectionScope]::LocalMachine)
    $secretPath = Join-Path $configRoot "server-password.dpapi"
    [IO.File]::WriteAllBytes($secretPath, $protectedBytes)
} finally {
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer)
    if ($passwordBytes) { [System.Security.Cryptography.CryptographicOperations]::ZeroMemory($passwordBytes) }
    if ($protectedBytes) { [System.Security.Cryptography.CryptographicOperations]::ZeroMemory($protectedBytes) }
    $plainPassword = $null
    $securePassword.Dispose()
}

[Environment]::SetEnvironmentVariable("INFINITY_BIND_ADDRESS", $BindAddress, "Machine")
[Environment]::SetEnvironmentVariable("INFINITY_PORT", $Port.ToString(), "Machine")
[Environment]::SetEnvironmentVariable("INFINITY_DEVICE_ID", $DeviceId.ToString("D"), "Machine")
[Environment]::SetEnvironmentVariable("INFINITY_SERVER_CERTIFICATE_PFX", $pfxTarget, "Machine")
[Environment]::SetEnvironmentVariable("INFINITY_SERVER_CERTIFICATE_PASSWORD_FILE", $secretPath, "Machine")
[Environment]::SetEnvironmentVariable("INFINITY_AUDIT_DIRECTORY", $auditRoot, "Machine")
[Environment]::SetEnvironmentVariable("INFINITY_TRANSFER_DIRECTORY", $transferRoot, "Machine")
[Environment]::SetEnvironmentVariable("INFINITY_SERVER_CERTIFICATE_PASSWORD", $null, "Machine")
# Explicitly preserve the fail-closed feature policy on every installation/upgrade.
[Environment]::SetEnvironmentVariable("INFINITY_ENABLE_REMOTE_DISPLAY", "false", "Machine")
[Environment]::SetEnvironmentVariable("INFINITY_ENABLE_REMOTE_INPUT", "false", "Machine")
[Environment]::SetEnvironmentVariable("INFINITY_ENABLE_FILE_TRANSFER", "false", "Machine")

$exe = Join-Path $installRoot $exeName
$existing = Get-Service -Name $serviceName -ErrorAction SilentlyContinue
if ($null -eq $existing) {
    Invoke-Sc @("create", $serviceName, "binPath=", "`"$exe`"", "start=", "disabled", "obj=", "LocalSystem")
} else {
    # The preflight above already stopped and disabled this instance.
    Invoke-Sc @("config", $serviceName, "binPath=", "`"$exe`"", "start=", "disabled", "obj=", "LocalSystem")
}
Invoke-Sc @("description", $serviceName, "Secure INFINITY Companion endpoint; TLS 1.3 mutual authentication required.")
Invoke-Sc @("failure", $serviceName, "reset=", "86400", "actions=", "restart/5000/restart/15000/restart/60000")
Invoke-Sc @("failureflag", $serviceName, "1")

# Enable the service SID as a supplemental token group without changing LocalSystem.
# The service remains disabled and stopped; activation is blocked until real SCM-token tests pass.
Invoke-Sc @("sidtype", $serviceName, "unrestricted")
$sidOutput = & sc.exe showsid $serviceName 2>&1
if ($LASTEXITCODE -ne 0) { throw "Could not resolve the Companion service SID: $($sidOutput -join ' ')" }
$sidMatch = [regex]::Match(
    ($sidOutput -join "`n"),
    'SERVICE SID:\s*(S-1-5-80-(?:\d+-){4}\d+)',
    [System.Text.RegularExpressions.RegexOptions]::IgnoreCase)
if (-not $sidMatch.Success) { throw "SCM did not return a valid INFINITY Companion service SID." }
$serviceSid = $sidMatch.Groups[1].Value
$translatedServiceSid = ([System.Security.Principal.NTAccount]::new("NT SERVICE", $serviceName)).Translate(
    [System.Security.Principal.SecurityIdentifier]).Value
if ($translatedServiceSid -ne $serviceSid) {
    throw "The SCM service SID does not match the NT SERVICE account translation used by the runtime."
}
[Environment]::SetEnvironmentVariable("INFINITY_SERVICE_SID", $null, "Machine") # Remove legacy SID environment override; runtime resolves NT SERVICE identity directly.

function Grant-ServiceSidAccess([string]$Path, [string]$Rights) {
    & icacls.exe $Path /grant:r "*$($serviceSid):(OI)(CI)$Rights" /T | Out-Null
    if ($LASTEXITCODE -ne 0) {
        throw "Could not provision service SID '$serviceSid' with '$Rights' on '$Path'."
    }
}

# The shared ProgramData parent is traversable/readable but never writable by the service.
# Child DACLs are protected and receive narrower grants below.
Grant-ServiceSidAccess -Path $dataRoot -Rights "RX"
# binaries RX, PFX/DPAPI Read, audit Modify (rotation), transfers FullControl.
Grant-ServiceSidAccess -Path $installRoot -Rights "RX"
Grant-ServiceSidAccess -Path $configRoot -Rights "R"
Grant-ServiceSidAccess -Path $auditRoot -Rights "M"
Grant-ServiceSidAccess -Path $transferRoot -Rights "F"

Write-Host "INFINITY Windows Companion installed but remains DISABLED and STOPPED." -ForegroundColor Yellow
Write-Host "No inbound firewall rule was created. Activation is blocked until a virtual/restricted service identity passes real SCM-token tests."
Write-Host "Certificate host: $CertificateHostName"
Write-Host "Service identity: LocalSystem (temporary, not approved for activation); unrestricted service SID is only an ACL principal, not a privilege reduction."
