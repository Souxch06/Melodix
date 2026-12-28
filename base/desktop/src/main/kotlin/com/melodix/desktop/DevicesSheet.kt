package com.melodix.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.Device
import app.myspoti.api.MyspotiApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull

private fun deviceGlyph(type: String) = when {
    "PHONE" in type.uppercase() || "TABLET" in type.uppercase() -> MoreGlyphs.phone
    "TV" in type.uppercase() || "CAST" in type.uppercase() || "CONSOLE" in type.uppercase() -> MoreGlyphs.tv
    "SPEAKER" in type.uppercase() || "AVR" in type.uppercase() || "AUDIO" in type.uppercase() -> MoreGlyphs.speaker
    else -> MoreGlyphs.computer
}

private fun Device.shownName() = if (local) "Cet ordinateur" else name

/** Where the music plays: the device playing now with its volume, and the others to send it to. */
@Composable
internal fun DevicesSheet(api: MyspotiApi) {
    val devices by api.devices.devices.collectAsState()
    val state by api.player.state.collectAsState()
    val scope = rememberCoroutineScope()
    var read by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { api.devices.refresh() }; read = true }
    val active = devices.firstOrNull { it.active }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Écouter sur", color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton({ scope.act { api.devices.refresh() } }) { Text("Actualiser", color = TextSecondary) }
        }
        if (active != null) Column(Modifier.padding(vertical = 10.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.10f)).padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(active.shownName(), color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    state?.item?.let { Text("${it.name} — ${it.artists.joinToString(", ") { a -> a.name }}", color = Accent, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp)) }
                }
                Image(deviceGlyph(active.type), null, Modifier.size(36.dp), colorFilter = ColorFilter.tint(Accent))
            }
            // This computer's volume is the player's own bar.
            val level = active.volume
            if (!active.local && level != null) {
                Spacer(Modifier.height(10.dp))
                VolumeRow(level.toFloat()) { if (!api.devices.setVolume(active.id, it.toDouble())) error("volume refused") }
            }
        }
        val others = devices.filter { !it.active }
        others.forEach { d ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) {
                    scope.act("Lecture sur ${d.shownName()}") { if (d.local) api.devices.pullHere() else api.devices.transfer(d.id, play = true); api.devices.refresh() }
                }.padding(horizontal = 12.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(deviceGlyph(d.type), null, Modifier.size(28.dp), colorFilter = ColorFilter.tint(TextPrimary))
                Spacer(Modifier.width(16.dp))
                Text(d.shownName(), color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (others.isEmpty()) Text(if (read) "Aucun autre appareil trouvé. Ouvrez Spotify sur l’appareil voulu, puis actualisez." else "Recherche des appareils…", color = TextSecondary, fontSize = 14.sp, modifier = Modifier.padding(12.dp))
    }
}

/** A volume bar: drag, wheel or arrows. While it moves only the latest level is sent. */
@Composable
internal fun VolumeRow(level: Float, modifier: Modifier = Modifier, send: suspend (Float) -> Unit) {
    var shown by remember(level) { mutableStateOf(level.coerceIn(0f, 1f)) }
    val wanted = remember { MutableStateFlow<Float?>(null) }
    val sender by rememberUpdatedState(send)
    LaunchedEffect(Unit) {
        wanted.filterNotNull().collect {
            try { sender(it) } catch (e: CancellationException) { throw e } catch (e: Exception) { notice = "Impossible de régler le volume." }
        }
    }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Image(PlayerIcons.volumeDown, null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(TextSecondary))
        ThinBar(shown, Modifier.weight(1f).padding(horizontal = 10.dp), "Volume", live = true, wheel = true) { shown = it; wanted.value = it }
        Image(PlayerIcons.volumeUp, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(TextSecondary))
    }
}
