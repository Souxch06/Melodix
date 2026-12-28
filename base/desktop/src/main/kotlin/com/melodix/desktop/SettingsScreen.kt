package com.melodix.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp


@Composable
internal fun SettingsScreen(onOpen: (DesktopRoute) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Paramètres", color = TextPrimary, fontSize = 32.sp, fontWeight = FontWeight.Bold)
        SectionTitle("Couleur d’accentuation")
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Accents.forEachIndexed { i, c ->
                Box(Modifier.size(40.dp).clip(CircleShape).background(c)
                    .border(3.dp, if (c == Accent) TextPrimary else Color.Transparent, CircleShape)
                    .semantics { contentDescription = listOf("Vert", "Bleu", "Violet", "Rose", "Orange")[i] }
                    .clickable { chooseAccent(c) })
            }
        }
        SectionTitle("Mon compte")
        TextButton(onClick = { onOpen(DesktopRoute.Profile) }) { Text("Mon profil", color = Accent, fontSize = 15.sp) }
        TextButton(onClick = { onOpen(DesktopRoute.Recents) }) { Text("Écoutés récemment", color = Accent, fontSize = 15.sp) }
    }
}
