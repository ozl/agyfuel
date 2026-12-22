@echo off
setlocal
set "SETUP_FLAG="
if /i "%~1"=="--setup-done" set "SETUP_FLAG=-SetupDone"
"%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe" -NoProfile -STA -ExecutionPolicy Bypass -WindowStyle Hidden -File "%~dp0LimitsCollectorControl.ps1" %SETUP_FLAG%
exit /b %ERRORLEVEL%
