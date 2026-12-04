[CmdletBinding(DefaultParameterSetName = 'Upload')]
param(
    [Parameter(Mandatory, ParameterSetName = 'Prepare')]
    [switch]$Prepare,

    [Parameter(Mandatory, ParameterSetName = 'Build')]
    [switch]$Build,

    [Parameter(Mandatory, ParameterSetName = 'Build')]
    [string]$SketchDirectory,

    [Parameter(Mandatory, ParameterSetName = 'Check')]
    [switch]$Check,

    [Parameter(Mandatory, ParameterSetName = 'Monitor')]
    [switch]$Monitor,

    [Parameter(ParameterSetName = 'Monitor')]
    [ValidateRange(0, 10000)]
    [int]$Samples = 0,

    [Parameter(Mandatory)]
    [ValidatePattern('^[a-z0-9][a-z0-9_-]{0,63}$')]
    [string]$ModuleId,

    [Parameter(Mandatory, ParameterSetName = 'Check')]
    [Parameter(Mandatory, ParameterSetName = 'Monitor')]
    [Parameter(Mandatory, ParameterSetName = 'Upload')]
    [string]$BoardIp,

    [Parameter(Mandatory, ParameterSetName = 'Upload')]
    [string]$FirmwareFile
)

$ErrorActionPreference = 'Stop'
$otaPort = 8443
if ($ModuleId -cne $ModuleId.ToLowerInvariant()) { throw 'Enter a lowercase module ID.' }
$dnsName = 'b24m-ota.local'
$configRoot = Join-Path $env:LOCALAPPDATA 'B24M-OTA'
$deviceDirectory = Join-Path $configRoot $ModuleId
$certificatePath = Join-Path $deviceDirectory 'certificate.pem'
$headerName = 'EthernetOtaConfig.local.h'
$headerPath = Join-Path $deviceDirectory $headerName
$ascii = [Text.Encoding]::ASCII

function Find-GitTool([string]$Name) {
    $git = Get-Command git.exe -CommandType Application -ErrorAction SilentlyContinue |
        Select-Object -First 1
    if (!$git) {
        throw 'Git for Windows is needed to locate OpenSSL.'
    }
    $gitRoot = Split-Path -Parent (Split-Path -Parent $git.Source)
    foreach ($subdirectory in @('mingw64\bin', 'mingw32\bin', 'usr\bin')) {
        $candidate = Join-Path (Join-Path $gitRoot $subdirectory) $Name
        if ([IO.File]::Exists($candidate)) {
            return $candidate
        }
    }
    throw "Cannot find $Name in Git for Windows."
}

function New-DeviceConfig {
    if (Test-Path -LiteralPath $deviceDirectory) {
        if ([IO.File]::Exists($certificatePath) -and [IO.File]::Exists($headerPath)) {
            Write-Host 'Existing device configuration preserved.'
            Write-Host $headerPath
            return
        }
        throw "Device directory is incomplete. Recover the original configuration in $deviceDirectory."
    }

    $openssl = Find-GitTool 'openssl.exe'
    [void][IO.Directory]::CreateDirectory($configRoot)
    $stage = Join-Path $configRoot ('.prepare-' + [Guid]::NewGuid().ToString('N'))
    [void][IO.Directory]::CreateDirectory($stage)
    $stageCertificate = Join-Path $stage 'certificate.pem'
    $stageKey = Join-Path $stage 'key.tmp'
    $stageHeader = Join-Path $stage $headerName
    try {
        $opensslArgs = @(
            'req', '-x509', '-newkey', 'ec', '-pkeyopt', 'ec_paramgen_curve:prime256v1',
            '-nodes', '-sha256', '-days', '3650', '-subj', "/CN=$dnsName",
            '-addext', "subjectAltName=DNS:$dnsName",
            '-addext', 'basicConstraints=critical,CA:FALSE',
            '-addext', 'keyUsage=critical,digitalSignature',
            '-addext', 'extendedKeyUsage=serverAuth',
            '-keyout', $stageKey, '-out', $stageCertificate
        )
        & { $ErrorActionPreference = 'Continue'; & $openssl @opensslArgs 2>$null | Out-Null }
        if ($LASTEXITCODE -ne 0) {
            throw 'OpenSSL could not generate the device certificate.'
        }
        $random = New-Object byte[] 32
        $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
        try {
            $rng.GetBytes($random)
        } finally {
            $rng.Dispose()
        }
        $token = [BitConverter]::ToString($random).Replace('-', '').ToLowerInvariant()
        [Array]::Clear($random, 0, $random.Length)
        $certificate = ([IO.File]::ReadAllText($stageCertificate)).Trim() + [char]10
        $key = ([IO.File]::ReadAllText($stageKey)).Trim() + [char]10
        $header = @"
#pragma once
constexpr char kOtaCertificate[] = R"B24M_OTA($certificate)B24M_OTA";
constexpr char kOtaPrivateKey[] = R"B24M_OTA($key)B24M_OTA";
constexpr char kOtaToken[] = "$token";
constexpr char kOtaModuleId[] = "$ModuleId";
constexpr char kOtaMarker[] = "B24M OTA v1:$ModuleId";
"@
        [IO.File]::WriteAllText($stageHeader, $header, $ascii)
        [IO.File]::Delete($stageKey)
        [IO.Directory]::Move($stage, $deviceDirectory)
        Write-Host "Saved device OTA configuration for $ModuleId."
        Write-Host $headerPath
    } finally {
        foreach ($file in @($stageKey, $stageCertificate, $stageHeader)) {
            if ([IO.File]::Exists($file)) { [IO.File]::Delete($file) }
        }
        if ([IO.Directory]::Exists($stage)) {
            [IO.Directory]::Delete($stage)
        }
    }
}

function Get-FirmwareIdentity([string]$Path, [int64]$MaxLength) {
    $file = Get-Item -LiteralPath $Path
    if ($file -isnot [IO.FileInfo] -or $file.Extension -ne '.bin' -or
        $file.Length -lt 208 -or $file.Length -gt $MaxLength) {
        throw "Select an ESP32-S3 application .bin no larger than $MaxLength bytes."
    }

    $bytes = [IO.File]::ReadAllBytes($file.FullName)
    $appDescriptor = [BitConverter]::ToUInt32($bytes, 32)
    $chipId = [BitConverter]::ToUInt16($bytes, 12)
    if ($bytes[0] -ne 0xE9 -or $chipId -ne 9 -or $appDescriptor -ne [uint32]2882360370) {
        throw 'This file is not a raw ESP32-S3 application. Use the sketch .ino.bin.'
    }
    $identityMarker = "B24M OTA v1:$ModuleId" + [char]0
    if ($ascii.GetString($bytes).IndexOf($identityMarker, [StringComparison]::Ordinal) -lt 0) {
        throw "This firmware has no Ethernet OTA identity for $ModuleId."
    }

    $build = [BitConverter]::ToString($bytes, 176, 32).Replace('-', '').ToLowerInvariant()
    return [pscustomobject]@{ Path = $file.FullName; Build = $build }
}

function Build-Firmware {
    if (![IO.File]::Exists($certificatePath) -or ![IO.File]::Exists($headerPath)) {
        throw "No local device configuration for $ModuleId. Run -Prepare first."
    }
    $source = Get-Item -LiteralPath $SketchDirectory
    $sketch = 'B24M_Elevator_MQTT'
    if ($source -isnot [IO.DirectoryInfo] -or
        ![IO.File]::Exists((Join-Path $source.FullName "$sketch.ino")) -or
        ![IO.File]::Exists((Join-Path $source.FullName 'partitions.csv'))) {
        throw 'Select the B24M_Elevator_MQTT sketch directory with its original partitions.csv.'
    }

    $sourceModule = [regex]::Match(
        [IO.File]::ReadAllText((Join-Path $source.FullName "$sketch.ino")),
        '(?m)^\s*(?:static\s+)?constexpr\s+char\s+kModuleId\s*\[\s*\]\s*=\s*"([a-z0-9][a-z0-9_-]{0,63})"\s*;'
    )
    if (!$sourceModule.Success -or $sourceModule.Groups[1].Value -cne $ModuleId) {
        throw "Set kModuleId in the sketch to $ModuleId before building."
    }

    $arduino = Get-Command arduino-cli.exe -CommandType Application -ErrorAction SilentlyContinue |
        Select-Object -First 1 -ExpandProperty Source
    if (!$arduino) {
        $arduino = Join-Path $env:ProgramFiles 'Arduino IDE\resources\app\lib\backend\resources\arduino-cli.exe'
    }
    if (![IO.File]::Exists($arduino)) {
        throw 'Arduino CLI was not found. Install Arduino IDE and the esp32 Arduino core 4.0.0.'
    }
    $installedCore = & { $ErrorActionPreference = 'Continue'; & $arduino core list }
    if ($LASTEXITCODE -ne 0 -or ($installedCore -join [char]10) -notmatch '(?m)^esp32:esp32\s+4\.0\.0\s') {
        throw 'Install version 4.0.0 of esp32 by Espressif Systems in Arduino IDE.'
    }

    $build = Join-Path $deviceDirectory ('build-' + [DateTime]::Now.ToString('yyyyMMdd-HHmmss') + '-' +
        [Guid]::NewGuid().ToString('N').Substring(0, 8))
    $workSketch = Join-Path $build $sketch
    $workCache = Join-Path $build 'cache'
    $output = Join-Path $build 'output'
    [void][IO.Directory]::CreateDirectory($workSketch)
    [void][IO.Directory]::CreateDirectory($workCache)
    [void][IO.Directory]::CreateDirectory($output)
    Get-ChildItem -LiteralPath $source.FullName -File |
        Where-Object { $_.Extension -in @('.ino', '.c', '.cpp', '.h', '.hpp', '.csv') -and $_.Name -ne $headerName } |
        Copy-Item -Destination $workSketch
    Copy-Item -LiteralPath $headerPath -Destination (Join-Path $workSketch $headerName)

    $fqbn = 'esp32:esp32:esp32s3:FlashSize=16M,PSRAM=opi,USBMode=hwcdc,CDCOnBoot=cdc,UploadMode=default'
    Push-Location -LiteralPath $workSketch
    try {
        & { $ErrorActionPreference = 'Continue'; & $arduino compile --fqbn $fqbn --build-path $workCache --output-dir $output $workSketch }
        if ($LASTEXITCODE -ne 0) {
            throw 'Arduino compilation failed.'
        }
    } finally {
        Pop-Location
    }
    $firmware = Get-FirmwareIdentity (Join-Path $output "$sketch.ino.bin") 0x140000
    Write-Host "Ethernet OTA application for $ModuleId"
    Write-Host $firmware.Path
}

function Invoke-BoardHttps([string[]]$RequestArgs, [string]$Resource = '/firmware') {
    $ErrorActionPreference = 'Continue'
    $baseArgs = @(
        '-q', '--silent', '--fail-with-body', '--connect-timeout', '12', '--noproxy', '*',
        '--proto', '=https', '--cacert', $certificatePath, '--resolve',
        "$($dnsName):$($otaPort):$normalizedIp", '--header', '@-', '--write-out', '\n%{http_code}'
    )
    # Pass the token through stdin so it is not visible in the curl command line.
    $lines = @("Authorization: Bearer $token" |
        & $curl @baseArgs @RequestArgs "https://$($dnsName):${otaPort}$Resource")
    $curlExit = $LASTEXITCODE
    $httpStatus = 0
    $body = ''
    if ($lines.Count -gt 0 -and $lines[-1] -match '^[0-9]{3}$') {
        $httpStatus = [int]$lines[-1]
        if ($lines.Count -gt 1) {
            $body = $lines[0..($lines.Count - 2)] -join [char]10
        }
    }
    return [pscustomobject]@{ Exit = $curlExit; HttpStatus = $httpStatus; Body = $body }
}

function Read-BoardStatus {
    $result = Invoke-BoardHttps @('--max-time', '16')
    if ($result.Exit -ne 0 -or $result.HttpStatus -ne 200) {
        return $null
    }

    try {
        $status = $result.Body | ConvertFrom-Json
    } catch {
        throw 'The board did not return a valid OTA status.'
    }
    if ($status.moduleId -cne $ModuleId -or $status.slot -cnotin @('ota_0', 'ota_1') -or
        $status.build -cnotmatch '^[0-9a-f]{64}$' -or
        ($status.maxBytes -isnot [int] -and $status.maxBytes -isnot [long]) -or
        $status.maxBytes -le 208 -or $status.maxBytes -gt 32MB) {
        throw 'The board OTA status did not match the expected module or partition.'
    }
    return $status
}

function Watch-BoardDiagnostics {
    $fields = @(
        'moduleId', 'build', 'uptimeMs', 'phase', 'ip', 'gateway', 'utc', 'clockReady',
        'connected', 'bindingSubscribed', 'online', 'bench', 'lastError', 'tcpError',
        'tlsError', 'socketError', 'connack', 'tlsVerifyFlags', 'bindingRevision', 'lastStateMs',
        'connectionAttempts', 'disconnects', 'lastDisconnectReason', 'lastBrokerAckMs', 'reconnectDelayMs'
    )
    $sample = 0
    while ($Samples -eq 0 -or $sample -lt $Samples) {
        $result = Invoke-BoardHttps -RequestArgs @('--max-time', '16') -Resource '/diagnostics'
        if ($result.HttpStatus -eq 404) {
            throw 'The running firmware has no Ethernet diagnostics endpoint. Use -Check to identify its build.'
        }
        if ($result.Exit -ne 0 -or $result.HttpStatus -ne 200) {
            throw "Cannot read authenticated diagnostics from $ModuleId at ${BoardIp}:$otaPort (curl $($result.Exit), HTTP $($result.HttpStatus))."
        }
        try {
            $status = $result.Body | ConvertFrom-Json -ErrorAction Stop
        } catch {
            throw 'The board returned invalid Ethernet diagnostics.'
        }
        if ($status.moduleId -cne $ModuleId -or $status.build -cnotmatch '^[0-9a-f]{64}$' -or
            $status.phase -cnotmatch '^[A-Z_]{1,40}$') {
            throw 'The diagnostics response did not match the expected module or format.'
        }
        $status | Select-Object -Property $fields | ConvertTo-Json -Compress
        ++$sample
        if ($Samples -eq 0 -or $sample -lt $Samples) { Start-Sleep -Seconds 2 }
    }
}

if ($Prepare) {
    New-DeviceConfig
    return
}

if ($Build) {
    Build-Firmware
    return
}

[Net.IPAddress]$ip = $null
if ($BoardIp -notmatch '^(?:[0-9]{1,3}\.){3}[0-9]{1,3}$' -or
    ![Net.IPAddress]::TryParse($BoardIp, [ref]$ip) -or
    $ip.AddressFamily -ne [Net.Sockets.AddressFamily]::InterNetwork) {
    throw 'Enter the local IPv4 address of the B24M.'
}
$normalizedIp = $ip.ToString()
if ($normalizedIp -cne $BoardIp) {
    throw 'Enter an IPv4 address without leading zeros.'
}
if (![IO.File]::Exists($certificatePath) -or ![IO.File]::Exists($headerPath)) {
    throw "No device configuration for $ModuleId. Run -Prepare before installing the first OTA firmware."
}
$localConfig = [IO.File]::ReadAllText($headerPath)
$tokenMatches = [regex]::Matches($localConfig, '(?m)^\s*constexpr char kOtaToken\[\] = "([0-9a-f]{64})";\s*$')
$moduleMatches = [regex]::Matches($localConfig, '(?m)^\s*constexpr char kOtaModuleId\[\] = "([a-z0-9_-]+)";\s*$')
if ($tokenMatches.Count -ne 1 -or $moduleMatches.Count -ne 1 -or
    $moduleMatches[0].Groups[1].Value -cne $ModuleId) {
    throw 'The local OTA configuration does not match the selected module.'
}
$token = $tokenMatches[0].Groups[1].Value
$curl = (Get-Command curl.exe -CommandType Application | Select-Object -First 1).Source
if ($Monitor) {
    Watch-BoardDiagnostics
    return
}
$previous = Read-BoardStatus
if (!$previous) {
    throw "Cannot establish an authenticated HTTPS connection to $ModuleId at $BoardIp on port $otaPort."
}
if ($Check) {
    Write-Host "B24M $ModuleId responds through HTTPS."
    Write-Host "Slot $($previous.slot), limit $($previous.maxBytes) bytes, build $($previous.build)."
    return
}

$firmware = Get-FirmwareIdentity $FirmwareFile $previous.maxBytes
if ($firmware.Build -ceq $previous.build) {
    Write-Host "This firmware is already running on $ModuleId in slot $($previous.slot)."
    return
}
Write-Host "Uploading the application to $ModuleId at $BoardIp..."
$upload = Invoke-BoardHttps @(
    '--max-time', '390', '--header', 'Content-Type: application/octet-stream',
    '--header', 'Expect:', '--data-binary', ('@' + $firmware.Path)
)
if ($upload.HttpStatus -eq 409) {
    $reason = ''
    try {
        $reason = ($upload.Body | ConvertFrom-Json).error
    } catch {
        # A malformed error body may not be echoed in the terminal.
    }
    if ($reason -isnot [string] -or $reason -cnotmatch '^[A-Za-z0-9_. -]{1,100}$' -or
        $reason.Contains($token)) {
        $reason = 'The board is busy. Wait for the cabin and test outputs to be idle.'
    }
    throw "B24M refused the update (HTTP 409): $reason"
}
if ($upload.Exit -notin @(0, 28, 52, 55, 56)) {
    $reason = ''
    try {
        $detail = ($upload.Body | ConvertFrom-Json).error
        if ($detail -is [string] -and $detail -cmatch '^[A-Za-z0-9_. -]{1,100}$' -and !$detail.Contains($token)) {
            $reason = " $detail"
        }
    } catch {
        # Only report recognized board error text.
    }
    throw "Upload failed on $ModuleId (HTTP $($upload.HttpStatus), curl exit $($upload.Exit)).$reason"
}

$deadline = [DateTime]::UtcNow.AddSeconds(45)
do {
    Start-Sleep -Seconds 2
    $current = Read-BoardStatus
    if ($current -and $current.slot -cne $previous.slot -and $current.build -ceq $firmware.Build) {
        Write-Host "OTA verified on $ModuleId. Slot $($previous.slot) switched to $($current.slot)."
        Write-Host "Running build $($current.build)."
        return
    }
} while ([DateTime]::UtcNow -lt $deadline)

throw 'Could not verify the new firmware after reboot. Check the board before sending another update.'
