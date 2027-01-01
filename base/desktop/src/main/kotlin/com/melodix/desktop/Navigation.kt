package com.melodix.desktop

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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


/** The phone's translucent capsule (tab bar, mini player). */
internal fun Modifier.barGlass(shape: Shape): Modifier =
    if (classicLook) clip(RoundedCornerShape(8.dp)).background(Panel2)
    else clip(shape).background(Color(0xFF2C2C34).copy(alpha = 0.88f)).border(1.dp, Color.White.copy(alpha = 0.12f), shape)


/** The phone's floating tab bar: a pill, and the search circle beside it. */
@Composable
internal fun BottomBar(tab: Tab, onPick: (Tab) -> Unit) {
    if (classicLook) return ClassicBottomBar(tab, onPick)
    Box(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp), contentAlignment = Alignment.Center) {
        Row(Modifier.widthIn(max = 540.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).barGlass(CircleShape).padding(6.dp)) {
                for ((t, label, glyph) in listOf(Triple(Tab.HOME, "Accueil", Glyphs.home), Triple(Tab.LIBRARY, "Bibliothèque", Glyphs.library), Triple(Tab.EFFECTS, "Effets", Glyphs.effects), Triple(Tab.SETTINGS, "Paramètres", Glyphs.settings))) {
                    TabItem(label, glyph, tab == t, Modifier.weight(1f)) { onPick(t) }
                }
            }
            Spacer(Modifier.width(10.dp))
            val search = tab == Tab.SEARCH
            Box(
                Modifier.size(62.dp).barGlass(CircleShape).selectable(search, role = Role.Tab) { onPick(Tab.SEARCH) }
                    .semantics { contentDescription = "Recherche" },
                contentAlignment = Alignment.Center,
            ) {
                Image(Glyphs.search, null, Modifier.size(24.dp), colorFilter = ColorFilter.tint(if (search) Accent else Color.White.copy(alpha = 0.65f)))
            }
        }
    }
}


@Composable
private fun TabItem(label: String, glyph: ImageVector, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val color = if (selected) Accent else Color.White.copy(alpha = 0.65f)
    Column(
        modifier.clip(CircleShape).background(if (selected) Color.White.copy(alpha = 0.12f) else Color.Transparent)
            .selectable(selected, role = Role.Tab) { onClick() }.padding(vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(glyph, null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(color))
        Text(label, color = color, fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
    }
}

/** The Classic bar: docked, flat, every tab with its name, the chosen one in white. */
@Composable
private fun ClassicBottomBar(tab: Tab, onPick: (Tab) -> Unit) {
    // Spread over a whole wide window, the tabs would be far apart.
    Box(Modifier.fillMaxWidth().background(Bg).padding(top = 6.dp, bottom = 10.dp), contentAlignment = Alignment.Center) {
    Row(Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
        for ((t, label, glyph) in listOf(
            Triple(Tab.HOME, "Accueil", Glyphs.home), Triple(Tab.SEARCH, "Rechercher", Glyphs.search), Triple(Tab.LIBRARY, "Bibliothèque", Glyphs.library),
            Triple(Tab.EFFECTS, "Effets", Glyphs.effects), Triple(Tab.SETTINGS, "Paramètres", Glyphs.settings),
        )) {
            val color = if (tab == t) TextPrimary else TextSecondary
            Column(Modifier.weight(1f).selectable(tab == t, role = Role.Tab) { onPick(t) }.padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Image(glyph, null, Modifier.size(24.dp), colorFilter = ColorFilter.tint(color))
                Text(label, color = color, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.padding(top = 3.dp))
            }
        }
    }
    }
}
