//! What the phone's two looks are made of: fonts, colours, icons and the pieces the screens share.

use eframe::egui::{self, pos2, vec2, Color32, FontData, FontFamily, FontId, Pos2, Rect, Response, Sense, Shape, Stroke, Ui};
use std::sync::Arc;

pub const TEXT: Color32 = Color32::WHITE;
pub const MUTED: Color32 = Color32::from_rgb(179, 179, 179);

pub fn bold(size: f32) -> FontId { FontId::new(size, FontFamily::Name("bold".into())) }
pub fn plain(size: f32) -> FontId { FontId::new(size, FontFamily::Proportional) }

/** The phone's typefaces (Inter for Immersive, Manrope for Classic), Windows' own for bold and missing signs. */
pub fn fonts(ctx: &egui::Context, classic: bool) {
    let mut fonts = egui::FontDefinitions::default();
    let body: &'static [u8] = if classic { include_bytes!("../../base/app/src/main/res/font/app_sans.ttf") } else { include_bytes!("../../base/app/src/main/res/font/inter.ttf") };
    fonts.font_data.insert("body".into(), Arc::new(FontData::from_static(body)));
    for family in fonts.families.values_mut() { family.insert(0, "body".into()); }
    let mut heavy = fonts.families[&FontFamily::Proportional].clone();
    for (name, file) in [("bold", "segoeuib.ttf"), ("symbols", "seguisym.ttf")] {
        let Ok(bytes) = std::fs::read(format!("C:/Windows/Fonts/{file}")) else { continue };
        fonts.font_data.insert(name.into(), Arc::new(FontData::from_owned(bytes)));
        if name == "bold" { heavy.insert(0, name.into()); } else {
            heavy.push(name.into());
            for family in fonts.families.values_mut() { family.push(name.into()); }
        }
    }
    fonts.families.insert(FontFamily::Name("bold".into()), heavy);
    ctx.set_fonts(fonts);
}

#[derive(Clone, Copy, PartialEq)]
pub enum Icon { Home, Library, Search, Settings, Play, Pause, Previous, Next, Shuffle, Repeat, Heart, HeartFull, Queue, Lyrics }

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
            // Two bumps and a point, traced once: filled or outlined.
            let shape: [(f32, f32); 12] = [(12.0, 20.0), (4.5, 13.0), (3.0, 9.5), (4.0, 6.0), (7.5, 4.5), (10.5, 5.5), (12.0, 8.0), (13.5, 5.5), (16.5, 4.5), (20.0, 6.0), (21.0, 9.5), (19.5, 13.0)];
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
        Icon::Queue => { block(3.0, 5.0, 18.0, 2.0); block(3.0, 11.0, 11.0, 2.0); block(3.0, 17.0, 11.0, 2.0); poly(&[(16.0, 12.0), (22.0, 16.0), (16.0, 20.0)]); }
        Icon::Lyrics => {
            line(&[(4.0, 4.0), (20.0, 4.0), (20.0, 16.0), (10.0, 16.0), (5.0, 20.0), (5.0, 16.0), (4.0, 16.0), (4.0, 4.0)]);
            line(&[(8.0, 8.5), (16.0, 8.5)]); line(&[(8.0, 12.0), (13.0, 12.0)]);
        }
        Icon::Repeat => {
            line(&[(4.0, 12.0), (4.0, 7.0), (19.0, 7.0)]); line(&[(16.0, 3.5), (20.0, 7.0), (16.0, 10.5)]);
            line(&[(20.0, 12.0), (20.0, 17.0), (5.0, 17.0)]); line(&[(8.0, 13.5), (4.0, 17.0), (8.0, 20.5)]);
        }
    }
}

/** A round, clickable icon; [on] adds the dot under it, as the players mark shuffle and repeat. */
pub fn button(ui: &mut Ui, icon: Icon, size: f32, color: Color32, on: bool) -> Response {
    let (rect, response) = ui.allocate_exact_size(vec2(size + 16.0, size + 16.0), Sense::click());
    if response.hovered() { ui.painter().circle_filled(rect.center(), rect.width() / 2.0, Color32::from_white_alpha(18)); }
    draw(ui, icon, rect.center(), size, color);
    if on { ui.painter().circle_filled(pos2(rect.center().x, rect.bottom() - 3.0), 2.0, color); }
    response.on_hover_cursor(egui::CursorIcon::PointingHand)
}

/** One line, cut with "…" at [width]. */
pub fn line(ui: &Ui, at: Pos2, width: f32, text: &str, font: FontId, color: Color32) {
    let mut job = egui::text::LayoutJob::simple_singleline(text.to_string(), font, color);
    job.wrap = egui::text::TextWrapping::truncate_at_width(width);
    let galley = ui.fonts(|f| f.layout_job(job));
    ui.painter().galley(at, galley, color);
}

/** A rounded choice, filled with the accent when chosen. */
pub fn chip(ui: &mut Ui, label: &str, on: bool, accent: Color32) -> bool {
    let (fill, text) = if on { (accent, Color32::BLACK) } else { (Color32::from_rgb(42, 42, 46), TEXT) };
    ui.add(egui::Button::new(egui::RichText::new(label).font(plain(14.0)).color(text)).fill(fill).corner_radius(18.0).min_size(vec2(0.0, 34.0)))
        .on_hover_cursor(egui::CursorIcon::PointingHand).clicked()
}
