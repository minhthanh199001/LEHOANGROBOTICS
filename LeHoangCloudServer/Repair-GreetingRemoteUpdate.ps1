#Requires -Version 5.1
#Requires -RunAsAdministrator
$ErrorActionPreference='Stop'
if ($PSScriptRoot.StartsWith('\\') -or !(Get-NetIPAddress -AddressFamily IPv4 | Where-Object IPAddress -eq '192.168.0.123')) {
    throw 'Run this repair on server 192.168.0.123, from the local disk.'
}
$taskName='LeHoangRobotics Greeting Web'
$task=Get-ScheduledTask -TaskName $taskName
$work=Join-Path $env:ProgramData 'LeHoangRobotics\GreetingWeb\work'
$stateFile=Join-Path $work 'status.json'
$state=Get-Content -LiteralPath $stateFile -Raw | ConvertFrom-Json
if ($state.active -notmatch '^\d{17}$') { throw 'Active runtime marker is invalid.' }
Write-Host "Updater before repair: $($task.State). Last status: $($state.phase)."
if($state.detail){Write-Host $state.detail}
$ids=@(Get-NetTCPConnection -LocalPort 5050 -State Listen -ErrorAction SilentlyContinue | Select-Object -ExpandProperty OwningProcess -Unique)
foreach($id in $ids) {
    $server=Get-CimInstance Win32_Process -Filter "ProcessId=$id"
    if ($server.Name -ne 'dotnet.exe' -or $server.CommandLine -notmatch [regex]::Escape($work + '\') -or
        $server.CommandLine -notmatch 'LeHoangCloudServer\.dll') { throw "Port 5050 is not owned by the managed Greeting Web." }
}
Stop-ScheduledTask -TaskName $taskName
foreach($id in $ids){
    $server=Get-CimInstance Win32_Process -Filter "ProcessId=$id"
    if($server.Name -eq 'dotnet.exe' -and $server.CommandLine -match [regex]::Escape($work+'\') -and $server.CommandLine -match 'LeHoangCloudServer\.dll'){
        Stop-Process -Id $id
        Wait-Process -Id $id -Timeout 10 -ErrorAction SilentlyContinue
    }
}
Copy-Item -LiteralPath $stateFile -Destination "$stateFile.before-repair" -Force
$state.attempted=$state.active
$state.phase='starting'
$state.detail=''
$state | ConvertTo-Json | Set-Content -LiteralPath $stateFile -Encoding UTF8
Start-ScheduledTask -TaskName $taskName
$until=[DateTime]::UtcNow.AddSeconds(70)
while([DateTime]::UtcNow -lt $until) {
    try { $current=Get-Content -LiteralPath $stateFile -Raw -ErrorAction Stop | ConvertFrom-Json } catch {Start-Sleep -Milliseconds 300; continue}
    if($current.phase -eq 'online' -and $current.active -gt $state.active){Write-Host "Ready: $($current.active)"; return}
    if($current.phase -eq 'rejected'){throw "Update rejected: $($current.detail)"}
    Start-Sleep -Seconds 2
}
throw "Updater status: $($current.phase) $($current.detail)"
