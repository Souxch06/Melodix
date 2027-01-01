//! Chrome, driven over its debugging port.

use crate::State;
use serde_json::{json, Value};
use std::net::TcpStream;
use std::path::PathBuf;
use std::sync::mpsc::Receiver;
use std::sync::Mutex;
use std::time::{Duration, Instant};
use tungstenite::{stream::MaybeTlsStream, Message, WebSocket};

/** A question whose answer fills a screen. */
#[derive(Clone, PartialEq)]
pub enum Fetch { Profile, Discography(String), News, Categories, Category, Home, Library(String, usize), Search, Volume, Tracks(String, usize), Recommended(String), Liked(Vec<String>), Queue, Artist(String), Devices,
    /** A change: what to say once it is done. */
    Change(&'static str) }

pub enum Command { Call(&'static str, Value), Fetch(Fetch, Value), Change(Value, &'static str, &'static str), Audio(Option<String>), Sleep, SignOut, Quit, Retry }

const BRIDGE: &str = include_str!("../../base/api-spotify/src/main/resources/bridge/player-bridge.js");
const USPOT_HOOK: &str = include_str!("uspot-hook.js");
const USPOT_RELAY: &str = include_str!("uspot-relay.js");
const USPOT_AD_BREAK: &str = include_str!("uspot-ad-break.js");
const USPOT_SILENT_MP4_B64: &str = include_str!("uspot-noop-1s.mp4.b64");
const PLAYER: &str = "https://open.spotify.com/";
const KEPT_HOME: &str = "rust-home.json";
const KEPT_SONG: &str = "rust-song.json";
/** The player has slept once: times since the start no longer mean anything. */
static WOKEN: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

/** What starts the last song again where it was. */
fn replay(s: &State) -> Option<Value> {
    if s.uri.is_empty() { return None; }
    let context = if s.context.is_empty() { &s.uri } else { &s.context };
    Some(json!({ "contextUri": context, "trackUri": s.uri, "positionMs": s.position as u64 }))
}

/** The state message that gives [s]'s song back at the next start. */
fn keep(s: &State) {
    if s.uri.is_empty() { return; }
    let artists: Vec<Value> = s.artists.split(", ").map(|n| json!({ "name": n })).collect();
    let song = json!({ "type": "state", "state": { "contextUri": s.context, "positionMs": s.position_now(), "durationMs": s.duration, "isPaused": true,
        "track": { "uri": s.uri, "name": s.title, "image": s.image, "artists": artists } } });
    let _ = std::fs::write(home().join(KEPT_SONG), song.to_string());
}

/** Refusals that pass on their own, as the phone knows them. */
fn transient(error: &str) -> bool { ["No such device", "not ready", "page reloaded", "local player is disabled"].iter().any(|e| error.contains(e)) }

/** The song of the last run, shown paused while the player starts. */
pub fn kept_song(state: &mut State) {
    let Some(kept) = std::fs::read(home().join(KEPT_SONG)).ok().and_then(|b| serde_json::from_slice::<Value>(&b).ok()) else { return };
    apply(state, &kept);
    state.paused = true;
}

/** The home page of the last run, while the player starts. */
pub fn kept_home() -> Option<crate::home::Home> {
    if !home().join("signed-in").exists() { return None; }
    crate::home::parse(&serde_json::from_slice(&std::fs::read(home().join(KEPT_HOME)).ok()?).ok()?)
}

type Socket = WebSocket<MaybeTlsStream<TcpStream>>;
type Result<T> = std::result::Result<T, Box<dyn std::error::Error>>;

struct Cdp { socket: Socket, id: u64, /** Messages read, and their size, since the last report. */ seen: (u64, u64) }

impl Cdp {
    fn open(url: &str) -> Result<Cdp> {
        let (socket, _) = tungstenite::connect(url)?;
        // A short read timeout: the same thread also takes the buttons' orders.
        if let MaybeTlsStream::Plain(tcp) = socket.get_ref() { tcp.set_read_timeout(Some(Duration::from_millis(100)))?; }
        Ok(Cdp { socket, id: 0, seen: (0, 0) })
    }

    fn send(&mut self, method: &str, params: Value) -> Result<u64> {
        self.id += 1;
        self.socket.send(Message::text(json!({ "id": self.id, "method": method, "params": params }).to_string()))?;
        Ok(self.id)
    }

    /** The next message, or none within the read timeout. */
    fn next(&mut self) -> Result<Option<Value>> {
        match self.socket.read() {
            Ok(Message::Text(t)) => {
                self.seen = (self.seen.0 + 1, self.seen.1 + t.len() as u64);
                // The page's own console chatter is not even read into values.
                if t.starts_with("{\"method\":\"Runtime.consoleAPICalled\"") { return Ok(None); }
                Ok(serde_json::from_str(&t).ok())
            }
            Ok(_) => Ok(None),
            Err(tungstenite::Error::Io(e)) if matches!(e.kind(), std::io::ErrorKind::WouldBlock | std::io::ErrorKind::TimedOut) => Ok(None),
            Err(e) => Err(e.into()),
        }
    }

    /** Sends and waits for the answer; events met on the way are dropped. */
    fn ask(&mut self, method: &str, params: Value) -> Result<Value> {
        let id = self.send(method, params)?;
        let until = Instant::now() + Duration::from_secs(10);
        while Instant::now() < until {
            if let Some(m) = self.next()? {
                if m["id"] == id { return Ok(m["result"].clone()); }
            }
        }
        Err(format!("{method}: pas de réponse").into())
    }
}

/** The same folder as the Kotlin app, so its Spotify sign-in is kept. */
pub fn home() -> PathBuf {
    let base = std::env::var_os("LOCALAPPDATA").map(PathBuf::from)
        .unwrap_or_else(|| PathBuf::from(std::env::var_os("HOME").unwrap_or_default()).join(".local/share"));
    base.join("MelodixData")
}

fn browser() -> Result<PathBuf> {
    let local = std::env::var("LOCALAPPDATA").unwrap_or_default();
    [
        "C:/Program Files/Google/Chrome/Application/chrome.exe".to_string(),
        "C:/Program Files (x86)/Google/Chrome/Application/chrome.exe".to_string(),
        format!("{local}/Google/Chrome/Application/chrome.exe"),
        "C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe".to_string(),
        "C:/Program Files/Microsoft/Edge/Application/msedge.exe".to_string(),
        "/usr/bin/google-chrome".to_string(),
        "/usr/bin/chromium".to_string(),
    ]
    .into_iter().map(PathBuf::from).find(|p| p.exists())
    .ok_or_else(|| "installez Google Chrome".into())
}

fn get(url: &str) -> Result<Value> { Ok(serde_json::from_str(&ureq::get(url).timeout(Duration::from_secs(2)).call()?.into_string()?)?) }

/** Starts Chrome and returns its debugging address. `hidden`: born off the screen. */
fn launch(hidden: bool) -> Result<String> {
    let profile = home().join("chrome-profile");
    std::fs::create_dir_all(&profile)?;
    close_leftover(&profile);
    // Loopback only, so Windows' firewall asks nothing.
    let port = std::net::TcpListener::bind("127.0.0.1:0")?.local_addr()?.port();
    let mut command = std::process::Command::new(browser()?);
    // While it loads, the hidden browser gives way to the screen: its start takes every core for ten seconds.
    #[cfg(windows)]
    if hidden { std::os::windows::process::CommandExt::creation_flags(&mut command, windows_sys::Win32::System::Threading::BELOW_NORMAL_PRIORITY_CLASS); }
    let mut child = command
        .arg(format!("--user-data-dir={}", profile.display()))
        .arg(format!("--remote-debugging-port={port}"))
        .args(["--remote-debugging-address=127.0.0.1", "--remote-allow-origins=*", "--no-first-run", "--no-default-browser-check",
            "--window-size=520,760", "--disable-background-timer-throttling", "--disable-backgrounding-occluded-windows",
            "--disable-renderer-backgrounding", "--disable-features=CalculateNativeWinOcclusion,IntensiveWakeUpThrottling",
            "--autoplay-policy=no-user-gesture-required", "--disable-extensions", "--disable-sync", "--disable-default-apps",
            "--renderer-process-limit=2"])
        .args(if hidden { &["--window-position=-32000,-32000", "--blink-settings=imagesEnabled=false", "--disable-gpu"][..] } else { &["--window-position=120,80"][..] })
        .arg(format!("--app={PLAYER}{}", if hidden { "preferences" } else { "" }))
        .spawn()?;
    if !WOKEN.load(std::sync::atomic::Ordering::Relaxed) { crate::usage::since_start("Chrome démarré"); }
    // Hidden as soon as it appears, and again each time it comes back, for as long as that Chrome runs.
    if hidden {
        std::thread::spawn(move || {
            let (pid, started) = (child.id(), Instant::now());
            while matches!(child.try_wait(), Ok(None)) {
                let early = started.elapsed() < Duration::from_secs(10);
                // Past the start, a window to hide again is worth knowing about.
                if hide_windows(pid) && !early { log("fenêtre de Chrome réapparue, recachée"); }
                let age = started.elapsed().as_secs();
                std::thread::sleep(Duration::from_millis(if age < 3 { 2 } else if early { 25 } else { 500 }));
            }
        });
    }
    let address = format!("http://127.0.0.1:{port}");
    let until = Instant::now() + Duration::from_secs(30);
    while Instant::now() < until {
        // Windows takes about two seconds to refuse a port nobody listens on yet: asked briefly first.
        if std::net::TcpStream::connect_timeout(&([127, 0, 0, 1], port).into(), Duration::from_millis(100)).is_ok()
            && get(&format!("{address}/json/version")).is_ok() { return Ok(address); }
        std::thread::sleep(Duration::from_millis(40));
    }
    Err("Chrome ne répond pas : fermez l'autre Melodix puis réessayez".into())
}

fn page_socket(address: &str) -> Result<String> {
    let until = Instant::now() + Duration::from_secs(15);
    while Instant::now() < until {
        let list = get(&format!("{address}/json/list"))?;
        let page = list.as_array().into_iter().flatten()
            .find(|t| t["type"] == "page" && t["url"].as_str().is_some_and(|u| u.contains("spotify.com")));
        if let Some(url) = page.and_then(|p| p["webSocketDebuggerUrl"].as_str()) { return Ok(url.to_string()); }
        std::thread::sleep(Duration::from_millis(40));
    }
    Err("la page Spotify ne s'ouvre pas".into())
}

/** Asks Chrome to close and sees that it does. Leaving at once lost the order: the socket was dropped
    with messages still unread, and Windows then throws away what was just sent. */
fn close_browser(page: &mut Cdp) -> Result<()> {
    page.send("Browser.close", json!({}))?;
    let until = Instant::now() + Duration::from_secs(3);
    // Read until Chrome hangs up.
    while Instant::now() < until && page.next().is_ok() {}
    close_leftover(&home().join("chrome-profile"));
    Ok(())
}

/** A Chrome left over from an earlier run holds the profile: a new one would only open a window in it,
    in sight and out of reach. It is asked to close, then made to. */
#[cfg(windows)]
fn close_leftover(profile: &std::path::Path) {
    use windows_sys::Win32::Foundation::CloseHandle;
    use windows_sys::Win32::System::Threading::{OpenProcess, TerminateProcess, PROCESS_TERMINATE};
    use windows_sys::Win32::UI::WindowsAndMessaging::{FindWindowExW, GetWindowThreadProcessId, HWND_MESSAGE};
    let wide = |s: &str| s.encode_utf16().chain([0]).collect::<Vec<u16>>();
    let (class, title) = (wide("Chrome_MessageWindow"), wide(&profile.display().to_string()));
    // Chrome names a hidden window after its profile: ours, and no other browser of the user's.
    let holder = || {
        // SAFETY: both strings end in a zero and live through the call; the pid is a local.
        unsafe {
            let window = FindWindowExW(HWND_MESSAGE, std::ptr::null_mut(), class.as_ptr(), title.as_ptr());
            if window.is_null() { return None; }
            let mut pid = 0;
            GetWindowThreadProcessId(window, &mut pid);
            (pid != 0).then_some(pid)
        }
    };
    if holder().is_none() { return; }
    log("un Chrome de Melodix était resté ouvert : fermeture");
    // Its debugging port, as it wrote it down itself.
    if let Some(port) = std::fs::read_to_string(profile.join("DevToolsActivePort")).ok().and_then(|t| active_port(&t)) {
        if let Some(url) = get(&format!("http://127.0.0.1:{port}/json/version")).ok().and_then(|v| v["webSocketDebuggerUrl"].as_str().map(str::to_string)) {
            if let Ok(mut browser) = Cdp::open(&url) { let _ = browser.send("Browser.close", json!({})); }
        }
    }
    for _ in 0..20 {
        if holder().is_none() { return; }
        std::thread::sleep(Duration::from_millis(100));
    }
    if let Some(pid) = holder() {
        // SAFETY: the handle is checked before use and closed after.
        unsafe {
            let process = OpenProcess(PROCESS_TERMINATE, 0, pid);
            if !process.is_null() { TerminateProcess(process, 0); CloseHandle(process); }
        }
        std::thread::sleep(Duration::from_secs(1));
    }
}
#[cfg(not(windows))]
fn close_leftover(_: &std::path::Path) {}

/** [root] and every process started by it, from a list of (process, parent). */
#[cfg(any(windows, test))]
fn family(root: u32, all: &[(u32, u32)]) -> Vec<u32> {
    let mut found = vec![root];
    let mut at = 0;
    while at < found.len() {
        let parent = found[at];
        found.extend(all.iter().filter(|(pid, of)| *of == parent && *pid != 0).map(|(pid, _)| *pid).filter(|pid| !found.contains(pid)).collect::<Vec<_>>());
        at += 1;
    }
    found
}

/** The browser and everything it started. */
#[cfg(windows)]
fn processes(browser: u32) -> Vec<u32> {
    use windows_sys::Win32::Foundation::{CloseHandle, INVALID_HANDLE_VALUE};
    use windows_sys::Win32::System::Diagnostics::ToolHelp::{CreateToolhelp32Snapshot, Process32FirstW, Process32NextW, PROCESSENTRY32W, TH32CS_SNAPPROCESS};
    let mut all = Vec::new();
    // SAFETY: the snapshot is checked and closed; the entry is a local of the size it states.
    unsafe {
        let snapshot = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0);
        if snapshot == INVALID_HANDLE_VALUE { return Vec::new(); }
        let mut entry: PROCESSENTRY32W = std::mem::zeroed();
        entry.dwSize = std::mem::size_of::<PROCESSENTRY32W>() as u32;
        let mut more = Process32FirstW(snapshot, &mut entry);
        while more != 0 {
            all.push((entry.th32ProcessID, entry.th32ParentProcessID));
            more = Process32NextW(snapshot, &mut entry);
        }
        CloseHandle(snapshot);
    }
    family(browser, &all)
}

/** A ceiling of [cap] MB on what Chrome keeps in memory (0: none), shared as its processes need: Windows
    then sets aside only what goes over, the least used first. Gives the megabytes held. */
#[cfg(windows)]
fn limit_memory(browser: u32, cap: u32) -> u64 {
    use windows_sys::Win32::Foundation::CloseHandle;
    use windows_sys::Win32::System::Memory::{SetProcessWorkingSetSizeEx, QUOTA_LIMITS_HARDWS_MAX_DISABLE, QUOTA_LIMITS_HARDWS_MAX_ENABLE, QUOTA_LIMITS_HARDWS_MIN_DISABLE};
    use windows_sys::Win32::System::ProcessStatus::{K32GetProcessMemoryInfo, PROCESS_MEMORY_COUNTERS};
    use windows_sys::Win32::System::Threading::{OpenProcess, PROCESS_QUERY_LIMITED_INFORMATION, PROCESS_SET_QUOTA};
    let mut open = Vec::new();
    for pid in processes(browser) {
        // SAFETY: the handle is checked before use and closed below; the counters are a local of the size passed.
        unsafe {
            let process = OpenProcess(PROCESS_SET_QUOTA | PROCESS_QUERY_LIMITED_INFORMATION, 0, pid);
            if process.is_null() { continue; }
            let mut held: PROCESS_MEMORY_COUNTERS = std::mem::zeroed();
            K32GetProcessMemoryInfo(process, &mut held, std::mem::size_of::<PROCESS_MEMORY_COUNTERS>() as u32);
            // What it asked for (not what it holds, which the ceiling itself changes).
            open.push((process, held.PagefileUsage as u64, held.WorkingSetSize as u64));
        }
    }
    let asked: Vec<u64> = open.iter().map(|p| p.1).collect();
    let total = open.iter().map(|p| p.2).sum::<u64>() >> 20;
    for ((process, ..), share) in open.into_iter().zip(shares((cap as u64) << 20, &asked)) {
        // SAFETY: a handle opened above, used and closed once.
        unsafe {
            if cap == 0 { SetProcessWorkingSetSizeEx(process, 2 << 20, 1 << 30, QUOTA_LIMITS_HARDWS_MAX_DISABLE | QUOTA_LIMITS_HARDWS_MIN_DISABLE); }
            else { SetProcessWorkingSetSizeEx(process, 2 << 20, share as usize, QUOTA_LIMITS_HARDWS_MAX_ENABLE | QUOTA_LIMITS_HARDWS_MIN_DISABLE); }
            CloseHandle(process);
        }
    }
    total
}
#[cfg(not(windows))]
fn limit_memory(_: u32, _: u32) -> u64 { 0 }

/** [cap] bytes divided in proportion to [asked], no process under 24 MB. */
#[cfg(any(windows, test))]
fn shares(cap: u64, asked: &[u64]) -> Vec<u64> {
    let total = asked.iter().sum::<u64>().max(1) as u128;
    asked.iter().map(|&a| ((cap as u128 * a as u128 / total) as u64).max(24 << 20)).collect()
}

/** Windows takes back the memory the player holds without using it: what it needs again comes back.
    Gives the megabytes held before and just after, and the processor time Chrome has used so far (ms). */
#[cfg(windows)]
fn trim_memory(browser: u32) -> (u64, u64, u64) {
    use windows_sys::Win32::Foundation::{CloseHandle, FILETIME};
    use windows_sys::Win32::System::ProcessStatus::{K32EmptyWorkingSet, K32GetProcessMemoryInfo, PROCESS_MEMORY_COUNTERS};
    use windows_sys::Win32::System::Threading::{GetProcessTimes, OpenProcess, PROCESS_QUERY_LIMITED_INFORMATION, PROCESS_SET_QUOTA};
    let (mut before, mut after, mut used) = (0u64, 0u64, 0u64);
    for pid in processes(browser) {
        // SAFETY: the handle is checked before use and closed after; the counters are a local of the size passed.
        unsafe {
            let process = OpenProcess(PROCESS_SET_QUOTA | PROCESS_QUERY_LIMITED_INFORMATION, 0, pid);
            if process.is_null() { continue; }
            let size = std::mem::size_of::<PROCESS_MEMORY_COUNTERS>() as u32;
            let mut held: PROCESS_MEMORY_COUNTERS = std::mem::zeroed();
            if K32GetProcessMemoryInfo(process, &mut held, size) != 0 { before += held.WorkingSetSize as u64; }
            K32EmptyWorkingSet(process);
            let zero = FILETIME { dwLowDateTime: 0, dwHighDateTime: 0 };
            let (mut c, mut e, mut k, mut u) = (zero, zero, zero, zero);
            if GetProcessTimes(process, &mut c, &mut e, &mut k, &mut u) != 0 {
                used += [k, u].iter().map(|t| ((t.dwHighDateTime as u64) << 32 | t.dwLowDateTime as u64) / 10_000).sum::<u64>();
            }
            if K32GetProcessMemoryInfo(process, &mut held, size) != 0 { after += held.WorkingSetSize as u64; }
            CloseHandle(process);
        }
    }
    (before >> 20, after >> 20, used)
}
#[cfg(not(windows))]
fn trim_memory(_: u32) -> (u64, u64, u64) { (0, 0, 0) }

#[cfg(windows)]
fn usual_priority(browser: u32) {
    use windows_sys::Win32::Foundation::CloseHandle;
    use windows_sys::Win32::System::Threading::{OpenProcess, SetPriorityClass, NORMAL_PRIORITY_CLASS, PROCESS_SET_INFORMATION};
    for pid in processes(browser) {
        // SAFETY: the handle is checked before use and closed after.
        unsafe {
            let process = OpenProcess(PROCESS_SET_INFORMATION, 0, pid);
            if process.is_null() { continue; }
            SetPriorityClass(process, NORMAL_PRIORITY_CLASS);
            CloseHandle(process);
        }
    }
}
#[cfg(not(windows))]
fn usual_priority(_: u32) {}

/** Keeps this program's windows off the screen while Windows treats them as shown (`false` shows them). */
#[cfg(windows)]
pub fn cloak(on: bool) {
    use windows_sys::Win32::Foundation::{BOOL, HWND, LPARAM};
    use windows_sys::Win32::Graphics::Dwm::{DwmSetWindowAttribute, DWMWA_CLOAK};
    use windows_sys::Win32::UI::WindowsAndMessaging::{EnumWindows, GetWindowThreadProcessId};
    unsafe extern "system" fn each(window: HWND, on: LPARAM) -> BOOL {
        let mut owner = 0;
        GetWindowThreadProcessId(window, &mut owner);
        if owner == std::process::id() {
            let on = on as BOOL;
            DwmSetWindowAttribute(window, DWMWA_CLOAK as u32, &on as *const BOOL as *const _, std::mem::size_of::<BOOL>() as u32);
        }
        1
    }
    // SAFETY: the callback only reads the value passed, and calls back on this thread.
    unsafe { EnumWindows(Some(each), on as LPARAM); }
}
#[cfg(not(windows))]
pub fn cloak(_: bool) {}

/** The port on the first line of Chrome's DevToolsActivePort file. */
#[cfg(any(windows, test))]
fn active_port(file: &str) -> Option<u16> { file.lines().next()?.trim().parse().ok() }

#[cfg(windows)]
pub fn hide_windows(pid: u32) -> bool {
    use windows_sys::Win32::Foundation::{BOOL, HWND, LPARAM};
    use windows_sys::Win32::UI::WindowsAndMessaging::{EnumWindows, GetClassNameW, GetWindowLongPtrW, GetWindowThreadProcessId, IsWindowVisible, SetWindowLongPtrW, ShowWindow, GWL_EXSTYLE, SW_HIDE, WS_EX_APPWINDOW, WS_EX_TOOLWINDOW};
    // The browser asked about, and whether a window of its was in sight.
    unsafe extern "system" fn each(window: HWND, asked: LPARAM) -> BOOL {
        let asked = &mut *(asked as *mut (u32, bool));
        let mut owner = 0;
        GetWindowThreadProcessId(window, &mut owner);
        if owner == asked.0 {
            // A tool window gets no taskbar button: set as soon as Chrome creates it, before it shows.
            let mut class = [0u16; 32];
            let length = GetClassNameW(window, class.as_mut_ptr(), class.len() as i32).max(0) as usize;
            if String::from_utf16_lossy(&class[..length]) == "Chrome_WidgetWin_1" {
                let style = GetWindowLongPtrW(window, GWL_EXSTYLE);
                let tool = (style | WS_EX_TOOLWINDOW as isize) & !(WS_EX_APPWINDOW as isize);
                if style != tool { SetWindowLongPtrW(window, GWL_EXSTYLE, tool); }
            }
            if IsWindowVisible(window) != 0 { ShowWindow(window, SW_HIDE); asked.1 = true; }
        }
        1
    }
    let mut asked = (pid, false);
    // SAFETY: the pointer is to a local that outlives the enumeration, which calls back on this thread.
    unsafe { EnumWindows(Some(each), &mut asked as *mut (u32, bool) as LPARAM); }
    asked.1
}
#[cfg(not(windows))]
pub fn hide_windows(_: u32) -> bool { false }

fn browser_pid(address: &str) -> Option<u32> {
    let version = get(&format!("{address}/json/version")).ok()?;
    let info = Cdp::open(version["webSocketDebuggerUrl"].as_str()?).ok()?.ask("SystemInfo.getProcessInfo", json!({})).ok()?;
    info["processInfo"].as_array()?.iter().find(|p| p["type"] == "browser")?["id"].as_u64().map(|i| i as u32)
}

/** Local songs and radio: a second tab of the same hidden browser. */
#[derive(Default)]
struct Player { tab: Option<Cdp>, playing: bool }

impl Player {
    fn play(&mut self, address: &str, url: Option<&str>) -> Result<()> {
        self.playing = false;
        let Some(url) = url else {
            if let Some(tab) = self.tab.as_mut() { tab.send("Page.navigate", json!({ "url": "about:blank" }))?; }
            return Ok(());
        };
        if self.tab.is_none() {
            let version = get(&format!("{address}/json/version"))?;
            let mut browser = Cdp::open(version["webSocketDebuggerUrl"].as_str().ok_or("pas de navigateur")?)?;
            let target = browser.ask("Target.createTarget", json!({ "url": "about:blank", "newWindow": true, "left": -32000, "top": -32000 }))?;
            let id = target["targetId"].as_str().ok_or("pas d'onglet")?;
            let mut tab = Cdp::open(&format!("{}/devtools/page/{id}", address.replace("http", "ws")))?;
            tab.ask("Emulation.setFocusEmulationEnabled", json!({ "enabled": true }))?;
            self.tab = Some(tab);
        }
        if let Some(tab) = self.tab.as_mut() {
            tab.ask("Page.navigate", json!({ "url": url }))?;
            tab.send("Runtime.evaluate", json!({ "expression": "setTimeout(() => document.querySelector('video,audio')?.play(), 500)" }))?;
            self.playing = true;
        }
        Ok(())
    }

    /** True once, when what played reached its end. */
    fn ended(&mut self) -> bool {
        let (true, Some(tab)) = (self.playing, self.tab.as_mut()) else { return false };
        let done = tab.ask("Runtime.evaluate", json!({ "expression": "!!document.querySelector('video,audio')?.ended", "returnByValue": true }))
            .is_ok_and(|v| v["result"]["value"] == true);
        if done { self.playing = false; }
        done
    }
}

/** One line in rust.log, which the diagnostic button shows. */
pub fn log(line: &str) {
    use std::io::Write;
    let file = home().join("rust.log");
    let big = std::fs::metadata(&file).is_ok_and(|m| m.len() > 1_000_000);
    if let Ok(mut f) = std::fs::OpenOptions::new().create(true).write(true).append(!big).truncate(big).open(file) {
        let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_secs());
        let _ = writeln!(f, "{now} {line}");
    }
}

/** Where the answer to a question goes; a refused one leaves an empty screen, not a wait without end. */
fn answer(state: &mut State, what: Fetch, ok: bool, value: &Value) {
    use std::sync::Arc;
    match what {
        Fetch::Home => if ok { state.home = crate::home::parse(value).map(Arc::new) },
        // An answer for a folder since left is dropped.
        Fetch::Library(folder, offset) => if folder == state.folder && !(!ok && offset == 0 && state.library.is_some()) {
            if ok && offset == 0 && folder.is_empty() { crate::kept::save(&crate::kept::folder(), "library", value); }
            let (cards, next) = if ok { crate::home::parse_library(value, offset) } else { Default::default() };
            let mut all = state.library.as_deref().filter(|_| offset > 0).cloned().unwrap_or_default();
            all.extend(cards);
            (state.library, state.library_more) = (Some(Arc::new(all)), next);
        },
        Fetch::Discography(uri) => if uri == state.artist_of { state.discography = Some(Arc::new(if ok { crate::home::parse_discography(value) } else { Vec::new() })) },
        Fetch::Search => state.found = Some(Arc::new(if ok { crate::home::parse_search(value) } else { Vec::new() })),
        Fetch::Volume => if ok { state.volume = value.as_f64().map(|v| v as f32) },
        // An answer for a list since left is dropped.
        Fetch::Tracks(uri, offset) => if uri == state.opened && !(!ok && offset == 0 && state.tracks.is_some()) {
            if ok && offset == 0 { crate::kept::save(&crate::kept::folder(), &uri, value); }
            if ok && offset == 0 && uri.contains(":playlist:") { state.about = Some((uri.clone(), crate::detail::about(value))); }
            let page = if ok { crate::detail::parse(&uri, offset, value) } else { Default::default() };
            let mut tracks = state.tracks.as_deref().filter(|_| offset > 0).cloned().unwrap_or_default();
            tracks.extend(page.tracks);
            (state.tracks, state.more) = (Some(Arc::new(tracks)), page.next);
        },
        Fetch::Recommended(uri) => {
            if !ok { log(&format!("titres recommandés refusés : {value}")); }
            state.recommended = Some((uri, Arc::new(if ok { crate::detail::parse_recommended(value) } else { Vec::new() })));
        }
        Fetch::Liked(uris) => if ok {
            let liked = Arc::make_mut(&mut state.liked);
            for (uri, yes) in uris.iter().zip(value.as_array().into_iter().flatten()) {
                if yes == true { liked.insert(uri.clone()); } else { liked.remove(uri); }
            }
        },
        Fetch::Queue => state.queue = Some(Arc::new(if ok { crate::detail::parse_queue(value) } else { Default::default() })),
        Fetch::Artist(uri) => if uri == state.artist_of { state.artist = Some(Arc::new(if ok { crate::extra::parse_artist(value) } else { Default::default() })) },
        Fetch::News => state.news = Some(Arc::new(if ok { crate::home::parse_news(value) } else { Vec::new() })),
        Fetch::Profile => if ok { state.profile = Some(crate::home::parse_profile(value)) },
        Fetch::Categories => state.categories = Some(Arc::new(if ok { crate::home::parse_categories(value) } else { Vec::new() })),
        Fetch::Category => state.category = Some(Arc::new(if ok { crate::home::parse_category(value) } else { Default::default() })),
        Fetch::Devices => state.devices = Some(Arc::new(if ok { crate::extra::parse_devices(value) } else { Vec::new() })),
        Fetch::Change(done) => state.notice = Some((if ok { done.to_string() } else { "Spotify a refusé".to_string() }, Instant::now())),
    }
}

/** What a message of the page changes in what is shown. */
pub fn apply(state: &mut State, message: &Value) {
    // A page just loaded has no song yet: the last one stays on screen.
    if message["type"] != "state" || message["state"]["track"].is_null() { return; }
    let s = &message["state"];
    state.uri = s["track"]["uri"].as_str().unwrap_or_default().to_string();
    state.context = s["contextUri"].as_str().unwrap_or_default().to_string();
    state.artist_uri = s["track"]["artists"][0]["uri"].as_str().unwrap_or_default().to_string();
    state.album = s["track"]["album"]["name"].as_str().unwrap_or_default().to_string();
    state.album_uri = s["track"]["album"]["uri"].as_str().unwrap_or_default().to_string();
    state.title = crate::home::plain(s["track"]["name"].as_str().unwrap_or_default());
    state.image = crate::home::cover_url(s["track"]["image"].as_str().unwrap_or_default());
    state.artists = s["track"]["artists"].as_array().into_iter().flatten()
        .filter_map(|a| a["name"].as_str()).collect::<Vec<_>>().join(", ");
    state.paused = s["isPaused"].as_bool().unwrap_or(true);
    state.shuffle = s["shuffle"].as_bool().unwrap_or(false);
    state.repeat = s["repeat"].as_u64().unwrap_or(0) as usize;
    state.position = s["positionMs"].as_f64().unwrap_or(0.0);
    state.timestamp = s["timestamp"].as_f64().unwrap_or(0.0);
    state.duration = s["durationMs"].as_f64().unwrap_or(0.0);
    state.status = "Choisissez un titre dans Spotify".into();
}

/** Drives Chrome until told to leave. True: asleep, Chrome is closed and the next command should bring it back.
    [first] is the command that woke it. */
pub fn run(state: &Mutex<State>, commands: &Receiver<Command>, first: Option<Command>, repaint: impl Fn()) -> Result<bool> {
    // What was asked before the page could answer waits here.
    let mut held: std::collections::VecDeque<Command> = first.into_iter().collect();
    let marker = home().join("signed-in");
    let hidden = marker.exists();
    state.lock().unwrap().stage = 1;
    repaint();
    let address = launch(hidden)?;
    state.lock().unwrap().stage = 2;
    repaint();
    if !WOKEN.load(std::sync::atomic::Ordering::Relaxed) { crate::usage::since_start("Chrome lancé"); }
    let socket = page_socket(&address)?;
    if !WOKEN.load(std::sync::atomic::Ordering::Relaxed) { crate::usage::since_start("page de Spotify ouverte"); }
    state.lock().unwrap().stage = 3;
    repaint();
    // The page's own frame has the target's id: the small frames inside it are not a reload.
    let main_frame = socket.rsplit('/').next().unwrap_or_default().to_string();
    let mut page = Cdp::open(&socket)?;
    page.send("Runtime.enable", json!({}))?;
    page.send("Page.enable", json!({}))?;
    // Intercept only known ad/tracker URLs and the playback-state response; never pause all traffic.
    page.send("Fetch.enable", json!({ "patterns": crate::adblock::patterns() }))?;
    // Chrome loads no sound in a page nobody sees: the page is told it is in front.
    page.send("Emulation.setFocusEmulationEnabled", json!({ "enabled": true }))?;
    page.send("Runtime.addBinding", json!({ "name": "__mspHostPost" }))?;
    // Port uSpot's page-world hook before the next navigation, and attach it to the current document too.
    let uspot_script = format!("{}\n{}\n{}", USPOT_RELAY, USPOT_AD_BREAK, USPOT_HOOK);
    page.send("Page.addScriptToEvaluateOnNewDocument", json!({ "source": uspot_script }))?;
    page.send("Runtime.evaluate", json!({ "expression": uspot_script, "awaitPromise": false, "returnByValue": true }))?;
    let silent_mp4_b64 = USPOT_SILENT_MP4_B64.lines().collect::<String>();
    let silent_mp4_padding = silent_mp4_b64.chars().rev().take_while(|c| *c == '=').count();
    let silent_mp4_len = silent_mp4_b64.len().saturating_mul(3) / 4 - silent_mp4_padding;
    let pid = browser_pid(&address);
    if hidden { pid.into_iter().for_each(|p| { hide_windows(p); }); }
    let (mut ready, mut signed, mut calls) = (false, false, 0u64);
    // Times Chrome answered with no session, while it was expected to have one.
    let mut unsigned = 0;
    // What each pending question is for; home is asked again until it answers.
    let mut asked = std::collections::HashMap::<u64, Fetch>::new();
    let mut home_asked = None::<Instant>;
    // The last home page is shown at once by the next start; this is the one that brings it up to date.
    let (mut home_id, mut got_home, mut cookie_id) = (0u64, false, 0u64);
    let started = Instant::now();
    // The buttons' orders not yet answered, to name the one refused.
    let mut orders = std::collections::HashMap::<u64, (&'static str, Value, u8)>::new();
    let mut again: Vec<(Instant, &'static str, Value, u8)> = Vec::new();
    let script = |id: u64, method: &str, args: &Value| format!("window.Myspoti && window.Myspoti.call({id}, '{method}', {args}).catch(() => {{}})");
    let mut tick = Instant::now() - Duration::from_secs(5);
    let mut player = Player::default();
    let mut counter = crate::history::Counter::default();
    let history = home().join("listens.jsonl");
    let mut listened = Instant::now();
    // Chrome is left alone while it loads: squeezed then, it spends the whole first minute reading itself back
    // from the disk (49 s of processor in 60 measured), and the whole PC stutters with it.
    let born = Instant::now();
    let mut busy = Instant::now();
    let mut preload = None::<Instant>;
    let mut list_asked = None::<Instant>;
    // Lightened as soon as the home page is in, again shortly after, then every half minute.
    // The ceiling in force, and when it was last shared out.
    let (mut capped, mut capped_at) = (0u32, Instant::now());
    let (mut trimmed, mut trims, mut noted) = (Instant::now(), 0u32, (Instant::now(), 0u64));
    let (mut reported, mut before) = (Instant::now(), crate::usage::now());
    // The question "is the page script still there?" being answered.
    let mut probe = 0u64;
    // CDP command id -> paused track-playback response metadata.
    let mut response_bodies = std::collections::HashMap::<u64, (String, u64, Vec<Value>)>::new();
    // Read the plan through Spotify GraphQL (the Android AccountPlan source of truth).
    let (mut premium_call, mut premium, mut premium_checked, mut premium_call_at) = (0u64, None::<bool>, Instant::now() - Duration::from_secs(61), Instant::now());
    let mut premium_logged = None::<bool>;
    // Local Web Player ads cannot be skipped reliably: mute only while the bridge reports an ad.
    let mut ad_muted = false;
    let mut last_ad_log = Instant::now() - Duration::from_secs(30);
    // Skip an ad as soon as the Web Player reports it, instead of only muting it.
    let mut last_ad_skip = Instant::now() - Duration::from_secs(10);
    // Last-resort next-track fallback when Spotify makes both advance and skip_next lead to an ad.
    let mut pending_ad = None::<(String, String)>;
    // IDs collected by uSpot's page hook; only validated IDs are retained (max 32).
    let mut ad_audio_ids = Vec::<String>::new();
    let mut ad_break_active = false;
    let mut eased = true;
    loop {
        let next = match held.pop_front() {
            Some(command) if ready => Ok(command),
            waiting => { if let Some(command) = waiting { held.push_front(command); } commands.try_recv() }
        };
        if let Ok(command) = &next {
            let waited = matches!(command, Command::Change(..) | Command::Call("player.play" | "player.next" | "player.previous" | "player.resume" | "player.seek" | "queue.skipTo", _)
                | Command::Fetch(Fetch::Tracks(..) | Fetch::Search | Fetch::Artist(_) | Fetch::Library(..) | Fetch::Home | Fetch::Category | Fetch::Discography(_) | Fetch::Queue | Fetch::News, _));
            if waited { busy = Instant::now() + Duration::from_secs(12); }
            if matches!(command, Command::Fetch(Fetch::Tracks(_, 0), _)) { list_asked.get_or_insert_with(Instant::now); }
        }
        match next {
            Ok(command) if !ready && !matches!(command, Command::Quit | Command::SignOut | Command::Sleep) => held.push_back(command),
            Ok(Command::Sleep) => {
                if let Some(l) = counter.finish() { crate::history::add(&history, &l); }
                keep(&state.lock().unwrap());
                close_browser(&mut page)?;
                // The profile must be free before the next start.
                std::thread::sleep(Duration::from_secs(2));
                WOKEN.store(true, std::sync::atomic::Ordering::Relaxed);
                return Ok(true);
            }
            Ok(Command::Call(method, args)) => {
                calls += 1;
                orders.insert(calls, (method, args.clone(), 0));
                page.send("Runtime.evaluate", json!({ "expression": script(calls, method, &args) }))?;
            }
            Ok(Command::Fetch(what, args)) => {
                calls += 1;
                let method = match what { Fetch::Liked(_) => "library.contains", Fetch::Queue => "player.queue", Fetch::Devices => "service.call", Fetch::Recommended(_) => "playlist.recommend", _ => "gql.query" };
                asked.insert(calls, what);
                page.send("Runtime.evaluate", json!({ "expression": script(calls, method, &args) }))?;
            }
            Ok(Command::Change(args, method, done)) => {
                calls += 1;
                // A playlist's changes go through gql, its creation through a service.
                let method = if args["operation"] == "mutation" { "gql.query" } else { method };
                asked.insert(calls, Fetch::Change(done));
                page.send("Runtime.evaluate", json!({ "expression": script(calls, method, &args) }))?;
            }
            Ok(Command::Audio(url)) => {
                if let Err(e) = player.play(&address, url.as_deref()) { log(&format!("lecture locale : {e}")); }
                if let Some(pid) = pid { if hidden { hide_windows(pid); } }
            }
            Ok(Command::SignOut) => {
                page.send("Network.clearBrowserCookies", json!({}))?;
                let _ = std::fs::remove_file(&marker);
                let _ = std::fs::remove_file(home().join(KEPT_HOME));
                let _ = std::fs::remove_file(home().join(KEPT_SONG));
                let _ = std::fs::remove_dir_all(crate::covers::folder());
                let _ = std::fs::remove_dir_all(crate::kept::folder());
                close_browser(&mut page)?;
                return Err("déconnecté, relancez Melodix pour vous reconnecter".into());
            }
            // Asked from the launch screen after a failure: this player is already running.
            Ok(Command::Retry) => {}
            Ok(Command::Quit) => {
                if let Some(l) = counter.finish() { crate::history::add(&history, &l); }
                keep(&state.lock().unwrap());
                close_browser(&mut page)?;
                return Ok(false);
            }
            Err(std::sync::mpsc::TryRecvError::Disconnected) => return Ok(false),
            Err(_) => {}
        }
        // Set when changed, and shared out again now and then: Chrome's processes come and go.
        if preload.is_some_and(|at| Instant::now() > at) && ready && !state.lock().unwrap().paused {
            preload = None;
            calls += 1;
            page.send("Runtime.evaluate", json!({ "expression": script(calls, "player.preloadNext", &json!({})) }))?;
        }
        let loaded = born.elapsed() > Duration::from_secs(60) && Instant::now() > busy;
        let cap = if loaded { state.lock().unwrap().cap } else { 0 };
        // Loaded, it gets its usual turn back, so that music holds behind a game.
        if (got_home || loaded) && eased { eased = false; pid.into_iter().for_each(usual_priority); }
        if got_home && hidden && (cap != capped || (cap != 0 && capped_at.elapsed() > Duration::from_secs(30))) {
            if let Some(pid) = pid {
                let held = limit_memory(pid, cap);
                if cap != capped { log(&format!("limite de mémoire de Chrome : {cap} Mo (0 : aucune), {held} Mo tenus avant")); }
                (capped, capped_at) = (cap, Instant::now());
            }
        }
        // Not while music plays, unless asked: what Chrome needs to play would only be paged out and read back.
        // Quiet, nothing is touched again: emptying often costs next to nothing.
        let pause = Duration::from_secs(match trims { 0 => 1, 1 => 4, _ if state.lock().unwrap().paused => 10, _ => 30 });
        let wanted = { let s = state.lock().unwrap(); s.trim && (s.paused || s.trim_playing) };
        if loaded && got_home && hidden && wanted && trimmed.elapsed() > pause {
            trimmed = Instant::now();
            if let Some(pid) = pid {
                let (held, left, used) = trim_memory(pid);
                // Once a minute, with what all this costs in processor time.
                if trims < 3 || noted.0.elapsed() > Duration::from_secs(60) {
                    log(&format!("mémoire de Chrome : {held} Mo, {left} Mo après allègement ; son processeur : {} ms en {} s", used.saturating_sub(noted.1), noted.0.elapsed().as_secs()));
                    noted = (Instant::now(), used);
                }
                trims += 1;
            }
        }
        if reported.elapsed() > Duration::from_secs(60) {
            reported = Instant::now();
            let after = crate::usage::now();
            log(&crate::usage::line(before, after, std::mem::take(&mut page.seen)));
            before = after;
        }
        // Twice a second: what is heard is counted, and a local song's end looked for.
        if listened.elapsed() > Duration::from_millis(500) {
            listened = Instant::now();
            let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64);
            let (song, duration, paused) = {
                let s = state.lock().unwrap();
                let song = crate::history::Listen { uri: s.uri.clone(), title: s.title.clone(), artists: s.artists.split(", ").map(str::to_string).collect(),
                    artist_uri: s.artist_uri.clone(), album: s.album.clone(), album_uri: s.album_uri.clone(), cover: s.image.clone(), ..Default::default() };
                (song, s.duration as u64, s.paused)
            };
            if let Some(l) = counter.on(now, (!song.uri.is_empty()).then_some((&song, duration)), paused) { crate::history::add(&history, &l); }
            if player.ended() { state.lock().unwrap().ended += 1; repaint(); }
        }
        // The script put back in a new page, and the sign-in looked for: often while starting, then every 2 s.
        let every = if !ready && started.elapsed() < Duration::from_secs(30) { 150 } else { 2000 };
        if tick.elapsed() > Duration::from_millis(every) {
            tick = Instant::now();
            // The whole script (37 KB) goes only to a page without it; one that has it is just asked.
            if ready {
                probe = page.send("Runtime.evaluate", json!({ "expression": "!!window.Myspoti", "returnByValue": true }))?;
            } else {
                page.send("Runtime.evaluate", json!({ "expression": format!("if (location.host === 'open.spotify.com') {{ window.__mspPage = 0; window.__mspReannounce = true; {BRIDGE} }}") }))?;
            }
            // Answered below, among the other messages: waiting for it here lost the page's "ready".
            if !signed { cookie_id = page.send("Network.getCookies", json!({ "urls": [PLAYER] }))?; }
            if signed && ready {
                let _ = std::fs::write(&marker, "");
                pid.into_iter().for_each(|p| { hide_windows(p); });
            }
            if premium_call != 0 && premium_call_at.elapsed() > Duration::from_secs(20) {
                premium_call = 0;
                premium_checked = Instant::now() - Duration::from_secs(61);
                log("accountAttributes sans réponse : nouvelle tentative");
            }
            if signed && ready && premium_call == 0 && premium_checked.elapsed() >= Duration::from_secs(60) {
                premium_checked = Instant::now();
                calls += 1;
                premium_call = calls;
                premium_call_at = Instant::now();
                let request = crate::home::query("accountAttributes", json!({}));
                page.send("Runtime.evaluate", json!({ "expression": script(calls, "gql.query", &request) }))?;
            }
        }
        while let Some(due) = again.iter().position(|a| ready && a.0 <= Instant::now()) {
            let (_, method, args, tries) = again.remove(due);
            calls += 1;
            page.send("Runtime.evaluate", json!({ "expression": script(calls, method, &args) }))?;
            orders.insert(calls, (method, args, tries));
        }
        // As soon as both are known, not at the next tick.
        if signed && ready && !got_home && home_asked.is_none_or(|t| t.elapsed() > Duration::from_secs(20)) {
            calls += 1;
            (home_id, home_asked) = (calls, Some(Instant::now()));
            asked.insert(calls, Fetch::Home);
            page.send("Runtime.evaluate", json!({ "expression": script(calls, "gql.query", &crate::home::home_request("")) }))?;
            // The level the page plays at, for the slider.
            calls += 1;
            asked.insert(calls, Fetch::Volume);
            page.send("Runtime.evaluate", json!({ "expression": script(calls, "volume.get", &json!({})) }))?;
        }
        if let Some(m) = page.next()? {
            if let Some((request_id, status, mut headers)) = m["id"].as_u64().and_then(|id| response_bodies.remove(&id)) {
                let encoded = m["result"]["base64Encoded"].as_bool().unwrap_or(false);
                let body = m["result"]["body"].as_str().unwrap_or("");
                let decoded = if encoded {
                    use base64::Engine as _;
                    base64::engine::general_purpose::STANDARD.decode(body).ok()
                } else { Some(body.as_bytes().to_vec()) };
                let original = decoded.and_then(|bytes| String::from_utf8(bytes).ok());
                if premium == Some(false) {
                    if let Some(body) = original.as_deref() {
                        if let Some(due) = crate::adblock::ad_ahead(body) { pending_ad = Some(due); }
                    }
                }
                let rewritten = original.as_deref().map(|body| crate::adblock::without_ads(body, true));
                if let Some(body) = rewritten.filter(|body| original.as_deref().is_some_and(|before| body != before)) {
                    headers.retain(|h| !h["name"].as_str().is_some_and(|n| n.eq_ignore_ascii_case("content-length") || n.eq_ignore_ascii_case("content-encoding")));
                    use base64::Engine as _;
                    let body = base64::engine::general_purpose::STANDARD.encode(body.as_bytes());
                    page.send("Fetch.fulfillRequest", json!({ "requestId": request_id, "responseCode": status, "responseHeaders": headers, "body": body }))?;
                    log("track-playback : transition publicitaire ignorée");
                } else {
                    page.send("Fetch.continueResponse", json!({ "requestId": request_id }))?;
                }
                continue;
            }
            if m["method"] == "Fetch.requestPaused" {
                let request_id = m["params"]["requestId"].as_str().unwrap_or_default();
                let url = m["params"]["request"]["url"].as_str().unwrap_or_default();
                if !request_id.is_empty() {
                    if m["params"]["responseStatusCode"].as_u64().is_some() && url.contains("/track-playback/v1/devices/") {
                        if premium == Some(false) {
                            let command = page.send("Fetch.getResponseBody", json!({ "requestId": request_id }))?;
                            response_bodies.insert(command, (request_id.to_owned(), m["params"]["responseStatusCode"].as_u64().unwrap_or(200), m["params"]["responseHeaders"].as_array().cloned().unwrap_or_default()));
                        } else { page.send("Fetch.continueResponse", json!({ "requestId": request_id }))?; }
                    } else if premium == Some(false)
                        && m["params"]["resourceType"].as_str() == Some("Media")
                        && (crate::adblock::is_uspot_known_ad_audio_url(url)
                            || ad_audio_ids.iter().any(|id| url.contains(id))
                            || (ad_break_active && crate::adblock::is_uspot_spotify_media_url(url))) {
                        // uSpot's exact uBlock-derived rules and page-hook IDs use its original silent MP4.
                        if !silent_mp4_b64.is_empty() {
                            page.send("Fetch.fulfillRequest", json!({
                                "requestId": request_id,
                                "responseCode": 200,
                                "responseHeaders": [
                                    { "name": "Content-Type", "value": "video/mp4" },
                                    { "name": "Content-Length", "value": silent_mp4_len.to_string() },
                                    { "name": "Cache-Control", "value": "no-store" }
                                ],
                                "body": silent_mp4_b64
                            }))?;
                            log(&format!("uSpot : audio publicitaire remplacé par le silence ({})", url.split('?').next().unwrap_or(url).chars().take(110).collect::<String>()));
                        } else {
                            page.send("Fetch.continueRequest", json!({ "requestId": request_id }))?;
                        }
                    } else if premium == Some(false)
                        && crate::adblock::is_uspot_host_ad_url(url)
                        && !crate::adblock::is_uspot_static_asset(url) {
                        let is_media = m["params"]["resourceType"].as_str() == Some("Media");
                        if is_media && !silent_mp4_b64.is_empty() {
                            page.send("Fetch.fulfillRequest", json!({
                                "requestId": request_id,
                                "responseCode": 200,
                                "responseHeaders": [
                                    { "name": "Content-Type", "value": "video/mp4" },
                                    { "name": "Content-Length", "value": silent_mp4_len.to_string() },
                                    { "name": "Cache-Control", "value": "no-store" }
                                ],
                                "body": silent_mp4_b64
                            }))?;
                        } else {
                            // uSpot's instant/first-party host layers return an empty successful response for non-media.
                            page.send("Fetch.fulfillRequest", json!({
                                "requestId": request_id,
                                "responseCode": 200,
                                "responseHeaders": [
                                    { "name": "Content-Type", "value": "text/plain; charset=utf-8" },
                                    { "name": "Content-Length", "value": "0" },
                                    { "name": "Cache-Control", "value": "no-store" }
                                ],
                                "body": ""
                            }))?;
                        }
                        log(&format!("uSpot : hôte publicitaire bloqué ({}) : {}", if ad_break_active { "coupure pub" } else { "télémétrie" }, url.split('?').next().unwrap_or(url).chars().take(110).collect::<String>()));
                    } else if premium == Some(false) && crate::adblock::is_blocked(url) {
                        page.send("Fetch.failRequest", json!({ "requestId": request_id, "errorReason": "BlockedByClient" }))?;
                        log(&format!("publicité/traceur bloqué : {}", url.split('?').next().unwrap_or(url).chars().take(110).collect::<String>()));
                    } else { page.send("Fetch.continueRequest", json!({ "requestId": request_id }))?; }
                }
                continue;
            }
            if cookie_id != 0 && m["id"] == cookie_id {
                signed = m["result"]["cookies"].as_array().is_some_and(|c| c.iter().any(|c| c["name"] == "sp_dc"));
                if !signed {
                    premium = None;
                    premium_call = 0;
                    premium_logged = None;
                    state.lock().unwrap().status = "Connectez-vous dans la fenêtre Spotify".into();
                    repaint();
                    unsigned += 1;
                    // Hidden, that window can't be used: after a few answers (one alone could be early), Chrome is opened again in sight.
                    if hidden && unsigned >= 3 {
                        log("session Spotify absente : fenêtre de connexion ouverte");
                        std::fs::remove_file(&marker)?;
                        close_browser(&mut page)?;
                        std::thread::sleep(Duration::from_secs(2));
                        state.lock().unwrap().ready = false;
                        return run(state, commands, held.pop_front(), repaint);
                    }
                }
            }
            if !ready && m["method"] == "Page.domContentEventFired" { tick = Instant::now() - Duration::from_secs(5); }
            // Reloaded: the script is gone, and is put back at the next tick.
            if m["id"] == probe && m["result"]["result"]["value"] == false { ready = false; }
            if m["method"] == "Runtime.bindingCalled" {
                let message: Value = serde_json::from_str(m["params"]["payload"].as_str().unwrap_or("")).unwrap_or_default();
                if message["__uspot"] == 1 && message["kind"] == "ids" {
                    let mut next = Vec::<String>::new();
                    if let Some(values) = message["ids"].as_array() {
                        for value in values.iter().take(32) {
                            let Some(id) = value.as_str() else { continue };
                            if (8..=128).contains(&id.len())
                                && id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
                                && !next.iter().any(|seen| seen == id) {
                                next.push(id.to_owned());
                            }
                        }
                    }
                    if next != ad_audio_ids {
                        ad_audio_ids = next;
                        log(&format!("uSpot : {} identifiants audio publicitaires suivis", ad_audio_ids.len()));
                    }
                } else if message["__uspot"] == 1 && message["kind"] == "break" {
                    let active = message["active"].as_bool().unwrap_or(false);
                    if active != ad_break_active {
                        ad_break_active = active;
                        log(if active { "uSpot : coupure publicitaire détectée dans le panneau Spotify" } else { "uSpot : fin de la coupure publicitaire" });
                    }
                } else if message["__uspot"] == 1 && message["kind"] == "log" {
                    if let Some(line) = message["msg"].as_str() {
                        log(&format!("uSpot : {}", line.chars().take(180).collect::<String>()));
                    }
                }
                if message["type"] == "ready" {
                    if !ready && !got_home && !WOKEN.load(std::sync::atomic::Ordering::Relaxed) { crate::usage::since_start("lecteur prêt"); }
                    ready = true;
                    let mut s = state.lock().unwrap();
                    (s.ready, s.status) = (true, "Prêt : choisissez un titre".into());
                    s.stage = s.stage.max(4);
                }
                if message["type"] == "result" {
                    if message["id"].as_u64() == Some(premium_call) && premium_call != 0 {
                        premium = crate::adblock::premium_from_answer(&message["value"]);
                        premium_call = 0;
                        if let Some(is_premium) = premium {
                            if premium_logged != Some(is_premium) {
                                log(if is_premium { "bloqueur publicitaire désactivé : compte Premium" } else { "bloqueur publicitaire actif : compte gratuit" });
                                premium_logged = Some(is_premium);
                            }
                        } else { log("forfait Spotify non déterminé : blocage en mode sûr (aucune requête refusée)"); }
                    }
                    // A refusal is written down: it says why a page stays empty.
                    let order = message["id"].as_u64().and_then(|id| orders.remove(&id));
                    if message["ok"] != true {
                        let error = message["error"].as_str().unwrap_or("?");
                        log(&format!("refus ({}) : {error}", order.as_ref().map_or("lecture de page", |o| o.0)));
                        // As the phone does: a player just started has no device for a moment.
                        if let Some((method, args, tries)) = order {
                            if tries < 6 && transient(error) {
                                // A page just loaded has nothing to resume: the song is started where it was left.
                                let (method, args) = match replay(&state.lock().unwrap()) {
                                    Some(play) if method == "player.resume" => ("player.play", play),
                                    _ => (method, args),
                                };
                                again.push((Instant::now() + Duration::from_secs(1), method, args, tries + 1));
                            }
                        }
                    }
                    if message["id"].as_u64() == Some(home_id) && message["ok"] == true && crate::home::parse(&message["value"]).is_some() {
                        got_home = true;
                        state.lock().unwrap().stage = 5;
                        trimmed = Instant::now();
                        crate::usage::since_start("accueil à jour");
                        let _ = std::fs::write(home().join(KEPT_HOME), message["value"].to_string());
                    }
                    if let Some(what) = message["id"].as_u64().and_then(|id| asked.remove(&id)) {
                        if matches!(what, Fetch::Tracks(_, 0)) {
                            if let Some(at) = list_asked.take() { log(&format!("liste : premiers titres en {} ms", at.elapsed().as_millis())); }
                        }
                        answer(&mut state.lock().unwrap(), what, message["ok"] == true, &message["value"]);
                    }
                }
                if message["type"] == "state" {
                    if premium == Some(false) && message["state"]["isPaused"] != true {
                        if let Some((song, next)) = pending_ad.as_ref() {
                            let current = message["state"]["track"]["uri"].as_str().unwrap_or_default();
                            let duration = message["state"]["durationMs"].as_u64().unwrap_or(0);
                            let position = message["state"]["positionMs"].as_u64().unwrap_or(0);
                            let context = message["state"]["contextUri"].as_str().unwrap_or_default();
                            if current == song && duration > position && duration - position <= 1500 && !context.is_empty() {
                                if next.starts_with("spotify:track:") {
                                    let args = json!({ "uri": next });
                                    calls += 1;
                                    orders.insert(calls, ("player.playAdTrack", args.clone(), 0));
                                    page.send("Runtime.evaluate", json!({ "expression": script(calls, "player.playAdTrack", &args) }))?;
                                    log("publicité imminente : lecture directe du prochain titre valide");
                                } else {
                                    log("publicité imminente : URI suivante non prise en charge, saut direct ignoré");
                                }
                                pending_ad = None;
                            }
                        }
                    }
                    let is_ad = message["state"]["track"]["kind"] == "ad" && premium == Some(false);
                    if is_ad && last_ad_skip.elapsed() >= Duration::from_secs(3) {
                        let context = message["state"]["contextUri"].as_str().unwrap_or_default();
                        let next = message["state"]["next"]["uri"].as_str().unwrap_or_default();
                        calls += 1;
                        if next.starts_with("spotify:track:") {
                            let args = json!({ "uri": next });
                            orders.insert(calls, ("player.playAdTrack", args.clone(), 0));
                            page.send("Runtime.evaluate", json!({ "expression": script(calls, "player.playAdTrack", &args) }))?;
                            log("publicité détectée : lecture directe du prochain titre valide");
                        } else if !context.is_empty() {
                            let args = json!({});
                            orders.insert(calls, ("player.next", args.clone(), 0));
                            page.send("Runtime.evaluate", json!({ "expression": script(calls, "player.next", &args) }))?;
                            log("publicité détectée : URI suivante indisponible, tentative de saut standard");
                        } else {
                            log("publicité détectée : aucun titre suivant valide, saut non envoyé");
                        }
                        last_ad_skip = Instant::now();
                    }
                    if is_ad != ad_muted {
                        calls += 1;
                        let args = if is_ad { json!({ "level": 0.0001 }) } else { json!({ "restore": true }) };
                        orders.insert(calls, ("media.volume", args.clone(), 0));
                        page.send("Runtime.evaluate", json!({ "expression": script(calls, "media.volume", &args) }))?;
                        ad_muted = is_ad;
                        if last_ad_log.elapsed() > Duration::from_secs(10) {
                            log(if is_ad { "publicité audio détectée : volume local coupé" } else { "publicité terminée : volume utilisateur restauré" });
                            last_ad_log = Instant::now();
                        }
                    }
                }
                let changed = {
                    let mut s = state.lock().unwrap();
                    let before = s.uri.clone();
                    apply(&mut s, &message);
                    s.uri != before
                };
                if changed {
                    keep(&state.lock().unwrap());
                    busy = Instant::now() + Duration::from_secs(12);
                    preload = Some(Instant::now() + Duration::from_secs(4));
                }
                repaint();
            } else if m["method"] == "Page.frameStartedLoading" && m["params"]["frameId"] == main_frame.as_str() {
                ready = false;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_page_without_a_song_keeps_the_last_one() {
        let mut s = State::default();
        apply(&mut s, &json!({ "type": "state", "state": { "track": { "name": "Titre", "uri": "spotify:track:1" } } }));
        apply(&mut s, &json!({ "type": "state", "state": { "isPaused": true, "track": null } }));
        assert_eq!(s.title, "Titre");
        assert!(transient("Error: No such device.") && !transient("403 Forbidden"));
    }

    #[test]
    fn the_browsers_own_processes_are_found() {
        let all = [(10, 1), (11, 10), (12, 11), (13, 10), (20, 1), (0, 0)];
        assert_eq!(family(10, &all), vec![10, 11, 13, 12]);
    }

    #[test]
    fn a_ceiling_is_shared_by_need() {
        assert_eq!(shares(300 << 20, &[200 << 20, 100 << 20]), vec![200 << 20, 100 << 20]);
        assert_eq!(shares(100 << 20, &[990 << 20, 10 << 20]), vec![99 << 20, 24 << 20]);
    }

    #[test]
    fn the_last_song_is_started_where_it_was() {
        let mut s = State::default();
        assert!(replay(&s).is_none());
        apply(&mut s, &json!({ "type": "state", "state": { "positionMs": 5000, "track": { "uri": "spotify:track:1", "name": "T" } } }));
        assert_eq!(replay(&s), Some(json!({ "contextUri": "spotify:track:1", "trackUri": "spotify:track:1", "positionMs": 5000 })));
    }

    #[test]
    fn the_debugging_port_is_read() {
        assert_eq!(active_port("51234\n/devtools/browser/abc"), Some(51234));
        assert_eq!(active_port(""), None);
    }

    #[test]
    fn a_state_message_fills_what_is_shown() {
        let mut s = State::default();
        apply(&mut s, &json!({ "type": "state", "state": { "isPaused": false, "track": { "name": "Titre", "artists": [{ "name": "A" }, { "name": "B" }] } } }));
        assert_eq!((s.title.as_str(), s.artists.as_str(), s.paused), ("Titre", "A, B", false));
        apply(&mut s, &json!({ "type": "queue" }));
        assert_eq!(s.title, "Titre");
    }

    /// The core without the window, on a real Windows: Chrome starts, Spotify opens, the window is hidden.
    #[cfg(windows)]
    #[test]
    fn chrome_opens_spotify_and_takes_the_script() -> Result<()> {
        let address = launch(true)?;
        let mut page = Cdp::open(&page_socket(&address)?)?;
        page.ask("Runtime.enable", json!({}))?;
        let pid = browser_pid(&address).expect("the browser's process id");
        hide_windows(pid);
        std::thread::sleep(Duration::from_secs(8));
        page.ask("Runtime.evaluate", json!({ "expression": BRIDGE }))?;
        let answer = page.ask("Runtime.evaluate", json!({ "expression": "location.host + ' ' + typeof window.Myspoti", "returnByValue": true }))?;
        println!("RUSTPAGE {}", answer["result"]["value"]);
        page.send("Browser.close", json!({}))?;
        assert_eq!(answer["result"]["value"], "open.spotify.com object");
        // Sleep closes Chrome; the next command starts it again.
        std::thread::sleep(Duration::from_secs(2));
        let (commands, received) = std::sync::mpsc::channel();
        let state = Mutex::new(State::default());
        commands.send(Command::Sleep).unwrap();
        assert!(run(&state, &received, None, || {})?);
        commands.send(Command::Quit).unwrap();
        assert!(!run(&state, &received, Some(Command::Call("player.resume", json!({}))), || {})?);
        println!("RUSTSLEEP closed and started again");
        Ok(())
    }
}
