$ErrorActionPreference = "Stop"

$installer = Join-Path $PSScriptRoot "Install-INFINITYCompanion.ps1"
$tokens = $null
$parseErrors = $null
$ast = [System.Management.Automation.Language.Parser]::ParseFile($installer, [ref]$tokens, [ref]$parseErrors)
if ($parseErrors.Count -gt 0) {
    throw "Installer has PowerShell parse errors: $($parseErrors -join '; ')"
}

$policyAst = $ast.Find({
    param($node)
    $node -is [System.Management.Automation.Language.FunctionDefinitionAst] -and
        $node.Name -eq "Resolve-RestrictedRemoteAddress"
}, $true)
if ($null -eq $policyAst) {
    throw "Resolve-RestrictedRemoteAddress was not found in the installer."
}

# Load only the real policy function; never execute installer side effects in this test.
Invoke-Expression $policyAst.Extent.Text

# Static ordering guards: reject/prompt-check the supplied PFX before persisting it or installing binaries.
$installerText = Get-Content -LiteralPath $installer -Raw
$certificateLoad = $installerText.IndexOf('$certificate = [System.Security.Cryptography.X509Certificates.X509Certificate2]::new(')
$pfxPersist = $installerText.IndexOf('Copy-Item -LiteralPath $pfxSource -Destination $pfxTarget -Force')
if ($certificateLoad -lt 0 -or $pfxPersist -lt 0 -or $certificateLoad -ge $pfxPersist) {
    throw "The installer must validate the source PFX before copying it into ProgramData."
}
if ($installerText.Contains('"start=", "demand"') -or $installerText.Contains('"start=", "delayed-auto"')) {
    throw "The Companion service must remain disabled until least-privilege service-token validation passes."
}
if (-not $installerText.Contains('"start=", "disabled"')) {
    throw "The Companion service must be configured DISABLED before the identity migration is validated."
}
$firewallRemoval = $installerText.IndexOf('Remove-NetFirewallRule -DisplayName $firewallRule')
$existingServiceDisable = $installerText.IndexOf('Invoke-Sc @("config", $serviceName, "start=", "disabled")')
$existingServiceStop = $installerText.IndexOf('Stop-Service -Name $serviceName -Force')
$activationGuard = $installerText.IndexOf('if ($StartService)')
$activationRefusal = $installerText.IndexOf('activation is blocked', [StringComparison]::OrdinalIgnoreCase)
$firstFilesystemMutation = $installerText.IndexOf('New-Item -ItemType Directory')
if ($firewallRemoval -lt 0 -or $existingServiceDisable -lt 0 -or $existingServiceStop -lt 0 -or
    $activationGuard -lt $existingServiceDisable -or $activationGuard -gt $firstFilesystemMutation -or
    $activationRefusal -lt $activationGuard -or $firewallRemoval -gt $existingServiceDisable) {
    throw "The installer must remove the inbound rule, disable/stop any existing instance, and reject activation before writing installation files."
}
if ($existingServiceDisable -gt $certificateLoad -or $existingServiceStop -gt $certificateLoad) {
    throw "An older Companion instance must be disabled and stopped before PFX validation or installation work."
}
if ($installerText.Contains('Invoke-Sc @("start", $serviceName)') -or
    $installerText.Contains('New-NetFirewallRule')) {
    throw "The installer must not start the LocalSystem service or create an inbound firewall rule."
}
if ($installerText.Contains('/T /C')) {
    throw "Recursive service-SID ACL provisioning must fail on the first icacls error; /C is not permitted."
}
if (-not $installerText.Contains('$configRoot = Join-Path $dataRoot "Configuration"') -or
    -not $installerText.Contains('$auditRoot = Join-Path $dataRoot "Audit"') -or
    -not $installerText.Contains('$transferRoot = Join-Path $dataRoot "Transfers"') -or
    -not $installerText.Contains('$pfxTarget = Join-Path $configRoot "server.pfx"') -or
    -not $installerText.Contains('$secretPath = Join-Path $configRoot "server-password.dpapi"')) {
    throw "PFX and DPAPI material must be isolated in the Configuration directory."
}
if (-not $installerText.Contains('INFINITY_AUDIT_DIRECTORY') -or
    -not $installerText.Contains('INFINITY_TRANSFER_DIRECTORY')) {
    throw "Audit and transfer stores must use dedicated directories."
}
if (-not $installerText.Contains('Invoke-Sc @("sidtype", $serviceName, "unrestricted")') -or
    -not $installerText.Contains('sc.exe showsid $serviceName') -or
    -not $installerText.Contains('INFINITY_SERVICE_SID", $null, "Machine')) {
    throw "The installer must enable and persist the SCM-assigned service SID."
}
foreach ($grant in @(
    'Grant-ServiceSidAccess -Path $dataRoot -Rights "RX"',
    'Grant-ServiceSidAccess -Path $installRoot -Rights "RX"',
    'Grant-ServiceSidAccess -Path $configRoot -Rights "R"',
    'Grant-ServiceSidAccess -Path $auditRoot -Rights "M"',
    'Grant-ServiceSidAccess -Path $transferRoot -Rights "F"'
)) {
    if (-not $installerText.Contains($grant)) {
        throw "Missing least-privilege service SID ACL grant: $grant"
    }
}
if ($installerText.Contains('Grant-ServiceSidAccess -Path $dataRoot -Rights "M"') -or
    $installerText.Contains('Grant-ServiceSidAccess -Path $dataRoot -Rights "F"')) {
    throw "The shared ProgramData parent must never grant service SID write access."
}
if (-not $installerText.Contains('foreach ($directory in @($dataRoot, $configRoot, $auditRoot, $transferRoot))')) {
    throw "Each data directory must receive an explicit protected ACL."
}

if (-not $installerText.Contains('KeySize -ge 256') -or
    -not $installerText.Contains('KeySize -ge 2048') -or
    -not $installerText.Contains('1.2.840.113549.1.1.5')) {
    throw "The installer must reject undersized keys and legacy SHA-1 signatures."
}
# Service activation remains intentionally absent until the virtual/restricted
# SCM token integration tests pass. The installer must remove stale firewall rules.
if (-not $installerText.Contains('Remove-NetFirewallRule -DisplayName $firewallRule')) {
    throw "The installer must remove any stale inbound firewall rule while activation is blocked."
}


function Assert-Accepted([string]$Value, [string]$Expected) {
    $actual = [string]::Join(",", [string[]](Resolve-RestrictedRemoteAddress -Value $Value))
    if ($actual -ne $Expected) {
        throw "Expected '$Value' to normalize to '$Expected'; received '$actual'."
    }
}

function Assert-Rejected([string]$Value) {
    $rejected = $false
    try {
        Resolve-RestrictedRemoteAddress -Value $Value | Out-Null
    } catch {
        $rejected = $true
    }
    if (-not $rejected) {
        throw "Expected RemoteAddress '$Value' to be rejected."
    }
}

Assert-Accepted "LocalSubnet" "LocalSubnet"
Assert-Accepted "10.0.0.8" "10.0.0.8"
Assert-Accepted "172.20.10.5" "172.20.10.5"
Assert-Accepted "192.168.1.9" "192.168.1.9"
Assert-Accepted "100.64.12.34" "100.64.12.34"
Assert-Accepted "fd12:3456:789a::5" "fd12:3456:789a::5"

Assert-Rejected "Any"
Assert-Rejected "Internet"
Assert-Rejected "Intranet"
Assert-Rejected "0.0.0.0"
Assert-Rejected "8.8.8.8"
Assert-Rejected "127.0.0.1"
Assert-Rejected "169.254.1.10"
Assert-Rejected "example.com"
Assert-Rejected "10.0.0.0/8"
Assert-Rejected ""

Write-Host "Companion installer firewall-scope policy tests passed." -ForegroundColor Green
