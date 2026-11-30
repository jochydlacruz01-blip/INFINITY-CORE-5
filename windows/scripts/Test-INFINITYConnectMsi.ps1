[CmdletBinding()]
param([Parameter(Mandatory = $true)][string]$MsiPath)
$ErrorActionPreference = "Stop"
$resolvedMsi = (Resolve-Path -LiteralPath $MsiPath).Path
if (-not [Environment]::Is64BitOperatingSystem) { throw "The INFINITY CONNECT x64 MSI smoke test requires 64-bit Windows." }
$installRoot = Join-Path $env:ProgramFiles "INFINITY"
$companionDir = Join-Path $installRoot "Windows Companion"
$desktopDir = Join-Path $installRoot "Windows Companion Desktop"
$wizardDir = Join-Path $installRoot "Connect Installer"
$wizardExe = Join-Path $wizardDir "INFINITY-Connect-Installer.exe"
$shortcut = Join-Path $env:ProgramData "Microsoft\Windows\Start Menu\Programs\INFINITY CONNECT\INFINITY CONNECT.lnk"
$registryPath = "HKLM:\Software\INFINITY\CONNECT"
$logRoot = Join-Path $env:TEMP "INFINITY-CONNECT-MSI-SmokeTest"
New-Item -ItemType Directory -Force -Path $logRoot | Out-Null
$installLog = Join-Path $logRoot "install.log"
$uninstallLog = Join-Path $logRoot "uninstall.log"
$installed = $false
function Invoke-Msi {
    param([Parameter(Mandatory = $true)][string[]]$Arguments,[Parameter(Mandatory = $true)][string]$Operation)
    $process = Start-Process -FilePath "msiexec.exe" -ArgumentList $Arguments -Wait -PassThru -NoNewWindow
    if ($process.ExitCode -notin @(0, 3010)) { throw "MSI $Operation failed with exit code $($process.ExitCode). See $logRoot." }
}
try {
    Write-Host "Installing INFINITY CONNECT MSI silently for CI verification..."
    Invoke-Msi -Arguments @("/i", "`"$resolvedMsi`"", "/qn", "/norestart", "/l*v", "`"$installLog`"") -Operation "install"
    $installed = $true
    foreach ($directory in @($companionDir, $desktopDir, $wizardDir)) {
        if (-not (Test-Path -LiteralPath $directory -PathType Container)) { throw "Expected MSI payload directory was not installed: $directory" }
        $payloadFiles = @(Get-ChildItem -LiteralPath $directory -File -Recurse -ErrorAction Stop)
        if ($payloadFiles.Count -eq 0) { throw "MSI payload directory is empty: $directory" }
    }
    if (-not (Test-Path -LiteralPath $wizardExe -PathType Leaf)) { throw "The graphical installer wizard executable is missing." }
    if (-not (Test-Path -LiteralPath $shortcut -PathType Leaf)) { throw "The INFINITY CONNECT Start Menu shortcut is missing." }
    $marker = Get-ItemProperty -LiteralPath $registryPath -Name "PayloadInstalled" -ErrorAction Stop
    if ([int]$marker.PayloadInstalled -ne 1) { throw "The MSI installation marker has an unexpected value." }
    Write-Host "Install verified. Testing clean uninstall..."
    Invoke-Msi -Arguments @("/x", "`"$resolvedMsi`"", "/qn", "/norestart", "/l*v", "`"$uninstallLog`"") -Operation "uninstall"
    $installed = $false
    if (Test-Path -LiteralPath $registryPath) { throw "The registry marker remained after uninstall." }
    if (Test-Path -LiteralPath $shortcut) { throw "The Start Menu shortcut remained after uninstall." }
    foreach ($directory in @($companionDir, $desktopDir, $wizardDir)) {
        if (Test-Path -LiteralPath $directory -PathType Container) {
            $remainingFiles = @(Get-ChildItem -LiteralPath $directory -File -Recurse -ErrorAction SilentlyContinue)
            if ($remainingFiles.Count -gt 0) { throw "Files remain after uninstall under: $directory" }
        }
    }
    Write-Host "INFINITY CONNECT MSI install/uninstall smoke test passed."
} catch {
    if ($installed) {
        Write-Warning "Attempting MSI cleanup after failed smoke test..."
        try { Invoke-Msi -Arguments @("/x", "`"$resolvedMsi`"", "/qn", "/norestart", "/l*v", "`"$uninstallLog`"") -Operation "cleanup" }
        catch { Write-Warning "Cleanup failed. Review logs under $logRoot." }
    }
    throw
}
