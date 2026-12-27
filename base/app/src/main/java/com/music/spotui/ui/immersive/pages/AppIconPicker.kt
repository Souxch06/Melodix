package com.music.spotui.ui.immersive.pages

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.myspoti.engine.R
import com.music.spotui.data.api.SupportReminder
import com.music.spotui.data.api.SupportReminder.Accent
import com.music.spotui.data.api.SupportReminder.IconStyle
import com.music.spotui.ui.immersive.Immersive

/** "App icon": every model (background) in every colour, previewed as the launcher draws it. */
@Composable
internal fun AppIconPicker() {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (style in IconStyle.entries) {
            val styleName = stringResource(when (style) {
                IconStyle.BLACK -> R.string.app_icon_black
                IconStyle.NIGHT -> R.string.app_icon_night
                IconStyle.COLOR -> R.string.app_icon_color
                IconStyle.WHITE -> R.string.app_icon_white
            })
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(styleName, style = Immersive.Body)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    for (a in Accent.entries) {
                        val name = stringResource(when (a) {
                            Accent.GREEN -> R.string.color_green
                            Accent.BLUE -> R.string.color_blue
                            Accent.PURPLE -> R.string.color_purple
                            Accent.PINK -> R.string.color_pink
                            Accent.ORANGE -> R.string.color_orange
                        })
                        val chosen = SupportReminder.icon == a && SupportReminder.iconStyle == style
                        IconPreview(a, style, "$styleName, $name", chosen) { SupportReminder.setAppIcon(ctx, a, style) }
                    }
                }
            }
        }
    }
}

@Composable
private fun IconPreview(a: Accent, style: IconStyle, label: String, chosen: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    // The same colours as res/drawable/ic_launcher_bg_*.xml.
    val background: Brush = when (style) {
        IconStyle.BLACK -> SolidColor(Color.Black)
        IconStyle.NIGHT -> Brush.linearGradient(listOf(lerp(Color.Black, a.color, 0.28f), lerp(Color.Black, a.color, 0.06f)))
        IconStyle.COLOR -> SolidColor(a.color)
        IconStyle.WHITE -> SolidColor(Color.White)
    }
    val glyph = if (style == IconStyle.COLOR) R.drawable.ic_launcher_foreground_black else when (a) {
        Accent.GREEN -> R.drawable.ic_launcher_foreground
        Accent.BLUE -> R.drawable.ic_launcher_foreground_blue
        Accent.PURPLE -> R.drawable.ic_launcher_foreground_purple
        Accent.PINK -> R.drawable.ic_launcher_foreground_pink
        Accent.ORANGE -> R.drawable.ic_launcher_foreground_orange
    }
    Box(
        Modifier.size(56.dp)
            .semantics { contentDescription = label; role = Role.RadioButton; selected = chosen }
            .border(2.dp, if (chosen) Immersive.Text else Color.White.copy(alpha = 0.14f), shape)
            .padding(3.dp).clip(RoundedCornerShape(11.dp)).background(background)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        // An adaptive icon shows the middle 72 of its 108 dp canvas.
        Image(painterResource(glyph), contentDescription = null, modifier = Modifier.requiredSize(75.dp))
    }
}
