package com.cerulite.music.data

import android.content.Context
import androidx.lifecycle.MutableLiveData
import org.json.JSONArray
import org.json.JSONObject

data class PlaybackHistoryEntry(
    val song: Song,
    val playedAt: Long,
)

object PlaybackHistoryStore {
    val updated = MutableLiveData(0)

    private const val PREFS_NAME = "playback_history"
    private const val KEY_VERSION = "version"
    private const val KEY_ENTRIES = "entries"
    private const val VERSION = 1
    private const val MAX_ENTRIES = 500

    private val lock = Any()
    private val entries = mutableListOf<PlaybackHistoryEntry>()
    private var loaded = false

    data class HistorySong(val id: Long, val sourceType: SongSource)

    fun ensureLoaded(context: Context) {
        synchronized(lock) {
            if (loaded) return
            loaded = true
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (prefs.getInt(KEY_VERSION, 0) != VERSION) return
            val raw = prefs.getString(KEY_ENTRIES, null) ?: return
            runCatching {
                val array = JSONArray(raw)
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val song = item.optJSONObject("song")?.let(::songFromJson) ?: continue
                    entries += PlaybackHistoryEntry(song, item.optLong("playedAt"))
                }
            }
        }
    }

    fun entries(context: Context): List<PlaybackHistoryEntry> {
        ensureLoaded(context)
        return synchronized(lock) { entries.sortedByDescending { it.playedAt } }
    }

    fun record(context: Context, song: Song) {
        ensureLoaded(context)
        val identity = HistorySong(song.id, song.sourceType)
        val now = System.currentTimeMillis()
        synchronized(lock) {
            entries.removeAll { entry ->
                val existing = entry.song
                existing.id == identity.id && existing.sourceType == identity.sourceType
            }
            entries.add(0, PlaybackHistoryEntry(song, now))
            if (entries.size > MAX_ENTRIES) {
                entries.subList(MAX_ENTRIES, entries.size).clear()
            }
            persist(context)
        }
        updated.postValue((updated.value ?: 0) + 1)
    }

    fun remove(context: Context, song: Song) {
        ensureLoaded(context)
        synchronized(lock) {
            entries.removeAll { it.song.id == song.id && it.song.sourceType == song.sourceType }
            persist(context)
        }
        updated.postValue((updated.value ?: 0) + 1)
    }

    fun clear(context: Context) {
        ensureLoaded(context)
        synchronized(lock) {
            entries.clear()
            persist(context)
        }
        updated.postValue((updated.value ?: 0) + 1)
    }

    private fun persist(context: Context) {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(
                JSONObject().apply {
                    put("song", songToJson(entry.song))
                    put("playedAt", entry.playedAt)
                },
            )
        }
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_VERSION, VERSION)
            .putString(KEY_ENTRIES, array.toString())
            .apply()
    }

    private fun songToJson(song: Song): JSONObject = JSONObject().apply {
        put("id", song.id)
        put("title", song.title)
        put("artist", song.artist)
        put("album", song.album)
        put("albumId", song.albumId)
        put("durationMs", song.durationMs)
        put("uri", song.uri)
        put("filePath", song.filePath)
        put("dateAdded", song.dateAdded)
        putNullable("coverUrl", song.coverUrl)
        put("sourceType", song.sourceType.name)
        put("pluginId", song.pluginId)
        put("providerId", song.providerId)
        put("resourceRef", song.resourceRef)
        put("quality", song.quality)
        putNullable("resolvedUri", song.resolvedUri)
        put("requestHeaders", song.requestHeaders)
        put("expiresAt", song.expiresAt)
        val qualities = JSONArray()
        song.availableQualities.forEach { quality ->
            qualities.put(
                JSONObject().apply {
                    put("value", quality.value)
                    put("sizeBytes", quality.sizeBytes)
                    put("sizeLabel", quality.sizeLabel)
                    put("label", quality.label)
                },
            )
        }
        put("availableQualities", qualities)
        put("fileName", song.fileName)
        put("fileSize", song.fileSize)
        put("playbackPath", song.playbackPath)
    }

    private fun songFromJson(json: JSONObject): Song {
        val qualities = json.optJSONArray("availableQualities")
        val availableQualities = if (qualities == null) {
            emptyList()
        } else {
            (0 until qualities.length()).mapNotNull { index ->
                qualities.optJSONObject(index)?.let { item ->
                    SongQuality(
                        value = item.optString("value"),
                        sizeBytes = item.optLong("sizeBytes"),
                        sizeLabel = item.optString("sizeLabel"),
                        label = item.optString("label"),
                    )
                }
            }
        }
        val sourceType = runCatching { SongSource.valueOf(json.optString("sourceType")) }
            .getOrDefault(SongSource.LOCAL)
        return Song(
            id = json.optLong("id"),
            title = json.optString("title"),
            artist = json.optString("artist"),
            album = json.optString("album"),
            albumId = json.optLong("albumId"),
            durationMs = json.optLong("durationMs"),
            uri = json.optString("uri"),
            filePath = json.optString("filePath"),
            dateAdded = json.optLong("dateAdded"),
            coverUrl = json.optNullableString("coverUrl"),
            sourceType = sourceType,
            pluginId = json.optString("pluginId"),
            providerId = json.optString("providerId"),
            resourceRef = json.optString("resourceRef"),
            quality = json.optString("quality"),
            resolvedUri = json.optNullableString("resolvedUri"),
            requestHeaders = json.optString("requestHeaders"),
            expiresAt = json.optLong("expiresAt"),
            availableQualities = availableQualities,
            fileName = json.optString("fileName"),
            fileSize = json.optLong("fileSize"),
            playbackPath = json.optString("playbackPath"),
        )
    }

    private fun JSONObject.putNullable(key: String, value: String?) {
        if (value == null) put(key, JSONObject.NULL) else put(key, value)
    }

    private fun JSONObject.optNullableString(key: String): String? {
        if (isNull(key)) return null
        return optString(key).takeIf { it.isNotEmpty() }
    }
}
