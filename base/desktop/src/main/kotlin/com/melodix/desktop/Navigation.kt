package com.melodix.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp


/** The phone's floating tab bar: a pill, and the search circle beside it. */
@Composable
internal fun BottomBar(tab: Tab, onPick: (Tab) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.clip(CircleShape).background(Panel2).padding(6.dp)) {
            for ((t, label, glyph) in listOf(Triple(Tab.HOME, "Accueil", Glyphs.home), Triple(Tab.LIBRARY, "Bibliothèque", Glyphs.library), Triple(Tab.SETTINGS, "Paramètres", Glyphs.settings))) {
                TabItem(label, glyph, tab == t) { onPick(t) }
            }
        }
        Spacer(Modifier.width(10.dp))
        Box(Modifier.clip(CircleShape).background(Panel2).padding(6.dp)) { TabItem("Recherche", Glyphs.search, tab == Tab.SEARCH) { onPick(Tab.SEARCH) } }
    }
}


@Composable
internal fun TabItem(label: String, glyph: ImageVector, selected: Boolean, onClick: () -> Unit) {
    val color = if (selected) Accent else TextSecondary
    Column(
        Modifier.clip(CircleShape).background(if (selected) Color.White.copy(alpha = 0.12f) else Color.Transparent)
            .clickable { onClick() }.padding(horizontal = 22.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(glyph, null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(color))
        Text(label, color = color, fontSize = 11.sp)
    }
}
