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
    upstreamBranch = ""
    ahead = 0
    behind = 0
    fetchResult = ""
    statusPorcelain = @()
    diffStat = ""
    untrackedCount = 0
    modifiedCount = 0
}

# 1. Branch and remotes
$evidence.currentBranch = (& git branch --show-current).Trim()
$evidence.remotes = @(& git remote -v)

# 2. Fetch upstream
$fetchOut = try { (& git fetch --all --prune 2>&1) -join "`n" } catch { $_.Exception.Message }
$evidence.fetchResult = $fetchOut

# 3. Status against upstream
$revParse = try { (& git rev-parse --abbrev-ref '@{u}' 2>&1).Trim() } catch { $null }
$evidence.upstreamBranch = if ($revParse) { $revParse } else { "none" }

if ($revParse -and $revParse -notmatch 'fatal') {
    $counts = (& git rev-list --left-right --count "HEAD...$revParse").Trim() -split "\s+"
    if ($counts.Count -ge 2) {
        $evidence.ahead = [int]$counts[0]
        $evidence.behind = [int]$counts[1]
    }
}

# 4. Status porcelain
$statusLines = @(& git status --porcelain)
$evidence.statusPorcelain = $statusLines
$evidence.untrackedCount = @($statusLines | Where-Object { $_ -match '^\?\?' }).Count
$evidence.modifiedCount = @($statusLines | Where-Object { $_ -match '^[ MADRCU]' }).Count

# 5. Diff stat
$diffStat = try { (& git diff --stat 2>&1) -join "`n" } catch { "" }
$evidence.diffStat = $diffStat

$jsonPath = Join-Path $gitDir 'git_inspection.json'
$evidence | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $jsonPath -Encoding utf8

Write-Output "STATUS=INSPECTED"
Write-Output "EVIDENCE=$jsonPath"
exit 0
