@echo off
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0build-debug-apk.ps1"
echo.
pause
