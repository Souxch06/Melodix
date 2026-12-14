# Session lifecycle of the native layer

File: `melodix-sd129/native/src/com/melodix/nativeui/MelodixNativeUi.java` (line numbers at the commit of this document).
Not tested with a real Spotify account (none available): everything below is verified on pure functions (JVM), MOCK pages (Node) and by reading the code.

## State
`sess` (0 unknown, 1 connected, 2 not connected) comes only from a read of the hidden page's own widgets (`sessionState`, HOME read ~6837). `wasIn` = the user widget was seen in this run. `outStreak` = consecutive "login button" reads while connected.

## Table
| Moment | What happens | Where |
|---|---|---|
| First launch, signed out | home read shows the login button: `sess` 0 -> 2; any cached account data is dropped; "Se connecter" (home error block / settings profile row) calls `login()`/`loginButton()`: `loginRequested`, WebView shown on Spotify's own login page, clicks the page's login button. The native layer never sees credentials. | 6837-6841, 1885, 7229 |
| Cold start | `sess` = 0: `accountStatus` returns "" (no "Non connecté", no profile claim), `failKind` gives LOADING, tap on profile row = toast "État du compte inconnu". Saved copies are shown until the first read. | 1666-1672, failKind |
| Connection completed | 2 -> 1: `accountChanged` -> `dropAccountData()` (home, library, liked marks, saved detail pages, memory + disk); `wasIn = true`. | 6838-6841, 6863 |
| Expiry while running | 1 -> 2 only after two consecutive reads (`confirmOut`); then `dropAccountData()`, F_SESSION_EXPIRED message + Se connecter; `playedHistory()/viewedHistory()` return empty while `sess == 2` (kept on disk, not shown). | 6838-6841, 1662 |
| Logout (settings) | `logout()` only clicks Spotify's own user-menu entry (engine/page does the real logout, native never touches cookies/tokens); sets `wasIn=false`; the next reads show the login button: 1 -> 2 (two reads) -> caches dropped, F_SIGNED_OUT (not "expired"). | 1894-1905 |
| Reconnect after logout | 2 -> 1: caches dropped again, `wasIn = true`; `failKind` for session 1 never returns EXPIRED/SIGNED_OUT: no stale banner. | 6838-6841 |
| Network loss / return | `NetworkCallback` sets `offline`; `failKind` returns OFFLINE first (account untouched, message says data unchanged); on regain one re-read of the open screen, at most every 10 s; the account state is never changed by this path. | 6736-6745 |
| Spotify "Something went wrong" page | `pageHealth`: `sess = 0` (unknown), backoff reload 5/10/20 s, then Réessayer only. | ~5160 |
| One item unreadable (playlist/album/artist/show) | empty read after the budget -> `readPageErr` reads <= 300 chars of the page's error text (PAGE_ERR_JS, redacted) -> FORBIDDEN / UNAVAILABLE note for that item only; account state untouched. | readPageErr, pollDetail ~5580, collectTracks ~4823 |

## Defects found and fixed
1. A read signed-out from state unknown (cold start) dropped only the library: home cache, saved playlist/album pages and liked marks of the previous account stayed and were shown signed out. Now `dropAccountData()` on every move into state 2 and on account change.
2. Saved detail pages (`detailCache`, persisted "details") were never cleared on account change: another account could see them. Fixed by the same method.
3. Played/viewed history shelves were shown to a signed-out view: hidden while `sess == 2` (data kept; the user's explicit "Effacer" still deletes it).
4. `pageText` of `failKind` was always "": FORBIDDEN/UNAVAILABLE never fired. Wired (item screens only), plus FR wording (introuvable, n'est pas disponible, accès refusé, interdit) and "not available in your country".

## What the native layer can and cannot know
Can: the page's login/user widgets, Spotify's error page text, connectivity, a few words of error text on the hidden page.
Cannot: why a token failed. HTTP 401/403/404/5xx are not visible: Spotify's page shows the same "Something went wrong" for them. A word match is UNVERIFIED wording (never observed on a real account); a playlist that is empty and titled "Forbidden" with no rows could be misread as forbidden (item only, harmless).

## External limitations (need intervention outside this layer)
- `melodix://callback` does not exist in this tree: login is web based in the engine's WebView. A native OAuth callback needs a manifest intent filter and an engine change (forbidden here).
- Token refresh and HTTP 401/403 handling live in the engine (`AndBridge.onSessionAttemptDiagnostic`) with no channel to the native layer. Proposal (not implemented): the engine appends a one-line event (kind, no token, no URL) to a file or a `LocalBroadcast`-free in-process static queue read by the native tick; the native layer would then distinguish "token refused" from "page changed" without using `AndBridge`.
