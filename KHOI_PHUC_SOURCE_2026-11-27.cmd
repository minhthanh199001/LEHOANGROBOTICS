@echo off
chcp 65001 >nul
setlocal
title KHOI PHUC SOURCE CODE VE MOC 2026-11-27

set "ROOT_DIR=%~dp0"
if "%ROOT_DIR:~-1%"=="\" set "ROOT_DIR=%ROOT_DIR:~0,-1%"
set "BACKUP_DIR=%ROOT_DIR%\BACKUPS\SOURCE_SNAPSHOT_2026-11-27"

echo ========================================================================
echo   KHOI PHUC SOURCE CODE VE MOC ON DINH (2026-11-27 16:39)
echo ========================================================================
echo.
echo Thu muc goc   : %ROOT_DIR%
echo Ban sao luu   : %BACKUP_DIR%
echo.
echo [LUU Y] Thao tac nay se ghi de lai source code cua:
echo   - LeHoangCloudServer (giu nguyen database .db, ads, maps, apk)
echo   - CarryBot-App
echo   - RobotSample-main (Lucki)
echo   - Cac file script khoi dong (.cmd / .ps1 / .bat)
echo.

if not exist "%BACKUP_DIR%" (
    echo [LOI] Khong tim thay thu muc backup: %BACKUP_DIR%
    pause
    exit /b 1
)

set /p CONFIRM=Ban co chac chan muon khoi phuc ve moc nay khong? (go Y roi Enter): 
if /I not "%CONFIRM%"=="Y" (
    echo Da huy thao tac khoi phuc.
    pause
    exit /b 0
)

echo.
echo [1/4] Dang khoi phuc LeHoangCloudServer...
robocopy "%BACKUP_DIR%\LeHoangCloudServer" "%ROOT_DIR%\LeHoangCloudServer" /E /IS /IT /NFL /NDL /NJH /NJS /XD bin obj .vs remote-updates
if %ERRORLEVEL% GEQ 8 goto :err

echo [2/4] Dang khoi phuc CarryBot-App...
robocopy "%BACKUP_DIR%\CarryBot-App" "%ROOT_DIR%\CarryBot-App" /E /IS /IT /NFL /NDL /NJH /NJS /XD build .gradle .idea
if %ERRORLEVEL% GEQ 8 goto :err

echo [3/4] Dang khoi phuc RobotSample-main (Lucki)...
robocopy "%BACKUP_DIR%\RobotSample-main" "%ROOT_DIR%\RobotSample-main" /E /IS /IT /NFL /NDL /NJH /NJS /XD build .gradle .idea
if %ERRORLEVEL% GEQ 8 goto :err

echo [4/4] Dang khoi phuc cac script goc...
for %%F in (KHOI_DONG_CLOUD_SERVER.cmd KHOI_DONG_CLOUD_SERVER.bat KHOI_DONG_GREETINGBOT_5051.cmd Start-CloudServer.ps1 Start-GreetingServer-5051.ps1) do (
    if exist "%BACKUP_DIR%\%%F" copy /Y "%BACKUP_DIR%\%%F" "%ROOT_DIR%\%%F" >nul
)

echo.
echo ========================================================================
echo   HOAN TAT KHOI PHUC SOURCE CODE VE MOC 2026-11-27!
echo   - Neu da sua CloudServer: chay lai KHOI_DONG_CLOUD_SERVER.cmd
echo   - Neu da sua Carry/Lucki: build lai APK bang Gradle
echo ========================================================================
pause
exit /b 0

:err
echo.
echo [LOI] Co loi trong qua trinh khoi phuc (ma %ERRORLEVEL%).
pause
exit /b 1
