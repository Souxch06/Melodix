package com.music.spotui.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.host.android.MyspotiRuntime
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppBackground
import com.music.spotui.ui.theme.AppText
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** Once for each start of the process: a return to the app is not a launch. */
private var launched = false

/** The longest it ever stays: never a wall in front of a player that will not answer. */
private const val MOST_MS = 4_000L

/** Over the app while the player gets ready, in the theme's colours; a touch puts it away. */
@Composable
fun LaunchScreen() {
    var shown by remember { mutableStateOf(!launched) }
    LaunchedEffect(Unit) {
        launched = true
        withTimeoutOrNull(MOST_MS) { while (!(MyspotiRuntime.isStarted && MyspotiRuntime.spotify.ready.value)) delay(100) }
        shown = false
    }
    AnimatedVisibility(visible = shown, exit = fadeOut(tween(350))) {
        val accent = AppAccent
        val beat by rememberInfiniteTransition(label = "launch").animateFloat(
            initialValue = 0f, targetValue = 6.2832f, animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Restart), label = "beat",
        )
        Column(
            Modifier.fillMaxSize().background(AppBackground)
                .background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.28f), accent.copy(alpha = 0f))))
                .clickable(remember { MutableInteractionSource() }, indication = null) { shown = false },
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Melodix", color = AppText, fontSize = 36.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(22.dp))
            Canvas(Modifier.width(220.dp).height(40.dp)) {
                val each = size.width / 28
                for (i in 0 until 28) {
                    val high = size.height * (0.15f + 0.85f * abs(sin(i * 0.55f) * sin(beat + i * 0.35f)))
                    drawRoundRect(accent, Offset(each * i + each * 0.22f, (size.height - high) / 2), Size(each * 0.56f, high), CornerRadius(each * 0.28f))
                }
            }
        }
    }
}
