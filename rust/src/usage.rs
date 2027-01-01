//! Where the processor goes, for the diagnostic report: one line a minute.

use std::sync::atomic::{AtomicU64, Ordering::Relaxed};

/** Images drawn, and the processor time of the thread drawing them (ms), both kept by the screen. */
pub static FRAMES: AtomicU64 = AtomicU64::new(0);
pub static SCREEN_MS: AtomicU64 = AtomicU64::new(0);
/** The part of it spent building the interface; the rest is drawing and handing over to the graphics card. */
pub static UI_MS: AtomicU64 = AtomicU64::new(0);

static STARTED: std::sync::OnceLock<std::time::Instant> = std::sync::OnceLock::new();

pub fn start() { STARTED.get_or_init(std::time::Instant::now); }

/** Writes down how long after the start [what] happened, for the diagnostic report. */
pub fn since_start(what: &str) {
    if let Some(at) = STARTED.get() { crate::cdp::log(&format!("démarrage : {what} en {} ms", at.elapsed().as_millis())); }
}

/** Milliseconds of processor used by: the whole program, the calling thread. Zero off Windows. */
#[cfg(windows)]
pub fn times() -> (u64, u64) {
    use windows_sys::Win32::Foundation::FILETIME;
    use windows_sys::Win32::System::Threading::{GetCurrentProcess, GetCurrentThread, GetProcessTimes, GetThreadTimes};
    let ms = |k: FILETIME, u: FILETIME| [k, u].iter().map(|t| ((t.dwHighDateTime as u64) << 32 | t.dwLowDateTime as u64) / 10_000).sum::<u64>();
    let zero = FILETIME { dwLowDateTime: 0, dwHighDateTime: 0 };
    let (mut c, mut e, mut k, mut u) = (zero, zero, zero, zero);
    // SAFETY: the two handles are the caller's own pseudo-handles and every pointer is a local.
    let all = unsafe { if GetProcessTimes(GetCurrentProcess(), &mut c, &mut e, &mut k, &mut u) == 0 { 0 } else { ms(k, u) } };
    let own = unsafe { if GetThreadTimes(GetCurrentThread(), &mut c, &mut e, &mut k, &mut u) == 0 { 0 } else { ms(k, u) } };
    (all, own)
}

#[cfg(not(windows))]
pub fn times() -> (u64, u64) { (0, 0) }

/** Program, player thread, screen thread, images drawn, interface. */
pub fn now() -> [u64; 5] {
    let (all, own) = times();
    [all, own, SCREEN_MS.load(Relaxed), FRAMES.load(Relaxed), UI_MS.load(Relaxed)]
}

pub fn line(before: [u64; 5], after: [u64; 5], seen: (u64, u64)) -> String {
    let d = |i: usize| after[i].saturating_sub(before[i]);
    format!("conso 60 s : processeur {} ms (écran {} dont interface {}, lecteur {}, reste {}), {} images, {} messages de Chrome ({} Ko)",
        d(0), d(2), d(4), d(1), d(0).saturating_sub(d(1) + d(2)), d(3), seen.0, seen.1 / 1024)
}

#[cfg(test)]
mod tests {
    #[test]
    fn a_minute_is_summed_up() {
        let line = super::line([100, 10, 20, 5, 1], [700, 110, 320, 65, 41], (7, 4096));
        assert_eq!(line, "conso 60 s : processeur 600 ms (écran 300 dont interface 40, lecteur 100, reste 200), 60 images, 7 messages de Chrome (4 Ko)");
    }
}
