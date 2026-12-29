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
pub enum Fetch { Home, Library, Search, Volume, Tracks(String, usize), Liked(Vec<String>), Queue }

pub enum Command { Call(&'static str, Value), Fetch(Fetch, Value), SignOut, Quit }

const BRIDGE: &str = include_str!("../../base/api-spotify/src/main/resources/bridge/player-bridge.js");
const PLAYER: &str = "https://open.spotify.com/";

type Socket = WebSocket<MaybeTlsStream<TcpStream>>;
type Result<T> = std::result::Result<T, Box<dyn std::error::Error>>;

struct Cdp { socket: Socket, id: u64 }

impl Cdp {
    fn open(url: &str) -> Result<Cdp> {
        let (socket, _) = tungstenite::connect(url)?;
        // A short read timeout: the same thread also takes the buttons' orders.
        if let MaybeTlsStream::Plain(tcp) = socket.get_ref() { tcp.set_read_timeout(Some(Duration::from_millis(100)))?; }
        Ok(Cdp { socket, id: 0 })
    }

    fn send(&mut self, method: &str, params: Value) -> Result<u64> {
        self.id += 1;
        self.socket.send(Message::text(json!({ "id": self.id, "method": method, "params": params }).to_string()))?;
        Ok(self.id)
    }

    /** The next message, or none within the read timeout. */
    fn next(&mut self) -> Result<Option<Value>> {
        match self.socket.read() {
            Ok(Message::Text(t)) => Ok(serde_json::from_str(&t).ok()),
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
    // Loopback only, so Windows' firewall asks nothing.
    let port = std::net::TcpListener::bind("127.0.0.1:0")?.local_addr()?.port();
    std::process::Command::new(browser()?)
        .arg(format!("--user-data-dir={}", profile.display()))
        .arg(format!("--remote-debugging-port={port}"))
        .args(["--remote-debugging-address=127.0.0.1", "--remote-allow-origins=*", "--no-first-run", "--no-default-browser-check",
            "--window-size=520,760", "--disable-background-timer-throttling", "--disable-backgrounding-occluded-windows",
            "--disable-renderer-backgrounding", "--disable-features=CalculateNativeWinOcclusion,IntensiveWakeUpThrottling",
            "--autoplay-policy=no-user-gesture-required", "--disable-extensions", "--disable-sync", "--disable-default-apps",
            "--renderer-process-limit=2"])
        .args(if hidden { &["--window-position=-32000,-32000", "--blink-settings=imagesEnabled=false", "--disable-gpu"][..] } else { &["--window-position=120,80"][..] })
        .arg(format!("--app={PLAYER}"))
        .spawn()?;
    let address = format!("http://127.0.0.1:{port}");
    let until = Instant::now() + Duration::from_secs(30);
    while Instant::now() < until {
        if get(&format!("{address}/json/version")).is_ok() { return Ok(address); }
        std::thread::sleep(Duration::from_millis(250));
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
        std::thread::sleep(Duration::from_millis(250));
    }
    Err("la page Spotify ne s'ouvre pas".into())
}

#[cfg(windows)]
fn hide_windows(pid: u32) {
    use windows_sys::Win32::Foundation::{BOOL, HWND, LPARAM};
    use windows_sys::Win32::UI::WindowsAndMessaging::{EnumWindows, GetWindowThreadProcessId, IsWindowVisible, ShowWindow, SW_HIDE};
    unsafe extern "system" fn each(window: HWND, pid: LPARAM) -> BOOL {
        let mut owner = 0;
        GetWindowThreadProcessId(window, &mut owner);
        if owner == pid as u32 && IsWindowVisible(window) != 0 { ShowWindow(window, SW_HIDE); }
        1
    }
    unsafe { EnumWindows(Some(each), pid as LPARAM); }
}
#[cfg(not(windows))]
fn hide_windows(_: u32) {}

fn browser_pid(address: &str) -> Option<u32> {
    let version = get(&format!("{address}/json/version")).ok()?;
    let info = Cdp::open(version["webSocketDebuggerUrl"].as_str()?).ok()?.ask("SystemInfo.getProcessInfo", json!({})).ok()?;
    info["processInfo"].as_array()?.iter().find(|p| p["type"] == "browser")?["id"].as_u64().map(|i| i as u32)
}

/** Where the answer to a question goes; a refused one leaves an empty screen, not a wait without end. */
fn answer(state: &mut State, what: Fetch, ok: bool, value: &Value) {
    use std::sync::Arc;
    match what {
        Fetch::Home => if ok { state.home = crate::home::parse(value).map(Arc::new) },
        Fetch::Library => state.library = Some(Arc::new(if ok { crate::home::parse_library(value) } else { Vec::new() })),
        Fetch::Search => state.found = Some(Arc::new(if ok { crate::home::parse_search(value) } else { Vec::new() })),
        Fetch::Volume => if ok { state.volume = value.as_f64().map(|v| v as f32) },
        // An answer for a list since left is dropped.
        Fetch::Tracks(uri, offset) => if uri == state.opened {
            let page = if ok { crate::detail::parse(&uri, offset, value) } else { Default::default() };
            let mut tracks = state.tracks.as_deref().filter(|_| offset > 0).cloned().unwrap_or_default();
            tracks.extend(page.tracks);
            (state.tracks, state.more) = (Some(Arc::new(tracks)), page.next);
        },
        Fetch::Liked(uris) => if ok {
            let liked = Arc::make_mut(&mut state.liked);
            for (uri, yes) in uris.iter().zip(value.as_array().into_iter().flatten()) {
                if yes == true { liked.insert(uri.clone()); } else { liked.remove(uri); }
            }
        },
        Fetch::Queue => state.queue = Some(Arc::new(if ok { crate::detail::parse_queue(value) } else { Default::default() })),
    }
}

/** What a message of the page changes in what is shown. */
pub fn apply(state: &mut State, message: &Value) {
    if message["type"] != "state" { return; }
    let s = &message["state"];
    state.uri = s["track"]["uri"].as_str().unwrap_or_default().to_string();
    state.title = s["track"]["name"].as_str().unwrap_or_default().to_string();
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

pub fn run(state: &Mutex<State>, commands: &Receiver<Command>, repaint: impl Fn()) -> Result<()> {
    let marker = home().join("signed-in");
    let hidden = marker.exists();
    let address = launch(hidden)?;
    let mut page = Cdp::open(&page_socket(&address)?)?;
    page.send("Runtime.enable", json!({}))?;
    page.send("Page.enable", json!({}))?;
    // Chrome loads no sound in a page nobody sees: the page is told it is in front.
    page.send("Emulation.setFocusEmulationEnabled", json!({ "enabled": true }))?;
    page.send("Runtime.addBinding", json!({ "name": "__mspHostPost" }))?;
    let pid = browser_pid(&address);
    if hidden { pid.into_iter().for_each(hide_windows); }
    let (mut ready, mut signed, mut calls) = (false, false, 0u64);
    // What each pending question is for; home is asked again until it answers.
    let mut asked = std::collections::HashMap::<u64, Fetch>::new();
    let mut home_asked = None::<Instant>;
    let script = |id: u64, method: &str, args: &Value| format!("window.Myspoti && window.Myspoti.call({id}, '{method}', {args}).catch(() => {{}})");
    let mut tick = Instant::now() - Duration::from_secs(5);
    loop {
        match commands.try_recv() {
            Ok(Command::Call(method, args)) => {
                calls += 1;
                page.send("Runtime.evaluate", json!({ "expression": script(calls, method, &args) }))?;
            }
            Ok(Command::Fetch(what, args)) => {
                calls += 1;
                if what == Fetch::Search { state.lock().unwrap().found = None; }
                let method = match what { Fetch::Liked(_) => "library.contains", Fetch::Queue => "player.queue", _ => "gql.query" };
                asked.insert(calls, what);
                page.send("Runtime.evaluate", json!({ "expression": script(calls, method, &args) }))?;
            }
            Ok(Command::SignOut) => {
                page.send("Network.clearBrowserCookies", json!({}))?;
                let _ = std::fs::remove_file(&marker);
                page.send("Browser.close", json!({}))?;
                return Err("déconnecté, relancez Melodix pour vous reconnecter".into());
            }
            Ok(Command::Quit) => { page.send("Browser.close", json!({}))?; return Ok(()); }
            Err(std::sync::mpsc::TryRecvError::Disconnected) => return Ok(()),
            Err(_) => {}
        }
        // Every 2 s: the script put back in a new page, and the sign-in looked for.
        if tick.elapsed() > Duration::from_secs(2) {
            tick = Instant::now();
            page.send("Runtime.evaluate", json!({ "expression": format!("if (location.host === 'open.spotify.com') {{ window.__mspPage = 0; window.__mspReannounce = {}; {BRIDGE} }}", !ready) }))?;
            if !signed {
                let id = page.send("Network.getCookies", json!({ "urls": [PLAYER] }))?;
                let until = Instant::now() + Duration::from_secs(3);
                while Instant::now() < until {
                    let Some(m) = page.next()? else { continue };
                    if m["id"] != id { continue; }
                    signed = m["result"]["cookies"].as_array().is_some_and(|c| c.iter().any(|c| c["name"] == "sp_dc"));
                    break;
                }
                if !signed {
                    let mut s = state.lock().unwrap();
                    s.status = "Connectez-vous dans la fenêtre Spotify".into();
                    repaint();
                }
            }
            if signed && ready {
                let _ = std::fs::write(&marker, "");
                pid.into_iter().for_each(hide_windows);
                if state.lock().unwrap().home.is_none() && home_asked.is_none_or(|t| t.elapsed() > Duration::from_secs(20)) {
                    calls += 1;
                    home_asked = Some(Instant::now());
                    asked.insert(calls, Fetch::Home);
                    page.send("Runtime.evaluate", json!({ "expression": script(calls, "gql.query", &crate::home::home_request()) }))?;
                    // The level the page plays at, for the slider.
                    calls += 1;
                    asked.insert(calls, Fetch::Volume);
                    page.send("Runtime.evaluate", json!({ "expression": script(calls, "volume.get", &json!({})) }))?;
                }
            }
        }
        if let Some(m) = page.next()? {
            if m["method"] == "Runtime.bindingCalled" {
                let message: Value = serde_json::from_str(m["params"]["payload"].as_str().unwrap_or("")).unwrap_or_default();
                if message["type"] == "ready" {
                    ready = true;
                    let mut s = state.lock().unwrap();
                    (s.ready, s.status) = (true, "Prêt : choisissez un titre".into());
                }
                if message["type"] == "result" {
                    if let Some(what) = message["id"].as_u64().and_then(|id| asked.remove(&id)) {
                        answer(&mut state.lock().unwrap(), what, message["ok"] == true, &message["value"]);
                    }
                }
                apply(&mut state.lock().unwrap(), &message);
                repaint();
            } else if m["method"] == "Page.frameStartedLoading" {
                ready = false;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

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
        Ok(())
    }
}
