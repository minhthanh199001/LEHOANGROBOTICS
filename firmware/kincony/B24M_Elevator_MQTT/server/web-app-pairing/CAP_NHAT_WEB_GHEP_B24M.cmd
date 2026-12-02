@echo off
setlocal
title CAP NHAT WEB GHEP B24M
set "PACKAGE=%~dp0remote-updates\b24m-fleet-b687169"
set "ACTIVATOR=%PACKAGE%\Activate-B24mFleet.ps1"
set "PSHOST=%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe"
rem Let Windows PowerShell use its native module paths.
set "PSModulePath="
if not exist "%ACTIVATOR%" goto missing
if not exist "%PACKAGE%\manifest.json" goto missing
if /I "%~1"=="/check" goto check
echo Cap nhat Web Fleet tren may chu 192.168.0.123.
echo Chi chay file khi robot va thang may dang ranh.
echo.
"%PSHOST%" -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%ACTIVATOR%" -PackageRoot "%PACKAGE%"
set "RESULT=%ERRORLEVEL%"
echo.
if "%RESULT%"=="0" (
    echo Hoan tat. Tai lai trang Thang May va mo Ghep B24M tren the cabin.
) else (
    echo Cap nhat chua hoan tat. Gui lai dong loi hien thi o tren.
)
pause
exit /b %RESULT%

:check
"%PSHOST%" -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%ACTIVATOR%" -PackageRoot "%PACKAGE%" -CheckOnly
exit /b %ERRORLEVEL%

:missing
echo Khong tim thay goi cap nhat ben canh file CMD.
if /I not "%~1"=="/check" pause
exit /b 3
