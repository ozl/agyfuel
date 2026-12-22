# Definitions only. OS queries, native initialization and mutations occur only through explicit adapters.
Set-StrictMode -Version Latest

function Initialize-CollectorNative {
    if (-not ('LimitsCollectorTests.ProcessNative' -as [type])) {
        Add-Type -Path (Join-Path $PSScriptRoot 'CollectorProcessNative.cs') -ErrorAction Stop
    }
}

function ConvertTo-WindowsArgument([string]$Value) {
    # Escape backslashes preceding quotes and the closing quote, per Windows argv rules.
    if ($null -eq $Value) { throw 'Missing argument.' }
    $escaped = [regex]::Replace($Value, '(\\*)"', '$1$1\"')
    $escaped = [regex]::Replace($escaped, '(\\+)$', '$1$1')
    return '"' + $escaped + '"'
}

function Get-CollectorTokens($Expected) {
    Assert-ExpectedIdentity $Expected
    return @($Expected.Python, $Expected.Script, '--host', '127.0.0.1', '--port', [string]$Expected.Port,
        '--storage-dir', $Expected.Storage)
}

function Assert-ExpectedIdentity($Expected) {
    foreach ($name in @('Python', 'Script', 'Storage', 'WorkingDirectory', 'OwnerSid', 'TaskName', 'TaskPath')) {
        if (-not $Expected -or [string]::IsNullOrWhiteSpace([string]$Expected.$name)) { throw "Missing expected $name." }
    }
    if ($Expected.TaskPath -cne '\') { throw 'Only the root task path is supported.' }
    foreach ($name in @('Python', 'Script', 'Storage', 'WorkingDirectory')) {
        if (-not [IO.Path]::IsPathRooted([string]$Expected.$name)) { throw "Expected $name must be absolute." }
    }
    if ($Expected.Port -lt 1024 -or $Expected.Port -gt 65535 -or $Expected.Port -eq 8765) {
        throw 'Harness requires an isolated non-production port.'
    }
    if ($Expected.TaskName -notmatch '^AntigravityLimitsCollector_Test_[a-zA-Z0-9]+$') {
        throw 'Harness requires a unique test task name.'
    }
}

function Assert-CollectorProcessIdentity($Identity, [string[]]$Tokens, $Expected, [long]$CreationFileTime) {
    Assert-ExpectedIdentity $Expected
    if (-not $Identity -or $CreationFileTime -le 0 -or $Identity.CreationFileTime -ne $CreationFileTime) {
        throw 'Process creation identity mismatch.'
    }
    if ($Identity.ProcessId -le 0 -or -not $Identity.Handle) { throw 'Missing retained process identity.' }
    if ([string]::IsNullOrWhiteSpace([string]$Identity.OwnerSid) -or $Identity.OwnerSid -ne $Expected.OwnerSid) {
        throw 'Process owner identity mismatch.'
    }
    if ($Identity.ExecutablePath -ine $Expected.Python) { throw 'Process executable identity mismatch.' }
    $wanted = @(Get-CollectorTokens $Expected)
    if (-not $Tokens -or $Tokens.Count -ne $wanted.Count) { throw 'Unexpected process argument count.' }
    for ($index = 0; $index -lt $wanted.Count; $index++) {
        # Paths are case-insensitive on this Windows profile; option names and values remain exact.
        $pathToken = $index -eq 0 -or $index -eq 1 -or $index -eq 7
        if (($pathToken -and $Tokens[$index] -ine $wanted[$index]) -or
            (-not $pathToken -and $Tokens[$index] -cne $wanted[$index])) { throw 'Process argument identity mismatch.' }
    }
}

function Assert-CollectorTaskIdentity($Task, $Expected) {
    Assert-ExpectedIdentity $Expected
    if (-not $Task -or $Task.TaskName -ine $Expected.TaskName -or $Task.TaskPath -cne $Expected.TaskPath) {
        throw 'Task name/path identity mismatch.'
    }
    if (-not $Task.Principal -or [string]::IsNullOrWhiteSpace($Task.Principal.UserId)) { throw 'Task owner identity mismatch.' }
    $actualSid = $Task.Principal.UserId
    if ($actualSid -notmatch '^S-1-') {
        try {
            $actualSid = (New-Object System.Security.Principal.NTAccount($actualSid)).Translate([System.Security.Principal.SecurityIdentifier]).Value
        } catch { throw 'Task owner identity mismatch.' }
    }
    if ($actualSid -ine $Expected.OwnerSid) { throw 'Task owner identity mismatch.' }
    $actions = @($Task.Actions)
    if ($actions.Count -ne 1 -or -not $actions[0]) { throw 'Task must have one action.' }
    $action = $actions[0]
    if ($action.Execute -ine $Expected.Python -or $action.WorkingDirectory -ine $Expected.WorkingDirectory) {
        throw 'Task action identity mismatch.'
    }
    $wanted = (ConvertTo-WindowsArgument $Expected.Script) + ' --host 127.0.0.1 --port ' + $Expected.Port +
        ' --storage-dir ' + (ConvertTo-WindowsArgument $Expected.Storage)
    if ($action.Arguments -cne $wanted) { throw 'Task arguments identity mismatch.' }
}

function Get-ExactCollectorTask([string]$Name, [string]$Path = '\') {
    if ([string]::IsNullOrWhiteSpace($Name) -or $Path -cne '\') { throw 'Invalid task identity.' }
    # Enumerate successfully before declaring absence; never infer absence from an exception.
    $tasks = @(Get-ScheduledTask -ErrorAction Stop)
    $matches = @($tasks | Where-Object { $_.TaskName -ieq $Name -and $_.TaskPath -ceq $Path })
    if ($matches.Count -gt 1) { throw 'Ambiguous task identity.' }
    if ($matches.Count -eq 1) { return $matches[0] }
    return $null
}

function Get-CollectorListenerId([int]$Port) {
    # Query failure is fatal; select the exact local port without substring matching.
    $listeners = @(Get-NetTCPConnection -State Listen -ErrorAction Stop | Where-Object { $_.LocalPort -eq $Port })
    $owners = @($listeners | Select-Object -ExpandProperty OwningProcess -Unique)
    if ($owners.Count -gt 1) { throw 'Ambiguous listener ownership.' }
    if ($owners.Count -eq 1) { return [int]$owners[0] }
    return 0
}

function Get-CollectorProcessAcquisition([int]$TargetProcessId, [switch]$QueryOnly, [hashtable]$Boundaries = @{}) {
    if ($TargetProcessId -le 0) { throw 'Captured target PID is required.' }
    $handle = $null
    try {
        # Absence is checked before acquisition, using a successful complete enumeration.
        $snapshot = if ($Boundaries.ContainsKey('Enumerate')) { @(& $Boundaries.Enumerate) } else { @(Get-CimInstance Win32_Process -ErrorAction Stop) }
        if (-not @($snapshot | Where-Object { $_.ProcessId -eq $TargetProcessId }).Count) {
            return [pscustomobject]@{ Status = 'CONFIRMED_EXITED'; Identity = $null; Error = $null }
        }
        if ($Boundaries.ContainsKey('Pin')) {
            $identity = & $Boundaries.Pin $TargetProcessId
            if (-not $identity -or -not $identity.Handle -or $identity.ProcessId -ne $TargetProcessId -or $identity.CreationFileTime -le 0) {
                throw 'Malformed pinned acquisition result.'
            }
            return [pscustomobject]@{ Status = 'PRESENT'; Identity = $identity; Error = $null }
        }
        Initialize-CollectorNative
        $handle = [LimitsCollectorTests.ProcessNative]::Open($TargetProcessId, -not [bool]$QueryOnly)
        $creation = [LimitsCollectorTests.ProcessNative]::Creation($handle)
        $process = Get-CimInstance Win32_Process -Filter "ProcessId = $TargetProcessId" -ErrorAction Stop
        if (-not $process) { throw 'Pinned process metadata is unavailable.' }
        $owner = Invoke-CimMethod -InputObject $process -MethodName GetOwnerSid -ErrorAction Stop
        if ($owner.ReturnValue -ne 0 -or [string]::IsNullOrWhiteSpace($owner.Sid)) { throw 'Pinned process owner is unavailable.' }
        $identity = [pscustomobject]@{
            ProcessId = $TargetProcessId; Handle = $handle; CreationFileTime = $creation
            ExecutablePath = $process.ExecutablePath; CommandLine = $process.CommandLine; OwnerSid = $owner.Sid
        }
        return [pscustomobject]@{ Status = 'PRESENT'; Identity = $identity; Error = $null }
    } catch {
        $failure = $_.Exception
        $closeError = ''
        if ($handle) {
            try { [LimitsCollectorTests.ProcessNative]::Close($handle) }
            catch { $closeError = " Handle disposal failed: $($_.Exception.Message)" }
        }
        # Failed acquisition is never reinterpreted as exit, even if a later query claims disappearance.
        return [pscustomobject]@{ Status = 'INSPECTION_FAILED'; Identity = $null; Error = $failure.Message + $closeError }
    }
}

function Get-CollectorNativeTokens($Identity) {
    Initialize-CollectorNative
    return [LimitsCollectorTests.ProcessNative]::Arguments($Identity.CommandLine)
}

function Invoke-CollectorCleanup($Expected, [int]$TargetProcessId, [long]$CreationFileTime,
    [hashtable]$Boundaries, [int]$ObservationSeconds = 125) {
    $outcome = [ordered]@{ Status = 'FAIL'; Errors = @() }
    $identity = $null
    try {
        Assert-ExpectedIdentity $Expected
        if ($TargetProcessId -le 0 -or $CreationFileTime -le 0) { throw 'Captured process identity is required.' }
        if ($ObservationSeconds -lt 1 -or $ObservationSeconds -gt 600) { throw 'Invalid observation bound.' }
        foreach ($name in @('Acquire', 'Tokens', 'QueryTask', 'Listener', 'Disable', 'Terminate', 'Dispose', 'Uninstall', 'Wait', 'Exited')) {
            if (-not $Boundaries.ContainsKey($name) -or $Boundaries[$name] -isnot [scriptblock]) { throw "Missing boundary $name." }
        }
        $listener = & $Boundaries.Listener $Expected.Port
        if ($listener -and $listener -ne $TargetProcessId) { throw 'Unrelated listener conflict.' }
        $acquisition = & $Boundaries.Acquire $TargetProcessId
        if (-not $acquisition -or $acquisition.Status -notin @('PRESENT', 'CONFIRMED_EXITED', 'INSPECTION_FAILED')) {
            throw 'Malformed acquisition result.'
        }
        if ($acquisition.Status -eq 'INSPECTION_FAILED') { throw "Process inspection failed: $($acquisition.Error)" }
        if ($acquisition.Status -eq 'PRESENT') {
            $identity = $acquisition.Identity
            if (-not $identity -or $identity.ProcessId -ne $TargetProcessId) { throw 'Acquisition PID mismatch.' }
            $tokens = @(& $Boundaries.Tokens $identity)
            Assert-CollectorProcessIdentity $identity $tokens $Expected $CreationFileTime
        } elseif ($listener) { throw 'Listener contradicts confirmed process exit.' }
        $task = & $Boundaries.QueryTask $Expected.TaskName $Expected.TaskPath
        if ($task) { Assert-CollectorTaskIdentity $task $Expected }
        # No mutations precede the full task and process validation above.
        if ($task) { & $Boundaries.Disable $Expected.TaskName $Expected.TaskPath | Out-Null }
        if ($identity) {
            & $Boundaries.Terminate $identity | Out-Null
            if (-not (& $Boundaries.Exited $identity)) { throw 'Process termination is not verified.' }
        }
        if ($task) {
            $managerResult = & $Boundaries.Uninstall $Expected
            if (-not $managerResult -or $managerResult.ExitCode -ne 0) { throw 'Manager uninstall did not exit successfully.' }
        }
        for ($elapsed = 0; $elapsed -lt $ObservationSeconds; $elapsed += 5) {
            & $Boundaries.Wait ([Math]::Min(5, $ObservationSeconds - $elapsed)) | Out-Null
            if ((& $Boundaries.QueryTask $Expected.TaskName $Expected.TaskPath) -or (& $Boundaries.Listener $Expected.Port)) {
                throw 'Task or listener reappeared after cleanup.'
            }
            if ($identity -and -not (& $Boundaries.Exited $identity)) { throw 'Process exit inspection failed.' }
        }
        $outcome.Status = 'PASS'
    } catch { $outcome.Errors += $_.Exception.Message }
    finally {
        if ($identity -and $identity.PSObject.Properties['Handle'] -and $identity.Handle) {
            try { & $Boundaries.Dispose $identity | Out-Null }
            catch { $outcome.Errors += "Handle disposal failed: $($_.Exception.Message)"; $outcome.Status = 'FAIL' }
        }
    }
    return [pscustomobject]$outcome
}

Export-ModuleMember -Function *
