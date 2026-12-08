@echo off
setlocal
set "PACKAGE=%~dp0remote-updates\b24m-pickup-readiness-monitor-20261208"
set "ACTIVATOR=%PACKAGE%\Activate-B24mFleet.ps1"
set "PSHOST=%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe"
set "PSModulePath="
if not exist "%ACTIVATOR%" goto missing
if /i "%~1"=="/check" goto check
if not "%~1"=="" goto usage
"%PSHOST%" -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%ACTIVATOR%" -PackageRoot "%PACKAGE%" -RobotProgressRelease
set "RESULT=%ERRORLEVEL%"
if "%RESULT%"=="0" echo Tai lai trang Thang May va mo Monitor MQTT de xem trang thai san sang goi tang don.
pause
exit /b %RESULT%

:check
"%PSHOST%" -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%ACTIVATOR%" -PackageRoot "%PACKAGE%" -RobotProgressRelease -CheckOnly
exit /b %ERRORLEVEL%

:usage
echo Usage: %~nx0 [/check]
exit /b 2

:missing
echo Khong tim thay goi cap nhat hien thi tang don B24M ben canh file CMD.
if not "%~1"=="/check" pause
exit /b 3
