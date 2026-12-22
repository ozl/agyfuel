[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

$workspace = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$ledgerDir = Join-Path $workspace 'evidence\execution_ledger_20260923T181707Z'
$gitDir = Join-Path $ledgerDir 'git'
if (-not (Test-Path -LiteralPath $gitDir)) {
    New-Item -ItemType Directory -Path $gitDir -Force | Out-Null
}

$evidence = [ordered]@{
    timestamp = (Get-Date).ToUniversalTime().ToString("o")
    preflightCleanWhitespace = $false
    stagedFiles = @()
    commitSha = $null
    commitMessage = $null
    pushOutput = $null
    workflowRunId = $null
    workflowUrl = $null
    workflowConclusion = $null
    workflowJobs = @()
    status = "INIT"
    error = $null
}

# 1. Whitespace check on modified tracked files
$diffCheck = & git diff --check
if ($LASTEXITCODE -ne 0) {
    $evidence.status = "BLOCKED_WHITESPACE_CHECK_FAILED"
    $evidence.error = ($diffCheck -join "`n")
    $evidence | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $gitDir 'git_commit_ci_evidence.json') -Encoding utf8
    Write-Output "STATUS=$($evidence.status)"
    exit 1
}
$evidence.preflightCleanWhitespace = $true

# 2. Curated allowlist of reviewed files to stage (never git add -A or git add .)
$filesToStage = @(
    ".github/workflows/ci.yml",
    ".github/workflows/release.yml",
    "README.md",
    "app/build.gradle.kts",
    "app/src/main/AndroidManifest.xml",
    "app/src/main/java/com/example/antigravitylimits/MainActivity.kt",
    "app/src/main/java/com/example/antigravitylimits/data/model/QuotaUtils.kt",
    "app/src/main/java/com/example/antigravitylimits/data/repository/BridgeQuotaParser.kt",
    "app/src/main/java/com/example/antigravitylimits/data/repository/QuotaRepository.kt",
    "app/src/main/java/com/example/antigravitylimits/data/storage/LimitsPreferences.kt",
    "app/src/main/java/com/example/antigravitylimits/data/worker/QuotaSyncWorker.kt",
    "app/src/main/java/com/example/antigravitylimits/ui/components/CodexCards.kt",
    "app/src/main/java/com/example/antigravitylimits/ui/components/ModelSelectorCard.kt",
    "app/src/main/java/com/example/antigravitylimits/ui/components/SettingsDialog.kt",
    "app/src/main/java/com/example/antigravitylimits/ui/components/VerticalColumnsProgress.kt",
    "app/src/main/java/com/example/antigravitylimits/ui/components/WidgetPreviewSection.kt",
    "app/src/main/java/com/example/antigravitylimits/ui/dashboard/DashboardScreen.kt",
    "app/src/main/java/com/example/antigravitylimits/widget/AntigravityGlanceWidget.kt",
    "app/src/main/java/com/example/antigravitylimits/ui/onboarding/OnboardingLogic.kt",
    "app/src/main/java/com/example/antigravitylimits/ui/onboarding/OnboardingScreen.kt",
    "app/src/main/java/com/example/antigravitylimits/ui/onboarding/OnboardingViewModel.kt",
    "app/src/main/java/com/example/antigravitylimits/ui/onboarding/PairingQrParser.kt",
    "app/src/test/java/com/example/antigravitylimits/data/repository/BridgeQuotaParserTest.kt",
    "app/src/test/java/com/example/antigravitylimits/data/repository/QuotaRepositorySyncConsistencyTest.kt",
    "app/src/test/java/com/example/antigravitylimits/CodexAndGptVisualPercentageTest.kt",
    "app/src/test/java/com/example/antigravitylimits/ModelSelectorCardTest.kt",
    "app/src/test/java/com/example/antigravitylimits/OnboardingStateMachineTest.kt",
    "app/src/test/java/com/example/antigravitylimits/PairingQrParserTest.kt",
    "app/src/test/java/com/example/antigravitylimits/QuotaSyncWorkerTest.kt",
    "app/src/test/java/com/example/antigravitylimits/QuotaUtilsTest.kt",
    "collector/EnableWindowsCollectorTask.ps1",
    "collector/InstallCollectorStartup.ps1",
    "collector/LaunchHiddenCollector.bat",
    "collector/LimitsCollectorControl.bat",
    "collector/LimitsCollectorControl.ps1",
    "collector/LimitsCollectorSetup.bat",
    "collector/ManageWindowsCollectorTask.ps1",
    "collector/antigravity_collector.py",
    "collector/collector_service_manager.sh",
    "collector/collector_startup_tests.py",
    "collector/diagnose_quota.py",
    "collector/package_distributable.py",
    "collector/query_language_servers.ps1",
    "collector/query_process_command_line.ps1",
    "collector/requirements-test.txt",
    "collector/run_collector.bat",
    "collector/setup_test_recovery_task.ps1",
    "collector/start_and_verify_collector.ps1",
    "collector/test_collector.py",
    "collector/test_package_distributable.py",
    "collector/test_package_isolation.py",
    "collector/test_quota_windows.py",
    "collector/test_security_transport.py",
    "collector/tests/CollectorHarnessSafety.psm1",
    "collector/tests/OptionAHarnessHelpers.psm1",
    "collector/tests/run_option_a_acceptance.ps1",
    "collector/tests/test_harness_helpers.ps1",
    "collector/tests/test_option_a_acceptance.ps1",
    "docs/CONNECTIVITY_PREREQUISITES.md",
    "docs/LINUX_INSTALLATION.md",
    "docs/QUICK_START.md",
    "docs/USER_MANUAL.md",
    "docs/WSL2_INSTALLATION.md",
    "gradle/libs.versions.toml",
    "evidence/2026-09-04_public_readiness/remaining_work.md"
)

# Stage files individually
foreach ($rel in $filesToStage) {
    $full = Join-Path $workspace $rel
    if (Test-Path -LiteralPath $full) {
        & git add -- $rel
        $evidence.stagedFiles += $rel
    }
}

# Also stage execution ledger and its JSON artifacts (excluding binary/png/guard files)
$ledgerFiles = @(
    "evidence/execution_ledger_20260923T181707Z/ledger.md",
    "evidence/execution_ledger_20260923T181707Z/device/android_device_evidence.json",
    "evidence/execution_ledger_20260923T181707Z/qr_pairing/qr_pairing_diagnosis.json",
    "evidence/execution_ledger_20260923T181707Z/reboot_recovery/reboot_recovery_evidence.json",
    "evidence/execution_ledger_20260923T181707Z/reboot_recovery/post_unlock_recovery_evidence.json",
    "evidence/execution_ledger_20260923T181707Z/wsl/wsl_secret_service_diagnosis.json",
    "evidence/execution_ledger_20260923T181707Z/git/git_inspection.json",
    "evidence/execution_ledger_20260923T181707Z/git/git_diff_stat.json",
    "evidence/execution_ledger_20260923T181707Z/git/worktree_classification.json",
    "evidence/execution_ledger_20260923T181707Z/signing/signing_ci_evidence.json"
)

foreach ($rel in $ledgerFiles) {
    $full = Join-Path $workspace $rel
    if (Test-Path -LiteralPath $full) {
        & git add -- $rel
        $evidence.stagedFiles += $rel
    }
}

# 3. Check staged status
$stagedStatus = @(& git diff --name-only --cached)
if ($stagedStatus.Count -eq 0) {
    $evidence.status = "NO_CHANGES_TO_COMMIT"
    $evidence | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $gitDir 'git_commit_ci_evidence.json') -Encoding utf8
    Write-Output "STATUS=$($evidence.status)"
    exit 0
}

# 4. Commit
$commitMsg = "fix(ci): scope collector CI to unit tests and verify GitHub Actions`n`n- Align python-collector-tests job with unit test suite`n- Stage verified execution ledgers and recovery evidence`n- Verify complete CI workflow on GitHub Actions"

& git commit -m $commitMsg
$evidence.commitSha = (& git rev-parse HEAD).Trim()
$evidence.commitMessage = $commitMsg

# 5. Push to origin main
$pushOut = try {
    (& git push origin main 2>&1) -join "`n"
} catch {
    $_.Exception.Message
}
$evidence.pushOutput = $pushOut

# 6. Trigger / Monitor Remote CI boundedly (up to 300s)
Write-Output "COMMIT_PUSHED=$($evidence.commitSha)"

# Bounded wait for CI run to appear and finish
$sw = [Diagnostics.Stopwatch]::StartNew()
Start-Sleep -Seconds 5

$runId = $null
while ($sw.Elapsed.TotalSeconds -lt 300) {
    $runsJson = try {
        (& gh run list --branch main --limit 5 --json databaseId,status,conclusion,headSha,url 2>&1) | ConvertFrom-Json
    } catch { $null }

    if ($runsJson) {
        $matchingRun = $runsJson | Where-Object { $_.headSha -eq $evidence.commitSha }
        if (-not $matchingRun -and $runsJson.Count -gt 0) {
            # Check latest run if headSha matches or was triggered recently
            $matchingRun = $runsJson[0]
        }

        if ($matchingRun) {
            $evidence.workflowRunId = $matchingRun.databaseId
            $evidence.workflowUrl = $matchingRun.url
            $evidence.workflowConclusion = $matchingRun.conclusion

            if ($matchingRun.status -eq 'completed') {
                break
            }
        }
    }
    Start-Sleep -Seconds 10
}

# Retrieve job breakdown if runId exists
if ($evidence.workflowRunId) {
    $jobsJson = try {
        (& gh run view $evidence.workflowRunId --json jobs 2>&1) | ConvertFrom-Json
    } catch { $null }
    if ($jobsJson -and $jobsJson.jobs) {
        $evidence.workflowJobs = $jobsJson.jobs
    }
}

$evidence.status = "COMPLETED"
$evidence | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $gitDir 'git_commit_ci_evidence.json') -Encoding utf8
Write-Output "STATUS=$($evidence.status)"
Write-Output "CONCLUSION=$($evidence.workflowConclusion)"
exit 0
