//! The launch screen: a page of Melodix, in its theme, over the window while the player gets ready.

use std::time::{Duration, Instant};

use eframe::egui::{self, pos2, vec2, Align2, Color32, Mesh, Rect, Sense, Shape, Stroke, Ui};

use crate::look::{self, bold, faded, ink, plain, raised, Icon};
use crate::{App, Command, State};

/** The steps of a start, in order; `State::stage` is the one under way (see cdp::run). */
const STEPS: [&str; 6] = ["Initialisation de Melodix", "Démarrage de Chrome", "Connexion à Spotify", "Initialisation du lecteur", "Chargement des données essentielles", "Préparation de l’interface"];
const FADE: f32 = 0.35;

#[derive(Default)]
pub struct Splash { pub leaving: Option<Instant>, logo: Option<egui::TextureHandle> }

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
        let logo = splash.logo.get_or_insert_with(|| {
            let icon = crate::app_icon(self.settings.icon).unwrap_or_default();
            let picture = egui::ColorImage::from_rgba_unmultiplied([icon.width as usize, icon.height as usize], &icon.rgba);
            ctx.load_texture("splash-logo", picture, egui::TextureOptions::LINEAR)
        }).clone();
        let leaving = splash.leaving.is_some();
        let failed = s.status.strip_prefix("Erreur : ");
        let screen = ctx.screen_rect();
        let mut skip = false;
        let mut retry = false;
        egui::Area::new("splash".into()).order(egui::Order::Foreground).fixed_pos(screen.min).show(ctx, |ui| {
            ui.set_opacity(alpha);
            // Nothing under it is clicked through.
            ui.allocate_rect(screen, Sense::click_and_drag());
            self.splash_back(ui, screen, s);
            let accent = self.accent();
            let middle = screen.center().x;
            let tall = screen.height() >= 560.0;
            let mut y = screen.center().y - if tall { 220.0 } else { 150.0 };
            let mark = Rect::from_center_size(pos2(middle, y + 40.0), vec2(80.0, 80.0));
            egui::Image::new(&logo).corner_radius(look::corner(20.0)).paint_at(ui, mark);
            ui.painter().text(pos2(middle, y + 112.0), Align2::CENTER_CENTER, "Melodix", bold(34.0), ink());
            y += 158.0;
            let width = 360.0_f32.min(screen.width() - 48.0);
            if let Some(error) = failed {
                let mut text = egui::text::LayoutJob::simple(format!("Le lecteur n’a pas démarré.\n{error}"), plain(14.0), ink(), width);
                text.halign = egui::Align::Center;
                let text = ui.painter().layout_job(text);
                let high = text.size().y;
                ui.painter().galley(pos2(middle, y), text, ink());
                y += high + 20.0;
                retry = look::wide_button(ui, Rect::from_center_size(pos2(middle, y + 20.0), vec2(220.0, 40.0)), Icon::Repeat, "Réessayer", accent, true);
                skip = look::wide_button(ui, Rect::from_center_size(pos2(middle, y + 72.0), vec2(220.0, 40.0)), Icon::Close, "Fermer cet écran", accent, false);
                return;
            }
            let now = step(s, leaving);
            ui.painter().text(pos2(middle, y), Align2::CENTER_CENTER, STEPS[now], bold(15.0), ink());
            y += 24.0;
            // Only the steps done fill the bar; the light that runs along the one under way claims nothing.
            let bar = Rect::from_min_size(pos2(middle - width / 2.0, y), vec2(width, 6.0));
            let part = ui.ctx().animate_value_with_time(egui::Id::new("splash-bar"), now as f32 / STEPS.len() as f32, 0.4);
            ui.painter().rect_filled(bar, 3.0, raised());
            ui.painter().rect_filled(Rect::from_min_size(bar.min, vec2(bar.width() * part, 6.0)), 3.0, accent);
            let each = bar.width() / STEPS.len() as f32;
            let run = (ui.input(|i| i.time) as f32 * 0.7).fract();
            let glint = Rect::from_min_size(pos2(bar.left() + each * (now as f32 + run * 0.6), bar.top()), vec2(each * 0.4, 6.0));
            ui.painter().rect_filled(glint, 3.0, accent.gamma_multiply(0.55 * (1.0 - (run * 2.0 - 1.0).abs())));
            y += 30.0;
            if s.status.starts_with("Connectez") {
                ui.painter().text(pos2(middle, y), Align2::CENTER_CENTER, &s.status, plain(13.0), accent);
                y += 22.0;
            }
            if tall {
                for (i, name) in STEPS.iter().enumerate() {
                    let at = pos2(middle - 130.0, y + 10.0);
                    if i < now {
                        ui.painter().add(Shape::line(vec![at + vec2(-5.0, 0.0), at + vec2(-1.0, 4.0), at + vec2(6.0, -4.0)], Stroke::new(2.0_f32, accent)));
                    } else {
                        ui.painter().circle_filled(at, if i == now { 4.0 } else { 2.5 }, if i == now { accent } else { faded() });
                    }
                    ui.painter().text(at + vec2(20.0, 0.0), Align2::LEFT_CENTER, *name, plain(13.0), if i == now { ink() } else { faded() });
                    y += 22.0;
                }
                y += 18.0;
            }
            // The kept home page can be looked through while the player still starts.
            skip = look::wide_button(ui, Rect::from_center_size(pos2(middle, y + 20.0), vec2(250.0, 38.0)), Icon::Chevron, "Continuer sans attendre", accent, false);
        });
        if retry {
            self.state.lock().unwrap().status = "Démarrage…".into();
            let _ = self.commands.send(Command::Retry);
        }
        if skip { if let Some(splash) = &mut self.splash { splash.leaving = Some(Instant::now()); } }
        if alpha < 1.0 { ctx.request_repaint(); }
        else if failed.is_none() { ctx.request_repaint_after(Duration::from_millis(66)); }
    }

    /** The theme's ground: its colour, the wallpaper if one is set, else in Immersive the last cover blurred or a glow. */
    fn splash_back(&mut self, ui: &mut Ui, screen: Rect, s: &State) {
        ui.painter().rect_filled(screen, 0.0, self.page_fill());
        let (key, shade) = if !self.settings.wallpaper.is_empty() {
            (format!("wall:{}", self.settings.wallpaper), [150, 90, 45][self.settings.dim.min(2)])
        } else if !self.settings.classic {
            // A named theme keeps its own ground: the blurred cover is Melodix's own look.
            (if self.settings.preset == 0 { crate::covers::backdrop(&s.image) } else { String::new() }, 150)
        } else { return };
        let picture = if key.is_empty() { None } else { self.covers.get(ui.ctx(), &key) };
        // It comes in gently: never a jump of light.
        let seen = ui.ctx().animate_bool_with_time(egui::Id::new("splash-picture"), picture.is_some(), 0.4);
        if let Some(picture) = picture {
            let size = picture.size_vec2();
            let scale = (screen.width() / size.x).max(screen.height() / size.y);
            egui::Image::new(picture).tint(Color32::from_gray(shade).gamma_multiply(seen)).paint_at(ui, Rect::from_center_size(screen.center(), size * scale));
        }
        if self.settings.classic || !self.settings.wallpaper.is_empty() { return; }
        let glow = self.accent().gamma_multiply(0.28 * (1.0 - seen));
        let (centre, radius) = (screen.center() - vec2(0.0, screen.height() * 0.18), screen.width().max(screen.height()) * 0.5);
        let mut mesh = Mesh::default();
        mesh.colored_vertex(centre, glow);
        for i in 0..=48 {
            let angle = i as f32 / 48.0 * std::f32::consts::TAU;
            mesh.colored_vertex(centre + vec2(angle.cos(), angle.sin()) * radius, Color32::TRANSPARENT);
            if i > 0 { mesh.add_triangle(0, i, i + 1); }
        }
        ui.painter().with_clip_rect(screen).add(Shape::mesh(mesh));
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
