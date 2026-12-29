//! The settings, one JSON file beside the Kotlin app's own.

use serde_json::{json, Value};
use std::path::Path;

/** The first is the look's own colour. */
pub const ACCENTS: [(&str, Option<[u8; 3]>); 6] = [("Automatique", None), ("Vert", Some([30, 215, 96])), ("Bleu", Some([80, 155, 245])),
    ("Violet", Some([175, 122, 246])), ("Rose", Some([255, 79, 123])), ("Orange", Some([255, 158, 61]))];
/** Name and page grey; none: black in Immersive, the dark grey in Classic. */
pub const THEMES: [(&str, Option<u8>); 3] = [("Automatique", None), ("Noir", Some(0)), ("Gris foncé", Some(18))];
pub const QUALITIES: [(&str, &str); 3] = [("Automatique", "AUTO"), ("Normale", "HIGH"), ("Très haute", "VERY_HIGH")];

#[derive(Clone, PartialEq, Debug)]
pub struct Settings {
    /** Music folders added by hand; none: the Music folder. */
    pub folders: Vec<String>,
    /** The phone's Classic look instead of Immersive. */
    pub classic: bool,
    pub accent: usize,
    pub theme: usize,
    pub zoom: f32,
    pub keep_volume: bool,
    /** Negative: none kept yet. */
    pub volume: f32,
    pub resume: bool,
    pub quality: usize,
}

impl Default for Settings {
    fn default() -> Self { Settings { folders: Vec::new(), classic: false, accent: 0, theme: 0, zoom: 1.0, keep_volume: true, volume: -1.0, resume: false, quality: 0 } }
}

impl Settings {
    pub fn load(file: &Path) -> Settings {
        let v: Value = std::fs::read(file).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or_default();
        let d = Settings::default();
        let index = |k: &str, len: usize| v[k].as_u64().map(|i| i as usize).filter(|i| *i < len).unwrap_or(0);
        Settings {
            folders: v["folders"].as_array().into_iter().flatten().filter_map(|f| f.as_str().map(str::to_string)).collect(),
            classic: v["classic"].as_bool().unwrap_or(false),
            accent: index("accent", ACCENTS.len()),
            theme: index("theme", THEMES.len()),
            zoom: v["zoom"].as_f64().map_or(d.zoom, |z| (z as f32).clamp(0.8, 1.6)),
            keep_volume: v["keepVolume"].as_bool().unwrap_or(d.keep_volume),
            volume: v["volume"].as_f64().map_or(d.volume, |x| x as f32),
            resume: v["resume"].as_bool().unwrap_or(d.resume),
            quality: index("quality", QUALITIES.len()),
        }
    }

    pub fn save(&self, file: &Path) {
        let v = json!({ "folders": self.folders, "classic": self.classic, "accent": self.accent, "theme": self.theme, "zoom": self.zoom, "keepVolume": self.keep_volume,
            "volume": self.volume, "resume": self.resume, "quality": self.quality });
        let _ = std::fs::write(file, v.to_string());
    }
}

const RUN_KEY: &str = r"HKCU\Software\Microsoft\Windows\CurrentVersion\Run";
const RUN_NAME: &str = "MelodixRust";

fn reg(args: &[&str]) -> bool {
    let mut command = std::process::Command::new("reg.exe");
    command.args(args).stdout(std::process::Stdio::null()).stderr(std::process::Stdio::null());
    // No console window flashing over the app.
    #[cfg(windows)]
    std::os::windows::process::CommandExt::creation_flags(&mut command, 0x0800_0000);
    command.status().is_ok_and(|s| s.success())
}

/** Read from Windows itself, whose own settings can turn it off too. */
pub fn starts_with_windows() -> bool { reg(&["query", RUN_KEY, "/v", RUN_NAME]) }

pub fn set_start_with_windows(on: bool) -> bool {
    if !on { return reg(&["delete", RUN_KEY, "/v", RUN_NAME, "/f"]); }
    let Ok(exe) = std::env::current_exe() else { return false };
    reg(&["add", RUN_KEY, "/v", RUN_NAME, "/d", &format!("\"{}\"", exe.display()), "/f"])
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn settings_come_back_and_bad_values_are_left_out() {
        let file = std::env::temp_dir().join(format!("melodix-settings-{}.json", std::process::id()));
        let s = Settings { folders: vec!["C:/x".into()], classic: true, accent: 2, theme: 1, zoom: 1.2, keep_volume: false, volume: 0.5, resume: true, quality: 2 };
        s.save(&file);
        assert_eq!(Settings::load(&file), s);
        std::fs::write(&file, r#"{"accent": 99, "zoom": 9}"#).unwrap();
        let s = Settings::load(&file);
        assert_eq!((s.accent, s.zoom), (0, 1.6));
        let _ = std::fs::remove_file(&file);
    }
}
