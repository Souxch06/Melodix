package com.melodix.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.skia.EncodedImageFormat
import java.io.File

/** The lines to quote: four from the one being sung ([current]), or from the top. */
internal fun quoted(lines: List<String>, current: Int): List<String> =
    lines.drop(current.coerceAtLeast(0)).filter { it.isNotBlank() }.take(4)

/** A square picture of [lines] to share, as the phone's "share lyrics" makes. */
@OptIn(InternalComposeUiApi::class)
internal fun lyricsImage(lines: List<String>, title: String, artist: String): ByteArray {
    val scene = ImageComposeScene(1080, 1080, Density(2f)) {
        MaterialTheme(colorScheme = melodixScheme, typography = melodixType) {
            Column(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Accent, Color.Black))).padding(40.dp), verticalArrangement = Arrangement.Center) {
                for (line in lines) Text(line, color = Color.White, fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 10.dp))
                Spacer(Modifier.height(20.dp))
                Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text("$artist · Melodix", color = Color.White.copy(alpha = 0.7f), fontSize = 14.sp, maxLines = 1)
            }
        }
    }
    return try { scene.render(0).encodeToData(EncodedImageFormat.PNG)!!.bytes } finally { scene.close() }
}

/** Saved under the user's pictures, and shown there. */
internal fun saveLyricsImage(png: ByteArray, title: String): File {
    val dir = File(System.getProperty("user.home"), "Pictures/Melodix").apply { mkdirs() }
    val safe = title.replace(Regex("""[\\/:*?"<>|]"""), "").trim().take(60).ifEmpty { "paroles" }
    return File(dir, "$safe ${System.currentTimeMillis() / 1000}.png").apply { writeBytes(png) }
}

/** The recap as a story picture: the first five artists and titles. */
@OptIn(InternalComposeUiApi::class)
internal fun recapImage(period: String, artists: List<String>, songs: List<String>): ByteArray {
    val scene = ImageComposeScene(1080, 1920, Density(2f)) {
        MaterialTheme(colorScheme = melodixScheme, typography = melodixType) {
            Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Accent, Color.Black))).padding(40.dp)) {
                Text("Mon récap", color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.ExtraBold)
                Text(period, color = Color.White.copy(alpha = 0.8f), fontSize = 18.sp)
                for ((title, list) in listOf("Artistes" to artists, "Titres" to songs)) {
                    Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 36.dp, bottom = 10.dp))
                    list.forEachIndexed { i, name -> Text("${i + 1}   $name", color = Color.White, fontSize = 22.sp, maxLines = 1, modifier = Modifier.padding(vertical = 5.dp)) }
                }
                Spacer(Modifier.weight(1f))
                Text("Melodix", color = Color.White.copy(alpha = 0.7f), fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
    return try { scene.render(0).encodeToData(EncodedImageFormat.PNG)!!.bytes } finally { scene.close() }
}
