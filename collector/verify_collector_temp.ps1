$lockPath = Join-Path $env:LOCALAPPDATA "AntigravityLimits\collector.lock"
$listener = Get-NetTCPConnection -LocalAddress 127.0.0.1 -LocalPort 8765 -State Listen -ErrorAction Stop
if (@($listener).Count -ne 1) {
    throw "Expected exactly one listener on 127.0.0.1:8765."
}
$lock = Get-Content -LiteralPath $lockPath -Raw | ConvertFrom-Json
$currentPid = [int]$listener.OwningProcess
if ($lock.pid -ne $currentPid -or $lock.port -ne 8765) {
    throw "Collector listener and lock identity do not match."
}
Write-Output "Verification PASS"
