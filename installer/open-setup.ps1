param([switch]$SkipStart)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
# Nach der Neu-Ablage liegen die Startskripte in "scripts" (alte Installationen:
# direkt neben dieser Datei) - beides wird unterstuetzt.
$scriptDir = if (Test-Path -LiteralPath (Join-Path $root 'scripts\agent-manager.ps1')) {
    Join-Path $root 'scripts'
} else {
    $root
}
$manager = Join-Path $scriptDir 'agent-manager.ps1'
$settingsPath = Join-Path $env:LOCALAPPDATA 'PC Steuerung\desktop-settings.json'
$port = 47821
if (Test-Path -LiteralPath $settingsPath) {
    $port = 8000
    try {
        $settings = Get-Content -LiteralPath $settingsPath -Raw | ConvertFrom-Json
        $candidate = 0
        if ([int]::TryParse([string]$settings.MainPort, [ref]$candidate) -and $candidate -ge 1 -and $candidate -le 65535) { $port = $candidate }
    } catch { }
}
$url = "http://127.0.0.1:$port/"

Add-Type -AssemblyName System.Windows.Forms

try {
    if (-not $SkipStart) {
        & $manager -Action start -Port $port | Out-Null
    }

    $ready = $false
    $deadline = (Get-Date).AddSeconds(15)
    while (-not $ready -and (Get-Date) -lt $deadline) {
        try {
            $null = Invoke-RestMethod -Uri ($url + 'setup-status') -TimeoutSec 2
            $ready = $true
        } catch {
            Start-Sleep -Milliseconds 300
        }
    }
    if (-not $ready) {
        throw "Der PC-Agent antwortet nicht auf Port $port."
    }

    $trayTask = Get-ScheduledTask -TaskName 'PC Steuerung Tray' -ErrorAction SilentlyContinue
    if ($trayTask) {
        Start-Process -FilePath (Join-Path $scriptDir 'start-tray.bat') -WorkingDirectory $scriptDir -WindowStyle Hidden
    }
    Start-Process $url
} catch {
    [System.Windows.Forms.MessageBox]::Show(
        "PC Steuerung konnte nicht gestartet werden.`n`n$($_.Exception.Message)",
        'PC Steuerung',
        [System.Windows.Forms.MessageBoxButtons]::OK,
        [System.Windows.Forms.MessageBoxIcon]::Error
    ) | Out-Null
    exit 1
}
