package com.music.spotui.ui.immersive.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.myspoti.engine.R
import app.myspoti.host.android.NotificationButton
import app.myspoti.host.android.NotificationLayout
import app.myspoti.host.android.PlaybackService
import com.music.spotui.ui.immersive.Immersive
import app.myspoti.host.android.R as HostR

private fun icon(b: NotificationButton) = when (b) {
    NotificationButton.PREVIOUS -> HostR.drawable.msp_ic_previous
    NotificationButton.NEXT -> HostR.drawable.msp_ic_next
    NotificationButton.LIKE -> HostR.drawable.msp_ic_like
    NotificationButton.SHUFFLE -> HostR.drawable.msp_ic_shuffle_on
    NotificationButton.REPEAT -> HostR.drawable.msp_ic_repeat_on
    NotificationButton.BACK -> HostR.drawable.msp_ic_replay_15
    NotificationButton.FORWARD -> HostR.drawable.msp_ic_forward_15
}

private fun label(b: NotificationButton) = when (b) {
    NotificationButton.PREVIOUS -> HostR.string.msp_previous
    NotificationButton.NEXT -> HostR.string.msp_next
    NotificationButton.LIKE -> HostR.string.msp_like
    NotificationButton.SHUFFLE -> R.string.notification_buttons_shuffle
    NotificationButton.REPEAT -> HostR.string.msp_repeat
    NotificationButton.BACK -> HostR.string.msp_back_15
    NotificationButton.FORWARD -> HostR.string.msp_forward_15
}

/** The notification's buttons around play / pause: pick a place, then what goes there (a button already placed swaps). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NotificationButtonsEditor() {
    val ctx = LocalContext.current
    var layout by remember { mutableStateOf(PlaybackService.notificationButtons(ctx)) }
    var slot by remember { mutableIntStateOf(0) }
    fun save(new: List<NotificationButton>) { layout = new; PlaybackService.setNotificationButtons(ctx, new) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.notification_buttons_detail), style = Immersive.Caption)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            @Composable
            fun place(i: Int) {
                val name = stringResource(label(layout[i]))
                val position = stringResource(R.string.notification_buttons_place, i + 1)
                Box(
                    Modifier.size(48.dp)
                        .semantics { contentDescription = "$position, $name"; selected = slot == i }
                        .clip(CircleShape).background(Color.White.copy(alpha = if (slot == i) 0.18f else 0.07f))
                        .then(if (slot == i) Modifier.border(2.dp, Immersive.Accent, CircleShape) else Modifier)
                        .clickable { slot = i },
                    contentAlignment = Alignment.Center,
                ) { Icon(painterResource(icon(layout[i])), null, tint = Immersive.Text, modifier = Modifier.size(24.dp)) }
            }
            place(0)
            place(1)
            Icon(painterResource(HostR.drawable.msp_ic_play), stringResource(HostR.string.msp_play), tint = Immersive.Text, modifier = Modifier.size(32.dp))
            place(2)
            place(3)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (b in NotificationButton.entries) {
                val here = layout[slot] == b
                Row(
                    Modifier.clip(RoundedCornerShape(20.dp))
                        .background(if (here) Immersive.Accent.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.07f))
                        .semantics { selected = here }
                        .clickable { save(NotificationLayout.place(layout, slot, b)) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(icon(b)), null, tint = Immersive.Text, modifier = Modifier.size(18.dp))
                    Text(stringResource(label(b)), style = Immersive.Body)
                }
            }
        }
        Text(
            stringResource(R.string.notification_buttons_reset), style = Immersive.Body, color = Immersive.Accent,
            modifier = Modifier.clickable { save(NotificationLayout.DEFAULT) }.padding(vertical = 8.dp),
        )
    }
}
