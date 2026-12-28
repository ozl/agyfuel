@echo off
setlocal enabledelayedexpansion

:: ============================================================================
:: Antigravity Limits - Zero-Terminal Windows Collector Setup
:: ============================================================================

title Antigravity Limits Collector Setup

set SCRIPT_DIR=%~dp0
set SCRIPT_PATH=%SCRIPT_DIR%antigravity_collector.py

:: 0. Check for bundled Python runtime first (zero-prerequisite installation)
set PYTHON_CMD=
if exist "%SCRIPT_DIR%python\python.exe" (
    set PYTHON_CMD="%SCRIPT_DIR%python\python.exe"
) else if exist "%SCRIPT_DIR%runtime\python.exe" (
    set PYTHON_CMD="%SCRIPT_DIR%runtime\python.exe"
)

if "!PYTHON_CMD!"=="" (
    set PYTHON_CMD=python
    where python >nul 2>&1
    if !ERRORLEVEL! neq 0 (
        where py >nul 2>&1
        if !ERRORLEVEL! equ 0 (
            set PYTHON_CMD=py -3
        ) else (
            echo [ERROR] Python 3.10+ is required but was not found in PATH or bundled directory.
            echo Please install Python from https://www.python.org/ or use the bundled installer package.
            pause
            exit /b 1
        )
    )
)

:: Verify Python version is at least 3.10
%PYTHON_CMD% -c "import sys; sys.exit(0 if sys.version_info >= (3, 10) else 1)" >nul 2>&1
if %ERRORLEVEL% neq 0 (
    echo [ERROR] Python 3.10+ is required. Found an older version.
    echo Please install Python 3.10 or higher.
    pause
    exit /b 1
)

:: 1. Execute repair (handles token generation, startup shortcut installation, and verified background start)
%PYTHON_CMD% "%SCRIPT_PATH%" --repair
if %ERRORLEVEL% neq 0 (
    echo [ERROR] Collector setup failed during service repair/verification.
    echo Please review log files in %%LOCALAPPDATA%%\AntigravityLimits\collector.log
    pause
    exit /b %ERRORLEVEL%
)

:: 2. Display pairing confirmation prompt via zero-console VBS controller
wscript.exe "%SCRIPT_DIR%LimitsCollectorControl.vbs" --setup-done
exit /b 0
