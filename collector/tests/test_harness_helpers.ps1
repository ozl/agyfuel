param([switch]$NativeParserOnly)
$ErrorActionPreference = 'Stop'
Import-Module (Join-Path $PSScriptRoot 'CollectorHarnessSafety.psm1') -Force -ErrorAction Stop
. (Join-Path $PSScriptRoot 'run_option_a_acceptance.ps1') -HelperOnly

$checks = 0
function Assert-Condition([string]$Name, [bool]$Condition) {
    if (-not $Condition) { throw "FAILED: $Name" }
    $script:checks++
}
$expected = [pscustomobject]@{ Python = 'C:\test\runtime\pythonw.exe'; Script = 'C:\test\collector\antigravity_collector.py'
    Storage = 'C:\test\storage'; WorkingDirectory = 'C:\test\collector'; Port = 8768; OwnerSid = 'S-1-5-21-1-2-3-1000'
    TaskName = 'AntigravityLimitsCollector_Test_fixture'; TaskPath = '\' }
$baseTime = 133700000000000000L

if ($NativeParserOnly) {
    Initialize-CollectorNative
    foreach ($value in @('', 'plain', 'C:\space path\', 'C:\space path\\', 'quote"inside', 'C:\unicode-é\')) {
        $command = 'program.exe ' + (ConvertTo-WindowsArgument $value)
        $tokens = @([LimitsCollectorTests.ProcessNative]::Arguments($command))
        Assert-Condition 'Windows argument round trip' ($tokens.Count -eq 2 -and $tokens[1] -ceq $value)
    }
    Write-Output "NATIVE_PARSER_CHECKS=$checks PASS (no process/task mutations)"
    exit 0
}

function Invoke-Fixture([hashtable]$Options = @{}) {
    $tokens = @(Get-CollectorTokens $expected)
    $process = [pscustomobject]@{ ProcessId = 5555; Handle = [IntPtr]256; CreationFileTime = $baseTime
        OwnerSid = $expected.OwnerSid; ExecutablePath = $expected.Python }
    foreach ($key in @('CreationFileTime', 'OwnerSid', 'ExecutablePath')) {
        if ($Options.ContainsKey($key)) { $process.$key = $Options[$key] }
    }
    if ($Options.ContainsKey('Tokens')) { $tokens = $Options.Tokens }
    $task = [pscustomobject]@{ TaskName = $expected.TaskName; TaskPath = '\'
        Principal = [pscustomobject]@{ UserId = $expected.OwnerSid }
        Actions = @([pscustomobject]@{ Execute = $expected.Python; WorkingDirectory = $expected.WorkingDirectory
            Arguments = (ConvertTo-WindowsArgument $expected.Script) + ' --host 127.0.0.1 --port 8768 --storage-dir ' + (ConvertTo-WindowsArgument $expected.Storage) }) }
    if ($Options.ContainsKey('TaskPath')) { $task.TaskPath = $Options.TaskPath }
    if ($Options.ContainsKey('TaskSid')) { $task.Principal.UserId = $Options.TaskSid }
    if ($Options.ContainsKey('ActionCount')) { $task.Actions = @($task.Actions[0], $task.Actions[0]) }
    $state = @{ Task = $task; Listener = 5555; Exited = $false; Time = 0 }
    if ($Options.ContainsKey('Listener')) { $state.Listener = $Options.Listener }
    $calls = @{ Disable = 0; Terminate = 0; Uninstall = 0; Dispose = 0 }
    $boundaries = @{
        Acquire = { param($targetId)
            if ($Options.ContainsKey('Acquisition')) { return $Options.Acquisition }
            return [pscustomobject]@{ Status = 'PRESENT'; Identity = $process; Error = $null }
        }
        Tokens = { param($identity) return $tokens }
        QueryTask = { param($name, $path)
            if ($Options.QueryFailure -or ($Options.PostQueryFailure -and $calls.Uninstall -gt 0)) { throw 'Task inspection denied.' }
            return $state.Task
        }
        Listener = { param($port) return $state.Listener }
        Disable = { param($name, $path) $calls.Disable++; if ($Options.DisableFailure) { throw 'Disable denied.' } }
        Terminate = { param($identity) $calls.Terminate++; $state.Listener = 0; $state.Exited = $true }
        Exited = { param($identity) if ($Options.WaitFailure) { throw 'Wait failed.' }; return $state.Exited }
        Dispose = { param($identity) $calls.Dispose++; if ($Options.DisposeFailure) { throw 'Dispose failed.' } }
        Uninstall = { param($profile)
            $calls.Uninstall++; $state.Task = $null
            return [pscustomobject]@{ ExitCode = $(if ($Options.ManagerFailure) { 2 } else { 0 }) }
        }
        Wait = { param($seconds) $state.Time += $seconds; if ($Options.Reappearance) { $state.Task = $task } }
    }
    $result = Invoke-CollectorCleanup $expected 5555 $baseTime $boundaries 10
    return @{ Result = $result; Calls = $calls; State = $state }
}

$valid = Invoke-Fixture
Assert-Condition 'Valid cleanup' ($valid.Result.Status -eq 'PASS')
foreach ($key in @('Disable', 'Terminate', 'Uninstall', 'Dispose')) { Assert-Condition "Valid $key exactly once" ($valid.Calls[$key] -eq 1) }
Assert-Condition 'Virtual wait advanced' ($valid.State.Time -eq 10)

$rejected = @(
    @{ CreationFileTime = $baseTime + 5000000L }, @{ CreationFileTime = 0L }, @{ OwnerSid = $null },
    @{ ExecutablePath = 'C:\other\pythonw.exe' }, @{ TaskPath = '\other\' }, @{ TaskPath = $null },
    @{ TaskSid = $null }, @{ ActionCount = 2 }, @{ QueryFailure = $true }, @{ Listener = 7777 },
    @{ Acquisition = $null },
    @{ Acquisition = [pscustomobject]@{ Status = 'INSPECTION_FAILED'; Identity = $null; Error = 'Access denied.' }; Listener = 0 }
)
foreach ($case in $rejected) {
    $run = Invoke-Fixture $case
    Assert-Condition 'Rejected identity reports FAIL' ($run.Result.Status -eq 'FAIL')
    foreach ($key in @('Disable', 'Terminate', 'Uninstall')) { Assert-Condition "Rejected identity zero $key" ($run.Calls[$key] -eq 0) }
}
foreach ($case in @(@{ DisableFailure = $true }, @{ DisposeFailure = $true }, @{ ManagerFailure = $true },
    @{ PostQueryFailure = $true }, @{ Reappearance = $true }, @{ WaitFailure = $true })) {
    $run = Invoke-Fixture $case
    Assert-Condition 'Side-effect failure reports FAIL' ($run.Result.Status -eq 'FAIL')
    Assert-Condition 'Failure disposes handle once' ($run.Calls.Dispose -eq 1)
    if ($case.DisableFailure) { Assert-Condition 'Disable failure blocks termination' ($run.Calls.Terminate -eq 0 -and $run.Calls.Uninstall -eq 0) }
}
$closedPort = Invoke-Fixture @{ Listener = 0 }
Assert-Condition 'Live process without listener is terminated' ($closedPort.Result.Status -eq 'PASS' -and $closedPort.Calls.Terminate -eq 1)

$wanted = @(Get-CollectorTokens $expected)
$badTokens = @(
    ($wanted + @('--host', '127.0.0.1')), ($wanted + @('--port', '9999')),
    ($wanted + @('--status-file', 'C:\other')), @('C:\other\pythonw.exe') + $wanted[1..7]
)
foreach ($tokens in $badTokens) {
    $run = Invoke-Fixture @{ Tokens = $tokens }
    Assert-Condition 'Invalid argv rejects mutations' ($run.Result.Status -eq 'FAIL' -and $run.Calls.Disable -eq 0 -and $run.Calls.Terminate -eq 0)
}

# Exercise the actual acquisition contract. A later disappearance never erases a pin/query error.
$presentSnapshot = { return [pscustomobject]@{ ProcessId = 5555 } }
$enumerations = @{ Count = 0 }
$failed = Get-CollectorProcessAcquisition 5555 -Boundaries @{
    Enumerate = { $enumerations.Count++; return [pscustomobject]@{ ProcessId = 5555 } }
    Pin = { param($targetId) throw 'Access denied while pinning.' }
}
Assert-Condition 'Pin failure preserved' ($failed.Status -eq 'INSPECTION_FAILED' -and $failed.Error -match 'Access denied')
Assert-Condition 'No disappearance retry' ($enumerations.Count -eq 1)
$absent = Get-CollectorProcessAcquisition 5555 -Boundaries @{ Enumerate = { return @() }; Pin = { throw 'Must not pin absent PID.' } }
Assert-Condition 'Successful enumeration proves absence' ($absent.Status -eq 'CONFIRMED_EXITED')
$queryFailed = Get-CollectorProcessAcquisition 5555 -Boundaries @{ Enumerate = { throw 'Enumeration unavailable.' } }
Assert-Condition 'Enumeration failure preserved' ($queryFailed.Status -eq 'INSPECTION_FAILED')
$malformed = Get-CollectorProcessAcquisition 5555 -Boundaries @{ Enumerate = $presentSnapshot; Pin = { return $null } }
Assert-Condition 'Malformed pin rejected' ($malformed.Status -eq 'INSPECTION_FAILED')

Assert-Condition 'Pure tests never initialize native type' (-not ('LimitsCollectorTests.ProcessNative' -as [type]))
Write-Output "PURE_SAFETY_CHECKS=$checks PASS (all OS mutations mocked)"
