//! What the phone's two looks are made of: fonts, colours, icons and the pieces the screens share.
use std::sync::atomic::{AtomicU32, Ordering::Relaxed};

use eframe::egui::{self, Align2, pos2, vec2, Color32, FontData, FontFamily, FontId, Pos2, Rect, Sense, Shape, Stroke, Ui};
use std::sync::Arc;


pub fn bold(size: f32) -> FontId { FontId::new(size, FontFamily::Name("bold".into())) }
pub fn plain(size: f32) -> FontId { FontId::new(size, FontFamily::Proportional) }

/** The phone's typefaces in their two weights (Inter for Immersive, Manrope for Classic), Windows' own for missing signs. */
pub fn fonts(ctx: &egui::Context, classic: bool, choice: usize) {
    let classic = match choice { 1 => false, 2 => true, _ => classic };
    let mut fonts = egui::FontDefinitions::default();
    let (body, heavy): (&'static [u8], &'static [u8]) = if classic {
        (include_bytes!("../assets/Manrope-Regular.ttf"), include_bytes!("../assets/Manrope-Bold.ttf"))
    } else {
        (include_bytes!("../assets/Inter-Regular.ttf"), include_bytes!("../assets/Inter-Bold.ttf"))
    };
    // "System": Segoe UI, when Windows has it.
    let system = |name: &str| (choice == 3).then(|| std::fs::read(format!("C:/Windows/Fonts/{name}")).ok()).flatten().map(FontData::from_owned);
    fonts.font_data.insert("body".into(), Arc::new(system("segoeui.ttf").unwrap_or_else(|| FontData::from_static(body))));
    fonts.font_data.insert("heavy".into(), Arc::new(system("segoeuib.ttf").unwrap_or_else(|| FontData::from_static(heavy))));
    for family in fonts.families.values_mut() { family.insert(0, "body".into()); }
    let mut titles = fonts.families[&FontFamily::Proportional].clone();
    titles.insert(0, "heavy".into());
    if let Ok(bytes) = std::fs::read("C:/Windows/Fonts/seguisym.ttf") {
        fonts.font_data.insert("symbols".into(), Arc::new(FontData::from_owned(bytes)));
        titles.push("symbols".into());
        for family in fonts.families.values_mut() { family.push("symbols".into()); }
    }
    fonts.families.insert(FontFamily::Name("bold".into()), titles);
    ctx.set_fonts(fonts);
}

/** The look chosen in the settings, read wherever something is drawn: text, faded text, cards, button shape. */
static STYLE: [AtomicU32; 4] = [AtomicU32::new(0xFFFFFF), AtomicU32::new(0xAAAAAA), AtomicU32::new(0x1C1C1E), AtomicU32::new(0)];

pub fn rgb(v: u32) -> Color32 { Color32::from_rgb((v >> 16) as u8, (v >> 8) as u8, v as u8) }
pub fn ink() -> Color32 { rgb(STYLE[0].load(Relaxed)) }
pub fn faded() -> Color32 { rgb(STYLE[1].load(Relaxed)) }
pub fn raised() -> Color32 { rgb(STYLE[2].load(Relaxed)) }
pub fn set_style(ink: u32, faded: u32, raised: u32, shape: usize) {
    for (slot, v) in STYLE.iter().zip([ink, faded, raised, shape as u32]) { slot.store(v, Relaxed); }
}

/** A corner of [full] (the round shape), cut down by the rounded and square shapes. */
pub fn corner(full: f32) -> f32 {
    match STYLE[3].load(Relaxed) { 1 => full.min(10.0), 2 => full.min(3.0), _ => full }
}

#[derive(Clone, Copy, PartialEq)]
pub enum Icon { Home, Library, Search, Settings, Play, Pause, Previous, Next, Shuffle, Repeat, Heart, HeartFull, Queue, Lyrics, Note, Down, Rewind, Forward, Volume, VolumeLow, Devices, Shrink, Bell, Palette, Person, Disk, Gauge, Sliders, Backup, Keyboard, Info, Stats, Chevron, Left, Close, Link, Edit, Plus, Grid, Back, Star, StarFull, Sort }

/** Drawn in a square of side [s] centred on [c]. */
pub fn draw(ui: &Ui, icon: Icon, c: Pos2, s: f32, color: Color32) {
    let p = ui.painter();
    let at = |x: f32, y: f32| pos2(c.x + (x - 12.0) * s / 24.0, c.y + (y - 12.0) * s / 24.0);
    let poly = |points: &[(f32, f32)]| { p.add(Shape::convex_polygon(points.iter().map(|&(x, y)| at(x, y)).collect(), color, Stroke::NONE)); };
    let line = |points: &[(f32, f32)]| { p.add(Shape::line(points.iter().map(|&(x, y)| at(x, y)).collect(), Stroke::new(s / 12.0, color))); };
    let block = |x: f32, y: f32, w: f32, h: f32| { p.rect_filled(Rect::from_min_max(at(x, y), at(x + w, y + h)), s / 24.0, color); };
    match icon {
        Icon::Home => { poly(&[(2.5, 11.5), (12.0, 3.0), (21.5, 11.5)]); block(5.0, 11.0, 5.0, 9.0); block(14.0, 11.0, 5.0, 9.0); block(9.0, 11.0, 6.0, 3.0); }
        Icon::Library => { block(3.0, 4.0, 2.5, 16.0); block(8.0, 4.0, 2.5, 16.0); poly(&[(13.0, 4.5), (15.5, 4.0), (21.0, 19.5), (18.5, 20.0)]); }
        Icon::Search => { p.circle_stroke(at(10.5, 10.5), s * 6.0 / 24.0, Stroke::new(s / 10.0, color)); line(&[(15.0, 15.0), (21.0, 21.0)]); }
        Icon::Settings => {
            p.circle_stroke(at(12.0, 12.0), s * 5.5 / 24.0, Stroke::new(s / 8.0, color));
            for i in 0..8 {
                let a = i as f32 * std::f32::consts::FRAC_PI_4;
                line(&[(12.0 + 7.0 * a.cos(), 12.0 + 7.0 * a.sin()), (12.0 + 10.0 * a.cos(), 12.0 + 10.0 * a.sin())]);
            }
        }
        Icon::Play => poly(&[(7.0, 4.0), (20.0, 12.0), (7.0, 20.0)]),
        Icon::Pause => { block(6.0, 4.5, 4.0, 15.0); block(14.0, 4.5, 4.0, 15.0); }
        Icon::Previous => { block(5.0, 5.0, 2.5, 14.0); poly(&[(19.0, 5.0), (19.0, 19.0), (9.0, 12.0)]); }
        Icon::Next => { block(16.5, 5.0, 2.5, 14.0); poly(&[(5.0, 5.0), (15.0, 12.0), (5.0, 19.0)]); }
        Icon::Shuffle => {
            line(&[(3.0, 6.0), (7.0, 6.0), (16.0, 18.0), (20.0, 18.0)]); line(&[(3.0, 18.0), (7.0, 18.0), (16.0, 6.0), (20.0, 6.0)]);
            line(&[(18.0, 3.5), (21.0, 6.0), (18.0, 8.5)]); line(&[(18.0, 15.5), (21.0, 18.0), (18.0, 20.5)]);
        }
        Icon::Heart | Icon::HeartFull => {
            // Two bumps and a point. Large and filled, the heart curve; small, a dozen points: the curve's
            // sharp dip leaves a spur on a thin outline.
            let shape: Vec<(f32, f32)> = if icon == Icon::HeartFull && s > 40.0 {
                (0..48).map(|i| {
                    let a = i as f32 * std::f32::consts::TAU / 48.0;
                    let x = 16.0 * a.sin().powi(3);
                    let y = 13.0 * a.cos() - 5.0 * (2.0 * a).cos() - 2.0 * (3.0 * a).cos() - (4.0 * a).cos();
                    (12.0 + 0.56 * x, 11.0 - 0.56 * y)
                }).collect()
            } else {
                vec![(12.0, 20.0), (4.5, 13.0), (3.0, 9.5), (4.0, 6.0), (7.5, 4.5), (10.5, 5.5), (12.0, 8.0), (13.5, 5.5), (16.5, 4.5), (20.0, 6.0), (21.0, 9.5), (19.5, 13.0)]
            };
            if icon == Icon::HeartFull {
                // One mesh from the middle: separate triangles showed their seams.
                let mut mesh = egui::Mesh::default();
                mesh.colored_vertex(at(12.0, 11.0), color);
                for &(x, y) in &shape { mesh.colored_vertex(at(x, y), color); }
                let n = shape.len() as u32;
                for i in 0..n { mesh.add_triangle(0, 1 + i, 1 + (i + 1) % n); }
                p.add(mesh);
                p.add(Shape::closed_line(shape.iter().map(|&(x, y)| at(x, y)).collect(), Stroke::new(1.0_f32, color)));
            } else {
                p.add(Shape::closed_line(shape.iter().map(|&(x, y)| at(x, y)).collect(), Stroke::new(s / 12.0, color)));
            }
        }
        Icon::Star | Icon::StarFull => {
            let points: Vec<egui::Pos2> = (0..10).map(|i| {
                let a = i as f32 * std::f32::consts::PI / 5.0;
                let r = if i % 2 == 0 { 10.0 } else { 4.4 };
                at(12.0 + r * a.sin(), 12.5 - r * a.cos())
            }).collect();
            if icon == Icon::StarFull {
                // Fanned from the middle, which sees every point.
                let mut mesh = egui::Mesh::default();
                mesh.colored_vertex(at(12.0, 12.5), color);
                for &point in &points { mesh.colored_vertex(point, color); }
                for i in 0..10u32 { mesh.add_triangle(0, 1 + i, 1 + (i + 1) % 10); }
                p.add(mesh);
                p.add(Shape::closed_line(points, Stroke::new(1.0_f32, color)));
            } else {
                p.add(Shape::closed_line(points, Stroke::new(s / 14.0, color)));
            }
        }
        Icon::Sort => {
            line(&[(8.0, 19.0), (8.0, 5.0)]); line(&[(4.0, 9.0), (8.0, 5.0), (12.0, 9.0)]);
            line(&[(16.0, 5.0), (16.0, 19.0)]); line(&[(12.0, 15.0), (16.0, 19.0), (20.0, 15.0)]);
        }
        Icon::Queue => { block(3.0, 5.0, 18.0, 2.0); block(3.0, 11.0, 11.0, 2.0); block(3.0, 17.0, 11.0, 2.0); poly(&[(16.0, 12.0), (22.0, 16.0), (16.0, 20.0)]); }
        Icon::Lyrics => {
            line(&[(4.0, 4.0), (20.0, 4.0), (20.0, 16.0), (10.0, 16.0), (5.0, 20.0), (5.0, 16.0), (4.0, 16.0), (4.0, 4.0)]);
            line(&[(8.0, 8.5), (16.0, 8.5)]); line(&[(8.0, 12.0), (13.0, 12.0)]);
        }
        Icon::Note => { p.circle_filled(at(9.0, 17.0), s * 3.4 / 24.0, color); line(&[(12.0, 17.0), (12.0, 4.0), (18.0, 6.0)]); }
        Icon::Down => line(&[(5.0, 9.0), (12.0, 16.0), (19.0, 9.0)]),
        Icon::Rewind => { poly(&[(12.0, 5.0), (12.0, 19.0), (1.0, 12.0)]); poly(&[(23.0, 5.0), (23.0, 19.0), (12.0, 12.0)]); }
        Icon::Forward => { poly(&[(1.0, 5.0), (12.0, 12.0), (1.0, 19.0)]); poly(&[(12.0, 5.0), (23.0, 12.0), (12.0, 19.0)]); }
        Icon::Volume | Icon::VolumeLow => {
            block(3.0, 9.0, 4.0, 6.0); poly(&[(6.0, 9.0), (12.0, 4.0), (12.0, 20.0), (6.0, 15.0)]);
            line(&[(15.0, 9.0), (17.0, 12.0), (15.0, 15.0)]);
            if icon == Icon::Volume { line(&[(18.0, 5.5), (21.5, 12.0), (18.0, 18.5)]); }
        }
        Icon::Devices => { line(&[(3.0, 8.0), (3.0, 5.0), (21.0, 5.0), (21.0, 19.0), (14.0, 19.0)]); line(&[(3.0, 12.0), (7.0, 13.5), (9.5, 16.0), (11.0, 19.0)]); line(&[(3.0, 16.0), (5.5, 17.0), (7.0, 19.0)]); }
        Icon::Shrink => { line(&[(3.0, 5.0), (21.0, 5.0), (21.0, 19.0), (3.0, 19.0), (3.0, 5.0)]); block(12.0, 11.0, 7.0, 6.0); }
        Icon::Chevron => line(&[(9.0, 5.0), (16.0, 12.0), (9.0, 19.0)]),
        Icon::Left => { line(&[(20.0, 12.0), (5.0, 12.0)]); line(&[(11.0, 6.0), (5.0, 12.0), (11.0, 18.0)]); }
        Icon::Palette => { line(&[(12.0, 3.0), (18.0, 5.0), (21.0, 11.0), (19.0, 15.0), (14.0, 15.0), (13.0, 18.0), (14.0, 20.0), (9.0, 20.0), (4.0, 16.0), (3.0, 11.0), (6.0, 5.0), (12.0, 3.0)]); block(6.5, 9.0, 3.0, 3.0); block(11.0, 6.5, 3.0, 3.0); block(15.5, 9.0, 3.0, 3.0); }
        Icon::Person => { block(9.0, 4.0, 6.0, 6.5); poly(&[(5.0, 20.0), (7.0, 14.0), (12.0, 13.0), (17.0, 14.0), (19.0, 20.0)]); }
        Icon::Disk => { line(&[(4.0, 5.0), (20.0, 5.0), (20.0, 19.0), (4.0, 19.0), (4.0, 5.0)]); line(&[(4.0, 13.0), (20.0, 13.0)]); block(15.0, 15.0, 2.5, 2.0); }
        Icon::Gauge => { line(&[(4.0, 18.0), (3.0, 13.0), (6.0, 7.0), (12.0, 5.0), (18.0, 7.0), (21.0, 13.0), (20.0, 18.0)]); line(&[(12.0, 15.0), (17.0, 9.0)]); block(10.5, 13.5, 3.0, 3.0); }
        Icon::Sliders => { line(&[(4.0, 7.0), (20.0, 7.0)]); line(&[(4.0, 12.0), (20.0, 12.0)]); line(&[(4.0, 17.0), (20.0, 17.0)]); block(14.0, 5.0, 3.0, 4.0); block(7.0, 10.0, 3.0, 4.0); block(12.0, 15.0, 3.0, 4.0); }
        Icon::Backup => { line(&[(7.0, 18.0), (4.0, 15.0), (5.0, 11.0), (8.0, 10.0), (10.0, 6.0), (15.0, 6.0), (17.0, 10.0), (20.0, 12.0), (19.0, 17.0), (16.0, 18.0)]); line(&[(12.0, 20.0), (12.0, 12.0)]); line(&[(9.0, 15.0), (12.0, 12.0), (15.0, 15.0)]); }
        Icon::Keyboard => { line(&[(3.0, 6.0), (21.0, 6.0), (21.0, 18.0), (3.0, 18.0), (3.0, 6.0)]); for x in [6.0, 10.0, 14.0] { block(x, 9.0, 2.0, 2.0); } block(17.0, 9.0, 1.5, 2.0); line(&[(8.0, 15.0), (16.0, 15.0)]); }
        Icon::Info => { line(&[(12.0, 3.0), (18.0, 5.5), (21.0, 12.0), (18.0, 18.5), (12.0, 21.0), (6.0, 18.5), (3.0, 12.0), (6.0, 5.5), (12.0, 3.0)]); line(&[(12.0, 11.0), (12.0, 16.5)]); block(11.0, 7.0, 2.0, 2.0); }
        Icon::Stats => { block(4.0, 12.0, 4.0, 8.0); block(10.0, 5.0, 4.0, 15.0); block(16.0, 9.0, 4.0, 11.0); }
        Icon::Back => line(&[(15.0, 5.0), (8.0, 12.0), (15.0, 19.0)]),
        Icon::Plus => { line(&[(12.0, 5.0), (12.0, 19.0)]); line(&[(5.0, 12.0), (19.0, 12.0)]); }
        Icon::Grid => { block(4.0, 4.0, 7.0, 7.0); block(13.0, 4.0, 7.0, 7.0); block(4.0, 13.0, 7.0, 7.0); block(13.0, 13.0, 7.0, 7.0); }
        Icon::Close => { line(&[(6.0, 6.0), (18.0, 18.0)]); line(&[(18.0, 6.0), (6.0, 18.0)]); }
        Icon::Link => { line(&[(10.0, 14.0), (14.0, 10.0)]); line(&[(11.0, 7.0), (15.0, 4.0), (20.0, 9.0), (17.0, 13.0)]); line(&[(13.0, 17.0), (9.0, 20.0), (4.0, 15.0), (7.0, 11.0)]); }
        Icon::Edit => { line(&[(4.0, 20.0), (5.0, 15.0), (16.0, 4.0), (20.0, 8.0), (9.0, 19.0), (4.0, 20.0)]); line(&[(14.0, 6.0), (18.0, 10.0)]); }
        Icon::Bell => { line(&[(5.0, 17.0), (7.0, 15.0), (7.0, 10.0), (9.0, 6.0), (12.0, 5.0), (15.0, 6.0), (17.0, 10.0), (17.0, 15.0), (19.0, 17.0), (5.0, 17.0)]); line(&[(10.0, 20.0), (14.0, 20.0)]); }
        Icon::Repeat => {
            line(&[(4.0, 12.0), (4.0, 7.0), (19.0, 7.0)]); line(&[(16.0, 3.5), (20.0, 7.0), (16.0, 10.5)]);
            line(&[(20.0, 12.0), (20.0, 17.0), (5.0, 17.0)]); line(&[(8.0, 13.5), (4.0, 17.0), (8.0, 20.5)]);
        }
    }
}

/** A clickable icon centred in [spot]. */
pub fn button_at(ui: &mut Ui, spot: Rect, icon: Icon, size: f32, color: Color32) -> bool {
    let response = ui.interact(spot, ui.id().with((spot.left() as i32, spot.top() as i32, icon as u8)), Sense::click());
    let shown = if response.is_pointer_button_down_on() { size * 0.9 } else { size };
    draw(ui, icon, spot.center(), shown, color);
    response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked()
}

/** The same, laid out where the line is. */
pub fn button(ui: &mut Ui, icon: Icon, size: f32, color: Color32) -> bool {
    let (rect, _) = ui.allocate_exact_size(vec2(size + 18.0, size + 18.0), Sense::hover());
    button_at(ui, rect, icon, size, color)
}

/** The wide "Play" and "Shuffle" of a playlist: a raised rectangle, its icon and word in the accent. */
pub fn wide_button(ui: &mut Ui, spot: Rect, icon: Icon, label: &str, accent: Color32, lit: bool) -> bool {
    let response = ui.interact(spot, ui.id().with(label), Sense::click());
    // Lit: filled with the accent, its words in black.
    let back = if lit { accent } else if response.hovered() { Color32::from_rgb(48, 48, 52) } else { raised() };
    let accent = if lit { Color32::BLACK } else { accent };
    ui.painter().rect_filled(spot, corner(23.0), back);
    let words = ui.painter().layout_no_wrap(label.to_string(), bold(15.0), accent);
    let left = spot.center().x - (words.size().x + 24.0) / 2.0;
    draw(ui, icon, pos2(left + 8.0, spot.center().y), 16.0, accent);
    ui.painter().galley(pos2(left + 24.0, spot.center().y - words.size().y / 2.0), words, accent);
    response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked()
}

/** One line, cut with "…" at [width]. */
pub fn line(ui: &Ui, at: Pos2, width: f32, text: &str, font: FontId, color: Color32) {
    let mut job = egui::text::LayoutJob::simple_singleline(text.to_string(), font, color);
    job.wrap = egui::text::TextWrapping::truncate_at_width(width);
    let galley = ui.fonts(|f| f.layout_job(job));
    ui.painter().galley(at, galley, color);
}

/** At most two lines, cut with "…". */
pub fn lines(ui: &Ui, at: Pos2, width: f32, text: &str, font: FontId, color: Color32) {
    let mut job = egui::text::LayoutJob::simple(text.to_string(), font, color, width);
    job.wrap.max_rows = 2;
    let galley = ui.fonts(|f| f.layout_job(job));
    ui.painter().galley(at, galley, color);
}

/** A rounded choice, filled with [accent] when chosen. */
pub fn chip(ui: &mut Ui, label: &str, on: bool, accent: Color32) -> bool {
    let words = ui.painter().layout_no_wrap(label.to_string(), plain(14.0), if on { Color32::BLACK } else { ink() });
    let (space, response) = ui.allocate_exact_size(vec2(words.size().x + 34.0, 36.0), Sense::click());
    let fill = if on { accent } else if response.hovered() { Color32::from_rgb(56, 56, 62) } else { Color32::from_rgb(36, 36, 40) };
    ui.painter().rect_filled(space, corner(18.0), fill);
    ui.painter().galley(space.center() - words.size() / 2.0, words, ink());
    response.on_hover_cursor(egui::CursorIcon::PointingHand).clicked()
}

/** Choices that exclude one another, side by side in one pill. The one clicked, if any. */
pub fn segmented(ui: &mut Ui, labels: &[&str], on: usize, accent: Color32) -> Option<usize> {
    let each = (ui.available_width() / labels.len() as f32).min(170.0);
    let (space, _) = ui.allocate_exact_size(vec2(each * labels.len() as f32, 42.0), Sense::hover());
    ui.painter().rect_filled(space, corner(21.0), raised());
    let mut chosen = None;
    for (i, label) in labels.iter().enumerate() {
        let cell = Rect::from_min_size(pos2(space.left() + each * i as f32, space.top()), vec2(each, 42.0));
        let response = ui.interact(cell, ui.id().with(("segment", *label)), Sense::click()).on_hover_cursor(egui::CursorIcon::PointingHand);
        if i == on { ui.painter().rect_filled(cell.shrink(4.0), corner(17.0), accent); }
        ui.painter().text(cell.center(), Align2::CENTER_CENTER, *label, plain(14.0), if i == on { Color32::BLACK } else { ink() });
        if response.clicked() { chosen = Some(i); }
    }
    chosen
}

/** A round button holding an icon, with its name on hover. */
pub fn round(ui: &mut Ui, icon: Icon, name: &str, color: Color32) -> bool {
    let (space, response) = ui.allocate_exact_size(vec2(44.0, 44.0), Sense::click());
    ui.painter().rect_filled(space, corner(22.0), if response.hovered() { Color32::from_rgb(58, 58, 64) } else { Color32::from_rgba_unmultiplied(40, 40, 46, 220) });
    draw(ui, icon, space.center(), 20.0, color);
    response.on_hover_text(name).on_hover_cursor(egui::CursorIcon::PointingHand).clicked()
}
