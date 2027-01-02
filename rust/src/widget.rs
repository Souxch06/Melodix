//! The game widget: a small window over the game, opened and closed by Ctrl + Alt + M from anywhere.

use std::sync::atomic::{AtomicBool, AtomicU8, Ordering::Relaxed};
use std::time::Duration;

use eframe::egui::{self, pos2, vec2, Align2, Color32, Rect, Sense, Stroke};
use serde_json::json;

use crate::look::{self, bold, faded, ink, line, plain, Icon};
use crate::pages::clock;
use crate::settings::{Settings, STEPS, WIDGET_ALPHAS};
use crate::{App, State};

/** The room the words take under the rest. */
const WORDS: f32 = 24.0;

/** The window fits what is shown. */
fn size(s: &Settings) -> egui::Vec2 {
    let more = |on: bool, by: f32| if on { by } else { 0.0 };
    let words = more(s.widget_lyrics, WORDS);
    if s.widget_line {
        return vec2(400.0 + more(s.widget_cover, 40.0) + more(s.widget_volume, 110.0) + more(s.widget_time, 80.0) + more(s.widget_modes, 64.0), 48.0 + words);
    }
    vec2(if s.widget_cover { 400.0 } else { 280.0 }, if s.widget_cover || s.widget_volume || s.widget_time { 140.0 } else { 112.0 } + words)
}

/** The window as see-through as asked, in percent; 100 puts it back as it was. */
fn see_through(percent: u8) {
    static NOW: AtomicU8 = AtomicU8::new(100);
    if NOW.swap(percent, Relaxed) == percent { return; }
    // On a thread of its own, as in tray.rs: the window is sent messages.
    #[cfg(windows)]
    std::thread::spawn(move || {
        use windows_sys::Win32::UI::WindowsAndMessaging::{GetWindowLongPtrW, SetLayeredWindowAttributes, SetWindowLongPtrW, GWL_EXSTYLE, LWA_ALPHA, WS_EX_LAYERED};
        let window = crate::tray::main_window();
        if window.is_null() { return; }
        // SAFETY: plain calls on a window of this program.
        unsafe {
            let style = GetWindowLongPtrW(window, GWL_EXSTYLE);
            let layered = WS_EX_LAYERED as isize;
            SetWindowLongPtrW(window, GWL_EXSTYLE, if percent < 100 { style | layered } else { style & !layered });
            if percent < 100 { SetLayeredWindowAttributes(window, 0, (u32::from(percent) * 255 / 100) as u8, LWA_ALPHA); }
        }
    });
}

/** The shortcut was pressed, or the widget asked for from the settings. */
pub static ASKED: AtomicBool = AtomicBool::new(false);
/** Opened from beside the clock: closed, it goes back there. */
pub static FROM_TRAY: AtomicBool = AtomicBool::new(false);

/** Listens for the shortcut system-wide, for as long as Melodix runs. */
#[cfg(windows)]
pub fn listen(ctx: egui::Context) {
    use windows_sys::Win32::UI::Input::KeyboardAndMouse::{RegisterHotKey, MOD_ALT, MOD_CONTROL, MOD_NOREPEAT};
    use windows_sys::Win32::UI::WindowsAndMessaging::{GetMessageW, MSG, WM_HOTKEY};
    std::thread::spawn(move || {
        // SAFETY: a hot key of this thread, whose messages are read on it; `message` is a local.
        unsafe {
            if RegisterHotKey(std::ptr::null_mut(), 1, MOD_CONTROL | MOD_ALT | MOD_NOREPEAT, u32::from(b'M')) == 0 {
                crate::cdp::log("widget : Ctrl + Alt + M est déjà pris par un autre programme");
                return;
            }
            let mut message: MSG = std::mem::zeroed();
            while GetMessageW(&mut message, std::ptr::null_mut(), 0, 0) > 0 {
                if message.message == WM_HOTKEY {
                    ASKED.store(true, Relaxed);
                    ctx.request_repaint();
                }
            }
        }
    });
}
#[cfg(not(windows))]
pub fn listen(_: egui::Context) {}

impl App {
    /** Opens or closes the widget. A window that was minimised (a game in front) goes back there. */
    pub fn toggle_widget(&mut self, ctx: &egui::Context) {
        let say = |c| ctx.send_viewport_cmd(c);
        if let Some(was_minimised) = self.widget.take() {
            see_through(100);
            let size = self.settings.window.map_or(vec2(1100.0, 720.0), |w| vec2(w[2], w[3]) / ctx.zoom_factor());
            say(egui::ViewportCommand::Decorations(true));
            say(egui::ViewportCommand::MinInnerSize(vec2(760.0, 420.0)));
            say(egui::ViewportCommand::InnerSize(size));
            say(egui::ViewportCommand::Maximized(true));
            say(egui::ViewportCommand::WindowLevel(egui::WindowLevel::Normal));
            if FROM_TRAY.swap(false, Relaxed) { crate::tray::hide(); }
            else if was_minimised { say(egui::ViewportCommand::Minimized(true)); }
        } else {
            let widget = size(&self.settings);
            let (minimised, monitor) = ctx.input(|i| (i.viewport().minimized == Some(true), i.viewport().monitor_size));
            self.widget = Some(minimised);
            (self.mini, self.full, self.splash, self.profile_panel) = (false, false, None, None);
            say(egui::ViewportCommand::Minimized(false));
            say(egui::ViewportCommand::Fullscreen(false));
            say(egui::ViewportCommand::Maximized(false));
            say(egui::ViewportCommand::Decorations(false));
            say(egui::ViewportCommand::MinInnerSize(widget));
            say(egui::ViewportCommand::InnerSize(widget));
            // Where it was last dragged to, else the top right corner.
            if let Some(at) = self.settings.widget_at.map(|[x, y]| pos2(x, y)).or_else(|| monitor.map(|m| pos2(m.x - widget.x - 24.0, 24.0))) { say(egui::ViewportCommand::OuterPosition(at)); }
            say(egui::ViewportCommand::WindowLevel(egui::WindowLevel::AlwaysOnTop));
            say(egui::ViewportCommand::Focus);
        }
        // The level is put back as the settings say.
        self.raised_window = false;
        ctx.request_repaint();
    }

    pub fn widget_page(&mut self, ctx: &egui::Context, s: &State) {
        let widget = size(&self.settings);
        // Kept only once the window has the widget's size: before, its place is the big window's.
        if (ctx.screen_rect().width() - widget.x).abs() < 2.0 {
            if let Some(at) = ctx.input(|i| i.viewport().outer_rect.map(|r| r.min)) { self.settings.widget_at = Some([at.x, at.y]); }
        }
        let (pointed, wheel) = ctx.input(|i| (i.pointer.has_pointer(), i.events.iter().filter_map(|e| match e { egui::Event::MouseWheel { delta, .. } if delta.y != 0.0 => Some(delta.y.signum()), _ => None }).sum::<f32>()));
        see_through(if pointed { 100 } else { WIDGET_ALPHAS[self.settings.widget_fade] });
        if wheel != 0.0 { self.set_volume(self.volume + wheel.clamp(-1.0, 1.0) * STEPS[self.settings.step] as f32 / 100.0); }
        let spotify = self.playing_item.is_none() && !s.uri.is_empty();
        if self.settings.widget_lyrics {
            if spotify && self.widget_words != s.uri { self.widget_words = s.uri.clone(); self.ask_lyrics(s); }
            ctx.request_repaint_after(Duration::from_millis(if s.paused { 1000 } else { 300 }));
        }
        let accent = self.accent();
        let (mut close, mut open) = (false, false);
        egui::CentralPanel::default().frame(egui::Frame::new().fill(self.page_fill())).show(ctx, |ui| {
            let screen = ui.max_rect();
            // Dragged by its ground; the buttons, laid after it, keep their clicks.
            let ground = ui.interact(screen, ui.id().with("drag"), Sense::click_and_drag());
            if ground.drag_started() { ui.ctx().send_viewport_cmd(egui::ViewportCommand::StartDrag); }
            open = ground.double_clicked();
            if let Some(tint) = self.covers.tint(&s.image) { ui.painter().rect_filled(screen, 0.0, tint.gamma_multiply(0.35)); }
            let mut area = screen;
            if self.settings.widget_lyrics {
                area.max.y -= WORDS;
                let words = self.sung(s);
                line(ui, pos2(screen.left() + 12.0, screen.bottom() - 23.0), screen.width() - 24.0, &words, plain(13.0), ink());
            }
            if self.settings.widget_line { close = self.widget_line(ui, s, area, accent); } else { close = self.widget_card(ui, s, area, accent); }
            if self.settings.widget_progress {
                let done = (s.position_now() / s.duration.max(1.0)) as f32;
                let bar = Rect::from_min_size(pos2(screen.left(), screen.bottom() - 3.0), vec2(screen.width(), 3.0));
                ui.painter().rect_filled(Rect::from_min_size(bar.min, vec2(bar.width() * done.clamp(0.0, 1.0), 3.0)), 0.0, accent);
                let touch = ui.interact(bar.expand2(vec2(0.0, 5.0)), ui.id().with("widget-seek"), Sense::click()).on_hover_cursor(egui::CursorIcon::PointingHand);
                if let Some(at) = touch.interact_pointer_pos().filter(|_| touch.clicked() && spotify) {
                    let part = ((at.x - bar.left()) / bar.width()).clamp(0.0, 1.0);
                    self.call("player.seek", json!({ "positionMs": (f64::from(part) * s.duration) as u64 }));
                }
            }
            ui.painter().rect_stroke(screen, 0.0, Stroke::new(1.0_f32, Color32::from_white_alpha(40)), egui::StrokeKind::Inside);
        });
        if open {
            // Asked to see Melodix: the window stays up, wherever the widget was opened from.
            self.widget = Some(false);
            FROM_TRAY.store(false, Relaxed);
        }
        if close || open { self.toggle_widget(ctx); }
    }

    /** The line being sung, or why there is none. */
    fn sung(&self, s: &State) -> String {
        if self.playing_item.is_some() || s.uri.is_empty() { return "♪".to_string(); }
        let Some((_, words)) = s.lyrics.as_ref().filter(|(uri, _)| *uri == s.uri) else { return "Recherche des paroles…".to_string() };
        if !words.synced || words.lines.is_empty() { return "Pas de paroles synchronisées".to_string(); }
        let now = (s.position_now() + self.settings.lyrics_offset as f64).max(0.0) as u64;
        words.lines.iter().rev().find(|(at, _)| *at <= now).map(|(_, text)| text.as_str()).filter(|t| !t.is_empty()).unwrap_or("♪").to_string()
    }

    /** "1:32 / 2:56", nothing for a local song or a station. */
    fn widget_clock(&self, s: &State) -> String {
        if self.playing_item.is_some() || s.uri.is_empty() { return String::new(); }
        format!("{} / {}", clock(s.position_now()), clock(s.duration))
    }

    fn widget_shuffle(&mut self, ui: &mut egui::Ui, s: &State, spot: Rect, accent: Color32) {
        if look::button_at(ui, spot, Icon::Shuffle, 16.0, if s.shuffle { accent } else { faded() }) { self.call("player.setShuffle", json!({ "on": !s.shuffle })); }
    }

    fn widget_repeat(&mut self, ui: &mut egui::Ui, s: &State, spot: Rect, accent: Color32) {
        if look::button_at(ui, spot, Icon::Repeat, 16.0, if s.repeat > 0 { accent } else { faded() }) { self.call("player.setRepeat", json!({ "mode": (s.repeat + 1) % 3 })); }
    }

    /** The cover on the left, the title, the buttons and the volume beside it. True: the cross was pressed. */
    fn widget_card(&mut self, ui: &mut egui::Ui, s: &State, screen: Rect, accent: Color32) -> bool {
        let mut left = screen.left() + 12.0;
        if self.settings.widget_cover {
            let cover = Rect::from_min_size(screen.min + vec2(12.0, 12.0), vec2(116.0, 116.0));
            self.picture(ui, cover, &s.image, look::corner(10.0));
            left = cover.right() + 14.0;
        }
        let (name, below, paused) = self.now(s);
        let right = screen.right() - 12.0;
        let words = right - left - if self.settings.widget_like { 62.0 } else { 30.0 };
        line(ui, pos2(left, screen.top() + 12.0), words, &name, bold(16.0), ink());
        if self.settings.widget_artist { line(ui, pos2(left, screen.top() + 36.0), words, &below, plain(13.0), faded()); }
        let small = |x: f32, y: f32| Rect::from_center_size(pos2(x, y), vec2(28.0, 28.0));
        let close = look::button_at(ui, small(right - 10.0, screen.top() + 22.0), Icon::Close, 14.0, faded());
        if self.settings.widget_like { self.widget_heart(ui, s, small(right - 42.0, screen.top() + 22.0), 17.0, accent); }
        let y = screen.top() + 80.0;
        let spot = |x: f32| Rect::from_center_size(pos2(x, y), vec2(38.0, 38.0));
        let centre = (left + right) / 2.0;
        if self.settings.widget_skip {
            if look::button_at(ui, spot(centre - 56.0), Icon::Previous, 20.0, ink()) { self.skip(false); }
            if look::button_at(ui, spot(centre + 56.0), Icon::Next, 20.0, ink()) { self.skip(true); }
        }
        if self.settings.widget_modes {
            self.widget_shuffle(ui, s, spot(centre - 104.0), accent);
            self.widget_repeat(ui, s, spot(centre + 104.0), accent);
        }
        ui.painter().circle_filled(pos2(centre, y), 20.0, ink());
        if look::button_at(ui, spot(centre), if paused { Icon::Play } else { Icon::Pause }, 19.0, Color32::BLACK) { self.play_or_stop(s); }
        let low = screen.top() + 116.0;
        let mut end = right;
        if self.settings.widget_time {
            ui.painter().text(pos2(right, low), Align2::RIGHT_CENTER, self.widget_clock(s), plain(11.0), faded());
            end -= 80.0;
        }
        if self.settings.widget_volume {
            self.widget_sound(ui, small(left + 10.0, low), Rect::from_min_size(pos2(left + 30.0, low - 5.0), vec2(end - left - 30.0, 10.0)));
        }
        close
    }

    /** Everything side by side, the buttons laid from the right. True: the cross was pressed. */
    fn widget_line(&mut self, ui: &mut egui::Ui, s: &State, screen: Rect, accent: Color32) -> bool {
        let (name, below, paused) = self.now(s);
        let (right, y) = (screen.right(), screen.center().y);
        let spot = |x: f32| Rect::from_center_size(pos2(right - x, y), vec2(28.0, 28.0));
        let close = look::button_at(ui, spot(14.0), Icon::Close, 13.0, faded());
        // `x`: how far from the right edge the next button goes.
        let mut x = 44.0;
        if self.settings.widget_like { self.widget_heart(ui, s, spot(x), 16.0, accent); x += 32.0; }
        if self.settings.widget_modes { self.widget_repeat(ui, s, spot(x), accent); x += 32.0; }
        if self.settings.widget_skip {
            if look::button_at(ui, spot(x), Icon::Next, 16.0, ink()) { self.skip(true); }
            x += 32.0;
        }
        if look::button_at(ui, spot(x), if paused { Icon::Play } else { Icon::Pause }, 17.0, ink()) { self.play_or_stop(s); }
        x += 32.0;
        if self.settings.widget_skip {
            if look::button_at(ui, spot(x), Icon::Previous, 16.0, ink()) { self.skip(false); }
            x += 32.0;
        }
        if self.settings.widget_modes { self.widget_shuffle(ui, s, spot(x), accent); x += 32.0; }
        if self.settings.widget_volume {
            self.widget_sound(ui, spot(x + 80.0), Rect::from_min_size(pos2(right - x - 62.0, y - 5.0), vec2(70.0, 10.0)));
            x += 110.0;
        }
        if self.settings.widget_time {
            ui.painter().text(pos2(right - x + 14.0, y), Align2::RIGHT_CENTER, self.widget_clock(s), plain(11.0), faded());
            x += 80.0;
        }
        let mut left = screen.left() + 12.0;
        if self.settings.widget_cover {
            self.picture(ui, Rect::from_min_size(pos2(screen.left() + 6.0, y - 18.0), vec2(36.0, 36.0)), &s.image, look::corner(6.0));
            left = screen.left() + 50.0;
        }
        let words = if self.settings.widget_artist && !below.is_empty() { format!("{name} · {below}") } else { name };
        line(ui, pos2(left, y - 9.0), right - x - left, &words, bold(14.0), ink());
        close
    }

    fn widget_heart(&mut self, ui: &mut egui::Ui, s: &State, spot: Rect, size: f32, accent: Color32) {
        let liked = s.liked.contains(&s.uri);
        if !s.uri.is_empty() && look::button_at(ui, spot, if liked { Icon::HeartFull } else { Icon::Heart }, size, if liked { accent } else { faded() }) { self.like(&s.uri); }
    }

    fn widget_sound(&mut self, ui: &mut egui::Ui, mute: Rect, bar: Rect) {
        if look::button_at(ui, mute, Icon::VolumeLow, 16.0, faded()) { self.mute(); }
        let (held, set) = self.slider(ui, ink(), bar, self.volume, 5.0, true, "widget-volume", false);
        if let Some(v) = set.or(held) { if (v - self.volume).abs() > 0.01 { self.set_volume(v); } }
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn the_widget_window_fits_what_is_shown() {
        let mut s = crate::settings::Settings::default();
        let size = |s: &crate::settings::Settings| (super::size(s).x, super::size(s).y);
        assert_eq!(size(&s), (400.0, 140.0));
        (s.widget_cover, s.widget_volume) = (false, false);
        assert_eq!(size(&s), (280.0, 112.0));
        s.widget_line = true;
        assert_eq!(size(&s), (400.0, 48.0));
        (s.widget_cover, s.widget_volume) = (true, true);
        assert_eq!(size(&s), (550.0, 48.0));
        (s.widget_time, s.widget_modes, s.widget_lyrics) = (true, true, true);
        assert_eq!(size(&s), (694.0, 72.0));
    }
}
