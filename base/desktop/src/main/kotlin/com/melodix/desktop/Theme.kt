package com.melodix.desktop

import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.TextStyle
import androidx.compose.material3.Typography
import androidx.compose.foundation.layout.PaddingValues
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

private val accentFile = java.io.File(DesktopPaths.home, "accent.txt")

/** Null: the accent follows the playing cover. */
internal var chosenAccent by mutableStateOf(runCatching { accentFile.readText().trim().toInt() }.getOrNull()?.let { Accents.getOrNull(it) })
    private set

/** The playing cover's colour (see [accentFrom]). */
internal var coverAccent by mutableStateOf<Color?>(null)

internal val Accent: Color get() = chosenAccent ?: coverAccent ?: Color(0xFFFF4F7B)

internal fun chooseAccent(color: Color?) {
    chosenAccent = color
    runCatching { if (color == null) accentFile.delete() else accentFile.writeText(Accents.indexOf(color).toString()) }
}

/** The most vivid colour that covers at least 2 % of the picture, brightened as the phone does; null for a grey one. */
internal fun accentFrom(pixels: IntArray): Color? {
    fun chroma(p: Int): Int { val c = intArrayOf(p shr 16 and 255, p shr 8 and 255, p and 255); return c.max() - c.min() }
    val best = pixels.groupBy { it and 0xE0E0E0 }.values.filter { it.size * 50 >= pixels.size }
        .map { group -> group.sortedBy(::chroma)[group.size / 2] }
        .maxByOrNull(::chroma)?.takeIf { chroma(it) >= 15 } ?: return null
    val (r, g, b) = Triple((best shr 16 and 255) / 255f, (best shr 8 and 255) / 255f, (best and 255) / 255f)
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val d = max - min
    val light = (max + min) / 2
    val hue = 60f * when (max) { r -> ((g - b) / d + 6) % 6; g -> (b - r) / d + 2; else -> (r - g) / d + 4 }
    val sat = d / (1 - kotlin.math.abs(2 * light - 1))
    return Color.hsl(hue, (sat * 1.4f).coerceIn(0.62f, 0.92f), light.coerceIn(0.58f, 0.70f))
}

/** Inter, the phone's Immersive typeface (SIL Open Font License, base/licenses/Inter-OFL.txt). */
private val Inter = FontFamily(listOf(400, 500, 600, 700).map {
    Font("inter.ttf", FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
})

internal val melodixType = Typography().run {
    copy(
        bodyLarge = TextStyle(fontFamily = Inter, fontSize = 16.sp),
        labelLarge = TextStyle(fontFamily = Inter, fontSize = 14.sp, fontWeight = FontWeight.Medium),
    )
}

/** What a page leaves free at its end: the mini player and the tab bar float over it. */
internal val BarsRoom = 170.dp
internal val PagePadding = PaddingValues(top = 16.dp, bottom = BarsRoom)

internal fun frKind(name: String): String = when (name) {
    "ALL" -> "Tout"; "PLAYLIST", "PLAYLISTS" -> "Playlists"; "ALBUM", "ALBUMS" -> "Albums"; "ARTIST", "ARTISTS" -> "Artistes"
    "SHOW", "SHOWS", "PODCASTS" -> "Podcasts"; "AUDIOBOOK", "AUDIOBOOKS" -> "Livres audio"; "TRACK" -> "Titre"; "FOLDER" -> "Dossier"; "COLLECTION" -> "Collection"
    else -> name.lowercase().replaceFirstChar { it.titlecase() }
}

internal val TextPrimary = Color(0xFFFFFFFF)

internal val TextSecondary = Color(0xFFB3B3B3)

internal val melodixScheme get() = darkColorScheme(primary = Accent, onPrimary = Color.Black, background = Bg, surface = Panel)
