//! The settings, one JSON file beside the Kotlin app's own.

use serde_json::{json, Value};
use std::path::Path;

/** The first is the look's own colour. */
pub const ACCENTS: [(&str, Option<[u8; 3]>); 6] = [("Automatique", None), ("Vert", Some([30, 215, 96])), ("Bleu", Some([80, 155, 245])),
    ("Violet", Some([175, 122, 246])), ("Rose", Some([255, 79, 123])), ("Orange", Some([255, 158, 61]))];
/** Name and page grey; none: black in Immersive, the dark grey in Classic. */
pub const THEMES: [(&str, Option<u8>); 3] = [("Automatique", None), ("Noir", Some(0)), ("Gris foncé", Some(18))];
/** The phone's built-in themes (BuiltInThemes.kt): name, then accent, background, cards, text, faded text. */
pub const PRESETS: [(&str, [u32; 5]); 32] = [
    ("Melodix", [0, 0, 0x1C1C1E, 0xFFFFFF, 0xAAAAAA]),
    ("Catppuccin Mocha", [0xCBA6F7, 0x1E1E2E, 0x313244, 0xCDD6F4, 0xA6ADC8]), ("Catppuccin Macchiato", [0xC6A0F6, 0x24273A, 0x363A4F, 0xCAD3F5, 0xA5ADCB]),
    ("Catppuccin Frappé", [0xCA9EE6, 0x303446, 0x414559, 0xC6D0F5, 0xA5ADCE]),
    ("Rosé Pine", [0xEBBCBA, 0x191724, 0x1F1D2E, 0xE0DEF4, 0x908CAA]), ("Rosé Pine Moon", [0xEA9A97, 0x232136, 0x2A273F, 0xE0DEF4, 0x908CAA]),
    ("Dracula Violet", [0xBD93F9, 0x282A36, 0x343746, 0xF8F8F2, 0x8B9AC8]), ("Dracula Rose", [0xFF79C6, 0x282A36, 0x343746, 0xF8F8F2, 0x8B9AC8]),
    ("Dracula Vert", [0x50FA7B, 0x282A36, 0x343746, 0xF8F8F2, 0x8B9AC8]),
    ("Nord Givre", [0x88C0D0, 0x2E3440, 0x3B4252, 0xECEFF4, 0xA3ADBF]), ("Nord Aurore verte", [0xA3BE8C, 0x2E3440, 0x3B4252, 0xECEFF4, 0xA3ADBF]),
    ("Nord Aurore violette", [0xB48EAD, 0x2E3440, 0x3B4252, 0xECEFF4, 0xA3ADBF]),
    ("Gruvbox Jaune", [0xFABD2F, 0x282828, 0x3C3836, 0xEBDBB2, 0xA89984]), ("Gruvbox Eau", [0x8EC07C, 0x282828, 0x3C3836, 0xEBDBB2, 0xA89984]),
    ("Gruvbox Orange", [0xFE8019, 0x282828, 0x3C3836, 0xEBDBB2, 0xA89984]),
    ("Tokyo Night", [0x7AA2F7, 0x1A1B26, 0x24283B, 0xC0CAF5, 0x9AA5CE]), ("Tokyo Night Storm", [0x7AA2F7, 0x24283B, 0x2F334D, 0xC0CAF5, 0x9AA5CE]),
    ("Melodix Océan", [0x3CC8FF, 0x08131F, 0x11263A, 0xEAF4FF, 0x93AEC7]),
    ("Melodix Forêt", [0x4ADE80, 0x0B1610, 0x15261C, 0xECF7EE, 0x95B3A0]),
    ("Melodix Crépuscule", [0xFF8A5B, 0x1C0F14, 0x2E1A22, 0xFFF0EA, 0xC5A3A0]),
    ("Melodix Violet", [0x9D7BFF, 0x120E22, 0x221B3D, 0xF1EDFF, 0xA79FCB]),
    ("Melodix Or", [0xF5C542, 0x14110A, 0x242015, 0xF8F2E0, 0xB3A98A]),
    ("Melodix Cyan AMOLED", [0x22D3EE, 0x000000, 0x121212, 0xFFFFFF, 0xA0A0A0]),
    ("Everforest", [0xA7C080, 0x2D353B, 0x343F44, 0xD3C6AA, 0x9DA9A0]),
    ("Everforest Sombre", [0x83C092, 0x272E33, 0x2E383C, 0xD3C6AA, 0x9DA9A0]),
    ("Kanagawa Vague", [0x7E9CD8, 0x1F1F28, 0x2A2A37, 0xDCD7BA, 0xA6A69C]),
    ("Kanagawa Dragon", [0x8BA4B0, 0x181616, 0x282727, 0xC5C9C5, 0xA6A69C]),
    ("Solarized Bleu", [0x268BD2, 0x002B36, 0x073642, 0x93A1A1, 0x839496]),
    ("Solarized Cyan", [0x2AA198, 0x002B36, 0x073642, 0x93A1A1, 0x839496]),
    ("Ayu Mirage", [0xFFCC66, 0x1F2430, 0x2A303D, 0xCBCCC6, 0x8A9199]),
    ("Ayu Nuit", [0xE6B450, 0x0B0E14, 0x131721, 0xBFBDB6, 0x8A9199]),
    ("One Dark", [0x61AFEF, 0x282C34, 0x353B45, 0xABB2BF, 0x8B929E]),
];
/** The window's icon: its name, and the colour of its waves (0: as drawn). */
pub const ICONS: [(&str, u32); 6] = [("Melodix", 0), ("Rose", 0xFF4F7B), ("Bleu", 0x509BF5), ("Violet", 0xAF7AF6), ("Orange", 0xFF9E3D), ("Blanc", 0xF0F0F0)];
pub const SPEEDS: [f32; 6] = [0.8, 1.0, 1.2, 1.5, 1.75, 2.0];
pub const STEPS: [u32; 3] = [2, 5, 10];
/** The widget's opacity away from the mouse, in percent. */
pub const WIDGET_ALPHAS: [u8; 4] = [100, 80, 60, 40];
/** The level to play at [position] of a song [duration] long (ms) with [fade] seconds of fade: going down
    over the last ones, coming up over half as long at the start. */
pub fn faded_level(volume: f32, position: f64, duration: f64, fade: u32) -> f32 {
    let ms = fade as f64 * 1000.0;
    // Nothing for a song too short for it, or whose length is not known.
    if fade == 0 || duration < 3.0 * ms { return volume; }
    let down = ((duration - position) / ms).clamp(0.0, 1.0);
    let up = (position / (ms / 2.0)).clamp(0.15, 1.0);
    volume * down.min(up) as f32
}

/** The ceiling in force (MB, 0: none): the chosen one in front; behind, lower, and lower still in silence.
    It is lifted for a few seconds at each skip and new song (cdp.rs), so that the next one is not read back. */
pub fn cap_now(cap: u32, behind: bool, paused: bool) -> u32 {
    let lower = |most: u32| if cap == 0 { most } else { cap.min(most) };
    match (behind, paused) { (false, _) => cap, (true, true) => lower(60), (true, false) => lower(120) }
}

/** Past any colour: "the accent". */
pub const BUTTONS_ACCENT: u32 = 0x100_0000;
/** The buttons' colours offered by name; any other is picked by hand. */
pub const BUTTONS: [(&str, u32); 7] = [("Blanc", 0xFFFFFF), ("Rose", 0xFF4F7B), ("Vert", 0x1ED760), ("Bleu", 0x509BF5), ("Violet", 0xAF7AF6), ("Orange", 0xFF9E3D), ("Jaune", 0xF5C542)];

pub const CAPS: [u32; 5] = [0, 300, 200, 150, 100];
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
    /** Close Chrome after ten minutes of silence. */
    pub free_memory: bool,
    /** The cross puts Melodix next to the clock and the music goes on; else it closes. */
    pub background: bool,
    /** Have Windows take back the memory Chrome holds without using it. */
    pub trim: bool,
    /** Also while music plays: lower figures, more processor and disk. */
    pub trim_playing: bool,
    /** Ceiling on Chrome's memory, in MB; 0: none. */
    pub cap: u32,
    pub quality: usize,
    /** Songs never to be played: skipped when they come. */
    pub hidden: Vec<String>,
    /** "uri\tname" of the hidden songs, for showing them. */
    pub hidden_names: Vec<String>,
    /** The words' size (0 small, 1, 2 large), their place, and their shift in ms. */
    pub lyrics_size: usize,
    pub lyrics_center: bool,
    pub lyrics_offset: i32,
    /** The player: the bar's style (0 Melodix, 1 standard, 2 wavy, 3 thick), the cover's size in %, and what it shows. */
    pub slider: usize,
    pub cover_scale: u32,
    pub handle: bool,
    pub volume_bar: bool,
    /** The game widget as one line: no cover, no volume. */
    pub widget_line: bool,
    /** What the widget shows, besides the title, play and the cross. */
    pub widget_cover: bool,
    pub widget_artist: bool,
    pub widget_skip: bool,
    pub widget_like: bool,
    pub widget_volume: bool,
    pub widget_progress: bool,
    pub widget_time: bool,
    pub widget_modes: bool,
    pub widget_lyrics: bool,
    /** How see-through the widget is while the mouse is elsewhere: a place in [WIDGET_ALPHAS]. */
    pub widget_fade: usize,
    /** Where the widget was last dragged to. */
    pub widget_at: Option<[f32; 2]>,
    pub player_actions: bool,
    /** The accent follows the cover playing. */
    pub dynamic_accent: bool,
    pub hide_podcasts: bool,
    /** A theme of [PRESETS]; the button shape (0 round, 1 rounded, 2 square); the bars (0 glass, 1 solid, 2 outline);
        the font (0 the look's own, 1 Inter, 2 Manrope, 3 Windows'); an accent typed by hand; a picture behind the pages. */
    pub preset: usize,
    pub shape: usize,
    pub bars: usize,
    pub font: usize,
    pub custom: String,
    pub wallpaper: String,
    /** "My theme": accent, background, cards, text, faded text. */
    pub mine: [u32; 5],
    /** Home covers (0 small, 1 medium, 2 large), compact rows, names under the tabs, the shortcut tiles,
        how dark the wallpaper is (0..2) and the window's icon colour (0: Melodix's own). */
    pub card_size: usize,
    pub compact: bool,
    pub tab_labels: bool,
    pub tiles: bool,
    pub dim: usize,
    pub icon: usize,
    /** Episodes' speed (an index of [SPEEDS]), the sound lowered before the sleep timer stops it, the page opened
        at start, the keyboard's volume step (index of [STEPS]). */
    pub speed: usize,
    pub fade_sleep: bool,
    pub start_page: usize,
    pub step: usize,
    /** The words over the cover's colour, the line sung in the accent. */
    pub lyrics_tint: bool,
    pub lyrics_accent: bool,
    /** The song's name in the window's title, and the window kept above the others. */
    pub title_song: bool,
    pub on_top: bool,
    /** Audiobooks and the DJ left out of the home page; what a song's row shows besides its names. */
    pub hide_audiobooks: bool,
    pub hide_dj: bool,
    pub row_cover: bool,
    pub row_heart: bool,
    pub row_length: bool,
    /** Seconds of fade at the end of a song (0: none); shuffle and repeat set at each start; start as the mini player. */
    pub fade: u32,
    pub start_shuffle: bool,
    pub start_repeat: usize,
    pub start_mini: bool,
    /** The library shown as covers rather than rows. */
    pub library_grid: bool,
    /** A lower ceiling on Chrome's memory while the window is behind or minimised. */
    pub light_behind: bool,
    /** The keyboard's shortcuts, one for each of [`crate::keys::ACTIONS`]. */
    pub keys: Vec<String>,
    /** The full player's buttons and bars: a colour, or [`BUTTONS_ACCENT`] for the theme's accent. */
    pub buttons: u32,
    /** No listen is written down. */
    pub pause_history: bool,
    /** Playlists and albums kept at the top of the library. */
    pub pinned: Vec<String>,
    /** The last words searched, the latest first. */
    pub searches: Vec<String>,
    /** Where the window was left: x, y, width, height. */
    pub window: Option<[f32; 4]>,
}

impl Default for Settings {
    fn default() -> Self { Settings { folders: Vec::new(), classic: false, accent: 0, theme: 0, zoom: 1.0, keep_volume: true, volume: -1.0, resume: false, free_memory: false, background: true, trim: true, trim_playing: false, cap: 150, quality: 0, window: None, hidden: Vec::new(), searches: Vec::new(), pinned: Vec::new(), hidden_names: Vec::new(), lyrics_size: 1, lyrics_center: false, lyrics_offset: 0, pause_history: false, slider: 0, cover_scale: 100, handle: true, volume_bar: true, widget_line: false, widget_cover: true, widget_artist: true, widget_skip: true, widget_like: true, widget_volume: true, widget_progress: true, widget_time: false, widget_modes: false, widget_lyrics: false, widget_fade: 0, widget_at: None, player_actions: true, dynamic_accent: false, hide_podcasts: false, preset: 0, shape: 0, bars: 0, font: 0, custom: String::new(), wallpaper: String::new(), mine: [0xFF4F7B, 0x101014, 0x1C1C1E, 0xFFFFFF, 0xAAAAAA], card_size: 1, compact: false, tab_labels: true, tiles: true, dim: 1, icon: 0, speed: 1, fade_sleep: true, start_page: 0, step: 1, lyrics_tint: true, lyrics_accent: false, title_song: true, on_top: false, hide_audiobooks: false, hide_dj: false, row_cover: true, row_heart: true, row_length: true, fade: 0, start_shuffle: false, start_repeat: 0, start_mini: false, library_grid: false, light_behind: true, buttons: 0xFFFFFF, keys: crate::keys::defaults() } }
}

impl Settings {
    pub fn load(file: &Path) -> Settings {
        Settings::read(std::fs::read(file).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or_default())
    }

    /** A backup pasted back; None when it is not one. */
    pub fn restore(text: &str) -> Option<Settings> {
        let v: Value = serde_json::from_str(text.trim()).ok()?;
        v["classic"].is_boolean().then(|| Settings::read(v))
    }

    fn read(v: Value) -> Settings {
        let d = Settings::default();
        let index = |k: &str, len: usize| v[k].as_u64().map(|i| i as usize).filter(|i| *i < len).unwrap_or(0);
        Settings {
            folders: texts(&v["folders"]),
            hidden: texts(&v["hidden"]),
            searches: texts(&v["searches"]),
            pinned: texts(&v["pinned"]),
            hidden_names: texts(&v["hiddenNames"]),
            lyrics_size: v["lyricsSize"].as_u64().map_or(d.lyrics_size, |i| (i as usize).min(2)),
            lyrics_center: v["lyricsCenter"].as_bool().unwrap_or(false),
            lyrics_offset: v["lyricsOffset"].as_i64().map_or(0, |i| i.clamp(-5000, 5000) as i32),
            pause_history: v["pauseHistory"].as_bool().unwrap_or(false),
            slider: v["slider"].as_u64().map_or(0, |i| (i as usize).min(3)),
            cover_scale: v["coverScale"].as_u64().map_or(100, |i| (i as u32).clamp(60, 100)),
            handle: v["handle"].as_bool().unwrap_or(true),
            volume_bar: v["volumeBar"].as_bool().unwrap_or(true),
            widget_line: v["widgetLine"].as_bool().unwrap_or(false),
            widget_cover: v["widgetCover"].as_bool().unwrap_or(true),
            widget_artist: v["widgetArtist"].as_bool().unwrap_or(true),
            widget_skip: v["widgetSkip"].as_bool().unwrap_or(true),
            widget_like: v["widgetLike"].as_bool().unwrap_or(true),
            widget_volume: v["widgetVolume"].as_bool().unwrap_or(true),
            widget_progress: v["widgetProgress"].as_bool().unwrap_or(true),
            widget_time: v["widgetTime"].as_bool().unwrap_or(false),
            widget_modes: v["widgetModes"].as_bool().unwrap_or(false),
            widget_lyrics: v["widgetLyrics"].as_bool().unwrap_or(false),
            widget_fade: v["widgetFade"].as_u64().map_or(0, |i| (i as usize).min(WIDGET_ALPHAS.len() - 1)),
            // Far off every screen (a minimised window's place): left out.
            widget_at: v["widgetAt"][0].as_f64().zip(v["widgetAt"][1].as_f64()).filter(|(x, y)| x.abs() < 10000.0 && y.abs() < 10000.0).map(|(x, y)| [x as f32, y as f32]),
            player_actions: v["playerActions"].as_bool().unwrap_or(true),
            dynamic_accent: v["dynamicAccent"].as_bool().unwrap_or(false),
            hide_podcasts: v["hidePodcasts"].as_bool().unwrap_or(false),
            preset: match v["preset"].as_u64() {
                // "Mon thème" comes after the built-in ones: 17 of them before this was written down.
                Some(i) if i == v["presets"].as_u64().unwrap_or(17) => PRESETS.len(),
                _ => index("preset", PRESETS.len() + 1),
            },
            shape: index("shape", 3),
            bars: index("bars", 3),
            font: index("font", 4),
            custom: v["custom"].as_str().unwrap_or_default().to_string(),
            wallpaper: v["wallpaper"].as_str().unwrap_or_default().to_string(),
            mine: v["mine"].as_array().and_then(|a| <[u32; 5]>::try_from(a.iter().filter_map(|x| x.as_u64().map(|x| x as u32 & 0xFFFFFF)).collect::<Vec<_>>()).ok()).unwrap_or(d.mine),
            card_size: v["cardSize"].as_u64().map_or(1, |i| (i as usize).min(2)),
            compact: v["compact"].as_bool().unwrap_or(false),
            tab_labels: v["tabLabels"].as_bool().unwrap_or(true),
            tiles: v["tiles"].as_bool().unwrap_or(true),
            dim: v["dim"].as_u64().map_or(1, |i| (i as usize).min(2)),
            icon: index("icon", ICONS.len()),
            speed: v["speed"].as_u64().map_or(1, |i| (i as usize).min(SPEEDS.len() - 1)),
            fade_sleep: v["fadeSleep"].as_bool().unwrap_or(true),
            start_page: index("startPage", 3),
            step: v["volumeStep"].as_u64().map_or(1, |i| (i as usize).min(STEPS.len() - 1)),
            lyrics_tint: v["lyricsTint"].as_bool().unwrap_or(true),
            lyrics_accent: v["lyricsAccent"].as_bool().unwrap_or(false),
            title_song: v["titleSong"].as_bool().unwrap_or(true),
            on_top: v["onTop"].as_bool().unwrap_or(false),
            hide_audiobooks: v["hideAudiobooks"].as_bool().unwrap_or(false),
            hide_dj: v["hideDj"].as_bool().unwrap_or(false),
            row_cover: v["rowCover"].as_bool().unwrap_or(true),
            row_heart: v["rowHeart"].as_bool().unwrap_or(true),
            row_length: v["rowLength"].as_bool().unwrap_or(true),
            fade: v["fade"].as_u64().map_or(0, |s| (s as u32).min(12)),
            start_shuffle: v["startShuffle"].as_bool().unwrap_or(false),
            start_repeat: index("startRepeat", 3),
            start_mini: v["startMini"].as_bool().unwrap_or(false),
            library_grid: v["libraryGrid"].as_bool().unwrap_or(false),
            light_behind: v["lightBehind"].as_bool().unwrap_or(true),
            keys: crate::keys::defaults().into_iter().enumerate().map(|(i, first)| v["keys"][i].as_str().map_or(first, String::from)).collect(),
            buttons: v["buttons"].as_u64().map_or(0xFFFFFF, |c| (c as u32).min(BUTTONS_ACCENT)),
            classic: v["classic"].as_bool().unwrap_or(false),
            accent: index("accent", ACCENTS.len()),
            theme: index("theme", THEMES.len()),
            zoom: v["zoom"].as_f64().map_or(d.zoom, |z| (z as f32).clamp(0.8, 1.6)),
            keep_volume: v["keepVolume"].as_bool().unwrap_or(d.keep_volume),
            volume: v["volume"].as_f64().map_or(d.volume, |x| x as f32),
            resume: v["resume"].as_bool().unwrap_or(d.resume),
            free_memory: v["freeMemory"].as_bool().unwrap_or(d.free_memory),
            background: v["background"].as_bool().unwrap_or(d.background),
            trim: v["trim"].as_bool().unwrap_or(d.trim),
            trim_playing: v["trimPlaying"].as_bool().unwrap_or(d.trim_playing),
            cap: v["limit"].as_u64().map(|c| c as u32).filter(|c| CAPS.contains(c)).unwrap_or(d.cap),
            quality: index("quality", QUALITIES.len()),
            window: v["window"].as_array().and_then(|a| {
                let n: Vec<f32> = a.iter().filter_map(|x| x.as_f64().map(|x| x as f32)).collect();
                <[f32; 4]>::try_from(n).ok().and_then(usable)
            }),
        }
    }

    /** Hides the song under [name], or shows it again when there is none. */
    pub fn hide(&mut self, uri: &str, name: Option<&str>) {
        self.hidden.retain(|u| u != uri);
        self.hidden_names.retain(|n| n.split('\t').next() != Some(uri));
        if let Some(name) = name {
            self.hidden.push(uri.to_string());
            self.hidden_names.push(format!("{uri}\t{name}"));
        }
    }

    /** The chosen theme's five colours: a built-in one, or one's own after them. */
    pub fn colours(&self) -> [u32; 5] { PRESETS.get(self.preset).map_or(self.mine, |p| p.1) }

    /** A theme file of the phone's (BuiltInThemes' format): its default colour scheme becomes "my theme". */
    pub fn import_theme(&mut self, text: &str) -> bool {
        let Ok(v) = serde_json::from_str::<Value>(text.trim()) else { return false };
        let Some(schemes) = v["schemes"].as_object() else { return false };
        let Some(scheme) = v["default"].as_str().and_then(|d| schemes.get(d)).or_else(|| schemes.values().next()) else { return false };
        let mut found = 0;
        for (slot, key) in self.mine.iter_mut().zip(["accent", "background", "surface", "text", "muted"]) {
            if let Some(colour) = scheme[key].as_str().and_then(hex) { *slot = colour; found += 1; }
        }
        if found > 0 { self.preset = PRESETS.len(); }
        found > 0
    }

    pub fn text(&self) -> String {
        let v = json!({ "folders": self.folders, "classic": self.classic, "accent": self.accent, "theme": self.theme, "zoom": self.zoom, "keepVolume": self.keep_volume,
            "volume": self.volume, "resume": self.resume, "freeMemory": self.free_memory, "background": self.background, "trim": self.trim, "trimPlaying": self.trim_playing, "limit": self.cap, "quality": self.quality, "window": self.window, "hidden": self.hidden, "searches": self.searches, "pinned": self.pinned, "hiddenNames": self.hidden_names, "lyricsSize": self.lyrics_size, "lyricsCenter": self.lyrics_center,
            "lyricsOffset": self.lyrics_offset, "pauseHistory": self.pause_history,
            "slider": self.slider, "coverScale": self.cover_scale, "handle": self.handle, "volumeBar": self.volume_bar, "widgetLine": self.widget_line, "widgetCover": self.widget_cover, "widgetArtist": self.widget_artist, "widgetSkip": self.widget_skip, "widgetLike": self.widget_like, "widgetVolume": self.widget_volume, "widgetProgress": self.widget_progress, "widgetTime": self.widget_time, "widgetModes": self.widget_modes, "widgetLyrics": self.widget_lyrics, "widgetFade": self.widget_fade, "widgetAt": self.widget_at, "playerActions": self.player_actions,
            "dynamicAccent": self.dynamic_accent, "hidePodcasts": self.hide_podcasts,
            "preset": self.preset, "presets": PRESETS.len(), "shape": self.shape, "bars": self.bars, "font": self.font, "custom": self.custom, "wallpaper": self.wallpaper,
            "mine": self.mine, "cardSize": self.card_size, "compact": self.compact, "tabLabels": self.tab_labels, "tiles": self.tiles, "dim": self.dim, "icon": self.icon,
            "speed": self.speed, "fadeSleep": self.fade_sleep, "startPage": self.start_page, "volumeStep": self.step, "lyricsTint": self.lyrics_tint,
            "lyricsAccent": self.lyrics_accent, "titleSong": self.title_song, "onTop": self.on_top,
            "hideAudiobooks": self.hide_audiobooks, "hideDj": self.hide_dj, "rowCover": self.row_cover, "rowHeart": self.row_heart, "rowLength": self.row_length,
            "fade": self.fade, "startShuffle": self.start_shuffle, "startRepeat": self.start_repeat, "startMini": self.start_mini, "libraryGrid": self.library_grid, "lightBehind": self.light_behind, "buttons": self.buttons, "keys": self.keys });
        v.to_string()
    }

    pub fn save(&self, file: &Path) {
        let _ = std::fs::write(file, self.text());
    }
}

fn texts(v: &Value) -> Vec<String> { v.as_array().into_iter().flatten().filter_map(|t| t.as_str().map(str::to_string)).collect() }

/** "#rrggbb" (the # optional) as a number. */
pub fn hex(text: &str) -> Option<u32> {
    let t = text.trim().trim_start_matches('#');
    (t.len() == 6).then(|| u32::from_str_radix(t, 16).ok()).flatten()
}

/** [words] put first among the recent searches, eight at most. */
pub fn remember(searches: &mut Vec<String>, words: &str) {
    searches.retain(|s| !s.eq_ignore_ascii_case(words));
    searches.insert(0, words.to_string());
    searches.truncate(8);
}

/** A window worth putting back: not a minimised one (-32000), not smaller than the program allows. */
pub fn usable(w: [f32; 4]) -> Option<[f32; 4]> {
    let [x, y, width, height] = w;
    (x > -50.0 && y > -50.0 && x < 6000.0 && y < 3000.0 && width >= 760.0 && height >= 420.0).then_some(w)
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
    reg(&["add", RUN_KEY, "/v", RUN_NAME, "/d", &format!("\"{}\" --reduit", exe.display()), "/f"])
}

#[cfg(test)]
mod tests {
    #[test]
    fn my_theme_is_still_mine_after_themes_are_added() {
        let read = |text: &str| super::Settings::read(serde_json::from_str(text).unwrap()).preset;
        assert_eq!(read(r#"{"preset":17}"#), super::PRESETS.len());
        assert_eq!(read(r#"{"preset":3}"#), 3);
        assert_eq!(read(r#"{"preset":17,"presets":32}"#), 17);
    }

    #[test]
    fn a_phone_theme_becomes_mine() {
        let mut s = super::Settings::default();
        assert!(!s.import_theme("bonjour") && !s.import_theme("{}"));
        assert!(s.import_theme(r##"{"name":"X","default":"B","schemes":{"A":{"accent":"#000000"},"B":{"accent":"#112233","background":"#445566"}}}"##));
        assert_eq!((s.preset, s.colours()[0], s.colours()[1]), (super::PRESETS.len(), 0x112233, 0x445566));
    }

    #[test]
    fn a_song_fades_at_both_ends_only() {
        let level = |at| super::faded_level(0.8, at, 200_000.0, 4);
        assert_eq!((level(100_000.0), level(198_000.0), level(200_000.0)), (0.8, 0.4, 0.0));
        assert!(level(0.0) > 0.0 && level(1000.0) == 0.4);
        assert_eq!((super::faded_level(0.8, 0.0, 200_000.0, 0), super::faded_level(0.8, 0.0, 5_000.0, 4)), (0.8, 0.8));
    }

    #[test]
    fn the_ceiling_drops_behind() {
        let c = super::cap_now;
        assert_eq!((c(100, false, false), c(200, true, false), c(200, true, true), c(0, false, true), c(0, true, false), c(100, true, false)), (100, 120, 60, 0, 120, 100));
    }

    #[test]
    fn a_typed_colour_is_read() {
        assert_eq!((super::hex("#ff8800"), super::hex("00FF00"), super::hex("vert"), super::hex("#fff")), (Some(0xff8800), Some(0x00ff00), None, None));
    }

    #[test]
    fn a_hidden_song_goes_and_comes_back() {
        let mut s = super::Settings::default();
        s.hide("spotify:track:1", Some("A"));
        s.hide("spotify:track:1", Some("A"));
        assert_eq!((s.hidden.len(), s.hidden_names.len()), (1, 1));
        s.hide("spotify:track:1", None);
        assert!(s.hidden.is_empty() && s.hidden_names.is_empty());
    }

    #[test]
    fn recent_searches_come_first_once() {
        let mut s: Vec<String> = (0..8).map(|i| i.to_string()).collect();
        super::remember(&mut s, "3");
        super::remember(&mut s, "neuf");
        assert_eq!((s.len(), s[0].as_str(), s[1].as_str(), s.iter().filter(|x| *x == "3").count()), (8, "neuf", "3", 1));
    }

    #[test]
    fn only_a_visible_window_is_put_back() {
        assert!(super::usable([10.0, 10.0, 1100.0, 720.0]).is_some());
        assert!(super::usable([-32000.0, -32000.0, 1100.0, 720.0]).is_none());
        assert!(super::usable([0.0, 0.0, 420.0, 130.0]).is_none());
    }
    use super::*;

    #[test]
    fn settings_come_back_and_bad_values_are_left_out() {
        let file = std::env::temp_dir().join(format!("melodix-settings-{}.json", std::process::id()));
        let s = Settings { folders: vec!["C:/x".into()], classic: true, accent: 2, theme: 1, zoom: 1.2, keep_volume: false, volume: 0.5, resume: true, free_memory: true, background: false, trim: false, trim_playing: true, cap: 100, quality: 2, window: Some([20.0, 30.0, 900.0, 600.0]), hidden: vec!["spotify:track:1".into()], searches: vec!["a".into()], pinned: vec!["spotify:album:1".into()], hidden_names: vec!["spotify:track:1\tT".into()], lyrics_size: 2, lyrics_center: true, lyrics_offset: -250, pause_history: true, slider: 2, cover_scale: 70, handle: false, volume_bar: false, widget_line: true, widget_cover: false, widget_artist: false, widget_skip: false, widget_like: false, widget_volume: false, widget_progress: false, widget_time: true, widget_modes: true, widget_lyrics: true, widget_fade: 2, widget_at: Some([1500.0, 40.0]), player_actions: false, dynamic_accent: true, hide_podcasts: true, preset: 3, shape: 2, bars: 1, font: 3, custom: "#ff8800".into(), wallpaper: "C:/x.png".into(), mine: [1, 2, 3, 4, 5], card_size: 2, compact: true, tab_labels: false, tiles: false, dim: 2, icon: 3, speed: 4, fade_sleep: false, start_page: 2, step: 2, lyrics_tint: false, lyrics_accent: true, title_song: false, on_top: true, hide_audiobooks: true, hide_dj: true, row_cover: false, row_heart: false, row_length: false, fade: 6, start_shuffle: true, start_repeat: 2, start_mini: true, library_grid: true, light_behind: false, buttons: 0x509BF5, keys: ["Alt+P", "", "Ctrl+Left", "Ctrl+Up", "Ctrl+Down", "Ctrl+S", "Ctrl+R", "Ctrl+F", "Ctrl+M", "F11"].map(String::from).to_vec() };
        s.save(&file);
        assert_eq!(Settings::load(&file), s);
        assert_eq!(Settings::restore(&s.text()), Some(s.clone()));
        assert!(Settings::restore("{}").is_none() && Settings::restore("bonjour").is_none());
        std::fs::write(&file, r#"{"accent": 99, "zoom": 9}"#).unwrap();
        let s = Settings::load(&file);
        assert_eq!((s.accent, s.zoom), (0, 1.6));
        let _ = std::fs::remove_file(&file);
    }
}
