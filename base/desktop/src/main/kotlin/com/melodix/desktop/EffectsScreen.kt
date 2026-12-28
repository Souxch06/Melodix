package com.melodix.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.ItemKind
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

/** The phone's ready-made curves: ten bands (31 Hz to 16 kHz) and the preamp that keeps them under full scale, in dB. */
internal enum class EqPreset(val label: String, val preamp: Float, vararg val gains: Float) {
    FLAT("Plat", 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
    BASS_BOOST("Graves renforcés", -5f, 6f, 5f, 4f, 2f, 0f, 0f, 0f, 0f, 0f, 0f),
    BASS_CUT("Graves atténués", 0f, -6f, -5f, -4f, -2f, 0f, 0f, 0f, 0f, 0f, 0f),
    TREBLE_BOOST("Aigus renforcés", -5f, 0f, 0f, 0f, 0f, 0f, 1f, 2f, 4f, 5f, 6f),
    TREBLE_CUT("Aigus atténués", 0f, 0f, 0f, 0f, 0f, 0f, -1f, -2f, -4f, -5f, -6f),
    VOCAL("Voix", -3f, -2f, -2f, -1f, 0f, 2f, 4f, 4f, 2f, 0f, -1f),
    ROCK("Rock", -4f, 5f, 4f, 2f, -1f, -2f, -1f, 1f, 3f, 4f, 5f),
    POP("Pop", -3f, -1f, 1f, 3f, 4f, 3f, 0f, -1f, -1f, 1f, 2f),
    JAZZ("Jazz", -2f, 3f, 2f, 1f, 2f, -1f, -1f, 0f, 1f, 2f, 3f),
    CLASSICAL("Classique", -2f, 3f, 2f, 1f, 0f, 0f, 0f, -1f, -1f, 1f, 2f),
    ELECTRONIC("Électro", -4f, 5f, 4f, 1f, 0f, -2f, 1f, 0f, 1f, 4f, 5f),
    HIP_HOP("Hip-hop", -4f, 5f, 4f, 2f, 3f, -1f, -1f, 1f, -1f, 2f, 3f),
    ACOUSTIC("Acoustique", -4f, 4f, 4f, 3f, 1f, 2f, 1f, 3f, 3f, 3f, 2f),
    SPOKEN_WORD("Voix parlée", -3f, -4f, -3f, 0f, 1f, 3f, 4f, 4f, 3f, 1f, -2f),
}

private val BANDS = listOf("31 Hz", "62 Hz", "125 Hz", "250 Hz", "500 Hz", "1 kHz", "2 kHz", "4 kHz", "8 kHz", "16 kHz")

private var eqOn by pref("fx.eq", false)
/** The ten gains then the preamp, as they are heard: the preset is the one they are equal to. */
private var eqCurve by pref("fx.curve", "")
private var spatialOn by pref("fx.spatial", false)
private var spatialWidth by pref("fx.width", 1.6f)
internal var effectSpeed by pref("fx.speed", 1f)
private var skipSilence by pref("fx.silence", false)
private var crossfade by pref("fx.crossfade", 0)

private fun curveOf(preset: EqPreset) = (preset.gains.toList() + preset.preamp).joinToString(",")

internal fun curve(text: String): List<Float> = text.split(',').mapNotNull { it.toFloatOrNull()?.coerceIn(-12f, 12f) }.takeIf { it.size == 11 } ?: List(11) { 0f }

/** The settings as the audio page takes them; a stage with nothing to do is off. */
internal fun effectsScript(): String {
    val c = curve(eqCurve)
    return "effects(" + buildJsonObject {
        put("eq", if (eqOn && c.any { it != 0f }) buildJsonArray { c.take(10).forEach { add(JsonPrimitive(it)) } } else JsonNull)
        put("preamp", c.last())
        put("width", if (spatialOn) JsonPrimitive(spatialWidth.coerceIn(1.1f, 2.5f)) else JsonNull)
        put("rate", effectSpeed.coerceIn(0.5f, 2f))
        put("silence", skipSilence)
        put("fade", crossfade.coerceIn(0, 12))
    } + ")"
}

private fun number(v: Float) = (if (v == v.toInt().toFloat()) "${v.toInt()}" else "$v").replace('.', ',')

@Composable
internal fun EffectsScreen() {
    val nav = LocalNav.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = BarsRoom)) {
        PageTitle("Effets")
        EffectNote("Pour vos fichiers locaux et la radio, que Melodix joue lui-même. Les titres de Spotify passent par son lecteur web, dont Melodix ne peut pas atteindre le son : rien ici ne les modifie, sauf la vitesse des podcasts.")

        SectionTitle("Égaliseur")
        val gains = curve(eqCurve)
        SwitchRow("Utiliser l’égaliseur", "Désactivé, ou avec toutes les bandes à 0 dB, le son n’est pas modifié.", eqOn) { eqOn = it }
        if (eqOn) {
            val preset = EqPreset.entries.firstOrNull { it.gains.toList() + it.preamp == gains }
            Chips(EqPreset.entries.map { it.label }, preset?.label) { label -> eqCurve = curveOf(EqPreset.entries.first { it.label == label }) }
            fun set(i: Int, db: Float) { eqCurve = gains.toMutableList().also { it[i] = db }.joinToString(",") }
            BANDS.forEachIndexed { i, band -> SliderRow(band, gains[i], -12f..12f, 0.5f, { decibels(it) }) { set(i, it) } }
            SliderRow("Préampli", gains[10], -12f..12f, 0.5f, { decibels(it) }) { set(10, it) }
            EffectNote("Baisse ou monte l’ensemble. Une hausse proche de la pleine échelle est retenue par un limiteur plutôt qu’écrêtée.")
        }

        SectionTitle("Audio spatial")
        SwitchRow("Élargir la stéréo", "Élargit les côtés sans toucher au centre. Les titres mono ne changent pas.", spatialOn) { spatialOn = it }
        if (spatialOn) SliderRow("Largeur", spatialWidth, 1.1f..2.5f, 0.05f, { "${(it * 100).roundToInt()} %" }) { spatialWidth = it }

        SectionTitle("Fondu enchaîné")
        EffectNote("La fin d’un fichier local s’efface pendant que le suivant monte.")
        Chips(listOf(0, 2, 4, 6, 8, 12).map(::fadeLabel), fadeLabel(crossfade)) { label -> crossfade = listOf(0, 2, 4, 6, 8, 12).first { fadeLabel(it) == label } }

        SectionTitle("Vitesse et silences")
        EffectNote("La hauteur du son ne change pas. Vaut aussi pour l’épisode de podcast que Spotify est en train de lire ; la radio reste à 1×.")
        val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
        Chips(speeds.map { "${number(it)}×" }, "${number(effectSpeed)}×") { label ->
            val speed = speeds.first { "${number(it)}×" == label }
            effectSpeed = speed
            // Spotify plays its music at 1× only: just an episode is asked for another speed.
            (nav.api.player as? DesktopPlayer)?.spotify?.takeIf { it.state.value?.item?.kind == ItemKind.EPISODE }?.let { nav.scope.act { it.setSpeed(speed.toDouble()) } }
        }
        SwitchRow("Sauter les silences", "Les passages silencieux sont passés en accéléré (silence avant un titre caché, longues pauses).", skipSilence) { skipSilence = it }
    }
}

private fun fadeLabel(seconds: Int) = if (seconds == 0) "Désactivé" else "$seconds s"
private fun decibels(v: Float) = (if (v > 0) "+" else "") + number(v) + " dB"

@Composable
private fun EffectNote(text: String) =
    Text(text, color = TextSecondary, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.widthIn(max = 760.dp).padding(horizontal = Gutter, vertical = 6.dp))

@Composable
internal fun Chips(labels: List<String>, selected: String?, onPick: (String) -> Unit) {
    // All in sight: a mouse does not scroll sideways.
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEach { label -> Chip(label, label == selected) { onPick(label) } }
    }
}

@Composable
private fun SwitchRow(title: String, detail: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.widthIn(max = 760.dp).fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).padding(horizontal = Gutter, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = TextPrimary, fontSize = 16.sp)
            Text(detail, color = TextSecondary, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Switch(on, null, colors = SwitchDefaults.colors(checkedTrackColor = Accent, checkedThumbColor = Color.Black, uncheckedTrackColor = Panel2))
    }
}

@Composable
private fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, step: Float, text: (Float) -> String, onChange: (Float) -> Unit) {
    Row(Modifier.widthIn(max = 760.dp).fillMaxWidth().height(40.dp).padding(horizontal = Gutter), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = TextPrimary, fontSize = 14.sp, modifier = Modifier.width(76.dp))
        Slider(
            value, { v -> ((v / step).roundToInt() * step).let { if (it != value) onChange(it) } }, Modifier.weight(1f).semantics { contentDescription = label }, valueRange = range,
            colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent, inactiveTrackColor = Panel2),
        )
        Text(text(value), color = TextSecondary, fontSize = 13.sp, modifier = Modifier.width(76.dp).padding(start = 12.dp))
    }
}
