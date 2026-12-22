@echo off
setlocal DisableDelayedExpansion

:: ============================================================================
:: Antigravity Limits - Zero-Terminal Windows Collector Setup
:: ============================================================================

title AGYFuel Setup
echo Setting up AGYFuel. This may take a moment.

set SCRIPT_DIR=%~dp0
set SCRIPT_PATH=%SCRIPT_DIR%antigravity_collector.py

:: 0. Check for bundled Python runtime first (zero-prerequisite installation)
set PYTHON_CMD=
if exist "%SCRIPT_DIR%python\python.exe" (
    set PYTHON_CMD="%SCRIPT_DIR%python\python.exe"
) else if exist "%SCRIPT_DIR%runtime\python.exe" (
    set PYTHON_CMD="%SCRIPT_DIR%runtime\python.exe"
)

if not defined PYTHON_CMD if exist "%SCRIPT_DIR%package_manifest.json" (
    echo [ERROR] The bundled files are missing. Extract the entire download and try again.
    if /i not "%~1"=="--quiet" pause
    exit /b 1
)

if not defined PYTHON_CMD (
    set PYTHON_CMD=python
    where python >nul 2>&1
    if errorlevel 1 (
        where py >nul 2>&1
        if not errorlevel 1 (
            set PYTHON_CMD=py -3
        ) else (
            echo [ERROR] Python 3.10+ is required but was not found in PATH or bundled directory.
            echo Please install Python from https://www.python.org/ or use the bundled installer package.
            if /i not "%~1"=="--quiet" pause
            exit /b 1
        )
    )
)

:: Verify Python version is at least 3.10
%PYTHON_CMD% -c "import sys; sys.exit(0 if sys.version_info >= (3, 10) else 1)" >nul 2>&1
if %ERRORLEVEL% neq 0 (
    echo [ERROR] Python 3.10+ is required. Found an older version.
    echo Please install Python 3.10 or higher.
    if /i not "%~1"=="--quiet" pause
    exit /b 1
)

:: Register the Windows task and start a verified collector.
%PYTHON_CMD% "%SCRIPT_PATH%" --repair
set "SETUP_EXIT=%ERRORLEVEL%"
if not "%SETUP_EXIT%"=="0" (
    echo [ERROR] Collector setup failed during service repair/verification.
    echo Please review log files in %%LOCALAPPDATA%%\AntigravityLimits\collector.log
    if /i not "%~1"=="--quiet" pause
    exit /b %SETUP_EXIT%
)

echo AGYFuel is ready. Open LimitsCollectorControl.bat to connect a phone later.
if /i "%~1"=="--quiet" exit /b 0
call "%SCRIPT_DIR%LimitsCollectorControl.bat" --setup-done
exit /b %ERRORLEVEL%
