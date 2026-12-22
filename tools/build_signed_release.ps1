[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$wslKeystore = '/home/ozl/.keystores/antigravity-release.jks'
$tempKeystore = Join-Path ([IO.Path]::GetTempPath()) ('antigravity-release-' + [Guid]::NewGuid().ToString('N') + '.jks')

& wsl.exe -d Ubuntu -- test -s $wslKeystore
if ($LASTEXITCODE -ne 0) { throw "WSL release keystore is missing: $wslKeystore" }

$alias = (& wsl.exe -d Ubuntu -- secret-tool lookup service antigravity-limits-release key alias 2>$null).Trim()
$storePassword = (& wsl.exe -d Ubuntu -- secret-tool lookup service antigravity-limits-release key storepass 2>$null).Trim()
if ([string]::IsNullOrWhiteSpace($alias) -or [string]::IsNullOrWhiteSpace($storePassword)) {
    throw 'WSL release signing credentials are unavailable from Secret Service.'
}

$env:ANTIGRAVITY_RELEASE_ALIAS = $alias
$env:ANTIGRAVITY_RELEASE_STORE_PASSWORD = $storePassword
$env:ANTIGRAVITY_RELEASE_KEY_PASSWORD = $storePassword
try {
    & wsl.exe -d Ubuntu -- cp $wslKeystore (('/mnt/c' + $tempKeystore.Substring(2)) -replace '\\','/')
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $tempKeystore)) { throw 'Unable to materialize the WSL keystore for the child build.' }
    $env:ANTIGRAVITY_RELEASE_KEYSTORE = $tempKeystore
    Push-Location $projectRoot
    & .\gradlew.bat assembleRelease --no-daemon
    if ($LASTEXITCODE -ne 0) { throw "assembleRelease failed with exit code $LASTEXITCODE" }
} finally {
    Pop-Location
    Remove-Item Env:ANTIGRAVITY_RELEASE_KEYSTORE -ErrorAction SilentlyContinue
    Remove-Item Env:ANTIGRAVITY_RELEASE_ALIAS -ErrorAction SilentlyContinue
    Remove-Item Env:ANTIGRAVITY_RELEASE_STORE_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:ANTIGRAVITY_RELEASE_KEY_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item -LiteralPath $tempKeystore -Force -ErrorAction SilentlyContinue
}
Write-Output 'SIGNED_RELEASE_BUILD=PASS'
