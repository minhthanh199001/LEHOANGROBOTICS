@echo off
setlocal
title CAP NHAT CALIB VA TEST B24M
set "PACKAGE=%~dp0remote-updates\b24m-calib-test-20261202"
set "ACTIVATOR=%PACKAGE%\Activate-B24mFleet.ps1"
set "PSHOST=%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe"
set "PSModulePath="
if not exist "%ACTIVATOR%" goto missing
if not exist "%PACKAGE%\manifest.json" goto missing
if /i "%~1"=="/check" goto check
if not "%~1"=="" goto usage
echo Chay tren may chu Fleet 192.168.0.123 bang Run as administrator.
echo Chi cap nhat khi thang may va robot dang ranh. Dich vu Fleet se khoi dong lai.
echo.
"%PSHOST%" -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%ACTIVATOR%" -PackageRoot "%PACKAGE%" -DiagnosticsRelease
set "RESULT=%ERRORLEVEL%"
echo.
if "%RESULT%"=="0" (
    echo Hoan tat. Tai lai trang Thang May va mo Calib va Test B24M.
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
echo Khong tim thay goi cap nhat Calib va Test B24M ben canh file CMD.
if /i not "%~1"=="/check" pause
exit /b 3
