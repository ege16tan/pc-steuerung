#define AppName "PC Steuerung"
#define AppVersion "0.16.0"
#define AppPublisher "PC Steuerung"
#define AppExeName "PC Steuerung.exe"
#define AgentExeName "pc-agent.exe"
#define MiniAgentExeName "pc-mini-agent.exe"

[Setup]
AppId={{A72F71C3-9DFB-4C8C-8F82-4F3A0B211C19}
AppName={#AppName}
AppVersion={#AppVersion}
AppPublisher={#AppPublisher}
DefaultDirName={localappdata}\Programs\PC Steuerung
DefaultGroupName=PC Steuerung
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
ArchitecturesAllowed=x64
ArchitecturesInstallIn64BitMode=x64
OutputDir=..\dist
OutputBaseFilename=PC-Steuerung-Setup-{#AppVersion}
UninstallDisplayIcon={app}\{#AppExeName}
WizardStyle=modern
Compression=lzma2
SolidCompression=yes
Uninstallable=yes
CloseApplications=yes
RestartApplications=no
SetupIconFile=..\assets\PC Steuerung.ico

[Tasks]
Name: "desktopicon"; Description: "Desktop-Symbol anlegen"; GroupDescription: "Symbole:"

[Files]
Source: "..\dist\PC Steuerung.exe"; DestDir: "{app}"; Flags: ignoreversion
Source: "..\PC Agent Rust\target\release\pc-agent.exe"; DestDir: "{app}"; Flags: ignoreversion
Source: "..\PC Agent Rust\target\release\pc-mini-agent.exe"; DestDir: "{app}"; Flags: ignoreversion
Source: "..\assets\PC Steuerung.ico"; DestDir: "{app}"; Flags: ignoreversion

[Icons]
Name: "{group}\PC Steuerung"; Filename: "{app}\{#AppExeName}"; IconFilename: "{app}\PC Steuerung.ico"

[Run]
Filename: "{app}\{#AppExeName}"; Description: "PC Steuerung starten"; Flags: nowait postinstall skipifsilent

[UninstallRun]
; Vor dem Entfernen der Dateien Service und Mini-Agent beenden, sonst sind
; pc-agent.exe / pc-mini-agent.exe gesperrt. Frueher stand hier der Start der
; Desktop-App (Parameters: "").
Filename: "cmd"; Parameters: "/c taskkill /f /im pc-agent.exe & taskkill /f /im pc-mini-agent.exe"; Flags: runhidden; RunOnceId: "StopService"
; Optionalen HKCU-Autostart des Mini-Agenten entfernen, damit kein toter
; Eintrag im Benutzerprofil bleibt.
Filename: "cmd"; Parameters: "/c reg delete ""HKCU\Software\Microsoft\Windows\CurrentVersion\Run"" /v PCMiniAgent /f"; Flags: runhidden; RunOnceId: "RemoveMiniAutostart"
