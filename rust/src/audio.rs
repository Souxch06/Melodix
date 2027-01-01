//! The PC's own music and live radio. Chrome plays them too, in a second hidden tab: no decoder to carry.

use serde_json::Value;
use std::path::{Path, PathBuf};

#[derive(Clone, Debug, PartialEq)]
pub struct Item { pub title: String, pub detail: String, pub url: String }

const KINDS: [&str; 7] = ["mp3", "m4a", "aac", "flac", "ogg", "opus", "wav"];

/** A file's address as the browser reads it. */
pub fn file_url(path: &Path) -> String {
    let text = path.to_string_lossy().replace('\\', "/");
    let mut url = String::from("file:///");
    for b in text.trim_start_matches('/').bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'/' | b':' | b'-' | b'_' | b'.' | b'~' => url.push(b as char),
            _ => url.push_str(&format!("%{b:02X}")),
        }
    }
    url
}

fn is_music(path: &Path) -> bool { path.extension().and_then(|e| e.to_str()).is_some_and(|e| KINDS.contains(&e.to_lowercase().as_str())) }

fn item(path: &Path) -> Item {
    Item {
        title: path.file_stem().map(|s| s.to_string_lossy().into_owned()).unwrap_or_default(),
        detail: path.parent().and_then(|p| p.file_name()).map(|s| s.to_string_lossy().into_owned()).unwrap_or_default(),
        url: file_url(path),
    }
}

/** The songs of the folders, by name. */
// shortcut: the file's name is the title, tags are not read; read them if names turn out unreadable.
pub fn scan(folders: &[PathBuf]) -> Vec<Item> {
    let mut found = Vec::new();
    let mut open: Vec<(PathBuf, usize)> = folders.iter().map(|f| (f.clone(), 0)).collect();
    while let Some((path, depth)) = open.pop() {
        if path.is_dir() {
            if depth > 8 { continue; }
            open.extend(std::fs::read_dir(&path).into_iter().flatten().flatten().map(|e| (e.path(), depth + 1)));
        } else if is_music(&path) {
            found.push(item(&path));
        }
    }
    found.sort_by_key(|i| i.title.to_lowercase());
    found.dedup();
    found
}

pub fn parse_stations(answer: &Value) -> Vec<Item> {
    answer.as_array().into_iter().flatten().filter_map(|s| {
        let url = s["url_resolved"].as_str().filter(|u| u.starts_with("http"))?;
        let title = s["name"].as_str()?.trim();
        (!title.is_empty()).then(|| Item { title: title.to_string(), detail: s["country"].as_str().unwrap_or_default().to_string(), url: url.to_string() })
    }).collect()
}

/** radio-browser.info, a free directory of stations: the words typed are sent to it, nothing else. */
pub fn stations(words: &str) -> Vec<Item> {
    let mut request = ureq::get("https://de1.api.radio-browser.info/json/stations/search")
        .query("limit", "60").query("hidebroken", "true").query("order", "clickcount").query("reverse", "true")
        .timeout(std::time::Duration::from_secs(10));
    request = if words.is_empty() { request.query("countrycode", "FR") } else { request.query("name", words) };
    request.call().ok().and_then(|r| r.into_string().ok()).and_then(|s| serde_json::from_str(&s).ok())
        .map(|v| parse_stations(&v)).unwrap_or_default()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn files_and_stations_give_their_addresses() {
        let file = Path::new("/musique/Album #1/été.MP3");
        assert!(is_music(file) && !is_music(Path::new("notes.txt")));
        let i = item(file);
        assert_eq!((i.title.as_str(), i.detail.as_str()), ("été", "Album #1"));
        assert_eq!(i.url, "file:///musique/Album%20%231/%C3%A9t%C3%A9.MP3");
        assert_eq!(file_url(Path::new(r"C:\Musique\a b.mp3")), "file:///C:/Musique/a%20b.mp3");
        let found = parse_stations(&serde_json::json!([{ "name": " Radio ", "url_resolved": "https://x/s", "country": "France" }, { "name": "rien", "url_resolved": "" }]));
        assert_eq!(found, [Item { title: "Radio".into(), detail: "France".into(), url: "https://x/s".into() }]);
    }
}
