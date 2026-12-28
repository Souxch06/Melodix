package com.melodix.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

private var radioCountry by pref("radio.country", Locale.getDefault().country)

/** Live radio: the favourites, the stations of a country, a genre or a search. */
@Composable
internal fun RadioScreen(onBack: () -> Unit) {
    val nav = LocalNav.current
    var query by remember { mutableStateOf("") }
    var genre by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<RadioStation>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var tries by remember { mutableStateOf(0) }
    var picking by remember { mutableStateOf(false) }
    var drawing by remember { mutableStateOf(false) }
    val countries by produceState(emptyList<String>(), tries) { value = runCatching { RadioBrowser.countries() }.getOrDefault(emptyList()) }
    val genres by produceState(emptyList<String>(), tries) { value = runCatching { RadioBrowser.genres() }.getOrDefault(emptyList()) }
    LaunchedEffect(query, genre, radioCountry, tries) {
        failed = false
        found = null
        if (query.isNotBlank()) delay(400)
        // A name is looked for everywhere: its country is not always the one it is listened to from.
        try { found = RadioBrowser.search(query, if (query.isBlank()) radioCountry else "", genre) } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
    }
    fun play(station: RadioStation) = nav.scope.act {
        LocalAudio.start(nav.api.player, listOf(station.entry()))
        nav.scope.launch { RadioBrowser.click(station) }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding) {
        item {
            BackHead("Radio en direct", "Stations de radio internet, depuis l’annuaire gratuit radio-browser.info", onBack) {
                Chip(if (drawing) "Recherche…" else "Au hasard", false) {
                    if (!drawing) nav.scope.act {
                        drawing = true
                        try {
                            play(RadioBrowser.random().first())
                        } finally { drawing = false }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextInput(query, "Rechercher des stations", Modifier.weight(1f)) { query = it }
                Box(Modifier.padding(start = 12.dp)) {
                    Chip((if (radioCountry.isEmpty()) "Tous les pays" else countryName(radioCountry)) + " ▾", false) { picking = true }
                    DropdownMenu(picking, { picking = false }, Modifier.heightIn(max = 420.dp), shape = RoundedCornerShape(14.dp), containerColor = Panel2) {
                        MenuItem("Tous les pays") { radioCountry = ""; picking = false }
                        countries.forEach { code -> MenuItem(countryName(code)) { radioCountry = code; picking = false } }
                    }
                }
            }
            if (genres.isNotEmpty()) Chips(genres, genre) { genre = if (it == genre) "" else it }
        }
        val kept = RadioFavorites.list
        if (query.isBlank() && genre.isEmpty() && kept.isNotEmpty()) {
            item { SectionTitle("Favoris") }
            stations(kept, kept, "favorite", ::play)
        }
        item { SectionTitle(if (query.isBlank()) "Stations populaires" else "Résultats de recherche") }
        val list = found
        when {
            failed -> item {
                Notice("L’annuaire radio est inaccessible. Vérifiez votre connexion et réessayez.")
                Row(Modifier.padding(horizontal = Gutter)) { Chip("Réessayer", true) { tries++ } }
            }
            list == null -> item { Notice("Chargement…") }
            list.isEmpty() -> item { Notice("Aucune station trouvée") }
            else -> stations(list, kept, "station", ::play)
        }
    }
}

private fun LazyListScope.stations(list: List<RadioStation>, favorites: List<RadioStation>, part: String, onPlay: (RadioStation) -> Unit) = items(list, key = { "$part ${it.id}" }) { s ->
    val kept = favorites.any { it.id == s.id }
    MediaRow(null, s.name, s.detail, { onPlay(s) }, playing = currentTrackUri(LocalNav.current.api) == s.uri, cover = { Sleeve(s.logo, SourceGlyphs.radio, 52) }) {
        IconButton(onClick = { RadioFavorites.toggle(s) }) {
            Image(if (kept) Glyphs.liked else Glyphs.like, if (kept) "Retirer des favoris" else "Ajouter aux favoris", Modifier.size(18.dp), colorFilter = ColorFilter.tint(if (kept) Accent else TextSecondary))
        }
    }
}

@Composable
internal fun Notice(text: String) = Text(text, color = TextSecondary, fontSize = 14.sp, modifier = Modifier.padding(horizontal = Gutter, vertical = 8.dp))

internal object SourceGlyphs {
    private fun icon(path: String) = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(addPathNodes(path), fill = SolidColor(Color.White)).build()

    val radio = icon("M3.24,6.15C2.51,6.43 2,7.17 2,8v12c0,1.1 0.89,2 2,2h16c1.11,0 2,-0.9 2,-2V8c0,-1.11 -0.89,-2 -2,-2H8.3l8.26,-3.34L15.88,1 3.24,6.15zM7,20c-1.66,0 -3,-1.34 -3,-3s1.34,-3 3,-3 3,1.34 3,3 -1.34,3 -3,3zM20,12h-2v-2h-2v2H4V8h16v4z")
    val note = icon("M12,3v10.55c-0.59,-0.34 -1.27,-0.55 -2,-0.55 -2.21,0 -4,1.79 -4,4s1.79,4 4,4 4,-1.79 4,-4V7h4V3h-6z")
}

/** A cover that may be missing or unreadable (many stations' logos are): [glyph] is there meanwhile. */
@Composable
internal fun Sleeve(url: String?, glyph: ImageVector, size: Int) {
    val picture by produceState(covers[url.orEmpty()], url) { value = url?.takeIf { it.isNotEmpty() }?.let { loadCover(it) } }
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(8.dp)).background(Panel2), contentAlignment = Alignment.Center) {
        picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            ?: Image(glyph, null, Modifier.size((size / 2).dp), colorFilter = ColorFilter.tint(TextSecondary))
    }
}
