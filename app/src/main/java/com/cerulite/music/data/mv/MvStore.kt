package com.cerulite.music.data.mv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** MV 收藏、观看历史与播放偏好持久化（与具体 MV 插件/站点无关）。 */
object MvStore {
    private const val PREF_NAME = "cerulite_mv"
    private const val KEY_FAVORITES = "favorites"
    private const val KEY_HISTORY = "history"
    private const val KEY_QUALITY = "quality"
    private const val KEY_SEARCH_CHANNEL = "search_channel"
    private const val KEY_SEARCH_SOURCE = "search_source"
    private const val MAX_HISTORY = 100

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private fun encode(items: List<MvItem>): String {
        val array = JSONArray()
        items.forEach { item ->
            array.put(JSONObject().apply {
                put("id", item.id)
                put("title", item.title)
                put("artist", item.artist.orEmpty())
                put("cover", item.cover.orEmpty())
                put("durationMs", item.durationMs ?: 0L)
                put("playCount", item.playCount ?: 0L)
                put("sourceKey", item.sourceKey)
                put("pluginId", item.pluginId)
                // 兼容旧版字段，便于回退读取
                put("source", item.sourceKey)
            })
        }
        return array.toString()
    }

    private fun decode(raw: String?): List<MvItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val obj = array.optJSONObject(index) ?: return@mapNotNull null
                val id = obj.optString("id", "")
                val title = obj.optString("title", "")
                if (id.isBlank() || title.isBlank()) return@mapNotNull null
                val sourceKey = obj.optString("sourceKey", "").ifBlank { obj.optString("source", "") }
                MvItem(
                    id = id,
                    title = title,
                    artist = obj.optString("artist", "").ifBlank { null },
                    cover = obj.optString("cover", "").ifBlank { null },
                    durationMs = obj.optLong("durationMs", 0L).takeIf { it > 0L },
                    playCount = obj.optLong("playCount", 0L).takeIf { it > 0L },
                    sourceKey = sourceKey,
                    pluginId = obj.optString("pluginId", ""),
                )
            }
        }.getOrDefault(emptyList())
    }

    fun favorites(context: Context): List<MvItem> =
        decode(prefs(context).getString(KEY_FAVORITES, null))

    fun isFavorite(context: Context, key: String): Boolean =
        favorites(context).any { it.key == key }

    fun toggleFavorite(context: Context, item: MvItem): Boolean {
        val current = favorites(context).toMutableList()
        val exists = current.any { it.key == item.key }
        if (exists) current.removeAll { it.key == item.key } else current.add(0, item)
        prefs(context).edit().putString(KEY_FAVORITES, encode(current)).apply()
        return !exists
    }

    fun history(context: Context): List<MvItem> =
        decode(prefs(context).getString(KEY_HISTORY, null))

    fun addHistory(context: Context, item: MvItem) {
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
        prefs(context).getString(KEY_QUALITY, MvContract.DEFAULT_QUALITY) ?: MvContract.DEFAULT_QUALITY

    fun setQuality(context: Context, quality: String) {
        prefs(context).edit().putString(KEY_QUALITY, quality).apply()
    }

    /** 从当前可用线路中恢复上次选择，线路增删后自动回退到第一条。 */
    fun getSearchChannel(context: Context, channels: List<MvChannel>): MvChannel? {
        if (channels.isEmpty()) return null
        val p = prefs(context)
        val saved = p.getString(KEY_SEARCH_CHANNEL, null) ?: p.getString(KEY_SEARCH_SOURCE, null)
        return channels.firstOrNull { it.key == saved } ?: channels.first()
    }

    fun setSearchChannel(context: Context, channel: MvChannel) {
        prefs(context).edit().putString(KEY_SEARCH_CHANNEL, channel.key).apply()
    }
}
