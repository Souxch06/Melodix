//! What was heard on this PC, one JSON line a song, in the same file as the Kotlin app: nothing is lost by changing.

use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};
use std::path::Path;

#[derive(Clone, Default, Debug)]
pub struct Listen { pub at: u64, pub uri: String, pub title: String, pub artists: Vec<String>, pub artist_uri: String, pub album: String, pub album_uri: String, pub cover: String, pub ms: u64 }

/** Adds up what is really played; a song counts after 30 s, or half of it when it is shorter than a minute. */
#[derive(Default)]
pub struct Counter { song: Option<(Listen, u64)>, played: u64, last: Option<(u64, bool)> }

impl Counter {
    /** Called often with the song now loaded (`duration` in ms) and whether it runs; the finished song is returned. */
    pub fn on(&mut self, now: u64, song: Option<(&Listen, u64)>, paused: bool) -> Option<Listen> {
        if let (Some((at, false)), Some((_, duration))) = (self.last, &self.song) {
            // Never more than the song is long: a PC asleep does not listen.
            self.played = (self.played + now.saturating_sub(at)).min((*duration).max(30_000));
        }
        self.last = Some((now, paused));
        if self.song.as_ref().map(|s| s.0.uri.as_str()) == song.map(|s| s.0.uri.as_str()) { return None; }
        let done = self.finish();
        self.song = song.map(|(l, d)| (Listen { at: now, ..l.clone() }, d));
        done
    }

    pub fn finish(&mut self) -> Option<Listen> {
        let played = std::mem::take(&mut self.played);
        let (mut listen, duration) = self.song.take()?;
        let needed = if duration > 0 { (duration / 2).min(30_000) } else { 30_000 };
        listen.ms = played;
        (played >= needed && listen.uri.starts_with("spotify:track:") && !listen.title.is_empty()).then_some(listen)
    }
}

/** The listens as a table any spreadsheet opens: date (ms), title, artists, album, length listened (ms). */
pub fn csv(listens: &[Listen]) -> String {
    let cell = |s: &str| format!("\"{}\"", s.replace('"', "\"\""));
    let mut out = String::from("\u{feff}date_ms;titre;artistes;album;duree_ms\r\n");
    for l in listens {
        // A title starting like a formula is kept as words by the spreadsheet.
        let safe = |s: &str| cell(&if s.starts_with(['=', '+', '-', '@']) { format!("'{s}") } else { s.to_string() });
        out.push_str(&format!("{};{};{};{};{}\r\n", l.at, safe(&l.title), safe(&l.artists.join(", ")), safe(&l.album), l.ms));
    }
    out
}

/** Set from the settings: nothing is written down while it is on. */
pub static PAUSED: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

pub fn add(file: &Path, l: &Listen) {
    if PAUSED.load(std::sync::atomic::Ordering::Relaxed) { return; }
    use std::io::Write;
    let line = json!({ "at": l.at, "uri": l.uri, "title": l.title, "artists": l.artists, "artistUri": l.artist_uri,
        "album": l.album, "albumUri": l.album_uri, "cover": l.cover, "ms": l.ms });
    if let Ok(mut f) = std::fs::OpenOptions::new().create(true).append(true).open(file) { let _ = writeln!(f, "{line}"); }
}

/** A line cut short by a PC switched off is left out. */
pub fn parse(text: &str) -> Vec<Listen> {
    text.lines().filter_map(|line| {
        let v: Value = serde_json::from_str(line).ok()?;
        let s = |k: &str| v[k].as_str().unwrap_or_default().to_string();
        Some(Listen { at: v["at"].as_u64()?, uri: s("uri"), title: s("title"),
            artists: v["artists"].as_array().into_iter().flatten().filter_map(|a| a.as_str().map(str::to_string)).collect(),
            artist_uri: s("artistUri"), album: s("album"), album_uri: s("albumUri"), cover: s("cover"), ms: v["ms"].as_u64().unwrap_or(0) })
    }).collect()
}

pub fn read(file: &Path) -> Vec<Listen> { parse(&std::fs::read_to_string(file).unwrap_or_default()) }

#[derive(Clone, Debug)]
pub struct Ranked { pub name: String, pub detail: String, pub image: String, pub uri: String, pub count: usize, pub minutes: u64 }

#[derive(Default, Clone)]
pub struct Stats { pub count: usize, pub minutes: u64, pub songs: Vec<Ranked>, pub artists: Vec<Ranked>, pub albums: Vec<Ranked>, pub weeks: [u64; 8], pub streak: usize, pub change: Option<i64> }

const DAY: u64 = 86_400_000;

fn rank<'a>(pairs: impl Iterator<Item = (String, &'a Listen)>, show: impl Fn(&str, &Listen) -> (String, String, String)) -> Vec<Ranked> {
    let mut groups: HashMap<String, (usize, u64, &Listen)> = HashMap::new();
    for (key, l) in pairs.filter(|(k, _)| !k.is_empty()) {
        let g = groups.entry(key).or_insert((0, 0, l));
        (g.0, g.1, g.2) = (g.0 + 1, g.1 + l.ms, l);
    }
    let mut list: Vec<Ranked> = groups.into_iter().map(|(key, (count, ms, l))| {
        let (name, detail, uri) = show(&key, l);
        Ranked { name, detail, image: l.cover.clone(), uri, count, minutes: ms / 60_000 }
    }).collect();
    list.sort_by(|a, b| (b.count, b.minutes, &a.name).cmp(&(a.count, a.minutes, &b.name)));
    list.truncate(10);
    list
}

/** `days`: 0 for everything. */
pub fn stats(all: &[Listen], days: u64, now: u64) -> Stats {
    let since = if days == 0 { 0 } else { now.saturating_sub(days * DAY) };
    let kept: Vec<&Listen> = all.iter().filter(|l| l.at >= since).collect();
    let minutes = kept.iter().map(|l| l.ms).sum::<u64>() / 60_000;
    let before = all.iter().filter(|l| days > 0 && l.at < since && l.at >= since.saturating_sub(days * DAY)).map(|l| l.ms).sum::<u64>() / 60_000;
    let mut weeks = [0; 8];
    for l in all {
        let ago = (now.saturating_sub(l.at) / (7 * DAY)) as usize;
        if ago < 8 { weeks[7 - ago] += l.ms; }
    }
    let heard: HashSet<u64> = all.iter().map(|l| l.at / DAY).collect();
    let mut day = now / DAY;
    if !heard.contains(&day) { day = day.saturating_sub(1); }
    let mut streak = 0;
    while heard.contains(&day) { streak += 1; if day == 0 { break; } day -= 1; }
    Stats {
        count: kept.len(),
        minutes,
        songs: rank(kept.iter().map(|l| (format!("{}\0{}", l.title, l.artists.join(", ")), *l)), |_, l| (l.title.clone(), l.artists.join(", "), l.uri.clone())),
        artists: rank(kept.iter().flat_map(|l| l.artists.iter().map(move |a| (a.clone(), *l))),
            |k, l| (k.to_string(), String::new(), if l.artists.first().map(String::as_str) == Some(k) { l.artist_uri.clone() } else { String::new() })),
        albums: rank(kept.iter().map(|l| (l.album.clone(), *l)), |_, l| (l.album.clone(), l.artists.first().cloned().unwrap_or_default(), l.album_uri.clone())),
        weeks: weeks.map(|ms| ms / 60_000),
        streak,
        change: (before > 0).then(|| (minutes as i64 - before as i64) * 100 / before as i64),
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn the_table_keeps_words_as_words() {
        let listen = super::Listen { at: 5, title: "=1+1; \"x\"".into(), artists: vec!["A".into()], ms: 7, ..Default::default() };
        let table = super::csv(&[listen]);
        assert!(table.ends_with("5;\"'=1+1; \"\"x\"\"\";\"A\";\"\";7\r\n"), "{table}");
    }

    use super::*;

    fn song(uri: &str) -> Listen { Listen { uri: uri.into(), title: "T".into(), artists: vec!["A".into()], album: "Al".into(), ..Default::default() } }

    #[test]
    fn a_song_counts_after_thirty_seconds_of_play_only() {
        let (a, b) = (song("spotify:track:a"), song("spotify:track:b"));
        let mut c = Counter::default();
        assert!(c.on(0, Some((&a, 200_000)), false).is_none());
        assert!(c.on(31_000, Some((&a, 200_000)), true).is_none());
        // Paused for a long while: that time is not counted.
        let done = c.on(900_000, Some((&b, 200_000)), false).expect("a counted song");
        assert_eq!((done.uri.as_str(), done.ms), ("spotify:track:a", 31_000));
        assert!(c.on(905_000, None, true).is_none(), "five seconds do not count");
    }

    #[test]
    fn stats_rank_and_compare_with_the_period_before() {
        let now = 100 * DAY;
        let at = |days_ago: u64| Listen { at: now - days_ago * DAY, ms: 120_000, ..song("x") };
        let s = stats(&[at(0), at(1), at(40)], 30, now);
        assert_eq!((s.count, s.minutes, s.streak, s.change), (2, 4, 2, Some(100)));
        assert_eq!((s.songs[0].count, s.artists[0].name.as_str(), s.weeks[7]), (2, "A", 4));
        assert_eq!(parse("{\"at\": 1, \"title\": \"T\"}\n{\"at\": 5, \"tit").len(), 1);
    }
}
