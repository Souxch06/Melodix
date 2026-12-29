package com.melodix.desktop

import java.io.File
import java.net.URI

/** What a drag brought that Melodix can play: folders, and audio files. */
internal fun droppedAudio(uris: List<String>): List<File> =
    uris.mapNotNull { runCatching { File(URI(it)) }.getOrNull() }.filter { it.isDirectory || it.extension.lowercase() in AUDIO_TYPES }
