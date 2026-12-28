package com.cerulite.music.data.plugin.v3

import com.cerulite.music.util.AppLogger

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object V3ProviderRegistry {
    // Apple Music 等新协议 provider 的 tracks.resolve 内部要发多个 CDN 请求
    // （manifest + 初始化段 + 分片探测），插件自身 deadline 为 60s（Ru=6e4），
    // 宿主 RPC 超时必须大于它，否则会被提前掐断导致解析超时。
    private const val DEFAULT_TIMEOUT_MS = 75_000L

    suspend fun search(
        pluginId: String,
        providerId: String,
        query: String,
        cursor: String? = null,
        limit: Int = 20,
    ): V3TrackPage {
        requireRegistered(pluginId, providerId)
        val request = JSONObject().apply {
            put("query", query)
            put("limit", limit.coerceIn(1, 50))
            put("kinds", JSONArray().put("track"))
            if (!cursor.isNullOrBlank()) put("cursor", cursor)
        }
        val args = JSONArray()
            .put(request)
            .put(operation("search"))
            .toString()
        val response = V3SandboxManager.callProvider(pluginId, providerId, "tracks.search", args)
        return V3TrackPage.fromJson(runCatching { JSONObject(response) }.getOrDefault(JSONObject()), providerId)
    }

    suspend fun searchAll(
        pluginId: String,
        query: String,
        providerIds: List<String> = V3RuntimeState.providers(pluginId).toList(),
        limit: Int = 20,
        maxPages: Int = 3,
        cursors: Map<String, String?> = emptyMap(),
    ): Map<String, V3TrackPage> {
        val pages = maxPages.coerceIn(1, 100)
        val searchStart = System.currentTimeMillis()
        AppLogger.warn("V3ProviderRegistry", "searchAll START plugin=$pluginId q=$query providers=${providerIds.size} pages=$pages cursors=${cursors.size}")
        // 聚合平台传入的是全部真实 providerId。必须并发搜索，否则 7 个平台逐个串行
        // （每个约 1s）会累积成 7~8s，远慢于服务端并发聚合。
        // 每个 provider 用独立协程，内部翻页仍串行；结果按 providerIds 原顺序归并。
        val pairs: List<Pair<String, V3TrackPage>?> = coroutineScope {
            providerIds.map { providerId ->
                async {
                    val providerStart = System.currentTimeMillis()
                    try {
                        val items = mutableListOf<V3Track>()
                        val seen = mutableSetOf<String>()
                        var cursor: String? = cursors[providerId]
                        var nextCursor: String? = null
                        var totalEstimate: Int? = null
                        for (pageIndex in 0 until pages) {
                            val page = search(pluginId, providerId, query, cursor, limit)
                            items += page.items.filter { seen.add(it.ref.id) }
                            nextCursor = page.nextCursor
                            totalEstimate = page.totalEstimate
                            if (page.items.isEmpty() || page.nextCursor.isNullOrBlank()) break
                            cursor = page.nextCursor
                        }
                        AppLogger.warn("V3ProviderRegistry", "searchAll provider=$providerId cost=${System.currentTimeMillis() - providerStart}ms pages=$pages items=${items.size}")
                        providerId to V3TrackPage(
                            items = items,
                            nextCursor = nextCursor,
                            totalEstimate = totalEstimate,
                        )
                    } catch (e: Exception) {
                        AppLogger.error("V3ProviderRegistry", "provider $providerId 搜索失败 cost=${System.currentTimeMillis() - providerStart}ms", e)
                        null
                    }
                }
            }.awaitAll()
        }
        AppLogger.warn("V3ProviderRegistry", "searchAll DONE cost=${System.currentTimeMillis() - searchStart}ms")
        val result = linkedMapOf<String, V3TrackPage>()
        pairs.forEach { pair -> if (pair != null) result[pair.first] = pair.second }
        return result
    }

    suspend fun resolve(
        pluginId: String,
        providerId: String,
        ref: V3ResourceRef,
        quality: String? = null,
    ): V3ResolvedMedia {
        requireRegistered(pluginId, providerId)
        val args = JSONArray()
            .put(ref.copy(providerId = ref.providerId.ifBlank { providerId }).toJson())
            .put(quality.orEmpty())
            .put(operation("resolve"))
            .toString()
        val response = V3SandboxManager.callProvider(pluginId, providerId, "tracks.resolve", args)
        val json = runCatching { JSONObject(response) }.getOrDefault(JSONObject())
        val media = V3ResolvedMedia.fromJson(json)
        // 汽水新版 qs.cenc 流变换只在插件内部保留 cek（stream.info.id 是内存 token），
        // 宿主从 http 响应层缓存的原始 cek 补回 decryptKey，再交给 CencStreamCipher 流式解密。
        val isCenc = json.optJSONObject("stream")?.optString("transform", "").orEmpty()
            .equals("qs.cenc", ignoreCase = true) ||
            media.decryptFormat.equals("cenc", ignoreCase = true)
        var cek = if (isCenc && media.decryptKey.isBlank()) V3RuntimeState.cencKeyFor(media.url) else null
        // cacheCencKey 是 fire-and-forget RPC，极端情况下可能略晚于 resolve 回调到达，短暂等待即可。
        if (cek == null && isCenc && media.decryptKey.isBlank()) {
            repeat(5) {
                kotlinx.coroutines.delay(80)
                cek = V3RuntimeState.cencKeyFor(media.url)
                if (cek != null) return@repeat
            }
        }
        if (cek != null) {
            AppLogger.info("V3ProviderRegistry", "汽水 CENC 密钥已补回 url=${media.url.take(100)}")
            return media.copy(decryptKey = cek, decryptFormat = "cenc")
        }
        if (isCenc && media.decryptKey.isBlank()) {
            AppLogger.warn("V3ProviderRegistry", "汽水 CENC 缺少 cek，流无法正常解密 url=${media.url.take(100)}")
        }
        return media
    }

    suspend fun lyrics(
        pluginId: String,
        providerId: String,
        ref: V3ResourceRef,
    ): JSONObject? {
        requireRegistered(pluginId, providerId)
        val args = JSONArray()
            .put(ref.copy(pluginId = ref.pluginId.ifBlank { pluginId }, providerId = ref.providerId.ifBlank { providerId }).toJson())
            .put(operation("lyrics"))
            .toString()
        val response = V3SandboxManager.callProvider(pluginId, providerId, "tracks.lyrics", args)
        return runCatching { JSONObject(response) }.getOrNull()
    }

    /**
     * 新协议榜单列表（charts.list）。Apple Music 等新协议 provider 只实现该方法，
     * 不实现旧的 rank.boards action。
     */
    suspend fun chartsList(pluginId: String, providerId: String): JSONArray? {
        requireRegistered(pluginId, providerId)
        val args = JSONArray().put(operation("charts.list")).toString()
        val response = V3SandboxManager.callProvider(pluginId, providerId, "charts.list", args)
        return runCatching { JSONObject(response).optJSONArray("items") }.getOrNull()
    }

    /** 新协议榜单歌曲（charts.getTracks），ref 的 kind=chart、id 为 charts.list 返回的 ref.id。 */
    suspend fun chartTracks(
        pluginId: String,
        providerId: String,
        boardRef: V3ResourceRef,
        page: Int = 1,
    ): V3TrackPage {
        requireRegistered(pluginId, providerId)
        val args = JSONArray()
            .put(boardRef.copy(pluginId = boardRef.pluginId.ifBlank { pluginId }).toJson())
            .put(page.toString())
            .put(operation("charts.getTracks"))
            .toString()
        val response = V3SandboxManager.callProvider(pluginId, providerId, "charts.getTracks", args)
        return V3TrackPage.fromJson(runCatching { JSONObject(response) }.getOrDefault(JSONObject()), providerId)
    }

    /** 新协议歌单列表（playlists.list）。 */
    suspend fun playlists(
        pluginId: String,
        providerId: String,
        page: Int = 1,
        limit: Int = 30,
    ): JSONObject? {
        requireRegistered(pluginId, providerId)
        val ref = V3ResourceRef(
            pluginId = pluginId,
            providerId = providerId,
            kind = "playlist-category",
            id = "hot",
            scope = "provider",
            data = JSONObject().put("limit", limit).toString(),
        )
        val args = JSONArray()
            .put(ref.toJson())
            .put(page.toString())
            .put(operation("playlists.list"))
            .toString()
        val response = V3SandboxManager.callProvider(pluginId, providerId, "playlists.list", args)
        return runCatching { JSONObject(response) }.getOrNull()
    }

    /** 新协议搜索歌单（playlists.search）。 */
    suspend fun playlistsSearch(
        pluginId: String,
        providerId: String,
        query: String,
        page: Int = 1,
        limit: Int = 30,
    ): JSONObject? {
        requireRegistered(pluginId, providerId)
        val request = JSONObject().apply {
            put("query", query)
            put("limit", limit.coerceIn(1, 50))
            put("cursor", if (page > 1) (page - 1).toString() else "")
            put("kinds", JSONArray().put("playlist"))
        }
        val args = JSONArray()
            .put(request)
            .put(operation("playlists.search"))
            .toString()
        val response = V3SandboxManager.callProvider(pluginId, providerId, "playlists.search", args)
        return runCatching { JSONObject(response) }.getOrNull()
    }

    /** 新协议歌单详情（playlists.get）。 */
    suspend fun playlistDetail(
        pluginId: String,
        providerId: String,
        playlistRef: V3ResourceRef,
        cursor: String = "0",
    ): V3TrackPage {
        requireRegistered(pluginId, providerId)
        val args = JSONArray()
            .put(playlistRef.copy(pluginId = playlistRef.pluginId.ifBlank { pluginId }).toJson())
            .put(cursor)
            .put(operation("playlists.get"))
            .toString()
        val response = V3SandboxManager.callProvider(pluginId, providerId, "playlists.get", args)
        return V3TrackPage.fromJson(runCatching { JSONObject(response) }.getOrDefault(JSONObject()), providerId)
    }

    /** 该 provider 是否为新协议 provider（如 am）：声明了 charts/playlists 协议但不在旧action平台表内。 */
    fun isNewProtocolProvider(providerId: String): Boolean = providerId == "am"

    fun registeredProviders(pluginId: String): Set<String> = V3RuntimeState.providers(pluginId)

    private fun requireRegistered(pluginId: String, providerId: String) {
        if (V3SandboxManager.get(pluginId) == null) {
            throw IllegalStateException("插件 $pluginId 尚未激活")
        }
        if (providerId !in V3RuntimeState.providers(pluginId)) {
            throw IllegalStateException("provider 未注册：$pluginId/$providerId")
        }
    }

    internal fun operation(intentType: String): JSONObject = JSONObject().apply {
        put("id", "op_" + UUID.randomUUID().toString().replace("-", ""))
        put("deadlineAt", System.currentTimeMillis() + DEFAULT_TIMEOUT_MS)
        put("timestamp", System.currentTimeMillis())
        put(
            "userIntent",
            JSONObject()
                .put("type", intentType)
                .put("surface", "android"),
        )
    }
}

object V3ActionRegistry {
    suspend fun invoke(
        pluginId: String,
        actionId: String,
        input: JSONObject,
        intent: String = actionId,
    ): JSONObject? {
        val args = JSONArray()
            .put(input)
            .put(V3ProviderRegistry.operation(intent))
            .toString()
        val response = V3SandboxManager.callAction(pluginId, actionId, args)
        return runCatching { JSONObject(response) }.getOrNull()
    }

    suspend fun hotKeywords(pluginId: String, sourceId: String?): List<String> {
        val input = JSONObject().apply {
            if (!sourceId.isNullOrBlank()) put("source", sourceId)
        }
        val args = JSONArray()
            .put(input)
            .put(V3ProviderRegistry.operation("search.hot"))
            .toString()
        val response = V3SandboxManager.callAction(pluginId, "search.hot", args)
        val root = runCatching { JSONObject(response) }.getOrNull()
        val array = root?.optJSONArray("list")
            ?: runCatching { JSONArray(response) }.getOrNull()
            ?: return emptyList()
        val result = LinkedHashSet<String>()
        for (index in 0 until array.length()) {
            keyword(array.opt(index))?.let { result.add(it) }
        }
        return result.toList()
    }

    private fun keyword(value: Any?): String? = when (value) {
        is String -> value.trim().takeIf { it.isNotBlank() && it != "[object Object]" }
        is JSONObject -> listOf("keyword", "name", "word", "title", "text", "query", "hotWord", "searchWord")
            .map { key -> value.optString(key).trim() }
            .firstOrNull { it.isNotBlank() && it != "[object Object]" }
        else -> null
    }
}
