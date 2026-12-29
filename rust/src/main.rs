//! Melodix in Rust (GPL-3.0, based on Myspoti: https://github.com/kota-zo/myspoti).
//! Same way of playing as the Kotlin app: Chrome holds the Web Player, its window out of sight,
//! and the same page script (player-bridge.js) drives it.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod cdp;
mod covers;
mod home;

use cdp::Command;
use eframe::egui;
use serde_json::{json, Value};
use std::sync::mpsc::{channel, Sender};
use std::sync::{Arc, Mutex};

const GREEN: egui::Color32 = egui::Color32::from_rgb(30, 215, 96);
const CARD: f32 = 140.0;

#[derive(Default, Clone)]
pub struct State {
    pub status: String,
    pub title: String,
    pub artists: String,
    pub paused: bool,
    pub home: Option<Arc<home::Home>>,
}

struct App {
    state: Arc<Mutex<State>>,
    commands: Sender<Command>,
    worker: Option<std::thread::JoinHandle<()>>,
    covers: covers::Covers,
}

impl App {
    fn call(&self, method: &'static str, args: Value) { let _ = self.commands.send(Command::Call(method, args)); }

    fn bar(&self, ctx: &egui::Context, s: &State) {
        egui::TopBottomPanel::bottom("player").show(ctx, |ui| {
            ui.add_space(8.0);
            ui.horizontal(|ui| {
                ui.vertical(|ui| {
                    ui.set_width((ui.available_width() - 290.0).max(80.0));
                    ui.add(egui::Label::new(egui::RichText::new(if s.title.is_empty() { "Rien en lecture" } else { &s.title }).strong()).truncate());
                    ui.add(egui::Label::new(if s.title.is_empty() { &s.status } else { &s.artists }).truncate());
                });
                let button = |ui: &mut egui::Ui, text: &str| ui.add_sized([86.0, 32.0], egui::Button::new(text)).clicked();
                if button(ui, "Précédent") { self.call("player.previous", json!({})); }
                if button(ui, if s.paused { "Lecture" } else { "Pause" }) { self.call(if s.paused { "player.resume" } else { "player.pause" }, json!({})); }
                if button(ui, "Suivant") { self.call("player.next", json!({})); }
            });
            ui.add_space(8.0);
        });
    }

    fn page(&mut self, ctx: &egui::Context, s: &State) {
        egui::CentralPanel::default().show(ctx, |ui| {
            let Some(home) = &s.home else {
                ui.centered_and_justified(|ui| ui.label(&s.status));
                return;
            };
            egui::ScrollArea::vertical().auto_shrink(false).show(ui, |ui| {
                ui.heading(egui::RichText::new(if home.greeting.is_empty() { "Accueil" } else { &home.greeting }).size(26.0));
                for (n, shelf) in home.shelves.iter().enumerate() {
                    ui.add_space(16.0);
                    ui.label(egui::RichText::new(&shelf.title).size(18.0).strong());
                    ui.add_space(6.0);
                    egui::ScrollArea::horizontal().id_salt(n).show(ui, |ui| {
                        ui.horizontal(|ui| for card in &shelf.cards { self.card(ui, card) });
                    });
                }
                ui.add_space(12.0);
            });
        });
    }

    fn card(&mut self, ui: &mut egui::Ui, card: &home::Card) {
        ui.allocate_ui(egui::vec2(CARD, CARD + 40.0), |ui| {
            ui.set_width(CARD);
            ui.vertical(|ui| {
                let (space, response) = ui.allocate_exact_size(egui::vec2(CARD, CARD), egui::Sense::click());
                if ui.is_rect_visible(space) {
                    ui.painter().rect_filled(space, 6.0, egui::Color32::from_gray(40));
                    if let Some(picture) = self.covers.get(ui.ctx(), &card.image) {
                        egui::Image::new(picture).corner_radius(6.0).paint_at(ui, space);
                    }
                }
                if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() {
                    self.call("player.play", json!({ "contextUri": card.uri }));
                }
                ui.add(egui::Label::new(egui::RichText::new(&card.title).strong()).truncate());
                ui.add(egui::Label::new(egui::RichText::new(&card.subtitle).weak()).truncate());
            });
        });
    }
}

impl eframe::App for App {
    fn update(&mut self, ctx: &egui::Context, _: &mut eframe::Frame) {
        let s = self.state.lock().unwrap().clone();
        self.bar(ctx, &s);
        self.page(ctx, &s);
    }

    fn on_exit(&mut self, _: Option<&eframe::glow::Context>) {
        // Chrome goes with Melodix: left open it would keep playing with no window to stop it.
        let _ = self.commands.send(Command::Quit);
        if let Some(w) = self.worker.take() { let _ = w.join(); }
    }
}

fn main() -> eframe::Result {
    let state = Arc::new(Mutex::new(State { status: "Démarrage…".into(), paused: true, ..Default::default() }));
    let (commands, received) = channel();
    let options = eframe::NativeOptions {
        viewport: egui::ViewportBuilder::default().with_inner_size([1000.0, 700.0]).with_min_inner_size([520.0, 360.0]),
        ..Default::default()
    };
    eframe::run_native("Melodix (Rust)", options, Box::new(move |cc| {
        let mut look = egui::Visuals::dark();
        look.panel_fill = egui::Color32::from_gray(18);
        look.selection.bg_fill = GREEN;
        cc.egui_ctx.set_visuals(look);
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
        Ok(Box::new(App { state, commands, worker: Some(worker), covers: covers::Covers::new(cc.egui_ctx.clone()) }))
    }))
}
