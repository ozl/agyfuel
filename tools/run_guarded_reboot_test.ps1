[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

$workspace = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$ledgerDir = Join-Path $workspace 'evidence\execution_ledger_20260923T181707Z'
$rebootDir = Join-Path $ledgerDir 'reboot_recovery'
if (-not (Test-Path -LiteralPath $rebootDir)) {
    New-Item -ItemType Directory -Path $rebootDir -Force | Out-Null
}

$guardFile = Join-Path $rebootDir 'reboot.guard'
if (Test-Path -LiteralPath $guardFile) {
    Write-Output "STATUS=BLOCKED_REBOOT_GUARD_ALREADY_EXISTS"
    exit 1
}

$evidence = [ordered]@{
    timestamp = (Get-Date).ToUniversalTime().ToString("o")
    deviceSerial = "57221FDCQS027J"
    preReboot = [ordered]@{}
    postReboot = [ordered]@{}
    operatorCollectorPreserved = $false
    rebootExecuted = $false
    rebootSuccess = $false
    status = "INITIATING"
    errors = @()
}

$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
$targetSerial = "57221FDCQS027J"

try {
    # 1. Precondition: Check device presence
    $devList = (& $adb devices -l) -join "`n"
    if ($devList -notmatch $targetSerial) { throw "Target device $targetSerial not found in adb devices." }

    # 2. Precondition: Check Windows collector baseline
    $collectorListener = Get-NetTCPConnection -State Listen -ErrorAction Stop | Where-Object LocalPort -eq 8765
    if (-not $collectorListener -or $collectorListener.OwningProcess -ne 6592) {
        throw "Windows collector baseline on port 8765 PID 6592 changed or missing."
    }
    $evidence.operatorCollectorPreserved = $true

    # 3. Capture pre-reboot state
    $preBootId = (& $adb -s $targetSerial shell cat /proc/sys/kernel/random/boot_id).Trim()
    $preUptime = (& $adb -s $targetSerial shell uptime).Trim()
    $preUsers = (& $adb -s $targetSerial shell pm list users).Trim()
    $preWidgets = (& $adb -s $targetSerial shell dumpsys appwidget | Select-String -Pattern 'com.example.antigravitylimits') -join "`n"
    
    # Pre-reboot screenshots
    & $adb -s $targetSerial shell input keyevent KEYCODE_HOME
    Start-Sleep -Seconds 1
    & $adb -s $targetSerial shell input swipe 900 1200 100 1200 300
    Start-Sleep -Seconds 1
    & $adb -s $targetSerial shell input swipe 900 1200 100 1200 300
    Start-Sleep -Seconds 1
    & $adb -s $targetSerial shell screencap -p /data/local/tmp/pre_widget.png
    $preWidgetFile = Join-Path $rebootDir 'pre_reboot_widget.png'
    & $adb -s $targetSerial pull /data/local/tmp/pre_widget.png $preWidgetFile
    & $adb -s $targetSerial shell rm /data/local/tmp/pre_widget.png

    $evidence.preReboot = [ordered]@{
        bootId = $preBootId
        uptime = $preUptime
        users = $preUsers
        widgetDump = $preWidgets
        widgetScreenshot = $preWidgetFile
    }

    # 4. Write guard file before issuing reboot to ensure at most one reboot
    "GUARD_ACTIVE: Reboot initiated at $((Get-Date).ToUniversalTime().ToString('o')) for device $targetSerial" | Set-Content -LiteralPath $guardFile -Encoding utf8

    # 5. Issue reboot
    $evidence.rebootExecuted = $true
    & $adb -s $targetSerial reboot

    # 6. Bounded wait for device to disconnect and reconnect
    $waitSw = [Diagnostics.Stopwatch]::StartNew()
    $reconnected = $false
    # Wait for device to go offline or disappear
    Start-Sleep -Seconds 10
    
    # Wait for device to return and sys.boot_completed == 1 (up to 180s)
    while ($waitSw.Elapsed.TotalSeconds -lt 180) {
        Start-Sleep -Seconds 5
        $state = try { (& $adb -s $targetSerial get-state 2>&1).Trim() } catch { "" }
        if ($state -eq 'device') {
            $bootCompleted = try { (& $adb -s $targetSerial shell getprop sys.boot_completed 2>&1).Trim() } catch { "" }
            if ($bootCompleted -eq '1') {
                $reconnected = $true
                break
            }
        }
    }

    if (-not $reconnected) { throw "Device did not complete boot within 180 seconds." }

    # Allow system services to stabilize
    Start-Sleep -Seconds 10

    # 7. Post-reboot checks
    $postBootId = (& $adb -s $targetSerial shell cat /proc/sys/kernel/random/boot_id).Trim()
    $postUptime = (& $adb -s $targetSerial shell uptime).Trim()
    $postUsers = (& $adb -s $targetSerial shell pm list users).Trim()
    $postWidgets = (& $adb -s $targetSerial shell dumpsys appwidget | Select-String -Pattern 'com.example.antigravitylimits') -join "`n"
    $postJobs = (& $adb -s $targetSerial shell dumpsys jobscheduler | Select-String -Pattern 'com.example.antigravitylimits') -join "`n"

    if ($postBootId -eq $preBootId) { throw "Post-reboot boot_id matches pre-reboot boot_id; reboot did not occur." }

    # Post-reboot screenshots
    & $adb -s $targetSerial shell input keyevent KEYCODE_HOME
    Start-Sleep -Seconds 1
    & $adb -s $targetSerial shell input swipe 900 1200 100 1200 300
    Start-Sleep -Seconds 1
    & $adb -s $targetSerial shell input swipe 900 1200 100 1200 300
    Start-Sleep -Seconds 1
    & $adb -s $targetSerial shell screencap -p /data/local/tmp/post_widget.png
    $postWidgetFile = Join-Path $rebootDir 'post_reboot_widget.png'
    & $adb -s $targetSerial pull /data/local/tmp/post_widget.png $postWidgetFile
    & $adb -s $targetSerial shell rm /data/local/tmp/post_widget.png

    # Check Windows collector baseline preservation again
    $postCollector = Get-NetTCPConnection -State Listen -ErrorAction Stop | Where-Object LocalPort -eq 8765
    if (-not $postCollector -or $postCollector.OwningProcess -ne 6592) {
        throw "Windows collector baseline on port 8765 PID 6592 changed after device reboot."
    }

    $evidence.postReboot = [ordered]@{
        bootId = $postBootId
        uptime = $postUptime
        users = $postUsers
        widgetDump = $postWidgets
        jobSchedulerDump = $postJobs
        widgetScreenshot = $postWidgetFile
    }

    $evidence.rebootSuccess = $true
    $evidence.status = "PASS"
} catch {
    $evidence.errors += $_.Exception.Message
    $evidence.status = "FAIL"
} finally {
    $jsonPath = Join-Path $rebootDir 'reboot_recovery_evidence.json'
    $evidence | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $jsonPath -Encoding utf8
}

Write-Output "STATUS=$($evidence.status)"
Write-Output "EVIDENCE=$jsonPath"
if ($evidence.status -ne 'PASS') { exit 1 }
exit 0
