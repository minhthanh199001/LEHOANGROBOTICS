@echo off
setlocal
title Le Hoang Robotics - Tu khoi dong may chu
set "PSModulePath=%SystemRoot%\System32\WindowsPowerShell\v1.0\Modules;%ProgramFiles%\WindowsPowerShell\Modules"
set "GREETING_STARTUP_REPAIR=%~dp0Restore-GreetingStartup.ps1"
set "GREETING_STARTUP_WORKER=%~dp0Run-GreetingStartupWorker.ps1"
powershell.exe -NoProfile -Command "$ErrorActionPreference='Stop'; $p=$env:GREETING_STARTUP_REPAIR; $w=$env:GREETING_STARTUP_WORKER; if ((Get-FileHash -LiteralPath $p -Algorithm SHA256).Hash -ne 'DD4A9253341DE6B3F4A2DAE59A05D847ED974D01966AF967F4F717D3ADF03607' -or (Get-FileHash -LiteralPath $w -Algorithm SHA256).Hash -ne 'E45834D8B06DD3736CFD1210F71736602AAE7185EA381C29E059AB0484406D2A') { throw 'Startup files do not match their checksums.' }; $a='-NoProfile -ExecutionPolicy Bypass -File ' + [char]34 + $p + [char]34 + ' -Release 20261121033410519 -RestoreStartup'; $process=Start-Process -FilePath (Join-Path $PSHOME 'powershell.exe') -Verb RunAs -ArgumentList $a -Wait -PassThru; exit $process.ExitCode"
if errorlevel 1 (
  echo Mo GREETING_WEB_STARTUP_RESULT.txt de xem trang thai khoi phuc.
  pause
)
