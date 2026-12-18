@echo off
setlocal
powershell.exe -NoProfile -File "%~dp0scripts\start-studio.ps1"
if errorlevel 1 (
    echo If Windows blocks the script, see README.md for manual startup.
    pause
    exit /b 1
)
endlocal
