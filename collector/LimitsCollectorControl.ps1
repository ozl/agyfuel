param([switch]$SetupDone)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName Microsoft.VisualBasic

function Show-Message([string]$Text, [string]$Icon = 'Information') {
    [void][Windows.Forms.MessageBox]::Show($Text, 'AGYFuel Collector', 'OK', $Icon)
}

$script:python = $null
foreach ($relative in @('python\pythonw.exe', 'python\python.exe', 'runtime\pythonw.exe', 'runtime\python.exe')) {
    $candidate = Join-Path $PSScriptRoot $relative
    if (Test-Path -LiteralPath $candidate -PathType Leaf) { $script:python = $candidate; break }
}
if (!$script:python -and !(Test-Path -LiteralPath (Join-Path $PSScriptRoot 'package_manifest.json'))) {
    $config = Join-Path $env:LOCALAPPDATA 'AntigravityLimits\python_interpreter.txt'
    if (Test-Path -LiteralPath $config -PathType Leaf) {
        $candidate = Get-Content -LiteralPath $config -TotalCount 1
        if ($candidate -and (Test-Path -LiteralPath $candidate.Trim() -PathType Leaf)) {
            $script:python = $candidate.Trim()
        }
    }
}
if (!$script:python) {
    Show-Message 'Extract the complete AGYFuel download, then open LimitsCollectorSetup.bat.' 'Error'
    exit 1
}

$script:entry = Join-Path $PSScriptRoot 'antigravity_collector.py'
function Invoke-Collector([string[]]$Arguments) {
    # Windows PowerShell does not wait for GUI executables invoked directly.
    $commandLine = (@($script:entry) + $Arguments | ForEach-Object {
        if ($_ -match '[\x00-\x1F"]') { throw 'Invalid character in collector argument.' }
        '"' + $_ + '"'
    }) -join ' '
    $child = Start-Process -FilePath $script:python -ArgumentList $commandLine -WorkingDirectory $PSScriptRoot -WindowStyle Hidden -Wait -PassThru
    return $child.ExitCode
}

function Invoke-CollectorToFile([string[]]$Arguments, [string]$OutputFlag) {
    $temp = [IO.Path]::GetTempFileName()
    try {
        $result = Invoke-Collector ($Arguments + @($OutputFlag, $temp))
        @{ Exit = $result; Text = (Get-Content -LiteralPath $temp -Raw) }
    } finally {
        Remove-Item -LiteralPath $temp -Force -ErrorAction SilentlyContinue
    }
}

function Connect-Phone([switch]$Loopback) {
    if ($Loopback) {
        $result = Invoke-Collector @('--qr-pair', '--allow-loopback')
    } else {
        $inputUrl = [Microsoft.VisualBasic.Interaction]::InputBox(
            'Paste the HTTPS address your phone will use. Example: https://limits.your-domain.example/quota',
            'Connect a phone', ''
        ).Trim()
        if (!$inputUrl) { return }
        if ($inputUrl -match '[\x00-\x1F"]') { Show-Message 'Enter a valid HTTPS address.' 'Warning'; return }
        $validated = Invoke-CollectorToFile @('--validate-pairing-endpoint', $inputUrl) '--validation-output-file'
        if ($validated.Exit -ne 0 -or !$validated.Text) {
            Show-Message ('Check the HTTPS address and try again.' + [Environment]::NewLine + $validated.Text) 'Warning'
            return
        }
        $result = Invoke-Collector @('--qr-pair', '--endpoint', $validated.Text.Trim())
    }
    if ($result -ne 0) {
        Show-Message 'Could not create a pairing code. Choose Start or repair collector and try again.' 'Error'
    }
}

function Show-Status {
    $response = Invoke-CollectorToFile @() '--status-file'
    $state = if ($response.Text) { $response.Text | ConvertFrom-Json }
    if ($response.Exit -eq 0 -and $state.running -and $state.verified) {
        Show-Message 'The collector is running and ready.'
    } else {
        Show-Message 'The collector is offline. Choose Start or repair collector.' 'Warning'
    }
}

function Invoke-Action([string]$Flag, [string]$Success, [string]$Failure) {
    if ((Invoke-Collector @($Flag)) -eq 0) { Show-Message $Success }
    else { Show-Message $Failure 'Error' }
}

function Confirm-Removal([switch]$Erase) {
    $question = if ($Erase) {
        'Remove the collector and permanently erase saved pairing and credentials on this PC?'
    } else {
        'Remove the collector from Windows startup and keep pairing and credentials on this PC?'
    }
    if ([Windows.Forms.MessageBox]::Show($question, 'Remove collector', 'YesNo', 'Warning', 'Button2') -ne 'Yes') { return }
    $flag = if ($Erase) { '--uninstall-clean' } else { '--uninstall' }
    Invoke-Action $flag 'The collector was removed.' 'Could not remove the collector. Check the collector log and try again.'
}

if ($SetupDone) {
    $answer = [Windows.Forms.MessageBox]::Show(
        'The AGYFuel collector is ready. Connect a phone now? You can also do this later from LimitsCollectorControl.bat.',
        'AGYFuel setup complete', 'YesNo', 'Information', 'Button2'
    )
    if ($answer -eq 'Yes') { Connect-Phone }
    exit 0
}

[Windows.Forms.Application]::EnableVisualStyles()
$form = New-Object Windows.Forms.Form
$form.Text = 'AGYFuel Collector'
$form.StartPosition = 'CenterScreen'
$form.AutoSize = $true
$form.AutoSizeMode = 'GrowAndShrink'
$form.FormBorderStyle = 'FixedDialog'
$form.MaximizeBox = $false
$layout = New-Object Windows.Forms.FlowLayoutPanel
$layout.AutoSize = $true
$layout.FlowDirection = 'TopDown'
$layout.WrapContents = $false
$layout.Padding = 12
$intro = New-Object Windows.Forms.Label
$intro.AutoSize = $true
$intro.Text = 'Connect your phone or manage the collector on this PC.'
$layout.Controls.Add($intro)

function Add-ActionButton([string]$Label, [scriptblock]$Action) {
    $button = New-Object Windows.Forms.Button
    $button.Text = $Label
    $button.AutoSize = $true
    $button.MinimumSize = New-Object Drawing.Size(260, 30)
    $button.Tag = $Action
    $button.Add_Click({
        param($sender, $eventArgs)
        try { & $sender.Tag } catch { Show-Message $_.Exception.Message 'Error' }
    })
    $layout.Controls.Add($button)
}
Add-ActionButton 'Connect a phone' { Connect-Phone }
Add-ActionButton 'Check collector status' { Show-Status }
Add-ActionButton 'Start or repair collector' { Invoke-Action '--repair' 'The collector is ready.' 'Could not start the collector. Check the collector log.' }
Add-ActionButton 'Stop collector' { Invoke-Action '--stop' 'The collector stopped.' 'Could not stop the collector.' }
Add-ActionButton 'Remove collector (keep pairing)' { Confirm-Removal }
Add-ActionButton 'Remove collector and erase data' { Confirm-Removal -Erase }
Add-ActionButton 'Advanced: pair over USB' { Connect-Phone -Loopback }
$form.Controls.Add($layout)
[void]$form.ShowDialog()
