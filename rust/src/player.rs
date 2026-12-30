//! The full-screen player, one per look, as assets/screenshots/modes-lecteur.png shows them.

use crate::look::{self, bold, line, plain, Icon, MUTED, TEXT};
use crate::pages::clock;
use crate::{App, State};
use eframe::egui::{self, pos2, vec2, Align2, Color32, Rect, Sense, Ui};
use serde_json::json;

fn mix(a: Color32, b: Color32, t: f32) -> Color32 {
    let m = |x: u8, y: u8| (x as f32 + (y as f32 - x as f32) * t) as u8;
    Color32::from_rgb(m(a.r(), b.r()), m(a.g(), b.g()), m(a.b(), b.b()))
}

impl App {
    /** A bar that is read and dragged: the value under the pointer in 0..1, and the one it was set to. */
    fn slider(&mut self, ui: &mut Ui, at: Rect, value: f32, thick: f32, knob: bool, id: &str) -> (Option<f32>, Option<f32>) {
        let touch = ui.interact(at.expand2(vec2(0.0, 10.0)), ui.id().with(id), Sense::click_and_drag()).on_hover_cursor(egui::CursorIcon::PointingHand);
        let pointed = touch.interact_pointer_pos().map(|p| ((p.x - at.left()) / at.width()).clamp(0.0, 1.0));
        let shown = pointed.unwrap_or(value).clamp(0.0, 1.0);
        let bar = Rect::from_center_size(at.center(), vec2(at.width(), thick));
        ui.painter().rect_filled(bar, thick / 2.0, Color32::from_white_alpha(50));
        ui.painter().rect_filled(Rect::from_min_size(bar.min, vec2(bar.width() * shown, thick)), thick / 2.0, TEXT);
        if knob { ui.painter().circle_filled(pos2(bar.left() + bar.width() * shown, bar.center().y), 6.0, TEXT); }
        let set = (touch.drag_stopped() || touch.clicked()).then_some(shown);
        (pointed, set)
    }

    pub fn full_player(&mut self, ctx: &egui::Context, s: &State) {
        let classic = self.settings.classic;
        egui::CentralPanel::default().frame(egui::Frame::new().fill(self.page_fill())).show(ctx, |ui| {
            let screen = ui.max_rect();
            // The cover's own colour washes down the page.
            if let Some(tint) = self.covers.tint(&s.image) {
                let base = self.page_fill();
                let (top, low) = if classic { (mix(base, tint, 0.55), base) } else { (mix(Color32::from_gray(30), tint, 0.25), mix(base, tint, 0.55)) };
                let mut wash = egui::Mesh::default();
                for (p, color) in [(screen.left_top(), top), (screen.right_top(), top), (screen.right_bottom(), low), (screen.left_bottom(), low)] { wash.colored_vertex(p, color); }
                wash.add_triangle(0, 1, 2);
                wash.add_triangle(0, 2, 3);
                ui.painter().add(wash);
            }
            let width = (screen.width() - 48.0).min(420.0);
            let left = screen.center().x - width / 2.0;
            // What the controls need under the cover; the cover takes what is left.
            let under = if classic { 250.0 } else { 270.0 };
            let side = (screen.height() - under - 70.0).clamp(120.0, width);
            let mut y = screen.top() + 14.0;
            if classic {
                if look::button_at(ui, Rect::from_min_size(pos2(left - 8.0, y - 4.0), vec2(36.0, 36.0)), Icon::Down, 22.0, TEXT) { self.full = false; }
                ui.painter().text(pos2(screen.center().x, y + 6.0), Align2::CENTER_CENTER, "Lecture en cours", plain(11.0), TEXT);
                ui.painter().text(pos2(screen.center().x, y + 22.0), Align2::CENTER_CENTER, s.album.chars().take(48).collect::<String>(), bold(13.0), TEXT);
            } else {
                let grip = Rect::from_center_size(pos2(screen.center().x, y + 4.0), vec2(36.0, 5.0));
                ui.painter().rect_filled(grip, 3.0, Color32::from_white_alpha(70));
                if ui.interact(grip.expand(14.0), ui.id().with("close"), Sense::click()).on_hover_cursor(egui::CursorIcon::PointingHand).clicked() { self.full = false; }
            }
            y += 42.0;
            let cover = Rect::from_min_size(pos2(screen.center().x - side / 2.0, y), vec2(side, side));
            self.picture(ui, cover, &s.image, if classic { 6.0 } else { 12.0 });
            y = cover.bottom() + 22.0;

            let (name, below, paused) = self.now(s);
            line(ui, pos2(left, y), width - 46.0, &name, bold(if classic { 21.0 } else { 19.0 }), TEXT);
            line(ui, pos2(left, y + 27.0), width - 46.0, &below, plain(if classic { 15.0 } else { 18.0 }), Color32::from_white_alpha(165));
            let liked = s.liked.contains(&s.uri);
            let heart = Rect::from_center_size(pos2(left + width - 16.0, y + 24.0), vec2(34.0, 34.0));
            if !classic { ui.painter().circle_filled(heart.center(), 16.0, Color32::from_white_alpha(40)); }
            if !s.uri.is_empty() && look::button_at(ui, heart, if liked { Icon::HeartFull } else { Icon::Heart }, 18.0, if liked { self.accent() } else { TEXT }) { self.like(&s.uri); }
            y += 66.0;

            let length = s.duration.max(1.0);
            let bar = Rect::from_min_size(pos2(left, y), vec2(width, 8.0));
            let value = self.seeking.map_or((s.position_now() / length) as f32, |at| (at / length) as f32);
            let (held, set) = self.slider(ui, bar, value, if classic { 4.0 } else { 7.0 }, classic, "seek");
            self.seeking = held.map(|v| v as f64 * length);
            if let Some(v) = set { self.seeking = None; self.call("player.seek", json!({ "positionMs": (v as f64 * length) as u64 })); }
            let at = self.seeking.unwrap_or_else(|| s.position_now());
            ui.painter().text(pos2(left, y + 16.0), Align2::LEFT_TOP, clock(at), plain(11.0), MUTED);
            let end = if classic { clock(s.duration) } else { format!("-{}", clock((s.duration - at).max(0.0))) };
            ui.painter().text(pos2(left + width, y + 16.0), Align2::RIGHT_TOP, end, plain(11.0), MUTED);
            y += 58.0;

            let accent = self.accent();
            let place = |x: f32, y: f32, size: f32| Rect::from_center_size(pos2(x, y), vec2(size, size));
            let shade = |on: bool| if on && classic { accent } else { TEXT };
            if look::button_at(ui, place(left + 14.0, y, 40.0), Icon::Shuffle, 22.0, shade(s.shuffle)) { self.call("player.setShuffle", json!({ "on": !s.shuffle })); }
            if look::button_at(ui, place(left + width - 14.0, y, 40.0), Icon::Repeat, 22.0, shade(s.repeat > 0)) { self.call("player.setRepeat", json!({ "mode": (s.repeat + 1) % 3 })); }
            for (x, on) in [(left + 14.0, s.shuffle), (left + width - 14.0, s.repeat > 0)] { if on { ui.painter().circle_filled(pos2(x, y + 19.0), 2.0, shade(true)); } }
            if s.repeat == 2 { ui.painter().text(pos2(left + width - 14.0, y), Align2::CENTER_CENTER, "1", bold(9.0), shade(true)); }
            let (back, on) = if classic { (Icon::Previous, Icon::Next) } else { (Icon::Rewind, Icon::Forward) };
            if look::button_at(ui, place(screen.center().x - width * 0.24, y, 56.0), back, 34.0, TEXT) { self.skip(false); }
            if look::button_at(ui, place(screen.center().x + width * 0.24, y, 56.0), on, 34.0, TEXT) { self.skip(true); }
            let play = place(screen.center().x, y, 64.0);
            if classic { ui.painter().circle_filled(play.center(), 32.0, TEXT); }
            let icon = if paused { Icon::Play } else { Icon::Pause };
            if look::button_at(ui, play, icon, if classic { 30.0 } else { 40.0 }, if classic { Color32::BLACK } else { TEXT }) { self.play_or_stop(s); }
            y += 56.0;

            let volume = Rect::from_min_size(pos2(left + 30.0, y), vec2(width - 60.0, 8.0));
            if look::button_at(ui, Rect::from_center_size(pos2(left + 8.0, y + 4.0), vec2(26.0, 26.0)), Icon::VolumeLow, 16.0, MUTED) { self.mute(); }
            look::draw(ui, Icon::Volume, pos2(left + width - 8.0, y + 4.0), 16.0, MUTED);
            let (held, set) = self.slider(ui, volume, self.volume, if classic { 4.0 } else { 6.0 }, classic, "volume");
            if let Some(v) = set.or(held) { if (v - self.volume).abs() > 0.01 { self.set_volume(v); } }
            y += 40.0;

            let dim = Color32::from_white_alpha(180);
            let spot = |x: f32| Rect::from_center_size(pos2(x, y), vec2(40.0, 40.0));
            if look::button_at(ui, spot(screen.center().x - width * 0.3), Icon::Lyrics, 21.0, dim) { self.show_lyrics(s); }
            if look::button_at(ui, spot(screen.center().x - width * 0.1), Icon::Devices, 21.0, dim) { self.full = false; self.open_devices(); }
            if look::button_at(ui, spot(screen.center().x + width * 0.1), Icon::Queue, 21.0, dim) { self.show_queue(); }
            if look::button_at(ui, spot(screen.center().x + width * 0.3), Icon::Shrink, 21.0, dim) { self.full = false; self.set_mini(ui.ctx(), true); }
        });
    }
}
