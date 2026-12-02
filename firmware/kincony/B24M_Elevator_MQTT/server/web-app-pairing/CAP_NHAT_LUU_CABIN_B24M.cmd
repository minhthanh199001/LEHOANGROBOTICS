@echo off
setlocal
if /i "%~1"=="/check" goto check
if /i "%~1"=="/rollback" goto rollback
if not "%~1"=="" goto usage

call :run
set "result=%ERRORLEVEL%"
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
"%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe" -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0Update-B24mStatusWeb.ps1" -Release CabinSave %*
exit /b %ERRORLEVEL%
