#Requires -Version 5.1
#Requires -RunAsAdministrator
param([Parameter(Mandatory)][ValidatePattern('^\d{17}$')][string]$Release)

$ErrorActionPreference = 'Stop'
if ($PSScriptRoot.StartsWith('\\') -or !(Get-NetIPAddress -AddressFamily IPv4 | Where-Object IPAddress -eq '192.168.0.123')) {
    throw 'Run this script on server 192.168.0.123 from its local project folder.'
}
$name = 'LeHoangRobotics Greeting Web'
$root = Join-Path $env:ProgramData 'LeHoangRobotics\GreetingWeb'
$work = Join-Path $root 'work'
$workPrefix = [IO.Path]::GetFullPath($work).TrimEnd('\') + '\'
$stateFile = Join-Path $work 'status.json'
$log = Join-Path $work 'updater-error.log'
$report = Join-Path $PSScriptRoot 'GREETING_WEB_REPAIR_RESULT.txt'
$worker = Join-Path $root 'Run-GreetingRemoteUpdater.ps1'
$source = Join-Path $PSScriptRoot 'Run-GreetingRemoteUpdater.ps1'
$config = Get-Content -LiteralPath (Join-Path $root 'config.json') -Raw | ConvertFrom-Json
$state = Get-Content -LiteralPath $stateFile -Raw | ConvertFrom-Json
$task = Get-ScheduledTask -TaskName $name
if ($state.active -notmatch '^\d{17}$' -or $config.Port -ne 5050 -or $task.Actions.Arguments -notlike "*$worker*") {
    throw 'Existing Greeting Web installation could not be verified.'
}
. $source -FunctionsOnly

function Probe-Greeting([string]$Expected, [int]$Seconds) {
    $deadline = [DateTime]::UtcNow.AddSeconds($Seconds)
    do {
        try {
            if ((Read-GreetingHealth 'http://127.0.0.1:5050/deployment-id.txt').Trim() -eq $Expected) {
                $null = Read-GreetingHealth 'http://127.0.0.1:5050/api/fleet/summary'
                return $true
            }
        } catch { }
        Start-Sleep -Seconds 2
    } while ([DateTime]::UtcNow -lt $deadline)
    $false
}

function Stop-ManagedGreeting {
    $ids = @(Get-NetTCPConnection -LocalPort 5050 -State Listen -ErrorAction SilentlyContinue |
        Select-Object -ExpandProperty OwningProcess -Unique)
    foreach ($id in $ids) {
        $process = Get-CimInstance Win32_Process -Filter "ProcessId=$id"
        if ($process.Name -ne 'dotnet.exe' -or $process.CommandLine -notmatch
                ([regex]::Escape($workPrefix) + '\d{17}\\LeHoangCloudServer\.dll')) {
            throw 'Port 5050 is occupied by another process.'
        }
    }
    if ((Get-ScheduledTask -TaskName $name).State -eq 'Running') { Stop-ScheduledTask -TaskName $name }
    foreach ($id in $ids) {
        $process = Get-CimInstance Win32_Process -Filter "ProcessId=$id"
        if ($process.Name -eq 'dotnet.exe' -and $process.CommandLine -match
                ([regex]::Escape($workPrefix) + '\d{17}\\LeHoangCloudServer\.dll')) {
            Stop-Process -Id $id -ErrorAction Stop
            Wait-Process -Id $id -Timeout 10 -ErrorAction SilentlyContinue
        }
    }
}

function Start-ManagedGreeting($Active, $Attempted) {
    @{
        active = $Active; attempted = $Attempted
        phase = 'starting'; detail = ''; checked = [DateTime]::UtcNow.ToString('o')
    } | ConvertTo-Json | Set-Content -LiteralPath $stateFile -Encoding UTF8
    Start-ScheduledTask -TaskName $name
}

function Move-ManagedDirectory($From, $To) {
    foreach ($path in @($From, $To)) {
        if (!([IO.Path]::GetFullPath($path)).StartsWith($workPrefix,[StringComparison]::OrdinalIgnoreCase)) {
            throw 'Release folder is outside the managed directory.'
        }
    }
    if ((Get-Item -LiteralPath $From).Attributes -band [IO.FileAttributes]::ReparsePoint) {
        throw 'A release folder is a reparse point.'
    }
    Move-Item -LiteralPath $From -Destination $To
}

$stamp = [DateTime]::UtcNow.ToString('yyyyMMddHHmmssfff')
$previous = [string]$state.active
$staging = Join-Path $work ('repair-' + $stamp)
$target = Join-Path $work $Release
$cutover = $false
$moved = $null
$started = Get-Date
try {
    if ((Get-ScheduledTask -TaskName $name).State -eq 'Running' -and (Probe-Greeting $Release 2)) {
        "Ready: $Release" | Tee-Object -FilePath $report
        return
    }
    Write-Host 'Verifying the signed release.'
    New-Item -ItemType Directory -Path $staging -ErrorAction Stop | Out-Null
    $verified = Read-GreetingPackage $config.Inbox $staging $Release $config.PublicKey
    if (!(Test-Path -LiteralPath $config.Database -PathType Leaf)) { throw 'Existing SQLite database is missing.' }
    Write-Host 'Starting the verified release with the existing database and Windows task.'
    Stop-ManagedGreeting
    $cutover = $true
    Backup-GreetingDatabase $config $work "repair-$stamp"
    Copy-Item -LiteralPath $worker -Destination (Join-Path $root "updater-$stamp.ps1")
    Copy-Item -LiteralPath $stateFile -Destination "$stateFile.before-repair-$stamp"
    if (Test-Path -LiteralPath $target) {
        $moved = Join-Path $work "$Release-before-$stamp"
        Move-ManagedDirectory $target $moved
    }
    Move-ManagedDirectory $verified $target
    Copy-Item -LiteralPath $source -Destination $worker -Force
    Start-ManagedGreeting $Release $Release
    if (!(Probe-Greeting $Release 38) -or (Get-ScheduledTask -TaskName $name).State -ne 'Running') {
        throw 'The scheduled task did not keep the new Web process online.'
    }
    "Ready: $Release" | Tee-Object -FilePath $report
} catch {
    $message = $_.Exception.Message
    $info = Get-ScheduledTaskInfo -TaskName $name -ErrorAction SilentlyContinue
    $details = @("Repair failed: $message", "LastTaskResult: $($info.LastTaskResult)")
    if ((Test-Path -LiteralPath $log -PathType Leaf) -and (Get-Item -LiteralPath $log).LastWriteTime -ge $started) {
        $details += @(Get-Content -LiteralPath $log -Tail 12)
    }
    if ($cutover) {
        try {
            Stop-ManagedGreeting
            if ($previous -eq $Release -and $moved -and !(Test-Path -LiteralPath $target)) {
                Move-ManagedDirectory $moved $target
            }
            Start-ManagedGreeting $previous $Release
            $details += "Previous release responded: $(Probe-Greeting $previous 25)"
        } catch { $details += "Previous release restart failed: $($_.Exception.Message)" }
    }
    $details | Set-Content -LiteralPath $report -Encoding UTF8
    Write-Host ($details -join [Environment]::NewLine)
    throw 'See GREETING_WEB_REPAIR_RESULT.txt in the server project folder.'
}
