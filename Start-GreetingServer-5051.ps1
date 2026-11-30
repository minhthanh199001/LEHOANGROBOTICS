$ErrorActionPreference = 'Stop'

Write-Host "================================================================" -ForegroundColor Cyan
Write-Host "    KHOI CHAY GREETINGBOT BACKEND (CONG NOI BO 5051)" -ForegroundColor Cyan
Write-Host "================================================================" -ForegroundColor Cyan
Write-Host ""

$projectRoot = "F:\EDU\2026\LEHOANGROBOTICS"
$greetingRuntime = Join-Path $projectRoot "LeHoangCloudServer\bin\greeting-platform-v1.6.3\runtime"
if (-not (Test-Path $greetingRuntime)) {
    $greetingRuntime = Join-Path $projectRoot "LeHoangCloudServer\bin\greeting-platform-v1.6.2\runtime"
}

if (-not (Test-Path $greetingRuntime)) {
    Write-Host "[!] Khong tim thay ban runtime Greetingbot!" -ForegroundColor Red
    exit 1
}

$dbPath = Join-Path $projectRoot "LeHoangCloudServer\bin\Debug\net8.0\cloud_fleet.db"
if (-not (Test-Path $dbPath)) {
    $dbPath = Join-Path $projectRoot "LeHoangCloudServer\bin\Release\net8.0\cloud_fleet.db"
}

$env:PORT = "5051"
$env:DATABASE_PATH = $dbPath
$env:ASPNETCORE_URLS = "http://127.0.0.1:5051"
$env:ASPNETCORE_ENVIRONMENT = "Production"

Write-Host "[*] Dang khoi chay Greetingbot tai: $greetingRuntime" -ForegroundColor Green
Write-Host "[*] Cong noi bo: http://127.0.0.1:5051" -ForegroundColor Yellow
Write-Host "[*] Nginx dang forward /greeting-platform.html va /api/greeting/* ve day." -ForegroundColor Cyan
Write-Host ""

Set-Location $greetingRuntime
& dotnet "LeHoangCloudServer.dll"
