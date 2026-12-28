package com.cerulite.music.data.mv

import com.cerulite.music.data.plugin.v3.V3RuntimeState
import com.cerulite.music.data.plugin.v3.V3SandboxManager
import com.cerulite.music.util.AppLogger
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

private const val TAG = "V3MvProvider"

/**
 * 把 V3 插件通过 `ctx.mv.register` 暴露的 MV 能力适配成通用 [MvDataProvider]。
 * 这里只做 JSON ↔ 通用模型映射，不包含任何站点地址、字段名或签名逻辑。
 */
class V3MvProvider(override val pluginId: String) : MvDataProvider {

    override fun channels(): List<MvChannel> = V3RuntimeState.mvChannels(pluginId)

    private suspend fun call(method: String, args: JSONObject): Any? {
        val raw = V3SandboxManager.callMv(pluginId, method, args.toString())
        if (raw.isBlank() || raw == "null") return null
        return runCatching { JSONTokener(raw).nextValue() }.getOrDefault(raw)
    }

    override suspend fun hot(page: Int, size: Int): MvPage {
        val root = call("hot", JSONObject().put("page", page).put("size", size))
            ?: return MvPage()
        val array = root.asArray() ?: root.asObject()?.optJSONArray("items") ?: return MvPage()
        val items = parseItems(array, defaultChannel = "")
        val hasMore = root.asObject()?.optBoolean("hasMore", items.size >= size) ?: (items.size >= size)
        return MvPage(items, hasMore)
    }

    override suspend fun search(channelKey: String, keyword: String, page: Int, size: Int): MvPage {
        val root = call(
            "search",
            JSONObject()
                .put("channel", channelKey)
                .put("keyword", keyword)
                .put("page", page)
                .put("size", size),
        ) ?: return MvPage()
        val array = root.asArray() ?: root.asObject()?.optJSONArray("items") ?: return MvPage()
        val items = parseItems(array, defaultChannel = channelKey)
        val hasMore = root.asObject()?.optBoolean("hasMore", items.size >= size) ?: (items.size >= size)
        return MvPage(items, hasMore)
    }

    override suspend fun qualities(channelKey: String, id: String): List<MvQuality> {
        val root = call("qualities", JSONObject().put("channel", channelKey).put("id", id))
            ?: return emptyList()
        val array = root.asArray() ?: root.asObject()?.optJSONArray("qualities") ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            when (val entry = array.opt(index)) {
                is JSONObject -> {
                    val name = optStringAny(entry, "name", "label", "quality") ?: return@mapNotNull null
                    MvQuality(
                        name = name,
                        sizeText = optStringAny(entry, "sizeText", "size"),
                        url = MvManager.normalizeVideoUrl(optStringAny(entry, "url", "directUrl")),
                    )
                }
                is String -> MvQuality(name = entry.trim())
                else -> null
            }
        }.filter { it.name.isNotBlank() }
    }

    override suspend fun resolve(
        channelKey: String,
        id: String,
        quality: String?,
        qualities: List<MvQuality>,
    ): MvStream? {
        val direct = qualities.firstOrNull { it.name == quality }?.url
        if (direct != null) return MvStream(direct)

        val root = call(
            "resolve",
            JSONObject()
                .put("channel", channelKey)
                .put("id", id)
                .put("quality", quality.orEmpty()),
        ) ?: return null
        val obj = root.asObject()
        val url = MvManager.normalizeVideoUrl(obj?.let { optStringAny(it, "url", "directUrl") } ?: root.asString())
            ?: return null
        val headers = obj?.optJSONObject("headers")?.let { json ->
            buildMap {
                json.keys().forEach { key ->
                    val value = json.opt(key)?.toString()?.trim().orEmpty()
                    if (key.isNotBlank() && value.isNotEmpty()) put(key, value)
                }
            }
        }.orEmpty()
        return MvStream(url, headers)
    }

    private fun parseItems(array: JSONArray, defaultChannel: String): List<MvItem> =
        (0 until array.length()).mapNotNull { index ->
            val obj = array.optJSONObject(index) ?: return@mapNotNull null
            // 优先通用 id；缺失时优先 vid 而非数字 mvid（QQ 热门常同时返回两者）。
            val id = optStringAny(obj, "id", "vid", "mvid") ?: return@mapNotNull null
            val title = optStringAny(obj, "title", "name", "subtitle") ?: return@mapNotNull null
            MvItem(
                id = id,
                title = title,
                artist = optStringAny(obj, "artist", "singer", "author"),
                cover = MvManager.normalizeVideoUrl(optStringAny(obj, "cover", "img", "pic")),
                durationMs = optLongAny(obj, "durationMs", "duration_ms", "duration"),
                playCount = optLongAny(obj, "playCount", "play_count", "playcount"),
                sourceKey = optStringAny(obj, "channel", "source") ?: defaultChannel,
                pluginId = pluginId,
            )
        }

    private fun Any?.asObject(): JSONObject? = this as? JSONObject

    private fun Any?.asArray(): JSONArray? = this as? JSONArray

    private fun Any?.asString(): String? = this as? String

    private fun optStringAny(obj: JSONObject, vararg keys: String): String? {
        for (key in keys) {
            val value = obj.opt(key) ?: continue
            if (value == JSONObject.NULL) continue
            val text = value.toString().trim()
            if (text.isNotEmpty() && !text.equals("null", ignoreCase = true)) return text
        }
        return null
    }

    private fun optLongAny(obj: JSONObject, vararg keys: String): Long? {
        for (key in keys) {
            val value = obj.opt(key) ?: continue
            if (value == JSONObject.NULL) continue
            val parsed = value.toString().trim().toLongOrNull()
            if (parsed != null && parsed > 0L) return parsed
        }
        return null
    }

    companion object {
        fun error(method: String, error: Throwable) {
            AppLogger.warn(TAG, "插件 MV 调用失败 method=$method: ${error.message}")
        }
    }
}
