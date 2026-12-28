package com.melodix.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.HomeFeed
import app.myspoti.api.HomeFilter
import app.myspoti.api.MediaCard
import app.myspoti.api.MediaKind
import app.myspoti.api.Shelf
import app.myspoti.api.Track
import app.myspoti.api.best
import app.myspoti.spotify.SpotifyApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch


// Kept outside the screen: going back to Home shows the same filter and feed at once.
internal val homeFeeds = mutableMapOf<HomeFilter, HomeFeed>()
private var homeFilter = HomeFilter.ALL
private var homeAvatar: String? = null


@Composable
internal fun HomeScreen(api: SpotifyApi, onOpen: (DesktopRoute) -> Unit, onOpenLyrics: (Track) -> Unit) {
    var filter by remember { mutableStateOf(homeFilter) }
    var feed by remember { mutableStateOf(homeFeeds[filter]) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    LaunchedEffect(api, filter, attempt) {
        failed = false
        feed = homeFeeds[filter]
        try {
            feed = api.home.feed(filter).also { homeFeeds[filter] = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
        }
    }
    var avatar by remember { mutableStateOf(homeAvatar) }
    LaunchedEffect(api) {
        if (avatar == null) avatar = runCatching { api.users.me().images.best(300)?.url }.getOrNull().also { homeAvatar = it }
    }
    val scope = rememberCoroutineScope()
    HomeContent(
        feed = feed,
        filters = feed?.filters ?: homeFeeds[HomeFilter.ALL]?.filters ?: listOf(HomeFilter.ALL),
        filter = filter,
        failed = failed,
        onFilter = { filter = it; homeFilter = it },
        onRetry = { attempt++ },
        onLiked = { onOpen(DesktopRoute.Liked) },
        onCard = { card ->
            when {
                card.kind == MediaKind.TRACK || card.kind == MediaKind.EPISODE -> scope.launch { runCatching { api.player.play(card.uri) } }
                card.isLiked() -> onOpen(DesktopRoute.Liked)
                else -> onOpen(routeFor(card.uri, card.title))
            }
        },
        avatar = avatar,
        onProfile = { onOpen(DesktopRoute.Profile) },
    )
}


private fun MediaCard.isLiked() = kind == MediaKind.COLLECTION && (uri.endsWith(":collection") || uri.endsWith(":collection:tracks"))


@Composable
internal fun HomeContent(
    feed: HomeFeed?,
    filters: List<HomeFilter>,
    filter: HomeFilter,
    failed: Boolean,
    onFilter: (HomeFilter) -> Unit,
    onRetry: () -> Unit,
    onLiked: () -> Unit,
    onCard: (MediaCard) -> Unit,
    avatar: String? = null,
    onProfile: () -> Unit = {},
) {
    val shelves = feed?.shelves.orEmpty().filter { it.items.isNotEmpty() }
    // As on the phone: the untitled shelf the web home starts with is the shortcut grid.
    val grid = shelves.firstOrNull()?.takeIf { it.title.isNullOrBlank() }
    val carousels = if (grid == null) shelves else shelves.drop(1)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 20.dp, bottom = BarsRoom)) {
        item {
            Column(Modifier.padding(horizontal = Gutter)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(feed?.greeting?.ifBlank { null } ?: "Accueil", color = TextPrimary, fontSize = 32.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    CardImage(avatar, Modifier.size(44.dp).clip(CircleShape).clickable { onProfile() }.semantics { contentDescription = "Mon profil" })
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (f in filters) FilterChip(filterLabel(f), f == filter) { onFilter(f) }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
        if (feed == null) {
            item {
                Column(Modifier.padding(horizontal = Gutter)) {
                    Text(if (failed) "Impossible de charger l’accueil." else "Chargement de l’accueil…", color = TextSecondary, fontSize = 15.sp)
                    if (failed) TextButtonSmall("Réessayer", onRetry)
                }
            }
            return@LazyColumn
        }
        // Liked Songs leads the shortcuts when Spotify's grid does not carry it.
        val liked = (filter == HomeFilter.ALL || filter == HomeFilter.MUSIC) && grid?.items?.none { it.isLiked() } != false
        val tiles: List<MediaCard?> = ((if (liked) listOf(null) else emptyList()) + grid?.items.orEmpty()).take(8)
        if (tiles.isNotEmpty()) item { ShortcutGrid(tiles, onLiked, onCard) }
        carousels.forEachIndexed { index, shelf ->
            item { ShelfRow(shelf, big = index == 0 && shelf.items.none { it.kind == MediaKind.ARTIST }, onCard) }
        }
    }
}


private fun filterLabel(f: HomeFilter) = when (f) {
    HomeFilter.ALL -> "Tout"; HomeFilter.MUSIC -> "Musique"; HomeFilter.PODCASTS -> "Podcasts"; HomeFilter.AUDIOBOOKS -> "Livres audio"
}


@Composable
private fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(14.dp)).background(if (selected) Color.White else Panel2).clickable { onClick() }.padding(horizontal = 16.dp, vertical = 9.dp)) {
        Text(label, color = if (selected) Color.Black else TextPrimary, fontSize = 14.sp)
    }
}


/** Cover and name on a raised tile; a null card is Liked Songs. */
@Composable
private fun ShortcutGrid(tiles: List<MediaCard?>, onLiked: () -> Unit, onCard: (MediaCard) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = Gutter).padding(bottom = 22.dp)) {
        val cols = (maxWidth / 260.dp).toInt().coerceIn(2, 4)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            tiles.chunked(cols).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { card ->
                        Row(
                            Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(10.dp)).background(Panel2)
                                .clickable { if (card == null) onLiked() else onCard(card) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val cover = Modifier.size(56.dp).clip(RoundedCornerShape(10.dp))
                            if (card == null) {
                                Box(cover.background(Brush.linearGradient(listOf(Color(0xFF4A00E0), Color(0xFFC0E8D8)))), contentAlignment = Alignment.Center) {
                                    Image(Glyphs.liked, null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(Color.White))
                                }
                            } else {
                                CardImage(card.images.best(300)?.url, cover)
                            }
                            Text(
                                card?.title ?: "Titres likés", color = TextPrimary, fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                            )
                        }
                    }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}


@Composable
private fun ShelfRow(shelf: Shelf, big: Boolean, onCard: (MediaCard) -> Unit) {
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    fun page(direction: Int) {
        scope.launch { state.animateScrollBy(direction * state.layoutInfo.viewportSize.width * 0.8f) }
    }
    Column(Modifier.padding(bottom = 26.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Gutter), verticalAlignment = Alignment.CenterVertically) {
            Text(shelf.title.orEmpty(), color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            // A mouse cannot swipe the row as a finger does.
            if (state.canScrollBackward || state.canScrollForward) {
                Arrow("‹", "Précédents", state.canScrollBackward) { page(-1) }
                Arrow("›", "Suivants", state.canScrollForward) { page(1) }
            }
        }
        Spacer(Modifier.height(12.dp))
        LazyRow(state = state, contentPadding = PaddingValues(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            items(shelf.items) { card -> if (big) HeroCard(card) { onCard(card) } else ShelfCard(card) { onCard(card) } }
        }
    }
}


@Composable
private fun Arrow(glyph: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.padding(start = 8.dp).size(32.dp).clip(CircleShape).background(Panel2).clickable(enabled = enabled) { onClick() }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, color = if (enabled) TextPrimary else TextSecondary.copy(alpha = 0.4f), fontSize = 20.sp, lineHeight = 20.sp)
    }
}


/** The lead shelf's big card: the caption over a scrim on the artwork. */
@Composable
private fun HeroCard(card: MediaCard, onClick: () -> Unit) {
    Box(Modifier.width(300.dp).aspectRatio(1f).clip(RoundedCornerShape(14.dp)).clickable { onClick() }) {
        CardImage(card.images.best(640)?.url, Modifier.fillMaxSize())
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
                .padding(start = 14.dp, end = 14.dp, top = 40.dp, bottom = 12.dp),
        ) {
            Text(card.title, color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            card.subtitle?.let { Text(it, color = TextSecondary, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
    }
}


@Composable
private fun ShelfCard(card: MediaCard, onClick: () -> Unit) {
    val shape = if (card.kind == MediaKind.ARTIST) CircleShape else RoundedCornerShape(14.dp)
    Column(Modifier.width(170.dp).clip(RoundedCornerShape(14.dp)).clickable { onClick() }) {
        CardImage(card.images.best(300)?.url, Modifier.size(170.dp).clip(shape))
        Spacer(Modifier.height(8.dp))
        Text(card.title, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        card.subtitle?.let { Text(it, color = TextSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    }
}
