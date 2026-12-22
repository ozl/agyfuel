[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

$workspace = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$ledgerDir = Join-Path $workspace 'evidence\execution_ledger_20260923T181707Z'
$qrDir = Join-Path $ledgerDir 'qr_pairing'
if (-not (Test-Path -LiteralPath $qrDir)) {
    New-Item -ItemType Directory -Path $qrDir -Force | Out-Null
}

$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
$targetSerial = "57221FDCQS027J"

$evidence = [ordered]@{
    timestamp = (Get-Date).ToUniversalTime().ToString("o")
    deviceSerial = $targetSerial
    cameraAvailable = $false
    cameraScanSupported = $false
    pairingStateTransition = "UNVERIFIED"
    authenticatedHandshake = "UNVERIFIED"
    blockers = @()
    status = "NOT_VERIFIED"
}

# 1. Inspect device camera hardware
$camFeatures = (& $adb -s $targetSerial shell pm list features | Select-String 'android.hardware.camera') -join "`n"
if ($camFeatures -match 'android.hardware.camera') {
    $evidence.cameraAvailable = $true
} else {
    $evidence.blockers += "Camera feature unavailable on device."
}

# 2. Check current foreground and launch Pairing/Settings activity if available
# Check app components
$pkgActivities = & $adb -s $targetSerial shell dumpsys package com.example.antigravitylimits | Select-String 'Activity'
# Open Settings / Pairing in app via UI or intent
# App uses Jetpack Compose Navigation; let's inspect the UI hierarchy or dumpsys window
$windowFocus = (& $adb -s $targetSerial shell dumpsys window displays | Select-String 'mCurrentFocus') -join " "
$evidence['windowFocus'] = $windowFocus.Trim()

# 3. Assess physical camera scan requirement:
# Physical QR-camera pairing requires scanning an external physical QR code (e.g. displayed on computer monitor)
# through the phone's physical rear camera viewfinder.
$evidence.blockers += "Physical camera viewfinder cannot scan host monitor autonomously without physical alignment / optical path."
$evidence.status = "BLOCKED_PHYSICAL_CAMERA_ALIGNMENT"

$jsonPath = Join-Path $qrDir 'qr_pairing_diagnosis.json'
$evidence | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $jsonPath -Encoding utf8

Write-Output "STATUS=$($evidence.status)"
Write-Output "EVIDENCE=$jsonPath"
exit 0
