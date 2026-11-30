#Requires -Version 5.1
#Requires -RunAsAdministrator
param(
    [Parameter(Mandatory)][ValidatePattern('^\d{17}$')][string]$Release,
    [switch]$RestoreStartup
)

$ErrorActionPreference = 'Stop'
if ($PSScriptRoot.StartsWith('\\') -or !(Get-NetIPAddress -AddressFamily IPv4 | Where-Object IPAddress -eq '192.168.0.123')) {
    throw 'Run this script on server 192.168.0.123 from its local project folder.'
}
$name = 'LeHoangRobotics Greeting Web'
$root = Join-Path $env:ProgramData 'LeHoangRobotics\GreetingWeb'
$legacyWorker = Join-Path $root 'Run-GreetingRemoteUpdater.ps1'
$originalWorker = $legacyWorker
$originalWork = Join-Path $root 'work'
$report = Join-Path $PSScriptRoot $(if ($RestoreStartup) { 'GREETING_WEB_STARTUP_RESULT.txt' } else { 'GREETING_WEB_REPAIR_RESULT.txt' })
$source = Join-Path $PSScriptRoot $(if ($RestoreStartup) { 'Run-GreetingStartupWorker.ps1' } else { 'Run-GreetingRemoteUpdater.ps1' })
$config = Get-Content -LiteralPath (Join-Path $root 'config.json') -Raw | ConvertFrom-Json
$task = Get-ScheduledTask -TaskName $name
$originalAction = @($task.Actions)[0]
$projectVolume = [IO.Path]::GetPathRoot($PSScriptRoot)
$relativeWorkPrefix = Join-Path $projectVolume 'LeHoangRobotics.GreetingWeb-'
$actionPattern = '-File "(?<worker>[^"]+)" -InstallRoot "' + [regex]::Escape($root) +
    '" -WorkDirectory "(?<work>' + [regex]::Escape($relativeWorkPrefix) + '[a-f0-9]{32})"$'
if ($originalAction.Arguments -match $actionPattern) {
    $originalWork = $Matches.work
    $originalWorker = $Matches.worker
    if ($originalWorker -ne (Join-Path $originalWork 'Run-GreetingRemoteUpdater.ps1') -or
            ((Get-Item -LiteralPath $originalWork).Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw 'Existing relocated Greeting Web installation could not be verified.'
    }
} elseif ($originalAction.Arguments -notlike "*$legacyWorker*") {
    throw 'Existing Greeting Web action could not be verified.'
}
$oldWorkPrefix = [IO.Path]::GetFullPath($originalWork).TrimEnd('\') + '\'
$work = $originalWork
$workPrefix = $oldWorkPrefix
$worker = $originalWorker
$stateFile = Join-Path $work 'status.json'
$log = Join-Path $work 'updater-error.log'
$state = Get-Content -LiteralPath $stateFile -Raw | ConvertFrom-Json
if ($state.active -notmatch '^\d{17}$' -or $config.Port -ne 5050) {
    throw 'Existing Greeting Web state could not be verified.'
}
. $source -FunctionsOnly

$consoleDirectory = Join-Path $PSScriptRoot 'bin\Release\net8.0'
$consoleExecutable = Join-Path $consoleDirectory 'LeHoangCloudServer.exe'
$consoleDll = Join-Path $consoleDirectory 'LeHoangCloudServer.dll'
$consoleDatabase = Join-Path $consoleDirectory 'cloud_fleet.db'
$consoleWasRunning = $false
$workerBackup = $null

function New-GreetingWorkDirectory {
    $drive = [IO.DriveInfo]::new($projectVolume)
    if ($drive.DriveType -ne [IO.DriveType]::Fixed -or $drive.DriveFormat -ne 'NTFS' -or
            $drive.AvailableFreeSpace -lt 512MB) {
        throw "The project volume $projectVolume must be a fixed NTFS volume with at least 512 MB available."
    }

    $path = $relativeWorkPrefix + [Guid]::NewGuid().ToString('N')
    $acl = [Security.AccessControl.DirectorySecurity]::new()
    $acl.SetAccessRuleProtection($true, $false)
    $inherit = [Security.AccessControl.InheritanceFlags]'ContainerInherit, ObjectInherit'
    foreach ($entry in @(
        @{ Sid = 'S-1-5-18'; Rights = 'FullControl' }
        @{ Sid = 'S-1-5-32-544'; Rights = 'FullControl' }
        @{ Sid = 'S-1-5-19'; Rights = 'Modify' }
    )) {
        $sid = [Security.Principal.SecurityIdentifier]::new($entry.Sid)
        $rule = [Security.AccessControl.FileSystemAccessRule]::new(
            $sid, [Security.AccessControl.FileSystemRights]$entry.Rights, $inherit,
            [Security.AccessControl.PropagationFlags]::None, [Security.AccessControl.AccessControlType]::Allow)
        $acl.AddAccessRule($rule)
    }
    $directory = [IO.Directory]::CreateDirectory($path, $acl)
    if (!$directory.GetAccessControl().AreAccessRulesProtected -or
            ($directory.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw 'The new working directory permissions could not be verified.'
    }
    $directory.FullName
}

function Set-GreetingStartupTask {
    if (!$RestoreStartup) { return }
    $trigger = New-ScheduledTaskTrigger -AtStartup
    $settings = New-ScheduledTaskSettingsSet -ExecutionTimeLimit ([TimeSpan]::Zero) -MultipleInstances IgnoreNew `
        -RestartCount 5 -RestartInterval (New-TimeSpan -Minutes 1) -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -StartWhenAvailable
    $configuration = @{ TaskName = $name; Trigger = $trigger; Settings = $settings }
    if ($worker -ne $originalWorker) {
        $arguments = '-NoProfile -NonInteractive -ExecutionPolicy Bypass -File "' + $worker +
            '" -InstallRoot "' + $root + '" -WorkDirectory "' + $work + '"'
        $configuration.Action = New-ScheduledTaskAction -Execute $originalAction.Execute -Argument $arguments
    }
    $null = Set-ScheduledTask @configuration
    $null = Enable-ScheduledTask -TaskName $name
}

function Confirm-GreetingStartup {
    $registered = Get-ScheduledTask -TaskName $name
    if ($registered.State -ne 'Running' -or !$registered.Settings.Enabled -or
            $registered.Principal.LogonType -ne 'ServiceAccount' -or
            !($registered.Triggers | Where-Object { $_.Enabled -and $_.CimClass.CimClassName -eq 'MSFT_TaskBootTrigger' })) {
        throw 'Greeting Web must run at boot under the existing Windows service account.'
    }
    $powerWarnings = @(foreach ($setting in @('standby-timeout-ac','hibernate-timeout-ac')) {
        & "$env:SystemRoot\System32\powercfg.exe" /change $setting 0 | Out-Null
        if ($LASTEXITCODE -ne 0) { "Windows could not set $setting for AC power." }
    })
    foreach ($warning in $powerWarnings) {
        Write-Warning $warning
    }
    @(
        "Ready: $Release"
        "Checked: $([DateTimeOffset]::Now.ToString('o'))"
        "TaskState: $($registered.State)"
        "Trigger: AtStartup"
        "LogonType: $($registered.Principal.LogonType)"
        "WorkDirectory: $work"
        $(if (!$powerWarnings.Count) { 'AC sleep and hibernate: disabled' } else { $powerWarnings -join ' ' })
    ) | Tee-Object -FilePath $report
}

function Probe-Greeting([string]$Expected, [int]$Seconds) {
    $deadline = [DateTime]::UtcNow.AddSeconds($Seconds)
    do {
        try {
            if ((Read-GreetingHealth 'http://127.0.0.1:5050/deployment-id.txt').Trim() -eq $Expected) {
                if ((Read-GreetingHealth 'http://127.0.0.1:5050/greeting-platform.html') -notmatch 'greeting-platform\.js') { return $false }
                $null = Read-GreetingHealth 'http://127.0.0.1:5050/api/fleet/summary'
                if ($RestoreStartup -and $Expected -eq $Release) {
                    try { $null = Read-GreetingHealth 'http://127.0.0.1:5050/ws/robot'; return $false }
                    catch [Net.WebException] {
                        $response = $_.Exception.Response
                        if (!$response) { return $false }
                        try { if ([int]$response.StatusCode -ne 400) { return $false } }
                        finally { $response.Dispose() }
                    }
                }
                return $true
            }
        } catch { }
        Start-Sleep -Seconds 2
    } while ([DateTime]::UtcNow -lt $deadline)
    $false
}

function Get-GreetingProcessPath($Process) {
    if ($Process.ExecutablePath) { return [string]$Process.ExecutablePath }
    $instance = Get-Process -Id $Process.ProcessId -ErrorAction SilentlyContinue
    if ($instance) { return [string]$instance.Path }
}

function Test-GreetingRuntimeFile([string]$Actual, [string]$Expected) {
    if (!$Actual -or ![IO.Path]::IsPathRooted($Actual)) { return $false }
    if (!(Test-Path -LiteralPath $Actual -PathType Leaf) -or !(Test-Path -LiteralPath $Expected -PathType Leaf)) {
        return $false
    }
    if ($Actual -eq $Expected) { return $true }
    (Get-FileHash -LiteralPath $Actual -Algorithm SHA256).Hash -eq (Get-FileHash -LiteralPath $Expected -Algorithm SHA256).Hash
}

function Test-GreetingOwner($Process, [bool]$AllowConsole) {
    if (!$Process) { return $false }
    if ($Process.Name -eq 'dotnet.exe') {
        foreach ($prefix in @($workPrefix, $oldWorkPrefix)) {
            if ($prefix -and $Process.CommandLine -match
                    ([regex]::Escape($prefix) + '\d{17}\\LeHoangCloudServer\.dll')) { return $true }
        }
    }
    if (!$AllowConsole) { return $false }

    $executable = Get-GreetingProcessPath $Process
    if ($Process.Name -eq 'LeHoangCloudServer.exe' -and $executable) {
        $dll = [IO.Path]::ChangeExtension($executable, '.dll')
        if (!(Test-GreetingRuntimeFile $executable $consoleExecutable) -or !(Test-GreetingRuntimeFile $dll $consoleDll)) {
            return $false
        }
    } elseif ($Process.Name -eq 'dotnet.exe' -and $Process.CommandLine -match
            '(?:^|\s)(?:"(?<assembly>[A-Z]:\\[^"]*\\LeHoangCloudServer\.dll)"|(?<assembly>[A-Z]:\\[^\s"]*\\LeHoangCloudServer\.dll))(?=\s|$)') {
        $dll = $Matches.assembly
        if (!(Test-GreetingRuntimeFile $dll $consoleDll)) { return $false }
    } else { return $false }

    # A Windows service must be managed through its own service configuration.
    if (Get-CimInstance Win32_Service -Filter "ProcessId=$($Process.ProcessId)") { return $false }

    if ($dll -ne $consoleDll) {
        $directory = [IO.Path]::GetDirectoryName($dll)
        $index = Join-Path $directory 'wwwroot\index.html'
        if (!(Test-GreetingRuntimeFile $index (Join-Path $consoleDirectory 'wwwroot\index.html'))) { return $false }
        $database = Join-Path $directory 'cloud_fleet.db'
        if ((Test-Path -LiteralPath $database -PathType Leaf) -and !(Test-GreetingRuntimeFile $database $consoleDatabase)) {
            return $false
        }
    }
    $true
}

function Stop-ManagedGreeting([bool]$AllowConsole = $false) {
    $connections = @(Get-NetTCPConnection -LocalPort 5050 -State Listen -ErrorAction SilentlyContinue)
    $ids = @($connections | Select-Object -ExpandProperty OwningProcess -Unique)
    $listeners = @(foreach ($id in $ids) {
        $process = Get-CimInstance Win32_Process -Filter "ProcessId=$id"
        if (!$process) { continue }
        if (!(Test-GreetingOwner $process $AllowConsole)) {
            $addresses = @($connections | Where-Object OwningProcess -eq $id | Select-Object -ExpandProperty LocalAddress)
            $executable = Get-GreetingProcessPath $process
            $services = @((Get-CimInstance Win32_Service -Filter "ProcessId=$id").Name) -join ', '
            throw "Port 5050 owner could not be verified. Addresses: $($addresses -join ', '); PID: $id; Process: $($process.Name); Executable: $executable; Parent PID: $($process.ParentProcessId); Service: $services"
        }
        $process
    })
    if ((Get-ScheduledTask -TaskName $name).State -eq 'Running') { Stop-ScheduledTask -TaskName $name }
    foreach ($owner in $listeners) {
        $process = Get-CimInstance Win32_Process -Filter "ProcessId=$($owner.ProcessId)"
        if (!$process -or $process.CreationDate -ne $owner.CreationDate) { continue }
        if (!(Test-GreetingOwner $process $AllowConsole)) { throw 'Port 5050 owner changed during recovery.' }
        Stop-Process -Id $owner.ProcessId -ErrorAction Stop
        Wait-Process -Id $owner.ProcessId -Timeout 10 -ErrorAction SilentlyContinue
        if ($AllowConsole -and !(Test-GreetingOwner $process $false)) { $script:consoleWasRunning = $true }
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
if ($RestoreStartup -and $Release -lt $previous) { $Release = $previous }
$staging = Join-Path $work ('repair-' + $stamp)
$target = Join-Path $work $Release
$cutover = $false
$moved = $null
$started = Get-Date
try {
    if ((Get-ScheduledTask -TaskName $name).State -eq 'Running' -and (Probe-Greeting $Release 2)) {
        if (!$RestoreStartup) { "Ready: $Release" | Tee-Object -FilePath $report; return }
        if ($originalWorker -ne $legacyWorker -and (Get-FileHash -LiteralPath $worker).Hash -eq (Get-FileHash -LiteralPath $source).Hash) {
            Set-GreetingStartupTask
            Confirm-GreetingStartup
            return
        }
    }
    if ($RestoreStartup -and $originalWorker -eq $legacyWorker) {
        $work = New-GreetingWorkDirectory
        $workPrefix = [IO.Path]::GetFullPath($work).TrimEnd('\') + '\'
        $worker = Join-Path $work 'Run-GreetingRemoteUpdater.ps1'
        $stateFile = Join-Path $work 'status.json'
        $log = Join-Path $work 'updater-error.log'
        $staging = Join-Path $work "repair-$stamp"
        $target = Join-Path $work $Release
    }
    Write-Host "Verifying the signed release in $work."
    New-Item -ItemType Directory -Path $staging -ErrorAction Stop | Out-Null
    $verified = Read-GreetingPackage $config.Inbox $staging $Release $config.PublicKey
    if (!(Test-Path -LiteralPath $config.Database -PathType Leaf)) { throw 'Existing SQLite database is missing.' }
    Write-Host 'Starting the verified release with the existing database and Windows task.'
    Stop-ManagedGreeting ([bool]$RestoreStartup)
    $cutover = $true
    Backup-GreetingDatabase $config $work "repair-$stamp"
    $fleetMerge = Join-Path $verified 'maintenance\Merge-FleetRobotDatabase.ps1'
    if ($RestoreStartup -and (Test-Path -LiteralPath $consoleDatabase -PathType Leaf) -and
            (Get-Item -LiteralPath $consoleDatabase).FullName -ne (Get-Item -LiteralPath $config.Database).FullName) {
        if (Test-Path -LiteralPath $fleetMerge -PathType Leaf) {
            . $fleetMerge
            $arch = switch ($env:PROCESSOR_ARCHITECTURE) {
                'AMD64' { 'x64' }
                'ARM64' { 'arm64' }
                'x86' { 'x86' }
                default { throw 'The server processor architecture is unsupported for Fleet database backup.' }
            }
            $mergePaths = @{
                CanonicalDatabase = $config.Database
                AdditionalDatabase = $consoleDatabase
                SqliteNativeLibrary = Join-Path $verified "runtimes\win-$arch\native\e_sqlite3.dll"
                BackupDirectory = Join-Path $work "fleet-merge-$stamp"
            }
            $fleetImport = Merge-FleetRobotDatabase @mergePaths
            Write-Host "Fleet records carried over: $($fleetImport.ImportedRows) of $($fleetImport.AdditionalRows)."
        } elseif ($consoleWasRunning) {
            throw 'The verified release is missing the Fleet database migration helper.'
        }
    }
    if ($worker -eq $originalWorker) {
        $workerBackup = Join-Path $work "updater-$stamp.ps1"
        Copy-Item -LiteralPath $worker -Destination $workerBackup
        Copy-Item -LiteralPath $stateFile -Destination "$stateFile.before-repair-$stamp"
    }
    if (Test-Path -LiteralPath $target) {
        $moved = Join-Path $work "$Release-before-$stamp"
        Move-ManagedDirectory $target $moved
    }
    Move-ManagedDirectory $verified $target
    Copy-Item -LiteralPath $source -Destination $worker -Force
    Set-GreetingStartupTask
    Start-ManagedGreeting $Release $Release
    if (!(Probe-Greeting $Release 38) -or (Get-ScheduledTask -TaskName $name).State -ne 'Running') {
        throw 'The scheduled task did not keep the new Web process online.'
    }
    if ($RestoreStartup) { Confirm-GreetingStartup }
    else { "Ready: $Release" | Tee-Object -FilePath $report }
} catch {
    $message = $_.Exception.Message
    $info = Get-ScheduledTaskInfo -TaskName $name -ErrorAction SilentlyContinue
    $details = @("Repair failed: $message", "WorkDirectory: $work", "LastTaskResult: $($info.LastTaskResult)")
    if ((Test-Path -LiteralPath $log -PathType Leaf) -and (Get-Item -LiteralPath $log).LastWriteTime -ge $started) {
        $details += @(Get-Content -LiteralPath $log -Tail 12)
    }
    if ($cutover) {
        try {
            Stop-ManagedGreeting
            if ($previous -eq $Release -and $moved) {
                if (Test-Path -LiteralPath $target) {
                    Move-ManagedDirectory $target (Join-Path $staging "rejected-$Release")
                }
                Move-ManagedDirectory $moved $target
            }
            if ($workerBackup -and (Test-Path -LiteralPath $workerBackup -PathType Leaf)) {
                Copy-Item -LiteralPath $workerBackup -Destination $worker -Force
            }
            if ($worker -ne $originalWorker) {
                $null = Set-ScheduledTask -TaskName $name -Action $originalAction
                $stateFile = Join-Path $originalWork 'status.json'
            }
            if ($consoleWasRunning -and (Test-Path -LiteralPath $consoleDll -PathType Leaf)) {
                $null = Disable-ScheduledTask -TaskName $name
                $rollback = [pscustomobject]@{
                    Database=$consoleDatabase; Dotnet=$config.Dotnet; Port=$config.Port; Secrets=$config.Secrets
                }
                $null = Start-GreetingProcess $rollback $consoleDirectory
                $details += 'Restarted the previous Fleet console.'
            } else {
                $null = Enable-ScheduledTask -TaskName $name
                Start-ManagedGreeting $previous $Release
                $details += "Previous release responded: $(Probe-Greeting $previous 25)"
            }
        } catch { $details += "Previous release restart failed: $($_.Exception.Message)" }
    }
    $details | Set-Content -LiteralPath $report -Encoding UTF8
    Write-Host ($details -join [Environment]::NewLine)
    throw ('See ' + [IO.Path]::GetFileName($report) + ' in the server project folder.')
}
