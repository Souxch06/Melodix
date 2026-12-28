package com.melodix.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.myspoti.api.Page
import app.myspoti.api.WhatsNewContent
import app.myspoti.api.WhatsNewItem
import app.myspoti.api.WhatsNewState
import app.myspoti.api.whatsNewSections
import kotlinx.coroutines.launch

internal val whatsNewPage = DesktopRoute.Page("whats-new") { onBack -> WhatsNewScreen(onBack) }

/** What the followed artists and podcasts just put out, "Nouveau" then "Plus tôt"; opening it marks it seen. */
@Composable
private fun WhatsNewScreen(onBack: () -> Unit) {
    val nav = LocalNav.current
    val home = nav.api.home
    var content by remember { mutableStateOf(WhatsNewContent.ALL) }
    val load = rememberLoad(content) {
        // The whole feed at once (a few months): "Nouveau" and "Plus tôt" are split over its full order.
        val items = mutableListOf<WhatsNewItem>()
        loadPages({ home.whatsNewFeed(it, 50, content).let { p -> if (it >= 250) p.copy(nextOffset = null) else p } }) { items += it }
        // Split before marking: what was unseen stays under "Nouveau" on this visit.
        whatsNewSections(items.distinctBy { it.id }).also {
            val unseen = items.filter { i -> i.state == WhatsNewState.NEW }.map { i -> i.id }
            if (unseen.isNotEmpty()) nav.scope.launch { orNull { home.markWhatsNewSeen(unseen) } }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item {
            BackHead("Nouveautés", "Les dernières sorties et les derniers épisodes des artistes et émissions que vous suivez.", onBack)
            Row(Modifier.padding(horizontal = Gutter, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((c, label) in listOf(WhatsNewContent.ALL to "Tout", WhatsNewContent.MUSIC to "Musique", WhatsNewContent.PODCASTS to "Podcasts")) Chip(label, c == content) { content = c }
            }
        }
        val sections = load.value
        if (sections == null) { if (load.failed) item { Failed("Impossible de charger les nouveautés.") { load.attempt++ } } else skeletonRows(8); return@LazyColumn }
        for ((title, list) in listOf("Nouveau" to sections.fresh, "Plus tôt" to sections.earlier)) if (list.isNotEmpty()) {
            item { SectionTitle(title) }
            items(list) { NewRow(it) }
        }
        if (sections.fresh.isEmpty() && sections.earlier.isEmpty()) item { Note("Rien de nouveau pour l’instant. Suivez des artistes et des podcasts pour voir ici leurs nouvelles sorties et leurs épisodes.") }
    }
}

@Composable
private fun NewRow(item: WhatsNewItem) {
    item.episode?.let { return EpisodeRow(it) }
    val album = item.album ?: return
    val kind = when (album.type.uppercase()) { "SINGLE" -> "Single"; "EP" -> "EP"; "COMPILATION" -> "Compilation"; else -> "Album" }
    CardRow(album.card(), listOf(kind, album.artists.joinToString(", ") { it.name }, frDate(album.releaseDate)).filter { it.isNotBlank() }.joinToString(" · "))
}
