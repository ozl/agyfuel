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
    currentBranch = ""
    remotes = @()
    communityAdded = $false
    fetchResult = ""
    originMainBefore = $null
    communityMainBefore = $null
    divergenceBefore = $null
    untrackedFiles = @()
    modifiedFiles = @()
    privacyScanPassed = $false
    stagedFiles = @()
    commitSha = $null
    commitMessage = $null
    pushOriginOutput = $null
    pushCommunityOutput = $null
    originCiRunId = $null
    originCiUrl = $null
    originCiConclusion = $null
    originCiJobs = @()
    communityCiRunId = $null
    communityCiUrl = $null
    communityCiConclusion = $null
    communityCiJobs = @()
    status = "INIT"
    error = $null
}

# 1. Remotes & Fetch
$remotes = & git remote -v
$evidence.remotes = @($remotes)
$hasCommunity = $remotes | Where-Object { $_ -match '^community\s' }
if (-not $hasCommunity) {
    & git remote add community "https://github.com/ozl/android-limits-widget-community.git"
    $evidence.communityAdded = $true
} else {
    $evidence.communityAdded = $false
}
$evidence.remotes = @(& git remote -v)

$fetchOut = try { (& git fetch --all --prune 2>&1) -join "`n" } catch { $_.Exception.Message }
$evidence.fetchResult = $fetchOut

# 2. Inspect default branches & divergence
$evidence.currentBranch = (& git branch --show-current).Trim()
$evidence.originMainBefore = try { (& git rev-parse origin/main 2>&1).Trim() } catch { $null }
$evidence.communityMainBefore = try { (& git rev-parse community/main 2>&1).Trim() } catch { $null }

if ($evidence.originMainBefore -and $evidence.communityMainBefore) {
    $divCounts = (& git rev-list --left-right --count "origin/main...community/main").Trim() -split "\s+"
    $evidence.divergenceBefore = [ordered]@{
        originAhead = [int]$divCounts[0]
        communityAhead = [int]$divCounts[1]
    }
}

# 3. Classify working tree
$statusLines = @(& git status --porcelain)
$evidence.untrackedFiles = @($statusLines | Where-Object { $_ -match '^\?\?' } | ForEach-Object { $_.Substring(3).Trim() })
$evidence.modifiedFiles = @($statusLines | Where-Object { $_ -match '^[ MADRCU]' } | ForEach-Object { $_.Substring(3).Trim() })

# 4. Mandatory Privacy & Secret Scan
$checkPrivacyScript = Join-Path $workspace 'tools\check_privacy.py'
$privacyOutput = & python $checkPrivacyScript 2>&1
if ($LASTEXITCODE -ne 0) {
    $evidence.status = "BLOCKED_PRIVACY_SCAN_FAILED"
    $evidence.error = ($privacyOutput -join "`n")
    $evidence | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $gitDir 'community_sync_evidence.json') -Encoding utf8
    Write-Output "STATUS=$($evidence.status)"
    exit 1
}
$evidence.privacyScanPassed = $true

# 5. Curated allowlist staging (never git add -A or git add .)
$filesToStage = @(
    "app/src/test/java/com/example/antigravitylimits/DiagnosticExporterTest.kt",
    "collector/test_collector.py",
    "collector/test_package_distributable.py",
    "collector/tests/CollectorProcessNative.cs",
    "collector/tests/test_service_manager.sh",
    "collector/tests/test_task_manager_safety.ps1"
)

foreach ($rel in $filesToStage) {
    $full = Join-Path $workspace $rel
    if (Test-Path -LiteralPath $full) {
        & git add -- $rel
        $evidence.stagedFiles += $rel
    }
}

$stagedStatus = @(& git diff --name-only --cached)
if ($stagedStatus.Count -gt 0) {
    $commitMsg = "fix(tests): sanitize mock secret fixtures and make packager test path relative`n`n- Sanitize mock secret strings in test_collector.py and DiagnosticExporterTest.kt`n- Make COLLECTOR_DIR relative to test file in test_package_distributable.py`n- Track native test helper sources for collector test suite"
    & git commit -m $commitMsg
    $evidence.commitSha = (& git rev-parse HEAD).Trim()
    $evidence.commitMessage = $commitMsg
} else {
    $evidence.commitSha = (& git rev-parse HEAD).Trim()
    $evidence.commitMessage = "HEAD up to date"
}

# 6. Push to origin/main
$pushOrigin = try { (& git push origin main 2>&1) -join "`n" } catch { $_.Exception.Message }
$evidence.pushOriginOutput = $pushOrigin

# 7. Push to community/main
$pushCommunity = try { (& git push community main:main 2>&1) -join "`n" } catch { $_.Exception.Message }
$evidence.pushCommunityOutput = $pushCommunity

# 8. Trigger/Monitor CI on both repositories boundedly (up to 300s)
Write-Output "PUSH_COMPLETE. Monitoring CI on origin and community..."
$sw = [Diagnostics.Stopwatch]::StartNew()
Start-Sleep -Seconds 5

while ($sw.Elapsed.TotalSeconds -lt 300) {
    # Check origin
    if (-not $evidence.originCiRunId -or $evidence.originCiConclusion -eq $null) {
        $runsOrigin = try { (& gh run list --repo ozl/android-limits-widget --branch main --limit 5 --json databaseId,status,conclusion,headSha,url 2>&1) | ConvertFrom-Json } catch { $null }
        if ($runsOrigin) {
            $mOrigin = $runsOrigin | Where-Object { $_.headSha -eq $evidence.commitSha }
            if ($mOrigin) {
                $evidence.originCiRunId = $mOrigin.databaseId
                $evidence.originCiUrl = $mOrigin.url
                $evidence.originCiConclusion = $mOrigin.conclusion
            }
        }
    }

    # Check community
    if (-not $evidence.communityCiRunId -or $evidence.communityCiConclusion -eq $null) {
        $runsComm = try { (& gh run list --repo ozl/android-limits-widget-community --branch main --limit 5 --json databaseId,status,conclusion,headSha,url 2>&1) | ConvertFrom-Json } catch { $null }
        if ($runsComm) {
            $mComm = $runsComm | Where-Object { $_.headSha -eq $evidence.commitSha }
            if ($mComm) {
                $evidence.communityCiRunId = $mComm.databaseId
                $evidence.communityCiUrl = $mComm.url
                $evidence.communityCiConclusion = $mComm.conclusion
            }
        }
    }

    if ($evidence.originCiConclusion -and $evidence.communityCiConclusion) {
        break
    }
    Start-Sleep -Seconds 10
}

# Fetch jobs details
if ($evidence.originCiRunId) {
    $jobsO = try { (& gh run view $evidence.originCiRunId --repo ozl/android-limits-widget --json jobs 2>&1) | ConvertFrom-Json } catch { $null }
    if ($jobsO -and $jobsO.jobs) { $evidence.originCiJobs = $jobsO.jobs }
}
if ($evidence.communityCiRunId) {
    $jobsC = try { (& gh run view $evidence.communityCiRunId --repo ozl/android-limits-widget-community --json jobs 2>&1) | ConvertFrom-Json } catch { $null }
    if ($jobsC -and $jobsC.jobs) { $evidence.communityCiJobs = $jobsC.jobs }
}

$evidence.status = "COMPLETED"
$evidence | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $gitDir 'community_sync_evidence.json') -Encoding utf8
Write-Output "STATUS=$($evidence.status)"
Write-Output "ORIGIN_CONCLUSION=$($evidence.originCiConclusion)"
Write-Output "COMMUNITY_CONCLUSION=$($evidence.communityCiConclusion)"
