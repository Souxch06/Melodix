package com.melodix.desktop

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.isTraySupported
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

internal var streamingQuality by pref("quality.streaming", "auto")

/** One setting: its row, and what the search field finds it by ([title] and [words]). */
internal class Setting(val title: String, val words: String = "", val row: @Composable () -> Unit)

internal class SettingsPage(val title: String, val subtitle: String, val glyph: ImageVector, val settings: List<Setting>, val head: (@Composable () -> Unit)? = null)

/** The settings holding every word of [query] in their name, their words or their page's; accents and capitals do not matter. */
internal fun searchSettings(pages: List<SettingsPage>, query: String): List<Pair<SettingsPage, Setting>> {
    val asked = fold(query).split(' ').filter { it.isNotBlank() }
    if (asked.isEmpty()) return emptyList()
    return pages.flatMap { p -> p.settings.filter { s -> fold("${s.title} ${s.words} ${p.title}").let { text -> asked.all { it in text } } }.map { p to it } }
}

/** The hub: a search over every setting, then the pages. */
@Composable
internal fun SettingsScreen(onSignOut: () -> Unit, onLanguage: () -> Unit, onQuit: () -> Unit) {
    val nav = LocalNav.current
    val pages = remember { settingsPages(onSignOut, onLanguage, onQuit) }
    var query by remember { mutableStateOf("") }
    Centred { wide ->
        PageTitle("Paramètres")
        TextInput(query, "Rechercher un réglage", Modifier.padding(horizontal = Gutter, vertical = 8.dp).fillMaxWidth()) { query = it }
        if (query.isBlank()) {
            // One tile per page, side by side when the window has the room.
            pages.chunked(if (wide) 2 else 1).forEach { row ->
                Row(Modifier.padding(horizontal = Gutter, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { p ->
                        val update = knownUpdate?.takeIf { p.title == "Mises à jour" }
                        Row(
                            Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(Panel.copy(alpha = 0.92f))
                                .clickable(role = Role.Button) { nav.open(DesktopRoute.Page("settings/${p.title}") { back -> SettingsPageScreen(p, back) }) }
                                .padding(horizontal = 18.dp, vertical = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(44.dp).background(Accent.copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) {
                                Image(p.glyph, null, Modifier.size(24.dp), colorFilter = ColorFilter.tint(Accent))
                            }
                            Labels(p.title, update?.let { "Version ${it.version} disponible" } ?: p.subtitle)
                        }
                    }
                }
            }
        } else {
            val hits = searchSettings(pages, query)
            if (hits.isEmpty()) Text("Aucun réglage ne correspond.", color = TextSecondary, fontSize = 15.sp, modifier = Modifier.padding(horizontal = Gutter, vertical = 16.dp))
            hits.groupBy({ it.first }, { it.second }).forEach { (p, list) ->
                SectionTitle(p.title)
                Settings(list, Modifier.padding(horizontal = Gutter))
            }
        }
    }
}

/** The settings' column: in the middle of the window, never stretched across a wide one. */
@Composable
private fun Centred(content: @Composable androidx.compose.foundation.layout.ColumnScope.(wide: Boolean) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = BarsRoom), horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.widthIn(max = 1180.dp).fillMaxWidth()) {
            val wide = maxWidth >= 860.dp
            Column { content(wide) }
        }
    }
}

@Composable
internal fun SettingsPageScreen(page: SettingsPage, onBack: () -> Unit) {
    Centred { wide ->
        BackHead(page.title, page.subtitle, onBack)
        page.head?.invoke()
        // Two columns once there is enough to fill both.
        if (wide && page.settings.size >= 4) Row(Modifier.padding(horizontal = Gutter, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            val half = page.settings.size / 2
            Settings(page.settings.take(half), Modifier.weight(1f))
            Settings(page.settings.drop(half), Modifier.weight(1f))
        } else Settings(page.settings, Modifier.padding(horizontal = Gutter, vertical = 10.dp).widthIn(max = 760.dp).align(Alignment.CenterHorizontally))
    }
}

/** Each setting on its own card. */
@Composable
private fun Settings(list: List<Setting>, modifier: Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
    list.forEach { s -> Card { s.row() } }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel.copy(alpha = 0.92f))) { content() }
}

// ── Rows ──

@Composable
private fun Labels(title: String, detail: String?, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(title, color = TextPrimary, fontSize = 16.sp)
        detail?.let { Text(it, color = TextSecondary, fontSize = 13.sp, lineHeight = 17.sp) }
    }
}

private val RowPad = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 13.dp)

@Composable
private fun ActionRow(title: String, detail: String? = null, onClick: () -> Unit) =
    Box(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)) { Labels(title, detail, RowPad) }

@Composable
private fun InfoRow(title: String, detail: String) = Labels(title, detail, RowPad)

@Composable
private fun ToggleRow(title: String, detail: String?, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(on, enabled, Role.Switch, onValueChange = onChange).then(RowPad), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Labels(title, detail, Modifier.weight(1f))
        Switch(on, null, enabled = enabled, colors = SwitchDefaults.colors(checkedTrackColor = Accent, checkedThumbColor = Color.Black))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChoiceRow(title: String, detail: String?, options: List<Pair<String, T>>, selected: T, onPick: (T) -> Unit) {
    Column(RowPad, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Labels(title, detail)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, value) in options) Chip(label, value == selected) { onPick(value) }
        }
    }
}

/** [onSet] comes when the mouse lets go: each one writes the settings file. */
@Composable
private fun SliderRow(title: String, detail: String?, value: Float, range: ClosedFloatingPointRange<Float>, label: (Float) -> String, onSet: (Float) -> Unit) {
    var moving by remember(value) { mutableStateOf(value) }
    Column(RowPad) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Labels(title, detail, Modifier.weight(1f))
            Text(label(moving), color = Accent, fontSize = 15.sp)
        }
        val span = range.endInclusive - range.start
        ThinBar((moving - range.start) / span, Modifier.fillMaxWidth().padding(top = 8.dp), label = title) { moving = range.start + it * span; onSet(moving) }
    }
}

/** An action that cannot be taken back asks once more. */
@Composable
private fun ConfirmRow(title: String, detail: String?, question: String, yes: String, onYes: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    if (!asking) ActionRow(title, detail) { asking = true }
    else Column(RowPad, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(question, color = TextPrimary, fontSize = 16.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Chip(yes, true) { asking = false; onYes() }
            Chip("Annuler", false) { asking = false }
        }
    }
}

@Composable
private fun Dot(color: Color, name: String, chosen: Boolean, size: Int = 34, onClick: () -> Unit) =
    Box(Modifier.size(size.dp).clip(CircleShape).background(color).border(3.dp, if (chosen) TextPrimary else Color.Transparent, CircleShape)
        .semantics { contentDescription = name }.selectable(chosen, role = Role.RadioButton, onClick = onClick))

// ── The pages ──

internal fun settingsPages(onSignOut: () -> Unit, onLanguage: () -> Unit, onQuit: () -> Unit) = listOf(
    SettingsPage("Apparence", "Thèmes, couleurs, fond d’écran et icône", SettingsGlyphs.look, lookSettings(onLanguage)),
    SettingsPage("Lecture", "Démarrage, volume, qualité et zone de notification", Glyphs.play, playbackSettings()),
    SettingsPage("Paroles", "Sources, taille et alignement", SettingsGlyphs.lyrics, lyricsSettings()),
    SettingsPage("Statistiques d’écoute", "Vos titres et artistes préférés sur ce PC", Glyphs.effects, statsSettings()) { StatsBody(remember(historyChanged) { listenHistory.all() }) },
    SettingsPage("Compte", "Votre compte Spotify sur ce PC", SettingsGlyphs.account, accountSettings(onSignOut)),
    SettingsPage("Stockage", "Ce que Melodix garde sur ce PC", SettingsGlyphs.storage, storageSettings()),
    SettingsPage("Sauvegarde", "Exporter et retrouver vos réglages", SettingsGlyphs.backup, backupSettings()),
    SettingsPage("Mises à jour", "Version installée et dernière version", SettingsGlyphs.update, listOf(Setting("Mises à jour", "version installer télécharger nouveau") { UpdateRow(onQuit) })),
    SettingsPage("Raccourcis", "Le clavier et la souris dans Melodix", SettingsGlyphs.keyboard, shortcuts),
    SettingsPage("À propos", "Version, licence et diagnostic", SettingsGlyphs.about, aboutSettings()),
)

/** Bumped when the history is cleared, for the pages already open. */
private var historyChanged by mutableStateOf(0)

private val languages = listOf("Comme Windows" to "", "Français" to "fr", "English" to "en", "Español" to "es", "Deutsch" to "de", "Italiano" to "it", "Português (Brasil)" to "pt-BR",
    "Nederlands" to "nl", "Polski" to "pl", "Türkçe" to "tr", "Svenska" to "sv", "日本語" to "ja", "한국어" to "ko")

@OptIn(ExperimentalLayoutApi::class)
private fun lookSettings(onLanguage: () -> Unit) = listOf(
    Setting("Couleur d’accentuation", "accent couleur pochette teinte palette") {
        var palette by remember { mutableStateOf(false) }
        Column(RowPad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Labels("Couleur d’accentuation", "Les boutons, l’onglet choisi et le titre en cours")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Chip("Couleur de la pochette", chosenAccent == null) { chooseAccent(null) }
                Accents.forEachIndexed { i, c -> Dot(c, AccentNames[i], c == chosenAccent) { chooseAccent(c) } }
                Chip(if (palette) "Moins de couleurs" else "Plus de couleurs", false) { palette = !palette }
            }
            if (palette) FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for ((name, c) in Palette) Dot(c, name, c == chosenAccent, 28) { chooseAccent(c) }
            }
        }
    },
    Setting("Teinte personnalisée", "accent couleur") {
        val hue = java.awt.Color(Accent.toArgb()).let { java.awt.Color.RGBtoHSB(it.red, it.green, it.blue, null)[0] * 360f }
        SliderRow("Teinte personnalisée", "Votre propre couleur d’accentuation", hue, 0f..360f, { "${it.roundToInt()}°" }) { chooseAccent(Color.hsl(it.coerceIn(0f, 360f), 0.85f, 0.64f)) }
    },
    Setting("Thème", "couleurs fond catppuccin rosé pine dracula nord gruvbox tokyo night noir sombre") {
        Column(RowPad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Labels("Thème", "Les couleurs des pages, des cartes et du texte ; chacun apporte sa couleur d’accentuation")
            BoxWithConstraints {
                val columns = (maxWidth / 180.dp).toInt().coerceIn(2, 4)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (row in Themes.chunked(columns)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (t in row) {
                            val chosen = t === currentTheme
                            Row(
                                Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(t.bg).border(2.dp, if (chosen) Accent else t.muted.copy(alpha = 0.3f), RoundedCornerShape(14.dp))
                                    .selectable(chosen, role = Role.RadioButton) { chooseTheme(t) }.padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(18.dp).background(t.accent ?: Accent, CircleShape))
                                Text(t.name, color = t.text, fontSize = 13.sp, lineHeight = 16.sp, maxLines = 2)
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    },
    Setting("Fond d’écran", "image photo arrière-plan wallpaper") {
        val scope = rememberCoroutineScope()
        fun choose() { pickFile("Choisir une image")?.let { f -> scope.act("Fond d’écran changé") { setWallpaper(f) } } }
        if (wallpaper.isEmpty()) ActionRow("Fond d’écran", "Une image derrière chaque page ; elle est copiée dans le dossier de Melodix", ::choose)
        else Column(RowPad, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Labels("Fond d’écran", "Une image est affichée derrière chaque page")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Chip("Changer l’image", true, ::choose); Chip("Retirer", false) { removeWallpaper() } }
        }
    },
    Setting("Assombrissement du fond d’écran", "image luminosité") {
        SliderRow("Assombrissement du fond d’écran", "La couleur de la page recouvre l’image pour que le texte reste lisible", wallpaperDim.toFloat(), 0f..90f, { "${it.roundToInt()} %" }) { wallpaperDim = it.roundToInt() }
    },
    Setting("Taille du texte", "police grand petit zoom") {
        ChoiceRow("Taille du texte", "S’ajoute à l’échelle de Windows", listOf("90 %" to 0.9f, "100 %" to 1f, "110 %" to 1.1f, "125 %" to 1.25f, "140 %" to 1.4f), textScale) { textScale = it }
    },
    Setting("Réduire les animations", "mouvement accessibilité") {
        ToggleRow("Réduire les animations", "Les paroles passent d’une ligne à l’autre sans glisser", reduceMotion) { reduceMotion = it }
    },
    Setting("Canvas", "vidéo boucle pochette animation") {
        ToggleRow("Canvas", "La courte vidéo du titre remplace la pochette dans le lecteur", canvasEnabled) { canvasEnabled = it }
    },
    Setting("Affichage Classique", "immersive classique apparence style spotify") { ToggleRow("Affichage Classique", "Gris plats, vert, barres en bas collées, comme le mode Classique du téléphone", classicLook) { classicLook = it } },
    Setting("Police du système", "typographie inter segoe") { ToggleRow("Police du système", "Celle de Windows à la place d’Inter", systemFont) { systemFont = it } },
    Setting("Barre de volume dans le lecteur", "son") { ToggleRow("Barre de volume dans le lecteur", "Sous les boutons, en grand écran", playerVolumeBar) { playerVolumeBar = it } },
    Setting("Animer la pochette", "lecteur pause mouvement") { ToggleRow("Animer la pochette", "Elle recule quand le titre est en pause", animateCover) { animateCover = it } },
    Setting("Couleurs de la pochette dans le lecteur", "fond arrière-plan") { ToggleRow("Couleurs de la pochette dans le lecteur", "Désactivé, le fond reste uni", playerColours) { playerColours = it } },
    Setting("Masquer le DJ", "accueil") { ToggleRow("Masquer le DJ", "Le DJ de Spotify ne paraît plus sur l’accueil", hideDj) { hideDj = it } },
    Setting("Masquer les podcasts", "accueil émissions") { ToggleRow("Masquer les podcasts", "Sur l’accueil", hidePodcasts) { hidePodcasts = it } },
    Setting("Masquer les livres audio", "accueil") { ToggleRow("Masquer les livres audio", "Sur l’accueil", hideAudiobooks) { hideAudiobooks = it } },
    Setting("Icône de l’application", "logo fenêtre barre des tâches") {
        Column(RowPad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Labels("Icône de l’application", "Dans la barre des tâches et la zone de notification quand Melodix est ouvert ; le raccourci du Bureau garde la sienne")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (style in IconStyle.entries) Image(
                    remember(style, iconColor) { IconPainter(style, Accents.getOrElse(iconColor) { Accents[0] }) }, style.label,
                    Modifier.size(58.dp).border(2.dp, if (style == iconStyle) TextPrimary else TextSecondary.copy(alpha = 0.25f), RoundedCornerShape(16.dp)).padding(3.dp)
                        .clip(RoundedCornerShape(12.dp)).selectable(style == iconStyle, role = Role.RadioButton) { iconStyle = style },
                )
            }
            if (iconStyle != IconStyle.ORIGINAL) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Accents.forEachIndexed { i, c -> Dot(c, AccentNames[i], i == iconColor, 28) { iconColor = i } }
            }
        }
    },
    Setting("Langue du contenu Spotify", "français anglais traduction accueil") {
        var picked by remember { mutableStateOf(spotifyLanguage) }
        Column {
            ChoiceRow("Langue du contenu Spotify", "Les titres des sections et les messages que Spotify écrit lui-même", languages, picked) { picked = it }
            if (picked != spotifyLanguage) Row(Modifier.padding(start = 18.dp, end = 18.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Le lecteur doit redémarrer.", color = TextSecondary, fontSize = 13.sp)
                Chip("Appliquer maintenant", true) { spotifyLanguage = picked; onLanguage() }
            }
        }
    },
)

private fun playbackSettings() = listOfNotNull(
    Setting("Passer les sponsors", "sponsorblock publicité podcast") {
        ToggleRow("Passer les sponsors", "Saute les annonces des podcasts signalées par SponsorBlock", skipSponsors) { skipSponsors = it }
    },
    Setting("Titres masqués", "pas intéressé cachés") {
        val nav = LocalNav.current
        ActionRow("Titres masqués", "${hiddenSongs().size} titre(s) que vous ne voulez plus entendre") { nav.open(DesktopRoute.Page("hidden") { HiddenPage(it) }) }
    },
    if (!canStartWithWindows) null else Setting("Lancer au démarrage de Windows", "ouverture automatique session") {
        val scope = rememberCoroutineScope()
        var asked by remember { mutableStateOf(0) }
        val on by produceState<Boolean?>(null, asked) { value = withContext(Dispatchers.IO) { startsWithWindows() } }
        ToggleRow("Lancer au démarrage de Windows", "Melodix s’ouvre avec votre session", on == true, enabled = on != null) {
            scope.act { withContext(Dispatchers.IO) { setStartsWithWindows(it) }; asked++ }
        }
    },
    Setting("Reprendre la lecture à l’ouverture", "démarrage automatique dernier titre") {
        ToggleRow("Reprendre la lecture à l’ouverture", "Le dernier titre repart, sauf si vous écoutez déjà sur un autre appareil", resumeOnStart) { resumeOnStart = it }
    },
    Setting("Retenir le volume", "son niveau") {
        ToggleRow("Retenir le volume", "Melodix rouvre au volume où vous l’avez laissé", keepVolume) { keepVolume = it }
    },
    Setting("Qualité du streaming", "son kbit bitrate débit audio premium") {
        ChoiceRow("Qualité du streaming", when (streamingQuality) {
            "low" -> "24 kbit/s, le minimum possible"; "normal" -> "96 kbit/s, bon équilibre entre son et données"; "high" -> "160 kbit/s"
            "very_high" -> "256 kbit/s, comptes Premium uniquement"; else -> "S’adapte à votre connexion"
        } + ". Prend effet au titre suivant.", listOf("Automatique" to "auto", "La plus basse" to "low", "Normale" to "normal", "Élevée" to "high", "Très élevée" to "very_high"), streamingQuality) { streamingQuality = it }
    },
    if (!isTraySupported) null else Setting("Fermer dans la zone de notification", "tray barre des tâches arrière-plan réduire croix") {
        ToggleRow("Fermer dans la zone de notification", "La croix cache la fenêtre et la musique continue ; « Quitter » est dans le menu de l’icône", closeToTray) { closeToTray = it }
    },
    if (!isTraySupported) null else Setting("Annoncer les titres", "notification chanson changement") {
        ToggleRow("Annoncer les titres", "Une notification Windows à chaque changement de titre", notifySongs) { notifySongs = it }
    },
)

private fun lyricsSettings() = listOf(
    Setting("Chercher aussi sur LRCLIB", "source paroles synchronisées") {
        ToggleRow("Chercher aussi sur LRCLIB", "Une base libre de paroles synchronisées. Melodix lui envoie seulement le titre, l’artiste, l’album et la durée.", lrclibOn) { lrclibOn = it }
    },
    Setting("Source demandée en premier", "ordre spotify lrclib") {
        if (lrclibOn) ChoiceRow("Source demandée en premier", "L’autre prend le relais si elle n’a rien, ou des paroles sans synchronisation", listOf("Spotify" to false, "LRCLIB" to true), lrclibFirst) { lrclibFirst = it }
        else InfoRow("Source demandée en premier", "Spotify, la seule source activée")
    },
    Setting("Taille des paroles", "texte grand petit police") {
        SliderRow("Taille des paroles", null, lyricsSize.toFloat(), 16f..48f, { "${it.roundToInt()}" }) { lyricsSize = it.roundToInt() }
    },
    Setting("Interligne des paroles", "espacement lignes") { ChoiceRow("Interligne des paroles", null, listOf("Serré" to 4, "Normal" to 8, "Aéré" to 16), lyricsSpacing) { lyricsSpacing = it } },
    Setting("Défilement automatique des paroles", "suivre") { ToggleRow("Défilement automatique des paroles", "La ligne chantée reste en vue", followLyrics) { followLyrics = it } },
    Setting("Toucher une ligne pour l’écouter", "paroles clic") { ToggleRow("Toucher une ligne pour l’écouter", "Un clic reprend le titre à cette ligne", tapLineToPlay) { tapLineToPlay = it } },
    Setting("Flouter les lignes inactives", "paroles flou") { ToggleRow("Flouter les lignes inactives", "Seule la ligne chantée est nette", blurOtherLines) { blurOtherLines = it } },
    Setting("Alignement des paroles", "centrer gauche") {
        ChoiceRow("Alignement des paroles", null, listOf("À gauche" to false, "Centrées" to true), lyricsCentered) { lyricsCentered = it }
    },
    Setting("Traduction des paroles", "traduire google langue") {
        InfoRow("Traduction des paroles", "« Traduire », au-dessus des paroles, les envoie à Google Traduction, qui les rend dans la langue de Windows. Rien n’est envoyé sans ce clic.")
    },
    Setting("Décalage des paroles", "synchronisation retard avance") {
        InfoRow("Décalage des paroles", "Les boutons − et + au-dessus des paroles avancent ou retardent celles du titre en cours. Le réglage est gardé pour ce titre.")
    },
)

private fun statsSettings() = listOf(
    Setting("Classement établi par Spotify", "top titres artistes profil") {
        val nav = LocalNav.current
        ActionRow("Classement établi par Spotify", "Vos titres et artistes sur tous vos appareils, dans votre profil") { nav.open(DesktopRoute.Profile) }
    },
    Setting("Suspendre l’historique", "écoutes confidentialité pause enregistrer") {
        ToggleRow("Suspendre l’historique", "Les écoutes restent sur ce PC. Un titre compte après 30 secondes, ou la moitié s’il dure moins d’une minute.", pauseHistory) { pauseHistory = it }
    },
    clearHistory,
)

private val clearHistory = Setting("Supprimer l’historique d’écoute", "effacer statistiques confidentialité") {
    ConfirmRow("Supprimer l’historique d’écoute", "Les statistiques repartent de zéro", "Supprimer toutes les écoutes enregistrées sur ce PC ?", "Supprimer") {
        notice = if (listenHistory.clear()) "Historique supprimé" else "Windows n’a pas laissé supprimer l’historique."
        historyChanged++
    }
}

private fun accountSettings(onSignOut: () -> Unit) = listOf(
    Setting("Mon profil", "compte nom photo") { val nav = LocalNav.current; ActionRow("Mon profil") { nav.open(DesktopRoute.Profile) } },
    Setting("Écoutés récemment", "historique") { val nav = LocalNav.current; ActionRow("Écoutés récemment") { nav.open(DesktopRoute.Recents) } },
    Setting("Se déconnecter de Spotify", "déconnexion quitter compte") { ConfirmRow("Se déconnecter de Spotify", null, "Se déconnecter de ce PC ?", "Se déconnecter", onSignOut) },
)

internal fun formatSize(bytes: Long): String = when {
    bytes < 1_000 -> "$bytes octets"
    bytes < 1_000_000 -> "${bytes / 1_000} Ko"
    else -> "%.1f Mo".format(java.util.Locale.FRENCH, bytes / 1_000_000.0)
}

private fun storageSettings() = listOf(
    Setting("Pochettes gardées", "cache images vider espace disque") {
        val scope = rememberCoroutineScope()
        var cleared by remember { mutableStateOf(0) }
        val size by produceState<Long?>(null, cleared) { value = withContext(Dispatchers.IO) { diskCovers.size() } }
        ActionRow("Vider les pochettes gardées", (size?.let { "${formatSize(it)} sur 200 Mo au plus. " } ?: "") + "Elles s’affichent aussitôt au prochain démarrage.") {
            scope.act("Pochettes supprimées") { withContext(Dispatchers.IO) { diskCovers.clear() }; cleared++ }
        }
    },
    Setting("Taille de l’historique d’écoute", "espace disque") {
        InfoRow("Taille de l’historique d’écoute", remember(historyChanged) { val n = listenHistory.all().size; "${formatSize(listenHistory.size())}, $n écoute${if (n > 1) "s" else ""}" })
    },
    clearHistory,
    Setting("Dossier de Melodix", "fichiers données emplacement") { ActionRow("Ouvrir le dossier de Melodix", DesktopPaths.home.path, ::openHome) },
)

private fun openHome() {
    runCatching { java.awt.Desktop.getDesktop().open(DesktopPaths.home) }.onFailure { notice = "Dossier : ${DesktopPaths.home}" }
}

private fun backupSettings() = listOf(
    Setting("Sauvegarder dans un fichier", "exporter réglages") {
        ActionRow("Sauvegarder dans un fichier", "Vos réglages : apparence, lecture, paroles et autres préférences. Les comptes, les écoutes et le fond d’écran n’y sont pas.") {
            pickFile("Sauvegarder les réglages", "melodix-reglages.properties")?.let { f ->
                notice = if (runCatching { writeBackup(f) }.isSuccess) "Sauvegarde enregistrée" else "Impossible d’écrire la sauvegarde"
            }
        }
    },
    Setting("Restaurer depuis un fichier", "importer récupérer réglages") {
        ActionRow("Restaurer depuis un fichier", "Remplace vos réglages actuels par ceux du fichier") {
            pickFile("Restaurer les réglages")?.let { f ->
                val saved = readBackup(f)
                if (saved == null) notice = "Ce fichier n’est pas une sauvegarde de Melodix." else { Prefs.replaceAll(saved); notice = "Réglages restaurés" }
            }
        }
    },
)

private val shortcuts = listOf(
    "Espace" to "Lecture ou pause", "Ctrl + → / ←" to "Titre suivant ou précédent", "Ctrl + F" to "Rechercher",
    "Ctrl + ↑ / ↓" to "Volume", "Ctrl + L" to "J’aime ou retirer des titres likés", "Ctrl + S" to "Aléatoire", "Ctrl + R" to "Répétition",
    "Ctrl + M" to "Mini-lecteur", "Glisser des fichiers" to "Les ajouter aux fichiers locaux",
    "Échap" to "Fermer le lecteur ou revenir en arrière", "Clic droit" to "Options d’un titre",
).map { (keys, what) ->
    Setting(what, "$keys raccourci clavier touche") {
        Row(RowPad) {
            Text(what, color = TextPrimary, fontSize = 16.sp, modifier = Modifier.weight(1f))
            Text(keys, color = Accent, fontSize = 15.sp)
        }
    }
}

private fun aboutSettings() = listOf(
    Setting("Version", "melodix licence gpl myspoti code source github") {
        val links = LocalUriHandler.current
        ActionRow("Melodix ${appVersion ?: "(développement)"}", "Logiciel libre sous licence GPL-3.0, basé sur Myspoti. Code source sur GitHub") { links.openUri(PROJECT_URL) }
    },
    Setting("Myspoti", "crédits origine auteurs") {
        val links = LocalUriHandler.current
        ActionRow("Myspoti", "Le projet d’origine, par ses auteurs") { links.openUri("https://github.com/kota-zo/myspoti") }
    },
    Setting("Licences des composants", "crédits open source tiers") {
        val links = LocalUriHandler.current
        ActionRow("Licences des composants", "Les logiciels libres que Melodix utilise") { links.openUri("$PROJECT_URL/blob/HEAD/THIRD_PARTY_NOTICES.md") }
    },
    Setting("Confidentialité", "données vie privée envoi") {
        InfoRow("Confidentialité", "Melodix n’a ni publicité ni mesure d’audience. Il parle à Spotify, à LRCLIB pour les paroles, à GitHub pour les mises à jour, et à Google quand vous demandez une traduction.")
    },
    Setting("Rapport de diagnostic", "problème bug journal log erreur aide") {
        ActionRow("Créer un rapport de diagnostic", "Un fichier texte avec la version, Windows et la fin du journal, sans identifiants ni jetons. À joindre si vous signalez un problème.") {
            runCatching { showInExplorer(writeReport()) }.onFailure { notice = "Le rapport n’a pas pu être créé." }
        }
    },
    Setting("Journal", "log fichier") { ActionRow("Ouvrir le journal", "Le dossier de Melodix, avec desktop.log", ::openHome) },
)

@Composable
private fun UpdateRow(onQuit: () -> Unit) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("Vérification…") }
    var asked by remember { mutableStateOf(0) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var installer by remember { mutableStateOf<File?>(null) }
    LaunchedEffect(asked) {
        status = "Vérification…"
        status = runCatching { checkUpdate() }.fold(
            { if (it != null) "Version ${it.version} disponible" else "Aucune version Windows plus récente n’est publiée sur GitHub." },
            { "La vérification a échoué. Vérifiez votre connexion." },
        )
    }
    val release = knownUpdate
    Column(RowPad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Labels("Version installée : ${appVersion ?: "développement"}", progress?.let { "Téléchargement… ${(it * 100).toInt()} %" } ?: status)
        release?.notes?.takeIf { it.isNotBlank() }?.let { Text(it.replace("**", "").take(1_500), color = TextSecondary, fontSize = 13.sp, lineHeight = 18.sp) }
        val file = installer
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            when {
                progress != null -> {}
                // Windows cannot replace a program that runs: Melodix closes once the installer is open.
                file != null -> Chip("Fermer Melodix et installer", true) {
                    runCatching { java.awt.Desktop.getDesktop().open(file) }.onSuccess { onQuit() }.onFailure { status = "Windows n’a pas ouvert ${file.path}" }
                }
                release != null -> Chip("Télécharger" + if (release.size > 0) " (${formatSize(release.size)})" else "", true) {
                    progress = 0f
                    scope.act {
                        runCatching { downloadInstaller(release) { progress = it } }.onSuccess { installer = it; status = "Téléchargée, prête à installer" }
                            .onFailure { status = "Le téléchargement a échoué : ${it.message}" }
                        progress = null
                    }
                }
            }
            if (progress == null && file == null) Chip("Vérifier maintenant", false) { asked++ }
        }
    }
}

/** Material Icons paths (Apache-2.0) that only this screen draws. */
private object SettingsGlyphs {
    private fun icon(path: String) = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(addPathNodes(path), fill = SolidColor(Color.White)).build()

    val look = icon("M12,3c-4.97,0 -9,4.03 -9,9s4.03,9 9,9c0.83,0 1.5,-0.67 1.5,-1.5 0,-0.39 -0.15,-0.74 -0.39,-1.01 -0.23,-0.26 -0.38,-0.61 -0.38,-0.99 0,-0.83 0.67,-1.5 1.5,-1.5L16,16c2.76,0 5,-2.24 5,-5 0,-4.42 -4.03,-8 -9,-8zM6.5,12c-0.83,0 -1.5,-0.67 -1.5,-1.5S5.67,9 6.5,9 8,9.67 8,10.5 7.33,12 6.5,12zM9.5,8C8.67,8 8,7.33 8,6.5S8.67,5 9.5,5s1.5,0.67 1.5,1.5S10.33,8 9.5,8zM14.5,8c-0.83,0 -1.5,-0.67 -1.5,-1.5S13.67,5 14.5,5s1.5,0.67 1.5,1.5S15.33,8 14.5,8zM17.5,12c-0.83,0 -1.5,-0.67 -1.5,-1.5S16.67,9 17.5,9s1.5,0.67 1.5,1.5 -0.67,1.5 -1.5,1.5z")
    val lyrics = icon("M20,2L4,2c-1.1,0 -2,0.9 -2,2v18l4,-4h14c1.1,0 2,-0.9 2,-2L22,4c0,-1.1 -0.9,-2 -2,-2zM18,14L6,14v-2h12v2zM18,11L6,11L6,9h12v2zM18,8L6,8L6,6h12v2z")
    val account = icon("M12,12c2.21,0 4,-1.79 4,-4s-1.79,-4 -4,-4 -4,1.79 -4,4 1.79,4 4,4zM12,14c-2.67,0 -8,1.34 -8,4v2h16v-2c0,-2.66 -5.33,-4 -8,-4z")
    val storage = icon("M2,20h20v-4L2,16v4zM4,17h2v2L4,19v-2zM2,4v4h20L22,4L2,4zM6,7L4,7L4,5h2v2zM2,14h20v-4L2,10v4zM4,11h2v2L4,13v-2z")
    val backup = icon("M17,3L5,3c-1.11,0 -2,0.9 -2,2v14c0,1.1 0.89,2 2,2h14c1.1,0 2,-0.9 2,-2L21,7l-4,-4zM12,19c-1.66,0 -3,-1.34 -3,-3s1.34,-3 3,-3 3,1.34 3,3 -1.34,3 -3,3zM15,9L5,9L5,5h10v4z")
    val update = icon("M19,9h-4V3H9v6H5l7,7 7,-7zM5,18v2h14v-2H5z")
    val keyboard = icon("M20,5L4,5c-1.1,0 -1.99,0.9 -1.99,2L2,17c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2L22,7c0,-1.1 -0.9,-2 -2,-2zM11,8h2v2h-2L11,8zM11,11h2v2h-2v-2zM8,8h2v2L8,10L8,8zM8,11h2v2L8,13v-2zM7,13L5,13v-2h2v2zM7,10L5,10L5,8h2v2zM16,17L8,17v-2h8v2zM16,13h-2v-2h2v2zM16,10h-2L14,8h2v2zM19,13h-2v-2h2v2zM19,10h-2L17,8h2v2z")
    val about = icon("M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2zM13,17h-2v-6h2v6zM13,9h-2L11,7h2v2z")
}
