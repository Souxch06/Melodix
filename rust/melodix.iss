; Installer of the Rust Melodix: for the current user only (no administrator), Start menu and optional desktop shortcut.
; Uninstalling keeps %LOCALAPPDATA%\MelodixData (sign-in, settings, listening history).
[Setup]
AppId={{6B0E2C0A-7E5B-4C3F-9C55-4D1A6C2B9A31}
AppName=Melodix (Rust)
AppVersion={#Version}
AppPublisher=Melodix
AppPublisherURL=https://github.com/Souxch06/Melodix
DefaultDirName={localappdata}\Programs\MelodixRust
DisableProgramGroupPage=yes
DisableDirPage=yes
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
OutputDir=dist
OutputBaseFilename=Melodix-Rust-Setup
SetupIconFile=assets\melodix.ico
UninstallDisplayIcon={app}\melodix.exe
LicenseFile=..\LICENSE
Compression=lzma2
SolidCompression=yes

[Languages]
Name: "fr"; MessagesFile: "compiler:Languages\French.isl"
Name: "en"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktop"; Description: "{cm:CreateDesktopIcon}"; Flags: unchecked

[Files]
Source: "target\release\melodix.exe"; DestDir: "{app}"; Flags: ignoreversion

[Icons]
Name: "{autoprograms}\Melodix (Rust)"; Filename: "{app}\melodix.exe"
Name: "{autodesktop}\Melodix (Rust)"; Filename: "{app}\melodix.exe"; Tasks: desktop

[Run]
Filename: "{app}\melodix.exe"; Description: "{cm:LaunchProgram,Melodix}"; Flags: nowait postinstall skipifsilent

[UninstallRun]
; The "start with Windows" entry would point at a program that is gone.
Filename: "reg.exe"; Parameters: "delete HKCU\Software\Microsoft\Windows\CurrentVersion\Run /v MelodixRust /f"; Flags: runhidden; RunOnceId: "autostart"
