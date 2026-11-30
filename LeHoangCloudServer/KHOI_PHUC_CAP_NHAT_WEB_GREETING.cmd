@echo off
setlocal
set "PSModulePath=%SystemRoot%\System32\WindowsPowerShell\v1.0\Modules;%ProgramFiles%\WindowsPowerShell\Modules"
set "GREETING_REPAIR=%~dp0Repair-GreetingRemoteUpdate.ps1"
powershell.exe -NoProfile -Command "$p=$env:GREETING_REPAIR; if ((Get-FileHash -LiteralPath $p -Algorithm SHA256).Hash -ne '0BB058FDB7F316E0618A6DFB3CF09253F42AF4789482D4D7E9CAA2953F94E06E') { throw 'Repair checksum differs.' }; Start-Process -FilePath (Join-Path $PSHOME 'powershell.exe') -Verb RunAs -ArgumentList ('-NoProfile -ExecutionPolicy Bypass -NoExit -File ' + [char]34 + $p + [char]34)"
