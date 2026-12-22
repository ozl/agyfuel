@echo off
setlocal
echo ===================================================
echo   Antigravity Limits - Live Quota Collector Bridge
echo ===================================================
echo.
set PORT=8765
if not "%1"=="" set PORT=%1

set SCRIPT_DIR=%~dp0
set PYTHON_CMD=python
if exist "%SCRIPT_DIR%python\python.exe" (
    set PYTHON_CMD="%SCRIPT_DIR%python\python.exe"
) else if exist "%SCRIPT_DIR%runtime\python.exe" (
    set PYTHON_CMD="%SCRIPT_DIR%runtime\python.exe"
)

%PYTHON_CMD% "%SCRIPT_DIR%antigravity_collector.py" --host 127.0.0.1 --port %PORT%
pause
