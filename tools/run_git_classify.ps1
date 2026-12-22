[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

$workspace = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$ledgerDir = Join-Path $workspace 'evidence\execution_ledger_20260923T181707Z'
$gitDir = Join-Path $ledgerDir 'git'

$statusLines = @(& git status --porcelain)

$classification = [ordered]@{
    timestamp = (Get-Date).ToUniversalTime().ToString("o")
    reviewedReleaseWork = @()
    historicalEvidence = @()
    generatedArtifacts = @()
    unrelatedOrExcluded = @()
}

foreach ($line in $statusLines) {
    if ([string]::IsNullOrWhiteSpace($line)) { continue }
    $code = $line.Substring(0, 2)
    $path = $line.Substring(3).Trim()

    if ($path -match '^evidence/' -or $path -match '^test_reports/') {
        $classification.historicalEvidence += $path
    } elseif ($path -match '^build/' -or $path -match '\.apk$' -or $path -match '\.zip$') {
        $classification.generatedArtifacts += $path
    } elseif ($path -match '^tools/' -or $path -match 'GEMINI\.md' -or $path -match 'AGY_' -or $path -match 'reconcile_inventory' -or $path -match 'simulate_failure' -or $path -match 'verify_collector_temp') {
        $classification.unrelatedOrExcluded += $path
    } else {
        $classification.reviewedReleaseWork += $path
    }
}

$classification | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $gitDir 'worktree_classification.json') -Encoding utf8
Write-Output "STATUS=CLASSIFIED"
exit 0
