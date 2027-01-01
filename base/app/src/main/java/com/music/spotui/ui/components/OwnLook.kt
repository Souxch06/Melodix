package com.music.spotui.ui.components

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.music.spotui.data.preferences.PlayerButtonColorPref
import com.music.spotui.data.preferences.ThemePref
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppBackground

private val BUTTON_COLORS = listOf(Color.White, Color(0xFFFF4F7B), Color(0xFF1ED760), Color(0xFF509BF5), Color(0xFFAF7AF6), Color(0xFFFF9E3D), Color(0xFFF5C542))

/** The player's button colour: each player's own, one of a few, or the theme's accent. */
@Composable
fun PlayerButtonColourRow(text: Color, muted: Color) {
    val ctx = LocalContext.current
    val chosen = PlayerButtonColorPref.color
    val accent = AppAccent
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
        Text(stringResource(R.string.player_buttons_colour), color = text, fontSize = 16.sp)
        Text(stringResource(R.string.player_buttons_colour_detail), color = muted, fontSize = 12.sp)
        Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Swatch(Color.Transparent, chosen == null, text, "∅") { PlayerButtonColorPref.set(ctx, null) }
            for (c in BUTTON_COLORS) Swatch(c, chosen == c, text, "") { PlayerButtonColorPref.set(ctx, c) }
            Swatch(accent, chosen == accent && accent !in BUTTON_COLORS, text, "A") { PlayerButtonColorPref.set(ctx, accent) }
        }
    }
}

@Composable
private fun Swatch(colour: Color, selected: Boolean, ring: Color, mark: String, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).border(2.dp, if (selected) ring else Color.Transparent, CircleShape).padding(5.dp)
            .clip(CircleShape).background(colour).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (mark.isNotEmpty()) Text(mark, color = if (colour == Color.Transparent) ring else Color.Black, fontSize = 14.sp)
    }
}

private val OWN_KEYS = listOf("accent", "background", "surface", "text", "muted")
private val OWN_NAMES = listOf(R.string.own_theme_accent, R.string.own_theme_background, R.string.own_theme_surface, R.string.own_theme_text, R.string.own_theme_muted)
private val OWN_FIRST = listOf(Color(0xFFFF4F7B), Color(0xFF101014), Color(0xFF1C1C1E), Color.White, Color(0xFFAAAAAA))

private fun hex(c: Color) = "#%06X".format(c.toArgb() and 0xFFFFFF)

/** Five colours composed on a small page of their own; the app changes only with "Apply". */
@Composable
fun OwnThemeComposer(text: Color, muted: Color) {
    val ctx = LocalContext.current
    val saved = ThemePref.entries.firstOrNull { !it.builtIn && it.spec.name == OWN_NAME }?.let { entry ->
        val colors = ThemePref.previewColors(entry.spec, null)
        OWN_KEYS.mapIndexed { i, key -> colors[key]?.let { Color(it) } ?: OWN_FIRST[i] }
    } ?: OWN_FIRST
    var draft by remember(saved) { mutableStateOf(saved) }
    var editing by remember { mutableIntStateOf(-1) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
        Text(stringResource(R.string.own_theme), color = text, fontSize = 16.sp)
        Text(stringResource(R.string.own_theme_detail), color = muted, fontSize = 12.sp)
        Preview(draft)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (i in OWN_KEYS.indices) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(draft[i]).border(1.dp, muted, RoundedCornerShape(12.dp)).clickable { editing = i })
                Text(stringResource(OWN_NAMES[i]), color = muted, fontSize = 11.sp, maxLines = 1)
            }
        }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val failed = stringResource(R.string.themes_install_failed)
            Chip(stringResource(R.string.own_theme_apply), text) {
                val schemes = OWN_KEYS.indices.joinToString { "\"${OWN_KEYS[it]}\": \"${hex(draft[it])}\"" }
                ThemePref.installText(ctx, """{ "name": "$OWN_NAME", "schemes": { "Mine": { $schemes } } }""")
                    ?.let { Toast.makeText(ctx, failed.format(it), Toast.LENGTH_LONG).show() }
            }
            val current = listOf(AppAccent, AppBackground, ThemePref.color("surface") ?: OWN_FIRST[2], com.music.spotui.ui.theme.AppText, com.music.spotui.ui.theme.AppMuted)
            Chip(stringResource(R.string.own_theme_from_current), text) { draft = current }
        }
    }
    if (editing >= 0) ColourDialog(draft[editing], onDismiss = { editing = -1 }) { picked ->
        draft = draft.toMutableList().also { it[editing] = picked }
        editing = -1
    }
}

private const val OWN_NAME = "Mon thème"

@Composable
private fun Chip(label: String, text: Color, onClick: () -> Unit) {
    Text(label, color = text, fontSize = 14.sp, modifier = Modifier.clip(RoundedCornerShape(50)).border(1.dp, text.copy(alpha = 0.35f), RoundedCornerShape(50)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp))
}

@Composable
private fun Preview(c: List<Color>) {
    val (accent, background, surface, words, quiet) = c
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp).clip(RoundedCornerShape(16.dp)).background(background).padding(14.dp)) {
        Text("Melodix", color = words, fontSize = 16.sp)
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (i in 0..2) Box(Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(10.dp)).background(surface), contentAlignment = Alignment.Center) {
                Box(Modifier.size(24.dp).clip(CircleShape).background(if (i == 0) accent else accent.copy(alpha = 0.4f)))
            }
        }
        Row(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(50)).background(surface).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(22.dp).clip(CircleShape).background(accent))
            Spacer(Modifier.width(10.dp))
            Column {
                Box(Modifier.width(110.dp).height(5.dp).background(words))
                Spacer(Modifier.height(4.dp))
                Box(Modifier.width(70.dp).height(4.dp).background(quiet))
            }
        }
    }
}

@Composable
private fun ColourDialog(start: Color, onDismiss: () -> Unit, onPick: (Color) -> Unit) {
    var colour by remember { mutableStateOf(start) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { onPick(colour) }) { Text(stringResource(android.R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
        title = { Text(hex(colour)) },
        text = {
            Column {
                Box(Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(12.dp)).background(colour))
                for (channel in 0..2) {
                    val value = listOf(colour.red, colour.green, colour.blue)[channel]
                    Text(listOf("R", "G", "B")[channel])
                    Slider(value = value, onValueChange = { v ->
                        colour = Color(if (channel == 0) v else colour.red, if (channel == 1) v else colour.green, if (channel == 2) v else colour.blue)
                    })
                }
            }
        },
    )
}
