$ErrorActionPreference = 'Stop'

Write-Host "================================================================" -ForegroundColor Cyan
Write-Host "   LE HOANG ROBOTICS - CLOUD FLEET REVERSE PROXY GATEWAY" -ForegroundColor Cyan
Write-Host "  Nginx (5050) -> Lucki Fleet (5055) + Greetingbot (5051)" -ForegroundColor Cyan
Write-Host "================================================================" -ForegroundColor Cyan
Write-Host ""

$isAdmin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
if (-not $isAdmin) {
    Write-Host "[*] Dang yeu cau quyen Administrator..." -ForegroundColor Yellow
    $scriptPath = $MyInvocation.MyCommand.Path
    Start-Process -FilePath (Join-Path $PSHOME 'powershell.exe') -Verb RunAs -ArgumentList ('-NoProfile -ExecutionPolicy Bypass -NoExit -File "' + $scriptPath + '"')
    exit
}

$projectRoot = "F:\EDU\2026\LEHOANGROBOTICS"
$nginxDir = Join-Path $projectRoot "nginx"
$nginxExe = Join-Path $nginxDir "nginx.exe"
$nginxConf = Join-Path $nginxDir "conf\nginx.conf"

# 1. Giai phong cac cong 5050, 5051, 5055 & Dung Nginx cu
Write-Host "[1/5] Kiem tra va giai phong cac Port 5050, 5051, 5055..." -ForegroundColor Yellow
Get-Process -Name "nginx" -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue
Start-Sleep -Milliseconds 500

foreach ($p in @(5050, 5051, 5055)) {
    $pids = @(Get-NetTCPConnection -LocalPort $p -State Listen -ErrorAction SilentlyContinue | Select-Object -ExpandProperty OwningProcess -Unique)
    foreach ($pidToKill in $pids) {
        try {
            Stop-Process -Id $pidToKill -Force -ErrorAction SilentlyContinue
            Write-Host "      -> Da giai phong Port $p (PID $pidToKill)" -ForegroundColor Green
        } catch { }
    }
}
Start-Sleep -Seconds 1

# Build ban Release moi nhat sau khi da giai phong file lock
Write-Host "[1b/5] Dang build ban Release moi nhat cho LeHoangCloudServer..." -ForegroundColor Yellow
& dotnet build (Join-Path $projectRoot "LeHoangCloudServer\LeHoangCloudServer.csproj") -c Release --no-restore
if ($LASTEXITCODE -ne 0) {
    Write-Host "      [!] Canh bao: Build Release co loi, se thu chay ban hien co." -ForegroundColor Red
} else {
    Write-Host "      -> Build Release thanh cong!" -ForegroundColor Green
}

# 2. Khoi dong Nginx Reverse Proxy tren Port 5050
Write-Host "[2/5] Khoi dong Nginx Reverse Proxy Gateway (Port 5050)..." -ForegroundColor Yellow
if (Test-Path $nginxExe) {
    Start-Process -FilePath $nginxExe -WorkingDirectory $nginxDir -WindowStyle Hidden
    Start-Sleep -Seconds 1

# Build ban Release moi nhat sau khi da giai phong file lock
Write-Host "[1b/5] Dang build ban Release moi nhat cho LeHoangCloudServer..." -ForegroundColor Yellow
& dotnet build (Join-Path $projectRoot "LeHoangCloudServer\LeHoangCloudServer.csproj") -c Release --no-restore
if ($LASTEXITCODE -ne 0) {
    Write-Host "      [!] Canh bao: Build Release co loi, se thu chay ban hien co." -ForegroundColor Red
} else {
    Write-Host "      -> Build Release thanh cong!" -ForegroundColor Green
}
    $nginxTest = Get-NetTCPConnection -LocalPort 5050 -State Listen -ErrorAction SilentlyContinue
    if ($nginxTest) {
        Write-Host "      -> Nginx Gateway dang lang nghe tren Port 5050 thanh cong!" -ForegroundColor Green
    } else {
        Write-Host "      [!] Canh bao: Nginx chua bat duoc Port 5050." -ForegroundColor Red
    }
} else {
    Write-Host "      [!] Khong tim thay Nginx tai: $nginxExe" -ForegroundColor Red
}

# 3. Khoi dong Greetingbot Backend tren Port 5051
Write-Host "[3/5] Khoi dong Greetingbot Backend (Port 5051)..." -ForegroundColor Yellow
$greetingRuntime = Join-Path $projectRoot "LeHoangCloudServer\bin\greeting-platform-v1.6.3\runtime"
if (-not (Test-Path $greetingRuntime)) {
    $greetingRuntime = Join-Path $projectRoot "LeHoangCloudServer\bin\greeting-platform-v1.6.2\runtime"
}
$dbGreeting = Join-Path $projectRoot "LeHoangCloudServer\bin\Release\net8.0\cloud_fleet.db"
if (Test-Path $greetingRuntime) {
    $cmdGreeting = "`$env:PORT='5051'; `$env:ASPNETCORE_URLS='http://127.0.0.1:5051'; `$env:DATABASE_PATH='$dbGreeting'; `$env:ASPNETCORE_ENVIRONMENT='Production'; Set-Location '$greetingRuntime'; dotnet LeHoangCloudServer.dll"
    Start-Process powershell.exe -ArgumentList "-NoProfile -Command `"$cmdGreeting`"" -WindowStyle Minimized
    Write-Host "      -> Da khoi dong Greetingbot tren Port 5051 thanh cong" -ForegroundColor Green
} else {
    Write-Host "      [!] Khong tim thay thu muc runtime Greetingbot: $greetingRuntime" -ForegroundColor Yellow
}

# 4. Chuan bi Database rieng cho Robot Lucki (lucki_fleet.db)
Write-Host "[4/5] Kiem tra Database cho Robot Lucki..." -ForegroundColor Yellow
$releaseDir = Join-Path $projectRoot "LeHoangCloudServer\bin\Release\net8.0"
$luckiDb = Join-Path $releaseDir "lucki_fleet.db"
$sourceDb = Join-Path $releaseDir "cloud_fleet.db"
if (-not (Test-Path $luckiDb) -and (Test-Path $sourceDb)) {
    Copy-Item $sourceDb $luckiDb -Force
    Write-Host "      -> Da sao chep du lieu tu cloud_fleet.db sang lucki_fleet.db" -ForegroundColor Green
} else {
    Write-Host "      -> Database lucki_fleet.db da san sang" -ForegroundColor Green
}

# 5. Mo cong Windows Firewall
try {
    netsh advfirewall firewall add rule name="LeHoang_Cloud_5050" dir=in action=allow protocol=TCP localport=5050 > $null 2>&1
} catch { }

# 6. Khoi chay Lucki Fleet Backend tren Cổng 5055 (Foreground Console)
Write-Host "[5/5] Khoi chay Lucki Fleet Server tren cong noi bo 5055..." -ForegroundColor Green
$env:PORT = "5055"
$env:DATABASE_PATH = $luckiDb
$env:ASPNETCORE_URLS = "http://127.0.0.1:5055"
$env:ASPNETCORE_ENVIRONMENT = "Production"

Write-Host ""
Write-Host "================================================================" -ForegroundColor Cyan
Write-Host "  NGINX GATEWAY DANG HOAT DONG:" -ForegroundColor White
Write-Host "    [LAN Noi bo]    http://192.168.0.123:5050" -ForegroundColor White
Write-Host "    [Internet WAN]  http://171.224.241.25:5050" -ForegroundColor Yellow
Write-Host ""
Write-Host "  DANH SACH UNG DUNG SAN SANG:" -ForegroundColor White
Write-Host "    1. Giao dien Robot Lucki (Giao hang) : http://192.168.0.123:5050/" -ForegroundColor Green
Write-Host "       * WebSocket: ws://192.168.0.123:5050/ws/robot" -ForegroundColor Green
Write-Host "       * SignalR:   http://192.168.0.123:5050/fleetHub" -ForegroundColor Green
Write-Host "    2. Giao dien Greetingbot (Giao tiep) : http://192.168.0.123:5050/greeting-platform.html" -ForegroundColor Cyan
Write-Host "       * API:       http://192.168.0.123:5050/api/greeting/*" -ForegroundColor Cyan
Write-Host "================================================================" -ForegroundColor Cyan
Write-Host ""

Set-Location $releaseDir
& dotnet "LeHoangCloudServer.dll"
