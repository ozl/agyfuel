# Pure helper tests. Never inspect or mutate real scheduled tasks.
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot '../ManageWindowsCollectorTask.ps1') -Action None
$script:checks = 0
function Check($condition, $message) {
    if (-not $condition) { throw $message }
    $script:checks++
}
function Get-ScheduledTask { param($ErrorAction) if ($script:queryError) { throw 'Inspection denied' }; return $script:tasks }
function Start-ScheduledTask { throw 'Unexpected OS mutation' }
function Stop-ScheduledTask { throw 'Unexpected OS mutation' }
function Register-ScheduledTask { throw 'Unexpected OS mutation' }
function Unregister-ScheduledTask { throw 'Unexpected OS mutation' }
$script:queryError = $false
$script:tasks = @()
Check ($null -eq (Get-ExactScheduledTask 'Test')) 'Successful absence failed'
$script:tasks = @([pscustomobject]@{ TaskName = 'Test'; TaskPath = '\Other\' })
Check ($null -eq (Get-ExactScheduledTask 'Test')) 'Non-root task accepted'
$script:tasks = @([pscustomobject]@{ TaskName = 'Test'; TaskPath = '\' })
Check ((Get-ExactScheduledTask 'test').TaskPath -ceq '\') 'Root identity failed'
$script:queryError = $true
$rejected = $false
try { Get-ExactScheduledTask 'Test' | Out-Null } catch { $rejected = $true }
Check $rejected 'Query failure was treated as absence'
$script:queryError = $false
$script:tasks = @($script:tasks[0], $script:tasks[0])
$rejected = $false
try { Get-ExactScheduledTask 'Test' | Out-Null } catch { $rejected = $true }
Check $rejected 'Ambiguous task accepted'
$python = 'C:\Isolated\pythonw.exe'
$pythonScript = 'C:\Isolated\collector.py'
$storage = 'C:\Isolated storage\'
$mockExec = [pscustomobject]@{
    Execute = $python; WorkingDirectory = 'C:\Isolated'
    Arguments = (ConvertTo-TaskArgument $pythonScript) + ' --host 127.0.0.1 --port 8768 --storage-dir ' + (ConvertTo-TaskArgument $storage)
}
$task = [pscustomobject]@{ TaskPath = '\'; Actions = @($mockExec); Principal = [pscustomobject]@{ UserId = 'S-1-5-21-123' } }
Check (Test-ExpectedTaskAction $task $python $pythonScript 8768 'C:\Isolated' $storage) 'Canonical action rejected'
$originalArgs = $mockExec.Arguments
$mockExec.Arguments = $originalArgs.Replace('--host', '--HOST')
Check (-not (Test-ExpectedTaskAction $task $python $pythonScript 8768 'C:\Isolated' $storage)) 'Invalid flag casing accepted'
$mockExec.Arguments = $originalArgs + ' --status-file C:\unexpected'
Check (-not (Test-ExpectedTaskAction $task $python $pythonScript 8768 'C:\Isolated' $storage)) 'Unexpected option accepted'
$mockExec.Arguments = $originalArgs
$mockExec.WorkingDirectory = $null
Check (-not (Test-ExpectedTaskAction $task $python $pythonScript 8768 'C:\Isolated' $storage)) 'Missing directory accepted'
$mockExec.WorkingDirectory = 'C:\Isolated'
$task.TaskPath = '\Other\'
Check (-not (Test-ExpectedTaskAction $task $python $pythonScript 8768 'C:\Isolated' $storage)) 'Wrong TaskPath accepted'
$task.TaskPath = '\'
Check (Test-TaskOwnership $task 'S-1-5-21-123') 'Exact SID rejected'
Check (-not (Test-TaskOwnership $task 'S-1-5-21-999')) 'Foreign SID accepted'
$task.Principal.UserId = $null
Check (-not (Test-TaskOwnership $task 'S-1-5-21-123')) 'Missing SID accepted'
$report = New-CollectorStatusReport -TaskName Test -TaskExists $true -TaskState Running -ActionValid $true -OwnerValid $true -SettingsValid $true -Port 8768 -PortListening $true -VerifiedOwner $true -VerifiedPid 1234
Check ($report.SupervisorAssociation -ceq 'NOT_VERIFIED') 'Heuristic provenance declared verified'
Write-Output "TASK_MANAGER_SAFETY_CHECKS=$script:checks PASS (all task queries mocked)"
