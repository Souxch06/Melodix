package com.melodix.desktop

import app.myspoti.api.Uri

private val webLink = Regex("""^(?:https?://)?open\.spotify\.com/(?:intl-[a-zA-Z-]+/)?(?:embed/)?(track|album|artist|playlist|show|episode|audiobook|user)/([A-Za-z0-9._%-]+)/?(?:[?#].*)?$""")
private val appLink = Regex("""^spotify:(track|album|artist|playlist|show|episode|audiobook|user):[A-Za-z0-9._%-]+$""")

/** The Spotify uri a pasted link names, or null when [text] is just something to search. */
internal fun pastedUri(text: String): Uri? {
    val t = text.trim()
    if (appLink.matches(t)) return t
    val m = webLink.matchEntire(t) ?: return null
    return "spotify:${m.groupValues[1]}:${m.groupValues[2]}"
}
