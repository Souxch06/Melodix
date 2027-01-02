//! Melodix in Rust (GPL-3.0, based on Myspoti: https://github.com/kota-zo/myspoti).
//! Same way of playing as the Kotlin app: Chrome holds the Web Player, its window out of sight,
//! and the same page script (player-bridge.js) drives it.
#![recursion_limit = "256"]
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod audio;
mod adblock;
mod backdrop;
mod cdp;
mod covers;
mod detail;
mod extra;
mod history;
mod kept;
mod keys;
mod home;
mod look;
mod options;
mod pages;
mod player;
mod screens;
mod settings;
mod splash;
mod thumbbar;
mod tray;
mod update;
mod usage;
mod widget;

use cdp::Command;
use eframe::egui;
use std::sync::mpsc::{channel, Sender};
use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

#[derive(Default, Clone)]
pub struct State {
    pub status: String,
    /** The step of the start under way, for the launch screen (splash.rs). */
    pub stage: u8,
    pub title: String,
    pub artists: String,
    pub uri: String,
    pub artist_uri: String,
    pub album: String,
    pub album_uri: String,
    pub artist_of: String,
    pub artist: Option<Arc<extra::Artist>>,
    pub devices: Option<Arc<Vec<extra::Device>>>,
    pub categories: Option<Arc<Vec<home::Card>>>,
    pub category: Option<Arc<home::Home>>,
    pub news: Option<Arc<Vec<home::Card>>>,
    pub discography: Option<Arc<Vec<home::Card>>>,
    /** Chrome was closed to give its memory back. */
    pub asleep: bool,
    /** The account's name and picture. */
    pub profile: Option<(String, String)>,
    /** The playlist or album the song plays from. */
    pub context: String,
    /** The setting of the same name, for the thread that holds Chrome. */
    pub trim: bool,
    pub trim_playing: bool,
    pub cap: u32,
    /** The library folder asked for ("": the root), and where its next page starts. */
    pub folder: String,
    pub library_more: Option<usize>,
    /** How many local songs or streams reached their end. */
    pub ended: u64,
    /** The last change asked (a playlist, a transfer), and when. */
    pub notice: Option<(String, std::time::Instant)>,
    /** The list being looked at, its songs so far, and where its next page starts. */
    pub opened: String,
    pub tracks: Option<Arc<Vec<detail::Track>>>,
    /** Who made the playlist of that uri, and the songs suggested under it. */
    pub about: Option<(String, detail::About)>,
    pub recommended: Option<(String, Arc<Vec<detail::Track>>)>,
    pub more: Option<usize>,
    pub liked: Arc<std::collections::HashSet<String>>,
    pub queue: Option<Arc<detail::Queue>>,
    /** The words of the song named by their uri. */
    pub lyrics: Option<(String, detail::Lyrics)>,
    /** The cover of the song. */
    pub image: String,
    pub paused: bool,
    pub shuffle: bool,
    pub repeat: usize,
    pub position: f64,
    /** When [position] was true, in ms since 1970. */
    pub timestamp: f64,
    pub duration: f64,
    /** The level the page plays at, once it has said so. */
    pub volume: Option<f32>,
    pub ready: bool,
    pub home: Option<Arc<home::Home>>,
    pub library: Option<Arc<Vec<home::Card>>>,
    pub found: Option<Arc<Vec<home::Shelf>>>,
}

impl State {
    pub fn position_now(&self) -> f64 {
        let now = SystemTime::now().duration_since(UNIX_EPOCH).map_or(0.0, |d| d.as_millis() as f64);
        let moved = if self.paused || self.timestamp <= 0.0 { 0.0 } else { now - self.timestamp };
        (self.position + moved).clamp(0.0, self.duration.max(0.0))
    }
}

#[derive(Clone, Copy, PartialEq)]
pub enum Page { Home, Search, Library, Settings, List, Queue, Lyrics, Artist, Stats, Local, Radio, Devices, Category, News, Discography, Section }

pub struct App {
    state: Arc<Mutex<State>>,
    pub commands: Sender<Command>,
    worker: Option<std::thread::JoinHandle<()>>,
    pub covers: covers::Covers,
    pub settings: settings::Settings,
    pub settings_file: std::path::PathBuf,
    pub page: Page,
    pub term: String,
    pub focus_search: bool,
    pub library_asked: Option<std::time::Instant>,
    pub browse_asked: Option<std::time::Instant>,
    /** The "new playlist" field is shown. */
    pub creating: bool,
    /** The kind of library rows shown: a piece of their uri, empty for all. */
    pub filter: &'static str,
    /** The list opened, as its card showed it. */
    pub list: Option<home::Card>,
    pub asked_more: Option<usize>,
    pub lyrics_line: Option<(String, usize)>,
    pub new_playlist: String,
    /** The playlist whose removal is being confirmed. */
    pub deleting: Option<String>,
    pub stats: Option<history::Stats>,
    pub stats_days: u64,
    /** The part of the recap shown beside its panel. */
    pub stats_section: usize,
    pub local: Arc<Mutex<Option<Arc<Vec<audio::Item>>>>>,
    pub stations: Arc<Mutex<Option<Arc<Vec<audio::Item>>>>>,
    pub station_words: String,
    pub playing_item: Option<(Arc<Vec<audio::Item>>, usize)>,
    pub ended: u64,
    pub was_paused: bool,
    pub mini: bool,
    /** The full-screen player is open. */
    pub full: bool,
    /** The home filter picked. */
    pub facet: &'static str,
    pub sleep: Option<std::time::Instant>,
    pub back: Page,
    /** The songs already asked about: the one playing (queue, lyrics, heart), and rows (hearts). */
    pub song: String,
    pub checked: std::collections::HashSet<String>,
    pub volume: f32,
    /** The progress bar while it is held. */
    pub seeking: Option<f64>,
    pub autostart: bool,
    /** The pages gone through, for going back; [shown] is the one on screen last frame. */
    pub history: Vec<Page>,
    pub shown: Page,
    /** What is typed in the search of a playlist. */
    pub find: String,
    /** The order of the open list, and of the library (0: as Spotify sends it). */
    pub order: usize,
    pub library_az: bool,
    pub library_find: String,
    splash: Option<splash::Splash>,
    /** The tab open in the settings' "Apparence". */
    appearance_tab: usize,
    /** The icons' pictures, for choosing one. */
    icons: Vec<egui::TextureHandle>,
    /** The own theme being composed, not applied yet. */
    draft: Option<[u32; 5]>,
    /** The shortcut whose new keys are awaited. */
    capturing: Option<usize>,
    /** The game widget is open; true: the window was minimised when it was asked for. */
    widget: Option<bool>,
    /** The song whose words the widget asked for. */
    widget_words: String,
    /** The panel under the account's picture, open, with the figures it shows. */
    profile_panel: Option<history::Stats>,
    /** The last songs and most heard artists, read from the history until a song changes. */
    pub heard: Option<(Vec<home::Card>, Vec<home::Card>)>,
    news_asked: bool,
    /** When the search field was last typed in: searched once the hand pauses. */
    typed_at: Option<std::time::Instant>,
    /** The library's search field is open. */
    pub library_searching: bool,
    /** The new name being typed for the open playlist. */
    pub renaming: Option<String>,
    /** Hidden songs skipped in a row: a list wholly hidden must not be run through for ever. */
    pub skipped: u8,
    /** Pause when the song now playing ends. */
    pub stop_after: bool,
    /** The volume to come back to after mute. */
    pub muted: Option<f32>,
    /** The backup being pasted in the settings. */
    pub backup: String,
    /** The open library folder's name, and the next page already asked. */
    pub folder_name: String,
    pub library_paged: usize,
    /** The kind of search results shown: a shelf's title, empty for all. */
    pub search_kind: &'static str,
    /** Since when nothing has been playing. */
    pub quiet_since: Option<std::time::Instant>,
    /** "Quit" was pressed: the window closes for good. */
    pub quitting: bool,
    /** The settings page open, the words searched there, and what two of its pages need. */
    pub sub: Option<options::Sub>,
    pub query: String,
    pub folder_input: String,
    pub storage: Option<(u64, usize)>,
    /** A second click is awaited. */
    pub confirm: bool,
    pub profile_asked: bool,
    /** The colour of the cover playing, for the dynamic accent. */
    pub cover_accent: Option<egui::Color32>,
    /** The fonts in place: (classic, choice). */
    pub fonts: Option<(bool, usize)>,
    /** The icon colour in place. */
    pub icon_shown: usize,
    /** A theme file being pasted. */
    pub theme_file: String,
    /** The window's title and level as last sent, and whether the sleep timer is lowering the sound. */
    pub titled: String,
    pub raised_window: bool,
    pub fading: bool,
    /** The level last sent for the fade between songs; none while it is the plain one. */
    pub faded: Option<f32>,
    /** The playlist, album or artist playing now, for the cards to mark; empty while paused. */
    pub playing: String,
    /** The window still unseen: since its first frame, and the frames drawn. */
    veil: Option<(std::time::Instant, u32)>,
    /** The playlist whose suggestions were asked. */
    suggested: String,
    /** The scrolling being timed, for the report. */
    scroll: Option<Scroll>,
    /** The home's "Sélection rapide", read from the history once. */
    pub picks: Option<Vec<home::Card>>,
    /** The section shown whole. */
    pub section: Option<(String, Vec<home::Card>)>,
    /** What is asked once the player is there: the kept volume, the song left on, the quality. */
    restored: bool,
}

impl App {
    /** Lowers the sound at a song's end and brings it up at the next one's start; the plain level comes back
        as soon as there is nothing to fade (paused, turned off, sleep timer at work). */
    fn fade_songs(&mut self, ctx: &egui::Context, s: &State) {
        let on = self.settings.fade > 0 && s.ready && !s.paused && !self.fading && self.playing_item.is_none();
        let level = if on { settings::faded_level(self.volume, s.position_now(), s.duration, self.settings.fade) } else { self.volume };
        if on { ctx.request_repaint_after(Duration::from_millis(200)); }
        if (level - self.volume).abs() < 0.005 {
            if self.faded.take().is_some() && !self.fading { self.call("volume.set", serde_json::json!({ "level": self.volume })); }
        } else if self.faded.is_none_or(|sent| (sent - level).abs() > 0.02) {
            self.faded = Some(level);
            self.call("volume.set", serde_json::json!({ "level": level }));
        }
    }

    /** The window opens off the screen: maximised, drawn and given its pictures there, then shown whole. */
    fn unveil(&mut self, ctx: &egui::Context) {
        let Some((since, frames)) = &mut self.veil else { return };
        if *frames == 0 {
            *since = std::time::Instant::now();
            ctx.send_viewport_cmd(egui::ViewportCommand::Maximized(true));
        }
        *frames += 1;
        if *frames > 3 && since.elapsed() >= Duration::from_millis(250) {
            cdp::cloak(false);
            self.veil = None;
            usage::since_start("fenêtre montrée");
        } else { ctx.request_repaint(); }
    }

    /** A window out of sight keeps no pictures; a player nobody listens to for ten minutes is closed, if asked for. */
    fn save_memory(&mut self, ctx: &egui::Context, s: &State) {
        if ctx.input(|i| i.viewport().minimized == Some(true)) { self.covers.clear(); }
        if !(self.settings.free_memory && s.ready && s.paused && self.playing_item.is_none()) { self.quiet_since = None; return; }
        if self.quiet_since.get_or_insert_with(std::time::Instant::now).elapsed() >= Duration::from_secs(600) {
            self.quiet_since = None;
            let _ = self.commands.send(Command::Sleep);
        } else { ctx.request_repaint_after(Duration::from_secs(30)); }
    }

    /** Alt+Left, the mouse's back button and Escape go to the page before.
        shortcut: pages are remembered, not their content: an older playlist page shows the latest one. */
    fn navigate(&mut self, ctx: &egui::Context) {
        let (back, escape) = if self.capturing.is_some() { (false, false) } else { ctx.input(|i| (
            i.pointer.button_pressed(egui::PointerButton::Extra1) || (i.modifiers.alt && i.key_pressed(egui::Key::ArrowLeft)),
            i.key_pressed(egui::Key::Escape),
        )) };
        if escape && self.profile_panel.is_some() { self.profile_panel = None; }
        else if (back || escape) && self.full { self.full = false; }
        else if (back || escape) && self.page == Page::Settings && self.sub.is_some() { self.sub = None; }
        else if back || (escape && !ctx.wants_keyboard_input()) {
            if let Some(page) = self.history.pop() { (self.page, self.shown) = (page, page); }
        }
        if self.page != self.shown {
            self.history.push(self.shown);
            if self.history.len() > 30 { self.history.remove(0); }
            self.shown = self.page;
        }
    }

    fn keep_window(&mut self, ctx: &egui::Context) {
        if self.mini || self.widget.is_some() || self.veil.is_some() { return; }
        let zoom = ctx.zoom_factor();
        let seen = ctx.input(|i| {
            let v = i.viewport();
            if v.minimized == Some(true) || v.maximized == Some(true) { return None; }
            Some((v.outer_rect?.min, v.inner_rect?.size()))
        });
        if let Some((at, size)) = seen {
            if let Some(window) = settings::usable([at.x * zoom, at.y * zoom, size.x * zoom, size.y * zoom]) { self.settings.window = Some(window); }
        }
    }
}

/** The window's icon, its waves in the chosen colour. */
fn app_icon(choice: usize) -> Option<egui::IconData> {
    let mut picture = image::load_from_memory(include_bytes!("../assets/icon-64.png")).ok()?.to_rgba8();
    let colour = settings::ICONS[choice.min(settings::ICONS.len() - 1)].1;
    if colour != 0 {
        for p in picture.pixels_mut() {
            // The waves are the bright, coloured pixels; the dark ground stays.
            let (high, low) = (p[0].max(p[1]).max(p[2]), p[0].min(p[1]).min(p[2]));
            if high > 90 && high - low > 40 {
                let shade = high as u32;
                (p[0], p[1], p[2]) = (((colour >> 16 & 255) * shade / 255) as u8, ((colour >> 8 & 255) * shade / 255) as u8, ((colour & 255) * shade / 255) as u8);
            }
        }
    }
    Some(egui::IconData { width: picture.width(), height: picture.height(), rgba: picture.into_raw() })
}

/** A cover's mean colour is often dull: brought up until it reads on black. */
fn bright(c: egui::Color32) -> egui::Color32 {
    let lift = 210.0 / c.r().max(c.g()).max(c.b()).max(1) as f32;
    let up = |v: u8| (v as f32 * lift).min(255.0) as u8;
    egui::Color32::from_rgb(up(c.r()), up(c.g()), up(c.b()))
}

impl eframe::App for App {
    fn update(&mut self, ctx: &egui::Context, _: &mut eframe::Frame) {
        let began = std::time::Instant::now();
        let turned = ctx.input(|i| i.raw.events.iter().any(|e| matches!(e, egui::Event::MouseWheel { .. })));
        if turned {
            let scroll = self.scroll.get_or_insert(Scroll { wheel: began, last: began, moving: false, frames: 0, total: 0.0, worst: 0.0, ui: 0.0 });
            scroll.wheel = began;
        }
        let s = {
            // One short critical section per frame: update the worker-facing settings and
            // take the UI snapshot together instead of locking the same mutex twice.
            let mut shared = self.state.lock().unwrap();
            (shared.trim, shared.trim_playing) = (self.settings.trim, self.settings.trim_playing);
            let behind = self.settings.light_behind && !self.mini
                && ctx.input(|i| i.viewport().minimized == Some(true) || i.viewport().focused == Some(false));
            shared.cap = settings::cap_now(self.settings.cap, behind, shared.paused);
            shared.clone()
        };
        history::PAUSED.store(self.settings.pause_history, std::sync::atomic::Ordering::Relaxed);
        if usage::FRAMES.fetch_add(1, std::sync::atomic::Ordering::Relaxed) == 0 { usage::since_start("première image"); }
        let started = usage::times().1;
        usage::SCREEN_MS.store(started, std::sync::atomic::Ordering::Relaxed);
        if s.ready && !self.restored && !s.title.is_empty() {
            self.restored = true;
            if self.settings.keep_volume && self.settings.volume >= 0.0 { self.set_volume(self.settings.volume); }
            if self.settings.quality != 0 { self.call("player.setAudioQuality", serde_json::json!({ "level": settings::QUALITIES[self.settings.quality].1 })); }
            if self.settings.speed != 1 { self.call("player.setSpeed", serde_json::json!({ "speed": settings::SPEEDS[self.settings.speed] })); }
            if self.settings.start_shuffle { self.call("player.setShuffle", serde_json::json!({ "on": true })); }
            if self.settings.start_repeat != 0 { self.call("player.setRepeat", serde_json::json!({ "mode": self.settings.start_repeat })); }
            if self.settings.start_mini { self.set_mini(ctx, true); }
            if self.settings.resume && s.paused { self.call("player.resume", serde_json::json!({})); }
        } else if let Some(level) = s.volume {
            // Never before the kept volume is back: the page's own would overwrite it.
            if !self.restored || !self.settings.keep_volume { self.volume = level; }
        }
        if s.uri != self.song && s.ready {
            self.song = s.uri.clone();
            self.song_changed(&s);
            if std::mem::take(&mut self.stop_after) { self.call("player.pause", serde_json::json!({})); }
            if !self.settings.hidden.contains(&s.uri) { self.skipped = 0; }
            else if self.skipped < 5 { self.skipped += 1; self.skip(true); }
        }
        // The cross: away next to the clock, the music going on. The widget open, it only closes that.
        if self.settings.background && tray::there() && !self.quitting && !REPLACED.load(std::sync::atomic::Ordering::Relaxed) && ctx.input(|i| i.viewport().close_requested()) {
            ctx.send_viewport_cmd(egui::ViewportCommand::CancelClose);
            if self.widget.is_some() { self.toggle_widget(ctx); } else { tray::hide(); }
            self.settings.save(&self.settings_file);
        }
        match tray::take() {
            tray::PLAY => self.play_or_stop(&s),
            tray::NEXT => self.skip(true),
            tray::PREVIOUS => self.skip(false),
            tray::QUIT => { self.quitting = true; ctx.send_viewport_cmd(egui::ViewportCommand::Close); }
            _ => {}
        }
        thumbbar::update(ctx, self.now(&s).2);
        self.unveil(ctx);
        if self.veil.is_none() && widget::ASKED.load(std::sync::atomic::Ordering::Relaxed) {
            // From beside the clock, the window comes back first, then turns into the widget.
            if tray::away() { widget::FROM_TRAY.store(true, std::sync::atomic::Ordering::Relaxed); tray::show(); }
            else { widget::ASKED.store(false, std::sync::atomic::Ordering::Relaxed); self.toggle_widget(ctx); }
        }
        // Started with Windows: straight to the taskbar, where the player gets ready.
        if usage::FRAMES.load(std::sync::atomic::Ordering::Relaxed) == 1 && std::env::args().any(|a| a == "--reduit") {
            ctx.send_viewport_cmd(egui::ViewportCommand::Minimized(true));
        }
        self.housekeeping(ctx, &s);
        self.fade_songs(ctx, &s);
        let wanted = if self.settings.title_song && !s.title.is_empty() { format!("{} — {} · Melodix", s.title, s.artists) } else { "Melodix (Rust)".to_string() };
        if wanted != self.titled { self.titled = wanted.clone(); ctx.send_viewport_cmd(egui::ViewportCommand::Title(wanted)); }
        if !self.mini && self.widget.is_none() && self.raised_window != self.settings.on_top {
            self.raised_window = self.settings.on_top;
            ctx.send_viewport_cmd(egui::ViewportCommand::WindowLevel(if self.raised_window { egui::WindowLevel::AlwaysOnTop } else { egui::WindowLevel::Normal }));
        }
        if self.icon_shown != self.settings.icon {
            self.icon_shown = self.settings.icon;
            ctx.send_viewport_cmd(egui::ViewportCommand::Icon(app_icon(self.settings.icon).map(Arc::new)));
        }
        if self.settings.dynamic_accent {
            let colour = self.covers.tint(&s.image).map(bright);
            if colour.is_some() && colour != self.cover_accent { self.cover_accent = colour; self.apply_look(ctx); }
        }
        self.save_memory(ctx, &s);
        self.shortcuts(ctx, &s);
        self.navigate(ctx);
        self.keep_window(ctx);
        // A minimised window has next to no size: nothing to draw there, and nothing to lay out in it.
        let screen = ctx.screen_rect();
        if tray::away() || ctx.input(|i| i.viewport().minimized == Some(true)) || screen.width() < 200.0 || screen.height() < 100.0 && self.widget.is_none() {
            if !s.paused || self.playing_item.is_some() { ctx.request_repaint_after(Duration::from_millis(2000)); }
            return;
        }
        // While the launch screen hides everything, the pages are not built; they are under it as it fades.
        if !self.splash.as_ref().is_some_and(|x| x.leaving.is_none()) {
            if self.widget.is_some() { self.widget_page(ctx, &s); } else if self.mini { self.mini_page(ctx, &s); } else if self.full { self.full_player(ctx, &s); } else {
                // The bars first: the page takes what they leave.
                self.bars(ctx, &s);
                self.central(ctx, &s);
            }
            if self.widget.is_none() {
                self.profile_sheet(ctx, &s);
                self.toast(ctx, &s);
                if !self.mini { self.update_notice(ctx); }
            }
        }
        self.splash_screen(ctx, &s);
        if let Some(scroll) = &mut self.scroll {
            // Only the frames that follow each other: the page at rest is not drawn.
            if began.duration_since(scroll.wheel) < Duration::from_millis(150) {
                let gap = began.duration_since(scroll.last).as_secs_f32() * 1000.0;
                // After a frame that did not move, nothing called for this one: a pause of the hand, not a slow frame.
                if scroll.moving && gap > 0.0 && gap < 2000.0 { scroll.frames += 1; scroll.total += gap; scroll.worst = scroll.worst.max(gap); scroll.ui += began.elapsed().as_secs_f32() * 1000.0; }
                scroll.last = began;
                scroll.moving = ctx.input(|i| i.smooth_scroll_delta != egui::Vec2::ZERO);
                ctx.request_repaint_after(Duration::from_millis(700));
            } else if scroll.wheel.elapsed() > Duration::from_millis(600) {
                if scroll.frames >= 10 { cdp::log(&scroll.line(self.covers.count())); }
                self.scroll = None;
            }
        }
        // Lists found by other threads, and notices, show without waiting for the mouse.
        if matches!(self.page, Page::Local | Page::Radio) || s.notice.as_ref().is_some_and(|n| n.1.elapsed().as_secs() < 5) { ctx.request_repaint_after(Duration::from_millis(400)); }
        // The progress bar moves while a song plays.
        // Behind a game, the screen is redrawn less often: once a second in front, every two behind or minimised
        // (still often enough for the listening count and the hidden songs).
        let (away, behind) = ctx.input(|i| (i.viewport().minimized == Some(true), i.viewport().focused == Some(false)));
        let beat = if away || behind { 2000 } else { 1000 };
        if !s.paused { ctx.request_repaint_after(Duration::from_millis(beat)); }
        // The words come from another thread, even while the song is paused.
        if self.page == Page::Lyrics { ctx.request_repaint_after(Duration::from_millis(if away || behind { beat } else { 300 })); }
        usage::UI_MS.fetch_add(usage::times().1.saturating_sub(started), std::sync::atomic::Ordering::Relaxed);
    }

    fn on_exit(&mut self, _: Option<&eframe::glow::Context>) {
        LEAVING.store(true, std::sync::atomic::Ordering::Relaxed);
        tray::remove();
        cdp::hide_windows(std::process::id());
        self.settings.save(&self.settings_file);
        // Chrome goes with Melodix: left open it would keep playing with no window to stop it.
        let _ = self.commands.send(Command::Quit);
        if let Some(w) = self.worker.take() { let _ = w.join(); }
        // Last, once Chrome is closed. The new one finds this one leaving and waits for its place (see take_place).
        if RESTART.load(std::sync::atomic::Ordering::Relaxed) {
            if let Err(e) = std::env::current_exe().and_then(|exe| std::process::Command::new(exe).spawn()) { cdp::log(&format!("redémarrage impossible : {e}")); }
        }
    }
}

/** How one stretch of scrolling went: frames while the wheel turns, the slowest, and the share spent building the page. */
struct Scroll { wheel: std::time::Instant, last: std::time::Instant, moving: bool, frames: u32, total: f32, worst: f32, ui: f32 }

impl Scroll {
    fn line(&self, textures: usize) -> String {
        let each = |sum: f32| sum / self.frames.max(1) as f32;
        format!("défilement : {} images, {:.0} ms en moyenne (interface {:.0} ms), la plus lente {:.0} ms, {textures} pochettes en mémoire", self.frames, each(self.total), each(self.ui), self.worst)
    }
}

/** Melodix is to open again once it has closed. */
pub static RESTART: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

/** The program is on its way out, its window already gone. */
static LEAVING: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

/** Another version of the program has asked this one to leave. */
static REPLACED: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

const PLACE: &str = "127.0.0.1:47833";

fn own_path() -> String { std::env::current_exe().map(|p| p.display().to_string()).unwrap_or_default() }

/** The one-at-a-time place, or None when the same program already holds it (it has been brought forward). */
fn take_place() -> Option<std::net::TcpListener> {
    use std::io::{Read, Write};
    if let Ok(free) = std::net::TcpListener::bind(PLACE) { return Some(free); }
    let mut holder = std::net::TcpStream::connect(PLACE).ok()?;
    let _ = holder.set_read_timeout(Some(Duration::from_secs(2)));
    let _ = writeln!(holder, "{}", own_path());
    let mut reply = [0u8; 3];
    if holder.read_exact(&mut reply).is_err() || &reply != b"bye" { return None; }
    drop(holder);
    for _ in 0..80 {
        std::thread::sleep(Duration::from_millis(100));
        if let Ok(free) = std::net::TcpListener::bind(PLACE) { return Some(free); }
    }
    None
}

/** True: it is this same program calling, to be brought forward. False: told that this one leaves. */
fn answer_caller(mut caller: std::net::TcpStream, leaving: bool) -> bool {
    use std::io::{BufRead, Write};
    let _ = caller.set_read_timeout(Some(Duration::from_secs(2)));
    let mut path = String::new();
    let _ = std::io::BufReader::new(&mut caller).read_line(&mut path);
    // A caller saying nothing is an older version: it only wants the window.
    let same = !leaving && (path.trim().is_empty() || path.trim() == own_path());
    let _ = caller.write_all(if same { b"yes" } else { b"bye" });
    same
}

fn main() -> eframe::Result {
    usage::start();
    // A crash says where it happened in the report: the program has no console to say it in.
    std::panic::set_hook(Box::new(|info| cdp::log(&format!("plantage : {info}"))));
    // One Melodix at a time: two would fight over the same browser profile. The port is held until the program ends.
    // Already open: the same program is asked to come forward, another version to make way.
    let Some(alone) = take_place() else { return Ok(()) };
    let state = Arc::new(Mutex::new(State { status: "Démarrage…".into(), paused: true, home: cdp::kept_home().map(Arc::new), ..Default::default() }));
    cdp::kept_song(&mut state.lock().unwrap());
    if let Some(answer) = kept::load(&kept::folder(), "library") {
        let (cards, _) = home::parse_library(&answer, 0);
        if !cards.is_empty() { state.lock().unwrap().library = Some(Arc::new(cards)); }
    }
    let (commands, received) = channel();
    let settings_file = cdp::home().join("rust-settings.json");
    let settings = settings::Settings::load(&settings_file);
    let mut viewport = egui::ViewportBuilder::default().with_inner_size([1100.0, 720.0]).with_min_inner_size([760.0, 420.0]).with_title("Melodix (Rust)");
    if let Some(icon) = app_icon(settings.icon) { viewport = viewport.with_icon(icon); }
    // Only the place (it picks the screen): maximised once running, behind the veil (see `unveil`).
    if let Some([x, y, ..]) = settings.window {
        viewport = viewport.with_position([x, y]);
    }
    let options = eframe::NativeOptions {
        viewport,
        persist_window: false,
        ..Default::default()
    };
    eframe::run_native("Melodix (Rust)", options, Box::new(move |cc| {
        let (shared, ctx) = (state.clone(), cc.egui_ctx.clone());
        // A notch of the wheel goes further than egui's 40 points .
        cc.egui_ctx.options_mut(|o| o.line_scroll_speed = 90.0);
        let worker = std::thread::spawn(move || {
            let mut first = None;
            loop {
                match cdp::run(&shared, &received, first.take(), || ctx.request_repaint_after(Duration::from_millis(200))) {
                    Ok(false) => return,
                    Ok(true) => {
                        {
                            let mut s = shared.lock().unwrap();
                            (s.asleep, s.ready, s.paused, s.status) = (true, false, true, "Lecteur en veille".into());
                        }
                        ctx.request_repaint();
                        // Nothing runs until something is asked of the player.
                        loop {
                            match received.recv() {
                                Ok(Command::Quit) | Err(_) => return,
                                Ok(Command::Sleep) => {}
                                Ok(command) => { first = Some(command); break; }
                            }
                        }
                        let mut s = shared.lock().unwrap();
                        (s.asleep, s.status) = (false, "Réveil du lecteur…".into());
                    }
                    Err(e) => {
                        let mut s = shared.lock().unwrap();
                        s.title.clear();
                        s.home = None;
                        s.status = format!("Erreur : {e}");
                        cdp::log(&format!("erreur du lecteur : {e}"));
                        drop(s);
                        ctx.request_repaint();
                        // Nothing more until "Réessayer" is asked for, or the window closes.
                        loop {
                            match received.recv() {
                                Ok(Command::Retry) => break,
                                Ok(Command::Quit) | Err(_) => return,
                                _ => {}
                            }
                        }
                        let mut s = shared.lock().unwrap();
                        (s.ready, s.home) = (false, cdp::kept_home().map(Arc::new));
                    }
                }
            }
        });
        widget::listen(cc.egui_ctx.clone());
        update::check(cc.egui_ctx.clone());
        tray::start(cc.egui_ctx.clone());
        let window = cc.egui_ctx.clone();
        std::thread::spawn(move || for caller in alone.incoming().flatten() {
            let leaving = LEAVING.load(std::sync::atomic::Ordering::Relaxed);
            if answer_caller(caller, leaving) {
                tray::show();
                window.send_viewport_cmd(egui::ViewportCommand::Minimized(false));
                window.send_viewport_cmd(egui::ViewportCommand::Focus);
                window.request_repaint();
            } else if !leaving {
                REPLACED.store(true, std::sync::atomic::Ordering::Relaxed);
                window.send_viewport_cmd(egui::ViewportCommand::Close);
                window.request_repaint();
                // A minimised window may not answer: leave anyway. The newcomer closes the Chrome left behind.
                std::thread::sleep(Duration::from_secs(4));
                std::process::exit(0);
            }
        });
        let first = [Page::Home, Page::Library, Page::Search][settings.start_page.min(2)];
        let mut app = App {
            state, commands, worker: Some(worker), covers: covers::Covers::new(cc.egui_ctx.clone()), settings, settings_file,
            page: first, term: String::new(), focus_search: false, library_asked: None, browse_asked: None, creating: false, filter: "", list: None, asked_more: None, lyrics_line: None, new_playlist: String::new(), deleting: None, stats: None, stats_days: 30, stats_section: 0, local: Default::default(), stations: Default::default(), station_words: String::new(), playing_item: None, ended: 0, was_paused: true, mini: false, full: false, facet: "", sleep: None, back: Page::Home, song: String::new(), checked: Default::default(), volume: 0.5, seeking: None, autostart: false, restored: false, history: Vec::new(), shown: first, find: String::new(), order: 0, library_az: false, library_find: String::new(), library_searching: false, typed_at: None, profile_panel: None, heard: None, news_asked: false, renaming: None, skipped: 0, stop_after: false, muted: None, folder_name: String::new(), library_paged: 0, search_kind: "", quiet_since: None, quitting: false, sub: None, query: String::new(), folder_input: String::new(), storage: None, confirm: false, profile_asked: false, cover_accent: None, fonts: None, icon_shown: usize::MAX, theme_file: String::new(), titled: String::new(), raised_window: false, fading: false, faded: None, section: None, playing: String::new(), suggested: String::new(), scroll: None, veil: Some((std::time::Instant::now(), 0)), splash: None, appearance_tab: 0, icons: Vec::new(), draft: None, capturing: None, widget: None, widget_words: String::new(), picks: None, backup: String::new(),
        };
        app.apply_look(&cc.egui_ctx);
        if !app.settings.start_mini { app.splash = Some(Default::default()); }
        cdp::cloak(true);
        // Whatever happens, never a window that stays unseen.
        std::thread::spawn(|| { std::thread::sleep(Duration::from_secs(3)); cdp::cloak(false); });
        Ok(Box::new(app))
    }))
}

#[cfg(test)]
mod tests {
    #[test]
    fn a_stretch_of_scrolling_is_summed_up() {
        let now = std::time::Instant::now();
        let line = super::Scroll { wheel: now, last: now, moving: false, frames: 20, total: 400.0, worst: 90.0, ui: 100.0 }.line(42);
        assert_eq!(line, "défilement : 20 images, 20 ms en moyenne (interface 5 ms), la plus lente 90 ms, 42 pochettes en mémoire");
    }

    #[test]
    fn only_another_program_takes_the_place() {
        use std::io::{Read, Write};
        let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let at = listener.local_addr().unwrap();
        for (said, same) in [(super::own_path(), true), ("C:/other/Melodix.exe".to_string(), false)] {
            let mut caller = std::net::TcpStream::connect(at).unwrap();
            writeln!(caller, "{said}").unwrap();
            assert_eq!(super::answer_caller(listener.accept().unwrap().0, false), same);
            let mut reply = [0u8; 3];
            caller.read_exact(&mut reply).unwrap();
            assert_eq!(&reply, if same { b"yes" } else { b"bye" });
        }
    }
}
