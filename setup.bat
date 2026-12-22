@echo off
REM Double-click or run from Command Prompt (CMD) to launch the beginner PowerShell installer.
cd /d "%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0setup.ps1" %*
if errorlevel 1 (
    echo.
    echo Setup encountered an issue. Review the message above.
    pause
)
