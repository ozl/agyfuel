[CmdletBinding()]
param([switch]$HelperOnly, [switch]$PreflightOnly, [int]$Port = 8768,
    [string]$PackagePath = '', [string]$EvidenceDir = 'evidence', [int]$RepetitionIntervalSeconds = 0)

function Invoke-HiddenManagerCommand {
    param([string]$ScriptPath, [string]$Action, [int]$TargetPort, [string]$TargetTaskName,
        [string]$TargetStorageDir, [int]$TimeoutSeconds = 30)
    $arguments = @('-NoProfile', '-NonInteractive', '-File', $ScriptPath, '-Action', $Action,
        '-Port', [string]$TargetPort, '-TaskName', $TargetTaskName, '-StorageDir', $TargetStorageDir)
    $start = New-Object System.Diagnostics.ProcessStartInfo
    $start.FileName = Join-Path $env:SystemRoot 'System32\WindowsPowerShell\v1.0\powershell.exe'
    $start.Arguments = ($arguments | ForEach-Object { ConvertTo-WindowsArgument $_ }) -join ' '
    $start.UseShellExecute = $false; $start.CreateNoWindow = $true
    $start.RedirectStandardOutput = $true; $start.RedirectStandardError = $true
    $child = [Diagnostics.Process]::Start($start)
    try {
        $null = $child.Handle # Retain the owned child's process handle before waiting.
        $output = $child.StandardOutput.ReadToEndAsync(); $errorOutput = $child.StandardError.ReadToEndAsync()
        if (-not $child.WaitForExit($TimeoutSeconds * 1000)) {
            $child.Kill()
            if (-not $child.WaitForExit(5000)) { throw 'Owned manager child could not be reaped.' }
            throw 'Owned manager child timed out.'
        }
        [Threading.Tasks.Task]::WaitAll(@($output, $errorOutput))
        if ($child.ExitCode -ne 0) { throw "Packaged manager failed with exit code $($child.ExitCode)." }
        return [pscustomobject]@{ ExitCode = $child.ExitCode; StandardOutput = $output.Result; StandardError = $errorOutput.Result }
    } finally { $child.Dispose() }
}

function Get-TaskRepetitionIntervalSeconds($Task) {
    $intervals = @($Task.Triggers | Where-Object { $_.Repetition -and $_.Repetition.Interval } |
        ForEach-Object { [Xml.XmlConvert]::ToTimeSpan($_.Repetition.Interval).TotalSeconds })
    if ($intervals.Count -ne 1 -or $intervals[0] -le 0 -or $intervals[0] -gt 300) { throw 'Invalid registered repetition interval.' }
    return [int]$intervals[0]
}

function Test-CollectorReadiness([int]$TargetPort, [string]$Storage, $Identity) {
    # Lock/listener identity only; this does not claim authenticated quota synchronization.
    $lock = Get-Content -LiteralPath (Join-Path $Storage 'collector.lock') -Raw -ErrorAction Stop | ConvertFrom-Json
    return ($lock.pid -eq $Identity.ProcessId -and $lock.owner_nonce -and (Get-CollectorListenerId $TargetPort) -eq $Identity.ProcessId)
}

function Invoke-OptionAAcceptance {
    $ErrorActionPreference = 'Stop'
    if ($Port -eq 8765 -or $Port -lt 1024 -or $Port -gt 65535) { throw 'An isolated port is required.' }
    $workspace = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
    if (-not $PackagePath) { $PackagePath = Join-Path $workspace 'build\artifacts_staging\antigravity-limits-collector-windows-v1.0.zip' }
    $testId = [Guid]::NewGuid().ToString('N'); $testRoot = Join-Path ([IO.Path]::GetTempPath()) "ag_opt_a_$testId"
    $collector = Join-Path $testRoot 'package\collector'; $ownerSid = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
    $expected = [pscustomobject]@{ TaskName = "AntigravityLimitsCollector_Test_$testId"; TaskPath = '\'; OwnerSid = $ownerSid; Port = $Port
        Python = Join-Path $collector 'runtime\pythonw.exe'; Script = Join-Path $collector 'antigravity_collector.py'
        Storage = Join-Path $testRoot 'storage'; WorkingDirectory = $collector }
    Assert-ExpectedIdentity $expected
    $manager = Join-Path $collector 'ManageWindowsCollectorTask.ps1'
    $result = [ordered]@{ harnessVersion = '2.0.0'; testId = $testId; publicationStatus = 'HELD'; preflightResult = 'PENDING'
        step1_packageExtraction = 'NOT_RUN'; step2_installAndInitialRun = 'NOT_RUN'; step3_healthyIntervals = 'NOT_RUN'
        step4_inducedTermination = 'NOT_RUN'; step5_automaticRecovery = 'NOT_RUN'; step6_conflictingPortCheck = 'NOT_RUN'
        step7_cleanUninstall = 'NOT_RUN'; step8_operatorPreservation = 'NOT_RUN'; firstFailure = $null; cleanupErrors = @()
        taskAssociation = 'NOT_VERIFIED'; authenticatedQuotaSync = 'NOT_VERIFIED'; details = [ordered]@{} }
    $operatorIdentity = $null; $initialIdentity = $null; $recoveredIdentity = $null; $taskInterval = 0
    try {
        if (-not (Test-Path -LiteralPath $PackagePath -PathType Leaf)) { throw 'Package is missing.' }
        if (Get-CollectorListenerId $Port) { throw 'Test port is occupied.' }
        if (Get-ExactCollectorTask $expected.TaskName) { throw 'Test task already exists.' }
        $operatorId = Get-CollectorListenerId 8765
        if (-not $operatorId) { throw 'Operator baseline listener is missing.' }
        $operatorAcquisition = Get-CollectorProcessAcquisition $operatorId -QueryOnly
        if ($operatorAcquisition.Status -ne 'PRESENT') { throw 'Operator identity is unavailable.' }
        $operatorIdentity = $operatorAcquisition.Identity
        if ($operatorIdentity.OwnerSid -ne $ownerSid -or $operatorIdentity.CommandLine -notmatch 'antigravity_collector\.py') { throw 'Operator owner/script is unverified.' }
        Add-Type -AssemblyName System.IO.Compression.FileSystem -ErrorAction Stop
        $zip = [IO.Compression.ZipFile]::OpenRead($PackagePath)
        try {
            foreach ($entryName in @('collector/ManageWindowsCollectorTask.ps1', 'collector/antigravity_collector.py', 'collector/package_manifest.json', 'collector/runtime/pythonw.exe')) {
                if (@($zip.Entries | Where-Object { $_.FullName -ceq $entryName }).Count -ne 1) { throw 'Package inventory is incomplete or ambiguous.' }
            }
            $prefix = [IO.Path]::GetFullPath((Join-Path $testRoot 'package')) + '\'
            foreach ($entry in $zip.Entries) {
                $destination = [IO.Path]::GetFullPath((Join-Path $prefix $entry.FullName))
                if (-not $destination.StartsWith($prefix, [StringComparison]::OrdinalIgnoreCase)) { throw 'Package entry escapes extraction root.' }
            }
        } finally { $zip.Dispose() }
        $result.preflightResult = 'PASS'
        if (-not $PreflightOnly) {
            New-Item -ItemType Directory -Path $expected.Storage -Force | Out-Null
            Expand-Archive -LiteralPath $PackagePath -DestinationPath (Join-Path $testRoot 'package')
            $result.step1_packageExtraction = 'PASS'
            Invoke-HiddenManagerCommand $manager Install $Port $expected.TaskName $expected.Storage | Out-Null
            $task = Get-ExactCollectorTask $expected.TaskName
            Assert-CollectorTaskIdentity $task $expected
            $taskInterval = Get-TaskRepetitionIntervalSeconds $task
            if ($RepetitionIntervalSeconds -gt 0 -and $RepetitionIntervalSeconds -ne $taskInterval) { throw 'Interval override disagrees with task.' }
            $launch = [Diagnostics.Stopwatch]::StartNew(); $initialId = 0
            while ($launch.Elapsed.TotalSeconds -lt 30) {
                $initialId = Get-CollectorListenerId $Port
                if ($initialId) { break }; Start-Sleep -Milliseconds 500
            }
            if (-not $initialId) { throw 'Initial launch timed out.' }
            $acquisition = Get-CollectorProcessAcquisition $initialId
            if ($acquisition.Status -ne 'PRESENT') { throw 'Initial process inspection failed.' }
            $initialIdentity = $acquisition.Identity
            Assert-CollectorProcessIdentity $initialIdentity (Get-CollectorNativeTokens $initialIdentity) $expected $initialIdentity.CreationFileTime
            if (-not (Test-CollectorReadiness $Port $expected.Storage $initialIdentity)) { throw 'Initial lock/listener identity mismatch.' }
            $result.step2_installAndInitialRun = 'PASS'
            $healthy = [Diagnostics.Stopwatch]::StartNew()
            while ($healthy.Elapsed.TotalSeconds -lt ($taskInterval * 2 + 5)) {
                if ([LimitsCollectorTests.ProcessNative]::Exited($initialIdentity.Handle, 0) -or (Get-CollectorListenerId $Port) -ne $initialId) { throw 'Healthy process/listener changed.' }
                Start-Sleep -Seconds 5
            }
            $result.step3_healthyIntervals = 'PASS'
            Assert-CollectorProcessIdentity $initialIdentity (Get-CollectorNativeTokens $initialIdentity) $expected $initialIdentity.CreationFileTime
            [LimitsCollectorTests.ProcessNative]::TerminateAndWait($initialIdentity.Handle)
            $result.step4_inducedTermination = 'PASS'
            $recovery = [Diagnostics.Stopwatch]::StartNew()
            while ($recovery.Elapsed.TotalSeconds -lt ($taskInterval + 30)) {
                Start-Sleep -Seconds 2; $candidateId = Get-CollectorListenerId $Port
                if (-not $candidateId) { continue }
                $candidate = Get-CollectorProcessAcquisition $candidateId
                if ($candidate.Status -ne 'PRESENT') { throw 'Recovery inspection failed.' }
                $candidateIdentity = $candidate.Identity
                try {
                    Assert-CollectorProcessIdentity $candidateIdentity (Get-CollectorNativeTokens $candidateIdentity) $expected $candidateIdentity.CreationFileTime
                    if ($candidateIdentity.CreationFileTime -eq $initialIdentity.CreationFileTime) { throw 'Original process is still present.' }
                    if (Test-CollectorReadiness $Port $expected.Storage $candidateIdentity) { $recoveredIdentity = $candidateIdentity; break }
                } finally { if ($candidateIdentity -ne $recoveredIdentity) { [LimitsCollectorTests.ProcessNative]::Close($candidateIdentity.Handle) } }
            }
            if (-not $recoveredIdentity) { throw 'Automatic recovery was not observed.' }
            $result.step5_automaticRecovery = 'PASS'
            $result.details['initialProcess'] = @{ pid = $initialId; creationFileTime = $initialIdentity.CreationFileTime }
            $result.details['recoveredProcess'] = @{ pid = $recoveredIdentity.ProcessId; creationFileTime = $recoveredIdentity.CreationFileTime }
        }
    } catch { $result.firstFailure = $_.Exception.Message; if ($result.preflightResult -ne 'PASS') { $result.preflightResult = 'FAIL' } }
    finally {
        if (-not $PreflightOnly -and $result.step1_packageExtraction -eq 'PASS') {
            $target = if ($recoveredIdentity) { $recoveredIdentity } else { $initialIdentity }
            if ($target -and $taskInterval -gt 0) {
                $boundaries = @{
                    Acquire = { param($targetId) Get-CollectorProcessAcquisition $targetId }
                    Tokens = { param($identity) Get-CollectorNativeTokens $identity }
                    QueryTask = { param($name, $path) Get-ExactCollectorTask $name $path }
                    Listener = { param($targetPort) Get-CollectorListenerId $targetPort }
                    Disable = { param($name, $path) Disable-ScheduledTask -TaskName $name -TaskPath $path -ErrorAction Stop }
                    Terminate = { param($identity) [LimitsCollectorTests.ProcessNative]::TerminateAndWait($identity.Handle) }
                    Exited = { param($identity) [LimitsCollectorTests.ProcessNative]::Exited($identity.Handle, 0) }
                    Dispose = { param($identity) [LimitsCollectorTests.ProcessNative]::Close($identity.Handle) }
                    Uninstall = { param($profile) Invoke-HiddenManagerCommand $manager Uninstall $profile.Port $profile.TaskName $profile.Storage }
                    Wait = { param($seconds) Start-Sleep -Seconds $seconds }
                }
                $cleanup = Invoke-CollectorCleanup $expected $target.ProcessId $target.CreationFileTime $boundaries ($taskInterval * 2 + 5)
                $result.step7_cleanUninstall = $cleanup.Status; $result.cleanupErrors += $cleanup.Errors
            } else { $result.step7_cleanUninstall = 'FAIL'; $result.cleanupErrors += 'Captured identity or interval missing; cleanup requires review.' }
        }
        try {
            if (-not $operatorIdentity -or [LimitsCollectorTests.ProcessNative]::Exited($operatorIdentity.Handle, 0) -or (Get-CollectorListenerId 8765) -ne $operatorIdentity.ProcessId) { throw 'Operator baseline changed or is unavailable.' }
            $result.step8_operatorPreservation = 'PASS'
        } catch { $result.step8_operatorPreservation = 'FAIL'; $result.cleanupErrors += $_.Exception.Message }
        foreach ($identity in @($initialIdentity, $recoveredIdentity, $operatorIdentity)) {
            if ($identity) {
                try { [LimitsCollectorTests.ProcessNative]::Close($identity.Handle) }
                catch { $result.cleanupErrors += $_.Exception.Message }
            }
        }
    }
    if (-not $PreflightOnly) {
        $evidenceRoot = [IO.Path]::GetFullPath((Join-Path $workspace $EvidenceDir))
        if (-not $evidenceRoot.StartsWith($workspace + '\', [StringComparison]::OrdinalIgnoreCase)) { throw 'Evidence path escapes workspace.' }
        New-Item -ItemType Directory -Path $evidenceRoot -Force | Out-Null
        $result | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $evidenceRoot "option_a_results_$testId.json")
    }
    return [pscustomobject]$result
}

if ($MyInvocation.InvocationName -ne '.' -and -not $HelperOnly) {
    Import-Module (Join-Path $PSScriptRoot 'CollectorHarnessSafety.psm1') -Force -ErrorAction Stop
    $acceptance = Invoke-OptionAAcceptance
    $acceptance | ConvertTo-Json -Depth 8
    if ($acceptance.firstFailure -or $acceptance.cleanupErrors.Count -gt 0) { exit 1 }
}
