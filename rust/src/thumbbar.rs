//! Previous, play or pause and next under the window's preview, on the taskbar.

/** A 32 × 32 icon's pixels (BGRA): 0 previous, 1 play, 2 pause, 3 next, in `shade` on nothing. */
#[cfg_attr(not(windows), allow(dead_code))]
fn pixels(kind: usize, shade: u8) -> Vec<u8> {
    let triangle = |x: i32, y: i32, from: i32, width: i32| x >= from && x < from + width && (y - 16).abs() * width <= (from + width - x) * 10;
    let bar = |x: i32, y: i32, from: i32| (from..from + 4).contains(&x) && (6..27).contains(&y);
    let next = |x: i32, y: i32| triangle(x, y, 6, 16) || bar(x, y, 22);
    (0..32 * 32).flat_map(|i| {
        let (x, y) = (i % 32, i / 32);
        let on = match kind { 0 => next(31 - x, y), 1 => triangle(x, y, 9, 17), 2 => bar(x, y, 9) || bar(x, y, 19), _ => next(x, y) };
        if on { [shade, shade, shade, 255] } else { [0; 4] }
    }).collect()
}

#[cfg(windows)]
mod bar {
    use std::ffi::c_void;
    use std::sync::atomic::{AtomicBool, Ordering::Relaxed};
    use std::sync::OnceLock;

    use eframe::egui;
    use windows_sys::core::GUID;
    use windows_sys::Win32::Foundation::{HWND, LPARAM, LRESULT, WPARAM};
    use windows_sys::Win32::System::Com::{CoCreateInstance, CLSCTX_INPROC_SERVER};
    use windows_sys::Win32::System::Registry::{RegGetValueW, HKEY_CURRENT_USER, RRF_RT_REG_DWORD};
    use windows_sys::Win32::UI::Shell::{DefSubclassProc, SetWindowSubclass, THB_FLAGS, THB_ICON, THB_TOOLTIP, THBF_ENABLED, THBN_CLICKED, THUMBBUTTON};
    use windows_sys::Win32::UI::WindowsAndMessaging::{CreateIcon, RegisterWindowMessageW, HICON, WM_COMMAND};

    const CLSID: GUID = GUID::from_u128(0x56fdf344_fd6d_11d0_958a_006097c9a090);
    const IID: GUID = GUID::from_u128(0xea1afb91_9e28_4b86_90e9_9e9f8a5eefaf);
    // Places in ITaskbarList3's table of functions.
    const INIT: usize = 3;
    const ADD: usize = 15;
    const UPDATE: usize = 16;

    type Init = unsafe extern "system" fn(*mut c_void) -> i32;
    type Buttons = unsafe extern "system" fn(*mut c_void, HWND, u32, *const THUMBBUTTON) -> i32;

    /** The taskbar made a new button for the window (back from beside the clock, Explorer restarted): ours are gone. */
    static LOST: AtomicBool = AtomicBool::new(false);
    static CONTEXT: OnceLock<egui::Context> = OnceLock::new();

    struct Bar { window: HWND, list: *mut c_void, icons: [HICON; 4], shown: Option<bool> }
    thread_local!(static BAR: std::cell::RefCell<Option<Bar>> = const { std::cell::RefCell::new(None) });

    fn wide(s: &str) -> Vec<u16> { s.encode_utf16().chain([0]).collect() }

    unsafe extern "system" fn receive(window: HWND, message: u32, w: WPARAM, l: LPARAM, _: usize, _: usize) -> LRESULT {
        static CREATED: OnceLock<u32> = OnceLock::new();
        if message == *CREATED.get_or_init(|| RegisterWindowMessageW(wide("TaskbarButtonCreated").as_ptr())) {
            LOST.store(true, Relaxed);
            if let Some(ctx) = CONTEXT.get() { ctx.request_repaint(); }
        }
        if message == WM_COMMAND && (w >> 16) as u32 & 0xFFFF == THBN_CLICKED {
            match w & 0xFFFF {
                1 => crate::tray::ask(crate::tray::PREVIOUS),
                2 => crate::tray::ask(crate::tray::PLAY),
                3 => crate::tray::ask(crate::tray::NEXT),
                _ => {}
            }
            return 0;
        }
        DefSubclassProc(window, message, w, l)
    }

    /** Black on a light taskbar, white on a dark one. */
    unsafe fn shade() -> u8 {
        let (mut light, mut size) = (0u32, 4u32);
        let key = wide(r"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize");
        RegGetValueW(HKEY_CURRENT_USER, key.as_ptr(), wide("SystemUsesLightTheme").as_ptr(), RRF_RT_REG_DWORD, std::ptr::null_mut(), &mut light as *mut u32 as *mut c_void, &mut size);
        if light == 1 { 0 } else { 255 }
    }

    unsafe fn method<T: Copy>(list: *mut c_void, place: usize) -> T {
        let table = *(list as *const *const *const c_void);
        std::mem::transmute_copy(&*table.add(place))
    }

    unsafe fn start(ctx: &egui::Context) -> Option<Bar> {
        let window = crate::tray::main_window();
        if window.is_null() { return None; }
        let mut list: *mut c_void = std::ptr::null_mut();
        // COM is already started on this thread by the window's library.
        if CoCreateInstance(&CLSID, std::ptr::null_mut(), CLSCTX_INPROC_SERVER, &IID, &mut list) < 0 || list.is_null() { return None; }
        if method::<Init>(list, INIT)(list) < 0 { return None; }
        let _ = CONTEXT.set(ctx.clone());
        if SetWindowSubclass(window, Some(receive), 1, 0) == 0 { return None; }
        let (shade, mask) = (shade(), [0u8; 128]);
        let icons = [0, 1, 2, 3].map(|kind| CreateIcon(std::ptr::null_mut(), 32, 32, 1, 32, mask.as_ptr(), super::pixels(kind, shade).as_ptr()));
        Some(Bar { window, list, icons, shown: None })
    }

    unsafe fn button(id: u32, icon: HICON, tip: &str) -> THUMBBUTTON {
        let mut button: THUMBBUTTON = std::mem::zeroed();
        (button.dwMask, button.iId, button.hIcon, button.dwFlags) = (THB_ICON | THB_TOOLTIP | THB_FLAGS, id, icon, THBF_ENABLED);
        for (slot, c) in button.szTip.iter_mut().zip(tip.encode_utf16()) { *slot = c; }
        button
    }

    /** Called at each image, from the window's thread: nothing is done unless something changed. */
    pub fn update(ctx: &egui::Context, paused: bool) {
        BAR.with_borrow_mut(|bar| {
            // SAFETY: a window and a COM object of this thread; the arrays live through the calls.
            unsafe {
                if bar.is_none() { *bar = start(ctx); }
                let Some(bar) = bar else { return };
                if LOST.swap(false, Relaxed) { bar.shown = None; }
                if bar.shown == Some(paused) { return; }
                let [previous, play, pause, next] = bar.icons;
                let buttons = [button(1, previous, "Précédent"), button(2, if paused { play } else { pause }, if paused { "Lecture" } else { "Pause" }), button(3, next, "Suivant")];
                // Refused while the taskbar has no button for the window yet: tried again at a later image.
                let put = |place| method::<Buttons>(bar.list, place)(bar.list, bar.window, 3, buttons.as_ptr()) >= 0;
                if (bar.shown.is_some() && put(UPDATE)) || put(ADD) || put(UPDATE) { bar.shown = Some(paused); }
            }
        });
    }
}
#[cfg(windows)]
pub use bar::update;

#[cfg(not(windows))]
pub fn update(_: &eframe::egui::Context, _: bool) {}

#[cfg(test)]
mod tests {
    #[test]
    fn the_icons_are_drawn_and_previous_mirrors_next() {
        let drawn = |kind| super::pixels(kind, 255);
        let lit = |p: &[u8], x: usize, y: usize| p[(y * 32 + x) * 4 + 3] == 255;
        for kind in 0..4 { assert_eq!(drawn(kind).len(), 32 * 32 * 4); }
        assert!(lit(&drawn(1), 10, 16) && !lit(&drawn(1), 27, 16));
        assert!(lit(&drawn(2), 10, 16) && !lit(&drawn(2), 16, 16));
        for y in 0..32 { for x in 0..32 { assert_eq!(lit(&drawn(0), x, y), lit(&drawn(3), 31 - x, y)); } }
    }
}
