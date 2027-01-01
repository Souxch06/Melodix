//! The lists already opened, kept on the PC: shown at once the next time, then brought up to date.

use serde_json::Value;
use std::path::{Path, PathBuf};

/** Lists kept at most; the longest unopened go first. */
const MOST: usize = 100;

pub fn folder() -> PathBuf { crate::cdp::home().join("lists") }

fn file(folder: &Path, uri: &str) -> PathBuf {
    let hash = uri.bytes().fold(0xcbf29ce484222325u64, |h, b| (h ^ b as u64).wrapping_mul(0x100000001b3));
    folder.join(format!("{hash:016x}.json"))
}

/** Spotify's answer for the first page of [uri], put by. */
pub fn save(folder: &Path, uri: &str, answer: &Value) {
    if std::fs::create_dir_all(folder).and_then(|_| std::fs::write(file(folder, uri), answer.to_string())).is_err() { return; }
    let mut kept: Vec<_> = std::fs::read_dir(folder).into_iter().flatten().flatten()
        .filter_map(|f| Some((f.metadata().ok()?.modified().ok()?, f.path()))).collect();
    if kept.len() <= MOST { return; }
    kept.sort();
    for (_, old) in kept.iter().take(kept.len() - MOST) { let _ = std::fs::remove_file(old); }
}

pub fn load(folder: &Path, uri: &str) -> Option<Value> {
    serde_json::from_slice(&std::fs::read(file(folder, uri)).ok()?).ok()
}

#[cfg(test)]
mod tests {
    #[test]
    fn a_list_comes_back_as_it_was() {
        let folder = std::env::temp_dir().join(format!("melodix-kept-{}", std::process::id()));
        assert!(super::load(&folder, "spotify:playlist:a").is_none());
        super::save(&folder, "spotify:playlist:a", &serde_json::json!({ "n": 1 }));
        assert_eq!(super::load(&folder, "spotify:playlist:a").unwrap()["n"], 1);
        assert!(super::load(&folder, "spotify:playlist:b").is_none());
        let _ = std::fs::remove_dir_all(folder);
    }
}
