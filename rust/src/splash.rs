//! The launch screen: a page of Melodix over the window while the player gets ready.
//! The mode (Immersive or Classic) picks the family of styles, the theme picks the colours.

use std::time::{Duration, Instant};

use eframe::egui::{self, pos2, vec2, Align2, Color32, Mesh, Pos2, Rect, Sense, Shape, Stroke, Ui};

use crate::look::{self, bold, faded, ink, plain, raised, Icon};
use crate::{App, Command, State};

/** The steps of a start, in order; `State::stage` is the one under way (see cdp::run). */
const STEPS: [&str; 6] = ["Initialisation de Melodix", "Démarrage de Chrome", "Connexion à Spotify", "Initialisation du lecteur", "Chargement des données essentielles", "Préparation de l’interface"];
const FADE: f32 = 0.35;
/** How long a preview asked in the settings stays, and each of its steps. */
const PREVIEW: f32 = 8.0;
const PREVIEW_STEP: f32 = 1.2;

/** The styles of each mode, by `Settings::splash`: name, and what it looks like. */
pub fn styles(classic: bool) -> [(&'static str, &'static str); 3] {
    if classic {
        [("Bandeau", "Un dégradé en haut, une tuile pleine, une barre fine"), ("Vinyle", "Un disque qui tourne"), ("Minimal", "Le logo, le nom, un trait")]
    } else {
        [("Aurore", "Lumières douces et onde sonore"), ("Orbite", "Un anneau et des billes autour du logo, sur une carte de verre"), ("Spectre", "Un grand égaliseur sur toute la largeur")]
    }
}

#[derive(Default)]
pub struct Splash { pub leaving: Option<Instant>, logo: Option<(Color32, egui::TextureHandle)>, preview: Option<Instant> }

impl Splash {
    /** Shown from the settings, to choose a style: steps that go by on their own. */
    pub fn preview() -> Splash { Splash { preview: Some(Instant::now()), ..Default::default() } }
}

/** The player answers and there is a home page to show, kept from the last time or just read. */
fn done(s: &State) -> bool { s.ready && s.home.is_some() }

fn step(s: &State, leaving: bool) -> usize { if leaving && done(s) { STEPS.len() - 1 } else { (s.stage as usize).min(STEPS.len() - 1) } }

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
fn glow(ui: &Ui, centre: Pos2, radius: f32, colour: Color32) {
    let mut mesh = Mesh::default();
    mesh.colored_vertex(centre, colour);
    for i in 0..=48 {
        let angle = i as f32 / 48.0 * std::f32::consts::TAU;
        mesh.colored_vertex(centre + vec2(angle.cos(), angle.sin()) * radius, Color32::TRANSPARENT);
        if i > 0 { mesh.add_triangle(0, i, i + 1); }
    }
    ui.painter().add(Shape::mesh(mesh));
}

fn arc(ui: &Ui, centre: Pos2, radius: f32, from: f32, turns: f32, stroke: Stroke) {
    let parts = (turns * 80.0).ceil().max(1.0) as usize;
    let points = (0..=parts).map(|i| { let a = (from + turns * i as f32 / parts as f32) * std::f32::consts::TAU; centre + vec2(a.cos(), a.sin()) * radius }).collect();
    ui.painter().add(Shape::line(points, stroke));
}

fn text(ui: &Ui, at: Pos2, value: &str, font: egui::FontId, colour: Color32) { ui.painter().text(at, Align2::CENTER_CENTER, value, font, colour); }

/** A sound wave that fills with the steps done; the bars of the one under way dance. Bars grow up from
    `base`'s bottom when `rooted`, else from its middle. */
fn bars(ui: &Ui, base: Rect, count: usize, done: f32, time: f32, rooted: bool, accent: Color32) {
    let each = base.width() / count as f32;
    let filled = done * count as f32;
    for i in 0..count {
        let x = i as f32;
        let shape = 0.35 + 0.65 * ((x * 0.55).sin() * (x * 0.21 + 1.0).sin()).abs();
        let under_way = x >= filled && x < filled + count as f32 / STEPS.len() as f32;
        let lively = if x < filled { 0.85 + 0.15 * (time * 3.0 + x * 0.5).sin() } else if under_way { 0.55 + 0.45 * (time * 6.0 - x * 0.8).sin() } else { 0.4 };
        let high = (base.height() * shape * lively).max(4.0);
        let middle = pos2(base.left() + each * (x + 0.5), if rooted { base.bottom() - high / 2.0 } else { base.center().y });
        let colour = if x < filled { accent } else if under_way { accent.gamma_multiply(0.55) } else { ink().gamma_multiply(0.14) };
        ui.painter().rect_filled(Rect::from_center_size(middle, vec2(each * 0.55, high)), each * 0.28, colour);
    }
}

fn line_bar(ui: &Ui, centre: Pos2, width: f32, thick: f32, done: f32, accent: Color32) {
    let bar = Rect::from_center_size(centre, vec2(width, thick));
    ui.painter().rect_filled(bar, thick / 2.0, ink().gamma_multiply(0.14));
    ui.painter().rect_filled(Rect::from_min_size(bar.min, vec2(width * done, thick)), thick / 2.0, accent);
}

/** What the screen shows now, whatever its style. */
struct Scene { screen: Rect, accent: Color32, time: f32, now: usize, done: f32, words: String, logo: Option<egui::TextureHandle> }

impl Scene {
    fn logo(&self, ui: &Ui, centre: Pos2, side: f32) {
        if let Some(logo) = &self.logo { egui::Image::new(logo).paint_at(ui, Rect::from_center_size(centre, vec2(side, side))); }
    }

    /** The style itself, around the middle of the screen. Returns where its lowest words end. */
    fn draw(&self, ui: &Ui, classic: bool, style: usize) -> f32 {
        let Scene { screen, accent, time, done, .. } = *self;
        let (x, y) = (screen.center().x, screen.center().y);
        let width = 360.0_f32.min(screen.width() - 48.0);
        let breath = (time * 1.8).sin() * 0.5 + 0.5;
        match (classic, style) {
            // Aurore: the logo breathes in its own light, the wave under the name.
            (false, 0) => {
                glow(ui, pos2(x, y - 105.0), 125.0 + 20.0 * breath, accent.gamma_multiply(0.30 + 0.12 * breath));
                self.logo(ui, pos2(x, y - 105.0), 150.0);
                text(ui, pos2(x, y - 5.0), "Melodix", bold(40.0), ink());
                bars(ui, Rect::from_center_size(pos2(x, y + 52.0), vec2(width, 34.0)), 44, done, time, false, accent);
                text(ui, pos2(x, y + 92.0), &self.words, plain(15.0), faded());
                y + 100.0
            }
            // Orbite: a glass card, a ring that closes with the steps, three beads around it.
            (false, 1) => {
                let card = Rect::from_center_size(pos2(x, y - 15.0), vec2(width, 320.0));
                ui.painter().rect_filled(card, look::corner(32.0), raised().gamma_multiply(0.55));
                ui.painter().rect_stroke(card, look::corner(32.0), Stroke::new(1.0_f32, ink().gamma_multiply(0.14)), egui::StrokeKind::Inside);
                let heart = pos2(x, y - 70.0);
                glow(ui, heart, 95.0, accent.gamma_multiply(0.18 + 0.08 * breath));
                self.logo(ui, heart, 112.0);
                arc(ui, heart, 72.0, 0.0, 1.0, Stroke::new(4.0_f32, ink().gamma_multiply(0.12)));
                if done > 0.0 { arc(ui, heart, 72.0, -0.25, done, Stroke::new(4.0_f32, accent)); }
                for (i, (speed, size)) in [(0.9, 5.0), (-0.6, 3.5), (0.4, 2.5)].into_iter().enumerate() {
                    let a: f32 = time * speed + i as f32 * 2.1;
                    ui.painter().circle_filled(heart + vec2(a.cos(), a.sin()) * (72.0 + 11.0 * i as f32), size, accent.gamma_multiply(0.9 - 0.22 * i as f32));
                }
                text(ui, pos2(x, y + 55.0), "Melodix", bold(32.0), ink());
                text(ui, pos2(x, y + 92.0), &self.words, plain(14.0), faded());
                text(ui, pos2(x, y + 118.0), &format!("{} / {}", self.now + 1, STEPS.len()), bold(12.0), accent);
                card.bottom()
            }
            // Spectre: the equalizer is the screen.
            (false, _) => {
                // In a small window the title stays whole, and the bars make do with what is left.
                let y = y.max(screen.top() + 240.0);
                self.logo(ui, pos2(x, y - 185.0), 120.0);
                text(ui, pos2(x, y - 100.0), "Melodix", bold(52.0), ink());
                text(ui, pos2(x, y - 55.0), &self.words, plain(15.0), faded());
                let tall = (screen.height() * 0.34).min(screen.bottom() - y - 30.0).max(40.0);
                bars(ui, Rect::from_min_max(pos2(screen.left() + 12.0, screen.bottom() - tall), screen.right_bottom() - vec2(12.0, 0.0)), 72, done, time, true, accent);
                y - 45.0
            }
            // Bandeau: the accent fades down from the top, a solid tile, a thin bar.
            (true, 0) => {
                let tile = Rect::from_center_size(pos2(x, y - 110.0), vec2(132.0, 132.0));
                ui.painter().rect_filled(tile, look::corner(24.0), raised());
                self.logo(ui, tile.center(), 112.0);
                text(ui, pos2(x, y - 6.0), "Melodix", bold(34.0), ink());
                line_bar(ui, pos2(x, y + 36.0), width, 5.0, done, accent);
                text(ui, pos2(x, y + 64.0), &self.words, plain(14.0), faded());
                text(ui, pos2(x, y + 88.0), &format!("Étape {} sur {}", self.now + 1, STEPS.len()), bold(12.0), ink());
                y + 96.0
            }
            // Vinyle: a record that turns, its label in the accent.
            (true, 1) => {
                let heart = pos2(x, y - 70.0);
                ui.painter().circle_filled(heart, 112.0, Color32::from_gray(10));
                ui.painter().circle_stroke(heart, 112.0, Stroke::new(1.0_f32, ink().gamma_multiply(0.18)));
                for ring in 0..7 { ui.painter().circle_stroke(heart, 52.0 + 9.0 * ring as f32, Stroke::new(1.0_f32, Color32::from_white_alpha(14))); }
                for side in [0.0, 0.5] { arc(ui, heart, 88.0, time * 0.35 + side, 0.12, Stroke::new(22.0_f32, Color32::from_white_alpha(9))); }
                ui.painter().circle_filled(heart, 46.0, accent.gamma_multiply(0.22));
                self.logo(ui, heart, 78.0);
                ui.painter().circle_filled(heart + vec2(0.0, 36.0), 3.5, ink().gamma_multiply(0.6));
                text(ui, pos2(x, y + 82.0), "Melodix", bold(30.0), ink());
                line_bar(ui, pos2(x, y + 116.0), 240.0, 4.0, done, accent);
                text(ui, pos2(x, y + 142.0), &self.words, plain(14.0), faded());
                y + 150.0
            }
            // Minimal.
            (true, _) => {
                self.logo(ui, pos2(x, y - 60.0), 96.0);
                text(ui, pos2(x, y + 10.0), "Melodix", bold(24.0), ink());
                line_bar(ui, pos2(x, y + 40.0), 200.0, 2.0, done, accent);
                text(ui, pos2(x, y + 64.0), &self.words, plain(12.0), faded());
                y + 72.0
            }
        }
    }
}

/** The button at the foot, in the mode's manner: glass in Immersive, solid or a plain link in Classic. */
fn foot(ui: &mut Ui, spot: Rect, label: &str, classic: bool, style: usize, accent: Color32) -> bool {
    let touch = ui.interact(spot, egui::Id::new("splash-skip"), Sense::click()).on_hover_cursor(egui::CursorIcon::PointingHand);
    let near = ui.ctx().animate_bool_with_time(touch.id, touch.hovered(), 0.18);
    let pill = spot.expand(2.0 * near);
    let round = look::corner(pill.height() / 2.0);
    match (classic, style) {
        (true, 2) => {
            let colour = ink().gamma_multiply(0.65 + 0.35 * near);
            text(ui, spot.center(), label, plain(13.0), colour);
            ui.painter().hline(spot.center().x - 80.0..=spot.center().x + 80.0, spot.center().y + 12.0, Stroke::new(1.0_f32, accent.gamma_multiply(near)));
        }
        (true, _) => {
            ui.painter().rect_filled(pill, round, accent);
            text(ui, pill.center(), label, bold(14.0), Color32::BLACK);
        }
        (false, _) => {
            ui.painter().rect_filled(pill, round, accent.gamma_multiply(0.14 + 0.18 * near));
            ui.painter().rect_stroke(pill, round, Stroke::new(1.2_f32, accent.gamma_multiply(0.5 + 0.5 * near)), egui::StrokeKind::Inside);
            text(ui, pos2(pill.center().x - 16.0, pill.center().y), label, bold(14.0), ink());
            let disc = pos2(pill.right() - 25.0 + 3.0 * near, pill.center().y);
            ui.painter().circle_filled(disc, 14.0, accent);
            look::draw(ui, Icon::Chevron, disc, 15.0, Color32::BLACK);
        }
    }
    touch.clicked()
}

impl App {
    pub fn splash_screen(&mut self, ctx: &egui::Context, s: &State) {
        let Some(splash) = &mut self.splash else { return };
        let preview = splash.preview.map(|at| at.elapsed().as_secs_f32());
        if splash.leaving.is_none() && preview.map_or_else(|| done(s), |age| age > PREVIEW) { splash.leaving = Some(Instant::now()); }
        let alpha = splash.leaving.map_or(1.0, |at| 1.0 - at.elapsed().as_secs_f32() / FADE);
        if alpha <= 0.0 {
            self.splash = None;
            if preview.is_none() { crate::usage::since_start("écran de lancement passé"); }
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
        let now = match preview { Some(age) => ((age / PREVIEW_STEP) as usize).min(STEPS.len() - 1), None => step(s, splash.leaving.is_some()) };
        let failed = s.status.strip_prefix("Erreur : ").filter(|_| preview.is_none());
        let words = if preview.is_none() && s.status.starts_with("Connectez") { s.status.clone() } else { STEPS[now].to_string() };
        let (classic, style) = (self.settings.classic, self.settings.splash);
        let screen = ctx.screen_rect();
        let mut skip = false;
        let mut retry = false;
        egui::Area::new("splash".into()).order(egui::Order::Foreground).fixed_pos(screen.min).show(ctx, |ui| {
            ui.set_opacity(alpha);
            // Nothing under it is clicked through.
            ui.allocate_rect(screen, Sense::click_and_drag());
            self.splash_back(ui, screen);
            let time = ui.input(|i| i.time) as f32;
            let done = ui.ctx().animate_value_with_time(egui::Id::new("splash-bar"), now as f32 / STEPS.len() as f32, 0.6);
            let scene = Scene { screen, accent, time, now, done, words, logo };
            let middle = screen.center().x;
            if let Some(error) = failed {
                let top = screen.center().y - 150.0;
                scene.logo(ui, pos2(middle, top + 40.0), 120.0);
                let width = 360.0_f32.min(screen.width() - 48.0);
                let mut words = egui::text::LayoutJob::simple(format!("Le lecteur n’a pas démarré.\n{error}"), plain(14.0), ink(), width);
                words.halign = egui::Align::Center;
                let words = ui.painter().layout_job(words);
                let high = words.size().y;
                ui.painter().galley(pos2(middle, top + 120.0), words, ink());
                let y = top + 140.0 + high;
                retry = look::wide_button(ui, Rect::from_center_size(pos2(middle, y + 20.0), vec2(220.0, 40.0)), Icon::Repeat, "Réessayer", accent, true);
                skip = look::wide_button(ui, Rect::from_center_size(pos2(middle, y + 72.0), vec2(220.0, 40.0)), Icon::Close, "Fermer cet écran", accent, false);
                return;
            }
            let low = scene.draw(ui, classic, style);
            // The kept home page can be looked through while the player still starts.
            let rooted = !classic && style == 2;
            let at = if rooted { low + 44.0 } else { (screen.bottom() - 52.0).max(low + 32.0) };
            let label = if preview.is_some() { "Fermer l’aperçu" } else { "Continuer sans attendre" };
            skip = foot(ui, Rect::from_center_size(pos2(middle, at), vec2(264.0, 46.0)), label, classic, style, accent);
        });
        if retry {
            self.state.lock().unwrap().status = "Démarrage…".into();
            let _ = self.commands.send(Command::Retry);
        }
        if skip { if let Some(splash) = &mut self.splash { splash.leaving = Some(Instant::now()); } }
        if alpha < 1.0 { ctx.request_repaint(); }
        else if failed.is_none() { ctx.request_repaint_after(Duration::from_millis(33)); }
    }

    /** The theme's ground: its colour or the wallpaper, then the mode's own light in the accent. */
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
        let accent = self.accent();
        if self.settings.classic {
            // Flat, as the phone's Classic is; only the "Bandeau" has its band of colour.
            if self.settings.splash == 0 {
                let band = Rect::from_min_size(screen.min, vec2(screen.width(), screen.height() * 0.55));
                let mut mesh = Mesh::default();
                for (corner, colour) in [(band.left_top(), accent.gamma_multiply(0.45)), (band.right_top(), accent.gamma_multiply(0.45)), (band.right_bottom(), Color32::TRANSPARENT), (band.left_bottom(), Color32::TRANSPARENT)] {
                    mesh.colored_vertex(corner, colour);
                }
                mesh.add_triangle(0, 1, 2);
                mesh.add_triangle(0, 2, 3);
                ui.painter().add(Shape::mesh(mesh));
            }
            return;
        }
        let time = ui.input(|i| i.time) as f32 * 0.25;
        let reach = screen.width().max(screen.height());
        let at = |x: f32, y: f32| screen.min + vec2(screen.width() * x, screen.height() * y);
        // The accent, and the same colour turned towards blue.
        let cool = Color32::from_rgb(accent.b(), accent.r() / 2, accent.g().max(accent.r()));
        glow(ui, at(0.2 + 0.05 * time.sin(), 0.15 + 0.06 * time.cos()), reach * 0.45, accent.gamma_multiply(0.26));
        glow(ui, at(0.84 - 0.05 * time.cos(), 0.88 - 0.06 * time.sin()), reach * 0.45, cool.gamma_multiply(0.24));
        glow(ui, at(0.9 + 0.03 * time.cos(), 0.08), reach * 0.28, accent.gamma_multiply(0.12));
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
