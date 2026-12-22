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
    originMainSha = $null
    communityMainSha = $null
    divergence = $null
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
    communityCiRunId = $null
    communityCiUrl = $null
    communityCiConclusion = $null
    status = "INIT"
    error = $null
}

# 1. Add community remote if not present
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

# 2. Fetch both remotes
$fetchOut = try { (& git fetch --all --prune 2>&1) -join "`n" } catch { $_.Exception.Message }
$evidence.fetchResult = $fetchOut

# 3. Inspect default branches and divergence
$evidence.currentBranch = (& git branch --show-current).Trim()
$originMain = try { (& git rev-parse origin/main 2>&1).Trim() } catch { $null }
$communityMain = try { (& git rev-parse community/main 2>&1).Trim() } catch { $null }
$evidence.originMainSha = $originMain
$evidence.communityMainSha = $communityMain

if ($originMain -and $communityMain) {
    $divCounts = (& git rev-list --left-right --count "origin/main...community/main").Trim() -split "\s+"
    $evidence.divergence = [ordered]@{
        originAhead = [int]$divCounts[0]
        communityAhead = [int]$divCounts[1]
    }
}

# 4. Classify working tree untracked and modified files
$statusLines = @(& git status --porcelain)
$untracked = @($statusLines | Where-Object { $_ -match '^\?\?' } | ForEach-Object { $_.Substring(3).Trim() })
$modified = @($statusLines | Where-Object { $_ -match '^[ MADRCU]' } | ForEach-Object { $_.Substring(3).Trim() })
$evidence.untrackedFiles = $untracked
$evidence.modifiedFiles = $modified

# Save initial inspection snapshot
$evidence | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $gitDir 'community_sync_evidence.json') -Encoding utf8

Write-Output "COMMUNITY_REMOTE_CONFIGURED"
Write-Output "ORIGIN_MAIN=$originMain"
Write-Output "COMMUNITY_MAIN=$communityMain"
Write-Output "STATUS=INSPECTED"
