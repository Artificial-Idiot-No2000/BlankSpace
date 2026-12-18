@echo off
setlocal
chcp 65001 >nul
call "%~dp0pc_rebuild.cmd" --guide
exit /b %ERRORLEVEL%
