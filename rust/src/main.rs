//! Melodix in Rust, first core (GPL-3.0, based on Myspoti: https://github.com/kota-zo/myspoti).
//! Same way of playing as the Kotlin app: Chrome holds the Web Player, its window out of sight,
//! and the same page script (player-bridge.js) drives it.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod cdp;

use eframe::egui;
use std::sync::mpsc::{channel, Sender};
use std::sync::{Arc, Mutex};

#[derive(Default, Clone)]
pub struct State {
    pub status: String,
    pub title: String,
    pub artists: String,
    pub paused: bool,
}

struct App {
    state: Arc<Mutex<State>>,
    commands: Sender<cdp::Command>,
    worker: Option<std::thread::JoinHandle<()>>,
}

impl eframe::App for App {
    fn update(&mut self, ctx: &egui::Context, _: &mut eframe::Frame) {
        let s = self.state.lock().unwrap().clone();
        egui::CentralPanel::default().show(ctx, |ui| {
            ui.vertical_centered(|ui| {
                ui.add_space(24.0);
                ui.heading(if s.title.is_empty() { "Melodix" } else { &s.title });
                ui.label(if s.title.is_empty() { &s.status } else { &s.artists });
                ui.add_space(16.0);
                ui.horizontal(|ui| {
                    ui.add_space((ui.available_width() - 270.0).max(0.0) / 2.0);
                    let button = |ui: &mut egui::Ui, text: &str| ui.add_sized([86.0, 34.0], egui::Button::new(text)).clicked();
                    if button(ui, "Précédent") { let _ = self.commands.send(cdp::Command::Call("player.previous")); }
                    if button(ui, if s.paused { "Lecture" } else { "Pause" }) {
                        let _ = self.commands.send(cdp::Command::Call(if s.paused { "player.resume" } else { "player.pause" }));
                    }
                    if button(ui, "Suivant") { let _ = self.commands.send(cdp::Command::Call("player.next")); }
                });
            });
        });
    }

    fn on_exit(&mut self, _: Option<&eframe::glow::Context>) {
        // Chrome goes with Melodix: left open it would keep playing with no window to stop it.
        let _ = self.commands.send(cdp::Command::Quit);
        if let Some(w) = self.worker.take() { let _ = w.join(); }
    }
}

fn main() -> eframe::Result {
    let state = Arc::new(Mutex::new(State { status: "Démarrage…".into(), paused: true, ..Default::default() }));
    let (commands, received) = channel();
    let options = eframe::NativeOptions {
        viewport: egui::ViewportBuilder::default().with_inner_size([420.0, 170.0]),
        ..Default::default()
    };
    eframe::run_native("Melodix (Rust)", options, Box::new(move |cc| {
        let (shared, ctx) = (state.clone(), cc.egui_ctx.clone());
        let worker = std::thread::spawn(move || {
            if let Err(e) = cdp::run(&shared, &received, || ctx.request_repaint()) {
                let mut s = shared.lock().unwrap();
                s.title.clear();
                s.status = format!("Erreur : {e}");
                ctx.request_repaint();
            }
        });
        Ok(Box::new(App { state, commands, worker: Some(worker) }))
    }))
}
