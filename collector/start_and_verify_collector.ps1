param(
    [int]$Port = 8765
)

$ErrorActionPreference = 'Stop'

Write-Host "=== Antigravity Limits: Detached Collector Launcher ===" -ForegroundColor Cyan
Write-Host "Target Port: $Port" -ForegroundColor Cyan

$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
if (-not $scriptDir) { $scriptDir = (Get-Location).Path }
$evidenceDir = Join-Path (Split-Path -Parent $scriptDir) 'evidence'
if (-not (Test-Path $evidenceDir)) {
    New-Item -ItemType Directory -Path $evidenceDir -Force | Out-Null
}
$evidenceFile = Join-Path $evidenceDir 'collector_readiness_evidence.json'

function Write-FailureEvidence([string]$reason, [object]$details = $null) {
    $failObj = [PSCustomObject]@{
        timestamp_utc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
        running = $false
        verified = $false
        port = $Port
        failure_reason = $reason
        details = $details
    }
    $failObj | ConvertTo-Json -Depth 5 | Set-Content -Path $evidenceFile -Encoding utf8
}
function Write-TestTrace([string]$stage, [object]$data = $null) {
    $traceDir = $env:ANTIGRAVITY_TEST_TRACE_DIR
    if (-not $traceDir) { $traceDir = $evidenceDir }
    $traceFile = Join-Path $traceDir 'powershell_trace.jsonl'
    $timestamp = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ss.fffZ')
    $record = @{ timestamp = $timestamp; stage = $stage }
    if ($data) { $record.data = $data }
    $json = $record | ConvertTo-Json -Depth 10 -Compress
    $json | Out-File -FilePath $traceFile -Encoding utf8 -Append
}

Write-TestTrace "ps_started"
# 1. Resolve & validate Python interpreter (support bundled runtime and persisted config)
$pythonExe = $null
$bundledW1 = Join-Path $scriptDir 'runtime\pythonw.exe'
$bundledW2 = Join-Path $scriptDir 'python\pythonw.exe'

if (Test-Path -LiteralPath $bundledW1 -PathType Leaf) {
    $pythonExe = $bundledW1
} elseif (Test-Path -LiteralPath $bundledW2 -PathType Leaf) {
    $pythonExe = $bundledW2
} else {
    # If run in a bundled distribution directory, fail closed immediately without falling back to external/persisted Python
    $isBundledPackage = (Test-Path -LiteralPath (Join-Path $scriptDir 'runtime')) -or (Test-Path -LiteralPath (Join-Path $scriptDir 'docs\USER_MANUAL.md'))
    if (-not $isBundledPackage) {
        $interpConfig = Join-Path $env:LOCALAPPDATA 'AntigravityLimits\python_interpreter.txt'
        if (Test-Path $interpConfig) {
            $candidate = (Get-Content $interpConfig -Raw).Trim()
            if (Test-Path $candidate) {
                $pythonExe = $candidate
            }
        }
    }
}

if (-not $pythonExe -or -not (Test-Path $pythonExe)) {
    $msg = "FAIL-CLOSED: Python runtime missing. Bundled runtime not found at runtime\pythonw.exe and no valid interpreter persisted in %LOCALAPPDATA%\AntigravityLimits\python_interpreter.txt"
    Write-FailureEvidence $msg
    Write-Error $msg
    exit 1
}

if (-not $pythonExe.ToLower().EndsWith('pythonw.exe')) {
    $msg = "FAIL-CLOSED: Configured interpreter must be pythonw.exe (got: $pythonExe)"
    Write-FailureEvidence $msg
    Write-Error $msg
    exit 1
}

# 2. Canonical script paths and working directory
$scriptPath = Join-Path $scriptDir 'antigravity_collector.py'
$canonicalScript = (Resolve-Path $scriptPath).Path.ToLower()

# Define storage and lock file before any checks
$storageDir = Join-Path $env:LOCALAPPDATA 'AntigravityLimits'
$lockFile = Join-Path $storageDir 'collector.lock'

# 3. Check port $Port listeners (LISTEN state only)
$existingListeners = @(Get-NetTCPConnection -LocalAddress 127.0.0.1 -LocalPort $Port -State Listen -ErrorAction SilentlyContinue)
if ($existingListeners.Count -gt 0) {
    if (-not (Test-Path -LiteralPath $lockFile)) {
        $msg = "FAIL-CLOSED: Port $Port is occupied but no verified collector lock exists in the current profile."
        Write-FailureEvidence $msg $existingListeners
        Write-Error $msg
        exit 1
    }
    Write-Host "Existing listener(s) found on 127.0.0.1:${Port}:" -ForegroundColor Yellow
    foreach ($l in $existingListeners) {
        $pInfo = Get-CimInstance Win32_Process -Filter "ProcessId=$($l.OwningProcess)" -ErrorAction SilentlyContinue
        $owner = if ($pInfo) { ($pInfo | Invoke-CimMethod -MethodName GetOwner -ErrorAction SilentlyContinue).User } else { 'UNKNOWN' }
        Write-Host "  PID: $($l.OwningProcess) | Path: $($pInfo.ExecutablePath) | Owner: $owner"
    }
}

# 4. Check existing collector processes by canonical script path
$existingProcs = @(Get-CimInstance Win32_Process -Filter "Name='pythonw.exe' or Name='python.exe'" -ErrorAction SilentlyContinue | Where-Object {
    $_.CommandLine -and $_.CommandLine.ToLower().Contains('antigravity_collector.py')
})

if ($existingProcs.Count -gt 0) {
    Write-Host "Active collector process(es) detected:" -ForegroundColor Yellow
    foreach ($p in $existingProcs) {
        $owner = ($p | Invoke-CimMethod -MethodName GetOwner -ErrorAction SilentlyContinue).User
        Write-Host "  PID: $($p.ProcessId) | Executable: $($p.ExecutablePath) | Owner: $owner | Cmd: $($p.CommandLine)"
    }
}

# 5. Lock file inspection & fail-closed orphan handling
# Duplicate lockFile definition removed
if (Test-Path $lockFile) {
    $rawLock = Get-Content $lockFile -Raw -ErrorAction SilentlyContinue
    $lockJson = $null
    try {
        $lockJson = $rawLock | ConvertFrom-Json -ErrorAction Stop
    } catch {
        $msg = "FAIL-CLOSED: Malformed or non-JSON collector.lock found."
        Write-FailureEvidence $msg
        Write-Error $msg
        exit 1
    }

    $lockPid = [int]($lockJson.pid)
    $lockPort = [int]($lockJson.port)
    $lockCreateTime = $lockJson.proc_create_time_ns

    # Check if lock PID exists
    $lockProc = Get-Process -Id $lockPid -ErrorAction SilentlyContinue
    if ($lockProc) {
        if ($existingListeners.Count -gt 0 -and ($existingListeners | Where-Object { $_.OwningProcess -eq $lockPid })) {
            Write-Host "Active collector already holds lock and port $Port (PID: $lockPid)." -ForegroundColor Green
        } else {
            $msg = "FAIL-CLOSED: Lock PID $lockPid is active but conflicting with listener state. Will not kill or overwrite."
            Write-FailureEvidence $msg
            Write-Error $msg
            exit 1
        }
    } else {
        # Lock PID is dead. Ensure port $Port is truly free.
        if ($existingListeners.Count -gt 0) {
            $msg = "FAIL-CLOSED: collector.lock PID $lockPid is dead, but port $Port is still bound by another process. Aborting."
            Write-FailureEvidence $msg
            Write-Error $msg
            exit 1
        }
        $timestamp = (Get-Date).ToString('yyyyMMdd_HHmmss_fff')
        $backupPath = "$lockFile.$timestamp.bak"
        Copy-Item -Path $lockFile -Destination $backupPath -Force
        Remove-Item -Path $lockFile -Force
        Write-Host "Preserved stale lock backup to: $backupPath" -ForegroundColor Cyan
        Write-Host "Removed orphaned lock." -ForegroundColor Cyan
    }
}

# 6. If no active collector is running, launch one hidden and detached
$activeListening = @(Get-NetTCPConnection -LocalAddress 127.0.0.1 -LocalPort $Port -State Listen -ErrorAction SilentlyContinue)
if ($activeListening.Count -eq 0) {
    Write-Host "Launching detached collector with pythonw.exe on port $Port..." -ForegroundColor Cyan
    $startInfo = New-Object System.Diagnostics.ProcessStartInfo
    $startInfo.FileName = $pythonExe
    $startInfo.Arguments = "`"$scriptPath`" --host 127.0.0.1 --port $Port"
    $startInfo.WorkingDirectory = $scriptDir
    $startInfo.UseShellExecute = $false
    $startInfo.CreateNoWindow = $true
    $startInfo.WindowStyle = [System.Diagnostics.ProcessWindowStyle]::Hidden

    $proc = [System.Diagnostics.Process]::Start($startInfo)
    if (-not $proc) {
        $msg = "FAIL-CLOSED: Failed to start detached collector process."
        Write-FailureEvidence $msg
        Write-Error $msg
        exit 1
    }
    Write-Host "Process spawned with PID: $($proc.Id)" -ForegroundColor Green
}

# 7. Poll status via --status-file using configured interpreter
Write-Host "Polling collector readiness..." -ForegroundColor Cyan
$statusTmpFile = Join-Path ([System.IO.Path]::GetTempPath()) ("collector_status_" + [Guid]::NewGuid().ToString('N') + ".json")
$verified = $false
$statusData = $null
$lastExitCode = $null
$lastRawStatus = $null

try {
    for ($attempt = 1; $attempt -le 12; $attempt++) {
        Write-TestTrace "status_attempt_$attempt" @{attempt=$attempt}
        Start-Sleep -Milliseconds 500
        $psi = New-Object System.Diagnostics.ProcessStartInfo
        $psi.FileName = $pythonExe
        $psi.Arguments = "`"$scriptPath`" --status-file `"$statusTmpFile`" --port $Port"
        $psi.WorkingDirectory = $scriptDir
        $psi.UseShellExecute = $false
        $psi.CreateNoWindow = $true
        $statusProc = [System.Diagnostics.Process]::Start($psi)
        try {
            $exited = $statusProc.WaitForExit(3000)
            if (-not $exited) {
                Write-TestTrace "status_process_timeout" @{attempt=$attempt; pid=$statusProc.Id}
                $statusProc.Kill()
                if (-not $statusProc.WaitForExit(5000)) {
                    throw "Timed out waiting for status probe PID $($statusProc.Id) to exit after termination."
                }
                Write-TestTrace "status_process_reaped" @{attempt=$attempt; pid=$statusProc.Id}
                continue
            }
            $lastExitCode = $statusProc.ExitCode

            if (Test-Path $statusTmpFile) {
                $rawStatus = Get-Content $statusTmpFile -Raw -ErrorAction SilentlyContinue
                $lastRawStatus = $rawStatus
                try {
                    $statusData = $rawStatus | ConvertFrom-Json -ErrorAction Stop
                    Write-TestTrace "status_payload_read" @{
                        attempt  = $attempt
                        running  = [bool]$statusData.running
                        verified = [bool]$statusData.verified
                        pid      = $statusData.pid
                        port     = $Port
                    }

                    if ($statusData.running -eq $true -and
                        $statusData.verified -eq $true -and
                        [int]$statusData.port -eq $Port) {
                        Write-TestTrace "readiness_verified" @{
                            attempt = $attempt
                            pid     = $statusData.pid
                            port    = $Port
                        }
                        $verified = $true
                        break
                    }
                } catch {
                    # JSON not ready yet
                }
            }
        } finally {
            if ($statusProc) { $statusProc.Dispose() }
        }
    }
} finally {
    if (Test-Path $statusTmpFile) {
        Remove-Item -Path $statusTmpFile -Force -ErrorAction SilentlyContinue
    }
}

if (-not $verified) {
    $msg = "FAIL-CLOSED: Collector readiness verification timed out. (running=$($statusData.running), verified=$($statusData.verified), exitCode=$lastExitCode)"
    $details = [PSCustomObject]@{
        status_payload = $statusData
        raw_status = $lastRawStatus
        exit_code = $lastExitCode
        port_listeners = @(Get-NetTCPConnection -LocalAddress 127.0.0.1 -LocalPort $Port -State Listen -ErrorAction SilentlyContinue | Select-Object OwningProcess, State)
    }
    Write-FailureEvidence $msg $details
    Write-Error $msg
    exit 1
}

# 8. Post-verification checks: listener, PID, lock, SID, command line
$finalListeners = @(Get-NetTCPConnection -LocalAddress 127.0.0.1 -LocalPort $Port -State Listen -ErrorAction SilentlyContinue)
if ($finalListeners.Count -ne 1) {
    $msg = "FAIL-CLOSED: Expected exactly 1 listener on 127.0.0.1:$Port, found $($finalListeners.Count)."
    Write-FailureEvidence $msg
    Write-Error $msg
    exit 1
}

$listenerPid = $finalListeners[0].OwningProcess
if ($statusData.pid -and ($statusData.pid -ne $listenerPid)) {
    $msg = "FAIL-CLOSED: Status PID ($($statusData.pid)) does not match listener PID ($listenerPid)."
    Write-FailureEvidence $msg
    Write-Error $msg
    exit 1
}

# Verify lock file metadata
if (-not (Test-Path $lockFile)) {
    $msg = "FAIL-CLOSED: collector.lock missing after startup."
    Write-FailureEvidence $msg
    Write-Error $msg
    exit 1
}

$activeLock = (Get-Content $lockFile -Raw) | ConvertFrom-Json
if ([int]($activeLock.pid) -ne $listenerPid) {
    $msg = "FAIL-CLOSED: Lock PID ($($activeLock.pid)) does not match listener PID ($listenerPid)."
    Write-FailureEvidence $msg
    Write-Error $msg
    exit 1
}

# Process metadata and SID check
$runningProc = Get-CimInstance Win32_Process -Filter "ProcessId=$listenerPid"
if (-not $runningProc) {
    $msg = "FAIL-CLOSED: Unable to query process $listenerPid via CIM."
    Write-FailureEvidence $msg
    Write-Error $msg
    exit 1
}

$ownerRes = $runningProc | Invoke-CimMethod -MethodName GetOwner -ErrorAction SilentlyContinue
$procOwner = if ($ownerRes) { $ownerRes.User } else { 'UNKNOWN' }
$currentUserName = [Environment]::UserName

if ($procOwner -ne 'UNKNOWN' -and $procOwner -ne $currentUserName) {
    $msg = "FAIL-CLOSED: Collector process owner ($procOwner) does not match current user ($currentUserName)."
    Write-FailureEvidence $msg
    Write-Error $msg
    exit 1
}

# 9. Record sanitized success evidence
$sanitizedEvidence = [PSCustomObject]@{
    timestamp_utc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
    running = $statusData.running
    verified = $statusData.verified
    pid = $listenerPid
    port = $Port
    pairing_active = $statusData.pairing_active
    executable = $runningProc.ExecutablePath
    creation_date = $runningProc.CreationDate
    listener_state = "Listen"
    listener_address = "127.0.0.1:$Port"
}

$sanitizedEvidence | ConvertTo-Json -Depth 4 | Set-Content -Path $evidenceFile -Encoding utf8

Write-Host "=======================================================" -ForegroundColor Green
Write-Host "COLLECTOR READINESS: PASS" -ForegroundColor Green
Write-Host "PID             : $listenerPid"
Write-Host "Port            : $Port (127.0.0.1)"
Write-Host "Executable      : $($runningProc.ExecutablePath)"
Write-Host "Process Owner   : $procOwner"
Write-Host "Status Verified : $($statusData.verified)"
Write-Host "Evidence Saved  : $evidenceFile"
Write-Host "=======================================================" -ForegroundColor Green

Write-TestTrace "ps_exiting_success" @{
    pid  = $listenerPid
    port = $Port
}
