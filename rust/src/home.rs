//! Spotify's answers, as the Kotlin app reads them (SpotifyMore.kt, Mappers.kt): home, library, search.

use serde_json::{json, Value};

#[derive(Clone)]
pub struct Card { pub uri: String, pub title: String, pub subtitle: String, pub image: String, /** `player.play`'s arguments. */ pub play: Value }
pub struct Shelf { pub title: String, pub cards: Vec<Card> }
#[derive(Default)]
pub struct Home { pub greeting: String, pub shelves: Vec<Shelf> }

const OPS: &str = include_str!("../../base/api-spotify/src/main/resources/spotify/gql-ops.json");

/** The account's name and picture. */
pub fn parse_profile(answer: &Value) -> (String, String) {
    let profile = &answer["data"]["me"]["profile"];
    let picture = profile["avatar"]["sources"].as_array().into_iter().flatten().max_by_key(|i| i["width"].as_u64()).and_then(|i| i["url"].as_str()).map(cover_url);
    (profile["name"].as_str().unwrap_or_default().to_string(), picture.unwrap_or_default())
}

pub fn query(name: &str, variables: Value) -> Value {
    let ops: Value = serde_json::from_str(OPS).unwrap_or_default();
    json!({ "name": name, "operation": "query", "hash": ops["operations"][name]["hash"], "variables": variables })
}

pub fn home_request(facet: &str) -> Value {
    query("home", json!({ "timeZone": "Europe/Paris", "sp_t": "", "facet": facet, "sectionItemsLimit": 10,
        "homeEndUserIntegration": "INTEGRATION_WEB_PLAYER", "includeEpisodeContentRatingsV2": true, "includeHomeChapterVideoCards": false }))
}

/** A page of the library: its root ("") or one folder, from [offset]. */
pub fn library_request(folder: &str, offset: usize) -> Value {
    let folder = (!folder.is_empty()).then_some(folder);
    query("libraryV3", json!({ "filters": [], "order": null, "textFilter": "",
        "features": ["LIKED_SONGS", "YOUR_EPISODES_V2", "PRERELEASES", "PRERELEASES_V2", "CLIPS", "EVENTS"],
        "limit": 100, "offset": offset, "flatten": false, "expandedFolders": [], "folderUri": folder, "includeFoldersWhenFlattening": true }))
}

pub fn search_request(term: &str) -> Value {
    query("searchDesktop", json!({ "searchTerm": term, "offset": 0, "limit": 20, "numberOfTopResults": 5,
        "includeAudiobooks": true, "includeAuthors": true, "includePreReleases": false,
        "includeAlbumPreReleases": false, "includeEpisodeContentRatingsV2": true }))
}

/** The "Browse all" tiles of the search page, and one category's shelves. */
pub fn categories_request() -> Value {
    query("browseAll", json!({ "pagePagination": { "offset": 0, "limit": 10 }, "sectionPagination": { "offset": 0, "limit": 99 },
        "browseEndUserIntegration": "INTEGRATION_WEB_PLAYER" }))
}

pub fn category_request(uri: &str) -> Value {
    query("browsePage", json!({ "uri": uri, "pagePagination": { "offset": 0, "limit": 10 }, "sectionPagination": { "offset": 0, "limit": 20 },
        "browseEndUserIntegration": "INTEGRATION_WEB_PLAYER", "includeEpisodeContentRatingsV2": true }))
}

/** A category is a card whose subtitle is its colour ("#rrggbb"). */
pub fn parse_categories(answer: &Value) -> Vec<Card> {
    list(&answer["data"]["browseStart"]["sections"]["items"]).flat_map(|s| list(&s["sectionItems"]["items"])).filter_map(|item| {
        let data = &item["content"]["data"];
        let c = if data["data"]["cardRepresentation"].is_object() { &data["data"]["cardRepresentation"] } else { &data["cardRepresentation"] };
        let uri = item["uri"].as_str()?;
        Some(Card { uri: uri.to_string(), title: c["title"]["transformedLabel"].as_str()?.to_string(),
            subtitle: c["backgroundColor"]["hex"].as_str().unwrap_or_default().to_string(),
            image: c["artwork"]["sources"][0]["url"].as_str().map(cover_url).unwrap_or_default(), play: Value::Null })
    }).collect()
}

/** The category's page, read as a home: its title, its shelves. */
pub fn parse_category(answer: &Value) -> Home {
    let page = &answer["data"]["browse"];
    let shelves = list(&page["sections"]["items"]).filter_map(|s| {
        let cards = list(&s["sectionItems"]["items"]).filter_map(|i| card(&i["content"])).collect();
        shelf(text(&[&s["data"]["title"]["transformedLabel"], &s["data"]["title"]["text"]]).unwrap_or_default(), cards)
    }).collect();
    Home { greeting: page["header"]["title"]["transformedLabel"].as_str().unwrap_or_default().to_string(), shelves }
}

/** The phone's bell: what the followed artists and podcasts brought out. */
pub fn news_request() -> Value { query("queryWhatsNewFeed", json!({ "offset": 0, "limit": 50, "onlyUnPlayedItems": false, "includedContentTypes": [], "includeEpisodeContentRatingsV2": true })) }

pub fn parse_news(answer: &Value) -> Vec<Card> {
    list(&answer["data"]["whatsNewFeedItems"]["items"]).filter_map(|i| card(&i["content"])).collect()
}

fn list(v: &Value) -> impl Iterator<Item = &Value> { v.as_array().into_iter().flatten() }
fn text<'a>(candidates: &[&'a Value]) -> Option<&'a str> { candidates.iter().find_map(|v| v.as_str()).filter(|s| !s.is_empty()) }

/** Spotify also names pictures by id, which no web request understands. */
pub fn cover_url(url: &str) -> String {
    if let Some(id) = url.strip_prefix("spotify:image:") { return format!("https://i.scdn.co/image/{id}"); }
    if let Some(ids) = url.strip_prefix("spotify:mosaic:") { return format!("https://mosaic.scdn.co/300/{}", ids.replace(':', "")); }
    url.to_string()
}

/** What an audiobook says under its title: how the home page recognises one. */
pub const AUDIOBOOK: &str = "Livre audio";
/** Spotify's DJ, a playlist like no other. */
pub const DJ: &str = "spotify:playlist:37i9dQZF1EYkqdzj48dyYq";

pub fn card(wrapper: &Value) -> Option<Card> {
    let d = if wrapper["data"].is_object() { &wrapper["data"] } else { wrapper };
    let uri = text(&[&d["uri"], &wrapper["_uri"], &wrapper["uri"]])?;
    let title = text(&[&d["name"], &d["profile"]["name"], &d["title"]["transformedLabel"], &d["title"]])?;
    let names = |v: &Value| list(v).filter_map(|a| text(&[&a["profile"]["name"], &a["name"]])).collect::<Vec<_>>().join(", ");
    let subtitle = match d["__typename"].as_str().unwrap_or_default() {
        "Playlist" => text(&[&d["ownerV2"]["data"]["name"], &d["description"]]).unwrap_or_default().to_string(),
        "Album" | "Track" => names(&d["artists"]["items"]),
        "Podcast" => d["publisher"]["name"].as_str().unwrap_or_default().to_string(),
        "Artist" => "Artiste".to_string(),
        "Folder" => "Dossier".to_string(),
        "Audiobook" => AUDIOBOOK.to_string(),
        "PseudoPlaylist" => d["count"].as_u64().map(|n| format!("{n} titres")).unwrap_or_default(),
        _ => String::new(),
    };
    let sources = [&d["coverArt"]["sources"], &d["visuals"]["avatarImage"]["sources"], &d["images"]["items"][0]["sources"],
        &d["albumOfTrack"]["coverArt"]["sources"], &d["image"]["sources"]];
    // The smallest picture that still fills a card.
    let image = sources.iter().find(|s| list(s).next().is_some()).and_then(|s| {
        list(s).min_by_key(|i| { let w = i["width"].as_u64().unwrap_or(640); if w >= 250 { w } else { 10_000 - w } })
    }).and_then(|i| i["url"].as_str()).map(cover_url).unwrap_or_default();
    // A song plays inside its album, so that what follows it is the rest of the album.
    let play = match d["albumOfTrack"]["uri"].as_str() {
        Some(album) => json!({ "contextUri": album, "trackUri": uri }),
        None => json!({ "contextUri": uri }),
    };
    Some(Card { uri: uri.to_string(), title: plain(title), subtitle: plain(&subtitle), image, play })
}

/** [text] without the emoji the fonts cannot draw (they showed as empty boxes), nor what is joined to them. */
pub fn plain(text: &str) -> String {
    let mut out = String::new();
    let mut joined = false;
    for c in text.chars() {
        if c == '\u{200d}' { joined = true; continue; }
        let hidden = joined || matches!(c, '\u{fe0e}' | '\u{fe0f}' | '\u{1f000}'..='\u{1fbff}');
        joined = false;
        if !hidden { out.push(c); }
    }
    out.trim().to_string()
}

fn shelf(title: &str, cards: Vec<Card>) -> Option<Shelf> { (!cards.is_empty()).then(|| Shelf { title: title.to_string(), cards }) }

/** The page's answer (`{data: {home: ...}}`); None when it holds no shelf. */
pub fn parse(answer: &Value) -> Option<Home> {
    let home = &answer["data"]["home"];
    let shelves: Vec<Shelf> = list(&home["sectionContainer"]["sections"]["items"]).filter_map(|s| {
        let cards = list(&s["sectionItems"]["items"]).filter_map(|i| card(&i["content"])).collect();
        shelf(text(&[&s["data"]["title"]["transformedLabel"], &s["data"]["title"]["text"]]).unwrap_or_default(), cards)
    }).collect();
    (!shelves.is_empty()).then(|| Home { greeting: home["greeting"]["transformedLabel"].as_str().unwrap_or_default().to_string(), shelves })
}

/** One page of the library's rows, folders included, and where the next starts if there is more. */
pub fn parse_library(answer: &Value, offset: usize) -> (Vec<Card>, Option<usize>) {
    let library = &answer["data"]["me"]["libraryV3"];
    let rows = list(&library["items"]).count();
    let total = library["totalCount"].as_u64().unwrap_or(0) as usize;
    let cards = list(&library["items"]).filter_map(|row| card(&row["item"])).collect();
    (cards, (rows > 0 && offset + rows < total).then_some(offset + rows))
}

pub fn discography_request(uri: &str) -> Value { query("queryArtistDiscographyAll", json!({ "uri": uri, "offset": 0, "limit": 100, "order": "DATE_DESC" })) }

/** Every release of an artist, the year under each. */
pub fn parse_discography(answer: &Value) -> Vec<Card> {
    list(&answer["data"]["artistUnion"]["discography"]["all"]["items"]).filter_map(|r| {
        let release = &r["releases"]["items"][0];
        let mut found = card(release)?;
        if let Some(year) = release["date"]["year"].as_u64() { found.subtitle = year.to_string(); }
        Some(found)
    }).collect()
}

pub fn parse_search(answer: &Value) -> Vec<Shelf> {
    let found = &answer["data"]["searchV2"];
    let cards = |node: &Value, key: &str| list(&node["items"]).filter_map(|i| card(if key.is_empty() { i } else { &i[key] })).collect();
    [shelf("Titres", cards(&found["tracksV2"], "item")), shelf("Artistes", cards(&found["artists"], "")),
        shelf("Albums", cards(&found["albumsV2"], "")), shelf("Playlists", cards(&found["playlists"], ""))]
        .into_iter().flatten().collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn album() -> Value {
        let sources = json!([{ "url": "big", "width": 640 }, { "url": "spotify:image:abc", "width": 300 }, { "url": "tiny", "width": 64 }]);
        json!({ "__typename": "Album", "uri": "spotify:album:1", "name": "Un album",
            "artists": { "items": [{ "profile": { "name": "A" } }] }, "coverArt": { "sources": sources } })
    }

    #[test]
    fn shelves_and_cards_are_read() {
        let items = json!([{ "content": { "data": album() } }, { "content": { "data": { "__typename": "NotFound" } } }]);
        let sections = json!([
            { "data": { "title": { "transformedLabel": "Pour vous" } }, "sectionItems": { "items": items } },
            { "data": {}, "sectionItems": { "items": [] } }
        ]);
        let answer = json!({ "data": { "home": {
            "greeting": { "transformedLabel": "Bonsoir" },
            "sectionContainer": { "sections": { "items": sections } }
        } } });
        let h = parse(&answer).unwrap();
        assert_eq!((h.greeting.as_str(), h.shelves.len(), h.shelves[0].cards.len()), ("Bonsoir", 1, 1));
        let c = &h.shelves[0].cards[0];
        assert_eq!((c.title.as_str(), c.subtitle.as_str(), c.image.as_str()), ("Un album", "A", "https://i.scdn.co/image/abc"));
        assert!(parse(&json!({})).is_none());
    }

    #[test]
    fn library_and_search_are_read() {
        let folder = json!({ "__typename": "Folder", "uri": "spotify:user:u:folder:f", "name": "Dossier" });
        let rows = json!([{ "item": { "data": album() } }, { "item": { "data": folder } }]);
        let (cards, next) = parse_library(&json!({ "data": { "me": { "libraryV3": { "totalCount": 5, "items": rows } } } }), 0);
        assert_eq!((cards.len(), cards[1].subtitle.as_str(), next), (2, "Dossier", Some(2)));
        let release = json!({ "releases": { "items": [{ "uri": "spotify:album:9", "name": "N", "date": { "year": 2020 } }] } });
        let all = parse_discography(&json!({ "data": { "artistUnion": { "discography": { "all": { "items": [release] } } } } }));
        assert_eq!(all[0].subtitle, "2020");
        let track = json!({ "__typename": "Track", "uri": "spotify:track:t", "name": "Titre", "albumOfTrack": { "uri": "spotify:album:1" } });
        let found = parse_search(&json!({ "data": { "searchV2": {
            "tracksV2": { "items": [{ "item": { "data": track } }] }, "albumsV2": { "items": [{ "data": album() }] } } } }));
        assert_eq!(found.iter().map(|s| s.title.as_str()).collect::<Vec<_>>(), ["Titres", "Albums"]);
        assert_eq!(found[0].cards[0].play, json!({ "contextUri": "spotify:album:1", "trackUri": "spotify:track:t" }));
    }

    #[test]
    fn the_account_is_read() {
        let answer = json!({ "data": { "me": { "profile": { "name": "Moi", "avatar": { "sources": [{ "url": "a", "width": 64 }, { "url": "b", "width": 300 }] } } } } });
        assert_eq!(parse_profile(&answer), ("Moi".to_string(), "b".to_string()));
        assert!(query("profileAttributes", json!({}))["hash"].is_string());
    }

    #[test]
    fn categories_are_read() {
        let card = json!({ "title": { "transformedLabel": "Pop" }, "backgroundColor": { "hex": "#8c1946" } });
        let item = json!({ "uri": "spotify:page:1", "content": { "data": { "data": { "cardRepresentation": card } } } });
        let all = parse_categories(&json!({ "data": { "browseStart": { "sections": { "items": [{ "sectionItems": { "items": [item] } }] } } } }));
        assert_eq!((all[0].title.as_str(), all[0].subtitle.as_str()), ("Pop", "#8c1946"));
    }

    #[test]
    fn undrawable_emoji_are_left_out() {
        assert_eq!(plain("Flex and chill \u{1f937}\u{200d}\u{2642}\u{fe0f}"), "Flex and chill");
        assert_eq!(plain("Été ♪"), "Été ♪");
    }

    #[test]
    fn every_request_has_its_hash() {
        for request in [home_request("music-chip"), library_request("", 0), search_request("x"), discography_request("x"), categories_request(), category_request("x"), news_request()] { assert!(request["hash"].is_string(), "{request}"); }
    }
}
