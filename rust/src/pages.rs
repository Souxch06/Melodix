//! The screens: the menu, the player bar, home, search, library, settings.

use crate::cdp::{Command, Fetch};
use crate::home::{self, Card};
use crate::settings::{self, ACCENTS, QUALITIES, THEMES};
use crate::{App, Page, State};
use eframe::egui::{self, Color32, RichText};
use serde_json::json;

const CARD: f32 = 140.0;

fn clock(ms: f64) -> String { let s = (ms / 1000.0).max(0.0) as u64; format!("{}:{:02}", s / 60, s % 60) }

impl App {
    pub fn accent(&self) -> Color32 { let [r, g, b] = ACCENTS[self.settings.accent].1; Color32::from_rgb(r, g, b) }

    pub fn apply_look(&self, ctx: &egui::Context) {
        let mut look = egui::Visuals::dark();
        look.panel_fill = Color32::from_gray(THEMES[self.settings.theme].1);
        look.selection.bg_fill = self.accent().gamma_multiply(0.6);
        look.hyperlink_color = self.accent();
        ctx.set_visuals(look);
        ctx.set_zoom_factor(self.settings.zoom);
    }

    pub fn call(&self, method: &'static str, args: serde_json::Value) { let _ = self.commands.send(Command::Call(method, args)); }

    pub fn open(&mut self, page: Page) {
        self.page = page;
        // Read again at each visit.
        if page == Page::Library { self.library_asked = None; }
        if page == Page::Settings { self.autostart = settings::starts_with_windows(); }
    }

    pub fn set_volume(&mut self, level: f32) {
        self.volume = level.clamp(0.0, 1.0);
        self.settings.volume = self.volume;
        self.call("volume.set", json!({ "level": self.volume }));
    }

    pub fn menu(&mut self, ctx: &egui::Context) {
        egui::SidePanel::left("menu").resizable(false).exact_width(150.0).show(ctx, |ui| {
            ui.add_space(12.0);
            ui.heading(RichText::new("Melodix").color(self.accent()));
            ui.add_space(12.0);
            for (page, label) in [(Page::Home, "Accueil"), (Page::Search, "Rechercher"), (Page::Library, "Bibliothèque"), (Page::Settings, "Paramètres")] {
                if ui.add_sized([134.0, 34.0], egui::SelectableLabel::new(self.page == page, RichText::new(label).size(15.0))).clicked() { self.open(page); }
            }
        });
    }

    pub fn bar(&mut self, ctx: &egui::Context, s: &State) {
        egui::TopBottomPanel::bottom("player").show(ctx, |ui| {
            ui.add_space(8.0);
            ui.horizontal(|ui| {
                ui.vertical(|ui| {
                    ui.set_width(220.0);
                    ui.add(egui::Label::new(RichText::new(if s.title.is_empty() { "Rien en lecture" } else { &s.title }).strong()).truncate());
                    ui.add(egui::Label::new(if s.title.is_empty() { &s.status } else { &s.artists }).truncate());
                });
                ui.vertical(|ui| {
                    ui.set_width((ui.available_width() - 170.0).max(260.0));
                    ui.horizontal(|ui| {
                        ui.add_space(((ui.available_width() - 330.0) / 2.0).max(0.0));
                        if ui.selectable_label(s.shuffle, "Aléatoire").clicked() { self.call("player.setShuffle", json!({ "on": !s.shuffle })); }
                        if ui.button("Précédent").clicked() { self.call("player.previous", json!({})); }
                        if ui.button(if s.paused { "Lecture" } else { "Pause" }).clicked() { self.toggle_play(s); }
                        if ui.button("Suivant").clicked() { self.call("player.next", json!({})); }
                        let repeat = ["Répéter", "Répéter tout", "Répéter 1"][s.repeat.min(2)];
                        if ui.selectable_label(s.repeat > 0, repeat).clicked() { self.call("player.setRepeat", json!({ "mode": (s.repeat + 1) % 3 })); }
                    });
                    ui.horizontal(|ui| {
                        let mut at = self.seeking.unwrap_or_else(|| s.position_now());
                        ui.label(clock(at));
                        ui.spacing_mut().slider_width = (ui.available_width() - 50.0).max(60.0);
                        let slider = ui.add(egui::Slider::new(&mut at, 0.0..=s.duration.max(1.0)).show_value(false));
                        if slider.dragged() { self.seeking = Some(at); }
                        else if slider.drag_stopped() || slider.changed() {
                            self.seeking = None;
                            self.call("player.seek", json!({ "positionMs": at as u64 }));
                        }
                        ui.label(clock(s.duration));
                    });
                });
                ui.vertical(|ui| {
                    ui.label("Volume");
                    let mut level = self.volume;
                    if ui.add(egui::Slider::new(&mut level, 0.0..=1.0).show_value(false)).changed() { self.set_volume(level); }
                });
            });
            ui.add_space(6.0);
        });
    }

    pub fn toggle_play(&self, s: &State) { self.call(if s.paused { "player.resume" } else { "player.pause" }, json!({})); }

    pub fn central(&mut self, ctx: &egui::Context, s: &State) {
        egui::CentralPanel::default().show(ctx, |ui| {
            egui::ScrollArea::vertical().id_salt(self.page as u8).auto_shrink(false).show(ui, |ui| match self.page {
                Page::Home => self.home(ui, s),
                Page::Search => self.search(ui, s),
                Page::Library => self.library(ui, s),
                Page::Settings => self.settings_page(ui),
            });
        });
    }

    fn shelves(&mut self, ui: &mut egui::Ui, shelves: &[home::Shelf]) {
        for (n, shelf) in shelves.iter().enumerate() {
            ui.add_space(16.0);
            ui.label(RichText::new(&shelf.title).size(18.0).strong());
            ui.add_space(6.0);
            egui::ScrollArea::horizontal().id_salt(("shelf", n)).show(ui, |ui| {
                ui.horizontal(|ui| for card in &shelf.cards { self.card(ui, card) });
            });
        }
        ui.add_space(12.0);
    }

    fn home(&mut self, ui: &mut egui::Ui, s: &State) {
        let Some(home) = &s.home else { ui.label(&s.status); return };
        ui.heading(RichText::new(if home.greeting.is_empty() { "Accueil" } else { &home.greeting }).size(26.0));
        self.shelves(ui, &home.shelves);
    }

    fn search(&mut self, ui: &mut egui::Ui, s: &State) {
        ui.heading(RichText::new("Rechercher").size(26.0));
        let field = ui.add(egui::TextEdit::singleline(&mut self.term).hint_text("Que souhaitez-vous écouter ?").desired_width(420.0));
        if self.focus_search { field.request_focus(); self.focus_search = false; }
        if field.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter)) && !self.term.trim().is_empty() {
            let _ = self.commands.send(Command::Fetch(Fetch::Search, home::search_request(self.term.trim())));
        }
        ui.label(RichText::new("Appuyez sur Entrée pour chercher").weak());
        if let Some(found) = &s.found {
            if found.is_empty() { ui.label("Aucun résultat."); }
            self.shelves(ui, found);
        }
    }

    fn library(&mut self, ui: &mut egui::Ui, s: &State) {
        ui.heading(RichText::new("Bibliothèque").size(26.0));
        ui.add_space(8.0);
        // Asked once the player is there, and again while no answer came.
        if s.ready && self.library_asked.is_none_or(|t| s.library.is_none() && t.elapsed().as_secs() > 15) {
            self.library_asked = Some(std::time::Instant::now());
            let _ = self.commands.send(Command::Fetch(Fetch::Library, home::library_request()));
        }
        let Some(rows) = &s.library else { ui.label(if s.ready { "Chargement…" } else { &s.status }); return };
        ui.horizontal_wrapped(|ui| for card in rows.iter() { self.card(ui, card) });
    }

    fn card(&mut self, ui: &mut egui::Ui, card: &Card) {
        ui.allocate_ui(egui::vec2(CARD, CARD + 40.0), |ui| {
            ui.set_width(CARD);
            ui.vertical(|ui| {
                let (space, response) = ui.allocate_exact_size(egui::vec2(CARD, CARD), egui::Sense::click());
                if ui.is_rect_visible(space) {
                    ui.painter().rect_filled(space, 6.0, Color32::from_gray(40));
                    if let Some(picture) = self.covers.get(ui.ctx(), &card.image) {
                        egui::Image::new(picture).corner_radius(6.0).paint_at(ui, space);
                    }
                }
                if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { self.call("player.play", card.play.clone()); }
                ui.add(egui::Label::new(RichText::new(&card.title).strong()).truncate());
                ui.add(egui::Label::new(RichText::new(&card.subtitle).weak()).truncate());
            });
        });
    }

    fn settings_page(&mut self, ui: &mut egui::Ui) {
        let before = self.settings.clone();
        let section = |ui: &mut egui::Ui, title: &str| { ui.add_space(18.0); ui.label(RichText::new(title).size(18.0).strong()); ui.add_space(4.0); };
        ui.heading(RichText::new("Paramètres").size(26.0));

        section(ui, "Apparence");
        ui.horizontal(|ui| { ui.label("Thème"); for (i, (name, _)) in THEMES.iter().enumerate() { ui.selectable_value(&mut self.settings.theme, i, *name); } });
        ui.horizontal(|ui| { ui.label("Couleur d’accentuation"); for (i, (name, _)) in ACCENTS.iter().enumerate() { ui.selectable_value(&mut self.settings.accent, i, *name); } });
        ui.horizontal(|ui| {
            ui.label("Taille de l’affichage");
            for (zoom, name) in [(0.9, "Petite"), (1.0, "Normale"), (1.2, "Grande"), (1.4, "Très grande")] { ui.selectable_value(&mut self.settings.zoom, zoom, name); }
        });

        section(ui, "Lecture");
        ui.checkbox(&mut self.settings.keep_volume, "Retenir le volume");
        ui.checkbox(&mut self.settings.resume, "Reprendre la lecture à l’ouverture");
        if ui.checkbox(&mut self.autostart, "Lancer au démarrage de Windows").changed() {
            settings::set_start_with_windows(self.autostart);
            self.autostart = settings::starts_with_windows();
        }
        ui.horizontal(|ui| {
            ui.label("Qualité du streaming");
            for (i, (name, level)) in QUALITIES.iter().enumerate() {
                if ui.selectable_value(&mut self.settings.quality, i, *name).clicked() { self.call("player.setAudioQuality", json!({ "level": level })); }
            }
        });

        section(ui, "Compte");
        if ui.button("Se déconnecter de Spotify").clicked() { let _ = self.commands.send(Command::SignOut); }

        section(ui, "Raccourcis");
        for (keys, what) in [("Espace", "Lecture ou pause"), ("Ctrl + Gauche / Droite", "Titre précédent ou suivant"), ("Ctrl + Haut / Bas", "Volume"),
            ("Ctrl + S", "Aléatoire"), ("Ctrl + R", "Répétition"), ("Ctrl + F", "Rechercher")] {
            ui.horizontal(|ui| { ui.label(RichText::new(keys).color(self.accent())); ui.label(what); });
        }

        section(ui, "À propos");
        ui.label(format!("Melodix (Rust) {} · GPL-3.0, d’après Myspoti", env!("CARGO_PKG_VERSION")));
        ui.hyperlink_to("Code source", "https://github.com/Souxch06/Melodix");

        if self.settings != before {
            self.apply_look(ui.ctx());
            self.settings.save(&self.settings_file);
        }
    }

    pub fn shortcuts(&mut self, ctx: &egui::Context, s: &State) {
        // Not while a field is typed in.
        if ctx.wants_keyboard_input() { return; }
        let pressed = |key| ctx.input(|i| i.key_pressed(key) && i.modifiers.command);
        if ctx.input(|i| i.key_pressed(egui::Key::Space) && !i.modifiers.command) { self.toggle_play(s); }
        if pressed(egui::Key::ArrowRight) { self.call("player.next", json!({})); }
        if pressed(egui::Key::ArrowLeft) { self.call("player.previous", json!({})); }
        if pressed(egui::Key::ArrowUp) { self.set_volume(self.volume + 0.05); }
        if pressed(egui::Key::ArrowDown) { self.set_volume(self.volume - 0.05); }
        if pressed(egui::Key::S) { self.call("player.setShuffle", json!({ "on": !s.shuffle })); }
        if pressed(egui::Key::R) { self.call("player.setRepeat", json!({ "mode": (s.repeat + 1) % 3 })); }
        if pressed(egui::Key::F) { self.open(Page::Search); self.focus_search = true; }
    }
}
