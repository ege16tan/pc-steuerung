; PC Steuerung - Installer (Inno Setup 6.3+ oder 7)
;
; Update-faehig: Gleiche AppId -> eine neue Setup-Datei installiert ueber eine
; vorhandene Installation. Laufende App und pc-agent.exe werden beendet, der
; Windows-Dienst pc-mini-agent sauber per "sc stop" gestoppt, die Dateien
; ersetzt und der Dienst danach neu gestartet. Der Datenordner
; (%LOCALAPPDATA%\PC Steuerung) bleibt unangetastet.
;
; Der Mini-Agent laeuft als Windows-Dienst (LocalSystem, start= auto, ab dem
; Boot). Dafuer braucht das Setup einmalig Adminrechte (UAC). Datenordner und
; Benutzer des installierenden Benutzers werden unter HKLM\SOFTWARE\PC Steuerung
; hinterlegt, damit der Dienst sie auch als SYSTEM und vor dem Login findet.
;
; Version kommt beim Build ueber /DAppVersion=... (build-installer.ps1 liest sie
; aus Desktop App\PcSteuerung.App.csproj).

#ifndef AppVersion
  #define AppVersion "0.21.0"
#endif

#define AppName "PC Steuerung"
#define AppPublisher "PC Steuerung"
#define AppExeName "PC Steuerung.exe"
#define MiniAgentExeName "pc-mini-agent.exe"
#define AppIdRaw "{A72F71C3-9DFB-4C8C-8F82-4F3A0B211C19}"
#define AppRepoUrl "https://github.com/ege16tan/pc-steuerung"

[Setup]
AppId={{A72F71C3-9DFB-4C8C-8F82-4F3A0B211C19}
AppName={#AppName}
AppVersion={#AppVersion}
AppVerName={#AppName} {#AppVersion}
AppPublisher={#AppPublisher}
AppSupportURL={#AppRepoUrl}
AppUpdatesURL={#AppRepoUrl}/releases
VersionInfoVersion={#AppVersion}
VersionInfoProductName={#AppName}
VersionInfoProductVersion={#AppVersion}
VersionInfoDescription={#AppName} Setup
VersionInfoCompany={#AppPublisher}
DefaultDirName={localappdata}\Programs\PC Steuerung
DefaultGroupName=PC Steuerung
DisableProgramGroupPage=yes
PrivilegesRequired=admin
; Adminmodus nur wegen der Dienstregistrierung; {localappdata}/{userdesktop}
; gehoeren weiter dem installierenden Benutzer (UAC-Bestaetigung desselben Kontos).
UsedUserAreasWarning=no
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
OutputDir=..\dist
OutputBaseFilename=PC-Steuerung-Setup-{#AppVersion}
UninstallDisplayIcon={app}\{#AppExeName}
UninstallDisplayName={#AppName}
WizardStyle=modern
Compression=lzma2
SolidCompression=yes
SetupLogging=yes
Uninstallable=yes
CloseApplications=yes
RestartApplications=no
SetupIconFile=..\assets\PC Steuerung.ico

[Tasks]
Name: "desktopicon"; Description: "Desktop-Symbol anlegen"; GroupDescription: "Symbole:"; Flags: checkedonce

[Files]
Source: "..\dist\PC Steuerung.exe"; DestDir: "{app}"; Flags: ignoreversion
Source: "..\PC Agent Rust\target\release\pc-agent.exe"; DestDir: "{app}"; Flags: ignoreversion
Source: "..\PC Agent Rust\target\release\pc-mini-agent.exe"; DestDir: "{app}"; Flags: ignoreversion
Source: "..\dist\pc-sensors.exe"; DestDir: "{app}"; Flags: ignoreversion
Source: "..\assets\PC Steuerung.ico"; DestDir: "{app}"; Flags: ignoreversion

[Icons]
Name: "{group}\PC Steuerung"; Filename: "{app}\{#AppExeName}"; IconFilename: "{app}\PC Steuerung.ico"
Name: "{userdesktop}\PC Steuerung"; Filename: "{app}\{#AppExeName}"; IconFilename: "{app}\PC Steuerung.ico"; Tasks: desktopicon

[Registry]
; Maschinenweite Dienstkonfiguration (der Dienst laeuft als SYSTEM und liest
; beides aus HKLM). Wird beim Upgrade ueberschrieben und beim Deinstallieren
; entfernt. Der alte HKCU-Run-Eintrag PCMiniAgent wird in [Code] entfernt.
Root: HKLM; Subkey: "SOFTWARE\PC Steuerung"; ValueType: string; ValueName: "DataDir"; ValueData: "{localappdata}\PC Steuerung"; Flags: uninsdeletekey
Root: HKLM; Subkey: "SOFTWARE\PC Steuerung"; ValueType: string; ValueName: "User"; ValueData: "{code:GetInstallingUser}"; Flags: uninsdeletevalue
Root: HKLM; Subkey: "SOFTWARE\PC Steuerung"; ValueType: string; ValueName: "InstallDir"; ValueData: "{app}"; Flags: uninsdeletevalue

[Run]
; runasoriginaluser: Die Desktop-App soll nach der UAC-Erhoehung wieder als
; normaler Benutzer laufen (nicht elevated), damit sie wie gewohnt arbeitet.
Filename: "{app}\{#AppExeName}"; Description: "PC Steuerung jetzt starten"; Flags: nowait postinstall skipifsilent runasoriginaluser

[Code]
var
  ExistingVersion: String;
  UpdateMode: Boolean;

function VersionPart(var S: String): Integer;
var
  p: Integer;
  part: String;
begin
  p := Pos('.', S);
  if p = 0 then
  begin
    part := S;
    S := '';
  end
  else
  begin
    part := Copy(S, 1, p - 1);
    Delete(S, 1, p);
  end;
  p := Pos('-', part);
  if p > 0 then
    part := Copy(part, 1, p - 1);
  Result := StrToIntDef(part, 0);
end;

function CompareVersionStrings(A, B: String): Integer;
var
  i, Pa, Pb: Integer;
begin
  if (Length(A) > 0) and ((A[1] = 'v') or (A[1] = 'V')) then
    Delete(A, 1, 1);
  if (Length(B) > 0) and ((B[1] = 'v') or (B[1] = 'V')) then
    Delete(B, 1, 1);
  Result := 0;
  for i := 1 to 4 do
  begin
    Pa := VersionPart(A);
    Pb := VersionPart(B);
    if Pa <> Pb then
    begin
      if Pa < Pb then Result := -1 else Result := 1;
      exit;
    end;
  end;
end;

function GetInstalledVersion(): String;
var
  Key: String;
  Value: String;
begin
  Result := '';
  Key := 'Software\Microsoft\Windows\CurrentVersion\Uninstall\{#AppIdRaw}_is1';
  if RegQueryStringValue(HKCU64, Key, 'DisplayVersion', Value) then
    Result := Value
  else if RegQueryStringValue(HKCU32, Key, 'DisplayVersion', Value) then
    Result := Value
  else if RegQueryStringValue(HKLM64, Key, 'DisplayVersion', Value) then
    Result := Value
  else if RegQueryStringValue(HKLM32, Key, 'DisplayVersion', Value) then
    Result := Value;
end;

function IsProcessRunning(const Name: String): Boolean;
var
  Code: Integer;
begin
  Exec(ExpandConstant('{cmd}'), '/C tasklist /FI "IMAGENAME eq ' + Name + '" /NH | find /I "' + Name + '" >NUL', '', SW_HIDE, ewWaitUntilTerminated, Code);
  Result := Code = 0;
end;

function StopProcess(const Name: String): Boolean;
var
  Code, Attempt: Integer;
begin
  if not IsProcessRunning(Name) then
  begin
    Result := True;
    exit;
  end;
  Exec(ExpandConstant('{cmd}'), '/C taskkill /F /IM "' + Name + '" >NUL 2>&1', '', SW_HIDE, ewWaitUntilTerminated, Code);
  Attempt := 0;
  while IsProcessRunning(Name) and (Attempt < 10) do
  begin
    Sleep(300);
    Attempt := Attempt + 1;
  end;
  Result := not IsProcessRunning(Name);
end;

// Fuehrt sc.exe ohne Fenster aus und liefert den Exit-Code.
function RunSc(const Params: String): Integer;
var
  Code: Integer;
begin
  Exec(ExpandConstant('{sys}\sc.exe'), Params, '', SW_HIDE, ewWaitUntilTerminated, Code);
  Result := Code;
end;

function MiniServiceExists(): Boolean;
begin
  Result := RegValueExists(HKLM, 'SYSTEM\CurrentControlSet\Services\pc-mini-agent', 'ImagePath');
end;

// Stoppt den Mini-Agent-Dienst sauber (sc stop + warten). Nur wenn kein Dienst
// registriert ist (alte Per-User-Version/Portable), wird der Benutzerprozess
// per taskkill beendet. Der Dienstprozess selbst wird nie hart gekillt.
function StopMiniService(): Boolean;
var
  Attempt: Integer;
begin
  if not MiniServiceExists() then
  begin
    StopProcess('{#MiniAgentExeName}');
    Result := True;
    exit;
  end;
  RunSc('stop pc-mini-agent');
  Attempt := 0;
  while IsProcessRunning('{#MiniAgentExeName}') and (Attempt < 50) do
  begin
    Sleep(300);
    Attempt := Attempt + 1;
  end;
  Result := not IsProcessRunning('{#MiniAgentExeName}');
end;

// Datenordner des installierenden Benutzers / Benutzer fuer die
// Dienstkonfiguration (DOMAIN\User).
function GetInstallingUser(Param: String): String;
var
  Domain, UserName: String;
begin
  UserName := ExpandConstant('{username}');
  Domain := GetEnv('USERDOMAIN');
  if (Domain <> '') and (UserName <> '') then
    Result := Domain + '\' + UserName
  else
    Result := UserName;
end;

// Registriert den Dienst pc-mini-agent (LocalSystem, automatic) oder
// aktualisiert Pfad/Starttyp eines vorhandenen Dienstes und startet ihn.
procedure InstallMiniService();
var
  ExePath, BinValue, Params: String;
begin
  ExePath := ExpandConstant('{app}\{#MiniAgentExeName}');
  // sc.exe erwartet den inneren Pfad gequotet/escaped, damit der Dienst spaeter
  // mit dem Argument --service startet.
  BinValue := '\"' + ExePath + '\" --service';
  if MiniServiceExists() then
  begin
    RunSc('stop pc-mini-agent');
    Params := 'config pc-mini-agent binPath= "' + BinValue + '" start= auto DisplayName= "PC Steuerung Mini-Agent" obj= LocalSystem';
    RunSc(Params);
  end
  else
  begin
    Params := 'create pc-mini-agent binPath= "' + BinValue + '" start= auto DisplayName= "PC Steuerung Mini-Agent" obj= LocalSystem';
    RunSc(Params);
  end;
  RunSc('description pc-mini-agent "Startet vor der Windows-Anmeldung (Port 8001, Wake-on-LAN) und startet pc-agent.exe in der Benutzersitzung."');
  RunSc('start pc-mini-agent');
end;

// Erlaubt eingehende Verbindungen zum Mini-Agenten (Port 8001) nur aus dem
// lokalen Subnetz. Der Dienst lauscht standardmaessig ohnehin nur auf
// 127.0.0.1; die Regel wird erst wirksam, wenn "Mini-Agent im LAN erreichbar"
// in der Desktop-App aktiviert ist. Ohne diese Regel wuerde die Windows-Firewall
// die gebundene Adresse 0.0.0.0:8001 fuer das Handy blockieren.
procedure EnsureMiniFirewallRule();
var
  Code: Integer;
  Params: String;
begin
  Params := 'advfirewall firewall add rule name="PC Steuerung Mini-Agent" dir=in action=allow program="' +
    ExpandConstant('{app}\{#MiniAgentExeName}') + '" enable=yes profile=any remoteip=LocalSubnet';
  Exec(ExpandConstant('{sys}\netsh.exe'), Params, '', SW_HIDE, ewWaitUntilTerminated, Code);
end;

function InitializeSetup(): Boolean;
var
  Compare: Integer;
begin
  Result := True;
  ExistingVersion := GetInstalledVersion();
  UpdateMode := False;
  if ExistingVersion <> '' then
  begin
    Compare := CompareVersionStrings(ExistingVersion, '{#AppVersion}');
    if Compare > 0 then
    begin
      if SuppressibleMsgBox(
        'Auf diesem PC ist bereits die neuere Version ' + ExistingVersion + ' installiert.' + #13#10 +
        'Dieses Setup enthaelt Version {#AppVersion} und wuerde sie ersetzen.' + #13#10 + #13#10 +
        'Trotzdem fortfahren?',
        mbConfirmation, MB_YESNO or MB_DEFBUTTON2, IDNO) <> IDYES then
      begin
        Result := False;
        exit;
      end;
    end
    else if Compare < 0 then
      UpdateMode := True;
  end;
end;

function UpdateReadyMemo(Space, NewLine, MemoUserInfoInfo, MemoDirInfo, MemoTypeInfo,
  MemoComponentsInfo, MemoGroupInfo, MemoTasksInfo: String): String;
var
  S: String;
begin
  S := '';
  if UpdateMode then
    S := 'Vorhandene Version ' + ExistingVersion + ' wird auf {#AppVersion} aktualisiert.' + NewLine +
         'Einstellungen, Zugangsdaten, Routinen und Plugins im Datenordner bleiben erhalten.' + NewLine + NewLine
  else if ExistingVersion = '{#AppVersion}' then
    S := 'Version {#AppVersion} ist bereits installiert - die Dateien werden aktualisiert (Reparatur).' + NewLine +
         'Einstellungen bleiben erhalten.' + NewLine + NewLine;
  if MemoUserInfoInfo <> '' then
    S := S + MemoUserInfoInfo + NewLine + NewLine;
  if MemoDirInfo <> '' then
    S := S + MemoDirInfo + NewLine + NewLine;
  if MemoGroupInfo <> '' then
    S := S + MemoGroupInfo + NewLine + NewLine;
  if MemoTasksInfo <> '' then
    S := S + MemoTasksInfo + NewLine + NewLine;
  Result := S;
end;

function PrepareToInstall(var NeedsRestart: Boolean): String;
var
  Failed: Boolean;
begin
  Failed := False;
  if not StopProcess('PC Steuerung.exe') then Failed := True;
  if not StopMiniService() then Failed := True;
  if not StopProcess('pc-agent.exe') then Failed := True;
  if Failed then
    Result := 'PC Steuerung, der Mini-Agent-Dienst oder pc-agent.exe laufen noch und konnten nicht beendet werden.' + #13#10 +
              'Bitte laufende Fenster schliessen und die Installation erneut starten.'
  else
    Result := '';
end;

procedure CurStepChanged(CurStep: TSetupStep);
begin
  if CurStep = ssPostInstall then
  begin
    // Migration: fruehere Versionen starteten den Mini-Agenten per HKCU-Run.
    RegDeleteValue(HKCU, 'Software\Microsoft\Windows\CurrentVersion\Run', 'PCMiniAgent');
    InstallMiniService();
    EnsureMiniFirewallRule();
  end;
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
var
  DataDir: String;
  Attempt: Integer;
  Code: Integer;
begin
  if CurUninstallStep = usUninstall then
  begin
    StopProcess('PC Steuerung.exe');
    StopProcess('pc-agent.exe');
    if MiniServiceExists() then
    begin
      // Erst sauber stoppen, dann Dienstregistrierung entfernen.
      RunSc('stop pc-mini-agent');
      Attempt := 0;
      while IsProcessRunning('{#MiniAgentExeName}') and (Attempt < 50) do
      begin
        Sleep(300);
        Attempt := Attempt + 1;
      end;
      RunSc('delete pc-mini-agent');
    end;
    StopProcess('{#MiniAgentExeName}');
    Exec(ExpandConstant('{sys}\netsh.exe'),
      'advfirewall firewall delete rule name="PC Steuerung Mini-Agent"',
      '', SW_HIDE, ewWaitUntilTerminated, Code);
  end
  else if CurUninstallStep = usPostUninstall then
  begin
    RegDeleteValue(HKCU, 'Software\Microsoft\Windows\CurrentVersion\Run', 'PCMiniAgent');
    RegDeleteKeyIncludingSubkeys(HKLM64, 'SOFTWARE\PC Steuerung');
    DataDir := ExpandConstant('{localappdata}\PC Steuerung');
    if DirExists(DataDir) then
      // SuppressibleMsgBox: bei stiller Deinstallation wird IDNO geliefert,
      // die Daten werden also nie unbeabsichtigt geloescht.
      if SuppressibleMsgBox('Auch die Daten von PC Steuerung loeschen?' + #13#10 + #13#10 +
                'Ordner: ' + DataDir + #13#10 +
                'Enthaelt Zugangsdaten, Einstellungen, Routinen, Plugins und Logs.' + #13#10 + #13#10 +
                'Mit "Nein" bleiben die Daten fuer eine spaetere Neuinstallation erhalten.',
                mbConfirmation, MB_YESNO or MB_DEFBUTTON2, IDNO) = IDYES then
        DelTree(DataDir, True, True, True);
  end;
end;
