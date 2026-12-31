; Inno Setup script for Tobi Assistant (built by CI on a Windows runner).
; Build:  iscc /DAppVersion=0.1.0 tobi-setup.iss
; Requires the publish output in ..\publish\win-x64 (see build-installer.ps1).

#define AppName "Tobi Assistant"
#ifndef AppVersion
; Fallback when compiled directly; build-installer.ps1 passes /DAppVersion
; derived from the csproj <Version> (TA-001A P2-18).
#define AppVersion "0.1.1"
#endif
#define AppPublisher "Lightworld Technologies Limited"
#define AppExeName "TobiAssistant.exe"

[Setup]
AppId={{6F4D2F5E-9B64-4D5E-8F52-4A02FA8E46B1}
AppName={#AppName}
AppVersion={#AppVersion}
AppPublisher={#AppPublisher}
DefaultDirName={autopf}\Tobi Assistant
DefaultGroupName={#AppName}
DisableProgramGroupPage=yes
OutputDir=..\..\..\download
OutputBaseFilename=Tobi-Assistant-{#AppVersion}-Setup
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
ArchitecturesInstallIn64BitMode=x64compatible
PrivilegesRequired=lowest
; The installer itself must be usable with a screen reader: Inno Setup's
; standard wizard is fully keyboard-navigable and reads correctly with
; Narrator, NVDA and JAWS.

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "Create a &desktop icon"; GroupDescription: "Additional icons:"

[Files]
Source: "..\publish\win-x64\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Dirs]
; User data lives under %AppData%\LightworldTech (created by the app on
; first run; nothing is written outside the user profile).
Name: "{userappdata}\LightworldTech"; Flags: uninsneveruninstall

[Icons]
Name: "{group}\{#AppName}"; Filename: "{app}\{#AppExeName}"
Name: "{group}\Uninstall {#AppName}"; Filename: "{uninstallexe}"
Name: "{autodesktop}\{#AppName}"; Filename: "{app}\{#AppExeName}"; Tasks: desktopicon

[Run]
Filename: "{app}\{#AppExeName}"; Description: "Launch {#AppName}"; Flags: nowait postinstall skipifsilent

[UninstallDelete]
; Delete only app files; user documents under %AppData% are left untouched
; unless the user removes them from inside the app (Settings > Privacy).
