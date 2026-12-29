//! Melodix in Rust (GPL-3.0, based on Myspoti: https://github.com/kota-zo/myspoti).
//! Same way of playing as the Kotlin app: Chrome holds the Web Player, its window out of sight,
//! and the same page script (player-bridge.js) drives it.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod cdp;
mod covers;
mod home;
mod pages;
mod settings;

use cdp::Command;
use eframe::egui;
use std::sync::mpsc::{channel, Sender};
use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

#[derive(Default, Clone)]
pub struct State {
    pub status: String,
    pub title: String,
    pub artists: String,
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
pub enum Page { Home, Search, Library, Settings }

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
    pub volume: f32,
    /** The progress bar while it is held. */
    pub seeking: Option<f64>,
    pub autostart: bool,
    /** What is asked once the player is there: the kept volume, the song left on, the quality. */
    restored: bool,
}

impl eframe::App for App {
    fn update(&mut self, ctx: &egui::Context, _: &mut eframe::Frame) {
        let s = self.state.lock().unwrap().clone();
        if s.ready && !self.restored && !s.title.is_empty() {
            self.restored = true;
            if self.settings.keep_volume && self.settings.volume >= 0.0 { self.set_volume(self.settings.volume); }
            if self.settings.quality != 0 { self.call("player.setAudioQuality", serde_json::json!({ "level": settings::QUALITIES[self.settings.quality].1 })); }
            if self.settings.resume && s.paused { self.call("player.resume", serde_json::json!({})); }
        } else if let Some(level) = s.volume {
            // Never before the kept volume is back: the page's own would overwrite it.
            if !self.restored || !self.settings.keep_volume { self.volume = level; }
        }
        self.shortcuts(ctx, &s);
        self.bar(ctx, &s);
        self.menu(ctx);
        self.central(ctx, &s);
        // The progress bar moves while a song plays.
        if !s.paused { ctx.request_repaint_after(Duration::from_millis(500)); }
    }

    fn on_exit(&mut self, _: Option<&eframe::glow::Context>) {
        self.settings.save(&self.settings_file);
        // Chrome goes with Melodix: left open it would keep playing with no window to stop it.
        let _ = self.commands.send(Command::Quit);
        if let Some(w) = self.worker.take() { let _ = w.join(); }
    }
}

/** Windows' own letters and symbols after egui's: names with signs it lacks no longer show boxes. */
fn fonts(ctx: &egui::Context) {
    let mut fonts = egui::FontDefinitions::default();
    for (name, file, first) in [("segoe", "segoeui.ttf", true), ("symbols", "seguisym.ttf", false)] {
        let Ok(bytes) = std::fs::read(format!("C:/Windows/Fonts/{file}")) else { continue };
        fonts.font_data.insert(name.into(), Arc::new(egui::FontData::from_owned(bytes)));
        for family in fonts.families.values_mut() {
            if first { family.insert(0, name.into()) } else { family.push(name.into()) }
        }
    }
    ctx.set_fonts(fonts);
}

fn main() -> eframe::Result {
    let state = Arc::new(Mutex::new(State { status: "Démarrage…".into(), paused: true, ..Default::default() }));
    let (commands, received) = channel();
    let options = eframe::NativeOptions {
        viewport: egui::ViewportBuilder::default().with_inner_size([1100.0, 720.0]).with_min_inner_size([760.0, 420.0]).with_title("Melodix (Rust)"),
        persist_window: false,
        ..Default::default()
    };
    eframe::run_native("Melodix (Rust)", options, Box::new(move |cc| {
        fonts(&cc.egui_ctx);
        let (shared, ctx) = (state.clone(), cc.egui_ctx.clone());
        let worker = std::thread::spawn(move || {
            if let Err(e) = cdp::run(&shared, &received, || ctx.request_repaint()) {
                let mut s = shared.lock().unwrap();
                s.title.clear();
                s.home = None;
                s.status = format!("Erreur : {e}");
                ctx.request_repaint();
            }
        });
        let settings_file = cdp::home().join("rust-settings.json");
        let settings = settings::Settings::load(&settings_file);
        let app = App {
            state, commands, worker: Some(worker), covers: covers::Covers::new(cc.egui_ctx.clone()), settings, settings_file,
            page: Page::Home, term: String::new(), focus_search: false, library_asked: None, volume: 0.5, seeking: None, autostart: false, restored: false,
        };
        app.apply_look(&cc.egui_ctx);
        Ok(Box::new(app))
    }))
}
