param([switch]$Silent, [switch]$TestMode)
$ErrorActionPreference = 'Stop'
$setup = Join-Path $PSScriptRoot 'LimitsCollectorSetup.bat'
& $setup --quiet
$code = $LASTEXITCODE
if (!$Silent) {
    [pscustomobject]@{ STARTUP_RESULT = $(if ($code -eq 0) {'PASS'} else {'FAIL'}); EXIT_CODE = $code } | ConvertTo-Json
}
exit $code
