@echo off
setlocal
set "PSModulePath="
set "PSHOST=%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe"
set "CERTIFICATE=%~dp0Export-B24mMqttCertificate.ps1"
if not exist "%CERTIFICATE%" (
    echo Khong tim thay Export-B24mMqttCertificate.ps1 ben canh file CMD.
    pause
    exit /b 3
)
"%PSHOST%" -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%CERTIFICATE%" -OutputDirectory "%~dp0."
set "RESULT=%ERRORLEVEL%"
pause
exit /b %RESULT%
