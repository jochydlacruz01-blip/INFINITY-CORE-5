param(
    [Parameter(Mandatory = $true)]
    [string]$ProbePublishDirectory
)

$ErrorActionPreference = "Stop"
$identity = [System.Security.Principal.WindowsIdentity]::GetCurrent()
$principal = [System.Security.Principal.WindowsPrincipal]::new($identity)
if (-not $principal.IsInRole([System.Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw "The SCM identity probe requires an elevated Windows CI runner."
}

$probeId = [guid]::NewGuid().ToString("N")
$serviceName = "INFINITYIdentityProbe$probeId"
$accountName = "NT SERVICE\$serviceName"
$parentRoot = Join-Path $env:ProgramData "INFINITYIdentityProbe-$probeId"
$root = Join-Path $parentRoot "Data"
$binRoot = Join-Path $root "Bin"
$configRoot = Join-Path $root "Configuration"
$auditRoot = Join-Path $root "Audit"
$transferRoot = Join-Path $root "Transfers"
$privateRoot = Join-Path $root "Private"
$resultsRoot = Join-Path $root "Results"
$programFilesTestRoot = Join-Path $root "ProgramFilesTest"
$resultsPath = Join-Path $resultsRoot "results.json"
$readyPath = Join-Path $resultsRoot "ready.flag"
$eventName = "Global\INFINITY.ServiceIdentityProbe.$probeId"
$serviceCreated = $false

function Invoke-Sc([string[]]$Arguments) {
    & sc.exe @Arguments
    if ($LASTEXITCODE -ne 0) { throw "sc.exe failed ($LASTEXITCODE): $($Arguments -join ' ')" }
}

function Set-ProbeDirectoryAcl(
    [string]$Path,
    [System.Security.Principal.SecurityIdentifier]$ServiceSid,
    [System.Security.AccessControl.FileSystemRights]$ServiceRights,
    [bool]$GrantService
) {
    $acl = [System.Security.AccessControl.DirectorySecurity]::new()
    $acl.SetAccessRuleProtection($true, $false)
    $acl.SetOwner([System.Security.Principal.SecurityIdentifier]::new("S-1-5-32-544"))
    $inherit = [System.Security.AccessControl.InheritanceFlags]::ContainerInherit -bor [System.Security.AccessControl.InheritanceFlags]::ObjectInherit
    $none = [System.Security.AccessControl.PropagationFlags]::None
    $allow = [System.Security.AccessControl.AccessControlType]::Allow
    foreach ($sid in @(
        [System.Security.Principal.SecurityIdentifier]::new("S-1-5-18"),
        [System.Security.Principal.SecurityIdentifier]::new("S-1-5-32-544")
    )) {
        $acl.AddAccessRule([System.Security.AccessControl.FileSystemAccessRule]::new(
            $sid, [System.Security.AccessControl.FileSystemRights]::FullControl, $inherit, $none, $allow))
    }
    if ($GrantService) {
        $acl.AddAccessRule([System.Security.AccessControl.FileSystemAccessRule]::new(
            $ServiceSid, $ServiceRights, $inherit, $none, $allow))
    }
    Set-Acl -LiteralPath $Path -AclObject $acl
}

try {
    foreach ($directory in @($parentRoot, $root, $binRoot, $configRoot, $auditRoot, $transferRoot, $privateRoot, $resultsRoot, $programFilesTestRoot)) {
        New-Item -ItemType Directory -Force -Path $directory | Out-Null
    }

    $probeExe = Join-Path $ProbePublishDirectory "Infinity.ServiceIdentityProbe.exe"
    if (-not (Test-Path -LiteralPath $probeExe -PathType Leaf)) {
        throw "The self-contained service identity probe executable is missing: $probeExe"
    }

    $initialBinPath = '"{0}" --service-name "{1}" --root "{2}" --results "{3}" --event-name "{4}" --service-sid "PENDING" --program-files-test "{5}"' -f $probeExe, $serviceName, $root, $resultsPath, $eventName, $programFilesTestRoot
    Invoke-Sc @("create", $serviceName, "binPath=", $initialBinPath, "start=", "demand")
    $serviceCreated = $true
    Invoke-Sc @("sidtype", $serviceName, "restricted")
    $serviceSid = ([System.Security.Principal.NTAccount]::new("NT SERVICE", $serviceName)).Translate([System.Security.Principal.SecurityIdentifier])

    Set-ProbeDirectoryAcl -Path $parentRoot -ServiceSid $serviceSid -ServiceRights ([System.Security.AccessControl.FileSystemRights]::ReadAndExecute) -GrantService $true
    Set-ProbeDirectoryAcl -Path $root -ServiceSid $serviceSid -ServiceRights ([System.Security.AccessControl.FileSystemRights]::ReadAndExecute) -GrantService $true
    Set-ProbeDirectoryAcl -Path $binRoot -ServiceSid $serviceSid -ServiceRights ([System.Security.AccessControl.FileSystemRights]::ReadAndExecute) -GrantService $true
    Set-ProbeDirectoryAcl -Path $configRoot -ServiceSid $serviceSid -ServiceRights ([System.Security.AccessControl.FileSystemRights]::ReadAndExecute) -GrantService $true
    Set-ProbeDirectoryAcl -Path $auditRoot -ServiceSid $serviceSid -ServiceRights ([System.Security.AccessControl.FileSystemRights]::Modify) -GrantService $true
    Set-ProbeDirectoryAcl -Path $transferRoot -ServiceSid $serviceSid -ServiceRights ([System.Security.AccessControl.FileSystemRights]::FullControl) -GrantService $true
    Set-ProbeDirectoryAcl -Path $privateRoot -ServiceSid $serviceSid -ServiceRights ([System.Security.AccessControl.FileSystemRights]::Read) -GrantService $false
    Set-ProbeDirectoryAcl -Path $resultsRoot -ServiceSid $serviceSid -ServiceRights ([System.Security.AccessControl.FileSystemRights]::Modify) -GrantService $true
    Set-ProbeDirectoryAcl -Path $programFilesTestRoot -ServiceSid $serviceSid -ServiceRights ([System.Security.AccessControl.FileSystemRights]::ReadAndExecute) -GrantService $true

    Get-ChildItem -LiteralPath $ProbePublishDirectory -Force | Copy-Item -Destination $binRoot -Recurse -Force
    Set-Content -LiteralPath (Join-Path $configRoot "config.txt") -Value "infinity-probe-config" -NoNewline
    Set-Content -LiteralPath (Join-Path $privateRoot "ca-private.key") -Value "private-key-must-not-be-readable" -NoNewline
    Set-Content -LiteralPath (Join-Path $programFilesTestRoot "program.marker") -Value "program-read-only" -NoNewline
    Set-Content -LiteralPath (Join-Path $binRoot "probe.marker") -Value "binary-read-only" -NoNewline

    $sidTypeOutput = & sc.exe qsidtype $serviceName 2>&1 | Out-String
    if ($LASTEXITCODE -ne 0 -or $sidTypeOutput -notmatch "RESTRICTED") {
        throw "SCM did not confirm SERVICE_SID_TYPE_RESTRICTED: $sidTypeOutput"
    }
    $showsidOutput = & sc.exe showsid $serviceName 2>&1 | Out-String
    if ($LASTEXITCODE -ne 0 -or $showsidOutput -notmatch [regex]::Escape($serviceSid.Value)) {
        throw "SCM did not return the expected service SID: $showsidOutput"
    }

    $binPath = '"{0}" --service-name "{1}" --root "{2}" --results "{3}" --event-name "{4}" --service-sid "{5}" --program-files-test "{6}"' -f (Join-Path $binRoot "Infinity.ServiceIdentityProbe.exe"), $serviceName, $root, $resultsPath, $eventName, $serviceSid.Value, $programFilesTestRoot
    Invoke-Sc @("config", $serviceName, "binPath=", $binPath, "start=", "demand", "obj=", $accountName)
    Invoke-Sc @("start", $serviceName)

    Add-Type -TypeDefinition @"
using System;
using System.Runtime.InteropServices;
public static class InfinityProbeEventNative {
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true, EntryPoint = "OpenEventW")]
    public static extern IntPtr OpenEvent(uint desiredAccess, bool inheritHandle, string name);
    [DllImport("kernel32.dll", SetLastError = true, EntryPoint = "SetEvent")]
    public static extern bool SetEvent(IntPtr handle);
    [DllImport("kernel32.dll", SetLastError = true, EntryPoint = "CloseHandle")]
    public static extern bool CloseHandle(IntPtr handle);
}
"@

    $deadline = (Get-Date).AddSeconds(60)
    $eventSignalled = $false
    do {
        if ((Test-Path -LiteralPath $readyPath) -and -not $eventSignalled) {
            $handle = [InfinityProbeEventNative]::OpenEvent(0x00100002, $false, $eventName)
            if ($handle -eq [IntPtr]::Zero) {
                $errorCode = [Runtime.InteropServices.Marshal]::GetLastWin32Error()
                throw "Administrator could not open the probe global event (Win32 $errorCode)."
            }
            try {
                if (-not [InfinityProbeEventNative]::SetEvent($handle)) {
                    $errorCode = [Runtime.InteropServices.Marshal]::GetLastWin32Error()
                    throw "Administrator could not signal the probe global event (Win32 $errorCode)."
                }
                $eventSignalled = $true
            } finally {
                [void][InfinityProbeEventNative]::CloseHandle($handle)
            }
        }

        $service = Get-Service -Name $serviceName -ErrorAction SilentlyContinue
        if ($null -ne $service -and $service.Status -eq "Stopped") { break }
        Start-Sleep -Milliseconds 250
    } while ((Get-Date) -lt $deadline)

    $service = Get-Service -Name $serviceName -ErrorAction SilentlyContinue
    if ($null -eq $service -or $service.Status -ne "Stopped") {
        throw "The restricted virtual-account probe service did not stop within 60 seconds."
    }
    if (-not (Test-Path -LiteralPath $resultsPath -PathType Leaf)) {
        throw "The probe service stopped without writing its results report."
    }

    $report = Get-Content -LiteralPath $resultsPath -Raw | ConvertFrom-Json -AsHashtable
    $requiredChecks = @(
        "non_system", "non_admin", "non_interactive", "service_sid_present",
        "restricted_service_sid_present", "write_restricted_sid_present", "config_read",
        "config_write_denied", "audit_modify", "transfer_full_control", "private_key_denied",
        "shared_parent_write_denied", "program_files_read", "program_files_write_denied",
        "binary_directory_read", "binary_directory_write_denied", "loopback_network_bind",
        "global_event_create_and_admin_signal"
    )
    $failedChecks = @($requiredChecks | Where-Object { -not $report.checks[$_] })
    if ($failedChecks.Count -gt 0) {
        $details = $report.details | ConvertTo-Json -Depth 8
        throw "Restricted SCM token probe failed checks: $($failedChecks -join ', '). Details: $details"
    }

    Write-Host "Virtual account and SERVICE_SID_TYPE_RESTRICTED probe passed: $($requiredChecks.Count) security checks." -ForegroundColor Green
    Write-Host "Probe token SID: $($report.token.userSid)"
    Write-Host "Restricted SIDs: $($report.token.restrictedSids -join ', ')"
}
finally {
    if ($serviceCreated) {
        try {
            $service = Get-Service -Name $serviceName -ErrorAction SilentlyContinue
            if ($null -ne $service -and $service.Status -ne "Stopped") {
                Stop-Service -Name $serviceName -Force
                $service.WaitForStatus("Stopped", [TimeSpan]::FromSeconds(20))
            }
        } catch { }
        try { & sc.exe delete $serviceName | Out-Null } catch { }
    }
    if (Test-Path -LiteralPath $parentRoot) {
        try { Remove-Item -LiteralPath $parentRoot -Recurse -Force -ErrorAction Stop } catch {
            Write-Warning "Could not remove probe directory ${parentRoot}: $($_.Exception.Message)"
        }
    }
}
