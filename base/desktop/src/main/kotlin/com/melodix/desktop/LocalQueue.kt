package com.melodix.desktop

import app.myspoti.api.NowPlaying
import app.myspoti.api.Repeat

/** One thing [LocalAudio] plays: a library [file] (its id) or a radio's [stream] (its address). */
internal class Entry(val item: NowPlaying, val file: String? = null, val stream: String? = null) {
    val uid get() = item.uid!!
}

/** What plays, what played and what follows; every change gives a new one. */
internal data class LocalQueue(
    private val all: List<Entry> = emptyList(),
    val played: List<Entry> = emptyList(),
    val current: Entry? = null,
    val queued: List<Entry> = emptyList(),
    val upcoming: List<Entry> = emptyList(),
    val shuffle: Boolean = false,
    val repeat: Repeat = Repeat.OFF,
) {
    /** The entry after this one, back to the start when it repeats; null at the end. */
    fun next(): LocalQueue? {
        val before = played + listOfNotNull(current)
        return when {
            queued.isNotEmpty() -> copy(played = before, current = queued.first(), queued = queued.drop(1))
            upcoming.isNotEmpty() -> copy(played = before, current = upcoming.first(), upcoming = upcoming.drop(1))
            repeat == Repeat.OFF || all.isEmpty() -> null
            else -> (if (shuffle) all.shuffled() else all).let { copy(played = emptyList(), current = it.first(), upcoming = it.drop(1)) }
        }
    }

    fun previous(): LocalQueue? = played.lastOrNull()?.let { copy(played = played.dropLast(1), current = it, upcoming = listOfNotNull(current) + upcoming) }

    fun shuffled(on: Boolean): LocalQueue {
        if (on) return copy(shuffle = true, upcoming = (all - listOfNotNull(current).toSet()).shuffled())
        // The list goes on from its last song played: a queued one is not in it.
        val from = (played + listOfNotNull(current)).lastOrNull { it in all }
        return copy(shuffle = false, upcoming = all.drop(all.indexOf(from) + 1))
    }

    fun jump(uid: String): LocalQueue? {
        val before = played + listOfNotNull(current)
        queued.firstOrNull { it.uid == uid }?.let { return copy(played = before, current = it, queued = queued.drop(queued.indexOf(it) + 1)) }
        upcoming.firstOrNull { it.uid == uid }?.let { return copy(played = before, current = it, upcoming = upcoming.drop(upcoming.indexOf(it) + 1)) }
        return null
    }

    fun without(uids: Set<String>) = copy(
        all = all.filter { it.uid !in uids }, queued = queued.filter { it.uid !in uids }, upcoming = upcoming.filter { it.uid !in uids },
    )

    fun moved(uid: String, target: String, after: Boolean): LocalQueue {
        fun List<Entry>.move(): List<Entry> {
            val item = firstOrNull { it.uid == uid } ?: return this
            val rest = this - item
            val at = rest.indexOfFirst { it.uid == target }
            return if (at < 0) this else rest.toMutableList().apply { add(if (after) at + 1 else at, item) }
        }
        return copy(queued = queued.move(), upcoming = upcoming.move())
    }

    fun inserted(entries: List<Entry>, before: String): LocalQueue {
        fun List<Entry>.insert() = indexOfFirst { it.uid == before }.let { if (it < 0) this else take(it) + entries + drop(it) }
        return copy(queued = queued.insert(), upcoming = upcoming.insert())
    }

    companion object {
        fun of(entries: List<Entry>, index: Int, shuffle: Boolean, repeat: Repeat) =
            LocalQueue(entries, entries.take(index), entries[index], repeat = repeat, upcoming = entries.drop(index + 1))
                .let { if (shuffle) it.copy(played = emptyList()).shuffled(true) else it }
    }
}
