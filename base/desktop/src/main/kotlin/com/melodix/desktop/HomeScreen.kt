package com.melodix.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.HomeChip
import app.myspoti.api.HomeFeed
import app.myspoti.api.HomeFilter
import app.myspoti.api.MediaCard
import app.myspoti.api.MediaKind
import app.myspoti.api.MyspotiApi
import app.myspoti.api.Recents
import app.myspoti.api.best
import kotlinx.coroutines.CancellationException

// Kept outside the screen: going back to Home shows the same filter and feed at once. Keyed by facet, "" for "Tout".
internal val homeFeeds = mutableMapOf<String, HomeFeed>()
private var homeFacet = ""
internal var homeAvatar: String? = null

/** Null once Spotify has said this account's page has no private session. */
private var privateSession by mutableStateOf<Boolean?>(false)

/** Signed out: the next account must find nothing of this one's. */
internal fun forgetAccount() {
    homeFeeds.clear()
    homeFacet = ""
    homeAvatar = null
    privateSession = false
    topArtists.clear()
    forgetSearches()
}


@Composable
internal fun HomeScreen(api: MyspotiApi, onOpen: (DesktopRoute) -> Unit) {
    var facet by remember { mutableStateOf(homeFacet) }
    var feed by remember { mutableStateOf(homeFeeds[facet]) }
    var failed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(api, facet, attempt) {
        failed = false
        loading = true
        feed = homeFeeds[facet]
        try {
            feed = api.home.feed(facet).also { homeFeeds[facet] = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
            if (attempt > 0 && feed != null) notice = "Impossible d’actualiser l’accueil."
        }
        loading = false
    }
    var avatar by remember { mutableStateOf(homeAvatar) }
    LaunchedEffect(api) {
        if (avatar == null) avatar = orNull { api.users.me().images.best(300)?.url }.also { homeAvatar = it }
    }
    HomeContent(
        feed = feed,
        chips = homeChips(feed ?: homeFeeds[""], facet),
        facet = facet,
        failed = failed,
        loading = loading,
        onFacet = { facet = it; homeFacet = it },
        onRefresh = { attempt++ },
        onLiked = { onOpen(DesktopRoute.Liked) },
        avatar = avatar,
    )
}


/** "Tout", Spotify's own chips, and beside the picked one those it opens (Musique > Abonnements). */
internal fun homeChips(feed: HomeFeed?, facet: String): List<HomeChip> {
    val chips = feed?.chips.orEmpty().ifEmpty { feed?.filters.orEmpty().map { HomeChip(it.facet, filterLabel(it)) } }.filter { it.id.isNotEmpty() }
    return listOf(HomeChip("", "Tout")) + chips.flatMap { if (it.isOn(facet)) listOf(it) + it.subChips else listOf(it) }
}

private fun HomeChip.isOn(facet: String) = id == facet || subChips.any { it.id == facet }


@Composable
internal fun HomeContent(
    feed: HomeFeed?,
    chips: List<HomeChip>,
    facet: String,
    failed: Boolean,
    onFacet: (String) -> Unit,
    onRefresh: () -> Unit,
    onLiked: () -> Unit,
    loading: Boolean = false,
    avatar: String? = null,
) {
    val shelves = feed?.shelves.orEmpty().map { s -> s.copy(items = s.items.filterNot(::leftOut)) }.filter { it.items.isNotEmpty() }
    // As on the phone: the untitled shelf the web home starts with is the shortcut grid.
    val grid = shelves.firstOrNull()?.takeIf { it.title.isNullOrBlank() }
    val carousels = if (grid == null) shelves else shelves.drop(1)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 20.dp, bottom = BarsRoom)) {
        item {
            Row(Modifier.padding(horizontal = Gutter), verticalAlignment = Alignment.CenterVertically) {
                Text(feed?.greeting?.ifBlank { null } ?: "Accueil", color = TextPrimary, fontSize = 32.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = onRefresh, enabled = !loading) {
                    Image(BrowseGlyphs.refresh, "Actualiser l’accueil", Modifier.size(24.dp), colorFilter = ColorFilter.tint(TextPrimary), alpha = if (loading) 0.4f else 1f)
                }
                Spacer(Modifier.width(8.dp))
                ProfileButton(avatar)
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Gutter, vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (c in chips) FilterChip(c.label, c.isOn(facet)) { onFacet(c.id) }
            }
        }
        if (feed == null) {
            if (failed) item { Failed("Impossible de charger l’accueil. Vérifiez votre connexion.", onRefresh) } else homeSkeleton()
            return@LazyColumn
        }
        // Liked Songs leads the shortcuts when Spotify's grid does not carry it.
        val liked = (facet == HomeFilter.ALL.facet || facet == HomeFilter.MUSIC.facet) && grid?.items?.none { it.isLiked() } != false
        val tiles: List<MediaCard?> = ((if (liked) listOf(null) else emptyList()) + grid?.items.orEmpty()).take(8)
        if (tiles.isNotEmpty()) item { ShortcutGrid(tiles, onLiked) }
        carousels.forEachIndexed { index, shelf ->
            item { ShelfRow(shelf.title.orEmpty(), shelf.items, big = index == 0 && shelf.items.none { it.kind == MediaKind.ARTIST }) }
        }
    }
}


/** The page's own shape, in grey, until the feed is there. */
private fun LazyListScope.homeSkeleton() {
    item {
        Column(Modifier.padding(horizontal = Gutter).padding(bottom = 26.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(2) { Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { repeat(4) { Skeleton(Modifier.weight(1f).height(56.dp), RoundedCornerShape(10.dp)) } } }
        }
    }
    items(2) { shelf ->
        val side = if (shelf == 0) 300.dp else 170.dp
        Column(Modifier.padding(start = Gutter, bottom = 26.dp)) {
            Skeleton(Modifier.width(240.dp).height(22.dp))
            Spacer(Modifier.height(14.dp))
            LazyRow(userScrollEnabled = false, horizontalArrangement = Arrangement.spacedBy(16.dp)) { items(8) { Skeleton(Modifier.size(side), RoundedCornerShape(14.dp)) } }
        }
    }
}


/** The disc at the top right: the account's picture and, behind it, the account's own pages. */
@Composable
private fun ProfileButton(avatar: String?) {
    val nav = LocalNav.current
    var menu by remember { mutableStateOf(false) }
    fun open(route: DesktopRoute) { menu = false; nav.open(route) }
    Box {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(Panel2).clickable(role = Role.Button) { menu = true }.semantics { contentDescription = "Votre compte" },
            contentAlignment = Alignment.Center,
        ) {
            if (avatar != null) CardImage(avatar, Modifier.fillMaxSize()) else Image(BrowseGlyphs.person, null, Modifier.size(24.dp), colorFilter = ColorFilter.tint(TextSecondary))
        }
        DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(14.dp), containerColor = Panel2) {
            MenuItem("Mon profil") { open(DesktopRoute.Profile) }
            MenuItem("Nouveautés") { open(whatsNewPage) }
            MenuItem("Activité des amis") { open(friendsPage) }
            MenuItem("Écoutés récemment") { open(DesktopRoute.Recents) }
            MenuItem("Vos épisodes") { open(savedEpisodesPage) }
            MenuItem("Nouveaux épisodes") { open(newEpisodesPage) }
            MenuItem("Mix à plusieurs") { open(blendPage) }
            privateSession?.let { on ->
                MenuItem(if (on) "Quitter la session privée" else "Session privée") {
                    menu = false
                    nav.scope.act {
                        try {
                            nav.api.users.setPrivateSession(!on)
                            privateSession = !on
                            notice = if (on) "Session privée terminée" else "Session privée activée : vos écoutes ne sont plus partagées"
                        } catch (e: UnsupportedOperationException) {
                            privateSession = null
                            notice = "Spotify ne propose pas la session privée ici."
                        }
                    }
                }
            }
            MenuItem("Paramètres") { open(DesktopRoute.Settings) }
        }
    }
}


private fun filterLabel(f: HomeFilter) = when (f) {
    HomeFilter.ALL -> "Tout"; HomeFilter.MUSIC -> "Musique"; HomeFilter.PODCASTS -> "Podcasts"; HomeFilter.AUDIOBOOKS -> "Livres audio"
}


@Composable
private fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(14.dp)).background(if (selected) Color.White else Panel2).selectable(selected, role = Role.Tab, onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp)) {
        Text(label, color = if (selected) Color.Black else TextPrimary, fontSize = 14.sp)
    }
}


/** Cover and name on a raised tile; a null card is Liked Songs. */
@Composable
private fun ShortcutGrid(tiles: List<MediaCard?>, onLiked: () -> Unit) {
    val nav = LocalNav.current
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = Gutter).padding(bottom = 22.dp)) {
        val cols = (maxWidth / 260.dp).toInt().coerceIn(2, 4)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            tiles.chunked(cols).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { card ->
                        if (card == null) Shortcut("Titres likés", Modifier.weight(1f), onLiked) { LikedCover(it, 22.dp) }
                        else WithCardMenu(card, Modifier.weight(1f)) { _ -> Shortcut(card.title, Modifier, { nav.openCard(card) }) { CardImage(card.images.best(300)?.url, it) } }
                    }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}


@Composable
private fun Shortcut(title: String, modifier: Modifier, onClick: () -> Unit, cover: @Composable (Modifier) -> Unit) {
    Row(modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(10.dp)).background(Panel2).clickable { onClick() }, verticalAlignment = Alignment.CenterVertically) {
        cover(Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)))
        Text(
            title, color = TextPrimary, fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
        )
    }
}

internal var hideDj by pref("home.hideDj", false)
internal var hidePodcasts by pref("home.hidePodcasts", false)
internal var hideAudiobooks by pref("home.hideAudiobooks", false)

/** What the user chose not to see on Home, as on the phone. */
internal fun leftOut(card: MediaCard) = when (card.kind) {
    MediaKind.SHOW, MediaKind.EPISODE -> hidePodcasts
    MediaKind.AUDIOBOOK, MediaKind.CHAPTER -> hideAudiobooks
    MediaKind.PLAYLIST -> hideDj && (card.uri.endsWith(":37i9dQZF1EYkqdzj48dyYq") || card.title.trim().equals("DJ", ignoreCase = true))
    else -> false
}
