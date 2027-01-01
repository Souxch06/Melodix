//! The pages added around the player: artist, stats, local files, radio, devices, the small player.

use crate::audio::{self, Item};
use crate::cdp::{Command, Fetch};
use crate::extra;
use crate::history;
use crate::look::{raised, self, bold, chip, line, plain, Icon, faded, ink, lines};
use crate::{App, Page, State};
use eframe::egui::{self, pos2, vec2, Align2, Color32, Rect, RichText, Sense, Ui};
use serde_json::json;
use std::time::{Duration, Instant};

fn title(ui: &mut Ui, text: &str, size: f32) { ui.label(RichText::new(text).font(bold(size)).color(ink())); }
fn note(ui: &mut Ui, text: &str) { ui.label(RichText::new(text).color(faded())); }

/** Nothing to show, said in the middle of the page. */
pub fn empty(ui: &mut Ui, icon: Icon, words: &str) {
    ui.add_space(48.0);
    ui.vertical_centered(|ui| {
        let (space, _) = ui.allocate_exact_size(vec2(96.0, 96.0), Sense::hover());
        ui.painter().circle_filled(space.center(), 48.0, raised());
        look::draw(ui, icon, space.center(), 40.0, faded());
        ui.add_space(12.0);
        ui.label(RichText::new(words).font(plain(15.0)).color(faded()));
    });
}

/** "Artiste vérifié", with its tick in a disc of the accent. */
fn verified(ui: &mut Ui, accent: Color32) {
    ui.horizontal(|ui| {
        let (mark, _) = ui.allocate_exact_size(vec2(18.0, 18.0), Sense::hover());
        ui.painter().circle_filled(mark.center(), 9.0, accent);
        ui.painter().line(vec![mark.center() + vec2(-4.0, 0.0), mark.center() + vec2(-1.0, 3.0), mark.center() + vec2(4.5, -3.0)], egui::Stroke::new(2.0_f32, Color32::BLACK));
        ui.label(RichText::new("Artiste vérifié").font(bold(13.0)).color(ink()));
    });
}

/** A card holding an icon, a name, a word about it and, at the right, what a click does. */
fn tile(ui: &mut Ui, icon: Icon, name: &str, detail: &str, end: Icon, on: Option<Color32>) -> bool {
    let (space, response) = ui.allocate_exact_size(vec2(ui.available_width(), 72.0), Sense::click());
    let fill = if response.hovered() { raised().gamma_multiply(1.5) } else { raised() };
    ui.painter().rect_filled(space, look::corner(20.0), fill);
    if let Some(accent) = on { ui.painter().rect_stroke(space, look::corner(20.0), egui::Stroke::new(1.5_f32, accent), egui::StrokeKind::Inside); }
    let colour = on.unwrap_or(ink());
    let disc = pos2(space.left() + 40.0, space.center().y);
    ui.painter().circle_filled(disc, 24.0, colour.gamma_multiply(0.14));
    look::draw(ui, icon, disc, 22.0, colour);
    line(ui, pos2(space.left() + 78.0, space.top() + 16.0), space.width() - 140.0, name, bold(16.0), colour);
    line(ui, pos2(space.left() + 78.0, space.top() + 41.0), space.width() - 140.0, detail, plain(13.0), faded());
    look::draw(ui, end, pos2(space.right() - 30.0, space.center().y), 18.0, faded());
    ui.add_space(4.0);
    response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked()
}
pub fn now_ms() -> u64 { std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64) }

impl App {
    pub fn open_artist(&mut self, uri: &str) {
        if self.page != Page::Artist { self.back = self.page; }
        self.page = Page::Artist;
        {
            let mut s = self.state.lock().unwrap();
            if s.artist_of != uri { (s.artist_of, s.artist) = (uri.to_string(), None); }
        }
        let _ = self.commands.send(Command::Fetch(Fetch::Artist(uri.to_string()), extra::artist_request(uri)));
    }

    pub fn artist_page(&mut self, ui: &mut Ui, s: &State) {
        let accent = self.accent();
        let Some(artist) = &s.artist else { empty(ui, Icon::Person, "Chargement…"); return };
        let wide = ui.available_width() >= 900.0;
        // The artist's own wide picture behind the name, fading into the page; else their portrait beside it.
        let banner = (!artist.banner.is_empty()).then(|| self.covers.get(ui.ctx(), &crate::covers::banner(&artist.banner)).map(|p| (p.id(), p.size_vec2()))).flatten();
        let listeners = if artist.listeners > 0 { format!("{} auditeurs par mois", thousands(artist.listeners)) } else { String::new() };
        if let Some((id, size)) = banner {
            let screen = ui.ctx().screen_rect();
            let tall = (screen.height() * 0.45).clamp(260.0, 440.0);
            let foot = ui.min_rect().top() + tall - 50.0;
            let at = Rect::from_min_max(pos2(screen.left(), foot - tall), pos2(screen.right(), foot));
            let mut painter = ui.painter().clone();
            painter.set_clip_rect(screen);
            let mut full = ui.new_child(egui::UiBuilder::new().max_rect(at));
            full.set_clip_rect(screen);
            egui::Image::new((id, size)).uv(crate::pages::crop(size, at.size())).paint_at(&full, at);
            let page = self.page_fill();
            let mut fade = egui::Mesh::default();
            for (p, color) in [(pos2(at.left(), at.center().y - 40.0), Color32::TRANSPARENT), (pos2(at.right(), at.center().y - 40.0), Color32::TRANSPARENT), (at.right_bottom(), page), (at.left_bottom(), page)] { fade.colored_vertex(p, color); }
            fade.add_triangle(0, 1, 2);
            fade.add_triangle(0, 2, 3);
            painter.add(fade);
            ui.add_space((foot - ui.cursor().top() - 120.0).max(0.0));
            if artist.verified { verified(ui, accent); }
            title(ui, &artist.name, if wide { 64.0 } else { 40.0 });
            if !listeners.is_empty() { ui.label(RichText::new(&listeners).color(ink())); }
        } else {
            if let Some(tint) = self.covers.tint(&artist.image) {
                crate::pages::wash(ui, tint.gamma_multiply(0.7), Some(ui.min_rect().top() + 400.0), Color32::TRANSPARENT);
            }
            let side = crate::pages::header_art(ui.ctx().screen_rect().height(), 240.0);
            let art = |app: &mut Self, ui: &mut Ui| {
                let (space, _) = ui.allocate_exact_size(vec2(side, side), Sense::hover());
                ui.painter().circle_filled(space.center() + vec2(0.0, 10.0), side / 2.0 + 4.0, Color32::from_black_alpha(80));
                app.picture(ui, space, &artist.image, side / 2.0);
            };
            let words = |ui: &mut Ui| {
                if artist.verified { verified(ui, accent); }
                title(ui, &artist.name, if wide { 56.0 } else { 40.0 });
                if !listeners.is_empty() { ui.label(RichText::new(&listeners).color(faded())); }
            };
            if wide {
                ui.horizontal_top(|ui| {
                    art(self, ui);
                    ui.add_space(28.0);
                    ui.vertical(|ui| { ui.add_space((side - 130.0).max(0.0) / 2.0); words(ui); });
                });
            } else {
                ui.vertical_centered(|ui| {
                    art(self, ui);
                    ui.add_space(16.0);
                    words(ui);
                });
            }
        }
        ui.add_space(14.0);
        ui.horizontal(|ui| {
            if !wide { ui.add_space(((ui.available_width() - 480.0) / 2.0).max(0.0)); }
            let (row, _) = ui.allocate_exact_size(vec2(332.0, 46.0), Sense::hover());
            for (i, (icon, label, shuffle)) in [(Icon::Play, "Lire", false), (Icon::Shuffle, "Aléatoire", true)].into_iter().enumerate() {
                let spot = Rect::from_min_size(row.min + vec2(i as f32 * 170.0, 0.0), vec2(160.0, 46.0));
                if look::wide_button(ui, spot, icon, label, accent, false) {
                    self.call("player.setShuffle", json!({ "on": shuffle }));
                    self.call("player.play", json!({ "contextUri": s.artist_of }));
                }
            }
            ui.add_space(12.0);
            self.save_chip(ui, s, &s.artist_of, "Suivre", "Suivi");
        });
        ui.add_space(20.0);
        let songs = |app: &mut Self, ui: &mut Ui| {
            if !artist.top.is_empty() { title(ui, "Populaires", 22.0); }
            let id = egui::Id::new(("all-popular", &s.artist_of));
            let all = ui.data(|d| d.get_temp::<bool>(id)).unwrap_or(false);
            for (i, t) in artist.top.iter().take(if all { 10 } else { 5 }).enumerate() {
                if app.song_row(ui, t, Some(i + 1), s.liked.contains(&t.uri), t.uri == s.uri) { app.call("player.play", json!({ "contextUri": s.artist_of, "trackUri": t.uri })); }
            }
            if artist.top.len() > 5 && chip(ui, if all { "Voir moins" } else { "Voir plus" }, false, accent) { ui.data_mut(|d| d.insert_temp(id, !all)); }
        };
        match &artist.latest {
            Some(latest) if ui.available_width() >= 1100.0 => {
                ui.horizontal_top(|ui| {
                    let left = ui.available_width() - 384.0;
                    ui.vertical(|ui| { ui.set_width(left); songs(self, ui); });
                    ui.add_space(24.0);
                    ui.vertical(|ui| { ui.set_width(360.0); self.latest_release(ui, latest); });
                });
            }
            latest => {
                if let Some(latest) = latest { self.latest_release(ui, latest); ui.add_space(14.0); }
                songs(self, ui);
            }
        }
        ui.add_space(8.0);
        if chip(ui, "Toute la discographie", false, accent) {
            self.state.lock().unwrap().discography = None;
            let _ = self.commands.send(Command::Fetch(Fetch::Discography(s.artist_of.clone()), crate::home::discography_request(&s.artist_of)));
            self.page = Page::Discography;
        }
        for (n, shelf) in artist.shelves.iter().enumerate() { self.shelf(ui, 200 + n, shelf); }
        if !artist.biography.is_empty() {
            ui.add_space(20.0);
            title(ui, "À propos", 22.0);
            ui.add_space(8.0);
            let id = egui::Id::new(("about", &s.artist_of));
            let open = ui.data(|d| d.get_temp::<bool>(id)).unwrap_or(false);
            let long = artist.biography.chars().count() > 420;
            let shown: String = if open || !long { artist.biography.clone() } else { artist.biography.chars().take(420).chain("…".chars()).collect() };
            egui::Frame::new().fill(raised()).corner_radius(18.0).inner_margin(18.0).show(ui, |ui| {
                ui.set_width(ui.available_width().min(900.0));
                ui.add(egui::Label::new(RichText::new(shown).font(plain(15.0)).color(ink())).wrap());
                if long && chip(ui, if open { "Moins" } else { "Plus" }, false, accent) { ui.data_mut(|d| d.insert_temp(id, !open)); }
            });
        }
    }

    /** "Dernière sortie": the newest release on its own card, as on the phone. */
    fn latest_release(&mut self, ui: &mut Ui, card: &crate::home::Card) {
        title(ui, "Dernière sortie", 22.0);
        ui.add_space(8.0);
        let (space, response) = ui.allocate_exact_size(vec2(ui.available_width().min(520.0), 128.0), Sense::click());
        ui.painter().rect_filled(space, look::corner(18.0), if response.hovered() { raised().gamma_multiply(1.4) } else { raised() });
        self.picture(ui, Rect::from_min_size(space.min + vec2(14.0, 14.0), vec2(100.0, 100.0)), &card.image, 10.0);
        let left = space.left() + 128.0;
        lines(ui, pos2(left, space.top() + 28.0), space.right() - left - 14.0, &card.title, bold(18.0), ink());
        line(ui, pos2(left, space.bottom() - 40.0), space.right() - left - 14.0, &card.subtitle, plain(13.0), faded());
        if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { self.choose(card); }
    }

    /** The name of a new playlist, asked under the library's "+". */
    pub fn new_playlist_field(&mut self, ui: &mut Ui) {
        if !self.creating { return; }
        let accent = self.accent();
        ui.horizontal(|ui| {
            let field = ui.add(egui::TextEdit::singleline(&mut self.new_playlist).hint_text("Nom d’une nouvelle playlist").margin(egui::vec2(14.0, 10.0)).desired_width((ui.available_width() - 110.0).max(160.0)));
            let enter = field.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter));
            if (chip(ui, "Créer", true, accent) || enter) && !self.new_playlist.trim().is_empty() {
                let name = std::mem::take(&mut self.new_playlist);
                let _ = self.commands.send(Command::Change(extra::create_playlist(name.trim()), "service.call", "Playlist créée"));
                (self.library_asked, self.creating) = (None, false);
            }
        });
        ui.add_space(6.0);
    }

    pub fn open_devices(&mut self) {
        self.page = Page::Devices;
        let _ = self.commands.send(Command::Fetch(Fetch::Devices, extra::service("ConnectDevicesAPI", "getDevices", json!([]))));
    }

    pub fn devices_page(&mut self, ui: &mut Ui, s: &State) {
        let accent = self.accent();
        ui.horizontal(|ui| {
            title(ui, "Appareils", 32.0);
            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| { if chip(ui, "Actualiser", false, accent) { self.open_devices(); } });
        });
        note(ui, "Où Spotify joue. Choisir un appareil y envoie la musique.");
        ui.add_space(14.0);
        let Some(devices) = &s.devices else { empty(ui, Icon::Devices, "Recherche des appareils…"); return };
        if devices.is_empty() { empty(ui, Icon::Devices, "Aucun appareil trouvé."); }
        let n = crate::pages::columns_of(ui.available_width());
        let width = (ui.available_width() - 12.0 * (n - 1) as f32) / n as f32;
        for chunk in devices.chunks(n) { ui.horizontal(|ui| { ui.spacing_mut().item_spacing.x = 12.0; for d in chunk { ui.vertical(|ui| { ui.set_width(width);
            let (icon, kind) = match d.kind.to_lowercase().as_str() {
                "computer" => (Icon::Keyboard, "Ordinateur"),
                "smartphone" => (Icon::Shrink, "Téléphone"),
                "speaker" => (Icon::Volume, "Enceinte"),
                _ => (Icon::Devices, "Appareil"),
            };
            let detail = if d.active { format!("{kind} · en lecture") } else { kind.to_string() };
            if tile(ui, icon, &d.name, &detail, if d.active { Icon::Volume } else { Icon::Chevron }, d.active.then_some(accent)) && !d.active {
                let args = extra::service("ConnectTransferAPI", "transferPlayback", json!([d.id, { "playOnTransfer": true }]));
                let _ = self.commands.send(Command::Change(args, "service.call", "Lecture transférée"));
            }
        }); } }); }
    }

    pub fn stats_page(&mut self, ui: &mut Ui) {
        let accent = self.accent();
        let periods = [(30, "1 mois"), (365, "1 an"), (0, "Tout")];
        let on = periods.iter().position(|p| p.0 == self.stats_days).unwrap_or(1);
        let two = ui.available_width() >= crate::pages::TWO_PANES;
        // Read when the page is opened or the period changes, not at each frame.
        if self.stats.is_none() { self.stats = Some(history::stats(&history::read(&crate::cdp::home().join("listens.jsonl")), self.stats_days, now_ms())); }
        let stats = self.stats.clone().unwrap_or_default();
        let nothing = "Écoute un peu : tes titres et artistes préférés apparaîtront ici.";
        if !two {
            let width = ui.available_width().min(720.0);
            let side = (ui.available_width() - width) / 2.0;
            ui.vertical_centered(|ui| title(ui, "Ton récap", 32.0));
            ui.add_space(10.0);
            ui.horizontal(|ui| {
                ui.add_space(side.max(0.0) + (width - 510.0).max(0.0) / 2.0);
                if let Some(i) = look::segmented(ui, &periods.map(|p| p.1), on, accent) { self.stats_days = periods[i].0; self.stats = None; }
            });
            if stats.count == 0 { ui.add_space(20.0); ui.vertical_centered(|ui| note(ui, nothing)); return; }
            ui.horizontal_top(|ui| {
                ui.add_space(side.max(0.0));
                ui.vertical(|ui| { ui.set_width(width); self.recap(ui, &stats, accent); self.highlights(ui, &stats, accent);
                    for (name, list) in [("Artistes", &stats.artists), ("Titres", &stats.songs), ("Albums", &stats.albums)] { self.ranking(ui, name, list, accent); } });
            });
            return;
        }
        // As the settings: a panel on the left, what it picks on the right.
        let tall = (ui.clip_rect().height() - if self.settings.classic { 16.0 } else { 100.0 }).max(200.0);
        ui.horizontal_top(|ui| {
            ui.vertical(|ui| {
                ui.set_width(440.0);
                egui::ScrollArea::vertical().id_salt("stats-list").max_height(tall).auto_shrink(false).show(ui, |ui| {
                    ui.set_width(428.0);
                    ui.horizontal(|ui| {
                        if look::round(ui, Icon::Left, "Retour (Échap)", ink()) { self.go_back(); }
                        ui.add_space(6.0);
                        title(ui, "Ton récap", 32.0);
                    });
                    ui.add_space(10.0);
                    if let Some(i) = look::segmented(ui, &periods.map(|p| p.1), on, accent) { self.stats_days = periods[i].0; self.stats = None; }
                    ui.add_space(14.0);
                    let sections = [(Icon::Stats, "Vue d’ensemble", format!("{} minutes d’écoute", stats.minutes)), (Icon::Person, "Artistes", stats.artists.first().map_or(String::new(), |r| r.name.clone())),
                        (Icon::Note, "Titres", stats.songs.first().map_or(String::new(), |r| r.name.clone())), (Icon::Disk, "Albums", stats.albums.first().map_or(String::new(), |r| r.name.clone()))];
                    egui::Frame::new().fill(raised()).corner_radius(20.0).show(ui, |ui| {
                        ui.set_width(ui.available_width());
                        for (i, (icon, name, about)) in sections.into_iter().enumerate() {
                            let (space, response) = ui.allocate_exact_size(vec2(ui.available_width(), 68.0), Sense::click());
                            if response.hovered() { ui.painter().rect_filled(space.shrink2(vec2(4.0, 3.0)), 14.0, Color32::from_white_alpha(10)); }
                            if self.stats_section == i { ui.painter().rect_filled(Rect::from_min_size(space.min + vec2(2.0, 12.0), vec2(4.0, 44.0)), 2.0, accent); }
                            let disc = pos2(space.left() + 36.0, space.center().y);
                            ui.painter().circle_filled(disc, 20.0, accent.gamma_multiply(0.18));
                            look::draw(ui, icon, disc, 20.0, accent);
                            line(ui, pos2(space.left() + 72.0, space.top() + 14.0), space.width() - 110.0, name, bold(16.0), ink());
                            line(ui, pos2(space.left() + 72.0, space.top() + 40.0), space.width() - 110.0, &about, plain(13.0), faded());
                            look::draw(ui, Icon::Chevron, pos2(space.right() - 22.0, space.center().y), 14.0, faded());
                            if response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { self.stats_section = i; }
                        }
                    });
                    ui.add_space(10.0);
                    note(ui, "Calculé sur ce PC à partir de ce que Melodix a joué : rien n’est envoyé.");
                });
            });
            ui.add_space(20.0);
            ui.vertical(|ui| {
                egui::ScrollArea::vertical().id_salt(("stats-part", self.stats_section)).max_height(tall).auto_shrink(false).show(ui, |ui| {
                    ui.set_width(ui.available_width() - 12.0);
                    if stats.count == 0 { ui.add_space(20.0); note(ui, nothing); return; }
                    match self.stats_section {
                        1 => self.ranking(ui, "Artistes", &stats.artists, accent),
                        2 => self.ranking(ui, "Titres", &stats.songs, accent),
                        3 => self.ranking(ui, "Albums", &stats.albums, accent),
                        _ => { self.recap(ui, &stats, accent); self.highlights(ui, &stats, accent); }
                    }
                });
            });
        });
    }

    fn recap(&mut self, ui: &mut Ui, stats: &history::Stats, accent: Color32) {
        let card = raised();
        ui.add_space(16.0);
        let (hero, _) = ui.allocate_exact_size(vec2(ui.available_width(), 172.0), Sense::hover());
        ui.painter().rect_filled(hero, 24.0, accent.gamma_multiply(0.28));
        ui.painter().text(pos2(hero.center().x, hero.top() + 68.0), Align2::CENTER_CENTER, stats.minutes.to_string(), bold(72.0), ink());
        ui.painter().text(pos2(hero.center().x, hero.top() + 122.0), Align2::CENTER_CENTER, "minutes d’écoute", plain(16.0), ink());
        if let Some(change) = stats.change { ui.painter().text(pos2(hero.center().x, hero.top() + 148.0), Align2::CENTER_CENTER, format!("{change:+} % par rapport à la période précédente"), plain(13.0), accent); }
        ui.add_space(8.0);
        let (row, _) = ui.allocate_exact_size(vec2(ui.available_width(), 84.0), Sense::hover());
        let each = (row.width() - 10.0) / 2.0;
        for (i, (value, label)) in [(stats.count, "écoutes"), (stats.streak, "jours de suite")].into_iter().enumerate() {
            let tile = Rect::from_min_size(row.min + vec2(i as f32 * (each + 10.0), 0.0), vec2(each, 84.0));
            ui.painter().rect_filled(tile, 20.0, card);
            ui.painter().text(tile.center() - vec2(0.0, 10.0), Align2::CENTER_CENTER, value.to_string(), bold(28.0), ink());
            ui.painter().text(tile.center() + vec2(0.0, 22.0), Align2::CENTER_CENTER, label, plain(13.0), faded());
        }
        ui.add_space(8.0);
        egui::Frame::new().fill(card).corner_radius(20.0).inner_margin(16.0).show(ui, |ui| {
            ui.set_width(ui.available_width());
            title(ui, "Minutes par semaine", 17.0);
            ui.label(RichText::new(format!("Cette semaine : {} min", stats.weeks[7])).font(plain(13.0)).color(faded()));
            let (space, _) = ui.allocate_exact_size(vec2(ui.available_width(), 120.0), Sense::hover());
            let most = stats.weeks.iter().copied().max().unwrap_or(1).max(1) as f32;
            let each = space.width() / 8.0;
            for (i, minutes) in stats.weeks.iter().enumerate() {
                let height = (90.0 * *minutes as f32 / most).max(6.0);
                let centre = space.left() + each * (i as f32 + 0.5);
                let bar = Rect::from_min_max(pos2(centre - 14.0, space.bottom() - height), pos2(centre + 14.0, space.bottom()));
                ui.painter().rect_filled(bar, height.min(14.0) / 2.0, if i == 7 { accent } else { Color32::from_white_alpha(40) });
                if *minutes > 0 { ui.painter().text(pos2(centre, bar.top() - 4.0), Align2::CENTER_BOTTOM, minutes.to_string(), plain(11.0), faded()); }
            }
        });
    }

    /** The first artists and the first song. */
    fn highlights(&mut self, ui: &mut Ui, stats: &history::Stats, accent: Color32) {
        let card = raised();
        if !self.settings.classic { self.podium(ui, &stats.artists); }
        else if let Some(first) = stats.artists.first() {
            ui.add_space(16.0);
            title(ui, "Ton artiste n°1", 20.0);
            let (space, response) = ui.allocate_exact_size(vec2(ui.available_width(), 130.0), Sense::click());
            ui.painter().rect_filled(space, 20.0, card);
            self.picture(ui, Rect::from_min_size(space.min + vec2(12.0, 12.0), vec2(106.0, 106.0)), &first.image, 53.0);
            line(ui, space.min + vec2(136.0, 40.0), space.width() - 150.0, &first.name, bold(28.0), ink());
            line(ui, space.min + vec2(136.0, 80.0), space.width() - 150.0, &format!("{} écoutes · {} % de tes écoutes", first.count, first.count * 100 / stats.count), plain(14.0), faded());
            if response.clicked() && !first.uri.is_empty() { self.open_artist(&first.uri.clone()); }
        }
        if let Some(song) = stats.songs.first() {
            ui.add_space(16.0);
            title(ui, "Ton titre n°1", 20.0);
            let (space, response) = ui.allocate_exact_size(vec2(ui.available_width(), 112.0), Sense::click());
            ui.painter().rect_filled(space, 20.0, accent.gamma_multiply(0.18));
            self.picture(ui, Rect::from_min_size(space.min + vec2(12.0, 12.0), vec2(88.0, 88.0)), &song.image, 12.0);
            line(ui, space.min + vec2(116.0, 26.0), space.width() - 130.0, &song.name, bold(20.0), ink());
            line(ui, space.min + vec2(116.0, 54.0), space.width() - 130.0, &song.detail, plain(14.0), faded());
            line(ui, space.min + vec2(116.0, 78.0), space.width() - 130.0, &format!("{} écoutes", song.count), plain(13.0), accent);
            if response.clicked() && !song.uri.is_empty() { self.call("player.play", json!({ "contextUri": song.uri })); }
        }
    }

    /** One ranked list: artists, songs or albums. */
    fn ranking(&mut self, ui: &mut Ui, name: &str, list: &[history::Ranked], accent: Color32) {
        let card = raised();
        ui.add_space(16.0);
        title(ui, name, 20.0);
            let most = list.first().map_or(1, |r| r.count).max(1) as f32;
            egui::Frame::new().fill(card).corner_radius(20.0).inner_margin(8.0).show(ui, |ui| {
                ui.set_width(ui.available_width());
                for (i, r) in list.iter().enumerate() {
                    let (space, response) = ui.allocate_exact_size(vec2(ui.available_width(), 64.0), Sense::click());
                    if response.hovered() { ui.painter().rect_filled(space, 14.0, Color32::from_white_alpha(10)); }
                    ui.painter().text(pos2(space.left() + 18.0, space.center().y), Align2::CENTER_CENTER, (i + 1).to_string(), bold(14.0), if i == 0 { accent } else { faded() });
                    let cover = Rect::from_min_size(space.min + vec2(38.0, 8.0), vec2(48.0, 48.0));
                    self.picture(ui, cover, &r.image, if name == "Artistes" { 24.0 } else { 8.0 });
                    let left = space.left() + 100.0;
                    let room = space.right() - left - 130.0;
                    line(ui, pos2(left, space.top() + 10.0), room, &r.name, bold(15.0), ink());
                    line(ui, pos2(left, space.top() + 30.0), room, &r.detail, plain(12.0), faded());
                    let bar = Rect::from_min_size(pos2(left, space.bottom() - 9.0), vec2(room, 3.0));
                    ui.painter().rect_filled(bar, 2.0, Color32::from_white_alpha(20));
                    ui.painter().rect_filled(Rect::from_min_size(bar.min, vec2(room * r.count as f32 / most, 3.0)), 2.0, accent);
                    ui.painter().text(pos2(space.right() - 10.0, space.center().y - 9.0), Align2::RIGHT_CENTER, format!("{} écoutes", r.count), plain(13.0), ink());
                    ui.painter().text(pos2(space.right() - 10.0, space.center().y + 10.0), Align2::RIGHT_CENTER, format!("{} min", r.minutes), plain(12.0), faded());
                    if response.clicked() && !r.uri.is_empty() {
                        if name == "Titres" { self.call("player.play", json!({ "contextUri": r.uri })); }
                        if name == "Artistes" { self.open_artist(&r.uri.clone()); }
                    }
                }
            });
    }

    /** Second, first, third, each on its step. */
    fn podium(&mut self, ui: &mut Ui, artists: &[history::Ranked]) {
        let accent = self.accent();
        ui.add_space(16.0);
        title(ui, "Tes artistes", 22.0);
        let width = ui.available_width().min(560.0);
        let side = (ui.available_width() - width) / 2.0;
        let (mut space, _) = ui.allocate_exact_size(vec2(ui.available_width(), 224.0), Sense::hover());
        space = Rect::from_min_size(space.min + vec2(side.max(0.0), 0.0), vec2(width, 224.0));
        let each = (width - 16.0) / 3.0;
        for (slot, place) in [1usize, 0, 2].into_iter().enumerate() {
            let Some(artist) = artists.get(place) else { continue };
            let left = space.left() + slot as f32 * (each + 8.0);
            let centre = left + each / 2.0;
            let (step, round) = [(92.0, 88.0), (68.0, 72.0), (52.0, 72.0)][place];
            let top = space.bottom() - step;
            let block = Rect::from_min_max(pos2(left, top), pos2(left + each, space.bottom()));
            let colour = if place == 0 { accent } else { Color32::from_rgb(58, 58, 62) };
            ui.painter().rect_filled(block, egui::CornerRadius { nw: 14, ne: 14, sw: 0, se: 0 }, colour.gamma_multiply(if place == 0 { 0.85 } else { 0.7 }));
            ui.painter().text(pos2(centre, top + step / 2.0 + 8.0), Align2::CENTER_CENTER, (place + 1).to_string(), bold(26.0), if place == 0 { Color32::BLACK } else { ink() });
            let cover = Rect::from_center_size(pos2(centre, top - 28.0 - round / 2.0), vec2(round, round));
            self.picture(ui, cover, &artist.image, round / 2.0);
            let name = ui.painter().layout_no_wrap(artist.name.chars().take(18).collect(), bold(13.0), ink());
            ui.painter().galley(pos2(centre - name.size().x / 2.0, top - 22.0), name, ink());
            let touch = ui.interact(cover.union(block), ui.id().with(("podium", place)), Sense::click());
            if touch.clicked() && !artist.uri.is_empty() { self.open_artist(&artist.uri.clone()); }
        }
    }

    pub fn folders(&self) -> Vec<std::path::PathBuf> {
        if !self.settings.folders.is_empty() { return self.settings.folders.iter().map(Into::into).collect(); }
        std::env::var_os("USERPROFILE").or_else(|| std::env::var_os("HOME")).map(|home| std::path::PathBuf::from(home).join("Music")).into_iter().collect()
    }

    pub fn open_local(&mut self) {
        self.page = Page::Local;
        let (folders, found) = (self.folders(), self.local.clone());
        std::thread::spawn(move || { let songs = audio::scan(&folders); *found.lock().unwrap() = Some(std::sync::Arc::new(songs)); });
    }

    pub fn search_stations(&mut self) {
        let (words, found) = (self.station_words.trim().to_string(), self.stations.clone());
        *found.lock().unwrap() = None;
        std::thread::spawn(move || { let list = audio::stations(&words); *found.lock().unwrap() = Some(std::sync::Arc::new(list)); });
    }

    /** Starts one of the PC's songs or a station; Spotify is paused. */
    pub fn play_item(&mut self, list: std::sync::Arc<Vec<Item>>, index: usize) {
        let Some(item) = list.get(index) else { return };
        self.call("player.pause", json!({}));
        let _ = self.commands.send(Command::Audio(Some(item.url.clone())));
        self.playing_item = Some((list, index));
    }

    pub fn stop_item(&mut self) {
        if self.playing_item.take().is_some() { let _ = self.commands.send(Command::Audio(None)); }
    }

    fn item_list(&mut self, ui: &mut Ui, list: &std::sync::Arc<Vec<Item>>, icon: Icon) {
        let accent = self.accent();
        let playing = self.playing_item.as_ref().and_then(|(l, i)| l.get(*i)).map(|i| i.url.clone());
        // Five hundred at most: a huge folder would slow every image.
        let n = crate::pages::columns_of(ui.available_width());
        let width = (ui.available_width() - 12.0 * (n - 1) as f32) / n as f32;
        let shown: Vec<(usize, &Item)> = list.iter().enumerate().take(500).collect();
        for chunk in shown.chunks(n) {
            ui.horizontal(|ui| {
                ui.spacing_mut().item_spacing.x = 12.0;
                for &(i, item) in chunk {
                    ui.vertical(|ui| {
                        ui.set_width(width);
                        let on = playing.as_deref() == Some(item.url.as_str()) && !item.url.is_empty();
                        if tile(ui, icon, &item.title, &item.detail, if on { Icon::Pause } else { Icon::Play }, on.then_some(accent)) {
                            if on { self.stop_item(); } else { self.play_item(list.clone(), i); }
                        }
                    });
                }
            });
        }
    }

    pub fn local_page(&mut self, ui: &mut Ui) {
        let accent = self.accent();
        title(ui, "Fichiers locaux", 32.0);
        note(ui, "La musique de ce PC. Glissez un dossier sur la fenêtre pour en ajouter un.");
        ui.add_space(8.0);
        ui.horizontal(|ui| {
            if chip(ui, "Relire les dossiers", false, accent) { self.open_local(); }
            if !self.settings.folders.is_empty() && chip(ui, "Revenir au dossier Musique", false, accent) {
                self.settings.folders.clear();
                self.settings.save(&self.settings_file);
                self.open_local();
            }
        });
        for folder in self.folders() { note(ui, &folder.display().to_string()); }
        ui.add_space(10.0);
        let songs = self.local.lock().unwrap().clone();
        match songs {
            None => empty(ui, Icon::Disk, "Lecture des dossiers…"),
            Some(songs) if songs.is_empty() => empty(ui, Icon::Note, "Aucune musique trouvée."),
            Some(songs) => self.item_list(ui, &songs, Icon::Note),
        }
    }

    pub fn radio_page(&mut self, ui: &mut Ui) {
        let accent = self.accent();
        title(ui, "Radio en direct", 32.0);
        ui.add_space(6.0);
        let field = ui.scope(|ui| {
            ui.visuals_mut().extreme_bg_color = raised();
            ui.add(egui::TextEdit::singleline(&mut self.station_words).hint_text("Nom d’une station, puis Entrée").margin(vec2(16.0, 12.0)).desired_width(f32::INFINITY))
        }).inner;
        if field.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter)) { self.search_stations(); }
        ui.add_space(6.0);
        ui.horizontal_wrapped(|ui| for genre in ["Jazz", "Rap", "Rock", "Electro", "Classique", "Info"] {
            if chip(ui, genre, self.station_words == genre, accent) { self.station_words = genre.to_string(); self.search_stations(); }
        });
        note(ui, "Annuaire : radio-browser.info");
        ui.add_space(8.0);
        let found = self.stations.lock().unwrap().clone();
        match found {
            None => empty(ui, Icon::Volume, "Recherche…"),
            Some(list) if list.is_empty() => empty(ui, Icon::Volume, "Aucune station trouvée."),
            Some(list) => self.item_list(ui, &list, Icon::Volume),
        }
    }

    /** The window shrunk to the player, over the other windows. */
    pub fn set_mini(&mut self, ctx: &egui::Context, on: bool) {
        self.mini = on;
        // Out of the mini player, the window takes back its own size (in points, which follow the zoom).
        let size = if on { vec2(420.0, 130.0) } else { self.settings.window.map_or(vec2(1100.0, 720.0), |w| vec2(w[2], w[3]) / ctx.zoom_factor()) };
        // A maximised window takes no size: the mini player leaves it, and gives it back.
        ctx.send_viewport_cmd(egui::ViewportCommand::Fullscreen(false));
        ctx.send_viewport_cmd(egui::ViewportCommand::Maximized(false));
        ctx.send_viewport_cmd(egui::ViewportCommand::MinInnerSize(if on { size } else { vec2(760.0, 420.0) }));
        ctx.send_viewport_cmd(egui::ViewportCommand::InnerSize(size));
        if !on { ctx.send_viewport_cmd(egui::ViewportCommand::Maximized(true)); }
        ctx.send_viewport_cmd(egui::ViewportCommand::WindowLevel(if on { egui::WindowLevel::AlwaysOnTop } else { egui::WindowLevel::Normal }));
        // Out of the mini player, the level is put back as the settings say.
        self.raised_window = false;
    }

    pub fn mini_page(&mut self, ctx: &egui::Context, s: &State) {
        egui::CentralPanel::default().frame(egui::Frame::new().fill(self.page_fill())).show(ctx, |ui| {
            let screen = ui.max_rect();
            if let Some(tint) = self.covers.tint(&s.image) { ui.painter().rect_filled(screen, 0.0, tint.gamma_multiply(0.4)); }
            let side = screen.height() - 24.0;
            let cover = Rect::from_min_size(screen.min + vec2(12.0, 12.0), vec2(side, side));
            self.picture(ui, cover, &s.image, look::corner(10.0));
            let (name, below, paused) = self.now(s);
            let left = cover.right() + 14.0;
            line(ui, pos2(left, screen.top() + 16.0), screen.right() - left - 46.0, &name, bold(16.0), ink());
            line(ui, pos2(left, screen.top() + 40.0), screen.right() - left - 16.0, &below, plain(13.0), faded());
            let spot = |x: f32, size: f32| Rect::from_center_size(pos2(x, screen.bottom() - 34.0), vec2(size, size));
            let centre = (left + screen.right()) / 2.0;
            if look::button_at(ui, spot(centre - 58.0, 40.0), Icon::Previous, 20.0, ink()) { self.skip(false); }
            ui.painter().circle_filled(spot(centre, 44.0).center(), 21.0, ink());
            if look::button_at(ui, spot(centre, 44.0), if paused { Icon::Play } else { Icon::Pause }, 20.0, Color32::BLACK) { self.play_or_stop(s); }
            if look::button_at(ui, spot(centre + 58.0, 40.0), Icon::Next, 20.0, ink()) { self.skip(true); }
            let grow = Rect::from_center_size(pos2(screen.right() - 24.0, screen.top() + 24.0), vec2(34.0, 34.0));
            if look::button_at(ui, grow, Icon::Shrink, 18.0, faded()) { self.set_mini(ui.ctx(), false); }
            let done = (s.position_now() / s.duration.max(1.0)) as f32;
            let bar = Rect::from_min_size(pos2(screen.left(), screen.bottom() - 3.0), vec2(screen.width() * done.clamp(0.0, 1.0), 3.0));
            ui.painter().rect_filled(bar, 0.0, self.accent());
        });
    }

    pub fn sleep_in(&mut self, minutes: u64) { self.stop_after = false; if std::mem::take(&mut self.fading) { self.call("volume.set", json!({ "level": self.volume })); } self.sleep = (minutes > 0).then(|| Instant::now() + Duration::from_secs(minutes * 60)); }

    /** The sleep timer, the end of a local song, and folders dropped on the window. */
    pub fn housekeeping(&mut self, ctx: &egui::Context, s: &State) {
        if self.sleep.is_some_and(|at| Instant::now() >= at) {
            self.sleep = None;
            self.call("player.pause", json!({}));
            self.stop_item();
            // The level comes back once the music is stopped.
            if std::mem::take(&mut self.fading) { self.call("volume.set", json!({ "level": self.volume })); }
        } else if let Some(at) = self.sleep {
            ctx.request_repaint_after(Duration::from_secs(1));
            let left = at.saturating_duration_since(Instant::now()).as_secs_f32();
            if self.settings.fade_sleep && left < 20.0 {
                self.fading = true;
                self.call("volume.set", json!({ "level": self.volume * left / 20.0 }));
            }
        }
        if let Some((list, index)) = self.playing_item.clone() {
            ctx.request_repaint_after(Duration::from_secs(1));
            if s.ended != self.ended { if index + 1 < list.len() { self.play_item(list, index + 1); } else { self.stop_item(); } }
            // Spotify started again: the local song gives way.
            else if !s.paused && self.was_paused { self.stop_item(); }
        }
        (self.ended, self.was_paused) = (s.ended, s.paused);
        let dropped: Vec<String> = ctx.input(|i| i.raw.dropped_files.iter().filter_map(|f| f.path.as_ref()).map(|p| p.display().to_string()).collect());
        if !dropped.is_empty() {
            if self.settings.folders.is_empty() { self.settings.folders = self.folders().iter().map(|p| p.display().to_string()).collect(); }
            self.settings.folders.extend(dropped);
            self.settings.save(&self.settings_file);
            self.open_local();
        }
    }
}

/** 31204553 as "31 204 553". */
fn thousands(n: u64) -> String {
    let digits = n.to_string();
    let mut out = String::new();
    for (i, c) in digits.chars().enumerate() {
        if i > 0 && (digits.len() - i) % 3 == 0 { out.push(' '); }
        out.push(c);
    }
    out
}

#[cfg(test)]
mod tests {
    #[test]
    fn large_figures_are_spaced() {
        assert_eq!((super::thousands(5).as_str(), super::thousands(31_204_553).as_str()), ("5", "31 204 553"));
    }
}
