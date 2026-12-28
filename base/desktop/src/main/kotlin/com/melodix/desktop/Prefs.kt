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

    @Synchronized fun copy(): Properties = Properties().also { it.putAll(values) }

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

/** Accounts, window sizes and the wallpaper (a file of this PC) stay out of a backup, whatever part of the app wrote them. */
private val personal = Regex("token|secret|password|cookie|session|auth|account|login|user|api.?key|^window\\.|^wallpaper$", RegexOption.IGNORE_CASE)
private const val BACKUP_MARK = "melodix.backup"

internal fun writeBackup(file: File, from: Properties = Prefs.copy()) {
    val out = Properties()
    from.forEach { (k, v) -> if (!personal.containsMatchIn(k as String)) out[k] = v }
    out[BACKUP_MARK] = "1"
    file.outputStream().use { out.store(it, "Réglages de Melodix") }
}

/** The settings [file] holds, with this PC's own accounts and window kept; null when it is not a Melodix backup. */
internal fun readBackup(file: File, now: Properties = Prefs.copy()): Properties? {
    val saved = runCatching { Properties().apply { file.inputStream().use { load(it) } } }.getOrNull() ?: return null
    if (saved.remove(BACKUP_MARK) == null) return null
    val out = Properties()
    saved.forEach { (k, v) -> if (!personal.containsMatchIn(k as String)) out[k] = v }
    now.forEach { (k, v) -> if (personal.containsMatchIn(k as String)) out[k] = v }
    return out
}
