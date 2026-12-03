@echo off
setlocal
title CAP NHAT CHU KY DO VA MONITOR MQTT B24M
set "PACKAGE=%~dp0remote-updates\b24m-do-timing-20261204"
set "ACTIVATOR=%PACKAGE%\Activate-B24mFleet.ps1"
set "PSHOST=%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe"
set "PSModulePath="
if not exist "%ACTIVATOR%" goto missing
if not exist "%PACKAGE%\manifest.json" goto missing
if /i "%~1"=="/check" goto check
if not "%~1"=="" goto usage
echo Chay tren may chu Fleet bang Run as administrator.
echo Dich vu Fleet se khoi dong lai. Chi cap nhat khi robot va thang dang ranh.
echo.
"%PSHOST%" -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%ACTIVATOR%" -PackageRoot "%PACKAGE%" -DiagnosticsRelease
set "RESULT=%ERRORLEVEL%"
echo.
if "%RESULT%"=="0" (
    echo Hoan tat. Tai lai trang Thang May va mo Calib va Test hoac Monitor MQTT.
) else (
    echo Cap nhat chua hoan tat. Gui lai dong loi hien thi o tren.
)
pause
exit /b %RESULT%

:check
"%PSHOST%" -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%ACTIVATOR%" -PackageRoot "%PACKAGE%" -DiagnosticsRelease -CheckOnly
exit /b %ERRORLEVEL%

:usage
echo Usage: %~nx0 [/check]
exit /b 2

:missing
echo Khong tim thay goi cap nhat chu ky DO ben canh file CMD.
if not "%~1"=="/check" pause
exit /b 3
