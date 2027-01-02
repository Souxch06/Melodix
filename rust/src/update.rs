//! A newer release on GitHub: asked once at launch, told in a message with a link.

use std::sync::atomic::{AtomicBool, Ordering::Relaxed};
use std::sync::OnceLock;

use eframe::egui;

use crate::look::{self, bold, faded, ink, plain};
use crate::App;

/** The newer version's number, once found. */
static NEWER: OnceLock<String> = OnceLock::new();
static CLOSED: AtomicBool = AtomicBool::new(false);

/** No network or no answer: nothing is said, the next launch asks again. */
pub fn check(ctx: egui::Context) {
    std::thread::spawn(move || {
        let asked = ureq::get("https://api.github.com/repos/Souxch06/Melodix/releases/latest")
            .set("User-Agent", "Melodix").timeout(std::time::Duration::from_secs(15)).call();
        let Ok(text) = asked.map_err(drop).and_then(|r| r.into_string().map_err(drop)) else { return };
        let Ok(release) = serde_json::from_str::<serde_json::Value>(&text) else { return };
        let Some(tag) = release["tag_name"].as_str() else { return };
        if newer(tag, env!("CARGO_PKG_VERSION")) {
            let _ = NEWER.set(tag.trim_start_matches('v').to_string());
            ctx.request_repaint();
        }
    });
}

/** "v1.0.10" is after "1.0.9", and "1.0.7" after "1.0.7-beta". */
fn newer(tag: &str, mine: &str) -> bool {
    fn read(v: &str) -> Option<(u32, u32, u32, bool)> {
        let v = v.trim_start_matches('v');
        let (numbers, last) = v.split_once('-').map_or((v, true), |(n, _)| (n, false));
        let mut parts = numbers.split('.').map(|p| p.parse().ok());
        Some((parts.next()??, parts.next()??, parts.next()??, last))
    }
    matches!((read(tag), read(mine)), (Some(theirs), Some(ours)) if theirs > ours)
}

impl App {
    pub fn update_notice(&mut self, ctx: &egui::Context) {
        let Some(version) = NEWER.get() else { return };
        if CLOSED.load(Relaxed) { return; }
        let accent = self.accent();
        let modal = egui::Modal::new(egui::Id::new("update")).show(ctx, |ui| {
            ui.set_width(340.0);
            ui.label(egui::RichText::new("Nouvelle version disponible").font(bold(18.0)).color(ink()));
            ui.add_space(6.0);
            ui.label(egui::RichText::new(format!("Melodix {version} est sorti. Vous avez la version {}.", env!("CARGO_PKG_VERSION"))).font(plain(14.0)).color(faded()));
            ui.add_space(12.0);
            ui.horizontal(|ui| {
                if look::chip(ui, "Télécharger", true, accent) {
                    ui.ctx().open_url(egui::OpenUrl::new_tab("https://github.com/Souxch06/Melodix/releases/latest"));
                    CLOSED.store(true, Relaxed);
                }
                if look::chip(ui, "Plus tard", false, accent) { CLOSED.store(true, Relaxed); }
            });
        });
        if modal.should_close() { CLOSED.store(true, Relaxed); }
    }
}

#[cfg(test)]
mod tests {
    use super::newer;

    #[test]
    fn only_a_later_version_is_told() {
        assert!(newer("v1.0.7", "1.0.6") && newer("v1.0.10", "1.0.9") && newer("v2.0.0", "1.9.9") && newer("v1.0.7", "1.0.7-beta"));
        assert!(!newer("v1.0.6", "1.0.6") && !newer("v1.0.5", "1.0.6") && !newer("latest", "1.0.6"));
    }
}
