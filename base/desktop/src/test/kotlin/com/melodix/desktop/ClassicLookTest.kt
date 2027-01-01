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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import org.junit.jupiter.api.Assertions.assertEquals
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

    /** Five equal tabs, at most 120 wide, centred: each one opens its own page. */
    @OptIn(InternalComposeUiApi::class)
    @Test fun eachClassicTabPicksItsPage() {
        val before = classicLook
        classicLook = true
        val picked = mutableListOf<Tab>()
        val scene = ImageComposeScene(900, 100, Density(1f)) { MaterialTheme(colorScheme = melodixScheme, typography = melodixType) { BottomBar(Tab.HOME) { picked += it } } }
        try {
            scene.render(0)
            for (x in listOf(210f, 330f, 450f, 570f, 690f)) {
                scene.sendPointerEvent(PointerEventType.Press, Offset(x, 30f))
                scene.sendPointerEvent(PointerEventType.Release, Offset(x, 30f))
                scene.render(16_000_000)
            }
            assertEquals(listOf(Tab.HOME, Tab.SEARCH, Tab.LIBRARY, Tab.EFFECTS, Tab.SETTINGS), picked)
        } finally { scene.close(); classicLook = before }
    }
}
