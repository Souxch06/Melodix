package com.melodix.desktop

import androidx.compose.foundation.background
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

internal val Bg = Color(0xFF000000)

internal val Panel = Color(0xFF121214)

internal val Panel2 = Color(0xFF1C1C1E)

/** The same five colours as the phone's icons; the choice is kept in Melodix's folder. */
internal val Accents = listOf(0xFF1ED760, 0xFF509BF5, 0xFFAF7AF6, 0xFFF573A0, 0xFFFF9E3D).map { Color(it) }

internal val accentFile = java.io.File(DesktopPaths.home, "accent.txt")

internal var Accent by mutableStateOf(Accents.getOrElse(runCatching { accentFile.readText().trim().toInt() }.getOrDefault(0)) { Accents[0] })
    private set


internal fun chooseAccent(color: Color) {
    Accent = color
    runCatching { accentFile.writeText(Accents.indexOf(color).toString()) }
}


internal fun frKind(name: String): String = when (name) {
    "ALL" -> "Tout"; "PLAYLIST", "PLAYLISTS" -> "Playlists"; "ALBUM", "ALBUMS" -> "Albums"; "ARTIST", "ARTISTS" -> "Artistes"
    "SHOW", "SHOWS", "PODCASTS" -> "Podcasts"; "AUDIOBOOK", "AUDIOBOOKS" -> "Livres audio"; "TRACK" -> "Titre"; "FOLDER" -> "Dossier"; "COLLECTION" -> "Collection"
    else -> name.lowercase().replaceFirstChar { it.titlecase() }
}

internal val TextPrimary = Color(0xFFFFFFFF)

internal val TextSecondary = Color(0xFFB3B3B3)

internal val melodixScheme get() = darkColorScheme(primary = Accent, background = Bg, surface = Panel)
