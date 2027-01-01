//! Lightweight network rules shared with the Android ad-block list.
use serde_json::{json, Value};
use std::sync::OnceLock;

const LIST: &str = include_str!("../../base/api-spotify/src/main/resources/bridge/page-filter.txt");

#[derive(Clone, Debug, PartialEq, Eq)]
struct Rule { host: String, path: Option<String> }

impl Rule {
    fn matches(&self, host: &str, path: &str) -> bool {
        (host == self.host || host.strip_suffix(&format!(".{}", self.host)).is_some())
            && self.path.as_ref().is_none_or(|prefix| path.starts_with(prefix))
    }
}

fn rules() -> &'static [Rule] {
    static RULES: OnceLock<Vec<Rule>> = OnceLock::new();
    RULES.get_or_init(|| {
    let mut section = "";
    let mut out = Vec::new();
    for raw in LIST.lines() {
        let line = raw.split('#').next().unwrap_or("").trim();
        if line.is_empty() { continue; }
        if line.starts_with('[') && line.ends_with(']') {
            section = if line == "[ads]" || line == "[trackers]" { line } else { "" };
            continue;
        }
        if section.is_empty() { continue; }
        let (host, path) = line.split_once('/').map_or((line, None), |(h, p)| (h, Some(format!("/{}", p))));
        out.push(Rule { host: host.to_ascii_lowercase(), path });
    }
    out
    })
}

/// Premium status from Spotify's accountAttributes GraphQL response, matching Android AccountPlan.
/// None means the response did not contain enough information; callers must fail open.
pub fn premium_from_answer(answer: &Value) -> Option<bool> {
    let account = answer.get("data")?.get("me")?.get("account")?;
    let product = account.get("product")?.as_str()?.trim().to_ascii_lowercase();
    if product.is_empty() { return None; }
    if product == "free" || product == "open" { return Some(false); }
    let ads = account.get("attributes")?.get("ads")?.as_bool()?;
    Some(!ads)
}

/// If Spotify's next transition and skip both point at an ad, return the currently
/// playing song and the real next song shown by the page. The caller must play that
/// next song just before the current one ends; show_next is display-only, not a state target.
pub fn ad_ahead(body: &str) -> Option<(String, String)> {
    let root: Value = serde_json::from_str(body).ok()?;
    let machine = root.get("state_machine")?;
    let tracks = machine.get("tracks")?.as_array()?;
    let states = machine.get("states")?.as_array()?;
    let current = integer(root.get("updated_state_ref")?.get("state_index")?)?;
    let track_at = |state: usize| -> Option<&Value> {
        let index = integer(states.get(state)?.get("track")?)?;
        tracks.get(index)
    };
    let is_ad = |state: usize| -> bool {
        let Some(track) = track_at(state) else { return false };
        track.get("content_type").and_then(Value::as_str) == Some("AD")
            || track.get("metadata").is_some_and(|m| {
                truthy_flag(m.get("is_advertisement"))
                    || m.get("uri").and_then(Value::as_str).is_some_and(|u| u.starts_with("spotify:ad:"))
                    || has_ad_id(m.get("ad_id"))
            })
    };
    if is_ad(current) { return None; }
    let transitions = states.get(current)?.get("transitions")?;
    let advance = integer(transitions.get("advance")?.get("state_index")?)?;
    if !is_ad(advance) { return None; }
    let skip = integer(transitions.get("skip_next")?.get("state_index")?)?;
    if !is_ad(skip) { return None; }
    let shown = integer(transitions.get("show_next")?.get("state_index")?)?;
    if is_ad(shown) { return None; }
    let song = track_at(current)?.get("metadata")?.get("uri")?.as_str()?.to_owned();
    let next = track_at(shown)?.get("metadata")?.get("uri")?.as_str()?.to_owned();
    (song.starts_with("spotify:track:") && next.starts_with("spotify:track:")).then_some((song, next))
}

/// True only for a host/path explicitly present in page-filter.txt.
pub fn is_blocked(url: &str) -> bool {
    let Some((scheme, rest)) = url.split_once("://") else { return false };
    if scheme != "http" && scheme != "https" { return false; }
    let authority = rest.split(['/', '?', '#']).next().unwrap_or("");
    let host = authority.rsplit('@').next().unwrap_or("").split(':').next().unwrap_or("").to_ascii_lowercase();
    if host.is_empty() { return false; }
    let path = rest.get(authority.len()..).unwrap_or("").split(['?', '#']).next().unwrap_or("");
    let path = if path.is_empty() { "/" } else { path };
    rules().iter().any(|rule| rule.matches(&host, path))
}

/// Exact audio-ad URL classes used by uSpot's uBlock-derived Spotify rules.
pub fn is_uspot_known_ad_audio_url(url: &str) -> bool {
    let Some((scheme, rest)) = url.split_once("://") else { return false };
    if scheme != "http" && scheme != "https" { return false; }
    let authority = rest.split(['/', '?', '#']).next().unwrap_or("");
    let host = authority.rsplit('@').next().unwrap_or("").split(':').next().unwrap_or("").to_ascii_lowercase();
    let path = rest.get(authority.len()..).unwrap_or("").split(['?', '#']).next().unwrap_or("/");
    ((host.ends_with(".scdn.co") || host == "scdn.co") && (path.starts_with("/mp3/") || path.starts_with("/mp3-ad/")))
        || (host == "adstudio-assets.scdn.co" && path.starts_with("/audio/"))
        || (host == "adstudio-assets.spotifycdn.com" && path.starts_with("/audio/"))
}

/// Spotify media domains widened by uSpot while the panel-scoped ad-break detector is active.
pub fn is_uspot_spotify_media_url(url: &str) -> bool {
    let Some((scheme, rest)) = url.split_once("://") else { return false };
    if scheme != "http" && scheme != "https" { return false; }
    let authority = rest.split(['/', '?', '#']).next().unwrap_or("");
    let host = authority.rsplit('@').next().unwrap_or("").split(':').next().unwrap_or("").to_ascii_lowercase();
    host == "open.spotify.com"
        || host == "scdn.co" || host.ends_with(".scdn.co")
        || host == "spotifycdn.com" || host.ends_with(".spotifycdn.com")
}

const USPOT_FIRST_PARTY_AD_HOSTS: &[&str] = &[
    "audio-ads.spotify.com", "ads-akp.spotify.com", "ads-fa.spotify.com",
    "ads-fa.scdn.co", "mp3ad.scdn.co", "adstudio-assets.scdn.co",
    "adstudio.spotify.com", "adeventtracker.spotify.com", "pixel.spotify.com",
    "pixel-static.spotify.com", "aet.spotify.com",
];
const USPOT_INSTANT_AD_DOMAINS: &[&str] = &[
    "doubleclick.net", "googlesyndication.com", "fastly-insights.com",
    "sentry.io", "2mdn.net", "adxcel.com", "amillionads.com",
];

fn uspot_host(url: &str) -> Option<String> {
    let (_, rest) = url.split_once("://")?;
    let authority = rest.split(['/', '?', '#']).next()?;
    Some(authority.rsplit('@').next()?.split(':').next()?.to_ascii_lowercase())
}

/// uSpot's built-in first-party and instant-mode ad/telemetry host rules.
pub fn is_uspot_host_ad_url(url: &str) -> bool {
    let Some(host) = uspot_host(url) else { return false };
    USPOT_FIRST_PARTY_AD_HOSTS.iter().chain(USPOT_INSTANT_AD_DOMAINS.iter()).any(|domain| {
        host == *domain || host.strip_suffix(domain).is_some_and(|prefix| prefix.ends_with('.'))
    })
}

/// uSpot lets static assets through before applying its host lists.
pub fn is_uspot_static_asset(url: &str) -> bool {
    let path = url.split_once("://").map(|(_, rest)| rest).unwrap_or(url);
    let path = path.split(['?', '#']).next().unwrap_or(path).to_ascii_lowercase();
    [".js", ".mjs", ".css", ".png", ".jpg", ".jpeg", ".gif", ".svg", ".webp", ".ico", ".woff", ".woff2", ".ttf", ".otf"]
        .iter().any(|ext| path.ends_with(ext))
}

/// Chrome Fetch URL patterns for the same rules; no catch-all interception.
pub fn patterns() -> Vec<Value> {
    let mut out = Vec::new();
    for rule in rules() {
        let suffix = rule.path.as_deref().unwrap_or("/");
        out.push(json!({ "urlPattern": format!("*://{}{}*", rule.host, suffix), "requestStage": "Request" }));
        out.push(json!({ "urlPattern": format!("*://*.{}{}*", rule.host, suffix), "requestStage": "Request" }));
    }
    // uSpot's media interception: only media resources on Spotify CDN/player hosts are paused.
    for host in ["*.scdn.co", "*.spotifycdn.com", "open.spotify.com"] {
        out.push(json!({ "urlPattern": format!("*://{host}/*"), "resourceType": "Media", "requestStage": "Request" }));
    }
    for host in USPOT_FIRST_PARTY_AD_HOSTS.iter().chain(USPOT_INSTANT_AD_DOMAINS.iter()) {
        out.push(json!({ "urlPattern": format!("*://{host}/*"), "requestStage": "Request" }));
        out.push(json!({ "urlPattern": format!("*://*.{host}/*"), "requestStage": "Request" }));
    }
    // Inspect only the Web Player's track-playback state replies, as Android's HTTP relay does.
    out.push(json!({ "urlPattern": "*://*/track-playback/v1/devices/*/state*", "requestStage": "Response" }));
    out
}

/// Spotify sometimes serializes integer indices and ad flags as JSON strings. Android's
/// JsonPrimitive.contentOrNull accepts both, so keep the same tolerant interpretation here.
fn integer(value: &Value) -> Option<usize> {
    value.as_u64().and_then(|n| usize::try_from(n).ok())
        .or_else(|| value.as_str().and_then(|s| s.parse::<usize>().ok()))
}

fn truthy_flag(value: Option<&Value>) -> bool {
    value.is_some_and(|v| v.as_bool() == Some(true)
        || v.as_str().is_some_and(|s| s.eq_ignore_ascii_case("true")))
}

fn has_ad_id(value: Option<&Value>) -> bool {
    value.is_some_and(|v| !v.is_null()
        && (v.is_number() || v.is_boolean()
            || v.as_str().is_some_and(|s| !s.trim().is_empty())))
}

/// Mirrors Android AdBlock.withoutAds: redirect advance past an AD state when skip_next
/// points to a non-ad state. Invalid or unrelated JSON is returned unchanged.
pub fn without_ads(body: &str, active: bool) -> String {
    if !active || !body.contains("\"state_machine\"") { return body.to_owned(); }
    let Ok(mut root) = serde_json::from_str::<Value>(body) else { return body.to_owned() };
    let Some(machine) = root.get_mut("state_machine").and_then(Value::as_object_mut) else { return body.to_owned() };
    let Some(tracks) = machine.get("tracks").and_then(Value::as_array).cloned() else { return body.to_owned() };
    let Some(states) = machine.get_mut("states").and_then(Value::as_array_mut) else { return body.to_owned() };
    let ad_states: Vec<bool> = (0..states.len()).map(|index| {
        let Some(track_index) = states.get(index).and_then(|s| s.get("track")).and_then(integer) else { return false };
        let Some(track) = tracks.get(track_index) else { return false };
        if track.get("content_type").and_then(Value::as_str) == Some("AD") { return true; }
        let Some(meta) = track.get("metadata") else { return false };
        truthy_flag(meta.get("is_advertisement"))
            || meta.get("uri").and_then(Value::as_str).is_some_and(|u| u.starts_with("spotify:ad:"))
            || has_ad_id(meta.get("ad_id"))
    }).collect();
    let mut changed = false;
    for index in 0..states.len() {
        if ad_states[index] { continue; }
        let Some(transitions) = states[index].get("transitions").and_then(Value::as_object).cloned() else { continue };
        let Some(advance) = transitions.get("advance").and_then(|v| v.get("state_index")).and_then(integer) else { continue };
        if !ad_states.get(advance).copied().unwrap_or(false) { continue; }
        let Some(skip) = transitions.get("skip_next").cloned() else { continue };
        let Some(skip_index) = skip.get("state_index").and_then(integer) else { continue };
        if ad_states.get(skip_index).copied().unwrap_or(false) { continue; }
        if let Some(map) = states[index].get_mut("transitions").and_then(Value::as_object_mut) {
            map.insert("advance".to_owned(), skip);
            changed = true;
        }
    }
    if changed { serde_json::to_string(&root).unwrap_or_else(|_| body.to_owned()) } else { body.to_owned() }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn account_plan_matches_android_and_fails_open_when_unknown() {
        assert_eq!(premium_from_answer(&json!({"data":{"me":{"account":{"product":"free","attributes":{"ads":true}}}}})), Some(false));
        assert_eq!(premium_from_answer(&json!({"data":{"me":{"account":{"product":"open"}}}})), Some(false));
        assert_eq!(premium_from_answer(&json!({"data":{"me":{"account":{"product":"premium","attributes":{"ads":false}}}}})), Some(true));
        assert_eq!(premium_from_answer(&json!({"data":{"me":{"account":{"product":"premium","attributes":{"ads":true}}}}})), Some(false));
        assert_eq!(premium_from_answer(&json!({"data":{"me":{"account":{"product":"premium","attributes":{}}}}})), None);
        assert_eq!(premium_from_answer(&json!({})), None);
    }

    #[test]
    fn matches_uspot_uBlock_audio_ad_rules_without_matching_cover_art() {
        assert!(is_uspot_known_ad_audio_url("https://audio-ak.scdn.co/mp3/abc"));
        assert!(is_uspot_known_ad_audio_url("https://audio-ak.scdn.co/mp3-ad/abc"));
        assert!(is_uspot_known_ad_audio_url("https://adstudio-assets.scdn.co/audio/abc"));
        assert!(is_uspot_known_ad_audio_url("https://adstudio-assets.spotifycdn.com/audio/abc"));
        assert!(!is_uspot_known_ad_audio_url("https://i.scdn.co/image/cover"));
        assert!(!is_uspot_known_ad_audio_url("https://evil.example/mp3/abc"));
        assert!(!is_uspot_known_ad_audio_url("https://adstudio-assets.scdn.co.evil.example/audio/abc"));
    }

    #[test]
    fn scopes_uspot_fallback_to_spotify_media_domains() {
        assert!(is_uspot_spotify_media_url("https://open.spotify.com/audio/x"));
        assert!(is_uspot_spotify_media_url("https://audio-ak.scdn.co/audio/x"));
        assert!(is_uspot_spotify_media_url("https://audio4-fa.spotifycdn.com/audio/x"));
        assert!(!is_uspot_spotify_media_url("https://evil.example/open.spotify.com/audio/x"));
        assert!(!is_uspot_spotify_media_url("https://spotify.com.evil.example/audio/x"));
    }

    #[test]
    fn matches_uspot_builtin_host_lists_and_leaves_static_assets_alone() {
        assert!(is_uspot_host_ad_url("https://pixel.spotify.com/collect"));
        assert!(is_uspot_host_ad_url("https://sub.ads-fa.spotify.com/collect"));
        assert!(is_uspot_host_ad_url("https://doubleclick.net/pagead/id"));
        assert!(is_uspot_host_ad_url("https://sub.sentry.io/api/123"));
        assert!(!is_uspot_host_ad_url("https://accounts.spotify.com/login"));
        assert!(!is_uspot_host_ad_url("https://doubleclick.net.evil.example/a"));
        assert!(is_uspot_static_asset("https://pixel.spotify.com/tracker.js?x=1"));
        assert!(!is_uspot_static_asset("https://pixel.spotify.com/collect"));
    }

    #[test]
    fn blocks_only_exact_hosts_and_paths() {
        assert!(is_blocked("https://adstudio-assets.scdn.co/x.mp3"));
        assert!(is_blocked("https://audio-ak.scdn.co/mp3-ad/abc"));
        assert!(is_blocked("https://www.googletagmanager.com/gtm.js?id=x"));
        assert!(!is_blocked("https://i.scdn.co/image/cover"));
        assert!(!is_blocked("https://evil.com/adstudio-assets.scdn.co/x"));
        assert!(!is_blocked("https://notadxcel.com/a"));
    }

    #[test]
    fn matches_android_string_indices_and_ad_markers() {
        let body = r#"{ "state_machine": {
            "tracks": [
                {"content_type":"TRACK"},
                {"metadata":{"is_advertisement":"true","ad_id":42}},
                {"content_type":"TRACK"}
            ],
            "states": [
                {"track":"0","transitions":{"advance":{"state_index":"1"},"skip_next":{"state_index":"2"}}},
                {"track":"1","transitions":{}},
                {"track":"2","transitions":{}}
            ]
        }}"#;
        let rewritten = without_ads(body, true);
        let value: Value = serde_json::from_str(&rewritten).unwrap();
        assert_eq!(value["state_machine"]["states"][0]["transitions"]["advance"]["state_index"], "2");
    }

    #[test]
    fn finds_real_next_song_when_both_advance_and_skip_point_to_ad() {
        let body = r#"{"updated_state_ref":{"state_index":0},"state_machine":{"tracks":[
            {"content_type":"TRACK","metadata":{"uri":"spotify:track:current"}},
            {"content_type":"AD","metadata":{"uri":"spotify:ad:break"}},
            {"content_type":"TRACK","metadata":{"uri":"spotify:track:next"}}],
            "states":[
                {"track":0,"transitions":{"advance":{"state_index":1},"skip_next":{"state_index":1},"show_next":{"state_index":2}}},
                {"track":1,"transitions":{}},
                {"track":2,"transitions":{}}
            ]}}"#;
        assert_eq!(ad_ahead(body), Some(("spotify:track:current".into(), "spotify:track:next".into())));
    }

    #[test]
    fn rewrites_only_a_real_ad_transition() {
        let body = r#"{"state_machine":{"tracks":[{"content_type":"TRACK"},{"content_type":"AD","metadata":{"uri":"spotify:ad:1"}},{"content_type":"TRACK"}],"states":[{"track":0,"transitions":{"advance":{"state_index":1},"skip_next":{"state_index":2}}},{"track":1,"transitions":{}},{"track":2,"transitions":{}}]}}"#;
        assert_eq!(without_ads(body, false), body);
        let rewritten = without_ads(body, true);
        assert!(rewritten.contains("\"advance\":{\"state_index\":2}"), "{rewritten}");
    }


    #[test]
    fn ad_ahead_rejects_non_track_uris_for_direct_ad_skip() {
        let body = r#"{"updated_state_ref":{"state_index":0},"state_machine":{"tracks":[
            {"content_type":"TRACK","metadata":{"uri":"spotify:track:current"}},
            {"content_type":"AD","metadata":{"uri":"spotify:ad:break"}},
            {"content_type":"EPISODE","metadata":{"uri":"spotify:episode:next"}}],
            "states":[
                {"track":0,"transitions":{"advance":{"state_index":1},"skip_next":{"state_index":1},"show_next":{"state_index":2}}},
                {"track":1,"transitions":{}},
                {"track":2,"transitions":{}}
            ]}}"#;
        assert_eq!(ad_ahead(body), None);
    }

    #[test]
    fn ad_ahead_rejects_incomplete_or_unsafe_transitions() {
        let cases = [
            r#"{"updated_state_ref":{"state_index":0},"state_machine":{"tracks":[{"content_type":"TRACK"},{"content_type":"AD"},{"content_type":"TRACK"}],"states":[{"track":0,"transitions":{"advance":{"state_index":1},"skip_next":{"state_index":2},"show_next":{"state_index":2}}},{"track":1},{"track":2}]}}"#,
            r#"{"updated_state_ref":{"state_index":1},"state_machine":{"tracks":[{"content_type":"TRACK"},{"content_type":"AD"},{"content_type":"TRACK"}],"states":[{"track":0,"transitions":{"advance":{"state_index":1},"skip_next":{"state_index":1},"show_next":{"state_index":2}}},{"track":1},{"track":2}]}}"#,
            r#"{"updated_state_ref":{"state_index":0},"state_machine":{"tracks":[{"content_type":"TRACK"},{"content_type":"AD"}],"states":[{"track":0,"transitions":{"advance":{"state_index":1},"skip_next":{"state_index":1},"show_next":{"state_index":1}}},{"track":1}]}}"#,
            r#"{"updated_state_ref":{"state_index":0},"state_machine":{"tracks":[{"content_type":"TRACK"},{"content_type":"AD"},{"content_type":"TRACK"}],"states":[{"track":0,"transitions":{"advance":{"state_index":1},"skip_next":{"state_index":1},"show_next":{"state_index":9}}},{"track":1},{"track":2}]}}"#,
        ];
        for body in cases { assert_eq!(ad_ahead(body), None); }
        assert_eq!(ad_ahead("not-json"), None);
    }

    #[test]
    fn rules_cover_subdomains_but_keep_path_prefixes_scoped() {
        assert!(is_blocked("https://cdn.adstudio-assets.scdn.co/audio"));
        assert!(is_blocked("https://spotifycdn.com/cdn/js/retargeting-pixels.js"));
        assert!(!is_blocked("https://spotifycdn.com/cdn/js/player.js"));
        assert!(!is_blocked("https://adstudio-assets.scdn.co.evil.example/audio"));
        assert!(!is_blocked("file:///adstudio-assets.scdn.co/audio"));
    }

    #[test]
    fn patterns_intercept_only_known_hosts_and_playback_state_responses() {
        let patterns = patterns();
        assert!(patterns.iter().any(|p| p["urlPattern"] == "*://adstudio-assets.scdn.co/*" && p["requestStage"] == "Request"));
        assert!(patterns.iter().any(|p| p["urlPattern"] == "*://*.adstudio-assets.scdn.co/*"));
        assert!(patterns.iter().any(|p| p["urlPattern"] == "*://*/track-playback/v1/devices/*/state*" && p["requestStage"] == "Response"));
        assert!(!patterns.iter().any(|p| p["urlPattern"] == "*://*/*"));
    }

    #[test]
    fn malformed_or_unrelated_playback_payloads_are_left_untouched() {
        for body in ["", "not-json", r#"{"state_machine":{}}"#, r#"{"data":{"tracks":[]}}"#] {
            assert_eq!(without_ads(body, true), body);
        }
    }

    #[test]
    fn premium_detection_is_case_and_whitespace_tolerant() {
        assert_eq!(premium_from_answer(&json!({"data":{"me":{"account":{"product":" FREE "}}}})), Some(false));
        assert_eq!(premium_from_answer(&json!({"data":{"me":{"account":{"product":"PREMIUM","attributes":{"ads":false}}}}})), Some(true));
        assert_eq!(premium_from_answer(&json!({"data":{"me":{"account":{"product":"PREMIUM","attributes":{"ads":"false"}}}}})), None);
    }
}
