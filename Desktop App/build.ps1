# build.ps1
#
# Baut die Desktop-App als EINE EXE nach ..\dist\PC Steuerung.exe
#
#   powershell -ExecutionPolicy Bypass -File .\build.ps1
#   powershell -ExecutionPolicy Bypass -File .\build.ps1 -SelfContained   # ohne .NET-Runtime
#
# Standard ist framework-abhaengig (kleine EXE, braucht .NET 8 Desktop-Runtime).

param([switch]$SelfContained)

$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$repo = Split-Path -Parent $here
$dist = Join-Path $repo 'dist'
$agentSrc = Join-Path $repo 'PC Agent Rust'

# Rust-Agenten bauen (falls noetig), damit pc-agent.exe und pc-mini-agent.exe
# in dist\ liegen. Der Mini-Agent laeuft dauerhaft, der grosse Agent nur auf
# Anforderung.
$agentExe = Join-Path $agentSrc 'target\release\pc-agent.exe'
$miniExe = Join-Path $agentSrc 'target\release\pc-mini-agent.exe'
if (-not (Test-Path -LiteralPath $agentExe) -or -not (Test-Path -LiteralPath $miniExe)) {
    Write-Host "Baue Rust-Agenten..."
    Push-Location $agentSrc
    try { & cargo build --release --bins } finally { Pop-Location }
}
$distParent = Split-Path -Parent $dist
if (-not (Test-Path -LiteralPath $distParent)) { New-Item -ItemType Directory -Force -Path $distParent | Out-Null }
if (-not (Test-Path -LiteralPath $dist)) { New-Item -ItemType Directory -Force -Path $dist | Out-Null }
foreach ($pair in @(@($agentExe, 'pc-agent.exe'), @($miniExe, 'pc-mini-agent.exe'))) {
    if (Test-Path -LiteralPath $pair[0]) {
        Copy-Item -LiteralPath $pair[0] -Destination (Join-Path $dist $pair[1]) -Force
        Write-Host "$($pair[1]) nach dist\ kopiert."
    } else {
        throw "Rust-Binary fehlt: $($pair[0])"
    }
}

# Sensorhelfer (LibreHardwareMonitor) als eine EXE nach dist\pc-sensors.exe.
# Der Mini-Agent startet ihn als dauerhaften Kindprozess (Dienst, LocalSystem);
# nur so sind CPU-/Mainboard-Sensoren erhoeht lesbar.
$helperProj = Join-Path $repo 'sensors-helper\PcSensors.csproj'
if (-not (Test-Path -LiteralPath $helperProj)) { throw "Sensorhelfer-Projekt fehlt: $helperProj" }
$helperOut = Join-Path ([System.IO.Path]::GetTempPath()) 'pc-sensors-publish'
if (Test-Path -LiteralPath $helperOut) { Remove-Item -LiteralPath $helperOut -Recurse -Force }
Write-Host "Baue Sensorhelfer..."
& dotnet publish $helperProj -c Release -r win-x64 --self-contained false -p:PublishSingleFile=true -p:DebugType=none -p:DebugSymbols=false -o $helperOut
if ($LASTEXITCODE -ne 0) { throw "Sensorhelfer-Build fehlgeschlagen." }
$helperExe = Join-Path $helperOut 'pc-sensors.exe'
if (-not (Test-Path -LiteralPath $helperExe)) { throw "Sensorhelfer fehlt: $helperExe" }
Copy-Item -LiteralPath $helperExe -Destination (Join-Path $dist 'pc-sensors.exe') -Force
Write-Host "pc-sensors.exe nach dist\ kopiert."

Push-Location $here
try {
    $selfContained = $SelfContained.IsPresent
    $arguments = @(
        'publish', '.\PcSteuerung.App.csproj'
        '-c', 'Release'
        '-r', 'win-x64'
        '--self-contained', $selfContained.ToString().ToLowerInvariant()
        '-p:PublishSingleFile=true'
        '-p:DebugType=none'
        '-p:DebugSymbols=false'
        '-o', $dist
    )
    # Kompression gibt es nur beim eigenstaendigen Buendel (NETSDK1176).
    if ($selfContained) {
        $arguments += '-p:EnableCompressionInSingleFile=true'
    }

    & dotnet @arguments
}
finally {
    Pop-Location
}

$exe = Join-Path $dist 'PC Steuerung.exe'
if (-not (Test-Path -LiteralPath $exe)) { throw "Build hat keine EXE erzeugt: $exe" }
$size = [math]::Round((Get-Item -LiteralPath $exe).Length / 1MB, 2)
Write-Host "Fertig: $exe ($size MB)"
