@echo off
title LE HOANG ROBOTICS - CLOUD FLEET GATEWAY
net session >nul 2>&1
if %errorLevel% neq 0 (
    echo Dang yeu cau quyen Administrator...
    powershell -Command "Start-Process '%~f0' -Verb RunAs"
    exit /b
)
cd /d "F:\EDU\2026\LEHOANGROBOTICS"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "F:\EDU\2026\LEHOANGROBOTICS\Start-CloudServer.ps1"
