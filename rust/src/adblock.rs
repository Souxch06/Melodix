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

/// Mirrors Android AdBlock.withoutAds: redirect advance past an AD state when skip_next
/// points to a non-ad state. Invalid or unrelated JSON is returned unchanged.
pub fn without_ads(body: &str, active: bool) -> String {
    if !active || !body.contains("\"state_machine\"") { return body.to_owned(); }
    let Ok(mut root) = serde_json::from_str::<Value>(body) else { return body.to_owned() };
    let Some(machine) = root.get_mut("state_machine").and_then(Value::as_object_mut) else { return body.to_owned() };
    let Some(tracks) = machine.get("tracks").and_then(Value::as_array).cloned() else { return body.to_owned() };
    let Some(states) = machine.get_mut("states").and_then(Value::as_array_mut) else { return body.to_owned() };
    let ad_states: Vec<bool> = (0..states.len()).map(|index| {
        let Some(track_index) = states.get(index).and_then(|s| s.get("track")).and_then(Value::as_u64) else { return false };
        let Some(track) = tracks.get(track_index as usize) else { return false };
        if track.get("content_type").and_then(Value::as_str) == Some("AD") { return true; }
        let Some(meta) = track.get("metadata") else { return false };
        meta.get("is_advertisement").and_then(Value::as_bool) == Some(true)
            || meta.get("uri").and_then(Value::as_str).is_some_and(|u| u.starts_with("spotify:ad:"))
            || meta.get("ad_id").is_some_and(|v| !v.is_null() && !v.as_str().unwrap_or("").is_empty())
    }).collect();
    let mut changed = false;
    for index in 0..states.len() {
        if ad_states[index] { continue; }
        let Some(transitions) = states[index].get("transitions").and_then(Value::as_object).cloned() else { continue };
        let Some(advance) = transitions.get("advance").and_then(|v| v.get("state_index")).and_then(Value::as_u64) else { continue };
        if !ad_states.get(advance as usize).copied().unwrap_or(false) { continue; }
        let Some(skip) = transitions.get("skip_next").cloned() else { continue };
        let Some(skip_index) = skip.get("state_index").and_then(Value::as_u64) else { continue };
        if ad_states.get(skip_index as usize).copied().unwrap_or(false) { continue; }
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
    fn blocks_only_exact_hosts_and_paths() {
        assert!(is_blocked("https://adstudio-assets.scdn.co/x.mp3"));
        assert!(is_blocked("https://audio-ak.scdn.co/mp3-ad/abc"));
        assert!(is_blocked("https://www.googletagmanager.com/gtm.js?id=x"));
        assert!(!is_blocked("https://i.scdn.co/image/cover"));
        assert!(!is_blocked("https://evil.com/adstudio-assets.scdn.co/x"));
        assert!(!is_blocked("https://notadxcel.com/a"));
    }

    #[test]
    fn rewrites_only_a_real_ad_transition() {
        let body = r#"{"state_machine":{"tracks":[{"content_type":"TRACK"},{"content_type":"AD","metadata":{"uri":"spotify:ad:1"}},{"content_type":"TRACK"}],"states":[{"track":0,"transitions":{"advance":{"state_index":1},"skip_next":{"state_index":2}}},{"track":1,"transitions":{}},{"track":2,"transitions":{}}]}}"#;
        assert_eq!(without_ads(body, false), body);
        let rewritten = without_ads(body, true);
        assert!(rewritten.contains("\"advance\":{\"state_index\":2}"), "{rewritten}");
    }
}
