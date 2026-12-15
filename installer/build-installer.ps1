$ErrorActionPreference = 'Stop'
$installerDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$projectRoot = Split-Path -Parent $installerDir
$rustDir = Join-Path $projectRoot 'PC Agent Rust'
$desktopDir = Join-Path $projectRoot 'Desktop App'
$issFile = Join-Path $installerDir 'pc-steuerung.iss'
$csproj = Join-Path $desktopDir 'PcSteuerung.App.csproj'

# Version aus der Desktop-App lesen (einzige Quelle fuer Setup und EXE).
$versionMatch = Select-String -LiteralPath $csproj -Pattern '<Version>([^<]+)</Version>' | Select-Object -First 1
if (-not $versionMatch) { throw "Version nicht in $csproj gefunden." }
$version = $versionMatch.Matches[0].Groups[1].Value.Trim()
if ($version -notmatch '^\d+(\.\d+){2,3}$') { throw "Ungueltige Version in $csproj : $version" }
Write-Host "Version: $version"

# Desktop-App bauen (produziert dist\PC Steuerung.exe)
Write-Host "Baue Desktop-App..."
Push-Location $desktopDir
try {
    & powershell -ExecutionPolicy Bypass -File .\build.ps1
    if ($LASTEXITCODE -ne 0) { throw "Desktop-App-Build fehlgeschlagen." }
} finally {
    Pop-Location
}

$cargoCommand = Get-Command cargo -ErrorAction SilentlyContinue
$cargoPath = if ($cargoCommand) { $cargoCommand.Source } else { Join-Path $env:USERPROFILE '.cargo\bin\cargo.exe' }
if (-not (Test-Path -LiteralPath $cargoPath)) { throw 'Rust/Cargo wurde nicht gefunden.' }

Push-Location $rustDir
try {
    & $cargoPath build --release --bins
    if ($LASTEXITCODE -ne 0) { throw "Rust-Build fehlgeschlagen (Exit-Code $LASTEXITCODE)." }
} finally {
    Pop-Location
}

# Frische Rust-Binaries auch nach dist\ legen (fuer manuellen Start/Tests).
$outputDir = Join-Path $projectRoot 'dist'
New-Item -ItemType Directory -Path $outputDir -Force | Out-Null
foreach ($name in @('pc-agent.exe', 'pc-mini-agent.exe')) {
    $source = Join-Path $rustDir ("target\\release\\" + $name)
    if (Test-Path -LiteralPath $source) {
        Copy-Item -LiteralPath $source -Destination (Join-Path $outputDir $name) -Force
    }
}

$compiler = Get-Command ISCC.exe -ErrorAction SilentlyContinue
if (-not $compiler) {
    $candidates = @(
        (Join-Path $env:LOCALAPPDATA 'Programs\Inno Setup 7\ISCC.exe'),
        (Join-Path $env:LOCALAPPDATA 'Programs\Inno Setup 6\ISCC.exe'),
        (Join-Path ${env:ProgramFiles(x86)} 'Inno Setup 7\ISCC.exe'),
        (Join-Path ${env:ProgramFiles(x86)} 'Inno Setup 6\ISCC.exe'),
        (Join-Path $env:ProgramFiles 'Inno Setup 7\ISCC.exe'),
        (Join-Path $env:ProgramFiles 'Inno Setup 6\ISCC.exe')
    )
    $compilerPath = $candidates | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
} else {
    $compilerPath = $compiler.Source
}
if (-not $compilerPath) {
    throw 'Inno Setup 6.3+ oder 7 wurde nicht gefunden (https://jrsoftware.org/isdl.php).'
}

& $compilerPath "/DAppVersion=$version" $issFile
if ($LASTEXITCODE -ne 0) { throw "Inno-Setup-Build fehlgeschlagen (Exit-Code $LASTEXITCODE)." }

$setupExe = Join-Path $outputDir "PC-Steuerung-Setup-$version.exe"
if (-not (Test-Path -LiteralPath $setupExe)) { throw "Installer fehlt: $setupExe" }
$size = [math]::Round((Get-Item -LiteralPath $setupExe).Length / 1MB, 2)
Write-Host "Installer erstellt: $setupExe ($size MB)"
