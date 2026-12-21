package com.cerulite.music.data

import android.net.Uri
import java.util.concurrent.ConcurrentHashMap

object SongRegistry {
    private val pluginSongs = ConcurrentHashMap<Long, Song>()
    private val localSongs = ConcurrentHashMap<Long, Song>()
    private val resolvedHeaders = ConcurrentHashMap<String, String>()

    fun register(song: Song) {
        when (song.sourceType) {
            SongSource.PLUGIN -> {
                pluginSongs[song.id] = song
                val uri = song.resolvedUri
                if (!uri.isNullOrBlank() && song.requestHeaders.isNotBlank()) {
                    resolvedHeaders[uri] = song.requestHeaders
                }
            }
            SongSource.LOCAL -> localSongs[song.id] = song
        }
    }

    fun requestHeadersForUri(uri: String): String {
        resolvedHeaders[uri]?.let { return it }
        val normalized = normalize(uri)
        resolvedHeaders[normalized]?.let { return it }
        return resolvedHeaders.entries.firstOrNull { normalize(it.key) == normalized }?.value.orEmpty()
    }

    private fun normalize(uri: String): String = runCatching { Uri.parse(uri).toString() }.getOrDefault(uri)

    fun registerAll(songs: List<Song>) {
        songs.forEach(::register)
    }

    fun find(id: Long): Song? = pluginSongs[id] ?: localSongs[id] ?: MusicRepository.find(id)

    fun pluginSongs(): List<Song> = pluginSongs.values.toList()

    fun clearPluginSongs() {
        pluginSongs.clear()
        resolvedHeaders.clear()
    }
}
