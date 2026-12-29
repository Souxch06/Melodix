//! The screens, laid out as the phone's: floating bars in Immersive, docked ones in Classic.

use crate::cdp::{Command, Fetch};
use crate::home::{self, Card};
use crate::look::{self, bold, chip, line, plain, Icon, MUTED, TEXT};
use crate::settings::{self, ACCENTS, QUALITIES, THEMES};
use crate::{App, Page, State};
use eframe::egui::{self, pos2, vec2, Align2, Color32, Rect, RichText, Sense, Stroke, StrokeKind, Ui};
use serde_json::json;

const CARD: f32 = 188.0;
const SURFACE: Color32 = Color32::from_rgb(32, 32, 36);
/** What a page leaves free at its end, under the floating bars. */
const ROOM: f32 = 170.0;
const TABS: [(Page, Icon, &str); 3] = [(Page::Home, Icon::Home, "Accueil"), (Page::Library, Icon::Library, "Bibliothèque"), (Page::Settings, Icon::Settings, "Paramètres")];

fn clock(ms: f64) -> String { let s = (ms / 1000.0).max(0.0) as u64; format!("{}:{:02}", s / 60, s % 60) }

fn title(ui: &mut Ui, text: &str, size: f32) { ui.label(RichText::new(text).font(bold(size)).color(TEXT)); }

impl App {
    pub fn accent(&self) -> Color32 { let [r, g, b] = ACCENTS[self.settings.accent].1; Color32::from_rgb(r, g, b) }

    pub fn apply_look(&self, ctx: &egui::Context) {
        let mut look = egui::Visuals::dark();
        look.panel_fill = Color32::from_gray(THEMES[self.settings.theme].1);
        look.selection.bg_fill = self.accent().gamma_multiply(0.6);
        look.hyperlink_color = self.accent();
        look.widgets.inactive.corner_radius = 8.0.into();
        ctx.set_visuals(look);
        ctx.set_zoom_factor(self.settings.zoom);
        ctx.style_mut(|s| s.spacing.item_spacing = vec2(10.0, 6.0));
        look::fonts(ctx, self.settings.classic);
    }

    pub fn call(&self, method: &'static str, args: serde_json::Value) { let _ = self.commands.send(Command::Call(method, args)); }

    pub fn open(&mut self, page: Page) {
        self.page = page;
        // Read again at each visit.
        if page == Page::Library { self.library_asked = None; }
        if page == Page::Settings { self.autostart = settings::starts_with_windows(); }
        if page == Page::Search { self.focus_search = true; }
    }

    pub fn set_volume(&mut self, level: f32) {
        self.volume = level.clamp(0.0, 1.0);
        self.settings.volume = self.volume;
        self.call("volume.set", json!({ "level": self.volume }));
    }

    pub fn toggle_play(&self, s: &State) { self.call(if s.paused { "player.resume" } else { "player.pause" }, json!({})); }

    /** The mini player and the tab bar, over the page. */
    pub fn bars(&mut self, ctx: &egui::Context, s: &State) {
        let classic = self.settings.classic;
        let screen = ctx.screen_rect().width();
        let width = if classic { screen } else { (screen - 24.0).min(760.0) };
        egui::Area::new("bars".into()).anchor(Align2::CENTER_BOTTOM, vec2(0.0, if classic { 0.0 } else { -12.0 })).show(ctx, |ui| {
            ui.set_width(width);
            self.mini_player(ui, s, width);
            ui.add_space(8.0);
            self.tab_bar(ui, width);
        });
    }

    fn capsule(&self, ui: &Ui, rect: Rect) {
        if self.settings.classic { ui.painter().rect_filled(rect, 8.0, Color32::from_rgb(42, 42, 42)); return; }
        ui.painter().rect(rect, rect.height().min(56.0_f32) / 2.0, Color32::from_rgba_unmultiplied(44, 44, 52, 238), Stroke::new(1.0_f32, Color32::from_white_alpha(30)), StrokeKind::Inside);
    }

    fn mini_player(&mut self, ui: &mut Ui, s: &State, width: f32) {
        let (rect, _) = ui.allocate_exact_size(vec2(width, 76.0), Sense::hover());
        let rect = if self.settings.classic { rect.shrink2(vec2(8.0, 0.0)) } else { rect };
        self.capsule(ui, rect);
        let cover = Rect::from_min_size(rect.min + vec2(14.0, 11.0), vec2(46.0, 46.0));
        ui.painter().rect_filled(cover, 8.0, Color32::from_gray(60));
        if let Some(picture) = self.covers.get(ui.ctx(), &s.image) { egui::Image::new(picture).corner_radius(8.0).paint_at(ui, cover); }
        let name = if s.title.is_empty() { "Rien en lecture" } else { &s.title };
        let below = if s.title.is_empty() { &s.status } else { &s.artists };
        let room = (rect.width() - 430.0).max(120.0);
        line(ui, cover.right_top() + vec2(12.0, 4.0), room, name, bold(15.0), TEXT);
        line(ui, cover.right_top() + vec2(12.0, 26.0), room, below, plain(13.0), MUTED);
        let controls = Rect::from_min_max(pos2(rect.right() - 340.0, rect.top() + 8.0), pos2(rect.right() - 8.0, rect.top() + 60.0));
        ui.allocate_new_ui(egui::UiBuilder::new().max_rect(controls).layout(egui::Layout::right_to_left(egui::Align::Center)), |ui| {
            ui.spacing_mut().item_spacing.x = 4.0;
            let shade = |on: bool| if on { self.accent() } else { MUTED };
            if look::button(ui, Icon::Repeat, 18.0, shade(s.repeat > 0), s.repeat > 0).on_hover_text(["Répétition", "Tout répéter", "Ce titre en boucle"][s.repeat.min(2)]).clicked() {
                self.call("player.setRepeat", json!({ "mode": (s.repeat + 1) % 3 }));
            }
            if look::button(ui, Icon::Next, 22.0, TEXT, false).clicked() { self.call("player.next", json!({})); }
            if look::button(ui, if s.paused { Icon::Play } else { Icon::Pause }, 26.0, TEXT, false).clicked() { self.toggle_play(s); }
            if look::button(ui, Icon::Previous, 22.0, TEXT, false).clicked() { self.call("player.previous", json!({})); }
            if look::button(ui, Icon::Shuffle, 18.0, shade(s.shuffle), s.shuffle).on_hover_text("Aléatoire").clicked() { self.call("player.setShuffle", json!({ "on": !s.shuffle })); }
            if width > 700.0 {
                ui.spacing_mut().slider_width = 70.0;
                let mut level = self.volume;
                if ui.add(egui::Slider::new(&mut level, 0.0..=1.0).show_value(false)).on_hover_text("Volume").changed() { self.set_volume(level); }
            }
        });
        // The thin progress line along the bottom of the capsule; a click or a drag seeks.
        let bar = Rect::from_min_max(pos2(rect.left() + 26.0, rect.bottom() - 12.0), pos2(rect.right() - 26.0, rect.bottom() - 9.0));
        let touch = ui.interact(bar.expand2(vec2(0.0, 6.0)), ui.id().with("seek"), Sense::click_and_drag());
        let length = s.duration.max(1.0);
        if let Some(p) = touch.interact_pointer_pos() { self.seeking = Some(((p.x - bar.left()) / bar.width()).clamp(0.0, 1.0) as f64 * length); }
        if let Some(at) = self.seeking {
            if touch.drag_stopped() || touch.clicked() { self.seeking = None; self.call("player.seek", json!({ "positionMs": at as u64 })); }
        }
        let at = self.seeking.unwrap_or_else(|| s.position_now());
        ui.painter().rect_filled(bar, 2.0, Color32::from_white_alpha(40));
        ui.painter().rect_filled(Rect::from_min_size(bar.min, vec2(bar.width() * (at / length) as f32, bar.height())), 2.0, TEXT);
        if touch.hovered() { touch.on_hover_text(format!("{} / {}", clock(at), clock(s.duration))); }
    }

    fn tab_bar(&mut self, ui: &mut Ui, width: f32) {
        let classic = self.settings.classic;
        let (rect, _) = ui.allocate_exact_size(vec2(width, 62.0), Sense::hover());
        let mut tabs: Vec<(Page, Icon, &str)> = TABS.to_vec();
        // Classic docks every tab, search among them; Immersive keeps search in its own circle.
        if classic { tabs.insert(1, (Page::Search, Icon::Search, "Rechercher")); }
        let pill = if classic {
            ui.painter().rect_filled(rect, 0.0, ui.visuals().panel_fill);
            Rect::from_center_size(rect.center(), vec2(width.min(600.0), 62.0))
        } else {
            let pill = Rect::from_min_size(pos2(rect.center().x - 260.0, rect.top()), vec2(448.0, 62.0));
            self.capsule(ui, pill);
            let circle = Rect::from_min_size(pill.right_top() + vec2(10.0, 0.0), vec2(62.0, 62.0));
            self.capsule(ui, circle);
            let touch = ui.interact(circle, ui.id().with("search"), Sense::click()).on_hover_cursor(egui::CursorIcon::PointingHand);
            look::draw(ui, Icon::Search, circle.center(), 24.0, if self.page == Page::Search { self.accent() } else { MUTED });
            if touch.clicked() { self.open(Page::Search); }
            pill.shrink(6.0)
        };
        let each: f32 = pill.width() / tabs.len() as f32;
        for (i, (page, icon, label)) in tabs.into_iter().enumerate() {
            let cell = Rect::from_min_size(pos2(pill.left() + each * i as f32, pill.top()), vec2(each, pill.height()));
            let touch = ui.interact(cell, ui.id().with(label), Sense::click()).on_hover_cursor(egui::CursorIcon::PointingHand);
            let chosen = self.page == page;
            if chosen && !classic { ui.painter().rect_filled(cell, cell.height() / 2.0, Color32::from_white_alpha(16)); }
            let color = if !chosen { MUTED } else if classic { TEXT } else { self.accent() };
            look::draw(ui, icon, cell.center() - vec2(0.0, 8.0), 22.0, color);
            ui.painter().text(cell.center() + vec2(0.0, 15.0), Align2::CENTER_CENTER, label, plain(11.0), color);
            if touch.clicked() { self.open(page); }
        }
    }

    pub fn central(&mut self, ctx: &egui::Context, s: &State) {
        let frame = egui::Frame::new().fill(ctx.style().visuals.panel_fill).inner_margin(egui::Margin { left: 24, right: 24, top: 14, bottom: 0 });
        egui::CentralPanel::default().frame(frame).show(ctx, |ui| {
            egui::ScrollArea::vertical().id_salt(self.page as u8).auto_shrink(false).show(ui, |ui| {
                match self.page {
                    Page::Home => self.home(ui, s),
                    Page::Search => self.search(ui, s),
                    Page::Library => self.library(ui, s),
                    Page::Settings => self.settings_page(ui),
                }
                ui.add_space(ROOM);
            });
        });
    }

    fn play(&self, card: &Card) { self.call("player.play", card.play.clone()); }

    fn picture(&mut self, ui: &mut Ui, at: Rect, url: &str, radius: f32) {
        if !ui.is_rect_visible(at) { return; }
        ui.painter().rect_filled(at, radius, Color32::from_gray(40));
        if let Some(picture) = self.covers.get(ui.ctx(), url) { egui::Image::new(picture).corner_radius(radius).paint_at(ui, at); }
    }

    /** A large cover with its title written over its darkened foot, as the phone's shelves. */
    fn card(&mut self, ui: &mut Ui, card: &Card) {
        let (space, response) = ui.allocate_exact_size(vec2(CARD, CARD), Sense::click());
        if ui.is_rect_visible(space) {
            self.picture(ui, space, &card.image, 14.0);
            // A smooth shade down to the rounded foot, so the title reads on any picture.
            let dark = Color32::from_black_alpha(215);
            let (top, foot) = (space.bottom() - 90.0, space.bottom() - 14.0);
            let mut shade = egui::Mesh::default();
            for (x, y, color) in [(space.left(), top, Color32::TRANSPARENT), (space.right(), top, Color32::TRANSPARENT), (space.right(), foot, dark), (space.left(), foot, dark)] {
                shade.colored_vertex(pos2(x, y), color);
            }
            shade.add_triangle(0, 1, 2);
            shade.add_triangle(0, 2, 3);
            ui.painter().add(shade);
            ui.painter().rect_filled(Rect::from_min_max(pos2(space.left(), foot), space.right_bottom()), egui::CornerRadius { nw: 0, ne: 0, sw: 14, se: 14 }, dark);
            let at = pos2(space.left() + 12.0, space.bottom() - 46.0);
            line(ui, at, CARD - 24.0, &card.title, bold(15.0), TEXT);
            line(ui, at + vec2(0.0, 21.0), CARD - 24.0, &card.subtitle, plain(12.0), MUTED);
            if response.hovered() {
                let c = space.right_top() + vec2(-30.0, 30.0);
                ui.painter().circle_filled(c, 20.0, self.accent());
                look::draw(ui, Icon::Play, c, 20.0, Color32::BLACK);
            }
        }
        if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { self.play(card); }
    }

    /** One row of a list: cover, title, subtitle. */
    fn row(&mut self, ui: &mut Ui, card: &Card) {
        let (space, response) = ui.allocate_exact_size(vec2(ui.available_width(), 64.0), Sense::click());
        if ui.is_rect_visible(space) {
            if response.hovered() { ui.painter().rect_filled(space, 12.0, Color32::from_white_alpha(14)); }
            let cover = Rect::from_min_size(space.min + vec2(8.0, 6.0), vec2(52.0, 52.0));
            self.picture(ui, cover, &card.image, if card.uri.contains(":artist:") { 26.0 } else { 8.0 });
            let room = space.width() - 90.0;
            line(ui, cover.right_top() + vec2(14.0, 6.0), room, &card.title, bold(15.0), TEXT);
            line(ui, cover.right_top() + vec2(14.0, 29.0), room, &card.subtitle, plain(13.0), MUTED);
        }
        if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { self.play(card); }
    }

    /** The compact tiles at the top of the home page. */
    fn tiles(&mut self, ui: &mut Ui, cards: &[Card]) {
        let across = ((ui.available_width() / 260.0) as usize).clamp(2, 4);
        let width = (ui.available_width() - 10.0 * (across - 1) as f32 - 12.0) / across as f32;
        for chunk in cards.chunks(across).take(8 / across) {
            ui.horizontal(|ui| for card in chunk {
                let (space, response) = ui.allocate_exact_size(vec2(width, 58.0), Sense::click());
                ui.painter().rect_filled(space, 12.0, if response.hovered() { Color32::from_rgb(48, 48, 54) } else { SURFACE });
                self.picture(ui, Rect::from_min_size(space.min, vec2(58.0, 58.0)), &card.image, 12.0);
                line(ui, space.min + vec2(70.0, 20.0), width - 80.0, &card.title, bold(14.0), TEXT);
                if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { self.play(card); }
            });
            ui.add_space(4.0);
        }
    }

    fn shelf(&mut self, ui: &mut Ui, n: usize, shelf: &home::Shelf) {
        ui.add_space(18.0);
        title(ui, &shelf.title, 22.0);
        ui.add_space(6.0);
        egui::ScrollArea::horizontal().id_salt(("shelf", n)).scroll_bar_visibility(egui::scroll_area::ScrollBarVisibility::VisibleWhenNeeded).show(ui, |ui| {
            ui.horizontal(|ui| for card in &shelf.cards { self.card(ui, card) });
        });
    }

    fn home(&mut self, ui: &mut Ui, s: &State) {
        let Some(home) = &s.home else { ui.add_space(40.0); ui.label(RichText::new(&s.status).color(MUTED)); return };
        title(ui, if home.greeting.is_empty() { "Accueil" } else { &home.greeting }, 34.0);
        ui.add_space(8.0);
        // The first shelf, untitled by Spotify, is the quick grid.
        let grid = home.shelves.first().is_some_and(|f| f.title.is_empty());
        if grid { self.tiles(ui, &home.shelves[0].cards); }
        for (n, shelf) in home.shelves.iter().enumerate().skip(grid as usize) { self.shelf(ui, n, shelf); }
    }

    fn search(&mut self, ui: &mut Ui, s: &State) {
        title(ui, "Recherche", 34.0);
        ui.add_space(8.0);
        let field = ui.add(egui::TextEdit::singleline(&mut self.term).hint_text("Que souhaitez-vous écouter ?")
            .font(plain(16.0)).margin(vec2(16.0, 12.0)).desired_width(ui.available_width().min(720.0)));
        if self.focus_search { field.request_focus(); self.focus_search = false; }
        if field.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter)) && !self.term.trim().is_empty() {
            let _ = self.commands.send(Command::Fetch(Fetch::Search, home::search_request(self.term.trim())));
        }
        let Some(found) = &s.found else { return };
        if found.is_empty() { ui.label("Aucun résultat."); }
        for (n, shelf) in found.iter().enumerate() {
            if shelf.title != "Titres" { self.shelf(ui, 100 + n, shelf); continue; }
            ui.add_space(18.0);
            title(ui, &shelf.title, 22.0);
            for card in shelf.cards.iter().take(8) { self.row(ui, card); }
        }
    }

    fn library(&mut self, ui: &mut Ui, s: &State) {
        title(ui, "Bibliothèque", 34.0);
        ui.add_space(8.0);
        let accent = self.accent();
        ui.horizontal(|ui| {
            for (kind, label) in [("", "Tout"), (":playlist:", "Playlists"), (":artist:", "Artistes"), (":album:", "Albums"), (":show:", "Podcasts")] {
                if chip(ui, label, self.filter == kind, accent) { self.filter = kind; }
            }
        });
        ui.add_space(10.0);
        // Asked once the player is there, and again while no answer came.
        if s.ready && self.library_asked.is_none_or(|t| s.library.is_none() && t.elapsed().as_secs() > 15) {
            self.library_asked = Some(std::time::Instant::now());
            let _ = self.commands.send(Command::Fetch(Fetch::Library, home::library_request()));
        }
        let Some(rows) = &s.library else { ui.label(if s.ready { "Chargement…" } else { &s.status }); return };
        let kind = self.filter;
        for card in rows.iter().filter(|c| c.uri.contains(kind)) { self.row(ui, card); }
    }

    /** A titled card of settings, as the phone groups them. */
    fn group(ui: &mut Ui, name: &str, inside: impl FnOnce(&mut Ui)) {
        ui.add_space(16.0);
        title(ui, name, 20.0);
        ui.add_space(4.0);
        egui::Frame::new().fill(SURFACE).corner_radius(18.0).inner_margin(16.0).show(ui, |ui| {
            ui.set_width(ui.available_width().min(760.0));
            ui.spacing_mut().item_spacing = vec2(8.0, 12.0);
            inside(ui);
        });
    }

    fn settings_page(&mut self, ui: &mut Ui) {
        let before = self.settings.clone();
        let accent = self.accent();
        title(ui, "Paramètres", 34.0);
        Self::group(ui, "Apparence", |ui| {
            ui.checkbox(&mut self.settings.classic, "Affichage Classique (barres collées en bas, police du mode Classique)");
            ui.label(RichText::new("Fond").color(MUTED));
            ui.horizontal(|ui| for (i, (name, _)) in THEMES.iter().enumerate() { if chip(ui, name, self.settings.theme == i, accent) { self.settings.theme = i; } });
            ui.label(RichText::new("Couleur d’accentuation").color(MUTED));
            ui.horizontal(|ui| for (i, (name, _)) in ACCENTS.iter().enumerate() { if chip(ui, name, self.settings.accent == i, accent) { self.settings.accent = i; } });
            ui.label(RichText::new("Taille de l’affichage").color(MUTED));
            ui.horizontal(|ui| for (zoom, name) in [(0.9, "Petite"), (1.0, "Normale"), (1.2, "Grande"), (1.4, "Très grande")] {
                if chip(ui, name, self.settings.zoom == zoom, accent) { self.settings.zoom = zoom; }
            });
        });
        Self::group(ui, "Lecture", |ui| {
            ui.checkbox(&mut self.settings.keep_volume, "Retenir le volume");
            ui.checkbox(&mut self.settings.resume, "Reprendre la lecture à l’ouverture");
            if ui.checkbox(&mut self.autostart, "Lancer au démarrage de Windows").changed() {
                settings::set_start_with_windows(self.autostart);
                self.autostart = settings::starts_with_windows();
            }
            ui.label(RichText::new("Qualité du streaming").color(MUTED));
            ui.horizontal(|ui| for (i, (name, level)) in QUALITIES.iter().enumerate() {
                if chip(ui, name, self.settings.quality == i, accent) { self.settings.quality = i; self.call("player.setAudioQuality", json!({ "level": level })); }
            });
        });
        Self::group(ui, "Compte", |ui| {
            if chip(ui, "Se déconnecter de Spotify", false, accent) { let _ = self.commands.send(Command::SignOut); }
        });
        Self::group(ui, "Raccourcis", |ui| {
            for (keys, what) in [("Espace", "Lecture ou pause"), ("Ctrl + Gauche / Droite", "Titre précédent ou suivant"), ("Ctrl + Haut / Bas", "Volume"),
                ("Ctrl + S", "Aléatoire"), ("Ctrl + R", "Répétition"), ("Ctrl + F", "Rechercher")] {
                ui.horizontal(|ui| { ui.label(RichText::new(keys).color(accent)); ui.label(what); });
            }
        });
        Self::group(ui, "À propos", |ui| {
            ui.label(format!("Melodix (Rust) {} · GPL-3.0, d’après Myspoti", env!("CARGO_PKG_VERSION")));
            ui.hyperlink_to("Code source", "https://github.com/Souxch06/Melodix");
        });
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
        if pressed(egui::Key::F) { self.open(Page::Search); }
    }
}
