param(
    [string]$TaskPrefix = "test_recovery_",
    [int]$RestartCount = 3,
    [string]$RestartInterval = "PT1M",
    [int]$Port = 8877
)

# Generate unique task name
$guid = (New-Guid).Guid.Replace("-", "")
$TaskName = "$TaskPrefix$guid"

# Isolated storage path
$storage = Join-Path $env:LOCALAPPDATA "AntigravityLimits" $TaskName
New-Item -ItemType Directory -Path $storage -Force | Out-Null

# Collector script path (adjust if necessary)
$collectorScript = Join-Path $PSScriptRoot ".." "collector" "antigravity_collector.py"

# Action: run collector with isolated storage and custom port
$action = New-ScheduledTaskAction -Execute "python" -Argument "`"$collectorScript`" --storage `"$storage`" --port $Port"

# Trigger: start shortly, repeat every minute indefinitely
$trigger = New-ScheduledTaskTrigger -Once -At (Get-Date).AddSeconds(10) -RepetitionInterval (New-TimeSpan -Minutes 1) -RepetitionDuration ([TimeSpan]::MaxValue)

# Settings with RestartOnFailure
$settings = New-ScheduledTaskSettingsSet -Hidden -AllowStartIfOnBatteries -DisallowStartOnRemoteAppSession -RestartCount $RestartCount -RestartInterval (New-TimeSpan -Minutes 1)

# Run as current limited user
$principal = New-ScheduledTaskPrincipal -UserId $env:USERNAME -LogonType Interactive -RunLevel Limited

# Register task
Register-ScheduledTask -TaskName $TaskName -Action $action -Trigger $trigger -Settings $settings -Principal $principal

# Export XML for evidence
$xmlPath = Join-Path $PSScriptRoot "${TaskName}.xml"
Export-ScheduledTask -TaskName $TaskName -Path $xmlPath

# Save task name for later steps
$taskFile = Join-Path $PSScriptRoot "current_test_task.txt"
Set-Content -Path $taskFile -Value $TaskName -Encoding UTF8

# Start task
Start-ScheduledTask -TaskName $TaskName

Write-Host "Created and started task $TaskName"
