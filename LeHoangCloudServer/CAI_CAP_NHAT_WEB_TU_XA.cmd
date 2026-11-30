@echo off
setlocal
title LE HOANG ROBOTICS - Greeting Web setup
set "PSModulePath=%SystemRoot%\System32\WindowsPowerShell\v1.0\Modules;%ProgramFiles%\WindowsPowerShell\Modules"
set "GREETING_INSTALL=%~dp0Install-GreetingRemoteUpdater.ps1"
powershell.exe -NoProfile -Command "$p=$env:GREETING_INSTALL; if ((Get-FileHash -LiteralPath $p -Algorithm SHA256).Hash -ne '11B89853B37EA464E83DDF0D9BB60606FF7728C4C42429736F671C1D14727727') { throw 'Setup checksum differs.' }; $s=Start-Process -FilePath (Join-Path $PSHOME 'powershell.exe') -Verb RunAs -ArgumentList ('-NoProfile -ExecutionPolicy Bypass -NoExit -File ' + [char]34 + $p + [char]34) -Wait -PassThru; exit $s.ExitCode"
if errorlevel 1 pause
