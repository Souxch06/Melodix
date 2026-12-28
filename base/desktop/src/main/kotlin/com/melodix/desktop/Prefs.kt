package com.melodix.desktop

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import java.io.File
import java.util.Properties
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/**
 * The settings, one file in Melodix's folder, each a Compose state:
 * `internal var sleepFade by pref("sleep.fade", true)`. Boolean, Int, Float and String.
 */
internal object Prefs {
    val file = File(DesktopPaths.home, "settings.properties")
    private val values = Properties().apply { runCatching { file.inputStream().use { load(it) } } }
    private val states = mutableMapOf<String, Pair<MutableState<Any>, (String?) -> Any>>()

    @Synchronized fun get(key: String): String? = values.getProperty(key)

    @Synchronized fun set(key: String, value: Any) {
        values.setProperty(key, value.toString())
        save()
    }

    @Synchronized private fun save() {
        // Written aside then moved: a PC switched off meanwhile keeps the old file whole.
        val part = File(file.path + ".part")
        runCatching {
            part.outputStream().use { values.store(it, null) }
            java.nio.file.Files.move(part.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }.onFailure { notice = "Impossible d’enregistrer ce réglage." }
    }

    /** Puts a backup's settings in place of these; the screens follow at once. */
    @Synchronized fun replaceAll(from: Properties) {
        values.clear()
        values.putAll(from)
        save()
        states.forEach { (key, s) -> s.first.value = s.second(values.getProperty(key)) }
    }

    @Synchronized fun state(key: String, read: (String?) -> Any): MutableState<Any> =
        states.getOrPut(key) { mutableStateOf(read(values.getProperty(key))) to read }.first
}

@Suppress("UNCHECKED_CAST")
internal fun <T : Any> pref(key: String, default: T): ReadWriteProperty<Any?, T> {
    val state = Prefs.state(key) { text ->
        when (default) {
            is Boolean -> text?.toBooleanStrictOrNull()
            is Int -> text?.toIntOrNull()
            is Float -> text?.toFloatOrNull()
            else -> text
        } ?: default
    }
    return object : ReadWriteProperty<Any?, T> {
        override fun getValue(thisRef: Any?, property: KProperty<*>) = state.value as T
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            state.value = value
            Prefs.set(key, value)
        }
    }
}
