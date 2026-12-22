# reconcile_inventory.ps1
# Read-only inventory of test tasks, relevant processes, and port listeners.
# Run with: powershell -NoProfile -File collector\reconcile_inventory.ps1
# Output: evidence\inventory_<YYYYMMDD_HHmmss>.json

param(
    [string]$EvidenceDir = "evidence"
)

$timestamp = Get-Date -Format "yyyyMMdd_HHmmss"
$outFile = Join-Path $EvidenceDir "inventory_$timestamp.json"
New-Item -ItemType Directory -Path $EvidenceDir -Force | Out-Null

function QueryResult($name, $scriptBlock) {
    $result = @{ queryName = $name; querySucceeded = $false; items = @(); error = $null }
    try {
        $items = & $scriptBlock
        $result.querySucceeded = $true
        $result.items = @($items)
    } catch {
        $result.error = $_.Exception.Message
    }
    return $result
}

# 1. Test scheduled tasks
$taskQuery = QueryResult "scheduled_tasks_test_prefixes" {
    Get-ScheduledTask | ForEach-Object {
        if ($_.TaskName -like "test_recovery_*" -or $_.TaskName -like "AntigravityLimitsCollector_Test_*") {
            $info = $null
            try { $info = Get-ScheduledTaskInfo -TaskName $_.TaskName -ErrorAction SilentlyContinue } catch {}
            [PSCustomObject]@{
                TaskName      = $_.TaskName
                State         = [string]$_.State
                LastRunTime   = if ($info) { $info.LastRunTime } else { $null }
                LastTaskResult= if ($info) { $info.LastTaskResult } else { $null }
                Actions       = @($_.Actions | ForEach-Object { "$($_.Execute) $($_.Arguments)" })
            }
        }
    }
}

# 2. Relevant processes
$procQuery = QueryResult "relevant_processes" {
    Get-CimInstance Win32_Process | ForEach-Object {
        $cl = $_.CommandLine
        if ($cl -and ($cl -match "antigravity_collector" -or $cl -match "setup_test_recovery_task" -or $cl -match "simulate_failure_and_monitor" -or $cl -match "run_option_a_acceptance" -or $cl -match "test_collector")) {
            [PSCustomObject]@{
                ProcessId    = $_.ProcessId
                CreationDate = $_.CreationDate
                CommandLine  = $cl
            }
        }
    }
}

# 3. Port listeners 8765, 8768, 8877
$portQuery = QueryResult "port_listeners" {
    $ports = @(8765, 8768, 8877)
    $lines = (netstat -ano) | Select-String -Pattern "LISTENING"
    foreach ($port in $ports) {
        $match = $lines | Where-Object { $_ -match ":$port\s" }
        if ($match) {
            foreach ($m in $match) {
                $parts = ($m.Line -split "\s+") | Where-Object { $_ }
                $ownerPid = $parts[-1]
                $proc = $null
                try { $proc = Get-Process -Id $ownerPid -ErrorAction SilentlyContinue } catch {}
                [PSCustomObject]@{
                    Port        = $port
                    State       = "LISTENING"
                    PID         = $ownerPid
                    ProcessName = if ($proc) { $proc.Name } else { "unknown" }
                }
            }
        } else {
            [PSCustomObject]@{
                Port        = $port
                State       = "not_listening"
                PID         = $null
                ProcessName = $null
            }
        }
    }
}

$output = @{
    generatedAt = (Get-Date -Format "o")
    queries     = @($taskQuery, $procQuery, $portQuery)
}

$output | ConvertTo-Json -Depth 6 | Set-Content -Path $outFile -Encoding UTF8
Write-Host "Inventory written to $outFile"
