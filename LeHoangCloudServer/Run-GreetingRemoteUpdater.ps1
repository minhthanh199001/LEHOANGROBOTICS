#Requires -Version 5.1
param([switch]$FunctionsOnly)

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

function Wait-GreetingHealthy($Config, $Process, [int]$Seconds = 25) {
    $until = [DateTime]::UtcNow.AddSeconds($Seconds)
    $base = "http://127.0.0.1:$($Config.Port)"
    while ([DateTime]::UtcNow -lt $until -and !$Process.HasExited) {
        try {
            if ((Read-GreetingHealth "$base/greeting-platform.html") -notmatch 'greeting-platform\.js') { throw 'Greeting Platform page missing.' }
            if ((Read-GreetingHealth "$base/deployment-id.txt").Trim() -ne [IO.Path]::GetFileName($Process.StartInfo.WorkingDirectory)) {
                throw 'Wrong runtime is serving the port.'
            }
            $null = Read-GreetingHealth "$base/api/fleet/summary"
            try { $null = Read-GreetingHealth "$base/api/greeting/platform/stores" }
            catch [Net.WebException] {
                if ($_.Exception.Response -and [int]$_.Exception.Response.StatusCode -eq 401) {
                    $_.Exception.Response.Dispose()
                    return !$Process.HasExited
                }
                throw
            }
        } catch { }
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

trap {
    $message = '{0:o} {1}{2}{3}{2}' -f [DateTime]::UtcNow, $_.Exception.Message,
        [Environment]::NewLine, $_.ScriptStackTrace
    try { [IO.File]::AppendAllText((Join-Path $PSScriptRoot 'work\updater-error.log'), $message) } catch { }
    Write-Error -ErrorRecord $_ -ErrorAction Continue
    exit 1
}

$config = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'config.json') -Raw | ConvertFrom-Json
$work = Join-Path $PSScriptRoot 'work'
$stateFile = Join-Path $work 'status.json'
$state = Get-Content -LiteralPath $stateFile -Raw | ConvertFrom-Json
if ($state.active -notmatch '^\d{17}$' -or $state.attempted -notmatch '^\d{17}$') { throw 'Invalid deployment state.' }

function Write-Status($Phase, $Detail = '') {
    $state.phase = $Phase
    $state.detail = $Detail
    $state.checked = [DateTime]::UtcNow.ToString('o')
    $json = $state | ConvertTo-Json -Compress
    $temp = "$stateFile.tmp"
    [IO.File]::WriteAllText($temp, $json, [Text.Encoding]::UTF8)
    for ($attempt = 0; $attempt -lt 3; $attempt++) {
        try {
            [IO.File]::Replace($temp, $stateFile, "$stateFile.bak", $true)
            return
        } catch [IO.IOException] {
            if ($attempt -eq 2) { throw }
            Start-Sleep -Milliseconds 100
        }
    }
}

$server = $null
$ignored = New-Object 'System.Collections.Generic.HashSet[string]'
try {
    while ($true) {
        if (!$server -or $server.HasExited) {
            $server = Start-GreetingProcess $config (Join-Path $work $state.active)
            if (!(Wait-GreetingHealthy $config $server)) {
                Stop-GreetingProcess $server
                Write-Status 'unavailable' 'The active version failed its local health check.'
                Start-Sleep -Seconds 30
                continue
            }
            Write-Status 'online'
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
                $state.active = $id
                Write-Status 'online'
            } catch {
                $null = $ignored.Add($id)
                Stop-GreetingProcess $candidate
                Write-Status 'rejected' $_.Exception.Message
                if ($server.HasExited) {
                    $server = Start-GreetingProcess $config (Join-Path $work $state.active)
                    if (!(Wait-GreetingHealthy $config $server)) {
                        Stop-GreetingProcess $server
                        Write-Status 'unavailable' 'The previous version failed to restart.'
                    }
                }
            }
        }
        Start-Sleep -Seconds 10
    }
} finally { Stop-GreetingProcess $server }
