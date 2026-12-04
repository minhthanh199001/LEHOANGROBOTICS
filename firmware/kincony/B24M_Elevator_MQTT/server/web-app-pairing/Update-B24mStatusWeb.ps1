[CmdletBinding(DefaultParameterSetName = 'Install')]
param(
    [Parameter(Mandatory, ParameterSetName = 'Check')][switch]$CheckOnly,
    [Parameter(Mandatory, ParameterSetName = 'Rollback')][switch]$Rollback,
    [ValidateSet('StatusPoll', 'CabinSave', 'MonitorTabs', 'FloorSelect', 'FloorPoints', 'FloorPointsReload', 'Di8Presentation', 'Di8DoorState')][string]$Release = 'StatusPoll',
    [ValidateNotNullOrEmpty()][string]$ProjectRoot = $PSScriptRoot
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$beforeSha = 'E73B25DEA63F790EAB3714BD6584BF6713DFD5DCFCAC8F5A3E76138833EC55BE'
$afterSha = '80375BE56DE7AF70F17C126BE70A71705BA805E01F1B88B8204B15807BBE3081'
$alternateBeforeSha = $null
$releaseFolder = 'b24m-status-poll-20261202'
if ($Release -eq 'CabinSave') {
    $beforeSha = $afterSha
    $afterSha = '8F2EBBFD9251129BA71250A328001B1AC1C9384B9E5B181DEB0AA783235F9B07'
    $releaseFolder = 'b24m-cabin-save-20261202'
} elseif ($Release -eq 'MonitorTabs') {
    $beforeSha = 'C188762DE574E8146C0BDC71BC65E5B730889AFF56E409254959BEB311D29287'
    $afterSha = 'CB45EE19516886F640B29E64F77EFDA12C38D9E7D24083CADED9E5634F57BB03'
    $releaseFolder = 'b24m-monitor-tabs-20261204'
} elseif ($Release -eq 'FloorSelect') {
    $beforeSha = 'CB45EE19516886F640B29E64F77EFDA12C38D9E7D24083CADED9E5634F57BB03'
    $afterSha = '0E4DA12E701C268C659745902E09661833C48EC79E5EC3BE266AF2CA7C13CA84'
    $releaseFolder = 'b24m-floor-select-20261204'
} elseif ($Release -eq 'FloorPoints') {
    $beforeSha = '0E4DA12E701C268C659745902E09661833C48EC79E5EC3BE266AF2CA7C13CA84'
    $afterSha = '92A4D6D79D11B217C591C2F2D237D4C8056D7CAC69E6236471EC75D19F09E4BE'
    $releaseFolder = 'b24m-floor-points-20261204'
} elseif ($Release -eq 'FloorPointsReload') {
    $beforeSha = '0E4DA12E701C268C659745902E09661833C48EC79E5EC3BE266AF2CA7C13CA84'
    $afterSha = 'CB569A1625CEB0D8BFA4DD78C0A91E0FC5E4DAA47EB55BDB089A2A48BB99A6E4'
    $releaseFolder = 'b24m-floor-points-reload-20261204'
} elseif ($Release -eq 'Di8Presentation') {
    $beforeSha = 'E24337754FCD1265304B4575683F1DDB14341F5330B59F5D3500BDD3ACCDB3BD'
    $afterSha = '3FF981148E829138CD880C7FF4D79CE01F83B5E2D8E12A3B4C6789F5CDB4A104'
    $releaseFolder = 'b24m-di8-display-20261204'
} elseif ($Release -eq 'Di8DoorState') {
    $beforeSha = 'E24337754FCD1265304B4575683F1DDB14341F5330B59F5D3500BDD3ACCDB3BD'
    $alternateBeforeSha = '3FF981148E829138CD880C7FF4D79CE01F83B5E2D8E12A3B4C6789F5CDB4A104'
    $afterSha = 'F41FD8B5B60DE842AF627699F0A95F80978D35ED30AACAC93EA3AF3F7C09D2E3'
    $releaseFolder = 'b24m-di8-door-state-20261204'
}
$acceptedBeforeHashes = @($beforeSha)
if ($alternateBeforeSha) { $acceptedBeforeHashes += $alternateBeforeSha }
$releaseRoot = Join-Path (Join-Path $ProjectRoot 'remote-updates') $releaseFolder
$payloadFile = Join-Path $releaseRoot 'wwwroot\index.html'
$backupRoot = Join-Path $releaseRoot 'backup'

$indexFiles = @(
    [pscustomobject]@{
        Name = 'Source'
        Path = Join-Path $ProjectRoot 'wwwroot\index.html'
        Backup = Join-Path $backupRoot 'source-index.html'
    }
    [pscustomobject]@{
        Name = 'Fleet runtime'
        Path = Join-Path $ProjectRoot 'bin\Release\net8.0\wwwroot\index.html'
        Backup = Join-Path $backupRoot 'runtime-index.html'
    }
)

function Get-IndexFile([string]$FilePath) {
    $bytes = [IO.File]::ReadAllBytes($FilePath)
    $algorithm = [Security.Cryptography.SHA256]::Create()
    try {
        $hash = [BitConverter]::ToString($algorithm.ComputeHash($bytes)).Replace('-', '')
        [pscustomobject]@{ Bytes = $bytes; Hash = $hash }
    } finally {
        $algorithm.Dispose()
    }
}

function Confirm-FileHash([string]$FilePath, [string]$Expected) {
    $actual = (Get-IndexFile $FilePath).Hash
    if ($actual -cne $Expected) {
        throw "Unexpected SHA-256 for $FilePath. Found $actual; expected $Expected."
    }
}

function Save-IndexBackup($State) {
    $backupFile = $State.Target.Backup
    if (-not [IO.File]::Exists($backupFile)) {
        $temporary = $backupFile + '.' + [Guid]::NewGuid().ToString('N') + '.tmp'
        try {
            [IO.File]::WriteAllBytes($temporary, $State.Original.Bytes)
            Confirm-FileHash $temporary $beforeSha
            [IO.File]::Move($temporary, $backupFile)
        } finally {
            if ([IO.File]::Exists($temporary)) { [IO.File]::Delete($temporary) }
        }
    }
    Confirm-FileHash $backupFile $beforeSha
}

function Set-IndexFile([string]$FilePath, [string]$FromHash, $ToFile) {
    Confirm-FileHash $FilePath $FromHash
    $workFile = $FilePath + '.b24m-' + [Guid]::NewGuid().ToString('N')
    $temporary = $workFile + '.tmp'
    $replaced = $workFile + '.previous'
    try {
        [IO.File]::WriteAllBytes($temporary, $ToFile.Bytes)
        Confirm-FileHash $temporary $ToFile.Hash
        Confirm-FileHash $FilePath $FromHash
        [IO.File]::Replace($temporary, $FilePath, $replaced)
        Confirm-FileHash $FilePath $ToFile.Hash
    } finally {
        foreach ($work in @($temporary, $replaced)) {
            if ([IO.File]::Exists($work)) { [IO.File]::Delete($work) }
        }
    }
}

if (-not [IO.File]::Exists((Join-Path $ProjectRoot 'LeHoangCloudServer.csproj'))) {
    throw 'Place the launcher and this script in the LeHoangCloudServer project root.'
}
if (-not [IO.Directory]::Exists($releaseRoot)) {
    throw "Staged update folder is missing: $releaseRoot"
}

$lock = $null
try {
    if (-not $CheckOnly) {
        $lock = [IO.File]::Open(
            (Join-Path $releaseRoot '.update.lock'), [IO.FileMode]::OpenOrCreate,
            [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
    }

    $states = @(foreach ($target in $indexFiles) {
        $original = Get-IndexFile $target.Path
        if ($acceptedBeforeHashes -cnotcontains $original.Hash -and $original.Hash -cne $afterSha) {
            throw "Unexpected SHA-256 at $($target.Path): $($original.Hash). No index files changed."
        }
        [pscustomobject]@{ Target = $target; Original = $original; Destination = $null }
    })

    if ($alternateBeforeSha) {
        $liveBaselines = @($states | Where-Object { $_.Original.Hash -cne $afterSha } |
            ForEach-Object { $_.Original.Hash } | Select-Object -Unique)
        if ($liveBaselines.Count -gt 1) {
            throw 'Source and runtime indexes have different previous versions. No index files changed.'
        }
        if ($liveBaselines.Count -eq 1) {
            $beforeSha = $liveBaselines[0]
        } elseif ($Rollback) {
            $beforeSha = (Get-IndexFile $indexFiles[0].Backup).Hash
            if ($acceptedBeforeHashes -cnotcontains $beforeSha) {
                throw 'Backup SHA-256 does not match a supported prior version. No index files changed.'
            }
        }
    }

    $beforeCount = @($states | Where-Object { $_.Original.Hash -ceq $beforeSha }).Count
    if (-not $Rollback) {
        $payload = Get-IndexFile $payloadFile
        if ($payload.Hash -cne $afterSha) {
            throw "Staged payload SHA-256 did not match: $payloadFile. No index files changed."
        }
        if ($beforeCount -eq 1) {
            throw 'Detected a partially installed update. Run /rollback before installing again.'
        }
        foreach ($state in $states) { $state.Destination = $payload }
    }

    if ($CheckOnly) {
        foreach ($state in $states) {
            Write-Host "$($state.Target.Name) SHA-256: $($state.Original.Hash)"
        }
        if ($beforeCount -eq 2) {
            Write-Host 'Both indexes are on the expected previous version. Staged update is valid.'
        } else {
            Write-Host 'Both indexes and the staged update match the new version.'
        }
        return
    }

    if ($Rollback) {
        if ($beforeCount -eq 2) {
            Write-Host 'Both indexes already match the previous version.'
            return
        }
        foreach ($state in $states) {
            $state.Destination = Get-IndexFile $state.Target.Backup
            if ($state.Destination.Hash -cne $beforeSha) {
                throw "Backup SHA-256 did not match: $($state.Target.Backup). No index files changed."
            }
        }
    } else {
        if ($beforeCount -eq 0) {
            Write-Host 'Both indexes already match the staged update.'
            return
        }
        [void][IO.Directory]::CreateDirectory($backupRoot)
        foreach ($state in $states) { Save-IndexBackup $state }
    }

    $attempted = [Collections.Generic.List[object]]::new()
    try {
        foreach ($state in $states) {
            if ($state.Original.Hash -ceq $state.Destination.Hash) { continue }
            $attempted.Add($state)
            Set-IndexFile $state.Target.Path $state.Original.Hash $state.Destination
        }
        foreach ($state in $states) { Confirm-FileHash $state.Target.Path $state.Destination.Hash }
    } catch {
        $failure = $_.Exception.Message
        $restoreFailures = @(foreach ($state in $attempted) {
            try {
                $currentHash = (Get-IndexFile $state.Target.Path).Hash
                if ($currentHash -cne $state.Original.Hash) {
                    Set-IndexFile $state.Target.Path $state.Destination.Hash $state.Original
                }
            } catch {
                $_.Exception.Message
            }
        })
        if ($restoreFailures.Count -gt 0) {
            throw ("Update failed: $failure. Automatic recovery needs attention: " + ($restoreFailures -join ' | '))
        }
        throw "Update failed; the original index file hashes were restored. $failure"
    }

    if ($Rollback) {
        Write-Host 'Rollback verified for both indexes.'
    } else {
        Write-Host 'B24M status update installed and verified for both indexes.'
        Write-Host "Backups: $backupRoot"
    }
    Write-Host 'Database files and service processes were not changed.'
} finally {
    if ($null -ne $lock) { $lock.Dispose() }
}
