// Melodix desktop: Liked Songs, Recently played, My profile and Spotify Connect devices.
// GPL-3.0. Based on Myspoti. Same shared :api surface as Android, desktop-only UI.
package com.melodix.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.Account
import app.myspoti.api.Device
import app.myspoti.api.HistoryEntry
import app.myspoti.api.MediaCard
import app.myspoti.api.MediaKind
import app.myspoti.api.MyspotiApi
import app.myspoti.api.RecentEntry
import app.myspoti.api.RecentItem
import app.myspoti.api.SavedTrack
import app.myspoti.api.TimeRange
import app.myspoti.api.TopContent
import app.myspoti.api.UserProfile
import app.myspoti.api.best
import app.myspoti.api.groupRecents
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun LikedScreen(api: MyspotiApi, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<SavedTrack>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val likes = LocalNav.current.likes
    val current = currentTrackUri(api)
    LaunchedEffect(Unit) {
        runCatching {
            loadPages({ api.library.likedTracks(offset = it, limit = 50) }) { page ->
                likes.assume(page.map { it.track })
                items = items.orEmpty() + page
            }
        }.onFailure { error = it.message ?: "Impossible de charger les titres likés" }
    }
    val list = items
    when {
        list == null -> MessageBox(error ?: "Chargement des titres likés…")
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item {
                CoverHead(
                    null, "Titres likés", null, "${list.size} titres", back,
                    onPlay = { scope.act { api.player.play(LIKED_URI) } },
                    onShuffle = { scope.launch { playShuffled(api, LIKED_URI) } },
                    cover = { LikedCover(it, 96.dp) },
                )
            }
            items(list) { saved ->
                val track = saved.track
                TrackRowFull(track, track.uri == current,
                    onPlay = { scope.act { api.player.play(LIKED_URI, trackUri = track.uri) } },
                )
            }
            error?.let { item { Text("Impossible de charger la suite : $it", color = TextSecondary, modifier = Modifier.padding(Gutter)) } }
        }
    }
}

/** "Aujourd’hui", "Hier", "lundi 3 mars". */
internal fun dayName(ms: Long?, nowMs: Long = System.currentTimeMillis()): String {
    fun day(at: Long) = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
    val date = day(ms ?: return "Plus tôt")
    return when (day(nowMs).toEpochDay() - date.toEpochDay()) {
        0L -> "Aujourd’hui"; 1L -> "Hier"
        else -> date.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRANCE)).replaceFirstChar { it.uppercase() }
    }
}

private fun RecentItem.card() = MediaCard(uri, kind, title, subtitle, images)

/** The account's own list, from every device: day by day, what was played with its songs folded under it. */
@Composable
internal fun RecentsScreen(api: MyspotiApi, back: () -> Unit, onOpen: (DesktopRoute) -> Unit) {
    val nav = LocalNav.current
    val state = rememberLazyListState()
    val pages = rememberPages<RecentEntry>(state, api) { api.recents.recentEntries(it, 50) }
    val days = remember(pages.items) { groupRecents(pages.items) }
    var music by remember { mutableStateOf<Boolean?>(null) }
    var unfolded by remember { mutableStateOf(emptySet<String>()) }
    val current = currentTrackUri(api)
    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item {
            BackHead("Écoutés récemment", null, back)
            Row(Modifier.padding(horizontal = Gutter, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((m, label) in listOf(null to "Tout", true to "Musique", false to "Podcasts")) Chip(label, m == music) { music = m }
            }
        }
        for (day in days) {
            val groups = day.groups.filter { music == null || it.music == music }
            if (groups.isEmpty()) continue
            item { SectionTitle(dayName(day.dayMs)) }
            groups.forEach { g ->
                val card = g.context.card()
                val songs = g.plays.filter { it.uri != card.uri }
                val open = card.uri in unfolded
                item {
                    WithCardMenu(card) { more ->
                        val plays = if (songs.isEmpty()) null else (if (g.saved) "ajouté" else "lu").let { if (g.count > 1) "${g.count} titres ${it}s" else "1 titre $it" }
                        MediaRow(card.images.best(200)?.url, card.title, listOfNotNull(plays, g.context.typeLabel ?: kindLabel(card.kind), card.subtitle?.ifBlank { null }).joinToString(" · "),
                            { nav.openCard(card) }, round = card.kind == MediaKind.ARTIST, playing = card.uri == current) {
                            if (songs.isNotEmpty()) IconButton(onClick = { unfolded = if (open) unfolded - card.uri else unfolded + card.uri }) {
                                Image(if (open) BrowseGlyphs.less else BrowseGlyphs.more, if (open) "Masquer les titres" else "Afficher les titres", Modifier.size(22.dp), colorFilter = ColorFilter.tint(TextSecondary))
                            }
                            more()
                        }
                    }
                }
                if (open) items(songs) { song -> Box(Modifier.padding(start = 52.dp)) { CardRow(song.card(), song.subtitle, playing = song.uri == current) } }
            }
        }
        pageEnd(pages, "Ce que vous écoutez, sur tous vos appareils, apparaît ici.")
    }
}

@Composable
private fun HistoryRow(api: MyspotiApi, scope: CoroutineScope, entry: HistoryEntry, playing: Boolean, onOpen: (DesktopRoute) -> Unit) {
    MediaRow(entry.images.best(200)?.url, entry.name, kindLabel(entry.kind), {
        if (entry.kind == MediaKind.TRACK) scope.act { api.player.play(entry.uri) }
        else onOpen(routeFor(entry.uri, entry.name))
    }, round = entry.kind == MediaKind.ARTIST, playing = playing) {
        entry.playedAtMs?.let { Text(remember(it) { java.text.SimpleDateFormat("d MMM", java.util.Locale.FRANCE).format(java.util.Date(it)) }, color = TextSecondary, fontSize = 12.sp) }
    }
}

@Composable
internal fun ProfileScreen(api: MyspotiApi, back: () -> Unit, onOpen: (DesktopRoute) -> Unit) {
    val scope = rememberCoroutineScope()
    var me by remember { mutableStateOf<app.myspoti.api.Account?>(null) }
    var top by remember { mutableStateOf<TopContent?>(null) }
    var range by remember { mutableStateOf(TimeRange.SHORT_TERM) }
    var history by remember { mutableStateOf<List<HistoryEntry>>(emptyList()) }
    var profile by remember { mutableStateOf<UserProfile?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val likes = LocalNav.current.likes
    val current = currentTrackUri(api)
    LaunchedEffect(Unit) {
        runCatching {
            me = api.users.me()
            top = api.users.top(range, limit = 20)
            history = orNull { api.users.history() }.orEmpty()
            profile = orNull { api.users.profile(me!!.uri) }
        }.onFailure { error = it.message ?: "Impossible de charger votre profil" }
    }
    LaunchedEffect(range) {
        if (me != null) runCatching { top = api.users.top(range, limit = 20) }
    }
    LaunchedEffect(top) { top?.let { likes.fetch(it.tracks) } }
    val account = me
    when {
        error != null -> MessageBox(error!!)
        account == null -> MessageBox("Chargement de votre profil…")
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item {
                CoverHead(account.images.best(600)?.url, account.name, null, if (account.premium) "Premium" else "Compte gratuit", back, round = true)
                profile?.let { FollowCounts(it); Spacer(Modifier.height(16.dp)) }
                Row(Modifier.padding(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TimeRange.entries.forEach { r ->
                        Chip(when (r) { TimeRange.SHORT_TERM -> "4 semaines"; TimeRange.MEDIUM_TERM -> "6 mois"; TimeRange.LONG_TERM -> "Depuis le début" }, r == range) { range = r }
                    }
                }
                SectionTitle("Vos titres préférés")
            }
            items(top?.tracks.orEmpty()) { track ->
                TrackRowFull(track, track.uri == current,
                    onPlay = { scope.act { api.player.play(track.uri) } },
                )
            }
            top?.artists?.takeIf { it.isNotEmpty() }?.let { artists ->
                item { SectionTitle("Vos artistes préférés") }
                items(artists) { artist -> ArtistRow(artist) { onOpen(DesktopRoute.ArtistDetail(artist.uri)) } }
            }
            profile?.publicPlaylists?.takeIf { it.isNotEmpty() }?.let { lists ->
                item { SectionTitle("Playlists publiques") }
                items(lists) { CardRow(it.card(), "Playlist") }
            }
            if (history.isNotEmpty()) {
                item { SectionTitle("Écoutés récemment") }
                items(history) { entry -> HistoryRow(api, scope, entry, entry.uri == current, onOpen) }
            }
        }
    }
}

private const val LIKED_URI = "spotify:collection:tracks"

@Composable
internal fun DevicesPanel(api: MyspotiApi, onClose: () -> Unit) {
    val devices by api.devices.devices.collectAsState()
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var volumes by remember { mutableStateOf<Map<String, Float>>(emptyMap()) }
    LaunchedEffect(Unit) {
        runCatching { api.devices.refresh() }.onFailure { error = it.message }
        volumes = devices.mapNotNull { d -> d.volume?.let { d.id to it.toFloat() } }.toMap()
    }
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Appareils (Spotify Connect)", color = TextPrimary, fontSize = 14.sp)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { scope.act { api.devices.refresh() } }) { Text("Actualiser", color = Accent) }
            TextButton(onClick = onClose) { Text("Fermer", color = TextSecondary) }
        }
        error?.let { Text(it, color = TextSecondary, fontSize = 12.sp) }
        if (devices.isEmpty()) Text("Aucun appareil. Lancez un titre ici, puis actualisez.", color = TextSecondary, fontSize = 12.sp)
        devices.forEach { device: Device ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${device.name} · ${device.type}${if (device.active) " · lecture ici" else ""}", color = if (device.active) Accent else TextPrimary, fontSize = 13.sp, maxLines = 1)
                    if (device.local) Text("Cette application", color = TextSecondary, fontSize = 11.sp)
                }
                if (!device.active) {
                    TextButton(onClick = {
                        scope.launch {
                            runCatching { if (device.local) api.devices.pullHere() else api.devices.transfer(device.id, play = true) }
                                .onFailure { error = it.message }
                        }
                    }) { Text("Lire ici", color = Accent, fontSize = 12.sp) }
                }
                val vol = volumes[device.id]
                if (vol != null) {
                    Slider(value = vol.coerceIn(0f, 1f), onValueChange = { nv ->
                        volumes = volumes + (device.id to nv)
                        scope.act { api.devices.setVolume(device.id, nv.toDouble()) }
                    }, modifier = Modifier.width(110.dp))
                }
            }
        }
    }
}
