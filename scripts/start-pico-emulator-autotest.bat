@echo off
setlocal

:: BlankCanvas PICO Emulator Auto-Test Launcher
:: Enables PICO AEMU Test Server UI control (TCP 127.0.0.1:20178) so the AI agent
:: can inject taps/drags/gaze/hand gestures, switch scenes, and capture screenshots automatically.

set "AEMU_TEST_SERVER_UI_CONTROL=1"
set "AEMU_TEST_SERVER_PORT=20178"

if not defined PICO_EMULATOR_DIR (
    set "PICO_EMULATOR_DIR=E:\pico simulator\swan_rls_spaceos_K_pico_emulator_win64_20261130"
)

if not exist "%PICO_EMULATOR_DIR%\start-emulator.bat" (
    echo [ERROR] Could not find start-emulator.bat in "%PICO_EMULATOR_DIR%"
    echo Please set PICO_EMULATOR_DIR or edit this script to point to your PICO Emulator folder.
    pause
    exit /b 1
)

echo ============================================================
echo   Starting PICO Emulator with AEMU Test Server Enabled
echo   Port: %AEMU_TEST_SERVER_PORT%  ^|  UI Control: %AEMU_TEST_SERVER_UI_CONTROL%
echo   Dir : %PICO_EMULATOR_DIR%
echo ============================================================

pushd "%PICO_EMULATOR_DIR%"
:: Leave room for the host and GPU on 16 GB machines. Explicit arguments pass through unchanged.
if "%~1"=="" (
    call "%PICO_EMULATOR_DIR%\start-emulator.bat" -memory 4096
) else (
    call "%PICO_EMULATOR_DIR%\start-emulator.bat" %*
)
popd

endlocal
