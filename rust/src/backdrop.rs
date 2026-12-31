//! The full player's page, as the phone's Immersive player draws it (ui/look/MeshGradient.kt and
//! ImmersivePlayer.kt): four soft lights in the cover's colours, the cover again upside down and blurred
//! over them, and a shade. Painted once a song, small: stretched over the window it stays smooth.

use image::RgbaImage;

pub const WIDE: usize = 160;
pub const HIGH: usize = 90;

/** Hue in degrees, saturation and lightness from 0 to 1. */
fn hsl([r, g, b]: [f32; 3]) -> [f32; 3] {
    let (max, min) = (r.max(g).max(b), r.min(g).min(b));
    let (l, d) = ((max + min) / 2.0, max - min);
    if d < 1e-4 { return [0.0, 0.0, l]; }
    let s = d / (1.0 - (2.0 * l - 1.0).abs()).max(1e-4);
    let h = if max == r { ((g - b) / d).rem_euclid(6.0) } else if max == g { (b - r) / d + 2.0 } else { (r - g) / d + 4.0 };
    [h * 60.0, s.min(1.0), l]
}

fn rgb([h, s, l]: [f32; 3]) -> [f32; 3] {
    let c = (1.0 - (2.0 * l - 1.0).abs()) * s;
    let h = h.rem_euclid(360.0) / 60.0;
    let x = c * (1.0 - (h % 2.0 - 1.0).abs());
    let (r, g, b) = match h as u32 { 0 => (c, x, 0.0), 1 => (x, c, 0.0), 2 => (0.0, c, x), 3 => (0.0, x, c), 4 => (x, 0.0, c), _ => (c, 0.0, x) };
    let m = l - c / 2.0;
    [r + m, g + m, b + m]
}

/** Four colours of the cover that differ from one another, the lively and the frequent first. */
pub fn colours(cover: &RgbaImage) -> [[f32; 3]; 4] {
    let mut buckets = std::collections::HashMap::<[u8; 3], ([f32; 3], f32)>::new();
    for p in cover.pixels() {
        let b = buckets.entry([p[0] >> 5, p[1] >> 5, p[2] >> 5]).or_insert(([0.0; 3], 0.0));
        for i in 0..3 { b.0[i] += p[i] as f32 / 255.0; }
        b.1 += 1.0;
    }
    let mut all: Vec<([f32; 3], f32)> = buckets.into_values().map(|(sum, n)| (sum.map(|v| v / n), n)).collect();
    all.sort_by(|a, b| {
        let score = |c: &([f32; 3], f32)| c.1 * (0.3 + 2.2 * hsl(c.0)[1]);
        score(b).total_cmp(&score(a)).then_with(|| a.0[0].total_cmp(&b.0[0]))
    });
    let mut kept: Vec<[f32; 3]> = Vec::new();
    for (colour, _) in all {
        let a = hsl(colour);
        let close = kept.iter().any(|k| {
            let b = hsl(*k);
            let gap = (a[0] - b[0]).abs();
            gap.min(360.0 - gap) < 15.0 && (a[2] - b[2]).abs() < 0.12
        });
        if !close { kept.push(colour); }
        if kept.len() == 4 { break; }
    }
    if kept.is_empty() { kept.push([0.23, 0.11, 0.44]); }
    // Too few: fanned out in hue and lightness from what there is.
    let own = kept.len();
    for step in 1..=4 - own.min(4) {
        let [h, s, l] = hsl(kept[(step - 1) % own]);
        kept.push(rgb([h + 24.0 * step as f32, s, (l + 0.12 * step as f32).clamp(0.2, 0.7)]));
    }
    [kept[0], kept[1], kept[2], kept[3]]
}

/** A light's colour: saturated and neither too dark nor too pale. */
fn tuned(c: [f32; 3]) -> [f32; 3] {
    let [h, s, l] = hsl(c);
    let least = if s >= 0.06 { 0.42 } else { s };
    rgb([h, (s * 1.65).clamp(least, 1.0), l.clamp(0.32, 0.58)])
}

/** The page under the lights: the first colour, deep. */
fn dimmed(c: [f32; 3]) -> [f32; 3] {
    let [h, s, _] = hsl(c);
    rgb([h, (s * 1.45).min(0.92), 0.22])
}

fn mix(a: [f32; 3], b: [f32; 3], t: f32) -> [f32; 3] { [0, 1, 2].map(|i| a[i] + (b[i] - a[i]) * t) }

/** The value of a gradient given by its stops, at [t] from 0 to 1. */
fn stops(at: &[(f32, f32)], t: f32) -> f32 {
    at.windows(2).find(|w| t <= w[1].0).map_or(at[at.len() - 1].1, |w| w[0].1 + (w[1].1 - w[0].1) * ((t - w[0].0) / (w[1].0 - w[0].0)).clamp(0.0, 1.0))
}

/** The [WIDE] × [HIGH] page for a cover, row after row, as RGBA. */
pub fn paint(cover: &RgbaImage) -> Vec<u8> {
    let lights = colours(cover);
    let base = dimmed(tuned(lights[0]));
    let small = image::imageops::resize(cover, 48, 48, image::imageops::FilterType::Triangle);
    let blurred = image::imageops::blur(&small, 5.0);
    let anchors = [(0.20, 0.25), (0.80, 0.20), (0.75, 0.80), (0.25, 0.75)];
    let (w, h) = (WIDE as f32, HIGH as f32);
    let mut out = Vec::with_capacity(WIDE * HIGH * 4);
    for y in 0..HIGH {
        for x in 0..WIDE {
            let (fx, fy) = ((x as f32 + 0.5) / w, (y as f32 + 0.5) / h);
            // The lights are drawn a third larger than the page, so their edges never show.
            let (px, py) = (((fx - 0.5) / 1.3 + 0.5) * w, ((fy - 0.5) / 1.3 + 0.5) * h);
            let mut c = base;
            for (light, (ax, ay)) in lights.iter().zip(anchors) {
                let away = ((px - ax * w).powi(2) + (py - ay * h).powi(2)).sqrt() / (w * 0.68);
                if away < 1.0 { c = mix(c, tuned(*light), 0.94 * (1.0 - away)); }
            }
            c = mix(c, [0.0; 3], 0.04 + 0.18 * fy);
            // The cover, upside down and larger than the page.
            let u = ((fx - 0.5) / 1.35 + 0.5).clamp(0.0, 1.0);
            let v = (0.5 - (fy - 0.5) * (h / w) / 1.35).clamp(0.0, 1.0);
            let (sx, sy) = (u * 47.0, v * 47.0);
            let (x0, y0) = (sx as u32, sy as u32);
            let at = |x: u32, y: u32| { let p = blurred.get_pixel(x.min(47), y.min(47)); [p[0], p[1], p[2]].map(|v| v as f32 / 255.0) };
            let art = mix(mix(at(x0, y0), at(x0 + 1, y0), sx.fract()), mix(at(x0, y0 + 1), at(x0 + 1, y0 + 1), sx.fract()), sy.fract());
            c = mix(c, art, 0.44);
            c = mix(c, [0.0; 3], stops(&[(0.0, 0.0), (0.42, 0.14), (0.72, 0.22), (1.0, 0.16)], fy));
            out.extend([(c[0] * 255.0) as u8, (c[1] * 255.0) as u8, (c[2] * 255.0) as u8, 255]);
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_page_takes_the_cover_colours() {
        let red = RgbaImage::from_pixel(64, 64, image::Rgba([200, 30, 30, 255]));
        let page = paint(&red);
        assert_eq!(page.len(), WIDE * HIGH * 4);
        let middle = &page[(HIGH / 2 * WIDE + WIDE / 2) * 4..][..3];
        assert!(middle[0] > middle[1] + 40 && middle[0] > middle[2] + 20, "{middle:?}");
        // One colour only still gives four lights.
        assert_ne!(colours(&red)[0], colours(&red)[3]);
    }

    #[test]
    fn colours_come_back_from_hue_saturation_and_lightness() {
        let c = [0.8, 0.2, 0.4];
        let back = rgb(hsl(c));
        assert!((0..3).all(|i| (back[i] - c[i]).abs() < 0.01), "{back:?}");
    }
}
