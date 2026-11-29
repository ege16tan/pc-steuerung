# Registriert einen Taskplanungseintrag "PC Agent WoL", der bei jedem
# Benutzer-Login `pc-agent.exe --check-wol-flag` startet (fuer Auto-Login nach
# WoL, Methode C).

$ErrorActionPreference = 'Stop'

$taskName = 'PC Agent WoL'
$arguments = '--check-wol-flag'

$exePath = Join-Path $env:LOCALAPPDATA 'PC Steuerung\pc-agent.exe'
if (-not (Test-Path $exePath)) {
    $exePath = Join-Path $PSScriptRoot 'pc-agent.exe'
}

if (-not (Get-Command schtasks -ErrorAction SilentlyContinue)) {
    Write-Error 'schtasks.exe nicht gefunden.'
}

$action = New-ScheduledTaskAction -Execute $exePath -Argument $arguments
$trigger = New-ScheduledTaskTrigger -AtLogOn
$principal = New-ScheduledTaskPrincipal -UserId ([System.Security.Principal.WindowsIdentity]::GetCurrent().Name -as [string]) -LogonType Interactive -RunLevel Limited
$settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries

if (Get-ScheduledTask -TaskName $taskName -ErrorAction SilentlyContinue) {
    Unregister-ScheduledTask -TaskName $taskName -Confirm:$false
}

Register-ScheduledTask -TaskName $taskName -Action $action -Trigger $trigger -Principal $principal -Settings $settings -Description 'PC-Agent: prueft WoL-Flag fuer Auto-Login nach WoL (pc-agent.exe --check-wol-flag)' -Force | Out-Null

Write-Host "Task '$taskName' registriert: $exePath $arguments (AtLogOn, Interaktiver Benutzer)."
