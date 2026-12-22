[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

$workspace = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$ledgerDir = Join-Path $workspace 'evidence\execution_ledger_20260923T181707Z'
$gitDir = Join-Path $ledgerDir 'git'

$diffStat = (& git --no-pager diff --stat) -join "`n"
$diffFiles = (& git --no-pager diff --name-only) -join "`n"

$headSha = (& git rev-parse HEAD).Trim()
$upstreamSha = try { (& git rev-parse origin/main).Trim() } catch { "" }

$ghStatus = try {
    (& gh run list --limit 5 2>&1) -join "`n"
} catch {
    $_.Exception.Message
}

$res = [ordered]@{
    timestamp = (Get-Date).ToUniversalTime().ToString("o")
    headSha = $headSha
    upstreamSha = $upstreamSha
    ghStatus = $ghStatus
    diffStat = $diffStat
    diffFiles = $diffFiles -split "`n"
}

$res | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $gitDir 'git_diff_stat.json') -Encoding utf8
Write-Output "DIFF_STAT_CAPTURED"
exit 0
