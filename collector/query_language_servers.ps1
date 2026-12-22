$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$currentSid = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
$currentSession = [Diagnostics.Process]::GetCurrentProcess().SessionId
$results = foreach ($process in @(Get-CimInstance Win32_Process -Filter "Name = 'language_server.exe'" -ErrorAction Stop)) {
    $owner = Invoke-CimMethod -InputObject $process -MethodName GetOwnerSid -ErrorAction Stop
    if ($owner.ReturnValue -eq 0 -and $owner.Sid -eq $currentSid -and
        $process.SessionId -eq $currentSession -and $process.ExecutablePath -and
        $process.ExecutablePath.IndexOf('antigravity', [StringComparison]::OrdinalIgnoreCase) -ge 0) {
        [pscustomobject]@{
            ProcessId = $process.ProcessId
            CommandLine = $process.CommandLine
            ExecutablePath = $process.ExecutablePath
            OwnerSid = $owner.Sid
            CurrentSid = $currentSid
            SessionId = $process.SessionId
        }
    }
}
if ($results) { $results | ConvertTo-Json -Compress }
