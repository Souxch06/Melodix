package com.music.spotui.data.api

import java.util.concurrent.ConcurrentHashMap

/**
 * The songs of the playlists read lately. It has to age: a song taken out from another device
 * would otherwise stay "already there" for as long as the app runs, and could not be added back.
 */
internal class Membership(private val ttlMs: Long, private val now: () -> Long = System::currentTimeMillis) {
    private class Kept(val at: Long, val ids: MutableSet<String>)
    private val playlists = ConcurrentHashMap<String, Kept>()

    fun get(playlistId: String): Set<String>? = playlists[playlistId]?.takeIf { now() - it.at < ttlMs }?.ids
    fun put(playlistId: String, ids: Collection<String>): Set<String> =
        ConcurrentHashMap.newKeySet<String>().also { it.addAll(ids); playlists[playlistId] = Kept(now(), it) }
    fun added(playlistId: String, id: String) { playlists[playlistId]?.ids?.add(id) }
    fun removed(playlistId: String, id: String) { playlists[playlistId]?.ids?.remove(id) }
    fun drop(playlistId: String) { playlists.remove(playlistId) }
    fun clear() = playlists.clear()
}
