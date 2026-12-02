@echo off
setlocal
title CAP NHAT WEB FLEET - GHEP B24M
echo Chi chay tren may chu Fleet 192.168.0.123 khi robot va thang may dang ranh.
echo.
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0Activate-B24mFleet.ps1"
set UPDATE_EXIT=%ERRORLEVEL%
echo.
if "%UPDATE_EXIT%"=="0" (
  echo Cap nhat xong. Mo lai trang Thang May va tim Ghep B24M trong the cabin.
) else (
  echo Cap nhat chua hoan tat. Gui lai dong loi o tren de kiem tra tiep.
)
pause
exit /b %UPDATE_EXIT%
