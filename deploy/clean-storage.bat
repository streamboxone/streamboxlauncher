@echo off
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0clean-storage.ps1" %*
exit /b %errorlevel%
