//! The full-screen player, one per look, as assets/screenshots/modes-lecteur.png shows them.

use crate::look::{self, bold, line, plain, Icon};
use crate::pages::clock;
use crate::{settings, App, State};
use eframe::egui::{self, pos2, vec2, Align2, Color32, Rect, Sense, Ui};
use serde_json::json;

const WHITE: Color32 = Color32::WHITE;

fn mix(a: Color32, b: Color32, t: f32) -> Color32 {
    let m = |x: u8, y: u8| (x as f32 + (y as f32 - x as f32) * t) as u8;
    Color32::from_rgb(m(a.r(), b.r()), m(a.g(), b.g()), m(a.b(), b.b()))
}

impl App {
    /** A bar that is read and dragged: the value under the pointer in 0..1, and the one it was set to. */
    #[allow(clippy::too_many_arguments)]
    pub fn slider(&mut self, ui: &mut Ui, ink: Color32, at: Rect, value: f32, thick: f32, knob: bool, id: &str, wavy: bool) -> (Option<f32>, Option<f32>) {
        let touch = ui.interact(at.expand2(vec2(0.0, 10.0)), ui.id().with(id), Sense::click_and_drag()).on_hover_cursor(egui::CursorIcon::PointingHand);
        let pointed = touch.interact_pointer_pos().map(|p| ((p.x - at.left()) / at.width()).clamp(0.0, 1.0));
        let shown = pointed.unwrap_or(value).clamp(0.0, 1.0);
        let bar = Rect::from_center_size(at.center(), vec2(at.width(), thick));
        let done = bar.width() * shown;
        if wavy {
            ui.painter().rect_filled(Rect::from_min_max(pos2(bar.left() + done, bar.center().y - 2.0), pos2(bar.right(), bar.center().y + 2.0)), 2.0, Color32::from_white_alpha(50));
            let points: Vec<_> = (0..=(done / 3.0) as usize).map(|i| { let x = i as f32 * 3.0; pos2(bar.left() + x, bar.center().y + (x / 7.0).sin() * 4.0) }).collect();
            ui.painter().add(egui::Shape::line(points, egui::Stroke::new(3.0_f32, ink)));
        } else {
            ui.painter().rect_filled(bar, thick / 2.0, Color32::from_white_alpha(50));
            ui.painter().rect_filled(Rect::from_min_size(bar.min, vec2(done, thick)), thick / 2.0, ink);
        }
        if knob || wavy { ui.painter().circle_filled(pos2(bar.left() + done, bar.center().y), 7.0, ink); }
        let set = (touch.drag_stopped() || touch.clicked()).then_some(shown);
        (pointed, set)
    }

    fn button_colour(&self) -> Color32 {
        if self.settings.buttons == settings::BUTTONS_ACCENT { self.accent() } else { look::rgb(self.settings.buttons) }
    }

    pub fn full_player(&mut self, ctx: &egui::Context, s: &State) {
        let classic = self.settings.classic;
        let ink = self.button_colour();
        egui::CentralPanel::default().frame(egui::Frame::new().fill(self.page_fill())).show(ctx, |ui| {
            let screen = ui.max_rect();
            // Immersive: the phone's page of lights and blurred cover. Else the cover's colour washes down it.
            let back = (!classic).then(|| self.covers.get(ui.ctx(), &crate::covers::backdrop(&s.image)).map(|p| (p.id(), p.size_vec2()))).flatten();
            if let Some((id, size)) = back {
                egui::Image::new((id, size)).uv(crate::pages::crop(size, screen.size())).paint_at(ui, screen);
            } else if let Some(tint) = self.covers.tint(&s.image) {
                let base = self.page_fill();
                let (top, low) = if classic { (mix(base, tint, 0.55), base) } else { (mix(Color32::from_gray(30), tint, 0.3), mix(base, tint, 0.55)) };
                let mut wash = egui::Mesh::default();
                for (p, color) in [(screen.left_top(), top), (screen.right_top(), top), (screen.right_bottom(), low), (screen.left_bottom(), low)] { wash.colored_vertex(p, color); }
                wash.add_triangle(0, 1, 2);
                wash.add_triangle(0, 2, 3);
                ui.painter().add(wash);
            }
            ui.painter().rect_filled(screen, 0.0, Color32::from_black_alpha(70));
            if look::button_at(ui, Rect::from_min_size(screen.min + vec2(20.0, 16.0), vec2(44.0, 44.0)), Icon::Down, 26.0, ink) { self.full = false; }
            ui.painter().text(pos2(screen.center().x, screen.top() + 30.0), Align2::CENTER_CENTER, "Lecture en cours", plain(12.0), Color32::from_white_alpha(170));
            ui.painter().text(pos2(screen.center().x, screen.top() + 48.0), Align2::CENTER_CENTER, s.album.chars().take(60).collect::<String>(), bold(14.0), WHITE);
            if !classic && self.settings.handle {
                let grip = Rect::from_center_size(pos2(screen.center().x, screen.top() + 12.0), vec2(36.0, 5.0));
                ui.painter().rect_filled(grip, 3.0, Color32::from_white_alpha(70));
                if ui.interact(grip.expand(12.0), ui.id().with("close"), Sense::click()).on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { self.full = false; }
            }
            // As on the phone, the cover rests smaller while paused.
            let resting = if s.paused && self.playing_item.is_none() { 0.93 } else { 1.0 };
            let scale = self.settings.cover_scale as f32 / 100.0;
            // What stands under the title: down to the last row of buttons.
            let tall = 186.0 + if self.settings.volume_bar { 56.0 } else { 0.0 } + if self.settings.player_actions { 56.0 } else { 0.0 };
            let top = screen.top() + 72.0;
            if screen.width() >= 1000.0 {
                // A wide window: the cover on the left, everything that drives it on the right.
                let room = (screen.height() - 130.0).min(screen.width() * 0.42).min(560.0).max(200.0);
                let column = (screen.width() - room - 160.0).min(480.0);
                let left = screen.center().x - (room + 64.0 + column) / 2.0;
                let middle = (top + screen.bottom()) / 2.0 - 10.0;
                let side = room * scale * resting;
                let cover = Rect::from_center_size(pos2(left + room / 2.0, middle), vec2(side, side));
                self.cover_art(ui, cover, &s.image);
                self.controls(ui, s, left + room + 64.0, column, middle - tall / 2.0);
            } else {
                let width = (screen.width() - 48.0).min(440.0);
                let room = (screen.bottom() - top - tall - 50.0).max(140.0).min(width);
                let side = room * scale * resting;
                let cover = Rect::from_center_size(pos2(screen.center().x, top + room / 2.0), vec2(side, side));
                self.cover_art(ui, cover, &s.image);
                self.controls(ui, s, screen.center().x - width / 2.0, width, top + room + 24.0);
            }
        });
    }

    fn cover_art(&mut self, ui: &mut Ui, at: Rect, url: &str) {
        let radius = if self.settings.classic { 8.0 } else { 16.0 };
        ui.painter().rect_filled(at.translate(vec2(0.0, 12.0)).expand(4.0), radius + 4.0, Color32::from_black_alpha(70));
        self.picture(ui, at, url, radius);
    }

    /** The title, the bar, the transport, the volume and the four doors, in [width] from ([left], [y]). */
    fn controls(&mut self, ui: &mut Ui, s: &State, left: f32, width: f32, mut y: f32) {
        let classic = self.settings.classic;
        let ink = self.button_colour();
        let (name, below, paused) = self.now(s);
        line(ui, pos2(left, y), width - 100.0, &name, bold(24.0), WHITE);
        let artist = ui.interact(Rect::from_min_size(pos2(left, y + 32.0), vec2(width - 100.0, 24.0)), ui.id().with("artist"), Sense::click());
        if artist.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() && !s.artist_uri.is_empty() { self.full = false; self.open_artist(&s.artist_uri.clone()); }
        line(ui, pos2(left, y + 34.0), width - 100.0, &below, plain(17.0), Color32::from_white_alpha(175));
        let liked = s.liked.contains(&s.uri);
        let heart = Rect::from_center_size(pos2(left + width - 20.0, y + 28.0), vec2(40.0, 40.0));
        let more = Rect::from_center_size(pos2(left + width - 68.0, y + 28.0), vec2(40.0, 40.0));
        if !s.uri.is_empty() {
            ui.painter().circle_filled(heart.center(), 20.0, if liked && !classic { ink } else { Color32::from_white_alpha(32) });
            let (icon, color) = match (classic, liked) {
                (true, true) => (Icon::HeartFull, ink),
                (true, false) => (Icon::Heart, ink),
                (false, true) => (Icon::StarFull, Color32::BLACK),
                (false, false) => (Icon::Star, ink),
            };
            if look::button_at(ui, heart, icon, 20.0, color) { self.like(&s.uri); }
            if self.playing_item.is_none() { self.more_menu(ui, more, s); }
        }
        y += 82.0;

        let length = s.duration.max(1.0);
        let bar = Rect::from_min_size(pos2(left, y), vec2(width, 10.0));
        let value = self.seeking.map_or((s.position_now() / length) as f32, |at| (at / length) as f32);
        let (thick, knob) = match self.settings.slider { 1 => (4.0, true), 3 => (14.0, false), _ => if classic { (4.0, true) } else { (7.0, false) } };
        let (held, set) = self.slider(ui, ink, bar, value, thick, knob, "seek", self.settings.slider == 2);
        self.seeking = held.map(|v| v as f64 * length);
        if let Some(v) = set { self.seeking = None; self.call("player.seek", json!({ "positionMs": (v as f64 * length) as u64 })); }
        let at = self.seeking.unwrap_or_else(|| s.position_now());
        ui.painter().text(pos2(left, y + 20.0), Align2::LEFT_TOP, clock(at), plain(12.0), Color32::from_white_alpha(190));
        let end = if classic { clock(s.duration) } else { format!("-{}", clock((s.duration - at).max(0.0))) };
        ui.painter().text(pos2(left + width, y + 20.0), Align2::RIGHT_TOP, end, plain(12.0), Color32::from_white_alpha(190));
        y += 72.0;

        let centre = left + width / 2.0;
        let place = |x: f32, y: f32, size: f32| Rect::from_center_size(pos2(x, y), vec2(size, size));
        // On or off shows by the strength and the dot below.
        let shade = |on: bool| if on { ink } else { ink.gamma_multiply(0.6) };
        if look::button_at(ui, place(left + 20.0, y, 44.0), Icon::Shuffle, 22.0, shade(s.shuffle)) { self.call("player.setShuffle", json!({ "on": !s.shuffle })); }
        if look::button_at(ui, place(left + width - 20.0, y, 44.0), Icon::Repeat, 22.0, shade(s.repeat > 0)) { self.call("player.setRepeat", json!({ "mode": (s.repeat + 1) % 3 })); }
        for (x, on) in [(left + 20.0, s.shuffle), (left + width - 20.0, s.repeat > 0)] { if on { ui.painter().circle_filled(pos2(x, y + 20.0), 2.5, ink); } }
        if s.repeat == 2 { ui.painter().text(pos2(left + width - 20.0, y), Align2::CENTER_CENTER, "1", bold(9.0), ink); }
        let (back, forward) = if classic { (Icon::Previous, Icon::Next) } else { (Icon::Rewind, Icon::Forward) };
        let skip = if classic { 34.0 } else { 40.0 };
        if look::button_at(ui, place(centre - width * 0.22, y, 60.0), back, skip, ink) { self.skip(false); }
        if look::button_at(ui, place(centre + width * 0.22, y, 60.0), forward, skip, ink) { self.skip(true); }
        let play = place(centre, y, 72.0);
        if classic { ui.painter().circle_filled(play.center(), 34.0, ink); }
        if look::button_at(ui, play, if paused { Icon::Play } else { Icon::Pause }, if classic { 30.0 } else { 56.0 }, if classic { Color32::BLACK } else { ink }) { self.play_or_stop(s); }
        y += 66.0;

        if self.settings.volume_bar {
            let volume = Rect::from_min_size(pos2(left + 36.0, y), vec2(width - 72.0, 10.0));
            if look::button_at(ui, place(left + 12.0, y + 5.0, 28.0), Icon::VolumeLow, 17.0, ink.gamma_multiply(0.75)) { self.mute(); }
            look::draw(ui, Icon::Volume, pos2(left + width - 12.0, y + 5.0), 17.0, ink.gamma_multiply(0.75));
            let (held, set) = self.slider(ui, ink, volume, self.volume, 5.0, classic, "volume", false);
            if let Some(v) = set.or(held) { if (v - self.volume).abs() > 0.01 { self.set_volume(v); } }
            y += 56.0;
        }
        if self.settings.player_actions {
            let dim = ink.gamma_multiply(0.75);
            let spot = |i: f32| place(left + width * (0.125 + 0.25 * i), y, 48.0);
            if look::button_at(ui, spot(0.0), Icon::Lyrics, 22.0, dim) { self.show_lyrics(s); }
            if look::button_at(ui, spot(1.0), Icon::Devices, 22.0, dim) { self.full = false; self.open_devices(); }
            if look::button_at(ui, spot(2.0), Icon::Queue, 22.0, dim) { self.show_queue(); }
            if look::button_at(ui, spot(3.0), Icon::Shrink, 22.0, dim) { self.full = false; self.set_mini(ui.ctx(), true); }
        }
    }

    /** The phone's "more" of the player. */
    fn more_menu(&mut self, ui: &mut Ui, at: Rect, s: &State) {
        let playlists: Vec<(String, String)> = s.library.as_deref().into_iter().flatten()
            .filter(|c| c.uri.contains(":playlist:")).map(|c| (c.uri.clone(), c.title.clone())).collect();
        ui.painter().circle_filled(at.center(), 16.0, Color32::from_white_alpha(40));
        let mut child = ui.new_child(egui::UiBuilder::new().max_rect(at).layout(egui::Layout::centered_and_justified(egui::Direction::LeftToRight)));
        child.visuals_mut().widgets.inactive.weak_bg_fill = Color32::TRANSPARENT;
        child.menu_button("       ", |ui| {
            if ui.button("Aller à l’artiste").clicked() { self.full = false; self.open_artist(&s.artist_uri.clone()); ui.close_menu(); }
            if !s.album_uri.is_empty() && ui.button("Aller à l’album").clicked() {
                self.full = false;
                let album = crate::home::Card { uri: s.album_uri.clone(), title: s.album.clone(), subtitle: s.artists.clone(), image: s.image.clone(), play: json!({ "contextUri": s.album_uri }) };
                self.choose(&album);
                ui.close_menu();
            }
            ui.menu_button("Ajouter à une playlist", |ui| {
                if playlists.is_empty() { ui.label("Ouvrez d’abord la Bibliothèque"); }
                for (uri, name) in &playlists {
                    if ui.button(name).clicked() {
                        let _ = self.commands.send(crate::cdp::Command::Change(crate::extra::add_to_playlist(uri, &s.uri), "gql.query", "Titre ajouté"));
                        ui.close_menu();
                    }
                }
            });
            if let Some(id) = s.uri.strip_prefix("spotify:track:") {
                if ui.button("Copier le lien").clicked() { ui.ctx().copy_text(format!("https://open.spotify.com/track/{id}")); ui.close_menu(); }
            }
            if ui.button("Masquer ce titre").clicked() {
                self.settings.hide(&s.uri, Some(&format!("{} — {}", s.title, s.artists)));
                self.settings.save(&self.settings_file);
                self.skip(true);
                ui.close_menu();
            }
            ui.menu_button("Minuterie de sommeil", |ui| {
                for (minutes, name) in [(0, "Désactivée"), (15, "15 minutes"), (30, "30 minutes"), (60, "1 heure")] {
                    if ui.button(name).clicked() { self.sleep_in(minutes); ui.close_menu(); }
                }
                if ui.button("À la fin du titre").clicked() { (self.sleep, self.stop_after) = (None, true); ui.close_menu(); }
            });
        });
        for x in [-6.0, 0.0, 6.0] { ui.painter().circle_filled(at.center() + vec2(x, 0.0), 2.2, WHITE); }
    }
}
