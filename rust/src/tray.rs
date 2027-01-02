//! Melodix next to the clock: the cross puts the window away there, the music goes on.

use std::sync::atomic::{AtomicBool, AtomicU8, Ordering::Relaxed};

use eframe::egui;

/** What the icon's menu asked, for the next image (see [`take`]). */
pub const PLAY: u8 = 1;
pub const NEXT: u8 = 2;
pub const PREVIOUS: u8 = 3;
pub const QUIT: u8 = 4;

static ASKED: AtomicU8 = AtomicU8::new(0);
static AWAY: AtomicBool = AtomicBool::new(false);
/** The icon is there: without it the cross must close, or nothing would bring the window back. */
static THERE: AtomicBool = AtomicBool::new(false);

pub fn take() -> u8 { ASKED.swap(0, Relaxed) }
pub fn away() -> bool { AWAY.load(Relaxed) }
pub fn there() -> bool { THERE.load(Relaxed) }

#[cfg(windows)]
mod window {
    use super::*;
    use std::sync::atomic::AtomicIsize;
    use windows_sys::Win32::Foundation::{BOOL, HWND, LPARAM, LRESULT, POINT, WPARAM};
    use windows_sys::Win32::Graphics::Dwm::{DwmSetWindowAttribute, DWMWA_CLOAK};
    use windows_sys::Win32::System::LibraryLoader::GetModuleHandleW;
    use windows_sys::Win32::UI::Shell::{Shell_NotifyIconW, NIF_ICON, NIF_MESSAGE, NIF_TIP, NIM_ADD, NIM_DELETE, NOTIFYICONDATAW};
    use windows_sys::Win32::UI::WindowsAndMessaging::*;

    const CLICKED: u32 = WM_APP + 1;
    static MAIN: AtomicIsize = AtomicIsize::new(0);
    static MAXIMISED: AtomicBool = AtomicBool::new(false);
    static SHOWING: AtomicBool = AtomicBool::new(false);
    static CONTEXT: std::sync::OnceLock<egui::Context> = std::sync::OnceLock::new();

    fn wide(s: &str) -> Vec<u16> { s.encode_utf16().chain([0]).collect() }

    /** This program's window in sight. */
    pub fn main_window() -> HWND {
        unsafe extern "system" fn each(window: HWND, found: LPARAM) -> BOOL {
            let mut owner = 0;
            GetWindowThreadProcessId(window, &mut owner);
            if owner == std::process::id() && IsWindowVisible(window) != 0 { *(found as *mut HWND) = window; return 0; }
            1
        }
        let mut found: HWND = std::ptr::null_mut();
        // SAFETY: the pointer is to a local that outlives the enumeration, which calls back on this thread.
        unsafe { EnumWindows(Some(each), &mut found as *mut HWND as LPARAM); }
        found
    }

    /** Out of sight and off the taskbar, yet still shown for Windows: the program goes on drawing, so the sleep
        timer, the next local song and the rest keep working. */
    fn set(window: HWND, away: bool) {
        // SAFETY: plain calls on a window of this program; the attribute is a local read during the call.
        unsafe {
            if away {
                MAXIMISED.store(IsZoomed(window) != 0, Relaxed);
                // Minimised first: the focus goes back to what is behind.
                ShowWindow(window, SW_MINIMIZE);
            }
            ShowWindow(window, SW_HIDE);
            let style = GetWindowLongPtrW(window, GWL_EXSTYLE);
            let (tool, app) = (WS_EX_TOOLWINDOW as isize, WS_EX_APPWINDOW as isize);
            SetWindowLongPtrW(window, GWL_EXSTYLE, if away { (style | tool) & !app } else { style & !tool });
            let cloak = away as BOOL;
            DwmSetWindowAttribute(window, DWMWA_CLOAK as u32, &cloak as *const BOOL as *const _, std::mem::size_of::<BOOL>() as u32);
            if away { ShowWindow(window, SW_SHOWNOACTIVATE); } else {
                ShowWindow(window, if MAXIMISED.load(Relaxed) { SW_SHOWMAXIMIZED } else { SW_SHOW });
                SetForegroundWindow(window);
            }
        }
    }

    // On a thread of their own: these calls send the window messages, which its own frame must not receive
    // in the middle of drawing.
    pub fn hide() {
        std::thread::spawn(|| {
            std::thread::sleep(std::time::Duration::from_millis(200));
            let window = main_window();
            if window.is_null() { return; }
            MAIN.store(window as isize, Relaxed);
            set(window, true);
            AWAY.store(true, Relaxed);
        });
    }

    pub fn show() {
        if crate::LEAVING.load(Relaxed) || SHOWING.swap(true, Relaxed) { return; }
        std::thread::spawn(|| {
            let window = MAIN.load(Relaxed) as HWND;
            if AWAY.load(Relaxed) && !window.is_null() {
                set(window, false);
                AWAY.store(false, Relaxed);
            } else {
                let window = main_window();
                // SAFETY: a window of this program, or null which the calls refuse.
                unsafe { if IsIconic(window) != 0 { ShowWindow(window, SW_RESTORE); } SetForegroundWindow(window); }
            }
            SHOWING.store(false, Relaxed);
            if let Some(ctx) = CONTEXT.get() { ctx.request_repaint(); }
        });
    }

    pub fn ask(what: u8) {
        ASKED.store(what, Relaxed);
        if let Some(ctx) = CONTEXT.get() { ctx.request_repaint(); }
    }

    unsafe fn menu(window: HWND) {
        let menu = CreatePopupMenu();
        for (id, label) in [(1, "Ouvrir Melodix"), (2, "Lecture ou pause"), (3, "Titre suivant"), (4, "Titre précédent"), (5, "Widget de jeu"), (6, "Quitter Melodix")] {
            if id == 6 { AppendMenuW(menu, MF_SEPARATOR, 0, std::ptr::null()); }
            AppendMenuW(menu, MF_STRING, id, wide(label).as_ptr());
        }
        let mut at = POINT { x: 0, y: 0 };
        GetCursorPos(&mut at);
        // Without the foreground, a click elsewhere would not close the menu.
        SetForegroundWindow(window);
        let chosen = TrackPopupMenu(menu, TPM_RETURNCMD | TPM_RIGHTBUTTON, at.x, at.y, 0, window, std::ptr::null());
        PostMessageW(window, WM_NULL, 0, 0);
        DestroyMenu(menu);
        match chosen {
            1 => show(),
            2 => ask(PLAY),
            3 => ask(NEXT),
            4 => ask(PREVIOUS),
            5 => { crate::widget::ASKED.store(true, Relaxed); if let Some(ctx) = CONTEXT.get() { ctx.request_repaint(); } }
            6 => {
                ask(QUIT);
                // Should no image be drawn out of sight, the window comes back, and closes.
                std::thread::spawn(|| { std::thread::sleep(std::time::Duration::from_secs(2)); show(); });
            }
            _ => {}
        }
    }

    unsafe extern "system" fn receive(window: HWND, message: u32, w: WPARAM, l: LPARAM) -> LRESULT {
        if message == CLICKED {
            match l as u32 & 0xFFFF {
                WM_LBUTTONUP => show(),
                WM_RBUTTONUP => menu(window),
                _ => {}
            }
            return 0;
        }
        // Windows' bar restarted and forgot every icon.
        static RESTARTED: std::sync::OnceLock<u32> = std::sync::OnceLock::new();
        if message == *RESTARTED.get_or_init(|| RegisterWindowMessageW(wide("TaskbarCreated").as_ptr())) {
            THERE.store(add(window), Relaxed);
            return 0;
        }
        DefWindowProcW(window, message, w, l)
    }

    unsafe fn add(window: HWND) -> bool {
        let program = GetModuleHandleW(std::ptr::null());
        let mut icon: NOTIFYICONDATAW = std::mem::zeroed();
        icon.cbSize = std::mem::size_of::<NOTIFYICONDATAW>() as u32;
        (icon.hWnd, icon.uID, icon.uFlags, icon.uCallbackMessage) = (window, 1, NIF_ICON | NIF_MESSAGE | NIF_TIP, CLICKED);
        // The program's own icon (build.rs), else Windows' default.
        icon.hIcon = LoadIconW(program, 1 as *const u16);
        if icon.hIcon.is_null() { icon.hIcon = LoadIconW(std::ptr::null_mut(), IDI_APPLICATION); }
        for (slot, c) in icon.szTip.iter_mut().zip("Melodix".encode_utf16()) { *slot = c; }
        Shell_NotifyIconW(NIM_ADD, &icon) != 0
    }

    /** The icon, and its messages read for as long as Melodix runs. */
    pub fn start(ctx: egui::Context) {
        let _ = CONTEXT.set(ctx);
        std::thread::spawn(|| {
            // SAFETY: the class and the window are made and read on this thread; the strings live through the calls.
            unsafe {
                let program = GetModuleHandleW(std::ptr::null());
                let class = wide("MelodixTray");
                let mut kind: WNDCLASSW = std::mem::zeroed();
                kind.lpfnWndProc = Some(receive);
                (kind.hInstance, kind.lpszClassName) = (program, class.as_ptr());
                RegisterClassW(&kind);
                let window = CreateWindowExW(0, class.as_ptr(), class.as_ptr(), 0, 0, 0, 0, 0, std::ptr::null_mut(), std::ptr::null_mut(), program, std::ptr::null());
                // Refused (Windows' bar not up yet, say): the cross closes meanwhile, and the messages are still
                // read, so the icon is put when the bar says it has started.
                let there = add(window);
                THERE.store(there, Relaxed);
                crate::cdp::log(if there { "icône près de l’horloge posée" } else { "icône près de l’horloge refusée : la croix ferme Melodix" });
                let mut message: MSG = std::mem::zeroed();
                while GetMessageW(&mut message, std::ptr::null_mut(), 0, 0) > 0 {
                    TranslateMessage(&message);
                    DispatchMessageW(&message);
                }
            }
        });
    }

    pub fn remove() {
        // SAFETY: the window is found by its class name; a null one is refused by the calls.
        unsafe {
            let window = FindWindowW(wide("MelodixTray").as_ptr(), std::ptr::null());
            let mut owner = 0;
            GetWindowThreadProcessId(window, &mut owner);
            if owner == std::process::id() {
                let mut icon: NOTIFYICONDATAW = std::mem::zeroed();
                icon.cbSize = std::mem::size_of::<NOTIFYICONDATAW>() as u32;
                (icon.hWnd, icon.uID) = (window, 1);
                Shell_NotifyIconW(NIM_DELETE, &icon);
            }
        }
    }
}
#[cfg(windows)]
pub use window::{ask, hide, main_window, remove, show, start};

#[cfg(not(windows))]
pub fn start(_: egui::Context) {}
#[cfg(not(windows))]
pub fn hide() {}
#[cfg(not(windows))]
pub fn show() {}
#[cfg(not(windows))]
pub fn remove() {}
