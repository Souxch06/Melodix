//! Songs: a playlist's, an album's, the liked ones, the queue, and a song's words.

use crate::home::{cover_url, query};
use serde_json::{json, Value};

#[derive(Clone, Default, PartialEq, Debug)]
pub struct Track { pub uri: String, pub uid: String, pub title: String, pub artists: String, pub album: String, pub image: String, pub ms: u64, pub album_uri: String, pub artist_uri: String, pub explicit: bool }

/** One page of a list: its songs, and where the next starts if there is more. */
#[derive(Default)]
pub struct Page { pub tracks: Vec<Track>, pub next: Option<usize> }

const PAGE: usize = 100;
/** The first page of a list is smaller, to be on screen sooner. */
const FIRST: usize = 50;

/** What a playlist says of itself: who made it, their picture, and its description. */
#[derive(Default, Clone)]
pub struct About { pub owner: String, pub image: String, pub description: String }

pub fn about(answer: &Value) -> About {
    let p = &answer["data"]["playlistV2"];
    let words = text_only(p["description"].as_str().unwrap_or_default());
    let owner = &p["ownerV2"]["data"];
    About { owner: owner["name"].as_str().unwrap_or_default().to_string(), image: picture(&owner["avatar"]["sources"]), description: words }
}

/** [html] without its links and escaped marks: only its words are shown. */
pub fn text_only(html: &str) -> String {
    let mut words = String::new();
    let mut tag = false;
    for c in html.chars() {
        match c { '<' => tag = true, '>' => tag = false, c if !tag => words.push(c), _ => {} }
    }
    words.replace("&#x27;", "'").replace("&#39;", "'").replace("&quot;", "\"").replace("&#x2F;", "/").replace("&amp;", "&").trim().to_string()
}

/** The songs Spotify suggests under a playlist, as its own page answers them. */
pub fn parse_recommended(answer: &Value) -> Vec<Track> {
    let text = |v: &Value| v.as_str().unwrap_or_default().to_string();
    answer.as_array().into_iter().flatten().filter_map(|t| {
        let uri = t["originalId"].as_str().map(str::to_string).or_else(|| t["id"].as_str().map(|id| format!("spotify:track:{id}")))?;
        Some(Track {
            uri,
            title: crate::home::plain(t["name"].as_str()?),
            artists: t["artists"].as_array().into_iter().flatten().filter_map(|a| a["name"].as_str()).collect::<Vec<_>>().join(", "),
            album: text(&t["album"]["name"]),
            image: crate::home::cover_url(t["album"]["imageUrl"].as_str().or(t["album"]["largeImageUrl"].as_str()).unwrap_or_default()),
            ms: t["duration"].as_u64().unwrap_or(0),
            explicit: t["explicit"] == true,
            ..Default::default()
        })
    }).collect()
}

/** Playlists, albums and the liked songs can be opened; artists and the rest only play. */
pub fn opens(uri: &str) -> bool { uri.contains(":playlist:") || uri.contains(":album:") || uri.contains(":collection") || uri.contains(":show:") }

pub fn request(uri: &str, offset: usize) -> Value {
    let limit = if offset == 0 { FIRST } else { PAGE };
    if uri.contains(":show:") {
        query("queryPodcastEpisodes", json!({ "uri": uri, "offset": offset, "limit": 50, "includeEpisodeContentRatingsV2": true }))
    } else if uri.contains(":album:") {
        query("getAlbum", json!({ "uri": uri, "locale": "", "offset": offset, "limit": limit }))
    } else if uri.contains(":collection") {
        query("fetchLibraryTracks", json!({ "offset": offset, "limit": limit }))
    } else {
        query("fetchPlaylistContents", json!({ "uri": uri, "offset": offset, "limit": limit, "includeEpisodeContentRatingsV2": true }))
    }
}

fn list(v: &Value) -> impl Iterator<Item = &Value> { v.as_array().into_iter().flatten() }
fn names(v: &Value) -> String { list(&v["items"]).filter_map(|a| a["profile"]["name"].as_str().or(a["name"].as_str())).collect::<Vec<_>>().join(", ") }
fn picture(sources: &Value) -> String {
    let small = list(sources).min_by_key(|i| { let w = i["width"].as_u64().unwrap_or(640); if w >= 64 { w } else { 10_000 - w } });
    small.and_then(|i| i["url"].as_str()).map(cover_url).unwrap_or_default()
}

pub fn track(d: &Value, uri: Option<&str>, uid: &str) -> Option<Track> {
    let uri = d["uri"].as_str().or(uri)?;
    Some(Track {
        uri: uri.to_string(),
        uid: uid.to_string(),
        title: crate::home::plain(d["name"].as_str()?),
        artists: names(&d["artists"]),
        album: d["albumOfTrack"]["name"].as_str().unwrap_or_default().to_string(),
        image: picture(&d["albumOfTrack"]["coverArt"]["sources"]),
        ms: d["duration"]["totalMilliseconds"].as_u64().or(d["trackDuration"]["totalMilliseconds"].as_u64()).unwrap_or(0),
        album_uri: d["albumOfTrack"]["uri"].as_str().unwrap_or_default().to_string(),
        artist_uri: d["artists"]["items"][0]["uri"].as_str().unwrap_or_default().to_string(),
        explicit: d["contentRating"]["label"] == "EXPLICIT",
    })
}

/** The answer to [request]; [offset] is what was asked. */
pub fn parse(uri: &str, offset: usize, answer: &Value) -> Page {
    let (node, cover) = if uri.contains(":album:") {
        let a = &answer["data"]["albumUnion"];
        (&a["tracksV2"], picture(&a["coverArt"]["sources"]))
    } else if uri.contains(":collection") {
        (&answer["data"]["me"]["library"]["tracks"], String::new())
    } else {
        (&answer["data"]["playlistV2"]["content"], String::new())
    };
    if uri.contains(":show:") { return episodes(&answer["data"]["podcastUnionV2"]["episodesV2"], offset); }
    let rows = list(&node["items"]).count();
    let tracks = list(&node["items"]).filter_map(|row| {
        let uid = row["uid"].as_str().unwrap_or_default();
        let mut t = if uri.contains(":album:") { track(&row["track"], None, uid) }
            else if uri.contains(":collection") { track(&row["track"]["data"], row["track"]["_uri"].as_str(), uid) }
            else { track(&row["itemV2"]["data"], None, uid) }?;
        // An album's own rows carry no cover: they take the album's.
        if t.image.is_empty() { t.image = cover.clone(); }
        Some(t)
    }).collect();
    let total = node["totalCount"].as_u64().unwrap_or(0) as usize;
    Page { tracks, next: (rows > 0 && offset + rows < total).then_some(offset + rows) }
}

/** A podcast's episodes, shown as songs: the date where the artists go. */
fn episodes(node: &Value, offset: usize) -> Page {
    let rows = list(&node["items"]).count();
    let tracks = list(&node["items"]).filter_map(|row| {
        let d = &row["entity"]["data"];
        Some(Track {
            uri: d["uri"].as_str().or(row["entity"]["_uri"].as_str())?.to_string(),
            uid: String::new(),
            title: d["name"].as_str()?.to_string(),
            artists: d["releaseDate"]["isoString"].as_str().unwrap_or_default().chars().take(10).collect(),
            album: String::new(),
            image: picture(&d["coverArt"]["sources"]),
            ms: d["duration"]["totalMilliseconds"].as_u64().unwrap_or(0),
            ..Default::default()
        })
    }).collect();
    let total = node["totalCount"].as_u64().unwrap_or(0) as usize;
    Page { tracks, next: (rows > 0 && offset + rows < total).then_some(offset + rows) }
}

#[derive(Default)]
pub struct Queue { pub current: Option<Track>, pub next: Vec<Track> }

/** The page script's own shape of a song (player-bridge.js, `track`). */
fn played(v: &Value) -> Option<Track> {
    if v["kind"] == "ad" { return None; }
    Some(Track {
        explicit: v["explicit"] == true,
        uri: v["uri"].as_str()?.to_string(),
        uid: v["uid"].as_str().unwrap_or_default().to_string(),
        title: v["name"].as_str().unwrap_or_default().to_string(),
        artists: list(&v["artists"]).filter_map(|a| a["name"].as_str()).collect::<Vec<_>>().join(", "),
        album: v["album"]["name"].as_str().unwrap_or_default().to_string(),
        image: cover_url(v["image"].as_str().unwrap_or_default()),
        ms: v["durationMs"].as_u64().unwrap_or(0),
        album_uri: v["album"]["uri"].as_str().unwrap_or_default().to_string(),
        artist_uri: v["artists"][0]["uri"].as_str().unwrap_or_default().to_string(),
    })
}

pub fn parse_queue(v: &Value) -> Queue {
    Queue { current: played(&v["current"]), next: list(&v["queued"]).chain(list(&v["nextUp"])).filter_map(played).take(60).collect() }
}

#[derive(Clone, Default)]
pub struct Lyrics { /** (start in ms, words); unsynced words all start at 0. */ pub lines: Vec<(u64, String)>, pub synced: bool }

/** `[mm:ss.cc] words` lines. */
fn timed(lrc: &str) -> Vec<(u64, String)> {
    lrc.lines().filter_map(|l| {
        let (stamp, words) = l.strip_prefix('[')?.split_once(']')?;
        let (min, sec) = stamp.split_once(':')?;
        let ms = min.parse::<u64>().ok()? * 60_000 + (sec.parse::<f64>().ok()? * 1000.0) as u64;
        Some((ms, words.trim().to_string()))
    }).collect()
}

pub fn read_lyrics(answer: &Value) -> Lyrics {
    let synced = timed(answer["syncedLyrics"].as_str().unwrap_or_default());
    if !synced.is_empty() { return Lyrics { lines: synced, synced: true }; }
    Lyrics { lines: answer["plainLyrics"].as_str().unwrap_or_default().lines().map(|l| (0, l.to_string())).collect(), synced: false }
}

/** LRCLIB, as the Kotlin app asks it: the title and the first artist, nothing else. */
pub fn fetch_lyrics(title: &str, artists: &str) -> Lyrics {
    let artist = artists.split(", ").next().unwrap_or_default();
    let answer = ureq::get("https://lrclib.net/api/get").query("track_name", title).query("artist_name", artist)
        .timeout(std::time::Duration::from_secs(10)).call().ok().and_then(|r| r.into_string().ok());
    answer.and_then(|s| serde_json::from_str::<Value>(&s).ok()).map(|v| read_lyrics(&v)).unwrap_or_default()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn each_kind_of_list_is_read_with_its_next_page() {
        let song = json!({ "uri": "spotify:track:1", "name": "Titre", "artists": { "items": [{ "profile": { "name": "A" } }] }, "duration": { "totalMilliseconds": 61000 } });
        let album = json!({ "data": { "albumUnion": { "coverArt": { "sources": [{ "url": "c", "width": 64 }] },
            "tracksV2": { "totalCount": 2, "items": [{ "track": song }] } } } });
        let p = parse("spotify:album:x", 0, &album);
        assert_eq!((p.tracks[0].artists.as_str(), p.tracks[0].image.as_str(), p.tracks[0].ms, p.next), ("A", "c", 61000, Some(1)));
        let playlist = json!({ "data": { "playlistV2": { "content": { "totalCount": 1, "items": [{ "uid": "u", "itemV2": { "data": song } }] } } } });
        let p = parse("spotify:playlist:x", 0, &playlist);
        assert_eq!((p.tracks[0].uid.as_str(), p.next), ("u", None));
        let liked = json!({ "data": { "me": { "library": { "tracks": { "totalCount": 1, "items": [{ "track": { "_uri": "spotify:track:9", "data": { "name": "L" } } }] } } } } });
        assert_eq!(parse("spotify:collection:tracks", 0, &liked).tracks[0].uri, "spotify:track:9");
        for uri in ["spotify:album:x", "spotify:playlist:x", "spotify:collection:tracks"] { assert!(request(uri, 0)["hash"].is_string(), "{uri}"); }
        assert!(opens("spotify:album:x") && !opens("spotify:artist:x"));
        let episode = json!({ "entity": { "data": { "uri": "spotify:episode:1", "name": "Ep", "releaseDate": { "isoString": "2026-01-02T00:00:00Z" } } } });
        let show = json!({ "data": { "podcastUnionV2": { "episodesV2": { "totalCount": 1, "items": [episode] } } } });
        assert_eq!(parse("spotify:show:x", 0, &show).tracks[0].artists, "2026-01-02");
        assert!(request("spotify:show:x", 0)["hash"].is_string());
    }

    #[test]
    fn queue_leaves_ads_out_and_lyrics_are_timed() {
        let q = parse_queue(&json!({ "current": { "uri": "a", "name": "A" }, "queued": [{ "uri": "b", "kind": "ad" }], "nextUp": [{ "uri": "c", "name": "C" }] }));
        assert_eq!((q.current.unwrap().title.as_str(), q.next.len()), ("A", 1));
        let l = read_lyrics(&json!({ "syncedLyrics": "[00:01.50] un\n[01:00.00] deux" }));
        assert_eq!((l.synced, l.lines), (true, vec![(1500, "un".to_string()), (60000, "deux".to_string())]));
        assert!(!read_lyrics(&json!({ "plainLyrics": "un" })).synced);
    }

    #[test]
    fn a_playlist_tells_who_made_it_and_suggests_songs() {
        let a = super::about(&json!({ "data": { "playlistV2": { "description": "Du <a href=spotify:x>calme</a> &amp; du son", "ownerV2": { "data": { "name": "Souxch" } } } } }));
        assert_eq!((a.owner.as_str(), a.description.as_str()), ("Souxch", "Du calme & du son"));
        let r = super::parse_recommended(&json!([{ "id": "abc", "name": "N", "artists": [{ "name": "A" }, { "name": "B" }], "duration": 61000 }]));
        assert_eq!((r[0].uri.as_str(), r[0].artists.as_str(), r[0].ms), ("spotify:track:abc", "A, B", 61000));
    }
}
