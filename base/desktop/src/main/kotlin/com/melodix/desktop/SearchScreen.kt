package com.melodix.desktop

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.SearchResults
import app.myspoti.api.Track
import app.myspoti.spotify.SpotifyApi
import kotlinx.coroutines.launch


@Composable
internal fun SearchScreen(api: SpotifyApi, onOpen: (DesktopRoute) -> Unit, onOpenLyrics: (Track) -> Unit) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<SearchResults?>(null) }
    var loading by remember { mutableStateOf(false) }
    var kind by remember { mutableStateOf("ALL") }
    val scope = rememberCoroutineScope()
    val current = currentTrackUri(api)

    fun runSearch() {
        val q = query.trim()
        if (q.isEmpty()) { results = null; return }
        loading = true
        scope.launch {
            results = runCatching { api.search.all(q, limit = 20) }.getOrNull()
            loading = false
        }
    }

    Column(Modifier.fillMaxSize().padding(top = 16.dp)) {
        PageTitle("Recherche")
        Row(Modifier.padding(horizontal = Gutter), verticalAlignment = Alignment.CenterVertically) {
            // A text field whose placeholder shows until the user types. Enter runs the search too.
            var text by remember { mutableStateOf(query) }
            androidx.compose.foundation.layout.Box(
                Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).background(Panel2)
                    .padding(horizontal = 18.dp, vertical = 12.dp),
            ) {
                if (text.isEmpty()) Text("Que souhaitez-vous écouter ?", color = TextSecondary, fontSize = 15.sp)
                BasicTextField(
                    value = text,
                    onValueChange = { text = it; query = it; if (it.isBlank()) results = null },
                    textStyle = androidx.compose.ui.text.TextStyle(color = TextPrimary, fontSize = 15.sp),
                    cursorBrush = SolidColor(Accent),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { runSearch() }),
                )
            }
            Spacer(Modifier.width(12.dp))
            Button(onClick = { runSearch() }) { Text("Rechercher") }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Gutter, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (k in listOf("ALL", "TRACK", "ARTISTS", "ALBUMS", "PLAYLISTS")) Chip(if (k == "TRACK") "Titres" else frKind(k), k == kind) { kind = k }
        }
        when {
            loading -> MessageBox("Recherche…")
            query.isNotBlank() && results == null -> MessageBox("Aucun résultat, ou la recherche a échoué.")
            results != null -> {
                val r = results!!
                LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if ((kind == "ALL" || kind == "TRACK") && r.tracks.items.isNotEmpty()) {
                        item { SectionTitle("Titres") }
                        items(r.tracks.items) { track ->
                            TrackRow(track, playing = track.uri == current) { scope.launch { runCatching { api.player.play(track.uri) } } }
                        }
                    }
                    if ((kind == "ALL" || kind == "ALBUMS") && r.albums.items.isNotEmpty()) {
                        item { SectionTitle("Albums") }
                        items(r.albums.items) { album ->
                            AlbumRow(album) { onOpen(DesktopRoute.AlbumDetail(album.uri)) }
                        }
                    }
                    if ((kind == "ALL" || kind == "PLAYLISTS") && r.playlists.items.isNotEmpty()) {
                        item { SectionTitle("Playlists") }
                        items(r.playlists.items) { playlist ->
                            PlaylistRow(playlist) { onOpen(routeFor(playlist.uri, playlist.name)) }
                        }
                    }
                    if ((kind == "ALL" || kind == "ARTISTS") && r.artists.items.isNotEmpty()) {
                        item { SectionTitle("Artistes") }
                        items(r.artists.items) { artist ->
                            ArtistRow(artist) { onOpen(DesktopRoute.ArtistDetail(artist.uri)) }
                        }
                    }
                }
            }
        }
    }
}
