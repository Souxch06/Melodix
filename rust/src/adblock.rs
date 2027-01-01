//! uSpot-derived Spotify Web Player ad-blocking rules for the Windows CDP client.
use serde_json::{json, Value};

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

fn host_from_url(url: &str) -> Option<String> {
    let (scheme, rest) = url.split_once("://")?;
    if scheme != "http" && scheme != "https" { return None; }
    let authority = rest.split(['/', '?', '#']).next()?;
    let host = authority.rsplit('@').next()?.split(':').next()?.to_ascii_lowercase();
    (!host.is_empty()).then_some(host)
}

/// Premium status from Spotify's accountAttributes GraphQL response. Unknown means fail open.
pub fn premium_from_answer(answer: &Value) -> Option<bool> {
    let account = answer.get("data")?.get("me")?.get("account")?;
    let product = account.get("product")?.as_str()?.trim().to_ascii_lowercase();
    if product.is_empty() { return None; }
    if product == "free" || product == "open" { return Some(false); }
    let ads = account.get("attributes")?.get("ads")?.as_bool()?;
    Some(!ads)
}

/// uBlock Origin's four Spotify Web Player audio-ad URL classes, as used by uSpot.
pub fn is_uspot_known_ad_audio_url(url: &str) -> bool {
    let Some(host) = host_from_url(url) else { return false };
    let rest = url.split_once("://").map(|(_, rest)| rest).unwrap_or("");
    let authority = rest.split(['/', '?', '#']).next().unwrap_or("");
    let path = rest.get(authority.len()..).unwrap_or("/").split(['?', '#']).next().unwrap_or("/");
    ((host.ends_with(".scdn.co") || host == "scdn.co") && (path.starts_with("/mp3/") || path.starts_with("/mp3-ad/")))
        || ((host.ends_with(".spotifycdn.com") || host == "spotifycdn.com") && path.starts_with("/audio/"))
        || host == "adstudio-assets.scdn.co"
}

/// Spotify media domains uSpot widens to during a detected ad break.
pub fn is_uspot_spotify_media_url(url: &str) -> bool {
    let Some(host) = host_from_url(url) else { return false };
    host == "open.spotify.com" || host == "scdn.co" || host.ends_with(".scdn.co")
        || host == "spotifycdn.com" || host.ends_with(".spotifycdn.com")
}

/// Built-in first-party Spotify ad hosts plus uSpot's seven instant-mode ad domains.
pub fn is_uspot_host_ad_url(url: &str) -> bool {
    let Some(host) = host_from_url(url) else { return false };
    USPOT_FIRST_PARTY_AD_HOSTS.iter().chain(USPOT_INSTANT_AD_DOMAINS.iter()).any(|domain| {
        host == *domain || host.strip_suffix(*domain).is_some_and(|prefix| prefix.ends_with('.'))
    })
}

/// Exact uSpot static-asset exit: jpg, jpeg, png, js, css, svg, json, woff, woff2.
pub fn is_uspot_static_asset(url: &str) -> bool {
    let Some((_, rest)) = url.split_once("://") else { return false };
    let authority = rest.split(['/', '?', '#']).next().unwrap_or("");
    let path = rest.get(authority.len()..).unwrap_or("").split(['?', '#']).next().unwrap_or("").to_ascii_lowercase();
    [".jpg", ".jpeg", ".png", ".js", ".css", ".svg", ".json", ".woff", ".woff2"]
        .iter().any(|ext| path.ends_with(ext))
}

/// Validate and deduplicate ad-audio IDs from the upstream page hook (maximum 32).
pub fn sanitize_ad_audio_ids(value: &Value) -> Vec<String> {
    let Some(values) = value.as_array() else { return Vec::new() };
    let mut out = Vec::<String>::new();
    for value in values.iter().take(128) {
        let Some(id) = value.as_str() else { continue };
        if (8..=128).contains(&id.len())
            && id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
            && !out.iter().any(|seen| seen.as_str() == id) {
            out.push(id.to_owned());
            if out.len() == 32 { break; }
        }
    }
    out
}

/// CDP Fetch patterns corresponding to uSpot's built-in rules. No catch-all interception.
pub fn patterns() -> Vec<Value> {
    let mut out = Vec::new();
    for host in ["*.scdn.co", "scdn.co", "*.spotifycdn.com", "spotifycdn.com", "open.spotify.com"] {
        out.push(json!({ "urlPattern": format!("*://{host}/*"), "resourceType": "Media", "requestStage": "Request" }));
    }
    for host in USPOT_FIRST_PARTY_AD_HOSTS.iter().chain(USPOT_INSTANT_AD_DOMAINS.iter()) {
        out.push(json!({ "urlPattern": format!("*://{host}/*"), "requestStage": "Request" }));
        out.push(json!({ "urlPattern": format!("*://*.{host}/*"), "requestStage": "Request" }));
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn account_plan_matches_free_premium_and_unknown() {
        assert_eq!(premium_from_answer(&json!({"data":{"me":{"account":{"product":"free","attributes":{"ads":true}}}}})), Some(false));
        assert_eq!(premium_from_answer(&json!({"data":{"me":{"account":{"product":"open"}}}})), Some(false));
        assert_eq!(premium_from_answer(&json!({"data":{"me":{"account":{"product":"premium","attributes":{"ads":false}}}}})), Some(true));
        assert_eq!(premium_from_answer(&json!({"data":{"me":{"account":{"product":"premium","attributes":{"ads":true}}}}})), Some(false));
        assert_eq!(premium_from_answer(&json!({})), None);
    }

    #[test]
    fn matches_the_four_upstream_uBlock_audio_rules_only() {
        assert!(is_uspot_known_ad_audio_url("https://audio-ak.scdn.co/mp3/abc"));
        assert!(is_uspot_known_ad_audio_url("https://audio-ak.scdn.co/mp3-ad/abc"));
        assert!(is_uspot_known_ad_audio_url("https://adstudio-assets.scdn.co/any/path"));
        assert!(is_uspot_known_ad_audio_url("https://audio4-fa.spotifycdn.com/audio/abc"));
        assert!(!is_uspot_known_ad_audio_url("https://i.scdn.co/image/cover"));
        assert!(!is_uspot_known_ad_audio_url("https://evil.example/mp3/abc"));
        assert!(!is_uspot_known_ad_audio_url("https://adstudio-assets.scdn.co.evil.example/audio/abc"));
    }

    #[test]
    fn scopes_ad_break_fallback_to_spotify_media_hosts() {
        assert!(is_uspot_spotify_media_url("https://open.spotify.com/audio/x"));
        assert!(is_uspot_spotify_media_url("https://audio-ak.scdn.co/audio/x"));
        assert!(is_uspot_spotify_media_url("https://audio4-fa.spotifycdn.com/audio/x"));
        assert!(!is_uspot_spotify_media_url("https://evil.example/open.spotify.com/audio/x"));
        assert!(!is_uspot_spotify_media_url("https://spotify.com.evil.example/audio/x"));
    }

    #[test]
    fn matches_upstream_first_party_and_instant_hosts() {
        assert!(is_uspot_host_ad_url("https://pixel.spotify.com/collect"));
        assert!(is_uspot_host_ad_url("https://sub.ads-fa.spotify.com/collect"));
        assert!(is_uspot_host_ad_url("https://doubleclick.net/pagead/id"));
        assert!(is_uspot_host_ad_url("https://sub.sentry.io/api/123"));
        assert!(!is_uspot_host_ad_url("https://accounts.spotify.com/login"));
        assert!(!is_uspot_host_ad_url("https://doubleclick.net.evil.example/a"));
    }

    #[test]
    fn preserves_upstream_static_asset_exceptions() {
        assert!(is_uspot_static_asset("https://pixel.spotify.com/tracker.js?x=1"));
        assert!(is_uspot_static_asset("https://pixel.spotify.com/font.woff2"));
        assert!(is_uspot_static_asset("https://pixel.spotify.com/meta.json"));
        assert!(!is_uspot_static_asset("https://pixel.spotify.com/collect"));
        assert!(!is_uspot_static_asset("https://pixel.spotify.com/image.webp"));
    }

    #[test]
    fn sanitizes_ad_audio_ids_from_the_page_hook() {
        let ids = sanitize_ad_audio_ids(&json!(["12345678", "bad id", "12345678", "abcdefgh_1", "x", 42, "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-more-than-128-characters-abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"]));
        assert_eq!(ids, vec!["12345678".to_owned(), "abcdefgh_1".to_owned()]);
        assert!(sanitize_ad_audio_ids(&json!(null)).is_empty());
    }

    #[test]
    fn cdp_patterns_cover_only_upstream_hosts_and_media_domains() {
        let p = patterns();
        assert!(p.iter().any(|v| v["urlPattern"] == "*://pixel.spotify.com/*"));
        assert!(p.iter().any(|v| v["urlPattern"] == "*://*.doubleclick.net/*"));
        assert!(p.iter().any(|v| v["urlPattern"] == "*://*.scdn.co/*" && v["resourceType"] == "Media"));
        assert!(!p.iter().any(|v| v["urlPattern"] == "*://*/*"));
        assert!(!p.iter().any(|v| v["urlPattern"].as_str().unwrap_or("").contains("track-playback")));
    }
}
