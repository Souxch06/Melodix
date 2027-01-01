# The window's behaviour on a real Windows, without a Spotify account (so: no music, no tiles).
param([string]$App, [string]$Shots)
$ErrorActionPreference = 'Stop'
New-Item -ItemType Directory -Force $Shots | Out-Null
Add-Type -AssemblyName System.Drawing, System.Windows.Forms
Add-Type @'
using System; using System.Collections.Generic; using System.Runtime.InteropServices; using System.Text;
public static class W {
  [StructLayout(LayoutKind.Sequential)] public struct RECT { public int L, T, R, B; }
  delegate bool Each(IntPtr h, IntPtr l);
  [DllImport("user32.dll")] static extern bool EnumWindows(Each f, IntPtr l);
  [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
  [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr h);
  [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out RECT r);
  [DllImport("user32.dll", EntryPoint="GetWindowLongPtrW")] public static extern IntPtr Style(IntPtr h, int index);
  [DllImport("user32.dll", CharSet=CharSet.Unicode)] static extern int GetClassName(IntPtr h, StringBuilder s, int n);
  [DllImport("user32.dll")] public static extern bool PostMessage(IntPtr h, uint m, IntPtr w, IntPtr l);
  [DllImport("user32.dll")] public static extern void keybd_event(byte key, byte scan, uint flags, UIntPtr extra);
  [DllImport("dwmapi.dll")] static extern int DwmGetWindowAttribute(IntPtr h, int a, out int v, int n);
  public static bool Cloaked(IntPtr h) { int v; DwmGetWindowAttribute(h, 14, out v, 4); return v != 0; }
  public static string Class(IntPtr h) { var s = new StringBuilder(200); GetClassName(h, s, 200); return s.ToString(); }
  public static List<IntPtr> Of(uint pid) {
    var all = new List<IntPtr>();
    EnumWindows((h, l) => { uint p; GetWindowThreadProcessId(h, out p); if (p == pid) all.Add(h); return true; }, IntPtr.Zero);
    return all;
  }
}
'@
$failed = 0
function Check($what, $ok) { if ($ok) { "OK   $what" } else { "FAIL $what"; $script:failed++ } }
function Shot($name) {
  $b = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds
  $picture = New-Object System.Drawing.Bitmap $b.Width, $b.Height
  $drawing = [System.Drawing.Graphics]::FromImage($picture)
  $drawing.CopyFromScreen(0, 0, 0, 0, $picture.Size)
  $drawing.Dispose()
  $picture.Save("$Shots/$name.png")
  $picture.Dispose()
}
function Rect($h) { $r = New-Object W+RECT; [W]::GetWindowRect($h, [ref]$r) | Out-Null; $r }
function Main { [W]::Of($p.Id) | Where-Object { [W]::IsWindowVisible($_) -and (Rect $_).R - (Rect $_).L -gt 100 } | Select-Object -First 1 }
# Out of sight: cloaked and without a taskbar button (WS_EX_TOOLWINDOW).
function Away($h) { [W]::Cloaked($h) -and (([int64][W]::Style($h, -20)) -band 0x80) }
function Tray($l) { [W]::PostMessage($tray, 0x8001, [IntPtr]::Zero, [IntPtr]$l) | Out-Null }
function Hotkey {
  foreach ($k in 0x11, 0x12, 0x4D) { [W]::keybd_event($k, 0, 0, [UIntPtr]::Zero) }
  foreach ($k in 0x4D, 0x12, 0x11) { [W]::keybd_event($k, 0, 2, [UIntPtr]::Zero) }
}
function Cross($h) { [W]::PostMessage($h, 0x10, [IntPtr]::Zero, [IntPtr]::Zero) | Out-Null }

$log = "$env:LOCALAPPDATA/MelodixData/rust.log"
$p = Start-Process $App -PassThru -RedirectStandardError "$Shots/stderr.txt"
try {
  Start-Sleep 25
  if ($p.HasExited) { "AT exit code $($p.ExitCode) (0x{0:X8})" -f $p.ExitCode; Get-ChildItem (Split-Path $App) | ForEach-Object Name }
  Check "the program runs" (-not $p.HasExited)
  $main = Main
  Check "its window is shown" ($main -and -not [W]::Cloaked($main))
  $tray = [W]::Of($p.Id) | Where-Object { [W]::Class($_) -eq 'MelodixTray' } | Select-Object -First 1
  Check "the icon's window exists" $tray
  Check "Windows accepted the icon" ((Get-Content $log -Raw) -match 'icône près de l.horloge posée')
  Shot '1-start'

  Cross $main; Start-Sleep 4
  Check "the cross leaves the program running" (-not $p.HasExited)
  Check "the window is away (cloaked, no taskbar button)" (Away $main)
  Shot '2-closed'

  Tray 0x202; Start-Sleep 4
  Check "a click on the icon brings the window back" (-not (Away $main) -and [W]::IsWindowVisible($main))
  Shot '3-back'

  Hotkey; Start-Sleep 4
  $r = Rect $main; $small = ($r.R - $r.L) -lt 700 -and ($r.B - $r.T) -lt 300
  Check "Ctrl+Alt+M turns it into the widget ($($r.R - $r.L) x $($r.B - $r.T))" $small
  Check "the widget is kept above the others" (([int64][W]::Style($main, -20)) -band 0x8)
  Shot '4-widget'
  Hotkey; Start-Sleep 4
  $r = Rect $main
  Check "Ctrl+Alt+M again gives the window back ($($r.R - $r.L) x $($r.B - $r.T))" (($r.R - $r.L) -ge 700)

  Cross $main; Start-Sleep 4
  Hotkey; Start-Sleep 5
  $r = Rect $main
  Check "from beside the clock, Ctrl+Alt+M shows the widget" (-not (Away $main) -and ($r.R - $r.L) -lt 700)
  Shot '5-widget-from-tray'
  Hotkey; Start-Sleep 5
  Check "and closing it puts Melodix away again" (Away $main)

  # Quit from the icon's menu: its last entry.
  Tray 0x205; Start-Sleep 2
  Shot '6-menu'
  foreach ($k in 0x26, 0x0D) { [W]::keybd_event($k, 0, 0, [UIntPtr]::Zero); [W]::keybd_event($k, 0, 2, [UIntPtr]::Zero); Start-Sleep -Milliseconds 300 }
  $gone = $p.WaitForExit(15000)
  if (-not $gone) { Shot '7-still-there'; "AT still running: window $(if (Main) { 'shown' } else { 'none' })" }
  Check "Quitter ends the program" $gone
} finally {
  if (Test-Path $log) { Copy-Item $log "$Shots/rust.log"; Get-Content $log | Select-Object -Last 30 }
  if (-not $p.HasExited) { Stop-Process $p -Force }
}
if ($failed) { throw "$failed check(s) failed" }
