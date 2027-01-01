//! The launch screen: a page of Melodix, in its theme, over the window while the player gets ready.

use std::time::{Duration, Instant};

use eframe::egui::{self, pos2, vec2, Align2, Color32, Mesh, Rect, Sense, Shape, Stroke, Ui};

use crate::look::{self, bold, faded, ink, plain, Icon};
use crate::{App, Command, State};

/** The steps of a start, in order; `State::stage` is the one under way (see cdp::run). */
const STEPS: [&str; 6] = ["Initialisation de Melodix", "Démarrage de Chrome", "Connexion à Spotify", "Initialisation du lecteur", "Chargement des données essentielles", "Préparation de l’interface"];
const FADE: f32 = 0.35;
/** Bars of the wave that fills as the steps are done. */
const BARS: usize = 44;

/** The logo without its ground: as opaque as a pixel is coloured. */
fn wave(accent: Color32) -> Option<egui::ColorImage> {
    let picture = image::load_from_memory(include_bytes!("../assets/icon-256.png")).ok()?.to_rgba8();
    let size = [picture.width() as usize, picture.height() as usize];
    let pixels = picture.pixels().map(|p| {
        let colourful = p[0].max(p[1]).max(p[2]) - p[0].min(p[1]).min(p[2]);
        let alpha = (colourful.saturating_sub(40) as u32 * 2).min(p[3] as u32) as u8;
        Color32::from_rgba_unmultiplied(accent.r(), accent.g(), accent.b(), alpha)
    }).collect();
    Some(egui::ColorImage { size, pixels })
}

/** A soft round light. */
fn glow(ui: &Ui, clip: Rect, centre: egui::Pos2, radius: f32, colour: Color32) {
    let mut mesh = Mesh::default();
    mesh.colored_vertex(centre, colour);
    for i in 0..=48 {
        let angle = i as f32 / 48.0 * std::f32::consts::TAU;
        mesh.colored_vertex(centre + vec2(angle.cos(), angle.sin()) * radius, Color32::TRANSPARENT);
        if i > 0 { mesh.add_triangle(0, i, i + 1); }
    }
    ui.painter().with_clip_rect(clip).add(Shape::mesh(mesh));
}

#[derive(Default)]
pub struct Splash { pub leaving: Option<Instant>, logo: Option<(Color32, egui::TextureHandle)> }

/** The player answers and there is a home page to show, kept from the last time or just read. */
fn done(s: &State) -> bool { s.ready && s.home.is_some() }

fn step(s: &State, leaving: bool) -> usize { if leaving && done(s) { STEPS.len() - 1 } else { (s.stage as usize).min(STEPS.len() - 1) } }

impl App {
    pub fn splash_screen(&mut self, ctx: &egui::Context, s: &State) {
        let Some(splash) = &mut self.splash else { return };
        if splash.leaving.is_none() && done(s) { splash.leaving = Some(Instant::now()); }
        let alpha = splash.leaving.map_or(1.0, |at| 1.0 - at.elapsed().as_secs_f32() / FADE);
        if alpha <= 0.0 {
            self.splash = None;
            crate::usage::since_start("écran de lancement passé");
            ctx.request_repaint();
            return;
        }
        let accent = self.accent();
        let splash = self.splash.as_mut().unwrap();
        // Only the logo's wave, in the theme's accent: its dark tile is left out.
        if splash.logo.as_ref().is_none_or(|l| l.0 != accent) {
            if let Some(picture) = wave(accent) { splash.logo = Some((accent, ctx.load_texture("splash-logo", picture, egui::TextureOptions::LINEAR))); }
        }
        let logo = splash.logo.as_ref().map(|l| l.1.clone());
        let leaving = splash.leaving.is_some();
        let failed = s.status.strip_prefix("Erreur : ");
        let screen = ctx.screen_rect();
        let mut skip = false;
        let mut retry = false;
        egui::Area::new("splash".into()).order(egui::Order::Foreground).fixed_pos(screen.min).show(ctx, |ui| {
            ui.set_opacity(alpha);
            // Nothing under it is clicked through.
            ui.allocate_rect(screen, Sense::click_and_drag());
            self.splash_back(ui, screen);
            let time = ui.input(|i| i.time) as f32;
            let middle = screen.center().x;
            let width = 360.0_f32.min(screen.width() - 48.0);
            let top = screen.center().y - if failed.is_some() { 190.0 } else { 165.0 };
            // The logo breathes in its own light.
            let breath = (time * 1.8).sin() * 0.5 + 0.5;
            let heart = pos2(middle, top + 62.0);
            glow(ui, screen, heart, 125.0 + 20.0 * breath, accent.gamma_multiply(0.30 + 0.12 * breath));
            if let Some(logo) = &logo { egui::Image::new(logo).paint_at(ui, Rect::from_center_size(heart, vec2(150.0, 150.0))); }
            ui.painter().text(pos2(middle, top + 162.0), Align2::CENTER_CENTER, "Melodix", bold(40.0), ink());
            let mut y = top + 200.0;
            if let Some(error) = failed {
                let mut text = egui::text::LayoutJob::simple(format!("Le lecteur n’a pas démarré.\n{error}"), plain(14.0), ink(), width);
                text.halign = egui::Align::Center;
                let text = ui.painter().layout_job(text);
                let high = text.size().y;
                ui.painter().galley(pos2(middle, y), text, ink());
                y += high + 22.0;
                retry = look::wide_button(ui, Rect::from_center_size(pos2(middle, y + 20.0), vec2(220.0, 40.0)), Icon::Repeat, "Réessayer", accent, true);
                skip = look::wide_button(ui, Rect::from_center_size(pos2(middle, y + 72.0), vec2(220.0, 40.0)), Icon::Close, "Fermer cet écran", accent, false);
                return;
            }
            let now = step(s, leaving);
            // A sound wave that fills with the steps done; the bars of the one under way dance.
            let done = ui.ctx().animate_value_with_time(egui::Id::new("splash-bar"), now as f32 / STEPS.len() as f32, 0.6) * BARS as f32;
            let each = width / BARS as f32;
            for i in 0..BARS {
                let x = i as f32;
                let shape = 0.35 + 0.65 * ((x * 0.55).sin() * (x * 0.21 + 1.0).sin()).abs();
                let under_way = x >= done && x < done + BARS as f32 / STEPS.len() as f32;
                let lively = if x < done { 0.9 + 0.1 * (time * 3.0 + x * 0.5).sin() } else if under_way { 0.55 + 0.45 * (time * 6.0 - x * 0.8).sin() } else { 0.4 };
                let high = (34.0 * shape * lively).max(4.0);
                let bar = Rect::from_center_size(pos2(middle - width / 2.0 + each * (x + 0.5), y + 20.0), vec2(each * 0.55, high));
                ui.painter().rect_filled(bar, each * 0.28, if x < done { accent } else if under_way { accent.gamma_multiply(0.55) } else { ink().gamma_multiply(0.14) });
            }
            y += 62.0;
            let connect = s.status.starts_with("Connectez");
            ui.painter().text(pos2(middle, y), Align2::CENTER_CENTER, if connect { s.status.as_str() } else { STEPS[now] }, plain(15.0), if connect { accent } else { faded() });
            // The kept home page can be looked through while the player still starts.
            let link = Rect::from_center_size(pos2(middle, (screen.bottom() - 64.0).max(y + 48.0)), vec2(264.0, 46.0));
            let touch = ui.interact(link, egui::Id::new("splash-skip"), Sense::click()).on_hover_cursor(egui::CursorIcon::PointingHand);
            let near = ui.ctx().animate_bool_with_time(touch.id, touch.hovered(), 0.18);
            let pill = link.expand(2.0 * near);
            let round = look::corner(pill.height() / 2.0);
            ui.painter().rect_filled(pill, round, accent.gamma_multiply(0.14 + 0.18 * near));
            ui.painter().rect_stroke(pill, round, Stroke::new(1.2_f32, accent.gamma_multiply(0.5 + 0.5 * near)), egui::StrokeKind::Inside);
            ui.painter().text(pos2(pill.center().x - 16.0, pill.center().y), Align2::CENTER_CENTER, "Continuer sans attendre", bold(14.0), ink());
            let disc = pos2(pill.right() - 25.0 + 3.0 * near, pill.center().y);
            ui.painter().circle_filled(disc, 14.0, accent);
            look::draw(ui, Icon::Chevron, disc, 15.0, Color32::BLACK);
            skip = touch.clicked();
        });
        if retry {
            self.state.lock().unwrap().status = "Démarrage…".into();
            let _ = self.commands.send(Command::Retry);
        }
        if skip { if let Some(splash) = &mut self.splash { splash.leaving = Some(Instant::now()); } }
        if alpha < 1.0 { ctx.request_repaint(); }
        else if failed.is_none() { ctx.request_repaint_after(Duration::from_millis(33)); }
    }

    /** The theme's ground: its colour or the wallpaper, and two slow lights of the accent. */
    fn splash_back(&mut self, ui: &mut Ui, screen: Rect) {
        ui.painter().rect_filled(screen, 0.0, self.page_fill());
        if !self.settings.wallpaper.is_empty() {
            let picture = self.covers.get(ui.ctx(), &format!("wall:{}", self.settings.wallpaper));
            // It comes in gently: never a jump of light.
            let seen = ui.ctx().animate_bool_with_time(egui::Id::new("splash-picture"), picture.is_some(), 0.4);
            if let Some(picture) = picture {
                let size = picture.size_vec2();
                let scale = (screen.width() / size.x).max(screen.height() / size.y);
                let shade = [150, 90, 45][self.settings.dim.min(2)];
                egui::Image::new(picture).tint(Color32::from_gray(shade).gamma_multiply(seen)).paint_at(ui, Rect::from_center_size(screen.center(), size * scale));
            }
        }
        // Classic is flat on the phone too: a hint only.
        let strength = if self.settings.classic { 0.08 } else { 0.2 };
        let accent = self.accent();
        let time = ui.input(|i| i.time) as f32 * 0.25;
        let reach = screen.width().max(screen.height());
        let at = |x: f32, y: f32| screen.min + vec2(screen.width() * x, screen.height() * y);
        glow(ui, screen, at(0.2 + 0.05 * time.sin(), 0.15 + 0.06 * time.cos()), reach * 0.45, accent.gamma_multiply(strength));
        // The second light: the same colour turned towards blue.
        let cool = Color32::from_rgb(accent.b(), accent.r() / 2, accent.g().max(accent.r()));
        glow(ui, screen, at(0.84 - 0.05 * time.cos(), 0.88 - 0.06 * time.sin()), reach * 0.45, cool.gamma_multiply(strength));
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn it_leaves_only_once_the_player_answers() {
        let mut s = crate::State { stage: 3, home: Some(Default::default()), ..Default::default() };
        assert!(!super::done(&s) && super::step(&s, true) == 3);
        s.ready = true;
        assert!(super::done(&s) && super::step(&s, true) == 5);
        s.home = None;
        assert!(!super::done(&s));
    }
}
