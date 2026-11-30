#Requires -Version 5.1
param(
    [switch]$FunctionsOnly,
    [string]$InstallRoot = '',
    [string]$WorkDirectory = ''
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem
Add-Type -AssemblyName System.Security

function Read-GreetingPackage($Inbox, $Work, $Id, $PublicKey) {
    if ($Id -notmatch '^\d{17}$') { throw 'Invalid release identifier.' }
    $archive = Join-Path $Work "$Id.zip"
    $release = Join-Path $Work $Id
    if (Test-Path -LiteralPath $release) { throw 'Release already extracted.' }
    try {
        Copy-Item -LiteralPath (Join-Path $Inbox "$Id.zip") -Destination $archive -Force
        $signature = [Convert]::FromBase64String((Get-Content -LiteralPath (Join-Path $Inbox "$Id.sig") -Raw).Trim())
        $rsa = New-Object Security.Cryptography.RSACryptoServiceProvider
        $rsa.PersistKeyInCsp = $false
        $sha = [Security.Cryptography.SHA256]::Create()
        $stream = [IO.File]::OpenRead($archive)
        try {
            $rsa.FromXmlString($PublicKey)
            if (!$rsa.VerifyHash($sha.ComputeHash($stream), [Security.Cryptography.CryptoConfig]::MapNameToOID('SHA256'),
                    $signature)) { throw 'Invalid release signature.' }
        } finally { $stream.Dispose(); $sha.Dispose(); $rsa.Dispose() }
        [IO.Compression.ZipFile]::ExtractToDirectory($archive, $release)
        if ((Get-Content -LiteralPath (Join-Path $release 'wwwroot\deployment-id.txt') -Raw).Trim() -ne $Id) {
            throw 'The signed release identifier does not match.'
        }
        foreach ($required in @('LeHoangCloudServer.dll','LeHoangCloudServer.runtimeconfig.json','wwwroot\greeting-platform.html')) {
            if (!(Test-Path -LiteralPath (Join-Path $release $required) -PathType Leaf)) { throw 'Incomplete Greeting Web package.' }
        }
        $release
    } finally {
        if (Test-Path -LiteralPath $archive) { Remove-Item -LiteralPath $archive -Force }
    }
}

function Get-GreetingEnvironment($Config) {
    $bytes = [Security.Cryptography.ProtectedData]::Unprotect([Convert]::FromBase64String($Config.Secrets), $null, 'LocalMachine')
    [Text.Encoding]::UTF8.GetString($bytes) | ConvertFrom-Json
}

function Start-GreetingProcess($Config, $Directory) {
    if (!(Test-Path -LiteralPath $Config.Database -PathType Leaf)) { throw 'Existing SQLite file is missing.' }
    $dll = Join-Path $Directory 'LeHoangCloudServer.dll'
    if (!(Test-Path -LiteralPath $dll -PathType Leaf)) { throw "Greeting Web runtime is missing: $dll" }
    $start = [Diagnostics.ProcessStartInfo]::new($Config.Dotnet, ('"' + $dll + '"'))
    $start.WorkingDirectory = $Directory
    $start.UseShellExecute = $false
    $start.CreateNoWindow = $true
    $environment = Get-GreetingEnvironment $Config
    foreach ($item in $environment.PSObject.Properties) { $start.EnvironmentVariables[$item.Name] = [string]$item.Value }
    $start.EnvironmentVariables['DATABASE_PATH'] = $Config.Database
    $start.EnvironmentVariables['ASPNETCORE_URLS'] = "http://0.0.0.0:$($Config.Port)"
    $start.EnvironmentVariables['ASPNETCORE_ENVIRONMENT'] = 'Production'
    [Diagnostics.Process]::Start($start)
}

function Test-GreetingHealthy($Config, $Process) {
    if (!$Process -or $Process.HasExited) { return $false }
    $base = "http://127.0.0.1:$($Config.Port)"
    try {
        if ((Read-GreetingHealth "$base/greeting-platform.html") -notmatch 'greeting-platform\.js') { return $false }
        if ((Read-GreetingHealth "$base/deployment-id.txt").Trim() -ne [IO.Path]::GetFileName($Process.StartInfo.WorkingDirectory)) {
            return $false
        }
        $null = Read-GreetingHealth "$base/api/fleet/summary"
        $null = Read-GreetingHealth "$base/api/greeting/platform/stores"
    } catch [Net.WebException] {
        $response = $_.Exception.Response
        if (!$response) { return $false }
        try {
            return ([int]$response.StatusCode -eq 401 -and
                $response.ResponseUri.AbsolutePath -eq '/api/greeting/platform/stores' -and !$Process.HasExited)
        } finally { $response.Dispose() }
    } catch { }
    $false
}

function Wait-GreetingHealthy($Config, $Process, [int]$Seconds = 25) {
    $until = [DateTime]::UtcNow.AddSeconds($Seconds)
    while ([DateTime]::UtcNow -lt $until -and !$Process.HasExited) {
        if (Test-GreetingHealthy $Config $Process) { return $true }
        Start-Sleep -Milliseconds 500
    }
    $false
}

function Read-GreetingHealth($Address) {
    $request = [Net.HttpWebRequest]::Create($Address)
    $request.Timeout = 2000
    $request.ReadWriteTimeout = 2000
    $request.Proxy = $null
    $response = $request.GetResponse()
    try {
        $reader = New-Object IO.StreamReader($response.GetResponseStream())
        try { $reader.ReadToEnd() } finally { $reader.Dispose() }
    } finally { $response.Dispose() }
}

function Stop-GreetingProcess($Process) {
    if ($Process -and !$Process.HasExited) {
        $Process.Kill()
        if (!$Process.WaitForExit(10000)) { throw 'Previous Greeting Web process did not exit.' }
    }
}

function Backup-GreetingDatabase($Config, $Work, $Id) {
    $backup = Join-Path $Work "backup-$Id"
    New-Item -ItemType Directory -Path $backup -Force | Out-Null
    foreach ($suffix in @('', '-wal', '-shm', '-journal')) {
        $file = $Config.Database + $suffix
        if (Test-Path -LiteralPath $file) { Copy-Item -LiteralPath $file -Destination $backup -Force }
    }
}

if ($FunctionsOnly) { return }

function Get-GreetingLocalDirectory([string]$Path) {
    if ($Path -notmatch '^[A-Za-z]:[\\/]' -or $Path.Substring(2).Contains(':')) {
        throw 'Greeting Web requires an absolute local directory.'
    }
    $absolute = [IO.Path]::GetFullPath($Path)
    $drive = [IO.DriveInfo]::new([IO.Path]::GetPathRoot($absolute))
    if ($drive.DriveType -eq [IO.DriveType]::Network) {
        throw 'Greeting Web runtime and configuration must use local storage.'
    }
    $absolute
}

$configRoot = if ($InstallRoot) { Get-GreetingLocalDirectory $InstallRoot } else { $PSScriptRoot }
$work = if ($WorkDirectory) { Get-GreetingLocalDirectory $WorkDirectory } else { Join-Path $configRoot 'work' }

trap {
    $message = '{0:o} {1}{2}{3}{2}' -f [DateTime]::UtcNow, $_.Exception.Message,
        [Environment]::NewLine, $_.ScriptStackTrace
    try { [IO.File]::AppendAllText((Join-Path $work 'updater-error.log'), $message) } catch { }
    Write-Error -ErrorRecord $_ -ErrorAction Continue
    exit 1
}

$stateFile = Join-Path $work 'status.json'
function Read-GreetingState($File) {
    $value = Get-Content -LiteralPath $File -Raw | ConvertFrom-Json
    if ($value.active -notmatch '^\d{17}$' -or $value.attempted -notmatch '^\d{17}$') { throw 'Invalid deployment state.' }
    $value
}

$lastBootIssue = ''
while ($true) {
    try {
        $config = Get-Content -LiteralPath (Join-Path $configRoot 'config.json') -Raw | ConvertFrom-Json
        try { $state = Read-GreetingState $stateFile }
        catch { $state = Read-GreetingState "$stateFile.bak" }
        break
    } catch {
        if ($_.Exception.Message -ne $lastBootIssue) {
            $lastBootIssue = $_.Exception.Message
            try { [IO.File]::AppendAllText((Join-Path $work 'updater-error.log'), "Startup: $lastBootIssue`r`n") } catch { }
        }
        Start-Sleep -Seconds 10
    }
}

$script:stateWritePending = $false

function Sync-GreetingStatus {
    if (!$script:stateWritePending) { return }
    $temp = "$stateFile.tmp"
    try {
        [IO.File]::WriteAllText($temp, ($state | ConvertTo-Json -Compress), [Text.Encoding]::UTF8)
        if (Test-Path -LiteralPath $stateFile) { [IO.File]::Replace($temp, $stateFile, "$stateFile.bak", $true) }
        else { [IO.File]::Move($temp, $stateFile) }
        $script:stateWritePending = $false
    } catch [IO.IOException] { }
    catch [UnauthorizedAccessException] { }
}

function Write-Status($Phase, $Detail = '') {
    $state.phase = $Phase
    $state.detail = $Detail
    $state.checked = [DateTime]::UtcNow.ToString('o')
    $script:stateWritePending = $true
    Sync-GreetingStatus
}

$server = $null
$nextHealthCheck = [DateTime]::MinValue
$failedHealthChecks = 0
$ignored = New-Object 'System.Collections.Generic.HashSet[string]'
try {
    while ($true) {
        Sync-GreetingStatus
        if (!$server -or $server.HasExited) {
            try {
                $server = Start-GreetingProcess $config (Join-Path $work $state.active)
                if (!(Wait-GreetingHealthy $config $server)) { throw 'The active version failed its local health check.' }
            } catch {
                Stop-GreetingProcess $server
                $server = $null
                Write-Status 'unavailable' $_.Exception.Message
                Start-Sleep -Seconds 30
                continue
            }
            $nextHealthCheck = [DateTime]::UtcNow.AddSeconds(30)
            $failedHealthChecks = 0
            Write-Status 'online'
        } elseif ([DateTime]::UtcNow -ge $nextHealthCheck) {
            $nextHealthCheck = [DateTime]::UtcNow.AddSeconds(30)
            if (Test-GreetingHealthy $config $server) { $failedHealthChecks = 0 }
            else {
                $failedHealthChecks++
                if ($failedHealthChecks -ge 3) {
                    Write-Status 'recovering' 'Three consecutive local health checks failed.'
                    # The task owns this exact process. It never stops the listener of another service.
                    Stop-GreetingProcess $server
                    $server = $null
                    continue
                }
            }
        }
        $pending = @(Get-ChildItem -LiteralPath $config.Inbox -Filter '*.sig' -File -ErrorAction SilentlyContinue |
            Where-Object { $_.BaseName -match '^\d{17}$' -and $_.BaseName -gt $state.attempted -and !$ignored.Contains($_.BaseName) } |
            Sort-Object BaseName -Descending | Select-Object -First 1)
        if ($pending.Count) {
            $id = $pending[0].BaseName
            $candidate = $null
            try {
                $directory = Read-GreetingPackage $config.Inbox $work $id $config.PublicKey
                $state.attempted = $id
                Stop-GreetingProcess $server
                Backup-GreetingDatabase $config $work $id
                $candidate = Start-GreetingProcess $config $directory
                if (!(Wait-GreetingHealthy $config $candidate)) { throw 'The new version failed its local health check.' }
                $server = $candidate
                $nextHealthCheck = [DateTime]::UtcNow.AddSeconds(30)
                $failedHealthChecks = 0
                $state.active = $id
                Write-Status 'online'
            } catch {
                $null = $ignored.Add($id)
                Stop-GreetingProcess $candidate
                Write-Status 'rejected' $_.Exception.Message
                if ($server.HasExited) {
                    $server = $null
                    continue
                }
            }
        }
        Start-Sleep -Seconds 10
    }
} finally { Stop-GreetingProcess $server }
