package com.music.spotui.ui.components

import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.sync.withPermit
import com.music.spotui.ui.theme.tone
import com.music.spotui.ui.theme.AppText
import com.music.spotui.ui.theme.AppMuted

import androidx.compose.ui.res.stringResource

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.bumptech.glide.integration.compose.placeholder
import app.myspoti.engine.R
import androidx.compose.ui.res.pluralStringResource
import com.music.spotui.data.api.SpotifySync
import com.music.spotui.data.entity.SongsModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val SpotifyGreen: Color get() = com.music.spotui.ui.theme.AppAccent

// the most a picker waits for its full list before showing the last one (or the quick one).
private const val PICKER_LOAD_MS = 15_000L

/**
 * Spotify's "Saved in" sheet: Liked Songs plus every user playlist, each row
 * toggling the track in/out of it (mirrored to the real Spotify account), and a
 * stringResource(R.string.add_to_playlist_new_playlist_button_text) action that creates one on Spotify with the track in it.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalGlideComposeApi::class)
@Composable
fun SavedInSheet(
    song: SongsModel,
    context: Context,
    onDismiss: () -> Unit,
    onLikedChanged: (Boolean) -> Unit = {},
    /** Only the playlists holding the song, to take it out of one. */
    removeOnly: Boolean = false,
) {
    if (song.url.removePrefix("catalog:").startsWith("ytmusic:track:")) {
        YtmPlaylistPicker(song, onDismiss)
        return
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val liked = com.music.spotui.di.rememberTrackSaved(song.spotifyTrackId)
    var playlists by remember { mutableStateOf<List<com.music.spotui.data.api.EditablePlaylist>?>(null) }
    // playlistId → does it contain this track (filled lazily per row).
    val scope = rememberCoroutineScope()
    val membership = remember { mutableStateMapOf<String, Boolean>() }
    // Removing asks about every playlist: a few at a time.
    val gate = remember { kotlinx.coroutines.sync.Semaphore(4) }
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    // Folders opened so far (uri to name); the last one is shown.
    val folders = remember { androidx.compose.runtime.mutableStateListOf<Pair<String, String>>() }
    val folder = folders.lastOrNull()

    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    LaunchedEffect(folder?.first, attempt) {
        // Only playlists the user can change (theirs and collaborative ones), level by level: the
        // last list of the level at once, read again behind it. Every read is bounded.
        val lists = com.music.spotui.data.api.EditablePlaylists
        failed = false
        playlists = lists.cachedLevel(folder?.first)
        // Nothing kept yet: the flat list first (quick), the folders when the library is read.
        if (playlists == null && folder == null) playlists = lists.loadOrNull()
        kotlinx.coroutines.withTimeoutOrNull(PICKER_LOAD_MS) { lists.level(folder?.first) }?.let { playlists = it }
        failed = playlists == null
    }
    androidx.activity.compose.BackHandler(enabled = folders.isNotEmpty()) { folders.removeAt(folders.lastIndex) }

    fun createNow() {
        val name = newName.trim().ifBlank { context.getString(R.string.my_playlist) }
        creating = false
        newName = ""
        val appContext = context.applicationContext
        SpotifySync.createPlaylistWithTrack(context, name, song.spotifyTrackId, folderUri = folder?.first) { ok ->
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                android.widget.Toast.makeText(appContext, if (ok) appContext.getString(R.string.local_added_to, name) else appContext.getString(R.string.playlist_change_refused), android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        onDismiss()
    }

    com.music.spotui.ui.components.LookSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tone(0xFF1A1A1A),
    ) {
        Column(modifier = Modifier.navigationBarsPadding().imePadding()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp, 4.dp, 20.dp, 12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f, fill = false)) {
                    if (folder != null) Icon(
                        Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = AppText,
                        modifier = Modifier.padding(end = 12.dp).size(24.dp).clickable { folders.removeAt(folders.lastIndex) },
                    )
                    Text(folder?.second ?: stringResource(if (removeOnly) R.string.context_menu_remove_from_a_playlist else R.string.add_to_playlist_saved_in_section_header), color = AppText,
                        fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!removeOnly) Text(
                    stringResource(R.string.add_to_playlist_new_playlist_button_text),
                    color = SpotifyGreen,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { creating = true },
                )
            }

            if (creating) {
                TextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.playlist_name), color = Color.Gray) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { createNow() }),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = tone(0xFF2A2A2A),
                        unfocusedContainerColor = tone(0xFF2A2A2A),
                        focusedTextColor = AppText,
                        unfocusedTextColor = AppText,
                        cursorColor = SpotifyGreen,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp, 0.dp, 20.dp, 8.dp)
                        .clip(RoundedCornerShape(8.dp)),
                )
                Row(modifier = Modifier.padding(20.dp, 0.dp, 20.dp, 8.dp)) {
                    Text(
                        stringResource(R.string.create_playlist_create_button),
                        color = SpotifyGreen,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { createNow() },
                    )
                    Spacer(Modifier.width(24.dp))
                    Text(
                        stringResource(R.string.add_to_playlist_button_cancel),
                        color = Color.Gray,
                        fontSize = 14.sp,
                        modifier = Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { creating = false; newName = "" },
                    )
                }
            }

            if (removeOnly) Text(stringResource(R.string.remove_from_playlist_hint), color = Color.Gray, fontSize = 13.sp, modifier = Modifier.padding(20.dp, 0.dp, 20.dp, 8.dp))
            else {
            // ── Liked Songs ──
            if (folder == null) SavedInRow(
                name = stringResource(R.string.collection_liked_songs_title),
                subtitle = "",
                saved = liked,
                cover = {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                Brush.linearGradient(listOf(Color(0xFF4A39EA), Color(0xFF868AE1)))
                            ),
                    ) {
                        Icon(Icons.Default.Favorite, contentDescription = null, tint = AppText, modifier = Modifier.size(20.dp))
                    }
                },
            ) {
                com.music.spotui.di.SongPlayer.setTrackSaved(song.spotifyTrackId, !liked)
                onLikedChanged(!liked)
            }
            }

            when (val list = playlists) {
                null -> if (failed) PlaylistsFailed { attempt++ } else Text(stringResource(R.string.loading_playlists), color = Color.Gray, fontSize = 14.sp, modifier = Modifier.padding(20.dp, 12.dp))
                // Said, rather than Liked Songs alone looking like all there is (reported in the Immersive look).
                emptyList<com.music.spotui.data.api.EditablePlaylist>() -> if (folder == null) Text(stringResource(R.string.add_to_playlist_empty),
                    color = Color.Gray, fontSize = 14.sp, modifier = Modifier.padding(20.dp, 12.dp))
                else -> LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                    items(list.size) { i ->
                        val pl = list[i]
                        if (pl.isFolder) {
                            FolderRow(pl.name, pluralStringResource(R.plurals.add_to_playlist_folder_subtitle_playlists_count, pl.trackCount, pl.trackCount.toString())) {
                                folders.add(pl.folderUri!! to pl.name)
                            }
                            return@items
                        }
                        // Resolve membership lazily (cached per session in SpotifySync).
                        LaunchedEffect(pl.id, song.spotifyTrackId) {
                            if (membership[pl.id] == null && song.spotifyTrackId.isNotBlank()) {
                                membership[pl.id] = gate.withPermit {
                                    withContext(Dispatchers.IO) { SpotifySync.playlistTrackIds(context, pl.id)?.contains(song.spotifyTrackId) }
                                } ?: return@LaunchedEffect
                            }
                        }
                        val saved = membership[pl.id] == true
                        if (removeOnly && !saved) return@items
                        SavedInRow(
                            name = pl.name,
                            subtitle = pluralStringResource(R.plurals.liked_songs_header_metadata_text, pl.trackCount, pl.trackCount),
                            saved = saved,
                            cover = {
                                GlideImage(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(4.dp)),
                                    model = pl.imageUrl,
                                    contentScale = ContentScale.Crop,
                                    failure = placeholder(R.drawable.placeholder),
                                    loading = placeholder(R.drawable.placeholder),
                                    contentDescription = "",
                                )
                            },
                        ) {
                            if (song.spotifyTrackId.isBlank()) return@SavedInRow
                            // Not checked yet: adding now could put the song in twice.
                            if (membership[pl.id] == null) {
                                scope.launch {
                                    val ids = withContext(Dispatchers.IO) { SpotifySync.playlistTrackIds(context, pl.id) }
                                    if (ids == null) android.widget.Toast.makeText(context, context.getString(R.string.playlist_check_failed, pl.name), android.widget.Toast.LENGTH_SHORT).show()
                                    else membership[pl.id] = song.spotifyTrackId in ids
                                }
                                return@SavedInRow
                            }
                            membership[pl.id] = !saved
                            // Refused by Spotify: back to the real state, and say so.
                            // Done or refused: say it, so nobody has to open the playlist to check.
                            val done: (Boolean) -> Unit = { ok ->
                                android.os.Handler(android.os.Looper.getMainLooper()).post {
                                    if (!ok) membership[pl.id] = saved
                                    val text = when {
                                        !ok -> context.getString(R.string.playlist_change_refused)
                                        saved -> context.getString(R.string.removed_from, pl.name)
                                        else -> context.getString(R.string.local_added_to, pl.name)
                                    }
                                    android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }
                            if (saved) SpotifySync.removeTrackFromPlaylist(context, pl.id, song.spotifyTrackId, done)
                            else SpotifySync.addTrackToPlaylist(context, pl.id, song.spotifyTrackId, done)
                        }
                    }
                }
            }
            // Spotify's own "Done": closes the sheet once the changes are made.
            Box(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.done),
                    color = Color.Black, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(SpotifyGreen)
                        .clickable(onClick = onDismiss).padding(horizontal = 36.dp, vertical = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun FolderRow(name: String, subtitle: String, onOpen: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(4.dp)).background(tone(0xFF333333)),
        ) {
            Icon(Icons.Outlined.Folder, contentDescription = null, tint = AppMuted, modifier = Modifier.size(24.dp))
        }
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(name, color = AppText, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = AppMuted, fontSize = 13.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = AppMuted)
    }
}

@Composable
private fun SavedInRow(
    name: String,
    subtitle: String,
    saved: Boolean,
    cover: @Composable () -> Unit,
    onToggle: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onToggle() }
            .padding(20.dp, 8.dp),
    ) {
        cover()
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 14.dp, end = 8.dp),
        ) {
            Text(name, color = AppText, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) {
                Text(subtitle, color = Color.Gray, fontSize = 13.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
        if (saved) {
            Icon(Icons.Default.CheckCircle, contentDescription = stringResource(R.string.curation_button_saved_text), tint = SpotifyGreen, modifier = Modifier.size(26.dp))
        } else {
            Icon(Icons.Default.Add, contentDescription = stringResource(R.string.add_to_playlist_new_playlist_button_text), tint = AppMuted, modifier = Modifier.size(26.dp))
        }
    }
}
