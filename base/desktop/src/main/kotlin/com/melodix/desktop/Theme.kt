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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb

/** The page's colours. The phone's built-in themes (extensions/BuiltInThemes.kt), one entry per colour scheme. */
internal class Theme(val name: String, val accent: Color?, val bg: Color, val panel: Color, val panel2: Color, val text: Color, val muted: Color)

private val Black = Theme("Noir", null, Color(0xFF000000), Color(0xFF121214), Color(0xFF1C1C1E), Color(0xFFFFFFFF), Color(0xFFB3B3B3))

private fun theme(name: String, accent: Long, bg: Long, surface: Long, text: Long, muted: Long) =
    Theme(name, Color(accent), Color(bg), Color(surface), Color(surface), Color(text), Color(muted))

internal val Themes = listOf(
    Black,
    theme("Catppuccin Mocha", 0xFFCBA6F7, 0xFF1E1E2E, 0xFF313244, 0xFFCDD6F4, 0xFFA6ADC8),
    theme("Catppuccin Macchiato", 0xFFC6A0F6, 0xFF24273A, 0xFF363A4F, 0xFFCAD3F5, 0xFFA5ADCB),
    theme("Catppuccin Frappé", 0xFFCA9EE6, 0xFF303446, 0xFF414559, 0xFFC6D0F5, 0xFFA5ADCE),
    theme("Rosé Pine", 0xFFEBBCBA, 0xFF191724, 0xFF1F1D2E, 0xFFE0DEF4, 0xFF908CAA),
    theme("Rosé Pine Moon", 0xFFEA9A97, 0xFF232136, 0xFF2A273F, 0xFFE0DEF4, 0xFF908CAA),
    theme("Dracula violet", 0xFFBD93F9, 0xFF282A36, 0xFF343746, 0xFFF8F8F2, 0xFF8B9AC8),
    theme("Dracula rose", 0xFFFF79C6, 0xFF282A36, 0xFF343746, 0xFFF8F8F2, 0xFF8B9AC8),
    theme("Dracula vert", 0xFF50FA7B, 0xFF282A36, 0xFF343746, 0xFFF8F8F2, 0xFF8B9AC8),
    theme("Nord givre", 0xFF88C0D0, 0xFF2E3440, 0xFF3B4252, 0xFFECEFF4, 0xFFA3ADBF),
    theme("Nord aurore verte", 0xFFA3BE8C, 0xFF2E3440, 0xFF3B4252, 0xFFECEFF4, 0xFFA3ADBF),
    theme("Nord aurore violette", 0xFFB48EAD, 0xFF2E3440, 0xFF3B4252, 0xFFECEFF4, 0xFFA3ADBF),
    theme("Gruvbox jaune", 0xFFFABD2F, 0xFF282828, 0xFF3C3836, 0xFFEBDBB2, 0xFFA89984),
    theme("Gruvbox eau", 0xFF8EC07C, 0xFF282828, 0xFF3C3836, 0xFFEBDBB2, 0xFFA89984),
    theme("Gruvbox orange", 0xFFFE8019, 0xFF282828, 0xFF3C3836, 0xFFEBDBB2, 0xFFA89984),
    theme("Tokyo Night", 0xFF7AA2F7, 0xFF1A1B26, 0xFF24283B, 0xFFC0CAF5, 0xFF9AA5CE),
    theme("Tokyo Night Storm", 0xFF7AA2F7, 0xFF24283B, 0xFF2F334D, 0xFFC0CAF5, 0xFF9AA5CE),
)

private var themeName by pref("theme", Black.name)

/** The phone's two looks; Classic has Spotify's flat greys, the green accent, Manrope and docked bars. */
internal var classicLook by pref("look.classic", false)
private val plainClassic get() = classicLook && currentTheme === Black

internal val currentTheme: Theme get() = Themes.firstOrNull { it.name == themeName } ?: Black

/** A theme brings its own accent; the black one follows the cover again. */
internal fun chooseTheme(theme: Theme) { themeName = theme.name; chooseAccent(theme.accent) }

internal val Bg: Color get() = if (plainClassic) Color(0xFF121212) else currentTheme.bg

internal val Panel: Color get() = if (plainClassic) Color(0xFF181818) else currentTheme.panel

internal val Panel2: Color get() = if (plainClassic) Color(0xFF2A2A2A) else currentTheme.panel2

/** The same five colours as the phone's icons. */
internal val Accents = listOf(0xFF1ED760, 0xFF509BF5, 0xFFAF7AF6, 0xFFF573A0, 0xFFFF9E3D).map { Color(it) }
internal val AccentNames = listOf("Vert", "Bleu", "Violet", "Rose", "Orange")

/** The phone's palette (ui/theme/ThemePalettes.kt), a colour given twice left out. */
internal val Palette: List<Pair<String, Color>> = (
    "Bleu océan=4A90D9;Arctique=00BFFF;Minuit=2C3E50;Bleu ciel=87CEEB;Cobalt=0047AB;Électrique=7DF9FF;Émeraude=2ECC71;Sarcelle=1ABC9C;Forêt=228B22;Spotify=1DB954;" +
    "Menthe=98FF98;Olive=808000;Sauge=9CAF88;Coucher de soleil=E67E22;Heure dorée=F39C12;Ambre=FFBF00;Mandarine=FF9800;Pêche=FFDAB9;Mangue=FF8243;Violet royal=9B59B6;" +
    "Lavande=B39DDB;Raisin=6B5B95;Violet=EE82EE;Améthyste=9966CC;Ultraviolet=645394;Fleur de cerisier=FFB7C5;Quartz rose=F7CAC9;Magenta=FF00FF;Rose vif=FF69B4;" +
    "Rose poudré=DE5D83;Corail=FF7F50;Chewing-gum=FFC1CC;Cramoisi=DC143C;YouTube=FF0000;Bordeaux=722F37;Rubis=E0115F;Écarlate=FF2400;Anthracite=36454F;Argent=C0C0C0;" +
    "Ardoise=708090;Graphite=474747;Terre cuite=E2725B;Café=6F4E37;Moka=967969;Sable=C2B280;Argile=B66A50;Rose pastel=FFD1DC;Bleu pastel=AEC6CF;Vert pastel=77DD77;" +
    "Jaune pastel=FDFD96;Violet pastel=B19CD9;Vert fluo=39FF14;Rose fluo=FF10F0;Bleu fluo=00F5FF;Orange fluo=FF5F1F;Synthwave=FF6EC7;Océan=006994;Forêt profonde=0B3D0B;" +
    "Automne=D2691E;Hiver=ADD8E6;Printemps=98FB98;Été=FFD700;Crépuscule=4B0082;Aurore=00FF7F"
).split(';').map { it.substringBefore('=') to Color(0xFF000000 or it.substringAfter('=').toLong(16)) }

/** ARGB, 0: the accent follows the playing cover. The older setting held an index in [Accents]. */
private var accentArgb by pref("accent.color", Accents.getOrNull(Prefs.get("accent")?.toIntOrNull() ?: -1)?.toArgb() ?: 0)

/** Null: the accent follows the playing cover. */
internal val chosenAccent: Color? get() = accentArgb.takeIf { it != 0 }?.let { Color(it) }

/** The playing cover's colour (see [accentFrom]). */
internal var coverAccent by mutableStateOf<Color?>(null)

internal val Accent: Color get() = chosenAccent?.let(::legible) ?: if (classicLook) Accents[0] else coverAccent ?: Color(0xFFFF4F7B)

internal fun chooseAccent(color: Color?) { accentArgb = color?.toArgb() ?: 0 }

/** The accent also writes titles on the dark page: the palette's darkest colours are lightened until they can be read. */
internal fun legible(color: Color): Color = generateSequence(color) { lerp(it, Color.White, 0.1f) }.first { it.luminance() >= 0.2f }

/** The text's size, over Windows' own scale. */
internal var textScale by pref("text.scale", 1f)

/** Nothing slides by itself (the lyrics jump from line to line). */
internal var reduceMotion by pref("motion.reduce", false)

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

/** Manrope, the phone's Classic typeface (SIL Open Font License, base/licenses/Manrope-OFL.txt). */
private val Manrope = FontFamily(listOf(400, 500, 600, 700, 800).map {
    Font("app_sans.ttf", FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
})

internal val melodixType: Typography get() {
    val family = if (systemFont) FontFamily.Default else if (classicLook) Manrope else Inter
    return Typography().run {
        copy(
            bodyLarge = TextStyle(fontFamily = family, fontSize = 16.sp),
            labelLarge = TextStyle(fontFamily = family, fontSize = 14.sp, fontWeight = FontWeight.Medium),
        )
    }
}

/** What a page leaves free at its end: the mini player and the tab bar float over it. */
internal val BarsRoom = 170.dp
internal val PagePadding = PaddingValues(bottom = BarsRoom)

internal fun frKind(name: String): String = when (name) {
    "ALL" -> "Tout"; "PLAYLIST", "PLAYLISTS" -> "Playlists"; "ALBUM", "ALBUMS" -> "Albums"; "ARTIST", "ARTISTS" -> "Artistes"
    "SHOW", "SHOWS", "PODCASTS" -> "Podcasts"; "AUDIOBOOK", "AUDIOBOOKS" -> "Livres audio"; "TRACK" -> "Titre"; "FOLDER" -> "Dossier"; "COLLECTION" -> "Collection"
    else -> name.lowercase().replaceFirstChar { it.titlecase() }
}

internal val TextPrimary: Color get() = currentTheme.text

internal val TextSecondary: Color get() = currentTheme.muted

internal val melodixScheme get() = darkColorScheme(primary = Accent, onPrimary = Color.Black, background = Bg, surface = Panel)
