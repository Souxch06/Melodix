//! Spotify's home page: what its answer holds, as the Kotlin app reads it (SpotifyMore.kt, Mappers.kt).

use serde_json::{json, Value};

pub struct Card { pub uri: String, pub title: String, pub subtitle: String, pub image: String }
pub struct Shelf { pub title: String, pub cards: Vec<Card> }
#[derive(Default)]
pub struct Home { pub greeting: String, pub shelves: Vec<Shelf> }

const OPS: &str = include_str!("../../base/api-spotify/src/main/resources/spotify/gql-ops.json");

/** The arguments of the page's `gql.query` for the home page. */
pub fn request() -> Value {
    let ops: Value = serde_json::from_str(OPS).unwrap_or_default();
    json!({ "name": "home", "operation": "query", "hash": ops["operations"]["home"]["hash"], "variables": {
        "timeZone": "Europe/Paris", "sp_t": "", "facet": "", "sectionItemsLimit": 10,
        "homeEndUserIntegration": "INTEGRATION_WEB_PLAYER",
        "includeEpisodeContentRatingsV2": true, "includeHomeChapterVideoCards": false } })
}

fn list(v: &Value) -> impl Iterator<Item = &Value> { v.as_array().into_iter().flatten() }
fn text<'a>(candidates: &[&'a Value]) -> Option<&'a str> { candidates.iter().find_map(|v| v.as_str()).filter(|s| !s.is_empty()) }

fn card(wrapper: &Value) -> Option<Card> {
    let d = if wrapper["data"].is_object() { &wrapper["data"] } else { wrapper };
    let uri = text(&[&d["uri"], &wrapper["_uri"], &wrapper["uri"]])?;
    let title = text(&[&d["name"], &d["profile"]["name"], &d["title"]["transformedLabel"], &d["title"]])?;
    let names = |v: &Value| list(v).filter_map(|a| text(&[&a["profile"]["name"], &a["name"]])).collect::<Vec<_>>().join(", ");
    let subtitle = match d["__typename"].as_str().unwrap_or_default() {
        "Playlist" => text(&[&d["ownerV2"]["data"]["name"], &d["description"]]).unwrap_or_default().to_string(),
        "Album" | "Track" => names(&d["artists"]["items"]),
        "Podcast" => d["publisher"]["name"].as_str().unwrap_or_default().to_string(),
        "Artist" => "Artiste".to_string(),
        _ => String::new(),
    };
    let sources = [&d["coverArt"]["sources"], &d["visuals"]["avatarImage"]["sources"], &d["images"]["items"][0]["sources"],
        &d["albumOfTrack"]["coverArt"]["sources"], &d["image"]["sources"]];
    // The smallest picture that still fills a card.
    let image = sources.iter().find(|s| list(s).next().is_some()).and_then(|s| {
        list(s).min_by_key(|i| { let w = i["width"].as_u64().unwrap_or(640); if w >= 250 { w } else { 10_000 - w } })
    }).and_then(|i| i["url"].as_str()).unwrap_or_default();
    Some(Card { uri: uri.to_string(), title: title.to_string(), subtitle, image: image.to_string() })
}

/** The page's answer (`{data: {home: ...}}`); None when it holds no shelf. */
pub fn parse(answer: &Value) -> Option<Home> {
    let home = &answer["data"]["home"];
    let shelves: Vec<Shelf> = list(&home["sectionContainer"]["sections"]["items"]).filter_map(|s| {
        let cards: Vec<Card> = list(&s["sectionItems"]["items"]).filter_map(|i| card(&i["content"])).collect();
        let title = text(&[&s["data"]["title"]["transformedLabel"], &s["data"]["title"]["text"]]).unwrap_or_default();
        (!cards.is_empty()).then(|| Shelf { title: title.to_string(), cards })
    }).collect();
    (!shelves.is_empty()).then(|| Home { greeting: home["greeting"]["transformedLabel"].as_str().unwrap_or_default().to_string(), shelves })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn shelves_and_cards_are_read() {
        let sources = json!([{ "url": "big", "width": 640 }, { "url": "right", "width": 300 }, { "url": "tiny", "width": 64 }]);
        let album = json!({ "__typename": "Album", "uri": "spotify:album:1", "name": "Un album",
            "artists": { "items": [{ "profile": { "name": "A" } }] }, "coverArt": { "sources": sources } });
        let items = json!([{ "content": { "data": album } }, { "content": { "data": { "__typename": "NotFound" } } }]);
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
        assert_eq!((c.title.as_str(), c.subtitle.as_str(), c.image.as_str()), ("Un album", "A", "right"));
        assert!(parse(&json!({})).is_none());
        assert!(request()["hash"].is_string());
    }
}
