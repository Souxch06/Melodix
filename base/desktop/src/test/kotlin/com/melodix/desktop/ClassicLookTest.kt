package com.melodix.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import org.junit.jupiter.api.Test
import java.io.File

class ClassicLookTest {
    /** Both looks' bars, to look at: build/screens/look-*.png. */
    @OptIn(InternalComposeUiApi::class)
    @Test fun barsOfBothLooks() {
        val before = classicLook
        try {
            for (classic in listOf(false, true)) {
                classicLook = classic
                val scene = ImageComposeScene(900, 220, Density(1.5f)) {
                    MaterialTheme(colorScheme = melodixScheme, typography = melodixType) {
                        Column(Modifier.fillMaxSize().background(Bg), verticalArrangement = Arrangement.Bottom) { BottomBar(Tab.HOME) {} }
                    }
                }
                try {
                    val png = scene.render(0).encodeToData(EncodedImageFormat.PNG)!!.bytes
                    File("build/screens").apply { mkdirs() }.resolve("look-${if (classic) "classic" else "immersive"}.png").writeBytes(png)
                } finally { scene.close() }
            }
        } finally { classicLook = before }
    }
}
