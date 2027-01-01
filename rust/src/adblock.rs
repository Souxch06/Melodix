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

/// Chrome Fetch URL patterns for the same rules; no catch-all interception.
pub fn patterns() -> Vec<Value> {
    let mut out = Vec::new();
    for rule in rules() {
        let suffix = rule.path.as_deref().unwrap_or("/");
        out.push(json!({ "urlPattern": format!("*://{}{}*", rule.host, suffix), "requestStage": "Request" }));
        out.push(json!({ "urlPattern": format!("*://*.{}{}*", rule.host, suffix), "requestStage": "Request" }));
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
    fn rewrites_only_a_real_ad_transition() {
        let body = r#"{"state_machine":{"tracks":[{"content_type":"TRACK"},{"content_type":"AD","metadata":{"uri":"spotify:ad:1"}},{"content_type":"TRACK"}],"states":[{"track":0,"transitions":{"advance":{"state_index":1},"skip_next":{"state_index":2}}},{"track":1,"transitions":{}},{"track":2,"transitions":{}}]}}"#;
        assert_eq!(without_ads(body, false), body);
        let rewritten = without_ads(body, true);
        assert!(rewritten.contains("\"advance\":{\"state_index\":2}"), "{rewritten}");
    }
}
