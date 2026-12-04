#Requires -Version 5.1
[CmdletBinding(SupportsShouldProcess)]
param(
    [string]$PackageRoot = $PSScriptRoot,
    [switch]$CheckOnly,
    [switch]$DiagnosticsRelease,
    [switch]$RobotMqttRelease,
    [switch]$B24mMonitorRelease,
    [switch]$RobotProgressRelease,
    [switch]$ManualFloorRelease
)
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$expectedIp = '192.168.0.123'
$project = 'F:\EDU\2026\LEHOANGROBOTICS\LeHoangCloudServer'
$runtime = [IO.Path]::Combine($project, 'bin\Release\net8.0')
$database = [IO.Path]::Combine($runtime, 'lucki_fleet.db')
$backend = 'http://127.0.0.1:5055'
$sourcePaths = @(
    'Controllers/FleetApiController.cs',
    'Models/CloudModels.cs',
    'Services/CloudDatabaseService.cs',
    'Services/ElevatorControllerService.cs',
    'Services/MqttBrokerService.cs',
    'wwwroot/index.html'
)
if ($RobotMqttRelease) {
    $sourcePaths = @('Program.cs', 'Services/MqttBrokerService.cs', 'wwwroot/index.html')
} elseif ($ManualFloorRelease) {
    $sourcePaths = @('Controllers/FleetApiController.cs', 'Services/MqttBrokerService.cs', 'wwwroot/index.html')
} elseif ($RobotProgressRelease) {
    $sourcePaths = @('Services/MqttBrokerService.cs', 'wwwroot/index.html')
} elseif ($B24mMonitorRelease) {
    $sourcePaths = @('Services/CloudDatabaseService.cs', 'Services/MqttBrokerService.cs', 'wwwroot/index.html')
} elseif ($DiagnosticsRelease) {
    $sourcePaths = @('Controllers/FleetApiController.cs', 'Services/MqttBrokerService.cs', 'wwwroot/index.html')
}
$verifyRuntimeBaseline = $DiagnosticsRelease -or $RobotMqttRelease -or $B24mMonitorRelease -or $RobotProgressRelease -or $ManualFloorRelease
$files = [ordered]@{}
foreach ($relative in $sourcePaths) {
    $files["source/$relative"] = [IO.Path]::Combine($project, $relative)
}
$files['runtime/LeHoangCloudServer.dll'] = [IO.Path]::Combine($runtime, 'LeHoangCloudServer.dll')
$files['runtime/wwwroot/index.html'] = [IO.Path]::Combine($runtime, 'wwwroot\index.html')

function Get-Sha256([string]$Path) {
    return (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash
}
function Test-Same([string]$First, [string]$Second) {
    return [string]::Equals($First, $Second, [StringComparison]::OrdinalIgnoreCase)
}
function Assert-FileHash([string]$Path, [string]$Expected) {
    if (!(Test-Path -LiteralPath $Path -PathType Leaf) -or !(Test-Same (Get-Sha256 $Path) $Expected)) {
        throw "Missing or changed file: $Path"
    }
}
function Get-ManifestHashes($Entries, [string[]]$Paths) {
    $hashes = @{}
    foreach ($entry in @($Entries)) {
        $name = [string]$entry.path
        $digest = [string]$entry.sha256
        if ($Paths -cnotcontains $name -or $hashes.ContainsKey($name) -or $digest -cnotmatch '\A[0-9A-Fa-f]{64}\z') {
            throw 'The package manifest contains an unexpected path or SHA-256 value.'
        }
        $hashes[$name] = $digest
    }
    if ($hashes.Count -ne $Paths.Count) { throw 'The package manifest is incomplete.' }
    return $hashes
}

$manifest = Get-Content -LiteralPath (Join-Path $PackageRoot 'manifest.json') -Raw | ConvertFrom-Json
$release = [string]$manifest.release
if ($release -cnotmatch '\A[A-Za-z0-9][A-Za-z0-9_.-]{0,79}\z') {
    throw 'The package release ID is invalid.'
}
$packageHashes = Get-ManifestHashes $manifest.files @($files.Keys)
$baseline = Get-ManifestHashes $manifest.baseline $sourcePaths
$baselineRuntimeHash = if ($verifyRuntimeBaseline) { [string]$manifest.baselineRuntimeSha256 } else { '' }
if ($verifyRuntimeBaseline -and $baselineRuntimeHash -cnotmatch '\A[0-9A-Fa-f]{64}\z') {
    throw 'The Fleet runtime baseline SHA-256 is invalid.'
}
foreach ($entry in $files.Keys) {
    Assert-FileHash (Join-Path $PackageRoot $entry) $packageHashes[$entry]
}
$payloadOverrides = @{}
$dashboardVariants = @{}
if ($RobotMqttRelease) {
    foreach ($entry in $manifest.dashboardVariants) {
        $before = [string]$entry.baselineSha256
        $after = [string]$entry.sha256
        if ($before -cnotmatch '\A[0-9A-Fa-f]{64}\z' -or $after -cnotmatch '\A[0-9A-Fa-f]{64}\z' -or
            $dashboardVariants.ContainsKey($before)) {
            throw 'The package contains an invalid dashboard variant.'
        }
        $path = Join-Path $PackageRoot "variants/$before/index.html"
        Assert-FileHash $path $after
        $dashboardVariants[$before] = @{ Path = $path; Hash = $after }
    }
}
if (!(Test-Same $packageHashes['source/wwwroot/index.html'] $packageHashes['runtime/wwwroot/index.html'])) {
    throw 'The source and runtime dashboard files differ in the package.'
}
$assembly = [Reflection.AssemblyName]::GetAssemblyName((Join-Path $PackageRoot 'runtime/LeHoangCloudServer.dll'))
if ($assembly.Name -cne 'LeHoangCloudServer') { throw 'The package DLL is not LeHoangCloudServer.' }
if ($CheckOnly) {
    Write-Output "Package $release verified. $($files.Count) update files and $($sourcePaths.Count) source baseline entries."
    return
}

$identity = [Security.Principal.WindowsIdentity]::GetCurrent()
$principal = [Security.Principal.WindowsPrincipal]::new($identity)
if (!$principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw 'Run activation in elevated PowerShell on the Fleet server.'
}
if (!(Get-NetIPAddress -IPAddress $expectedIp -AddressFamily IPv4 -ErrorAction SilentlyContinue)) {
    throw "This server does not have the expected local IP $expectedIp."
}
$projectPath = (Get-Item -LiteralPath $project).FullName
if (!(Test-Same $projectPath $project)) { throw 'The source root does not match the intended Fleet project.' }
if (!(Test-Path -LiteralPath (Join-Path $project 'LeHoangCloudServer.csproj') -PathType Leaf)) {
    throw 'The Fleet project is missing.'
}
if (!(Test-Path -LiteralPath $database -PathType Leaf)) { throw 'The existing Lucki SQLite database is missing.' }

if ($RobotMqttRelease) {
    $sourceIndex = 'source/wwwroot/index.html'
    $runtimeIndex = 'runtime/wwwroot/index.html'
    $actualDashboard = Get-Sha256 $files[$sourceIndex]
    if ($dashboardVariants.ContainsKey($actualDashboard)) {
        $variant = $dashboardVariants[$actualDashboard]
        foreach ($target in @($sourceIndex, $runtimeIndex)) {
            $payloadOverrides[$target] = $variant.Path
            $packageHashes[$target] = $variant.Hash
        }
        $baseline['wwwroot/index.html'] = $actualDashboard
    }
}
function Assert-Baseline {
    foreach ($relative in $sourcePaths) {
        Assert-FileHash ([IO.Path]::Combine($project, $relative)) $baseline[$relative]
    }
    Assert-FileHash $files['runtime/wwwroot/index.html'] $baseline['wwwroot/index.html']
    if ($verifyRuntimeBaseline) {
        Assert-FileHash $files['runtime/LeHoangCloudServer.dll'] $baselineRuntimeHash
    } elseif (!(Test-Path -LiteralPath $files['runtime/LeHoangCloudServer.dll'] -PathType Leaf)) {
        throw 'The existing Fleet runtime assembly is missing.'
    }
}
function Get-FleetListeners {
    return Get-NetTCPConnection -LocalPort 5055 -State Listen -ErrorAction SilentlyContinue
}
function Find-FleetOwner {
    $listeners = @(Get-FleetListeners)
    if ($listeners.Count -ne 1 -or $listeners[0].LocalAddress -ne '127.0.0.1') {
        throw 'Expected one loopback-only Fleet listener on port 5055.'
    }
    $ownerId = [int]$listeners[0].OwningProcess
    $owner = Get-CimInstance -ClassName Win32_Process -Filter "ProcessId=$ownerId"
    if (!$owner -or !(Test-Same $owner.Name 'dotnet.exe') -or
        !(Test-Path -LiteralPath ([string]$owner.ExecutablePath) -PathType Leaf) -or
        !(Test-Same ([IO.Path]::GetFileName([string]$owner.ExecutablePath)) 'dotnet.exe')) {
        throw 'The port 5055 owner is not the expected dotnet executable.'
    }
    $commandPattern = '^\s*(?:"[^"]*dotnet(?:\.exe)?"|[^\s"]*dotnet(?:\.exe)?)\s+(?:"(?<app>[^"]+)"|(?<app>[^\s"]+))\s*$'
    $match = [regex]::Match([string]$owner.CommandLine, $commandPattern, [Text.RegularExpressions.RegexOptions]::IgnoreCase)
    if (!$match.Success) { throw 'The port 5055 process command does not match Fleet startup.' }
    $app = $match.Groups['app'].Value
    if ([IO.Path]::IsPathRooted($app)) {
        if (!(Test-Same ([IO.Path]::GetFullPath($app)) $files['runtime/LeHoangCloudServer.dll'])) {
            throw 'The port 5055 process is using a different runtime path.'
        }
    } elseif (!(Test-Same $app 'LeHoangCloudServer.dll')) {
        throw 'The port 5055 process is running a different application.'
    }
    return $owner
}
function Get-DashboardHash {
    $response = $http.GetAsync("$backend/").GetAwaiter().GetResult()
    try {
        if ([int]$response.StatusCode -ne 200) { throw 'The Fleet dashboard did not return HTTP 200.' }
        $body = $response.Content.ReadAsByteArrayAsync().GetAwaiter().GetResult()
        $sha = [Security.Cryptography.SHA256]::Create()
        try { return [BitConverter]::ToString($sha.ComputeHash($body)).Replace('-', '') }
        finally { $sha.Dispose() }
    } finally { $response.Dispose() }
}
function Assert-ProtectedFleetApi([string]$Path = '/api/fleet/elevators') {
    $response = $http.GetAsync("$backend$Path").GetAwaiter().GetResult()
    try {
        if ([int]$response.StatusCode -ne 401) { throw "The Fleet API at $Path did not require authentication." }
    } finally { $response.Dispose() }
}
function Assert-PairingRoute {
    $method = [Net.Http.HttpMethod]::new('OPTIONS')
    $url = "$backend/api/fleet/elevators/example-site/example-cabin/b24m"
    $request = [Net.Http.HttpRequestMessage]::new($method, $url)
    try {
        $response = $http.SendAsync($request).GetAwaiter().GetResult()
        try {
            $allow = $null
            if (!$response.Headers.TryGetValues('Allow', [ref]$allow)) {
                $null = $response.Content.Headers.TryGetValues('Allow', [ref]$allow)
            }
            $methods = @($allow | ForEach-Object { $_ -split ',' } | ForEach-Object { $_.Trim() })
            $status = [int]$response.StatusCode
            if (($status -ne 405 -and ($status -lt 200 -or $status -ge 300)) -or $methods -cnotcontains 'POST') {
                throw 'The Fleet backend did not advertise POST for the B24M pairing route.'
            }
        } finally { $response.Dispose() }
    } finally { $request.Dispose() }
}
function Start-FleetBackend([string]$DotnetPath) {
    if (@(Get-FleetListeners).Count -ne 0) { throw 'Port 5055 is no longer free.' }
    $startup = [Diagnostics.ProcessStartInfo]::new($DotnetPath, '"LeHoangCloudServer.dll"')
    $startup.UseShellExecute = $false
    $startup.CreateNoWindow = $true
    $startup.WorkingDirectory = $runtime
    $startup.EnvironmentVariables['PORT'] = '5055'
    $startup.EnvironmentVariables['ASPNETCORE_URLS'] = $backend
    $startup.EnvironmentVariables['ASPNETCORE_ENVIRONMENT'] = 'Production'
    $startup.EnvironmentVariables['DATABASE_PATH'] = $database
    return [Diagnostics.Process]::Start($startup)
}
function Wait-FleetHealth($Process, [string]$ExpectedHash, [switch]$CheckPairingRoute) {
    $deadline = [DateTime]::UtcNow.AddSeconds(40)
    do {
        if ($Process.HasExited) { throw "The Fleet backend exited (code $($Process.ExitCode))." }
        $listeners = @(Get-FleetListeners)
        if ($listeners.Count -eq 1 -and $listeners[0].OwningProcess -eq $Process.Id -and
            $listeners[0].LocalAddress -eq '127.0.0.1') {
            try {
                if (Test-Same (Get-DashboardHash) $ExpectedHash) {
                    Assert-ProtectedFleetApi
                    if ($CheckPairingRoute) {
                        Assert-PairingRoute
                        if ($verifyRuntimeBaseline) { Assert-ProtectedFleetApi '/api/fleet/elevators/status' }
                    }
                    return
                }
            } catch { }
        }
        Start-Sleep -Milliseconds 500
    } while ([DateTime]::UtcNow -lt $deadline)
    throw 'The Fleet backend did not pass the dashboard and API health checks.'
}
function Copy-Checked([string]$From, [string]$To, [string]$Expected) {
    Copy-Item -LiteralPath $From -Destination $To
    Assert-FileHash $To $Expected
}
function Replace-Checked([string]$From, [string]$To, [string]$Expected) {
    $temp = "$To.b24m-" + [Guid]::NewGuid().ToString('N')
    $replaced = "$temp.previous"
    try {
        Copy-Checked $From $temp $Expected
        [IO.File]::Replace($temp, $To, $replaced, $true)
        Assert-FileHash $To $Expected
    } finally {
        foreach ($artifact in @($temp, $replaced)) {
            if (Test-Path -LiteralPath $artifact -PathType Leaf) {
                Remove-Item -LiteralPath $artifact -Force -ErrorAction SilentlyContinue
            }
        }
    }
}

Add-Type -AssemblyName System.Net.Http
$handler = [Net.Http.HttpClientHandler]::new()
$handler.UseProxy = $false
$handler.AllowAutoRedirect = $false
$http = [Net.Http.HttpClient]::new($handler)
$http.Timeout = [TimeSpan]::FromSeconds(3)

try {
    Assert-Baseline
    $owner = Find-FleetOwner
    $oldDashboard = Get-DashboardHash
    if (!(Test-Same $oldDashboard $baseline['wwwroot/index.html'])) {
        throw 'The live Fleet dashboard does not match the package baseline.'
    }
    Assert-ProtectedFleetApi
    if (!$PSCmdlet.ShouldProcess("$expectedIp Fleet backend on port 5055", "Activate $release")) {
        return
    }

    $backupRoot = Join-Path $env:LOCALAPPDATA 'LeHoangRobotics\FleetB24mBackups'
    $backup = Join-Path $backupRoot ("$release-" + [DateTime]::UtcNow.ToString('yyyyMMddTHHmmssfffZ'))
    $null = New-Item -ItemType Directory -Path $backup
    $originalHashes = @{}
    $patchStarted = $false
    $oldStopped = $false
    $candidate = $null
    try {
        $old = [Diagnostics.Process]::GetProcessById([int]$owner.ProcessId)
        $current = Find-FleetOwner
        if ($current.ProcessId -ne $owner.ProcessId -or $current.CreationDate -ne $owner.CreationDate) {
            throw 'Fleet process changed during preflight; no process was stopped.'
        }
        $old.Kill()
        if (!$old.WaitForExit(15000)) { throw 'The original Fleet backend did not stop.' }
        $oldStopped = $true
        if (@(Get-FleetListeners).Count -ne 0) { throw 'Another process took port 5055 after shutdown.' }

        Assert-Baseline
        foreach ($entry in $files.Keys) {
            $destination = Join-Path $backup $entry
            $null = New-Item -ItemType Directory -Path (Split-Path -Parent $destination) -Force
            $originalHashes[$entry] = Get-Sha256 $files[$entry]
            Copy-Checked $files[$entry] $destination $originalHashes[$entry]
        }
        $databaseBackup = Join-Path $backup 'database'
        $null = New-Item -ItemType Directory -Path $databaseBackup
        foreach ($sqliteFile in @($database, "$database-wal", "$database-shm")) {
            if (Test-Path -LiteralPath $sqliteFile -PathType Leaf) {
                Copy-Checked $sqliteFile (Join-Path $databaseBackup (Split-Path -Leaf $sqliteFile)) (Get-Sha256 $sqliteFile)
            }
        }
        if (!(Test-Path -LiteralPath (Join-Path $databaseBackup 'lucki_fleet.db') -PathType Leaf)) {
            throw 'The SQLite backup is missing the main database.'
        }

        $patchStarted = $true
        foreach ($entry in $files.Keys) {
            $payload = if ($payloadOverrides.ContainsKey($entry)) { $payloadOverrides[$entry] }
                       else { Join-Path $PackageRoot $entry }
            Replace-Checked $payload $files[$entry] $packageHashes[$entry]
        }
        $candidate = Start-FleetBackend $owner.ExecutablePath
        Wait-FleetHealth $candidate $packageHashes['runtime/wwwroot/index.html'] -CheckPairingRoute
        Write-Output "Activated $release on Fleet port 5055. Backup: $backup"
    } catch {
        $failure = $_.Exception.Message
        if (!$oldStopped) { throw }
        try {
            if ($candidate -and !$candidate.HasExited) {
                $candidate.Kill()
                if (!$candidate.WaitForExit(15000)) { throw 'The candidate Fleet backend did not stop.' }
            }
            if (@(Get-FleetListeners).Count -ne 0) { throw 'Port 5055 is occupied; rollback will not stop another process.' }
            if ($patchStarted) {
                foreach ($entry in $files.Keys) {
                    Replace-Checked (Join-Path $backup $entry) $files[$entry] $originalHashes[$entry]
                }
            }
            # SQLite remains at its existing path. After a candidate starts, clients may
            # already have written to it. The additive migration is compatible with rollback.
            $restored = Start-FleetBackend $owner.ExecutablePath
            Wait-FleetHealth $restored $oldDashboard
        } catch {
            throw "Activation failed: $failure. Rollback requires the server administrator: $($_.Exception.Message). Backup: $backup"
        }
        throw "Activation failed: $failure. Original Fleet runtime restarted. Live database retained. Backup: $backup"
    }
} finally {
    $http.Dispose()
}
