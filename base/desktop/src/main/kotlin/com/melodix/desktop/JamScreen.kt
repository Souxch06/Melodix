package com.melodix.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.JamAvailability
import app.myspoti.api.MyspotiApi
import app.myspoti.api.Page
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val JAM_CODE = Regex("socialsession[/:]([A-Za-z0-9_-]+)")
private val SHORT_LINK = Regex("https://(?:[a-z]+\\.)?spotify\\.link/[A-Za-z0-9_-]+")

/** The Jam code held by an invitation: its link, or the page a short link leads to. */
internal fun jamCode(text: String): String? = JAM_CODE.find(text)?.groupValues?.get(1)

/** [jamCode], following a spotify.link short link first. */
private suspend fun readInvite(text: String): String? {
    jamCode(text)?.let { return it }
    val link = SHORT_LINK.find(text)?.value ?: return null
    return withContext(Dispatchers.IO) {
        okhttp3.OkHttpClient().newCall(okhttp3.Request.Builder().url(link).header("User-Agent", "Mozilla/5.0").build()).execute().use { r ->
            // Some short links answer with a page that holds the target instead of leading to it.
            jamCode(r.request.url.toString()) ?: jamCode(r.body.string())
        }
    }
}

internal val JamPage = DesktopRoute.Page("jam") { onBack -> JamScreen(LocalNav.current.api, onBack) }

/** Spotify Jam: listen together. */
@Composable
internal fun JamScreen(api: MyspotiApi, onBack: () -> Unit) {
    val jam = api.jam
    val nav = LocalNav.current
    val session by jam.session.collectAsState()
    var availability by remember { mutableStateOf<JamAvailability?>(null) }
    var invite by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var ending by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        availability = runCatching { jam.availability() }.getOrDefault(JamAvailability.UNKNOWN)
        // Nothing announces who comes and goes: read again while the page is open.
        while (true) { runCatching { jam.refresh() }; delay(8_000) }
    }
    fun run(done: String?, action: suspend () -> Unit) {
        busy = true
        nav.scope.launch {
            try { action(); notice = done } catch (e: CancellationException) { throw e } catch (e: Exception) { notice = "Spotify a refusé ce Jam" } finally { busy = false }
        }
    }
    val s = session
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding) {
        item { BackHead("Jam", if (s == null) "Écoutez ensemble, chacun sur son appareil, avec une file d’attente commune." else null, onBack) }
        if (s == null) item {
            Column(Modifier.padding(Gutter).widthIn(max = 620.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                when (availability) {
                    null -> Text("Chargement…", color = TextSecondary)
                    JamAvailability.AVAILABLE -> Button({ run("Jam lancé") { jam.start() } }, enabled = !busy) { Text("Lancer un Jam") }
                    JamAvailability.RESTRICTED -> Text("Lancer un Jam nécessite Spotify Premium. Vous pouvez en rejoindre un avec son lien.", color = TextSecondary, fontSize = 15.sp)
                    JamAvailability.UNKNOWN -> Text("Spotify ne dit pas si ce compte peut lancer un Jam. Vous pouvez en rejoindre un avec son lien.", color = TextSecondary, fontSize = 15.sp)
                }
                Text("Rejoindre un Jam", color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
                val join = {
                    if (!busy && invite.isNotBlank()) run(null) {
                        val code = readInvite(invite)
                        if (code == null) notice = "Ce n’est pas un lien de Jam." else { jam.join(code); invite = ""; notice = "Vous avez rejoint le Jam" }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextInput(invite, "Collez le lien d’invitation", Modifier.weight(1f), onEnter = join) { invite = it }
                    Button(join, enabled = !busy && invite.isNotBlank()) { Text("Rejoindre") }
                }
            }
        } else {
            item {
                Column(Modifier.padding(horizontal = Gutter, vertical = 8.dp)) {
                    Text(if (s.members.size == 1) "1 personne écoute" else "${s.members.size} personnes écoutent", color = Accent, fontSize = 16.sp)
                    if (!s.isHost) Text(if (s.listensHere) "Le Jam joue sur cet ordinateur." else "La musique sort sur l’appareil de l’hôte : cet ordinateur la contrôle.", color = TextSecondary, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
                    Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button({ run("Lien d’invitation copié") { putOnClipboard(jam.inviteLink() ?: error("no link")) } }, enabled = !busy) { Text("Copier le lien d’invitation") }
                        TextButton({ if (s.isHost) ending = true else run("Vous avez quitté le Jam") { jam.leave() } }, enabled = !busy) { Text(if (s.isHost) "Terminer le Jam" else "Quitter le Jam", color = Danger) }
                    }
                }
            }
            items(s.members) { m ->
                MediaRow(m.imageUrl, m.name, if (m.host) "Hôte" else "Participant", { nav.open(DesktopRoute.UserDetail(m.userUri)) }, round = true) {
                    if (s.isHost && !m.host) TextButton({ run("${m.name} ne fait plus partie du Jam") { jam.removeMember(m.userUri) } }, enabled = !busy) { Text("Retirer", color = TextSecondary) }
                }
            }
            // Spotify does not say which of the two is on: both are offered, none is shown as chosen.
            if (s.isHost) item {
                Column(Modifier.padding(Gutter)) {
                    Text("Volume réglé par les participants", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ run("Les participants peuvent régler le volume") { jam.setParticipantVolumeControl(true) } }, enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = Panel2, contentColor = TextPrimary)) { Text("Autoriser") }
                        Button({ run("Vous seul réglez le volume") { jam.setParticipantVolumeControl(false) } }, enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = Panel2, contentColor = TextPrimary)) { Text("Interdire") }
                    }
                }
            }
        }
    }
    if (ending) ConfirmPanel("Terminer le Jam", "Le Jam s’arrête pour tous ses participants.", "Terminer", { ending = false }) { run("Jam terminé") { jam.end() } }
}
