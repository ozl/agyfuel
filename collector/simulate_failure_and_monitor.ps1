param(
    [int]$PollIntervalSec = 5,
    [int]$MaxWaitSec = 120
)

# Load task name
$taskFile = Join-Path $PSScriptRoot "current_test_task.txt"
if (-Not (Test-Path $taskFile)) { Write-Error "Task file not found"; exit 1 }
$TaskName = Get-Content -Path $taskFile -Raw -Encoding UTF8

# Get initial task info
$taskInfo = Get-ScheduledTaskInfo -TaskName $TaskName
$lastRun = $taskInfo.LastRunTime

# Find collector process associated with task (match command line)
$collectorProc = Get-Process -Name python -ErrorAction SilentlyContinue | Where-Object {
    $_.Path -like "*antigravity_collector.py*" -and $_.StartTime -ge $lastRun.AddSeconds(-10)
}
if ($null -eq $collectorProc) { Write-Error "Collector process not found"; exit 1 }
$pid = $collectorProc.Id
Write-Host "Killing collector PID $pid"
Stop-Process -Id $pid -Force

# Monitor for restart
$elapsed = 0
while ($elapsed -lt $MaxWaitSec) {
    Start-Sleep -Seconds $PollIntervalSec
    $elapsed += $PollIntervalSec
    $newProc = Get-Process -Name python -ErrorAction SilentlyContinue | Where-Object {
        $_.Path -like "*antigravity_collector.py*" -and $_.StartTime -ge (Get-Date).AddSeconds(-30)
    }
    if ($null -ne $newProc) {
        Write-Host "Collector restarted with PID $($newProc.Id)"
        # Capture status report
        $statusScript = Join-Path $PSScriptRoot ".." "collector" "ManageWindowsCollectorTask.ps1"
        $statusJson = & powershell -Command "& '$statusScript' -TaskName '$TaskName' -Action Status"
        $evidenceDir = Join-Path $PSScriptRoot ".." "evidence" "recovery_test_$(Get-Date -Format 'yyyyMMdd_HHmmss')"
        New-Item -ItemType Directory -Path $evidenceDir -Force | Out-Null
        $statusJson | Out-File -FilePath (Join-Path $evidenceDir "status.json") -Encoding utf8
        Export-ScheduledTask -TaskName $TaskName -Path (Join-Path $evidenceDir "${TaskName}_after.xml")
        $events = Get-WinEvent -FilterHashtable @{LogName='Microsoft-Windows-TaskScheduler/Operational'; Id=106; ProviderName='Microsoft-Windows-TaskScheduler'} -MaxEvents 20
        $events | Export-Clixml -Path (Join-Path $evidenceDir "events.xml")
        Write-Host "Evidence saved to $evidenceDir"
        exit 0
    }
}
Write-Error "Collector did not restart within timeout"
exit 1
