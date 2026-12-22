param()
$ErrorActionPreference = 'Stop'
$collectorDir = $PSScriptRoot
$collectorScript = Join-Path $collectorDir 'antigravity_collector.py'
$interpreterConfig = Join-Path $env:LOCALAPPDATA 'AntigravityLimits\python_interpreter.txt'
$collectorPython = (Get-Content -LiteralPath $interpreterConfig -Raw).Trim()
if (-not (Test-Path -LiteralPath $collectorPython) -or
    [IO.Path]::GetFileName($collectorPython) -ne 'pythonw.exe') {
    throw 'Configured hidden Python interpreter is unavailable.'
}
$taskName = 'AntigravityLimitsCollector_Windows'
$taskUser = [Security.Principal.WindowsIdentity]::GetCurrent().Name
$action = New-ScheduledTaskAction -Execute $collectorPython -Argument ('"' + $collectorScript + '" --host 127.0.0.1 --port 8765') -WorkingDirectory $collectorDir
$trigger = New-ScheduledTaskTrigger -AtLogOn -User $taskUser
$settings = New-ScheduledTaskSettingsSet -Hidden -MultipleInstances IgnoreNew -RestartCount 3 -RestartInterval (New-TimeSpan -Minutes 1) -ExecutionTimeLimit ([TimeSpan]::Zero) -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries
$principal = New-ScheduledTaskPrincipal -UserId $taskUser -LogonType Interactive -RunLevel Limited
Register-ScheduledTask -TaskName $taskName -Action $action -Trigger $trigger -Settings $settings -Principal $principal -Force | Out-Null
# The collector's existing identity-checked single-instance lock owns reuse.
Start-ScheduledTask -TaskName $taskName
Get-ScheduledTask -TaskName $taskName | Select-Object TaskName, State
