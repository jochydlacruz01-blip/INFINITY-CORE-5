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

function Assert-Accepted([string]$Value, [string]$Expected) {
    $actual = @(Resolve-RestrictedRemoteAddress -Value $Value) -join ","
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
