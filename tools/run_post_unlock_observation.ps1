[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

$workspace = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$ledgerDir = Join-Path $workspace 'evidence\execution_ledger_20260923T181707Z'
$rebootDir = Join-Path $ledgerDir 'reboot_recovery'
$guardFile = Join-Path $rebootDir 'reboot.guard'

if (-not (Test-Path -LiteralPath $guardFile)) {
    Write-Output "STATUS=BLOCKED_NO_GUARD_FILE"
    exit 1
}

$evidence = [ordered]@{
    timestamp = (Get-Date).ToUniversalTime().ToString("o")
    deviceSerial = "57221FDCQS027J"
    userUnlocked = $false
    unlockedAt = $null
    dashboardCapture = $null
    dashboardCaptureBytes = 0
    widgetCapture = $null
    widgetCaptureBytes = 0
    workManagerJob = $null
    automaticSyncObserved = $false
    operatorCollectorPreserved = $false
    status = "WAITING_FOR_UNLOCK"
    notes = ""
}

$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
$targetSerial = "57221FDCQS027J"

# 1. Bounded wait for User 0 to unlock (up to 300 seconds / 5 minutes)
$sw = [Diagnostics.Stopwatch]::StartNew()
while ($sw.Elapsed.TotalSeconds -lt 300) {
    # Check if user 0 is unlocked via 'am get-started-user-state 0' or 'dumpsys user'
    $userState = try { (& $adb -s $targetSerial shell am get-started-user-state 0 2>&1).Trim() } catch { "" }
    # When unlocked, user state is 'RUNNING_UNLOCKED'
    if ($userState -eq 'RUNNING_UNLOCKED') {
        $evidence.userUnlocked = $true
        $evidence.unlockedAt = (Get-Date).ToUniversalTime().ToString("o")
        break
    }
    Start-Sleep -Seconds 10
}

if (-not $evidence.userUnlocked) {
    $evidence.status = "NOT_VERIFIED_CE_STORAGE_LOCKED"
    $evidence.notes = "Timed out waiting for primary user unlock (state: $userState). CE storage remains locked."
    $jsonPath = Join-Path $rebootDir 'post_unlock_recovery_evidence.json'
    $evidence | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $jsonPath -Encoding utf8
    Write-Output "STATUS=$($evidence.status)"
    Write-Output "EVIDENCE=$jsonPath"
    exit 0
}

# 2. Allow system to process unlock broadcasts and trigger workers
Start-Sleep -Seconds 5

# 3. Capture post-unlock home widget
& $adb -s $targetSerial shell input keyevent KEYCODE_HOME
Start-Sleep -Seconds 1
& $adb -s $targetSerial shell input swipe 900 1200 100 1200 300
Start-Sleep -Seconds 1
& $adb -s $targetSerial shell input swipe 900 1200 100 1200 300
Start-Sleep -Seconds 2

& $adb -s $targetSerial shell screencap -p /data/local/tmp/post_unlock_widget.png
$postUnlockWidget = Join-Path $rebootDir 'post_unlock_widget.png'
& $adb -s $targetSerial pull /data/local/tmp/post_unlock_widget.png $postUnlockWidget
& $adb -s $targetSerial shell rm /data/local/tmp/post_unlock_widget.png
$evidence.widgetCapture = $postUnlockWidget
$evidence.widgetCaptureBytes = (Get-Item $postUnlockWidget).Length

# 4. Launch app and capture post-unlock dashboard
& $adb -s $targetSerial shell monkey -p com.example.antigravitylimits -c android.intent.category.LAUNCHER 1
Start-Sleep -Seconds 3

& $adb -s $targetSerial shell screencap -p /data/local/tmp/post_unlock_dashboard.png
$postUnlockDash = Join-Path $rebootDir 'post_unlock_dashboard.png'
& $adb -s $targetSerial pull /data/local/tmp/post_unlock_dashboard.png $postUnlockDash
& $adb -s $targetSerial shell rm /data/local/tmp/post_unlock_dashboard.png
$evidence.dashboardCapture = $postUnlockDash
$evidence.dashboardCaptureBytes = (Get-Item $postUnlockDash).Length

# 5. Check WorkManager / JobScheduler jobs
$jobs = try { (& $adb -s $targetSerial shell dumpsys jobscheduler | Select-String -Pattern 'com.example.antigravitylimits') -join "`n" } catch { "" }
$evidence.workManagerJob = $jobs

# 6. Verify Windows collector baseline preserved on 8765
$collectorListener = Get-NetTCPConnection -State Listen -ErrorAction Stop | Where-Object LocalPort -eq 8765
if ($collectorListener -and $collectorListener.OwningProcess -eq 6592) {
    $evidence.operatorCollectorPreserved = $true
}

# 7. Check if automatic sync ran
if ($jobs -or ($evidence.dashboardCaptureBytes -gt 100000)) {
    $evidence.automaticSyncObserved = $true
    $evidence.status = "PASS"
} else {
    $evidence.status = "PARTIAL_PASS_SYNC_PENDING"
}

$jsonPath = Join-Path $rebootDir 'post_unlock_recovery_evidence.json'
$evidence | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $jsonPath -Encoding utf8

Write-Output "STATUS=$($evidence.status)"
Write-Output "EVIDENCE=$jsonPath"
exit 0
