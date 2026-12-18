@echo off
setlocal
set "PY=%~dp0..\.pc-venv\Scripts\python.exe"
if exist "%PY%" goto start
set "PY=python.exe"
where python.exe >nul 2>&1
if not errorlevel 1 goto start
echo Please install 64-bit Python 3.10-3.12 and follow pc_rebuild.md.
pause
exit /b 1

:start
"%PY%" -I -X utf8 -B "%~dp0pc_rebuild.py" %*
set "RESULT=%errorlevel%"
if not "%RESULT%"=="0" echo See pc_rebuild.md for offline setup and troubleshooting.
pause
exit /b %RESULT%
