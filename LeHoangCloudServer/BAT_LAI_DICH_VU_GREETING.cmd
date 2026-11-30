@echo off
setlocal
title Le Hoang Robotics - Bat lai dich vu da cai
powershell.exe -NoProfile -Command "$ErrorActionPreference='Stop'; if (!(Get-NetIPAddress -AddressFamily IPv4 | Where-Object IPAddress -eq '192.168.0.123')) { throw 'Chay tep tren may chu 192.168.0.123.' }; $n='LeHoangRobotics Greeting Web'; Enable-ScheduledTask -TaskName $n | Out-Null; Start-ScheduledTask -TaskName $n; for ($i=0; $i -lt 12; $i++) { try { $r=Invoke-WebRequest -Uri 'http://127.0.0.1:5050/greeting-platform.html' -UseBasicParsing -TimeoutSec 2; if ($r.StatusCode -eq 200) { Write-Host 'Ready'; exit 0 } } catch {}; Start-Sleep -Seconds 2 }; Write-Host 'Dich vu chua san sang. Khong dong cua so truoc khi doc ket qua.'; exit 1"
if errorlevel 1 echo Neu bao Access denied, bam chuot phai tep va chon Run as administrator.
pause
