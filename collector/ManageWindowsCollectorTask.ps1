param(
    [ValidateSet('Install', 'Status', 'Repair', 'Uninstall', 'None')]
    [string]$Action = 'Status',
    [int]$Port = 8765,
    [string]$TaskName = 'AntigravityLimitsCollector_Windows',
    [string]$StorageDir = ''
)

$ErrorActionPreference = 'Stop'
$collectorDir = $PSScriptRoot
$collectorScript = Join-Path $collectorDir 'antigravity_collector.py'

if ([string]::IsNullOrWhiteSpace($StorageDir)) {
    if ([string]::IsNullOrWhiteSpace($env:LOCALAPPDATA)) { throw 'LOCALAPPDATA is required for canonical collector storage.' }
    $StorageDir = Join-Path $env:LOCALAPPDATA 'AntigravityLimits'
}

if ($Port -lt 1024 -or $Port -gt 65535) {
    throw "Port $Port is outside valid non-privileged range (1024-65535)."
}

if ($StorageDir) {
    $trimmedStorage = $StorageDir.Trim()
    if (-not [System.IO.Path]::IsPathRooted($trimmedStorage)) {
        throw "StorageDir '$StorageDir' must be an absolute path."
    }
    $StorageDir = [System.IO.Path]::GetFullPath($trimmedStorage)
}

function Get-PrincipalSid($rawPrincipal) {
    if (-not $rawPrincipal) { return $null }
    if ($rawPrincipal -match '^S-1-') { return $rawPrincipal }
    try {
        $account = New-Object System.Security.Principal.NTAccount($rawPrincipal)
        return $account.Translate([System.Security.Principal.SecurityIdentifier]).Value
    } catch {
        return $null
    }
}

function Get-CurrentSid {
    try {
        $id = [System.Security.Principal.WindowsIdentity]::GetCurrent()
        return $id.User.Value
    } catch {
        return $null
    }
}

function Get-ExactScheduledTask([string]$Name) {
    if ([string]::IsNullOrWhiteSpace($Name)) { throw 'TaskName is required.' }
    $allTasks = @(Get-ScheduledTask -ErrorAction Stop)
    $matches = @($allTasks | Where-Object { $_.TaskName -ieq $Name -and $_.TaskPath -ceq '\' })
    if ($matches.Count -gt 1) { throw 'Task lookup is ambiguous.' }
    if ($matches.Count -eq 1) { return $matches[0] }
    return $null
}

function ConvertTo-TaskArgument([string]$Value) {
    $escaped = [regex]::Replace($Value, '(\\*)"', '$1$1\"')
    $escaped = [regex]::Replace($escaped, '(\\+)$', '$1$1')
    return '"' + $escaped + '"'
}

function Get-HiddenPython {
    # Detect packaged distribution solely via durable package manifest
    $manifestPath = Join-Path $collectorDir "package_manifest.json"
    $isPackaged = $false

    if (Test-Path -LiteralPath $manifestPath) {
        try {
            $manifestRaw = Get-Content -LiteralPath $manifestPath -Raw -ErrorAction Stop
            $manifestObj = $manifestRaw | ConvertFrom-Json -ErrorAction Stop
            if (-not $manifestObj -or -not $manifestObj.packageName -or $manifestObj.packageName -ne 'antigravity-limits-collector-windows') {
                throw "Invalid package manifest structure."
            }
            $isPackaged = $true
        } catch {
            throw "Malformed or invalid package manifest; refusing execution."
        }
    }

    # 1. Prefer bundled runtime in packaged distribution
    $bundledCandidates = @(
        (Join-Path $collectorDir "runtime\pythonw.exe"),
        (Join-Path $collectorDir "python\pythonw.exe")
    )
    foreach ($cand in $bundledCandidates) {
        if (Test-Path -LiteralPath $cand -PathType Leaf) {
            return (Resolve-Path -LiteralPath $cand).Path
        }
    }

    if ($isPackaged) {
        throw "Bundled runtime unavailable; external interpreter fallback refused."
    }

    # 2. Check explicitly configured interpreter
    $interpreterConfig = Join-Path $env:LOCALAPPDATA 'AntigravityLimits\python_interpreter.txt'
    if (Test-Path -LiteralPath $interpreterConfig) {
        $configured = (Get-Content -LiteralPath $interpreterConfig -Raw).Trim()
        if ((Test-Path -LiteralPath $configured) -and ([IO.Path]::GetFileName($configured) -eq 'pythonw.exe')) {
            return (Resolve-Path -LiteralPath $configured).Path
        }
    }

    # 3. Fallback to active Python environment's sibling pythonw.exe if available
    try {
        $pythonCommand = (Get-Command python.exe -ErrorAction SilentlyContinue).Source
        if ($pythonCommand) {
            $siblingPythonw = Join-Path (Split-Path -Parent $pythonCommand) "pythonw.exe"
            if (Test-Path -LiteralPath $siblingPythonw) {
                return (Resolve-Path -LiteralPath $siblingPythonw).Path
            }
        }
    } catch {
        # continue
    }

    throw "Configured or bundled hidden Python interpreter (pythonw.exe) is unavailable."
}

function Test-ExpectedTaskAction($task, $expectedPython, $expectedScript, $expectedPort, $expectedDir, $expectedStorageDir = "") {
    if (-not $task -or -not $task.Actions) { return $false }
    if ($task.TaskPath -cne '\') { return $false }
    if ($task.Actions.Count -ne 1) { return $false }

    $execAction = $task.Actions | Where-Object { $_ -is [Microsoft.Management.Infrastructure.CimInstance] -or $_.Execute } | Select-Object -First 1
    if (-not $execAction) { return $false }
    if ([string]::IsNullOrWhiteSpace([string]$execAction.Execute) -or
        [string]::IsNullOrWhiteSpace([string]$execAction.WorkingDirectory)) { return $false }

    $execMatch = ($execAction.Execute.Trim().ToLowerInvariant() -eq $expectedPython.Trim().ToLowerInvariant())
    $dirMatch = ($execAction.WorkingDirectory.Trim().ToLowerInvariant() -eq $expectedDir.Trim().ToLowerInvariant())

    $expectedArg = (ConvertTo-TaskArgument $expectedScript) + ' --host 127.0.0.1 --port ' + $expectedPort
    if ($expectedStorageDir) {
        $expectedArg += ' --storage-dir ' + (ConvertTo-TaskArgument $expectedStorageDir.Trim())
    }
    $actualArg = if ($execAction.Arguments) { $execAction.Arguments.Trim() } else { "" }
    # Flags remain case-sensitive: Python argparse does not accept --HOST as --host.
    $argMatch = ($actualArg -ceq $expectedArg)

    return ($execMatch -and $dirMatch -and $argMatch)
}

function Test-TaskOwnership($task, $expectedSid) {
    if (-not $task -or -not $task.Principal) { return $false }
    $targetSid = if ($expectedSid) { $expectedSid } else { Get-CurrentSid }
    if (-not $targetSid) { return $false }

    $ownerSid = Get-PrincipalSid $task.Principal.UserId
    if (-not $ownerSid) { return $false }

    return ($ownerSid.Equals($targetSid, [System.StringComparison]::OrdinalIgnoreCase))
}

function Test-ExpectedTaskSettingsAndTriggers($task) {
    if (-not $task) { return $false }

    # Principal validation
    $p = $task.Principal
    if (-not $p) { return $false }
    if ($p.LogonType -ne 'Interactive') { return $false }
    if ($p.RunLevel -ne 'Limited') { return $false }

    # Settings validation
    $s = $task.Settings
    if (-not $s) { return $false }
    if ($s.Enabled -ne $true) { return $false }
    if ($s.Hidden -ne $true) { return $false }
    if ($s.RestartCount -ne 3) { return $false }
    if ($s.RestartInterval -ne 'PT1M') { return $false }
    if ($s.ExecutionTimeLimit -ne 'PT0S') { return $false }
    if ([string]$s.MultipleInstances -ne 'IgnoreNew') { return $false }
    if ($s.DisallowStartIfOnBatteries -ne $false) { return $false }
    if ($s.StopIfGoingOnBatteries -ne $false) { return $false }

    # Triggers validation
    if (-not $task.Triggers -or $task.Triggers.Count -ne 2) { return $false }
    
    $logonTrig = $task.Triggers | Where-Object { $_.CimClass.CimClassName -eq 'MSFT_TaskLogonTrigger' }
    $timeTrig = $task.Triggers | Where-Object { $_.CimClass.CimClassName -eq 'MSFT_TaskTimeTrigger' }
    
    if (-not $logonTrig -or -not $timeTrig) { return $false }
    if ($logonTrig.Enabled -ne $true -or $timeTrig.Enabled -ne $true) { return $false }

    # Validate logon user identity on trigger
    $currentSid = Get-CurrentSid
    $triggerSid = Get-PrincipalSid $logonTrig.UserId
    if (-not $currentSid -or -not $triggerSid) { return $false }
    if (-not $triggerSid.Equals($currentSid, [System.StringComparison]::OrdinalIgnoreCase)) {
        return $false
    }

    # Validate 1-minute repeating interval on TimeTrigger
    $rep = $timeTrig.Repetition
    if (-not $rep) { return $false }
    if ($rep.Interval -ne 'PT1M') { return $false }

    return $true
}

function New-CollectorStatusReport {
    param(
        [string]$TaskName,
        [bool]$TaskExists,
        [string]$TaskState,
        [bool]$ActionValid,
        [bool]$OwnerValid,
        [bool]$SettingsValid,
        [int]$Port,
        [bool]$PortListening,
        [bool]$VerifiedOwner,
        $VerifiedPid
    )

    # Timing and a svchost/taskeng parent do not prove association to this particular task.
    $assoc = 'NOT_VERIFIED'

    [PSCustomObject]@{
        TaskName              = $TaskName
        TaskExists            = $TaskExists
        TaskState             = $TaskState
        TaskRunning           = ($TaskState -eq 'Running')
        TaskRegistered        = ($TaskExists -and $ActionValid -and $OwnerValid -and $SettingsValid)
        ActionValid           = $ActionValid
        OwnerValid            = $OwnerValid
        SettingsValid         = $SettingsValid
        Port                  = $Port
        PortListening         = $PortListening
        CollectorVerified     = $VerifiedOwner
        VerifiedOwner         = $VerifiedOwner
        VerifiedPid           = $VerifiedPid
        SupervisorAssociation = $assoc
    }
}

switch ($Action) {
    'Install' {
        $collectorPython = Get-HiddenPython
        $taskUser = [Security.Principal.WindowsIdentity]::GetCurrent().Name
        $currentSid = Get-CurrentSid

        # Inspect any existing task before registering
        $existingTask = Get-ExactScheduledTask $TaskName
        if ($existingTask) {
            if (-not (Test-TaskOwnership $existingTask $currentSid)) {
                throw "Refusing to overwrite existing task '$TaskName': task is owned by another principal."
            }
            if (-not (Test-ExpectedTaskAction $existingTask $collectorPython $collectorScript $Port $collectorDir $StorageDir)) {
                throw "Refusing to overwrite task '$TaskName': task action does not match this project."
            }
        }

        $actionArg = (ConvertTo-TaskArgument $collectorScript) + ' --host 127.0.0.1 --port ' + $Port
        if ($StorageDir) {
            $actionArg += ' --storage-dir ' + (ConvertTo-TaskArgument $StorageDir.Trim())
        }
        $taskAction = New-ScheduledTaskAction -Execute $collectorPython -Argument $actionArg -WorkingDirectory $collectorDir
        
        # Trigger 1: On-logon trigger
        $trigLogon = New-ScheduledTaskTrigger -AtLogOn -User $taskUser
        # Trigger 2: 1-minute recurring interval trigger for crash self-healing
        $trigTime = New-ScheduledTaskTrigger -Once -At (Get-Date) -RepetitionInterval (New-TimeSpan -Minutes 1)

        $settings = New-ScheduledTaskSettingsSet -Hidden -MultipleInstances IgnoreNew -RestartCount 3 -RestartInterval (New-TimeSpan -Minutes 1) -ExecutionTimeLimit ([TimeSpan]::Zero) -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries
        $principal = New-ScheduledTaskPrincipal -UserId $currentSid -LogonType Interactive -RunLevel Limited
        
        $taskObj = New-ScheduledTask -Action $taskAction -Trigger @($trigLogon, $trigTime) -Settings $settings -Principal $principal
        Register-ScheduledTask -TaskName $TaskName -TaskPath '\' -InputObject $taskObj -Force -ErrorAction Stop | Out-Null

        # Ensure XML has StopAtDurationEnd=false so repetition does not silently expire
        try {
            $xml = Export-ScheduledTask -TaskName $TaskName -TaskPath '\' -ErrorAction Stop
            $xmlDoc = [xml]$xml
            $nsmgr = New-Object System.Xml.XmlNamespaceManager($xmlDoc.NameTable)
            $nsmgr.AddNamespace("t", "http://schemas.microsoft.com/windows/2004/02/mit/task")
            $repNode = $xmlDoc.SelectSingleNode("//t:Triggers/t:TimeTrigger/t:Repetition", $nsmgr)
            if ($repNode) {
                $stopAtDurationEnd = $repNode.SelectSingleNode("t:StopAtDurationEnd", $nsmgr)
                if ($stopAtDurationEnd) {
                    $stopAtDurationEnd.InnerText = "false"
                    Register-ScheduledTask -TaskName $TaskName -TaskPath '\' -Xml $xmlDoc.OuterXml -Force -ErrorAction Stop | Out-Null
                }
            }
        } catch {
            throw 'Scheduled task repetition configuration could not be verified; task was not started.'
        }

        Start-ScheduledTask -TaskName $TaskName -TaskPath '\' -ErrorAction Stop
        Get-ExactScheduledTask $TaskName | Select-Object TaskName, State
    }
    'Status' {
        $collectorPython = $null
        $runtimeError = $null
        try {
            $collectorPython = Get-HiddenPython
        } catch {
            $runtimeError = $_.Exception.Message
            # If packaged distribution error (bundled runtime missing or manifest invalid), fail immediately
            if ($runtimeError -like "*Bundled runtime unavailable*" -or
                $runtimeError -like "*Packaged distribution runtime*" -or
                $runtimeError -like "*package manifest*") {
                throw $_
            }
        }
        $task = Get-ExactScheduledTask $TaskName
        $taskExists = ($task -ne $null)
        $taskState = if ($task) { [string]$task.State } else { 'NotFound' }
        $actionValid = if ($task -and $collectorPython) {
            Test-ExpectedTaskAction $task $collectorPython $collectorScript $Port $collectorDir $StorageDir
        } else { $false }
        $ownerValid = if ($task) { Test-TaskOwnership $task } else { $false }
        $settingsValid = if ($task) { Test-ExpectedTaskSettingsAndTriggers $task } else { $false }

        # Check listener on port
        $listening = $false
        try {
            $tcpClient = New-Object System.Net.Sockets.TcpClient
            $connect = $tcpClient.BeginConnect('127.0.0.1', $Port, $null, $null)
            $wait = $connect.AsyncWaitHandle.WaitOne(500, $false)
            if ($wait -and $tcpClient.Connected) {
                $listening = $true
                $tcpClient.EndConnect($connect)
            }
            $tcpClient.Close()
        } catch {
            $listening = $false
        }

        # Bounded hidden probe with process reap
        $verifiedPid = $null
        $verifiedOwner = $false
        if ($collectorPython -and (Test-Path -LiteralPath $collectorScript)) {
            $tmpStatusFile = [IO.Path]::GetTempFileName()
            $proc = $null
            try {
                $psi = New-Object System.Diagnostics.ProcessStartInfo
                $psi.FileName = $collectorPython
                $probeArgs = ('"' + $collectorScript + '" --port ' + $Port)
                if ($StorageDir) {
                    $probeArgs += (' --storage-dir "' + $StorageDir.Trim() + '"')
                }
                $probeArgs += (' --status-file "' + $tmpStatusFile + '"')
                $psi.Arguments = $probeArgs
                $psi.CreateNoWindow = $true
                $psi.UseShellExecute = $false

                $proc = [System.Diagnostics.Process]::Start($psi)
                $finished = $proc.WaitForExit(5000)
                if (-not $finished) {
                    try { $proc.Kill() } catch {}
                    try { $proc.WaitForExit(1000) } catch {}
                } else {
                    if ($proc.ExitCode -eq 0 -and (Test-Path -LiteralPath $tmpStatusFile)) {
                        $statusRaw = Get-Content -LiteralPath $tmpStatusFile -Raw -ErrorAction SilentlyContinue
                        if ($statusRaw) {
                            $statusObj = $statusRaw | ConvertFrom-Json
                            $verifiedOwner = [bool]$statusObj.verified
                            $verifiedPid = $statusObj.pid
                        }
                    }
                }
            } catch {
                # Probe failed
            } finally {
                if ($proc -ne $null) {
                    $proc.Dispose()
                }
                Remove-Item -LiteralPath $tmpStatusFile -Force -ErrorAction SilentlyContinue
            }
        }

        New-CollectorStatusReport `
            -TaskName $TaskName `
            -TaskExists $taskExists `
            -TaskState $taskState `
            -ActionValid $actionValid `
            -OwnerValid $ownerValid `
            -SettingsValid $settingsValid `
            -Port $Port `
            -PortListening $listening `
            -VerifiedOwner $verifiedOwner `
            -VerifiedPid $verifiedPid
    }
    'Repair' {
        $task = Get-ExactScheduledTask $TaskName
        $collectorPython = Get-HiddenPython
        $needsReinstall = $false
        if (-not $task) {
            $needsReinstall = $true
        } else {
            if (-not (Test-TaskOwnership $task)) {
                throw "Refusing to repair task '$TaskName': task is owned by another principal."
            }
            if (-not (Test-ExpectedTaskAction $task $collectorPython $collectorScript $Port $collectorDir $StorageDir)) {
                $needsReinstall = $true
            }
            if (-not (Test-ExpectedTaskSettingsAndTriggers $task)) {
                $needsReinstall = $true
            }
        }

        if ($needsReinstall) {
            Write-Output "Reconciling and updating task configuration for '$TaskName'..."
            if ($StorageDir) {
                & $PSCommandPath -Action Install -Port $Port -TaskName $TaskName -StorageDir $StorageDir
            } else {
                & $PSCommandPath -Action Install -Port $Port -TaskName $TaskName
            }
        } else {
            Start-ScheduledTask -TaskName $TaskName -TaskPath '\' -ErrorAction Stop
            Get-ExactScheduledTask $TaskName | Select-Object TaskName, State
        }
    }
    'Uninstall' {
        $task = Get-ExactScheduledTask $TaskName
        if ($task) {
            if (-not (Test-TaskOwnership $task)) {
                throw "Refusing to uninstall task '$TaskName': task is owned by another principal."
            }
            $collectorPython = try { Get-HiddenPython } catch { $null }
            if (-not $collectorPython) {
                throw "Cannot establish expected task identity; task left unchanged."
            }
            if (-not (Test-ExpectedTaskAction $task $collectorPython $collectorScript $Port $collectorDir $StorageDir)) {
                throw "Task identity mismatch; task left unchanged."
            }
            Stop-ScheduledTask -TaskName $TaskName -TaskPath '\' -ErrorAction Stop
            Unregister-ScheduledTask -TaskName $TaskName -TaskPath '\' -Confirm:$false -ErrorAction Stop
            if (Get-ExactScheduledTask $TaskName) { throw 'Task removal was not verified.' }
            Write-Output "Task $TaskName unregistered successfully."
        } else {
            Write-Output "Task $TaskName not registered."
        }
    }
    'None' {
        # Side-effect-free invocation for loading functions/definitions in test environments
    }
}
