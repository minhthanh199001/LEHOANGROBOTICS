@echo off
setlocal
set "PROJECT=%~dp0."
set "SCRIPT=%~dp0remote-updates\b24m-floor-points-reload-20261204\Update-B24mStatusWeb.ps1"
if /i "%~1"=="/check" goto check
if /i "%~1"=="/rollback" goto rollback
if not "%~1"=="" goto usage

call :run
set "result=%ERRORLEVEL%"
if "%result%"=="0" echo Tai lai trang Fleet de chon diem thang va nap lai ban do da luu.
pause
exit /b %result%

:check
call :run -CheckOnly
exit /b %ERRORLEVEL%

:rollback
call :run -Rollback
exit /b %ERRORLEVEL%

:usage
echo Usage: %~nx0 [/check ^| /rollback]
exit /b 2

:run
"%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe" -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%SCRIPT%" -ProjectRoot "%PROJECT%" -Release FloorPointsReload %*
exit /b %ERRORLEVEL%
