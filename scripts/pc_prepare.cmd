@echo off
setlocal
chcp 65001 >nul
pushd "%~dp0.."
if errorlevel 1 exit /b 1
if exist ".pc-venv\Scripts\python.exe" goto wheels
python -I -c "import sys,struct;sys.exit(0 if (3,10)<=sys.version_info[:2]<=(3,12) and struct.calcsize('P')==8 else 1)"
if errorlevel 1 goto version
python -I -m venv .pc-venv
if errorlevel 1 goto failed
:wheels
set "PY=.pc-venv\Scripts\python.exe"
set "WHEEL_SOURCE="
if exist "wheels\open3d-0.19.0-*.whl" set "WHEEL_SOURCE=--no-index --find-links wheels"
"%PY%" -I -m pip install %WHEEL_SOURCE% --disable-pip-version-check --only-binary=:all: --no-deps numpy==2.0.0 open3d==0.19.0
if errorlevel 1 goto failed
"%PY%" -I -X utf8 -B scripts\pc_rebuild.py --check
if errorlevel 1 goto failed
popd
pause
exit /b 0
:version
echo Install 64-bit Python 3.10, 3.11 or 3.12 before setup.
:failed
echo Setup incomplete. See scripts\pc_rebuild.md
popd
pause
exit /b 1
