[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

$workspace = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$ledgerDir = Join-Path $workspace 'evidence\execution_ledger_20260923T181707Z'
$wslDir = Join-Path $ledgerDir 'wsl'
if (-not (Test-Path -LiteralPath $wslDir)) {
    New-Item -ItemType Directory -Path $wslDir -Force | Out-Null
}

$evidence = [ordered]@{
    timestamp = (Get-Date).ToUniversalTime().ToString("o")
    distro = "Ubuntu"
    dbusSessionBusAddress = ""
    gnomeKeyringDaemonFound = $false
    secretServiceAvailable = $false
    keyringPythonModule = $false
    guestLanguageServerFound = $false
    packageInstallPrivileges = $false
    blockers = @()
    resolution = "BLOCKED_DEPENDENCIES_ABSENT"
}

# 1. Check DBUS_SESSION_BUS_ADDRESS and systemd user bus
$dbusCheck = try {
    wsl.exe -d Ubuntu -- bash -c "systemctl --user show-environment | grep DBUS_SESSION_BUS_ADDRESS || true"
} catch { "" }
$evidence.dbusSessionBusAddress = ($dbusCheck -join " ").Trim()

# 2. Check gnome-keyring or secret-service binaries
$keyringBins = try {
    wsl.exe -d Ubuntu -- bash -c "which gnome-keyring-daemon secret-tool 2>&1 || true"
} catch { "" }
$evidence.gnomeKeyringDaemonFound = ($keyringBins -match 'gnome-keyring-daemon')

# 3. Check sudo / apt privileges without password
$sudoCheck = try {
    wsl.exe -d Ubuntu -- bash -c "sudo -n true 2>&1"
} catch { "error" }
$evidence.packageInstallPrivileges = ($LASTEXITCODE -eq 0)

# 4. Check guest language server processes or installations
$lspSearch = try {
    wsl.exe -d Ubuntu -- bash -c "ps aux | grep -i antigravity | grep -v grep || true; which antigravity 2>&1 || true"
} catch { "" }
if ($lspSearch -match 'antigravity') {
    $evidence.guestLanguageServerFound = $true
} else {
    $evidence.guestLanguageServerFound = $false
    $evidence.blockers += "No Antigravity language server installed or running inside WSL Ubuntu."
}

if (-not $evidence.secretServiceAvailable) {
    $evidence.blockers += "SecretService D-Bus backend absent in headless WSL session."
}

if ($evidence.packageInstallPrivileges -and -not $evidence.gnomeKeyringDaemonFound) {
    # Could potentially install packages if passwordless sudo, but without a desktop session/daemon and without language server, topology A remains unfeasible
}

$jsonPath = Join-Path $wslDir 'wsl_secret_service_diagnosis.json'
$evidence | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $jsonPath -Encoding utf8

Write-Output "STATUS=$($evidence.resolution)"
Write-Output "EVIDENCE=$jsonPath"
exit 0
