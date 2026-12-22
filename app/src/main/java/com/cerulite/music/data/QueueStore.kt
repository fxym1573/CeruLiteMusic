package com.cerulite.music.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object QueueStore {
    private const val PREFS_NAME = "player_queue"
    private const val KEY_VERSION = "version"
    private const val KEY_SONGS = "songs"
    private const val KEY_CURRENT_INDEX = "current_index"
    private const val KEY_POSITION_MS = "position_ms"
    private const val KEY_SHUFFLE = "shuffle"
    private const val KEY_REPEAT_MODE = "repeat_mode"
    private const val VERSION = 1
    // 与 Player.REPEAT_MODE_ALL 一致。App 只有列表循环/单曲循环/随机三种模式，
    // 不存在 REPEAT_MODE_OFF(0)，默认必须是列表循环，否则 UI 显示列表循环但播完即停。
    private const val DEFAULT_REPEAT_MODE = 1

    data class SavedQueue(
        val songs: List<Song> = emptyList(),
        val currentIndex: Int = 0,
        val positionMs: Long = 0L,
        val shuffle: Boolean = false,
        val repeatMode: Int = DEFAULT_REPEAT_MODE,
    )

    fun get(context: Context): SavedQueue {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getInt(KEY_VERSION, 0) != VERSION) return SavedQueue()
        return try {
            val array = JSONArray(prefs.getString(KEY_SONGS, "[]").orEmpty())
            val songs = (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.let(::songFromJson)
            }
            if (songs.isEmpty()) {
                SavedQueue()
            } else {
                SavedQueue(
                    songs = songs,
                    currentIndex = prefs.getInt(KEY_CURRENT_INDEX, 0),
                    positionMs = prefs.getLong(KEY_POSITION_MS, 0L),
                    shuffle = prefs.getBoolean(KEY_SHUFFLE, false),
                    repeatMode = prefs.getInt(KEY_REPEAT_MODE, DEFAULT_REPEAT_MODE),
                )
            }
        } catch (_: Exception) {
            clear(context)
            SavedQueue()
        }
    }

    fun save(context: Context, queue: SavedQueue) {
        val array = JSONArray()
        queue.songs.forEach { array.put(songToJson(it)) }
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_VERSION, VERSION)
            .putString(KEY_SONGS, array.toString())
            .putInt(KEY_CURRENT_INDEX, queue.currentIndex)
            .putLong(KEY_POSITION_MS, queue.positionMs.coerceAtLeast(0L))
            .putBoolean(KEY_SHUFFLE, queue.shuffle)
            .putInt(KEY_REPEAT_MODE, queue.repeatMode)
            .apply()
    }

    fun updatePosition(context: Context, positionMs: Long) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getInt(KEY_VERSION, 0) != VERSION) return
        if (prefs.getString(KEY_SONGS, null).isNullOrEmpty()) return
        prefs.edit().putLong(KEY_POSITION_MS, positionMs.coerceAtLeast(0L)).apply()
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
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
