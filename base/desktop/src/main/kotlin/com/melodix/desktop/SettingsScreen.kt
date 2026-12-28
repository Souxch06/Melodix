package com.melodix.desktop

import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.width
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
internal fun SettingsScreen(onOpen: (DesktopRoute) -> Unit, onSignOut: () -> Unit) {
    var leaving by remember { mutableStateOf(false) }
    val links = LocalUriHandler.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = BarsRoom)) {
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
        SettingRow("Mon profil") { onOpen(DesktopRoute.Profile) }
        SettingRow("Écoutés récemment") { onOpen(DesktopRoute.Recents) }
        if (!leaving) SettingRow("Se déconnecter de Spotify") { leaving = true }
        else Row(Modifier.padding(horizontal = Gutter, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Se déconnecter de ce PC ?", color = TextPrimary, fontSize = 16.sp)
            Chip("Se déconnecter", true, onSignOut)
            Chip("Annuler", false) { leaving = false }
        }
        SectionTitle("Raccourcis clavier")
        for ((keys, what) in listOf(
            "Espace" to "Lecture ou pause", "Ctrl + → / ←" to "Titre suivant ou précédent", "Ctrl + F" to "Rechercher",
            "Échap" to "Fermer le lecteur ou revenir en arrière", "Clic droit" to "Options d’un titre",
        )) Row(Modifier.padding(horizontal = Gutter, vertical = 6.dp)) {
            Text(keys, color = Accent, fontSize = 15.sp, modifier = Modifier.width(140.dp))
            Text(what, color = TextSecondary, fontSize = 15.sp)
        }
        SectionTitle("À propos")
        SettingRow("Melodix ${System.getProperty("jpackage.app-version") ?: "(développement)"}", "Logiciel libre sous licence GPL-3.0, basé sur Myspoti") { links.openUri("https://github.com/Souxch06/Melodix") }
        SettingRow("Ouvrir le journal", "À joindre si vous signalez un problème") {
            runCatching { java.awt.Desktop.getDesktop().open(DesktopPaths.home) }.onFailure { notice = "Dossier : ${DesktopPaths.home}" }
        }
    }
}

@Composable
private fun SettingRow(title: String, detail: String? = null, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = Gutter, vertical = 12.dp)) {
        Text(title, color = TextPrimary, fontSize = 16.sp)
        detail?.let { Text(it, color = TextSecondary, fontSize = 13.sp) }
    }
}
