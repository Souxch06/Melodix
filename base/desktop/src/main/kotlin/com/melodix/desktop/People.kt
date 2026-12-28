package com.melodix.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.BlendInvitationState
import app.myspoti.api.FriendActivity
import app.myspoti.api.MediaKind
import app.myspoti.api.MyspotiApi
import app.myspoti.api.Page
import app.myspoti.api.Playlist
import app.myspoti.api.Uri
import app.myspoti.api.UserProfile
import app.myspoti.api.best
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** A round picture, or the first letter of the name. */
@Composable
internal fun Avatar(url: String?, name: String, size: Dp) {
    val modifier = Modifier.size(size).clip(CircleShape)
    if (!url.isNullOrBlank()) CardImage(url, modifier)
    else Box(modifier.background(Panel2), contentAlignment = Alignment.Center) { Text(name.take(1).uppercase(), color = TextSecondary, fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.Bold) }
}

/** "12 abonnés" and "8 abonnements", each opening its list. */
@Composable
internal fun FollowCounts(profile: UserProfile) {
    val nav = LocalNav.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        profile.followers?.let { n -> TextAction(if (n > 1) "$n abonnés" else "$n abonné") { nav.open(followPage(profile.uri, followers = true)) } }
        profile.following?.let { n -> TextAction(if (n > 1) "$n abonnements" else "$n abonnement") { nav.open(followPage(profile.uri, followers = false)) } }
    }
}

@Composable
internal fun UserScreen(api: MyspotiApi, uri: Uri, onBack: () -> Unit, onOpen: (DesktopRoute) -> Unit) {
    val nav = LocalNav.current
    val load = rememberLoad(uri) { api.users.profile(uri) }
    val me = rememberLoad(api) { api.users.me().uri }.value
    var following by remember(uri) { mutableStateOf<Boolean?>(null) }
    var blocked by remember(uri) { mutableStateOf<Boolean?>(null) }
    var asking by remember(uri) { mutableStateOf(false) }
    LaunchedEffect(uri, me) {
        if (me == null || me == uri) return@LaunchedEffect
        following = orNull { api.users.isFollowing(listOf(uri)).single() }
        blocked = orNull { api.users.isBlocked(uri) }
    }
    val profile = load.value ?: return LoadingPage(load, onBack)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item {
            CoverHead(null, profile.name, null, if (blocked == true) "Vous avez bloqué cet utilisateur" else null, onBack, round = true, cover = { Avatar(profile.images.best(300)?.url, profile.name, 200.dp) })
            FollowCounts(profile)
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
                following?.takeIf { blocked != true }?.let { on ->
                    Chip(if (on) "Abonné" else "S’abonner", on) {
                        following = !on
                        nav.scope.act { try { if (on) api.users.unfollow(listOf(uri)) else api.users.follow(listOf(uri)) } catch (e: Exception) { following = on; throw e } }
                    }
                }
                blocked?.let { on -> Chip(if (on) "Débloquer" else "Bloquer", false) { if (on) nav.scope.act("${profile.name} est débloqué") { api.users.unblockUser(uri); blocked = false } else asking = true } }
                shareLink(uri)?.let { link -> Chip("Copier le lien", false) { nav.scope.act("Lien copié") { copyText(link) } } }
            }
            if (profile.publicPlaylists.isNotEmpty()) SectionTitle("Playlists publiques")
        }
        items(profile.publicPlaylists) { p -> CardRow(p.card(), "Playlist") }
    }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false }, containerColor = Panel2,
        title = { Text("Bloquer ${profile.name} ?", color = TextPrimary) },
        text = { Text("${profile.name} ne pourra plus vous suivre ni voir votre profil et vos playlists publiques. Vous pourrez le débloquer à tout moment depuis son profil.", color = TextSecondary) },
        confirmButton = { TextButton(onClick = { asking = false; nav.scope.act("${profile.name} est bloqué") { api.users.blockUser(uri); blocked = true; following = false } }) { Text("Bloquer", color = Color(0xFFF15E6C)) } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Annuler", color = TextPrimary) } },
    )
}

internal fun followPage(uri: Uri, followers: Boolean) = DesktopRoute.Page("follow:$followers:$uri") { onBack -> FollowScreen(uri, followers, onBack) }

@Composable
private fun FollowScreen(uri: Uri, followers: Boolean, onBack: () -> Unit) {
    val nav = LocalNav.current
    val load = rememberLoad(uri, followers) { if (followers) nav.api.users.followers(uri) else nav.api.users.following(uri) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item { BackHead(if (followers) "Abonnés" else "Abonnements", null, onBack) }
        val people = load.value
        if (people == null) { if (load.failed) item { Failed { load.attempt++ } } else skeletonRows(8); return@LazyColumn }
        // The list also holds artists: each opens its own kind of page.
        items(people) { p -> MediaRow(null, p.name, kindLabel(MediaKind.of(p.uri)), { nav.open(routeFor(p.uri, p.name)) }, cover = { Avatar(p.imageUrl, p.name, 52.dp) }) }
        if (people.isEmpty()) item { Note("Personne pour l’instant.") }
    }
}

/** "il y a 5 min", "il y a 2 h", "il y a 3 j". */
internal fun ago(thenMs: Long, nowMs: Long): String {
    val minutes = ((nowMs - thenMs) / 60_000).coerceAtLeast(0)
    return when { minutes < 1 -> "à l’instant"; minutes < 60 -> "il y a $minutes min"; minutes < 1440 -> "il y a ${minutes / 60} h"; else -> "il y a ${minutes / 1440} j" }
}

internal val friendsPage = DesktopRoute.Page("friends") { onBack -> FriendsScreen(onBack) }

@Composable
private fun FriendsScreen(onBack: () -> Unit) {
    val nav = LocalNav.current
    val load = rememberLoad(nav.api) { nav.api.users.friendActivity() }
    val now = remember(load.value) { System.currentTimeMillis() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item { BackHead("Activité des amis", null, onBack) { TextAction("Actualiser") { load.value = null; load.attempt++ } } }
        val friends = load.value
        if (friends == null) { if (load.failed) item { Failed("Spotify n’a pas envoyé l’activité des amis.") { load.attempt++ } } else skeletonRows(6); return@LazyColumn }
        items(friends) { FriendRow(it, now) }
        if (friends.isEmpty()) item { Note("Aucune activité pour l’instant. Les amis que vous suivez et qui partagent leur activité d’écoute sur Spotify apparaissent ici.") }
    }
}

/** A click plays the friend's song where they play it; one on the face opens their profile. */
@Composable
private fun FriendRow(f: FriendActivity, now: Long) {
    val nav = LocalNav.current
    val track = f.track
    val profile = { nav.open(DesktopRoute.UserDetail(f.user.uri)) }
    val song = track?.let { t -> listOf(t.name, t.artists.joinToString(", ") { it.name }).filter { it.isNotBlank() }.joinToString(" · ") }
    val where = f.contextName ?: track?.album?.name
    MediaRow(
        null, f.user.name, listOfNotNull(song, where?.ifBlank { null }).joinToString("  —  "),
        { if (track == null) profile() else nav.scope.act { nav.api.player.play(f.contextUri ?: track.uri, trackUri = track.uri.takeIf { f.contextUri != null }) } },
        cover = { Box(Modifier.clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Voir le profil", onClick = profile)) { Avatar(f.user.imageUrl, f.user.name, 52.dp) } },
    ) {
        if (f.isNowPlaying(now)) {
            Box(Modifier.size(8.dp).background(Accent, CircleShape))
            Text("En ce moment", color = Accent, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 6.dp))
        } else if (f.timestampMs > 0) Text(ago(f.timestampMs, now), color = TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 6.dp))
        f.trackImageUrl?.let { CardImage(it.replaceFirst("http://", "https://"), Modifier.padding(start = 8.dp).size(44.dp).clip(RoundedCornerShape(8.dp))) }
    }
}

internal val blendPage = DesktopRoute.Page("blends") { onBack -> BlendScreen(onBack) }

/** The account's Blends. Spotify has no list of them: each of its own playlists in the library is asked. */
private suspend fun blends(api: MyspotiApi): List<Playlist> =
    // shortcut: the first 60 playlists owned by Spotify, one request each; read them page by page if some are missed.
    api.playlists.mine().filter { it.owner == "Spotify" }.take(60).chunked(10).flatMap { some ->
        coroutineScope { some.map { p -> async { orNull { api.playlists.playlist(p.uri) }?.takeIf { it.isBlend } } }.awaitAll() }.filterNotNull()
    }

@Composable
private fun BlendScreen(onBack: () -> Unit) {
    val nav = LocalNav.current
    val api = nav.api
    val load = rememberLoad(api) { blends(api) }
    var invite by remember { mutableStateOf<String?>(null) }
    var link by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    fun work(action: suspend () -> Unit) {
        busy = true
        nav.scope.act {
            try { action() } catch (e: IllegalArgumentException) { notice = "Ce n’est pas un lien d’invitation à un Blend." } finally { busy = false }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item {
            BackHead("Mix à plusieurs", "Une playlist mêlant vos goûts et ceux d’un ami", onBack)
            Column(Modifier.padding(horizontal = Gutter, vertical = 16.dp).widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Button(enabled = !busy, onClick = { work { val made = api.blends.invite().link; invite = made; copyText(made); notice = "Lien copié : envoyez-le à un ami" } }) { Text(if (busy) "En cours…" else "Inviter un ami dans un mix") }
                invite?.let { SelectionContainer { Text(it, color = Accent, fontSize = 14.sp) } }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextInput(link, "Collez le lien d’invitation", Modifier.weight(1f)) { link = it }
                    Button(enabled = !busy && link.isNotBlank(), onClick = {
                        work {
                            val invitation = api.blends.invitation(link)
                            val playlist = when (invitation.state) {
                                BlendInvitationState.JOINABLE, BlendInvitationState.UNKNOWN -> api.blends.join(link)
                                BlendInvitationState.JOINED -> invitation.playlist
                                BlendInvitationState.WAITING -> { notice = "C’est votre propre invitation : envoyez-la à un ami"; null }
                                BlendInvitationState.FULL -> { notice = "Ce Blend est complet"; null }
                                BlendInvitationState.DELETED -> { notice = "Ce Blend a été supprimé"; null }
                            }
                            if (playlist != null) nav.open(routeFor(playlist, "Mix à plusieurs"))
                        }
                    }) { Text("Rejoindre") }
                }
            }
            SectionTitle("Vos mix")
        }
        val list = load.value
        if (list == null) { if (load.failed) item { Failed { load.attempt++ } } else skeletonRows(3); return@LazyColumn }
        items(list) { CardRow(it.card(), "Mix à plusieurs") }
        if (list.isEmpty()) item { Note("Aucun mix pour l’instant. Il apparaît ici dès qu’un ami a accepté votre invitation.") }
    }
}
