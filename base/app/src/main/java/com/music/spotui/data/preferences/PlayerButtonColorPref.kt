package com.music.spotui.data.preferences

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

/** The colour of the full player's buttons, or null: each player's own. */
object PlayerButtonColorPref {
    private const val KEY = "player_button_color"

    private fun prefs(c: Context) = c.getSharedPreferences("settings_prefs", Context.MODE_PRIVATE)

    var color by mutableStateOf<Color?>(prefs(com.music.spotui.di.Graph.app).let { if (it.contains(KEY)) Color(it.getInt(KEY, 0)) else null })
        private set

    /** The chosen colour, else [own]. */
    fun or(own: Color): Color = color ?: own

    fun set(c: Context, value: Color?) {
        prefs(c).edit().apply { if (value == null) remove(KEY) else putInt(KEY, value.toArgb()) }.apply()
        color = value
    }
}
