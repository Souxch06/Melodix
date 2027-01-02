//! The game widget: a small window over the game, opened and closed by Ctrl + Alt + M from anywhere.

use std::sync::atomic::AtomicBool;

use eframe::egui::{self, pos2, vec2, Color32, Rect, Sense, Stroke};

use crate::look::{self, bold, faded, ink, line, plain, Icon};
use crate::{App, State};

const SIZE: egui::Vec2 = vec2(400.0, 140.0);
const LINE: egui::Vec2 = vec2(400.0, 48.0);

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
                    ASKED.store(true, std::sync::atomic::Ordering::Relaxed);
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
            let size = self.settings.window.map_or(vec2(1100.0, 720.0), |w| vec2(w[2], w[3]) / ctx.zoom_factor());
            say(egui::ViewportCommand::Decorations(true));
            say(egui::ViewportCommand::MinInnerSize(vec2(760.0, 420.0)));
            say(egui::ViewportCommand::InnerSize(size));
            say(egui::ViewportCommand::Maximized(true));
            say(egui::ViewportCommand::WindowLevel(egui::WindowLevel::Normal));
            if FROM_TRAY.swap(false, std::sync::atomic::Ordering::Relaxed) { crate::tray::hide(); }
            else if was_minimised { say(egui::ViewportCommand::Minimized(true)); }
        } else {
            let widget = if self.settings.widget_line { LINE } else { SIZE };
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
            if let Some(at) = self.widget_at.or_else(|| monitor.map(|m| pos2(m.x - widget.x - 24.0, 24.0))) { say(egui::ViewportCommand::OuterPosition(at)); }
            say(egui::ViewportCommand::WindowLevel(egui::WindowLevel::AlwaysOnTop));
            say(egui::ViewportCommand::Focus);
        }
        // The level is put back as the settings say.
        self.raised_window = false;
        ctx.request_repaint();
    }

    pub fn widget_page(&mut self, ctx: &egui::Context, s: &State) {
        if let Some(at) = ctx.input(|i| i.viewport().outer_rect.map(|r| r.min)) {
            if ctx.screen_rect().width() < 600.0 { self.widget_at = Some(at); }
        }
        let accent = self.accent();
        let mut close = false;
        egui::CentralPanel::default().frame(egui::Frame::new().fill(self.page_fill())).show(ctx, |ui| {
            let screen = ui.max_rect();
            // Dragged by its ground; the buttons, laid after it, keep their clicks.
            if ui.interact(screen, ui.id().with("drag"), Sense::click_and_drag()).drag_started() { ui.ctx().send_viewport_cmd(egui::ViewportCommand::StartDrag); }
            if let Some(tint) = self.covers.tint(&s.image) { ui.painter().rect_filled(screen, 0.0, tint.gamma_multiply(0.35)); }
            if self.settings.widget_line { close = self.widget_line(ui, s, screen, accent); } else {
                let cover = Rect::from_min_size(screen.min + vec2(12.0, 12.0), vec2(116.0, 116.0));
                self.picture(ui, cover, &s.image, look::corner(10.0));
                let (name, below, paused) = self.now(s);
                let (left, right) = (cover.right() + 14.0, screen.right() - 12.0);
                line(ui, pos2(left, screen.top() + 12.0), right - left - 62.0, &name, bold(16.0), ink());
                line(ui, pos2(left, screen.top() + 36.0), right - left - 62.0, &below, plain(13.0), faded());
                let small = |x: f32, y: f32| Rect::from_center_size(pos2(x, y), vec2(28.0, 28.0));
                if look::button_at(ui, small(right - 10.0, screen.top() + 22.0), Icon::Close, 14.0, faded()) { close = true; }
                let liked = s.liked.contains(&s.uri);
                if !s.uri.is_empty() && look::button_at(ui, small(right - 42.0, screen.top() + 22.0), if liked { Icon::HeartFull } else { Icon::Heart }, 17.0, if liked { accent } else { faded() }) { self.like(&s.uri); }
                let y = screen.top() + 80.0;
                let spot = |x: f32| Rect::from_center_size(pos2(x, y), vec2(38.0, 38.0));
                let centre = (left + right) / 2.0;
                if look::button_at(ui, spot(centre - 56.0), Icon::Previous, 20.0, ink()) { self.skip(false); }
                ui.painter().circle_filled(pos2(centre, y), 20.0, ink());
                if look::button_at(ui, spot(centre), if paused { Icon::Play } else { Icon::Pause }, 19.0, Color32::BLACK) { self.play_or_stop(s); }
                if look::button_at(ui, spot(centre + 56.0), Icon::Next, 20.0, ink()) { self.skip(true); }
                let low = screen.top() + 116.0;
                if look::button_at(ui, small(left + 10.0, low), Icon::VolumeLow, 16.0, faded()) { self.mute(); }
                let volume = Rect::from_min_size(pos2(left + 30.0, low - 5.0), vec2(right - left - 30.0, 10.0));
                let (held, set) = self.slider(ui, ink(), volume, self.volume, 5.0, true, "widget-volume", false);
                if let Some(v) = set.or(held) { if (v - self.volume).abs() > 0.01 { self.set_volume(v); } }
            }
            let done = (s.position_now() / s.duration.max(1.0)) as f32;
            ui.painter().rect_filled(Rect::from_min_size(pos2(screen.left(), screen.bottom() - 3.0), vec2(screen.width() * done.clamp(0.0, 1.0), 3.0)), 0.0, accent);
            ui.painter().rect_stroke(screen, 0.0, Stroke::new(1.0_f32, Color32::from_white_alpha(40)), egui::StrokeKind::Inside);
        });
        if close { self.toggle_widget(ctx); }
    }

    /** Title, artist and buttons side by side. True: the cross was pressed. */
    fn widget_line(&mut self, ui: &mut egui::Ui, s: &State, screen: Rect, accent: Color32) -> bool {
        let (name, below, paused) = self.now(s);
        let (right, y) = (screen.right(), screen.center().y);
        let spot = |x: f32| Rect::from_center_size(pos2(right - x, y), vec2(28.0, 28.0));
        let words = if below.is_empty() { name } else { format!("{name} · {below}") };
        line(ui, pos2(screen.left() + 12.0, y - 9.0), screen.width() - 170.0, &words, bold(14.0), ink());
        if look::button_at(ui, spot(140.0), Icon::Previous, 16.0, ink()) { self.skip(false); }
        if look::button_at(ui, spot(108.0), if paused { Icon::Play } else { Icon::Pause }, 17.0, ink()) { self.play_or_stop(s); }
        if look::button_at(ui, spot(76.0), Icon::Next, 16.0, ink()) { self.skip(true); }
        let liked = s.liked.contains(&s.uri);
        if !s.uri.is_empty() && look::button_at(ui, spot(44.0), if liked { Icon::HeartFull } else { Icon::Heart }, 16.0, if liked { accent } else { faded() }) { self.like(&s.uri); }
        look::button_at(ui, spot(14.0), Icon::Close, 13.0, faded())
    }
}
