//! Artist pages, Spotify's devices, and what changes a playlist.

use crate::detail::{self, Track};
use crate::home::{card, query, Card, Shelf};
use serde_json::{json, Value};

#[derive(Default)]
pub struct Artist { pub name: String, pub listeners: u64, pub image: String, pub top: Vec<Track>, pub shelves: Vec<Shelf>, pub verified: bool, pub banner: String, pub biography: String, pub latest: Option<Card> }

pub fn artist_request(uri: &str) -> Value { query("queryArtistOverview", json!({ "uri": uri, "locale": "", "preReleaseV2": false })) }

fn list(v: &Value) -> impl Iterator<Item = &Value> { v.as_array().into_iter().flatten() }

pub fn parse_artist(answer: &Value) -> Artist {
    let a = &answer["data"]["artistUnion"];
    let discography = &a["discography"];
    let releases = |key: &str| list(&discography[key]["items"]).filter_map(|r| card(&r["releases"]["items"][0])).collect::<Vec<_>>();
    let appears = list(&a["relatedContent"]["appearsOn"]["items"]).filter_map(|r| card(&r["releases"]["items"][0])).collect::<Vec<_>>();
    let shelves: [(&str, Vec<Card>); 5] = [
        ("Sorties populaires", list(&discography["popularReleasesAlbums"]["items"]).filter_map(card).collect()),
        ("Albums", releases("albums")),
        ("Singles et EP", releases("singles")),
        ("Présent sur", appears),
        ("Les fans aiment aussi", list(&a["relatedContent"]["relatedArtists"]["items"]).filter_map(card).collect()),
    ];
    Artist {
        name: a["profile"]["name"].as_str().unwrap_or_default().to_string(),
        listeners: a["stats"]["monthlyListeners"].as_u64().unwrap_or(0),
        image: list(&a["visuals"]["avatarImage"]["sources"]).filter_map(|s| s["url"].as_str()).next().map(crate::home::cover_url).unwrap_or_default(),
        top: list(&discography["topTracks"]["items"]).filter_map(|row| detail::track(&row["track"], None, row["uid"].as_str().unwrap_or_default())).take(10).collect(),
        shelves: shelves.into_iter().filter(|s| !s.1.is_empty()).map(|(title, cards)| Shelf { title: title.to_string(), cards }).collect(),
        verified: a["onPlatformReputationTrait"]["verification"]["isVerified"] == true || a["profile"]["verified"] == true,
        banner: list(&a["headerImage"]["data"]["sources"]).filter_map(|s| s["url"].as_str()).next().map(crate::home::cover_url).unwrap_or_default(),
        biography: detail::text_only(a["profile"]["biography"]["text"].as_str().unwrap_or_default()),
        latest: card(&discography["latest"]),
    }
}

#[derive(Clone, Debug)]
pub struct Device { pub id: String, pub name: String, pub kind: String, pub active: bool }

/** A call of one of the page's own services (player-bridge.js, `service.call`). */
pub fn service(service: &str, method: &str, args: Value) -> Value { json!({ "service": service, "method": method, "args": args }) }

pub fn parse_devices(answer: &Value) -> Vec<Device> {
    list(answer).filter_map(|d| Some(Device {
        id: d["id"].as_str()?.to_string(),
        name: d["name"].as_str().unwrap_or_default().to_string(),
        kind: d["type"].as_str().unwrap_or_default().to_string(),
        active: d["isActive"] == true,
    })).collect()
}

fn mutation(name: &str, variables: Value) -> Value {
    let mut request = query(name, variables);
    request["operation"] = json!("mutation");
    request
}

pub fn add_to_playlist(playlist: &str, song: &str) -> Value {
    mutation("addToPlaylist", json!({ "playlistItemUris": [song], "playlistUri": playlist, "newPosition": { "moveType": "BOTTOM_OF_PLAYLIST", "fromUid": null } }))
}

pub fn remove_from_playlist(playlist: &str, uid: &str) -> Value { mutation("removeFromPlaylist", json!({ "playlistUri": playlist, "uids": [uid] })) }

pub fn create_playlist(name: &str) -> Value { service("RootlistAPI", "createPlaylist", json!([name, { "before": "start" }])) }

/** Takes a playlist out of the account's library, as the Web Player's own menu does. */
pub fn leave_playlist(uri: &str) -> Value { service("RootlistAPI", "remove", json!([[{ "uri": uri }]])) }

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn an_artist_page_and_the_devices_are_read() {
        let release = json!({ "uri": "spotify:album:1", "name": "Album" });
        let answer = json!({ "data": { "artistUnion": { "profile": { "name": "A" }, "stats": { "monthlyListeners": 12 },
            "discography": { "albums": { "items": [{ "releases": { "items": [release] } }] },
                "topTracks": { "items": [{ "uid": "u", "track": { "uri": "spotify:track:t", "name": "T" } }] } } } } });
        let a = parse_artist(&answer);
        assert_eq!((a.name.as_str(), a.listeners, a.top.len(), a.shelves.len(), a.shelves[0].title.as_str()), ("A", 12, 1, 1, "Albums"));
        let d = parse_devices(&json!([{ "id": "1", "name": "PC", "isActive": true }, { "name": "sans id" }]));
        assert_eq!((d.len(), d[0].active), (1, true));
    }

    #[test]
    fn what_changes_a_playlist_is_asked_as_a_change() {
        for request in [add_to_playlist("p", "s"), remove_from_playlist("p", "u")] {
            assert_eq!(request["operation"], "mutation");
            assert!(request["hash"].is_string(), "{request}");
        }
        assert!(artist_request("spotify:artist:1")["hash"].is_string());
        assert_eq!(create_playlist("Nouvelle")["args"][0], "Nouvelle");
    }

    #[test]
    fn an_artist_overview_is_read_whole() {
        let a = parse_artist(&json!({ "data": { "artistUnion": {
            "profile": { "name": "N", "verified": true, "biography": { "text": "Né à <a href=x>Aberdeen</a>" } },
            "headerImage": { "data": { "sources": [{ "url": "banner" }] } },
            "discography": { "latest": { "uri": "spotify:album:l", "name": "Dernier" } },
        } } }));
        assert_eq!((a.name.as_str(), a.verified, a.banner.as_str(), a.biography.as_str()), ("N", true, "banner", "Né à Aberdeen"));
        assert_eq!(a.latest.map(|c| c.title), Some("Dernier".to_string()));
    }
}
