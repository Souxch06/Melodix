//! Covers: fetched off the screen's thread, shrunk to the size they are drawn at, kept while in use.

use eframe::egui;
use std::collections::HashMap;
use std::sync::mpsc::{sync_channel, Receiver, SyncSender, TryRecvError, TrySendError};
use std::sync::{Arc, Mutex};

const SIDE: u32 = 220;
/** Drawn larger than this, a cover is fetched and kept at [BIG_SIDE]. */
pub const SMALL: f32 = 240.0;
const BIG_SIDE: u32 = 640;
const BIG: &str = "big:";
const BACK: &str = "back:";
const WIDE: &str = "wide:";

/** Under which name [url] is asked for to fill the window's width. */
pub fn banner(url: &str) -> String { if url.is_empty() { String::new() } else { format!("{WIDE}{url}") } }

/** Under which name the player's page for [url] is asked for (see backdrop.rs). */
pub fn backdrop(url: &str) -> String { if url.is_empty() { String::new() } else { format!("{BACK}{url}") } }

/** Spotify's own address of the 640 px picture, from that of a smaller one. */
pub fn large(url: &str) -> String { url.replace("ab67616d00001e02", "ab67616d0000b273").replace("ab67616d00004851", "ab67616d0000b273") }

/** Under which name the large version of [url] is asked for. */
pub fn big(url: &str) -> String { if url.is_empty() { String::new() } else { format!("{BIG}{}", large(url)) } }
/** At 160 px a cover is 100 KB: about 20 MB at most. */
const KEPT: usize = 200;
/** Keep decoded CPU/GPU texture payloads below roughly 80 MiB. */
const MAX_PIXELS: usize = 20 * 1024 * 1024;

type Done = Arc<Mutex<Receiver<(String, Option<egui::ColorImage>, Option<egui::Color32>)>>>;

pub struct Covers { ask: Vec<SyncSender<String>>, next_worker: usize, done: Done, textures: HashMap<String, (u64, Option<egui::TextureHandle>)>, tints: HashMap<String, egui::Color32>, failed: HashMap<String, std::time::Instant>, cached_pixels: usize, uploaded: (u64, usize) }

/** The frame up to which pictures are let go: the older half, never what was drawn in this frame or the last. */
fn stale(mut used: Vec<u64>, now: u64) -> u64 {
    used.sort_unstable();
    used.get(used.len() / 2).copied().unwrap_or(0).min(now.saturating_sub(2))
}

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

fn load(asked: &str) -> Option<egui::ColorImage> {
    // A picture of the computer's, for behind the pages.
    if let Some(path) = asked.strip_prefix("wall:") { return std::fs::read(path).ok().and_then(|b| shrink(&b, 1920)); }
    if let Some(url) = asked.strip_prefix(WIDE) {
        let mut bytes = Vec::new();
        let kept = folder().join(name(url));
        if let Some(picture) = std::fs::read(&kept).ok().and_then(|b| shrink(&b, 1600)) { return Some(picture); }
        std::io::Read::read_to_end(&mut std::io::Read::take(agent().get(url).timeout(std::time::Duration::from_secs(10)).call().ok()?.into_reader(), 4 << 20), &mut bytes).ok()?;
        let picture = shrink(&bytes, 1600)?;
        let _ = std::fs::create_dir_all(folder()).and_then(|_| std::fs::write(kept, &bytes));
        return Some(picture);
    }
    let back = asked.strip_prefix(BACK);
    let (url, side) = back.map_or_else(|| asked.strip_prefix(BIG).map_or((asked, SIDE), |u| (u, BIG_SIDE)), |u| (u, SIDE));
    let made = |bytes: &[u8]| if back.is_some() { page(bytes) } else { shrink(bytes, side) };
    let kept = folder().join(name(url));
    if let Some(picture) = std::fs::read(&kept).ok().and_then(|b| made(&b)) { return Some(picture); }
    let mut bytes = Vec::new();
    std::io::Read::read_to_end(&mut std::io::Read::take(agent().get(url).timeout(std::time::Duration::from_secs(10)).call().ok()?.into_reader(), 4 << 20), &mut bytes).ok()?;
    let picture = made(&bytes)?;
    let _ = std::fs::create_dir_all(folder()).and_then(|_| std::fs::write(kept, &bytes));
    Some(picture)
}

fn page(bytes: &[u8]) -> Option<egui::ColorImage> {
    let cover = image::load_from_memory(bytes).ok()?.thumbnail(SIDE, SIDE).to_rgba8();
    Some(egui::ColorImage::from_rgba_unmultiplied([crate::backdrop::WIDE, crate::backdrop::HIGH], &crate::backdrop::paint(&cover)))
}

fn shrink(bytes: &[u8], side: u32) -> Option<egui::ColorImage> {
    let small = image::load_from_memory(bytes).ok()?.thumbnail(side, side).to_rgba8();
    Some(egui::ColorImage::from_rgba_unmultiplied([small.width() as usize, small.height() as usize], small.as_raw()))
}

impl Covers {
    pub fn new(ctx: egui::Context) -> Covers {
        let (finished, done) = sync_channel::<(String, Option<egui::ColorImage>, Option<egui::Color32>)>(8);
        let done = Arc::new(Mutex::new(done));
        std::thread::spawn(prune);
        let mut ask = Vec::with_capacity(3);
        for _ in 0..3 {
            let (worker, asked) = sync_channel::<String>(8);
            ask.push(worker);
            let (done, ctx) = (finished.clone(), ctx.clone());
            std::thread::spawn(move || loop {
                let Ok(url) = asked.recv() else { return };
                let picture = load(&url);
                // Colour extraction touches every pixel; keep it off the UI thread too.
                let tint = picture.as_ref().map(mean);
                if done.send((url, picture, tint)).is_ok() { ctx.request_repaint(); } else { return; }
            });
        }
        Covers { ask, next_worker: 0, done, textures: HashMap::new(), tints: HashMap::new(), failed: HashMap::new(), cached_pixels: 0, uploaded: (0, 0) }
    }

    /** Gives the pictures' memory back; they are fetched again when drawn. */
    pub fn clear(&mut self) { self.textures.clear(); self.tints.clear(); self.failed.clear(); self.cached_pixels = 0; }

    /** Evict the least recently used texture and keep the accounting exact. */
    fn evict_oldest(&mut self) -> bool {
        let Some(oldest) = self.textures.iter().min_by_key(|(_, entry)| entry.0).map(|(key, _)| key.clone()) else { return false };
        if let Some((_, Some(texture))) = self.textures.remove(&oldest) {
            let [width, height] = texture.size();
            self.cached_pixels = self.cached_pixels.saturating_sub(width.saturating_mul(height));
        }
        self.tints.remove(&oldest);
        true
    }

    pub fn count(&self) -> usize { self.textures.len() }

    pub fn tint(&self, url: &str) -> Option<egui::Color32> { self.tints.get(url).copied() }

    /** The cover at [url] if it is here; asked for otherwise. */
    pub fn get(&mut self, ctx: &egui::Context, url: &str) -> Option<&egui::TextureHandle> {
        let now = ctx.cumulative_pass_nr();
        // Not at launch: pictures arriving in waves there look like flickering. Later, only so many pixels a
        // frame: a whole row of large ones sent to the graphics card at once makes the scrolling hitch.
        let settled = ctx.input(|i| i.time) > 4.0;
        if self.uploaded.0 != now { self.uploaded = (now, 0); }
        while !settled || self.uploaded.1 < 900_000 {
            let next = self.done.lock().unwrap().try_recv();
            let (url, picture, tint) = match next { Ok(item) => item, Err(TryRecvError::Empty | TryRecvError::Disconnected) => break };
            if let Some(picture) = picture {
                self.uploaded.1 += picture.pixels.len();
                self.failed.remove(&url);
                let pixels = picture.pixels.len();
                while self.textures.len() >= KEPT || self.cached_pixels.saturating_add(pixels) > MAX_PIXELS {
                    if !self.evict_oldest() { break; }
                }
                if let Some(tint) = tint { self.tints.insert(url.clone(), tint); }
                let texture = ctx.load_texture(&url, picture, egui::TextureOptions::LINEAR);
                self.cached_pixels = self.cached_pixels.saturating_add(pixels);
                self.textures.insert(url, (now, Some(texture)));
            } else {
                // A failed download/decode must not leave a permanent empty placeholder.
                self.textures.remove(&url);
                self.failed.insert(url, std::time::Instant::now());
                if self.failed.len() > KEPT {
                    if let Some(oldest) = self.failed.iter().min_by_key(|(_, at)| **at).map(|(key, _)| key.clone()) {
                        self.failed.remove(&oldest);
                    }
                }
            }
        }
        if !url.is_empty() && !self.textures.contains_key(url)
            && self.failed.get(url).map_or(true, |at| at.elapsed() >= std::time::Duration::from_secs(15)) {
            // Full: the pictures not drawn for the longest go, those on screen stay.
            while self.textures.len() >= KEPT {
                // Placeholders have no pixel cost; only the item-count bound applies here.
                if !self.evict_oldest() { break; }
            }
            self.failed.remove(url);
            self.textures.insert(url.to_string(), (now, None));
            let mut sent = false;
            for offset in 0..self.ask.len() {
                let worker = (self.next_worker + offset) % self.ask.len();
                match self.ask[worker].try_send(url.to_string()) {
                    Ok(()) => { self.next_worker = (worker + 1) % self.ask.len(); sent = true; break; }
                    Err(TrySendError::Full(_)) => continue,
                    Err(TrySendError::Disconnected(_)) => continue,
                }
            }
            if !sent { self.textures.remove(url); }
        }
        let kept = self.textures.get_mut(url)?;
        kept.0 = now;
        kept.1.as_ref()
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn a_large_cover_is_asked_for_by_its_own_address() {
        assert_eq!(super::large("https://i.scdn.co/image/ab67616d00001e02abc"), "https://i.scdn.co/image/ab67616d0000b273abc");
        assert_eq!(super::big(""), "");
        assert!(super::big("https://x").starts_with("big:"));
    }

    #[test]
    fn pictures_on_screen_are_never_let_go() {
        assert_eq!(super::stale(vec![1, 2, 3, 4], 100), 3);
        assert_eq!(super::stale(vec![9, 10, 10, 10], 10), 8);
    }

    #[test]
    fn a_cover_keeps_its_file_name() {
        assert_eq!(super::name("a"), "af63dc4c8601ec8c");
        assert_ne!(super::name("a"), super::name("b"));
    }
}
