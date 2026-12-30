//! Covers: fetched off the screen's thread, shrunk to the size they are drawn at, kept while in use.

use eframe::egui;
use std::collections::HashMap;
use std::sync::mpsc::{channel, Sender};
use std::sync::{Arc, Mutex};

const SIDE: u32 = 160;
/** At 160 px a cover is 100 KB: about 20 MB at most. */
const KEPT: usize = 200;

type Done = Arc<Mutex<Vec<(String, egui::ColorImage)>>>;

pub struct Covers { ask: Sender<String>, done: Done, textures: HashMap<String, Option<egui::TextureHandle>>, tints: HashMap<String, egui::Color32> }

/** A picture's colour: the mean of its pixels. */
fn mean(picture: &egui::ColorImage) -> egui::Color32 {
    let n = picture.pixels.len().max(1) as u64;
    let sum = picture.pixels.iter().fold([0u64; 3], |s, p| [s[0] + p.r() as u64, s[1] + p.g() as u64, s[2] + p.b() as u64]);
    egui::Color32::from_rgb((sum[0] / n) as u8, (sum[1] / n) as u8, (sum[2] / n) as u8)
}

/** Where the covers are kept between runs. */
pub fn folder() -> std::path::PathBuf { crate::cdp::home().join("covers") }

/** Bytes and number of the covers kept. */
pub fn size() -> (u64, usize) {
    std::fs::read_dir(folder()).into_iter().flatten().flatten().filter_map(|f| f.metadata().ok()).fold((0, 0), |(bytes, files), m| (bytes + m.len(), files + 1))
}

/** A file name that stays the same from one version to the next. */
fn name(url: &str) -> String { format!("{:016x}", url.bytes().fold(0xcbf29ce484222325u64, |h, b| (h ^ b as u64).wrapping_mul(0x100000001b3))) }

/** Past 800 covers, the oldest half goes. */
fn prune() {
    let mut files: Vec<_> = std::fs::read_dir(folder()).into_iter().flatten().flatten()
        .filter_map(|f| Some((f.metadata().ok()?.modified().ok()?, f.path()))).collect();
    if files.len() <= 800 { return; }
    files.sort();
    for (_, path) in files.iter().take(files.len() - 400) { let _ = std::fs::remove_file(path); }
}

/** One for all the covers: a connection kept open saves a greeting per picture. */
fn agent() -> &'static ureq::Agent {
    static AGENT: std::sync::OnceLock<ureq::Agent> = std::sync::OnceLock::new();
    AGENT.get_or_init(|| ureq::AgentBuilder::new().max_idle_connections_per_host(6).build())
}

fn load(url: &str) -> Option<egui::ColorImage> {
    let kept = folder().join(name(url));
    if let Some(picture) = std::fs::read(&kept).ok().and_then(|b| shrink(&b)) { return Some(picture); }
    let mut bytes = Vec::new();
    std::io::Read::read_to_end(&mut std::io::Read::take(agent().get(url).timeout(std::time::Duration::from_secs(10)).call().ok()?.into_reader(), 4 << 20), &mut bytes).ok()?;
    let picture = shrink(&bytes)?;
    let _ = std::fs::create_dir_all(folder()).and_then(|_| std::fs::write(kept, &bytes));
    Some(picture)
}

fn shrink(bytes: &[u8]) -> Option<egui::ColorImage> {
    let small = image::load_from_memory(bytes).ok()?.thumbnail(SIDE, SIDE).to_rgba8();
    Some(egui::ColorImage::from_rgba_unmultiplied([small.width() as usize, small.height() as usize], small.as_raw()))
}

impl Covers {
    pub fn new(ctx: egui::Context) -> Covers {
        let (ask, asked) = channel::<String>();
        let (done, asked) = (Done::default(), Arc::new(Mutex::new(asked)));
        std::thread::spawn(prune);
        for _ in 0..6 {
            let (asked, done, ctx) = (asked.clone(), done.clone(), ctx.clone());
            std::thread::spawn(move || loop {
                let Ok(url) = asked.lock().unwrap().recv() else { return };
                if let Some(picture) = load(&url) {
                    done.lock().unwrap().push((url, picture));
                    ctx.request_repaint();
                }
            });
        }
        Covers { ask, done, textures: HashMap::new(), tints: HashMap::new() }
    }

    /** Gives the pictures' memory back; they are fetched again when drawn. */
    pub fn clear(&mut self) { self.textures.clear(); self.tints.clear(); }

    pub fn tint(&self, url: &str) -> Option<egui::Color32> { self.tints.get(url).copied() }

    /** The cover at [url] if it is here; asked for otherwise. */
    pub fn get(&mut self, ctx: &egui::Context, url: &str) -> Option<&egui::TextureHandle> {
        for (url, picture) in self.done.lock().unwrap().drain(..) {
            self.tints.insert(url.clone(), mean(&picture));
            let texture = ctx.load_texture(&url, picture, egui::TextureOptions::LINEAR);
            self.textures.insert(url, Some(texture));
        }
        if !url.is_empty() && !self.textures.contains_key(url) {
            if self.textures.len() >= KEPT { self.textures.clear(); }
            self.textures.insert(url.to_string(), None);
            let _ = self.ask.send(url.to_string());
        }
        self.textures.get(url)?.as_ref()
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn a_cover_keeps_its_file_name() {
        assert_eq!(super::name("a"), "af63dc4c8601ec8c");
        assert_ne!(super::name("a"), super::name("b"));
    }
}
