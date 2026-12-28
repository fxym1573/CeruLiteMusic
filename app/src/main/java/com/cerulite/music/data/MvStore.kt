package com.cerulite.music.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** MV 收藏、观看历史与播放偏好持久化。 */
object MvStore {
    private const val PREF_NAME = "cerulite_mv"
    private const val KEY_FAVORITES = "favorites"
    private const val KEY_HISTORY = "history"
    private const val KEY_QUALITY = "quality"
    private const val KEY_SEARCH_SOURCES = "search_sources"
    private const val KEY_SEARCH_SOURCE = "search_source"
    private const val MAX_HISTORY = 100

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private fun encode(items: List<MvRepository.MvItem>): String {
        val array = JSONArray()
        items.forEach { item ->
            array.put(JSONObject().apply {
                put("id", item.id)
                put("title", item.title)
                put("artist", item.artist.orEmpty())
                put("cover", item.cover.orEmpty())
                put("durationMs", item.durationMs ?: 0L)
                put("playCount", item.playCount ?: 0L)
                put("source", item.source.key)
            })
        }
        return array.toString()
    }

    private fun decode(raw: String?): List<MvRepository.MvItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val obj = array.optJSONObject(index) ?: return@mapNotNull null
                val id = obj.optString("id", "")
                val title = obj.optString("title", "")
                if (id.isBlank() || title.isBlank()) return@mapNotNull null
                MvRepository.MvItem(
                    id = id,
                    title = title,
                    artist = obj.optString("artist", "").ifBlank { null },
                    cover = obj.optString("cover", "").ifBlank { null },
                    durationMs = obj.optLong("durationMs", 0L).takeIf { it > 0L },
                    playCount = obj.optLong("playCount", 0L).takeIf { it > 0L },
                    source = MvRepository.MvSource.fromKey(obj.optString("source", "")),
                )
            }
        }.getOrDefault(emptyList())
    }

    fun favorites(context: Context): List<MvRepository.MvItem> =
        decode(prefs(context).getString(KEY_FAVORITES, null))

    fun isFavorite(context: Context, key: String): Boolean =
        favorites(context).any { it.key == key }

    fun toggleFavorite(context: Context, item: MvRepository.MvItem): Boolean {
        val current = favorites(context).toMutableList()
        val exists = current.any { it.key == item.key }
        if (exists) current.removeAll { it.key == item.key } else current.add(0, item)
        prefs(context).edit().putString(KEY_FAVORITES, encode(current)).apply()
        return !exists
    }

    fun history(context: Context): List<MvRepository.MvItem> =
        decode(prefs(context).getString(KEY_HISTORY, null))

    fun addHistory(context: Context, item: MvRepository.MvItem) {
        val current = history(context).toMutableList()
        current.removeAll { it.key == item.key }
        current.add(0, item)
        prefs(context).edit()
            .putString(KEY_HISTORY, encode(current.take(MAX_HISTORY)))
            .apply()
    }

    fun clearHistory(context: Context) {
        prefs(context).edit().remove(KEY_HISTORY).apply()
    }

    fun getQuality(context: Context): String =
        prefs(context).getString(KEY_QUALITY, MvRepository.QUALITY_ORDER.last()) ?: MvRepository.QUALITY_ORDER.last()

    fun setQuality(context: Context, quality: String) {
        prefs(context).edit().putString(KEY_QUALITY, quality).apply()
    }

    fun getSearchSource(context: Context): MvRepository.MvSource {
        val key = prefs(context).getString(KEY_SEARCH_SOURCE, null) ?: return MvRepository.MvSource.KG
        return MvRepository.MvSource.entries.firstOrNull { it.key == key } ?: MvRepository.MvSource.KG
    }

    fun setSearchSource(context: Context, source: MvRepository.MvSource) {
        prefs(context).edit().putString(KEY_SEARCH_SOURCE, source.key).apply()
    }

    fun getSearchSources(context: Context): List<MvRepository.MvSource> {
        val raw = prefs(context).getString(KEY_SEARCH_SOURCES, null) ?: return MvRepository.MvSource.entries
        val keys = runCatching { JSONArray(raw) }.getOrNull() ?: return MvRepository.MvSource.entries
        val parsed = (0 until keys.length()).mapNotNull { index ->
            MvRepository.MvSource.entries.firstOrNull { it.key == keys.optString(index) }
        }
        return parsed.ifEmpty { MvRepository.MvSource.entries }
    }

    fun setSearchSources(context: Context, sources: List<MvRepository.MvSource>) {
        val array = JSONArray()
        sources.forEach { array.put(it.key) }
        prefs(context).edit().putString(KEY_SEARCH_SOURCES, array.toString()).apply()
    }
}
