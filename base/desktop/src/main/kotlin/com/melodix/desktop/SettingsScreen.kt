package com.melodix.desktop

import androidx.compose.ui.Alignment
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp


@Composable
internal fun SettingsScreen(onOpen: (DesktopRoute) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 16.dp, bottom = BarsRoom)) {
        PageTitle("Paramètres")
        SectionTitle("Couleur d’accentuation")
        Row(Modifier.padding(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Chip("Couleur de la pochette", chosenAccent == null) { chooseAccent(null) }
            Accents.forEachIndexed { i, c ->
                Box(Modifier.size(40.dp).clip(CircleShape).background(c)
                    .border(3.dp, if (c == chosenAccent) TextPrimary else Color.Transparent, CircleShape)
                    .semantics { contentDescription = listOf("Vert", "Bleu", "Violet", "Rose", "Orange")[i] }
                    .clickable { chooseAccent(c) })
            }
        }
        SectionTitle("Mon compte")
        Text("Mon profil", color = TextPrimary, fontSize = 16.sp, modifier = Modifier.fillMaxWidth().clickable { onOpen(DesktopRoute.Profile) }.padding(horizontal = Gutter, vertical = 12.dp))
        Text("Écoutés récemment", color = TextPrimary, fontSize = 16.sp, modifier = Modifier.fillMaxWidth().clickable { onOpen(DesktopRoute.Recents) }.padding(horizontal = Gutter, vertical = 12.dp))
    }
}
