package com.cerulite.music.data

import android.content.Context
import androidx.lifecycle.MutableLiveData
import com.cerulite.music.data.plugin.v3.V3ActionRegistry
import com.cerulite.music.data.plugin.v3.V3ArtifactReader
import com.cerulite.music.data.plugin.v3.V3DescriptorProjector
import com.cerulite.music.data.plugin.v3.V3PlaybackFailure
import com.cerulite.music.data.plugin.v3.V3PluginStorage
import com.cerulite.music.data.plugin.v3.V3ProviderRegistry
import com.cerulite.music.data.plugin.v3.V3ResolvedMedia
import com.cerulite.music.data.plugin.v3.V3ResourceRef
import com.cerulite.music.data.plugin.v3.V3RuntimeState
import com.cerulite.music.data.plugin.v3.V3Sandbox
import com.cerulite.music.data.plugin.v3.V3SandboxManager
import com.cerulite.music.data.plugin.v3.V3StaticArtifactReader
import com.cerulite.music.data.plugin.v3.V3SongMapper
import com.cerulite.music.data.plugin.v3.V3TrackPage
import com.cerulite.music.data.plugin.v3.providerIds
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** 网络导入时用户指定的音源类型；决定采用哪条解析路径，并随插件一并持久化。 */
enum class PluginSourceType {
    AUTO, LINGLAN, LX, MUSICFREE;

    companion object {
        fun fromStored(name: String?): PluginSourceType =
            values().firstOrNull { it.name.equals(name, ignoreCase = true) } ?: AUTO
    }
}

data class JsPlugin(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val sources: List<String>,
    val sourceLabels: List<String> = emptyList(),
    val fileName: String,
    val enabled: Boolean = true,
    val origin: String = "",
    val isV3: Boolean = false,
    val sourceType: PluginSourceType = PluginSourceType.AUTO,
    // MusicFree 订阅聚合：一个插件内含多个平台子脚本。每个元素是一个子脚本文件名，
    // 与 sources/sourceLabels 一一对应（同样顺序）。为空表示普通单脚本插件。
    val aggregateMembers: List<String> = emptyList(),
) {
    val isAggregateMusicFree: Boolean
        get() = !isV3 && sourceType == PluginSourceType.MUSICFREE && aggregateMembers.isNotEmpty()
}

/** 音源配置页用：一个可配置项（平台 + 其支持的音质档位）。 */
data class PluginQualityOption(
    val providerId: String,
    val name: String,
    val qualities: List<String>,
    val iconSvg: String? = null,
    val hostIconName: String? = null,
)

data class PluginPlaylist(
    val id: String,
    val title: String,
    val author: String,
    val description: String = "",
    val coverUrl: String?,
    val trackCount: String,
    val providerId: String,
    val pluginId: String,
    val originLabel: String = "",
    val originId: String = "",
)

data class PlaylistDetail(
    val name: String,
    val description: String = "",
    val coverUrl: String? = null,
    val author: String = "",
    val tracks: List<Song> = emptyList(),
    val total: Int = 0,
    val hasMore: Boolean = false,
    val pluginId: String,
    val providerId: String,
    val playlistId: String,
)

data class PlaylistCategory(
    val id: String,
    val name: String,
    val hot: Boolean = false,
)

data class PluginLyricLine(
    val timeMs: Long = -1,
    val text: String,
    val translation: String = "",
    val words: List<LyricWord> = emptyList(),
)

data class PluginLyrics(
    val title: String,
    val artist: String,
    val lines: List<PluginLyricLine>,
    val lrcText: String = "",
    val wordText: String = "",
)

data class PluginComment(
    val id: String,
    val text: String,
    val userName: String,
    val avatar: String = "",
    val likedCount: Int = 0,
    val timeStr: String = "",
    val location: String = "",
    val reply: List<PluginComment> = emptyList(),
)

data class PluginComments(
    val list: List<PluginComment>,
    val total: Int,
    val page: Int,
    val maxPage: Int,
)

data class PluginRankBoard(
    val id: String,
    val name: String,
    val description: String,
    val artworkUrl: String?,
    val providerId: String,
    val pluginId: String,
)

object JsPluginRepository {
    private const val TAG = "JsPluginRepository"
    private const val PREFS_NAME = "js_plugins"
    private const val KEY_PLUGINS = "plugins"

    val updated = MutableLiveData(0)
    private val pluginsRef = AtomicReference<List<JsPlugin>>(emptyList())
    private var loaded = false

    // 搜索内存缓存：同一关键词+平台组合命中后直接返回，零网络请求。
    // 搜索结果的 uri 是 ceru-v3:// 内部引用（播放时才 resolve 直链），缓存安全。
    private data class SearchCacheEntry(val songs: List<Song>, val at: Long)
    private val searchCache = ConcurrentHashMap<String, SearchCacheEntry>()
    private const val SEARCH_CACHE_TTL_MS = 5 * 60 * 1000L

    /**
     * 发现类能力契约：榜单/热搜词/热门歌单/歌单分类/歌单详情/歌单搜索。
     * 任何插件只要能映射到该契约，App 就展示对应内容；Repository 与 UI 不再有插件类型分支，
     * 运行时差异（V3 沙箱 action / MusicFree WebView CommonJS）全部关在适配器内部。
     */
    private interface DiscoveryCapability {
        suspend fun rankBoards(context: Context, plugin: JsPlugin, sourceId: String?): List<PluginRankBoard>
        suspend fun rankList(context: Context, plugin: JsPlugin, providerId: String, boardId: String): List<Song>
        suspend fun hotKeywords(context: Context, plugin: JsPlugin, sourceId: String?): List<String>
        suspend fun hotPlaylists(context: Context, plugin: JsPlugin, sourceId: String?): List<PluginPlaylist>
        suspend fun playlistCategories(context: Context, plugin: JsPlugin, sourceId: String?): List<PlaylistCategory>
        suspend fun categoryPlaylists(
            context: Context, plugin: JsPlugin, sourceId: String?, categoryId: String?, page: Int,
        ): List<PluginPlaylist>
        suspend fun playlistDetail(
            context: Context, plugin: JsPlugin, providerId: String, playlistId: String, page: Int,
        ): PlaylistDetail?
        suspend fun searchPlaylists(
            context: Context, plugin: JsPlugin, keyword: String, sourceId: String?, page: Int, limit: Int,
        ): Pair<List<PluginPlaylist>, Boolean>
        /** 下载弹窗按需补查的可用音质/大小；档位数据由插件自己提供。 */
        suspend fun qualitySizes(context: Context, plugin: JsPlugin, song: Song): Map<String, SongQuality>
    }

    /** V3 适配器：action 协议 + provider 新协议。 */
    private val v3Discovery = object : DiscoveryCapability {
        private suspend fun activate(context: Context, plugin: JsPlugin) {
            if (V3SandboxManager.get(plugin.id) == null) activateV3(context, plugin)
        }

        private fun candidates(context: Context, plugin: JsPlugin, sourceId: String?): List<String> = when {
            !sourceId.isNullOrBlank() -> listOf(sourceId)
            "mix" in plugin.sources -> listOf("mix")
            else -> plugin.sources.ifEmpty { V3ProviderRegistry.registeredProviders(plugin.id).toList() }
        }.filter { SourceProviderStore.isProviderEnabled(context, plugin.id, it) }

        private suspend fun allowed(context: Context, plugin: JsPlugin, sourceId: String?): Boolean {
            activate(context, plugin)
            if (sourceId.isNullOrBlank()) return true
            if (!SourceProviderStore.isProviderEnabled(context, plugin.id, sourceId)) return false
            val registered = V3ProviderRegistry.registeredProviders(plugin.id)
            return sourceId in plugin.sources || sourceId in registered
        }

        override suspend fun rankBoards(
            context: Context, plugin: JsPlugin, sourceId: String?,
        ): List<PluginRankBoard> {
            if (!allowed(context, plugin, sourceId)) return emptyList()
            val registered = V3ProviderRegistry.registeredProviders(plugin.id)
            val result = mutableListOf<PluginRankBoard>()
            candidates(context, plugin, sourceId).forEach { source ->
                try {
                    if (V3ProviderRegistry.isNewProtocolProvider(source) && source in registered) {
                        result += rankBoardsV3(plugin, source)
                        return@forEach
                    }
                    if ("rank.boards" !in V3RuntimeState.actions(plugin.id)) return@forEach
                    val root = V3ActionRegistry.invoke(
                        plugin.id, "rank.boards", JSONObject().put("source", source)
                    ) ?: return@forEach
                    val boards = root.optJSONArray("list") ?: return@forEach
                    for (index in 0 until boards.length()) {
                        val board = boards.optJSONObject(index) ?: continue
                        val id = board.optString("id").ifBlank { board.optString("bangid") }
                        if (id.isBlank()) continue
                        result += PluginRankBoard(
                            id = id,
                            name = board.optString("name").ifBlank { board.optString("title").ifBlank { id } },
                            description = board.optString("update_frequency")
                                .ifBlank { board.optString("description") },
                            artworkUrl = board.optString("pic").ifBlank { board.optString("coverUrl") }
                                .takeIf { it.isNotBlank() },
                            providerId = source,
                            pluginId = plugin.id,
                        )
                    }
                } catch (e: Exception) {
                    logPluginFailure(context, plugin.name, "获取排行榜失败", e)
                }
            }
            return result
        }

        override suspend fun rankList(
            context: Context, plugin: JsPlugin, providerId: String, boardId: String,
        ): List<Song> = try {
            activate(context, plugin)
            val registered = V3ProviderRegistry.registeredProviders(plugin.id)
            if (V3ProviderRegistry.isNewProtocolProvider(providerId) && providerId in registered) {
                val ref = com.cerulite.music.data.plugin.v3.V3ResourceRef(
                    pluginId = plugin.id, providerId = providerId,
                    kind = "chart", id = boardId, scope = "provider",
                )
                val page = V3ProviderRegistry.chartTracks(plugin.id, providerId, ref, 1)
                val songs = V3SongMapper.map(plugin, page)
                SongRegistry.registerAll(songs)
                songs
            } else {
                if ("rank.list" !in V3RuntimeState.actions(plugin.id)) emptyList()
                else {
                    val sources = if (providerId.isBlank() || providerId == "mix") {
                        (plugin.sources.filter { it != "mix" } + registered.toList())
                            .distinct().ifEmpty { listOf("mix") }
                    } else listOf(providerId)
                    var found: List<Song> = emptyList()
                    for (source in sources) {
                        val songs = rankListOnce(context, plugin, source, boardId)
                        if (songs.isNotEmpty()) { found = songs; break }
                    }
                    found
                }
            }
        } catch (e: Exception) {
            logPluginFailure(context, plugin.name, "获取榜单歌曲失败", e)
            emptyList()
        }

        override suspend fun hotKeywords(
            context: Context, plugin: JsPlugin, sourceId: String?,
        ): List<String> {
            if (!allowed(context, plugin, sourceId)) return emptyList()
            if ("search.hot" !in V3RuntimeState.actions(plugin.id)) return emptyList()
            val result = LinkedHashSet<String>()
            candidates(context, plugin, sourceId).forEach { candidate ->
                if (V3ProviderRegistry.isNewProtocolProvider(candidate)) return@forEach
                try {
                    result += V3ActionRegistry.hotKeywords(plugin.id, candidate)
                } catch (e: Exception) {
                    logPluginFailure(context, plugin.name, "获取热门搜索失败", e)
                }
            }
            return result.toList()
        }

        override suspend fun hotPlaylists(
            context: Context, plugin: JsPlugin, sourceId: String?,
        ): List<PluginPlaylist> {
            if (!allowed(context, plugin, sourceId)) return emptyList()
            val registered = V3ProviderRegistry.registeredProviders(plugin.id)
            if ("playlist.list" !in V3RuntimeState.actions(plugin.id) &&
                registered.none { V3ProviderRegistry.isNewProtocolProvider(it) }) return emptyList()
            val result = mutableListOf<PluginPlaylist>()
            candidates(context, plugin, sourceId).forEach { source ->
                try {
                    if (V3ProviderRegistry.isNewProtocolProvider(source) && source in registered) {
                        val root = V3ProviderRegistry.playlists(plugin.id, source, page = 1)
                            ?: return@forEach
                        result += parsePlaylistItems(root, source, plugin)
                        return@forEach
                    }
                    if ("playlist.list" !in V3RuntimeState.actions(plugin.id)) return@forEach
                    val root = V3ActionRegistry.invoke(plugin.id, "playlist.list",
                        JSONObject().put("source", source).put("page", 1)) ?: return@forEach
                    result += parsePlaylistItems(root, source, plugin)
                } catch (e: Exception) {
                    logPluginFailure(context, plugin.name, "获取热门歌单失败", e)
                }
            }
            return result
        }

        override suspend fun playlistCategories(
            context: Context, plugin: JsPlugin, sourceId: String?,
        ): List<PlaylistCategory> {
            if (!allowed(context, plugin, sourceId)) return emptyList()
            if ("playlist.tags" !in V3RuntimeState.actions(plugin.id)) return emptyList()
            val result = linkedMapOf<String, PlaylistCategory>()
            val sources = candidates(context, plugin, sourceId)
            val tagSources = if ("mix" in sources && sourceId == "mix") listOf("tx", "wy", "kg") else sources
            tagSources.forEach { source ->
                try {
                    val root = V3ActionRegistry.invoke(
                        plugin.id, "playlist.tags", JSONObject().put("source", source)
                    ) ?: return@forEach
                    collectCategories(root.optJSONArray("hotTag"), result, forceHot = true)
                    collectCategories(root.optJSONArray("tags"), result, flattenGroups = true)
                    collectCategories(root.optJSONArray("sorts"), result)
                } catch (e: Exception) {
                    logPluginFailure(context, plugin.name, "获取歌单分类失败", e)
                }
            }
            if (result.isEmpty()) result["hot"] = PlaylistCategory("hot", "热门", hot = true)
            return result.values.toList()
        }

        override suspend fun categoryPlaylists(
            context: Context, plugin: JsPlugin, sourceId: String?, categoryId: String?, page: Int,
        ): List<PluginPlaylist> {
            if (!allowed(context, plugin, sourceId)) return emptyList()
            val registered = V3ProviderRegistry.registeredProviders(plugin.id)
            if ("playlist.list" !in V3RuntimeState.actions(plugin.id) &&
                registered.none { V3ProviderRegistry.isNewProtocolProvider(it) }) return emptyList()
            val result = mutableListOf<PluginPlaylist>()
            candidates(context, plugin, sourceId).forEach { source ->
                try {
                    if (V3ProviderRegistry.isNewProtocolProvider(source) && source in registered) {
                        val root = V3ProviderRegistry.playlists(plugin.id, source, page = page)
                            ?: return@forEach
                        result += parsePlaylistItems(root, source, plugin)
                        return@forEach
                    }
                    if ("playlist.list" !in V3RuntimeState.actions(plugin.id)) return@forEach
                    val input = JSONObject().put("source", source).put("page", page)
                    categoryId?.takeIf { it.isNotBlank() && it != "hot" && it != "全部" }
                        ?.let { input.put("tagId", it) }
                    val root = V3ActionRegistry.invoke(plugin.id, "playlist.list", input)
                        ?: return@forEach
                    result += parsePlaylistItems(root, source, plugin)
                } catch (e: Exception) {
                    logPluginFailure(context, plugin.name, "按分类获取歌单失败", e)
                }
            }
            return result
        }

        override suspend fun playlistDetail(
            context: Context, plugin: JsPlugin, providerId: String, playlistId: String, page: Int,
        ): PlaylistDetail? = try {
            activate(context, plugin)
            val registered = V3ProviderRegistry.registeredProviders(plugin.id)
            if (V3ProviderRegistry.isNewProtocolProvider(providerId) && providerId in registered) {
                val ref = com.cerulite.music.data.plugin.v3.V3ResourceRef(
                    pluginId = plugin.id, providerId = providerId,
                    kind = "playlist", id = playlistId, scope = "provider",
                )
                val trackPage = V3ProviderRegistry.playlistDetail(
                    plugin.id, providerId, ref, (page - 1).toString(),
                )
                val songs = V3SongMapper.map(plugin, trackPage)
                PlaylistDetail(
                    name = "", tracks = songs,
                    total = trackPage.totalEstimate ?: songs.size,
                    hasMore = !trackPage.nextCursor.isNullOrBlank(),
                    pluginId = plugin.id, providerId = providerId, playlistId = playlistId,
                )
            } else {
                if ("playlist.detail" !in V3RuntimeState.actions(plugin.id)) null
                else {
                    val root = V3ActionRegistry.invoke(plugin.id, "playlist.detail", JSONObject()
                        .put("source", providerId).put("id", playlistId)
                        .put("page", page).put("limit", 100)) ?: return null
                    val info = root.optJSONObject("playlist")
                    val trackPage = V3TrackPage.fromJson(root, providerId)
                    val songs = V3SongMapper.map(plugin, trackPage)
                    PlaylistDetail(
                        name = root.optString("name"),
                        description = info?.optString("description").orEmpty(),
                        coverUrl = info?.optString("artworkUrl").orEmpty().takeIf { it.isNotBlank() },
                        author = info?.optString("author").orEmpty(),
                        tracks = songs,
                        total = trackPage.totalEstimate ?: songs.size,
                        hasMore = !trackPage.nextCursor.isNullOrBlank(),
                        pluginId = plugin.id, providerId = providerId, playlistId = playlistId,
                    )
                }
            }
        } catch (e: Exception) {
            logPluginFailure(context, plugin.name, "获取歌单详情失败", e)
            null
        }

        override suspend fun searchPlaylists(
            context: Context, plugin: JsPlugin, keyword: String, sourceId: String?,
            page: Int, limit: Int,
        ): Pair<List<PluginPlaylist>, Boolean> {
            if (!allowed(context, plugin, sourceId)) return emptyList<PluginPlaylist>() to false
            val registered = V3ProviderRegistry.registeredProviders(plugin.id)
            if ("playlist.search" !in V3RuntimeState.actions(plugin.id) &&
                registered.none { V3ProviderRegistry.isNewProtocolProvider(it) }) {
                return emptyList<PluginPlaylist>() to false
            }
            val result = mutableListOf<PluginPlaylist>()
            var hasMore = false
            candidates(context, plugin, sourceId).forEach { source ->
                try {
                    val root: JSONObject
                    if (V3ProviderRegistry.isNewProtocolProvider(source) && source in registered) {
                        root = V3ProviderRegistry.playlistsSearch(plugin.id, source, keyword, page, limit)
                            ?: return@forEach
                    } else {
                        if ("playlist.search" !in V3RuntimeState.actions(plugin.id)) return@forEach
                        root = V3ActionRegistry.invoke(plugin.id, "playlist.search", JSONObject()
                            .put("source", source).put("query", keyword)
                            .put("page", page).put("limit", limit)) ?: return@forEach
                    }
                    result += parsePlaylistItems(root, source, plugin)
                    val next = root.optString("nextCursor").ifBlank {
                        root.optJSONObject("page")?.optString("nextCursor").orEmpty()
                    }
                    if (next.isNotBlank()) hasMore = true
                } catch (e: Exception) {
                    logPluginFailure(context, plugin.name, "搜索歌单失败", e)
                }
            }
            return result to hasMore
        }

        override suspend fun qualitySizes(
            context: Context, plugin: JsPlugin, song: Song,
        ): Map<String, SongQuality> {
            if (V3SandboxManager.get(plugin.id) == null) activateV3(context, plugin)
            val ref = V3ResourceRef.fromJson(song.resourceRef, song.providerId)
            val dataObj = runCatching { JSONObject(ref.data) }.getOrDefault(JSONObject())
            val input = JSONObject().apply {
                put("source", ref.providerId)
                put("rid", ref.id)
                put("id", ref.id)
                put("title", dataObj.optString("title").ifBlank { song.title })
                put("name", dataObj.optString("name").ifBlank { song.title })
                put("artist", dataObj.optString("artist").ifBlank { song.artist })
                put("singer", dataObj.optString("singer").ifBlank { song.artist })
            }
            return try {
                // 先查能力声明，避免对未注册 action 发起必然失败的 RPC。
                val root = if ("track.quality-sizes" in V3RuntimeState.actions(plugin.id)) {
                    runCatching {
                        V3ActionRegistry.invoke(plugin.id, "track.quality-sizes", input)
                    }.onFailure {
                        AppLogger.warn(
                            "QualitySizeProbe",
                            "track.quality-sizes 调用失败 song=${song.title}",
                            it,
                        )
                    }.getOrNull()
                } else null
                val sizesObj = root?.optJSONObject("sizes")
                if (sizesObj == null || sizesObj.length() == 0) {
                    // 汽水等音源：插件不提供 track.quality-sizes 且搜索结果不带 sizeBytes。
                    // 退而按各档位 resolve 返回的 stream.contentLength 补出大小，分批并发避免限流。
                    val qualities = song.availableQualities.map { it.value }.distinct()
                    AppLogger.info(
                        "QualitySizeProbe",
                        "V3 兜底补查 song=${song.title} provider=${song.providerId} plugin=${plugin.id} qualities=$qualities",
                    )
                    if (qualities.isEmpty()) return emptyMap()
                    val sizes = linkedMapOf<String, SongQuality>()
                    coroutineScope {
                        qualities.chunked(5).forEach { batch ->
                            batch.map { quality ->
                                async(Dispatchers.IO) {
                                    runCatching {
                                        V3ProviderRegistry.resolve(plugin.id, song.providerId, ref, quality)
                                    }.onFailure {
                                        AppLogger.warn(
                                            "QualitySizeProbe",
                                            "resolve 异常 $quality song=${song.title}",
                                            it,
                                        )
                                    }.getOrNull()
                                }
                            }.awaitAll().forEachIndexed { index, media ->
                                val bytes = media?.contentLength ?: 0L
                                AppLogger.info(
                                    "QualitySizeProbe",
                                    "resolve ${batch[index]} ok=${media?.ok} bytes=$bytes failure=${media?.failure?.message}",
                                )
                                // 保留全部档位：resolve 成功的显示实际大小，失败的仍显示“大小未知”，
                                // 避免 liveSizes 替换 options 时把不支持的档位整个抹掉。
                                sizes[batch[index]] = SongQuality(
                                    value = batch[index],
                                    sizeBytes = bytes.takeIf { media?.ok == true } ?: 0L,
                                )
                            }
                        }
                    }
                    AppLogger.info("QualitySizeProbe", "V3 兜底补查结果 count=${sizes.size}")
                    return sizes
                }
                val labelsObj = root.optJSONObject("sizeLabels") ?: JSONObject()
                val qualityLabelsObj = root.optJSONObject("labels") ?: JSONObject()
                val values = mutableListOf<String>()
                root.optJSONArray("values")?.let { array ->
                    for (index in 0 until array.length()) {
                        val value = array.optString(index)
                        if (value.isNotBlank()) values += value
                    }
                }
                if (values.isEmpty()) sizesObj.keys().forEach { values += it }
                val result = linkedMapOf<String, SongQuality>()
                values.distinct().forEach { value ->
                    val bytes = sizesObj.optLong(value, 0L)
                    val label = labelsObj.optString(value, "").orEmpty()
                    if (bytes > 0L || label.isNotBlank()) {
                        result[value] = SongQuality(
                            value = value,
                            sizeBytes = bytes,
                            sizeLabel = label,
                            label = qualityLabelsObj.optString(value, "").orEmpty(),
                        )
                    }
                }
                result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.warn("QualitySizeProbe", "音质大小补查异常 song=${song.title}", e)
                AppLogger.warn(context, "JsPluginRepository", "音质大小补查失败: ${song.title}")
                emptyMap()
            }
        }
    }

    /** MusicFree 适配器：CommonJS 接口 + WebView 运行时，聚合插件按 mf_N 拆成员。 */
    private val musicFreeDiscovery = object : DiscoveryCapability {
        /** musicItem → Song，与搜索结果同构，播放/歌词/音质链路复用。 */
        private fun tracksToSongs(
            member: MusicFreeMember, providerId: String, tracks: List<JsTrack>,
        ): List<Song> {
            val songs = tracks.mapNotNull { track ->
                val key = "${member.plugin.id}::$providerId::${track.id}"
                Song(
                    id = -stableHash(key), title = track.name, artist = track.artist,
                    album = member.label, albumId = 0L, durationMs = 0L,
                    uri = "ceru-v3://mf/${-stableHash(key)}", filePath = "",
                    dateAdded = System.currentTimeMillis(), coverUrl = track.cover,
                    sourceType = SongSource.PLUGIN, pluginId = member.plugin.id,
                    providerId = providerId,
                    resourceRef = JSONObject().apply {
                        put("id", track.id)
                        put("data", runCatching { JSONObject(track.rawItem) }.getOrDefault(JSONObject()))
                    }.toString(),
                    availableQualities = musicFreeQualities(track.rawItem),
                )
            }
            SongRegistry.registerAll(songs)
            return songs
        }

        /** 兼容裸数组与 {list/data/items} 包装。 */
        private fun sheetsPayload(raw: String): Pair<JSONArray, Boolean> {
            val text = raw.trim()
            if (text.startsWith("[")) {
                return runCatching { JSONArray(text) }.getOrDefault(JSONArray()) to false
            }
            val obj = runCatching { JSONObject(text) }.getOrDefault(JSONObject())
            val arr = obj.optJSONArray("list") ?: obj.optJSONArray("data")
                ?: obj.optJSONArray("items") ?: JSONArray()
            val isEnd = obj.optBoolean("isEnd", false) || obj.optBoolean("isEnded", false)
            return arr to isEnd
        }

        private fun sheetsFromRaw(member: MusicFreeMember, raw: String): List<PluginPlaylist> {
            val (arr, _) = sheetsPayload(raw)
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = listOf("id", "sheetId", "specialid")
                    .firstNotNullOfOrNull { k -> o.optString(k).takeIf { v -> v.isNotBlank() } }
                    ?: return@mapNotNull null
                val title = listOf("title", "name", "specialname")
                    .firstNotNullOfOrNull { k -> o.optString(k).takeIf { v -> v.isNotBlank() } }
                    ?: return@mapNotNull null
                PluginPlaylist(
                    id = id, title = title,
                    author = listOf("artist", "author", "nickname")
                        .firstNotNullOfOrNull { k -> o.optString(k).takeIf { v -> v.isNotBlank() } }.orEmpty(),
                    description = o.optString("description").ifBlank { o.optString("intro") },
                    coverUrl = listOf("coverImg", "artwork", "cover", "pic")
                        .firstNotNullOfOrNull { k -> o.optString(k).takeIf { v -> v.isNotBlank() } },
                    trackCount = listOf("worksNum", "songcount", "trackCount", "playCount")
                        .firstNotNullOfOrNull { k -> o.optString(k).takeIf { v -> v.isNotBlank() } }.orEmpty(),
                    providerId = member.providerId, pluginId = member.plugin.id,
                )
            }
        }

        private fun parseTags(raw: String): List<Pair<String, String>> {
            val out = mutableListOf<Pair<String, String>>()
            fun collect(node: Any?) {
                when (node) {
                    is JSONArray -> for (i in 0 until node.length()) collect(node.opt(i))
                    is JSONObject -> {
                        val id = node.optString("id").ifBlank { node.optString("tagId") }
                        val name = node.optString("title").ifBlank { node.optString("name") }
                        if (id.isNotBlank() && name.isNotBlank()) out += id to name
                        listOf("list", "tags", "hotTag", "data", "children").forEach { collect(node.opt(it)) }
                    }
                }
            }
            collect(runCatching {
                val t = raw.trim()
                if (t.startsWith("[")) JSONArray(t) else JSONObject(t)
            }.getOrNull())
            return out.distinctBy { it.first }
        }

        private suspend fun tagsFor(
            context: Context, plugin: JsPlugin, sourceId: String?,
        ): List<Pair<String, String>> {
            val out = mutableListOf<Pair<String, String>>()
            musicFreeMembers(context, sourceId).filter { it.plugin.id == plugin.id }.forEach { member ->
                try {
                    val raw = JsPluginRuntime.musicFreeCall(
                        context.applicationContext, member.code,
                        "typeof module.exports.getRecommendSheetTags === 'function' ? module.exports.getRecommendSheetTags() : []",
                    )
                    out += parseTags(raw)
                } catch (e: Exception) {
                    logPluginFailure(context, member.label, "获取歌单分类失败", e)
                }
            }
            return out.distinctBy { it.first }
        }

        private suspend fun sheetsByTag(
            context: Context, member: MusicFreeMember, tagId: String, tagName: String, page: Int,
        ): String {
            val tag = JSONObject().put("id", tagId).put("title", tagName).toString()
            return JsPluginRuntime.musicFreeCall(
                context.applicationContext, member.code,
                "typeof module.exports.getRecommendSheetsByTag === 'function' ? module.exports.getRecommendSheetsByTag($tag, $page) : []",
            )
        }

        override suspend fun rankBoards(
            context: Context, plugin: JsPlugin, sourceId: String?,
        ): List<PluginRankBoard> {
            val result = mutableListOf<PluginRankBoard>()
            musicFreeMembers(context, sourceId).filter { it.plugin.id == plugin.id }.forEach { member ->
                try {
                    val groups = JsPluginRuntime.musicFreeTopLists(context.applicationContext, member.code)
                    groups.forEach { group -> group.boards.forEach { board ->
                        result += PluginRankBoard(
                            board.id, board.title, board.description, board.cover,
                            member.providerId, member.plugin.id,
                        )
                    } }
                } catch (e: Exception) {
                    logPluginFailure(context, member.label, "获取排行榜失败", e)
                }
            }
            return result
        }

        override suspend fun rankList(
            context: Context, plugin: JsPlugin, providerId: String, boardId: String,
        ): List<Song> {
            val member = musicFreeMembers(context, providerId)
                .firstOrNull { it.plugin.id == plugin.id } ?: return emptyList()
            return try {
                val groups = JsPluginRuntime.musicFreeTopLists(context.applicationContext, member.code)
                val board = groups.firstNotNullOfOrNull { g -> g.boards.firstOrNull { it.id == boardId } }
                    ?: return emptyList()
                val tracks = JsPluginRuntime.musicFreeTopListDetail(
                    context.applicationContext, member.code, board.raw
                )
                tracksToSongs(member, providerId, tracks)
            } catch (e: Exception) {
                logPluginFailure(context, member.label, "获取榜单歌曲失败", e)
                emptyList()
            }
        }

        override suspend fun hotKeywords(
            context: Context, plugin: JsPlugin, sourceId: String?,
        ): List<String> {
            val result = LinkedHashSet<String>()
            musicFreeMembers(context, sourceId).filter { it.plugin.id == plugin.id }.forEach { member ->
                try {
                    val groups = JsPluginRuntime.musicFreeTopLists(context.applicationContext, member.code)
                    val board = groups.firstNotNullOfOrNull { g -> g.boards.firstOrNull() } ?: return@forEach
                    val tracks = JsPluginRuntime.musicFreeTopListDetail(
                        context.applicationContext, member.code, board.raw
                    )
                    tracks.take(4).forEach { result += it.name }
                } catch (e: Exception) {
                    logPluginFailure(context, member.label, "获取热搜词失败", e)
                }
            }
            return result.toList()
        }

        override suspend fun hotPlaylists(
            context: Context, plugin: JsPlugin, sourceId: String?,
        ): List<PluginPlaylist> {
            val result = mutableListOf<PluginPlaylist>()
            val tags = tagsFor(context, plugin, sourceId).take(3)
            musicFreeMembers(context, sourceId).filter { it.plugin.id == plugin.id }.forEach { member ->
                tags.forEach { (tagId, tagName) ->
                    try {
                        result += sheetsFromRaw(member, sheetsByTag(context, member, tagId, tagName, 1))
                    } catch (e: Exception) {
                        logPluginFailure(context, member.label, "获取热门歌单失败", e)
                    }
                }
            }
            return result
        }

        override suspend fun playlistCategories(
            context: Context, plugin: JsPlugin, sourceId: String?,
        ): List<PlaylistCategory> = tagsFor(context, plugin, sourceId).map { (id, name) ->
            PlaylistCategory(
                id, name,
                hot = name in setOf("推荐", "最热", "最新") || id in setOf("5", "6", "7"),
            )
        }

        override suspend fun categoryPlaylists(
            context: Context, plugin: JsPlugin, sourceId: String?, categoryId: String?, page: Int,
        ): List<PluginPlaylist> {
            val result = mutableListOf<PluginPlaylist>()
            val tagId = categoryId?.takeIf { it.isNotBlank() && it != "hot" && it != "全部" } ?: "5"
            val tagName = categoryId?.takeIf { it.isNotBlank() } ?: "推荐"
            musicFreeMembers(context, sourceId).filter { it.plugin.id == plugin.id }.forEach { member ->
                try {
                    result += sheetsFromRaw(member, sheetsByTag(context, member, tagId, tagName, page))
                } catch (e: Exception) {
                    logPluginFailure(context, member.label, "按分类获取歌单失败", e)
                }
            }
            return result
        }

        override suspend fun playlistDetail(
            context: Context, plugin: JsPlugin, providerId: String, playlistId: String, page: Int,
        ): PlaylistDetail? {
            val member = musicFreeMembers(context, providerId)
                .firstOrNull { it.plugin.id == plugin.id } ?: return null
            return try {
                val sheet = JSONObject().put("id", playlistId).toString()
                val raw = JsPluginRuntime.musicFreeCall(
                    context.applicationContext, member.code,
                    "typeof module.exports.getMusicSheetInfo === 'function' ? module.exports.getMusicSheetInfo($sheet, $page) : null",
                )
                val obj = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
                val tracks = JsPluginRuntime.parseMusicFreeTracks(
                    obj.optJSONArray("musicList") ?: obj.optJSONArray("list") ?: JSONArray()
                )
                val songs = tracksToSongs(member, providerId, tracks)
                PlaylistDetail(
                    name = obj.optString("title").ifBlank { obj.optString("name") },
                    description = obj.optString("description"),
                    coverUrl = obj.optString("coverImg").ifBlank { obj.optString("artwork") }
                        .takeIf { it.isNotBlank() },
                    author = obj.optString("author").ifBlank { obj.optString("artist") },
                    tracks = songs, total = songs.size,
                    hasMore = !obj.optBoolean("isEnd", true),
                    pluginId = plugin.id, providerId = providerId, playlistId = playlistId,
                )
            } catch (e: Exception) {
                logPluginFailure(context, member.label, "获取歌单详情失败", e)
                null
            }
        }

        override suspend fun searchPlaylists(
            context: Context, plugin: JsPlugin, keyword: String, sourceId: String?,
            page: Int, limit: Int,
        ): Pair<List<PluginPlaylist>, Boolean> {
            val result = mutableListOf<PluginPlaylist>()
            var hasMore = false
            musicFreeMembers(context, sourceId).filter { it.plugin.id == plugin.id }.forEach { member ->
                try {
                    val raw = JsPluginRuntime.musicFreeCall(
                        context.applicationContext, member.code,
                        "typeof module.exports.search === 'function' ? module.exports.search(${JSONObject.quote(keyword)}, $page, 'sheet') : null",
                    )
                    val (arr, isEnd) = sheetsPayload(raw)
                    result += sheetsFromRaw(member, arr.toString())
                    if (!isEnd) hasMore = true
                } catch (e: Exception) {
                    logPluginFailure(context, member.label, "搜索歌单失败", e)
                }
            }
            return result to hasMore
        }

        override suspend fun qualitySizes(
            context: Context, plugin: JsPlugin, song: Song,
        ): Map<String, SongQuality> {
            val ref = V3ResourceRef.fromJson(song.resourceRef, song.providerId)
            return musicFreeQualities(ref.data).associateBy { it.value }
        }
    }

    /** 统一入口：插件类型 → 能力适配器，Repository 其余代码不再判断类型。 */
    private fun discoveryFor(plugin: JsPlugin): DiscoveryCapability? = when {
        plugin.isV3 -> v3Discovery
        plugin.sourceType == PluginSourceType.MUSICFREE -> musicFreeDiscovery
        else -> null
    }

    private val qrcXmlPattern = Regex("""<\?xml|<QrcInfos|LyricContent\s*=""", RegexOption.IGNORE_CASE)
    private val qrcContentPattern = Regex("""LyricContent\s*=\s*"([^"]*)"""")
    private val krcLinePattern = Regex("""^\[\d+,\d+\].*\(\d+,\d+\)""", RegexOption.MULTILINE)

    /** Detect and extract LyricContent from XML-wrapped QRC (QQ Music format). */
    private fun extractQrcContent(text: String): String? {
        if (!qrcXmlPattern.containsMatchIn(text)) return null
        val match = qrcContentPattern.find(text) ?: return null
        val content = match.groupValues[1].trim()
        return content.takeIf { it.isNotBlank() }
    }

    /** Detect plain KRC text (e.g. [260550,4440]再(260550,450)痛(261000,420)). */
    private fun isKrcText(text: String): Boolean = krcLinePattern.containsMatchIn(text)

    private fun formatLrcTime(ms: Long): String {
        val minutes = ms / 60_000
        val seconds = (ms % 60_000) / 1_000
        val millis = ms % 1_000
        return "[%02d:%02d.%03d]".format(minutes, seconds, millis)
    }

    private fun buildLrcText(lines: List<PluginLyricLine>): String = buildString {
        lines.forEach { line ->
            if (line.timeMs < 0) {
                appendLine(line.text)
            } else {
                append(formatLrcTime(line.timeMs)).append(line.text).append('\n')
                if (line.translation.isNotBlank()) {
                    append(formatLrcTime(line.timeMs)).append(line.translation).append('\n')
                }
            }
        }
    }

    private fun buildWordText(lines: List<PluginLyricLine>): String = buildString {
        lines.forEach { line ->
            if (line.timeMs < 0) {
                appendLine(line.text)
                return@forEach
            }
            append(formatLrcTime(line.timeMs))
            if (line.words.isNotEmpty()) {
                line.words.forEach { word ->
                    append(word.text).append('(').append(word.startTimeMs / 1000.0)
                        .append('s').append(')')
                }
            } else {
                append(line.text)
            }
            append('\n')
        }
    }

    fun all(context: Context): List<JsPlugin> {
        ensureLoaded(context)
        return pluginsRef.get()
    }

    @Synchronized
    fun setEnabled(context: Context, id: String, enabled: Boolean) {
        save(context, all(context).map { if (it.id == id) it.copy(enabled = enabled) else it })
        if (!enabled) {
            // 停用插件后销毁沙箱并清理 V3RuntimeState（含 MV 注册），避免停用后能力仍可用。
            versionSyncScope.launch {
                runCatching {
                    // 若期间又重新启用，则跳过销毁，避免误杀刚启用的沙箱。
                    if (all(context).firstOrNull { it.id == id }?.enabled == false) {
                        V3SandboxManager.destroy(id)
                    }
                }
            }
        }
    }

    /**
     * 插件把最新 tag_name 写入自身 KV 缓存后通知宿主：
     * 用缓存值替换本地插件源码中的 APP_VERSION / manifest.version 并重新导入，使磁盘文件同步更新。
     */
    fun onRuntimeVersionReported(context: Context, pluginId: String, version: String) {
        val tag = normalizeRuntimeVersion(version) ?: return
        val flag = versionSyncInFlight.getOrPut(pluginId) { AtomicBoolean(false) }
        if (!flag.compareAndSet(false, true)) return
        versionSyncScope.launch {
            try {
                reconcileRuntimeVersion(context.applicationContext, pluginId, tag)
            } catch (e: Exception) {
                AppLogger.error(context.applicationContext, TAG, "同步插件运行时版本失败", e)
            } finally {
                flag.set(false)
            }
        }
    }

    private val versionSyncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val versionSyncInFlight = ConcurrentHashMap<String, AtomicBoolean>()
    private val runtimeVersionPattern = Regex("""^\d+(\.\d+)*$""")
    private val appVersionDecl = Regex("""var\s+APP_VERSION\s*=\s*"[^"]*"""")
    private val manifestVersionDecl = Regex("""version\s*:\s*"[^"]*"""")

    private fun normalizeRuntimeVersion(raw: String): String? =
        raw.trim().removePrefix("v").removePrefix("V")
            .takeIf { runtimeVersionPattern.matches(it) }

    private fun replaceQuotedValue(match: MatchResult, value: String): String {
        val seg = match.value
        return seg.substring(0, seg.indexOf('"') + 1) + value + seg.substring(seg.lastIndexOf('"'))
    }

    /** 仅替换源码中的 APP_VERSION 常量与 manifest.version，不触碰其它同名文本。 */
    private fun patchAppVersion(code: String, version: String): String {
        var out = code
        appVersionDecl.find(out)?.let { m ->
            out = out.substring(0, m.range.first) + replaceQuotedValue(m, version) + out.substring(m.range.last + 1)
        }
        val marker = "exports.manifest = {"
        val idx = out.indexOf(marker)
        if (idx >= 0) {
            manifestVersionDecl.find(out, idx + marker.length)?.let { m ->
                out = out.substring(0, m.range.first) + replaceQuotedValue(m, version) + out.substring(m.range.last + 1)
            }
        }
        return out
    }

    private suspend fun reconcileRuntimeVersion(context: Context, pluginId: String, reported: String) {
        val plugin = all(context).firstOrNull { it.id == pluginId } ?: return
        if (!plugin.isV3) return
        // 与插件约定相同的缓存 key：优先采用插件实际写入的 tag_name。
        val cached = V3PluginStorage.get(context, pluginId, "qingmusic_app_version")
            ?.let { normalizeRuntimeVersion(it) } ?: reported
        val localCode = withContext(Dispatchers.IO) {
            File(pluginsDir(context), plugin.fileName).readText(Charsets.UTF_8)
        }
        val currentVersion = appVersionDecl.find(localCode)?.value
            ?.substringAfter('"')?.substringBefore('"')
            ?.let { normalizeRuntimeVersion(it) }
        if (!SourceUpdateSettings.isNewerVersion(cached, currentVersion.orEmpty())) return
        // 以最新私有模板为基线，避免写回版本号时丢掉模板上的其它改动。
        val baseCode = if (PrivateTemplateSource.isTriggerInput(plugin.origin)) {
            runCatching { PrivateTemplateSource.resolveTemplate(plugin.origin) }.getOrNull() ?: localCode
        } else localCode
        val patched = patchAppVersion(baseCode, cached)
        if (patched == localCode) return
        // 落盘前校验替换结果，避免坏文件覆盖现有插件。
        val descriptor = V3DescriptorProjector.project(V3StaticArtifactReader.read(patched))
        if (descriptor.version != cached) return
        val beforeOrder = all(context).map { it.id }
        val wasEnabled = plugin.enabled
        V3SandboxManager.destroy(pluginId)
        importCode(context, patched, plugin.origin, plugin.sourceType)
        if (!wasEnabled) setEnabled(context, pluginId, false)
        reorder(context, beforeOrder)
        val updated = all(context).firstOrNull { it.id == pluginId }
        if (updated?.isV3 == true && updated.enabled) activateV3(context, updated)
        AppLogger.info(context, TAG, "插件 ${plugin.name} 本地 APP_VERSION 已同步为 $cached 并重新导入")
    }

    @Synchronized
    fun remove(context: Context, id: String) {
        val plugin = all(context).firstOrNull { it.id == id } ?: return
        val dir = pluginsDir(context)
        File(dir, plugin.fileName).delete()
        // 聚合插件：删除所有平台子脚本文件
        plugin.aggregateMembers.forEach { member -> File(dir, member).delete() }
        save(context, all(context).filterNot { it.id == id })
    }

    /** 按给定的 id 顺序重排已安装音源并持久化；未列出的音源追加到末尾。顺序即发现页“从上到下第一个启用音源”的依据。 */
    @Synchronized
    fun reorder(context: Context, orderedIds: List<String>) {
        val current = all(context)
        val byId = current.associateBy { it.id }
        val reordered = orderedIds.mapNotNull { byId[it] } + current.filterNot { it.id in orderedIds }
        if (reordered.map { it.id } == current.map { it.id }) return
        save(context, reordered)
    }

    @Synchronized
    fun clear(context: Context) {
        pluginsDir(context).listFiles()?.forEach { it.delete() }
        save(context, emptyList())
    }

    suspend fun importCode(
        context: Context,
        code: String,
        origin: String = "本地文件",
        sourceType: PluginSourceType = PluginSourceType.AUTO,
    ): JsPlugin {
        // 版本识别：
        // - v2/v3 都带 exports.manifest，统一走 V3 静态解析（projector 已放宽到 manifestVersion 2/3、
        //   hostApi 2/3、contributes.providers）。
        // - v1 是 module.exports = { pluginInfo, sources, musicUrl }，依赖全局 cerumusic 对象、
        //   无 manifest/activate，无法在沙箱执行，只做静态解析识别（不提供搜索/播放能力）。
        // - LX / MusicFree 保持原有 WebView 旧插件解析路径。
        val isV2V3Artifact = code.contains("exports.manifest")
        val legacyV1Manifest = if (!isV2V3Artifact) parseLegacyV1(code) else null
        val tryV3 = isV2V3Artifact && sourceType != PluginSourceType.LX && sourceType != PluginSourceType.MUSICFREE
        val descriptor = if (tryV3) try {
            V3ArtifactReader.read(context, code)
        } catch (e: Exception) {
            if (sourceType == PluginSourceType.LINGLAN || looksLikeV3(code)) {
                AppLogger.error(context.applicationContext, TAG, "v2/v3 manifest 解析失败：${e.message}", e)
                throw IllegalStateException("音源 manifest 解析失败：${e.message}", e)
            }
            AppLogger.debug(context.applicationContext, TAG, "v3 descriptor 不适用，按旧插件解析：${e.message}")
            null
        } else null
        val manifest = descriptor?.let {
            JsPluginManifest(
                id = it.id,
                name = it.name,
                version = it.version,
                author = it.author,
                description = it.description,
                sources = it.providerIds,
            )
        } ?: legacyV1Manifest?.takeIf { sourceType == PluginSourceType.LINGLAN || sourceType == PluginSourceType.AUTO }
        ?: run {
            if (sourceType == PluginSourceType.LINGLAN) {
                throw IllegalStateException("所选类型为聆澜音源，但内容不是有效的 v1/v2/v3 插件")
            }
            // MusicFree 插件用 module.exports.platform 声明身份，没有 manifest/meta，
            // 必须走带依赖注入的运行时读取，否则旧 parseManifest 会得到空 manifest。
            if (sourceType == PluginSourceType.MUSICFREE && code.contains("module.exports")) {
                JsPluginRuntime.musicFreeManifest(context, code)
            } else {
                JsPluginRuntime.parseManifest(context, code)
            }
        }
        if (sourceType == PluginSourceType.LX || sourceType == PluginSourceType.MUSICFREE) {
            if (manifest.id.isBlank() && manifest.name.isBlank()) {
                val label = if (sourceType == PluginSourceType.LX) "LX音源" else "MusicFree"
                throw IllegalStateException("所选类型为$label，但内容中未找到有效的插件 manifest")
            }
        }
        val id = manifest.id.ifBlank { "plugin_" + stableHash(code).toString(36) }
        val fileName = id.replace(Regex("[^A-Za-z0-9_.-]"), "_") + ".js"
        val plugin = JsPlugin(
            id = id,
            name = manifest.name.ifBlank { id },
            version = manifest.version,
            author = manifest.author,
            description = manifest.description,
            sources = manifest.sources,
            sourceLabels = descriptor?.providers?.map { it.name.ifBlank { it.id } } ?: emptyList(),
            fileName = fileName,
            enabled = true,
            origin = origin,
            isV3 = descriptor != null,
            sourceType = sourceType,
        )
        withContext(Dispatchers.IO) {
            val dir = pluginsDir(context)
            dir.mkdirs()
            File(dir, fileName).writeText(code, Charsets.UTF_8)
        }
        save(context, all(context).filterNot { it.id == id } + plugin)
        if (descriptor != null) {
            AppLogger.info(
                context,
                TAG,
                "导入 v3 插件 ${plugin.name} v${plugin.version}，providers=${descriptor.providerIds.joinToString()}，类型=${sourceType.name}",
            )
        } else {
            AppLogger.info(context, TAG, "导入 JS 插件 ${plugin.name} v${plugin.version}，类型=${sourceType.name}")
        }
        return plugin
    }

    /** 导入结果：count>1 表示订阅批量导入。 */
    data class ImportResult(val plugin: JsPlugin, val count: Int = 1)

    suspend fun importUrlResult(
        context: Context,
        url: String,
        sourceType: PluginSourceType = PluginSourceType.AUTO,
    ): ImportResult {
        val privateTemplate = PrivateTemplateSource.isTriggerInput(url)
        val code = withContext(Dispatchers.IO) {
            PrivateTemplateSource.resolveTemplate(url) ?: downloadText(url)
        }
        val origin = if (privateTemplate) PrivateTemplateSource.TEMPLATE_ORIGIN else url
        // 订阅清单（如 MusicFree 的 mf.json）：{"plugins":[{name,url,version}...]}
        if (looksLikeSubscription(code)) {
            val imported = importSubscription(context, code, origin, sourceType)
            if (imported.isEmpty()) throw IllegalStateException("订阅清单中没有可导入的音源")
            val first = imported.first()
            // 聚合插件：内部含 N 个平台，但对外只是一个插件；提示里按平台数展示。
            val displayCount = if (first.isAggregateMusicFree) first.aggregateMembers.size else imported.size
            return ImportResult(first, displayCount)
        }
        return ImportResult(importCode(context, code, origin, sourceType), 1)
    }

    suspend fun importUrl(
        context: Context,
        url: String,
        sourceType: PluginSourceType = PluginSourceType.AUTO,
    ): JsPlugin = importUrlResult(context, url, sourceType).plugin

    /** 仅下载远程音源代码，不安装；供音源更新检测使用。 */
    suspend fun fetchCode(url: String): String = withContext(Dispatchers.IO) {
        PrivateTemplateSource.resolveTemplate(url) ?: downloadText(url)
    }

    /** 仅解析音源代码中的版本号，不安装；无法识别时返回 null。 */
    suspend fun peekVersion(context: Context, code: String, sourceType: PluginSourceType): String? {
        val isV2V3Artifact = code.contains("exports.manifest")
        val legacyV1Manifest = if (!isV2V3Artifact) parseLegacyV1(code) else null
        val tryV3 = isV2V3Artifact && sourceType != PluginSourceType.LX && sourceType != PluginSourceType.MUSICFREE
        return try {
            val version = if (tryV3) {
                V3ArtifactReader.read(context, code).version
            } else {
                legacyV1Manifest?.version?.takeIf { it.isNotBlank() }
                    ?: if (sourceType == PluginSourceType.MUSICFREE && code.contains("module.exports")) {
                        JsPluginRuntime.musicFreeManifest(context, code).version
                    } else {
                        JsPluginRuntime.parseManifest(context, code).version
                    }
            }
            version.takeIf { it.isNotBlank() }
        } catch (e: Exception) {
            AppLogger.warn(context.applicationContext, TAG, "解析远程音源版本失败：${e.message}")
            null
        }
    }

    /** 判断文本是否为音源订阅清单。 */
    private fun looksLikeSubscription(code: String): Boolean {
        val trimmed = code.trim()
        if (!trimmed.startsWith("{")) return false
        return try {
            val obj = org.json.JSONObject(trimmed)
            obj.has("plugins") && obj.optJSONArray("plugins") != null
        } catch (e: Exception) {
            false
        }
    }

    /**
     * 导入订阅清单。
     * - MusicFree 类型：把所有子脚本聚合成「一个」插件，内部按平台分发搜索/播放/歌词。
     * - 其他类型：逐个导入为独立插件（每个失败不影响其他）。
     * @return 成功导入的插件列表（MusicFree 聚合后只有一个元素）。
     */
    suspend fun importSubscription(
        context: Context,
        manifestJson: String,
        origin: String,
        sourceType: PluginSourceType,
    ): List<JsPlugin> {
        val obj = try { org.json.JSONObject(manifestJson) } catch (e: Exception) { return emptyList() }
        val arr = obj.optJSONArray("plugins") ?: return emptyList()
        if (sourceType == PluginSourceType.MUSICFREE) {
            val aggregate = importMusicFreeAggregate(context, arr, origin)
            return if (aggregate != null) listOf(aggregate) else emptyList()
        }
        val imported = mutableListOf<JsPlugin>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val pluginUrl = item.optString("url").takeIf { it.isNotBlank() } ?: continue
            try {
                val code = withContext(Dispatchers.IO) { downloadText(pluginUrl) }
                val plugin = importCode(context, code, origin, sourceType)
                imported += plugin
                AppLogger.info(context, TAG, "订阅导入成功：${plugin.name} ($pluginUrl)")
            } catch (e: Exception) {
                AppLogger.error(context.applicationContext, TAG, "订阅导入失败：$pluginUrl", e)
            }
        }
        return imported
    }

    /**
     * 把 MusicFree 订阅的所有子脚本保存为独立文件，生成一个聚合插件。
     * 子脚本下标与 [JsPlugin.sources] / [JsPlugin.sourceLabels] / [JsPlugin.aggregateMembers] 一一对应。
     */
    private suspend fun importMusicFreeAggregate(
        context: Context,
        arr: JSONArray,
        origin: String,
    ): JsPlugin? {
        val dir = pluginsDir(context)
        withContext(Dispatchers.IO) { dir.mkdirs() }
        val bundleId = "mf_bundle_" + stableHash(origin).toString(36)
        val memberFiles = mutableListOf<String>()
        val labels = mutableListOf<String>()
        val sources = mutableListOf<String>()
        var version = "1.0.0"
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val pluginUrl = item.optString("url").takeIf { it.isNotBlank() } ?: continue
            val label = item.optString("name").takeIf { it.isNotBlank() } ?: "平台$i"
            try {
                val code = withContext(Dispatchers.IO) { downloadText(pluginUrl) }
                // 只接收真正的 MusicFree CommonJS 脚本，避免把无关内容当子脚本。
                if (!code.contains("module.exports")) {
                    AppLogger.error(context.applicationContext, TAG, "订阅子脚本不是 MusicFree 插件：$pluginUrl")
                    continue
                }
                val fileName = "${bundleId}__$i.js"
                withContext(Dispatchers.IO) { File(dir, fileName).writeText(code, Charsets.UTF_8) }
                memberFiles += fileName
                sources += "mf_$i"
                labels += label
                item.optString("version").takeIf { it.isNotBlank() }?.let { version = it }
                AppLogger.debug(context, TAG, "MusicFree 聚合成员导入：$label ($fileName)")
            } catch (e: Exception) {
                AppLogger.error(context.applicationContext, TAG, "MusicFree 聚合成员下载失败：$pluginUrl", e)
            }
        }
        if (memberFiles.isEmpty()) return null
        val plugin = JsPlugin(
            id = bundleId,
            name = "MusicFree 聚合音源",
            version = version,
            author = "",
            description = "共 ${memberFiles.size} 个平台：${labels.joinToString("、")}",
            sources = sources,
            sourceLabels = labels,
            fileName = memberFiles.first(),
            enabled = true,
            origin = origin,
            isV3 = false,
            sourceType = PluginSourceType.MUSICFREE,
            aggregateMembers = memberFiles,
        )
        save(context, all(context).filterNot { it.id == bundleId } + plugin)
        AppLogger.info(context, TAG, "MusicFree 聚合插件导入完成：${plugin.name}，平台数=${memberFiles.size}")
        return plugin
    }

    suspend fun activateV3(context: Context, code: String): V3Sandbox {
        val descriptor = V3ArtifactReader.read(context, code)
        V3SandboxManager.initialize(context)
        return V3SandboxManager.activate(descriptor, code)
    }

    suspend fun activateV3(context: Context, plugin: JsPlugin): V3Sandbox {
        V3SandboxManager.get(plugin.id)?.let { return it }
        V3SandboxManager.initialize(context)
        // 读源码+解析 descriptor+激活整段放进进程级 scope，且按 pluginId 去重。
        // 否则十几个界面数据加载并发进来会各读一遍 2MB 源码，且随 Compose 销毁被取消，
        // 导致激活从未落地、内存被反复 GC。调用方被取消不会影响这里的激活。
        return V3SandboxManager.ensureActivated(plugin.id) {
            val t0 = System.currentTimeMillis()
            com.cerulite.music.util.AppLogger.debug(context, "V3Timing", "activate 开始")
            val code = withContext(Dispatchers.IO) {
                File(pluginsDir(context), plugin.fileName).readText(Charsets.UTF_8)
            }
            com.cerulite.music.util.AppLogger.debug(context, "V3Timing", "读源码完成 +${System.currentTimeMillis() - t0}ms len=${code.length}")
            val descriptor = V3ArtifactReader.read(context, code)
            com.cerulite.music.util.AppLogger.debug(context, "V3Timing", "解析 descriptor 完成 +${System.currentTimeMillis() - t0}ms")
            val sandbox = V3SandboxManager.activate(descriptor, code)
            com.cerulite.music.util.AppLogger.debug(context, "V3Timing", "activate 全部完成 +${System.currentTimeMillis() - t0}ms")
            sandbox
        }
    }

    suspend fun v3Search(
        context: Context,
        plugin: JsPlugin,
        keyword: String,
        providerIds: List<String> = emptyList(),
        maxPages: Int? = null,
        cursors: Map<String, String?> = emptyMap(),
    ): Map<String, V3TrackPage> {
        if (!plugin.enabled || keyword.isBlank()) return emptyMap()
        val sandbox = try {
            V3SandboxManager.get(plugin.id) ?: activateV3(context, plugin)
        } catch (e: Exception) {
            logPluginFailure(context, plugin.name, "激活失败", e)
            return emptyMap()
        }
        val targets = providerIds.ifEmpty { V3ProviderRegistry.registeredProviders(plugin.id).toList() }
        // 单次入口（未传 cursors）对多平台只取每平台第一页：各平台已并发，
        // 首屏更快；搜索页的单平台与聚合均走 searchPage()，由用户上拉逐页触发，
        // 直到「各线路最多加载页数」上限。
        val effectiveMaxPages = if (cursors.isNotEmpty()) {
            maxPages ?: 1
        } else if (targets.size > 1) {
            1
        } else {
            maxPages ?: PlayerSettings.getSearchMaxPages(context)
        }
        return V3ProviderRegistry.searchAll(
            pluginId = plugin.id,
            query = keyword,
            providerIds = targets,
            maxPages = effectiveMaxPages,
            cursors = cursors,
        )
    }

    /** 检测某个平台线路是否可用：不抛异常且 V3 返回该平台结果视为正常。 */
    suspend fun probeProvider(context: Context, plugin: JsPlugin, providerId: String): Boolean = withContext(Dispatchers.IO) {
        try {
            if (plugin.isV3) {
                val result = v3Search(context, plugin, "周杰伦", listOf(providerId), 1)
                providerId in result
            } else {
                val code = File(pluginsDir(context), plugin.fileName).readText(Charsets.UTF_8)
                if (plugin.sourceType == PluginSourceType.MUSICFREE) {
                    JsPluginRuntime.musicFreeSearch(context.applicationContext, code, "周杰伦")
                } else {
                    JsPluginRuntime.search(context.applicationContext, code, "周杰伦")
                }
                true
            }
        } catch (e: Exception) {
            AppLogger.error(context.applicationContext, TAG, "检测线路失败：${plugin.name} / $providerId", e)
            false
        }
    }

    /** 线路检测结果：状态、耗时与多行详情文案。 */
    data class ProbeOutcome(val status: Int, val elapsedMs: Long, val detail: String) {
        companion object {
            fun ok(elapsedMs: Long) = ProbeOutcome(
                SourceProviderStore.PROBE_OK,
                elapsedMs,
                "解析正常 ${elapsedMs}ms",
            )
            fun fail(elapsedMs: Long, reason: String = "播放地址解析失败") = ProbeOutcome(
                SourceProviderStore.PROBE_FAIL,
                elapsedMs,
                "解析失败\n$reason",
            )
            fun timeout(elapsedMs: Long) = ProbeOutcome(
                SourceProviderStore.PROBE_TIMEOUT,
                elapsedMs,
                "检测超时\n超过 12 秒未返回",
            )
        }
    }

    /** 带耗时与失败原因的平台线路检测；超时记橙色，异常记红色。 */
    suspend fun probeProviderDetail(
        context: Context,
        plugin: JsPlugin,
        providerId: String,
        timeoutMs: Long = 12_000L,
    ): ProbeOutcome {
        val started = System.currentTimeMillis()
        return try {
            val ok = withTimeout(timeoutMs) { probeProvider(context, plugin, providerId) }
            val elapsed = System.currentTimeMillis() - started
            if (ok) ProbeOutcome.ok(elapsed) else ProbeOutcome.fail(elapsed)
        } catch (e: CancellationException) {
            // 外层协程取消时不要把「检测超时」写进状态。
            if (e is kotlinx.coroutines.TimeoutCancellationException) {
                ProbeOutcome.timeout(System.currentTimeMillis() - started)
            } else {
                throw e
            }
        } catch (e: Exception) {
            AppLogger.error(context.applicationContext, TAG, "检测线路失败：${plugin.name} / $providerId", e)
            ProbeOutcome.fail(System.currentTimeMillis() - started, e.message?.take(40) ?: "播放地址解析失败")
        }
    }

    suspend fun searchHotKeywords(context: Context, sourceId: String? = null): List<String> {
        val keywords = LinkedHashSet<String>()
        all(context).filter { it.enabled }.forEach { plugin ->
            val capability = discoveryFor(plugin) ?: return@forEach
            try {
                keywords += capability.hotKeywords(context, plugin, sourceId)
            } catch (e: Exception) {
                logPluginFailure(context, plugin.name, "获取热搜词失败", e)
            }
        }
        return keywords.take(20)
    }

    suspend fun searchPlaylists(
        context: Context,
        keyword: String,
        sourceId: String? = null,
        page: Int = 1,
        limit: Int = 30,
    ): Pair<List<PluginPlaylist>, Boolean> {
        if (keyword.isBlank()) return emptyList<PluginPlaylist>() to false
        val result = mutableListOf<PluginPlaylist>()
        var hasMore = false
        all(context).filter { it.enabled }.forEach { plugin ->
            val capability = discoveryFor(plugin) ?: return@forEach
            try {
                val (items, more) = capability.searchPlaylists(context, plugin, keyword, sourceId, page, limit)
                result += items
                if (more) hasMore = true
            } catch (e: Exception) {
                logPluginFailure(context, plugin.name, "搜索歌单失败", e)
            }
        }
        return result.distinctBy { listOf(it.pluginId, it.providerId, it.id) } to hasMore
    }

    suspend fun rankBoards(
        context: Context,
        sourceId: String? = null,
        onlyPluginId: String? = null,
    ): List<PluginRankBoard> {
        val result = mutableListOf<PluginRankBoard>()
        // 发现页：只取排序中第一个启用的音源；该音源关闭后自动用下一个启用的。
        val plugins = all(context).filter { it.enabled }
        val targets = if (onlyPluginId != null) plugins.filter { it.id == onlyPluginId } else plugins
        targets.forEach { plugin ->
            val capability = discoveryFor(plugin) ?: return@forEach
            try {
                result += capability.rankBoards(context, plugin, sourceId)
            } catch (e: Exception) {
                logPluginFailure(context, plugin.name, "获取排行榜失败", e)
            }
        }
        return result.distinctBy { listOf(it.pluginId, it.providerId, it.id) }.take(20)
    }

    /** 新协议榜单列表（charts.list），供 Apple Music 等 provider 使用。 */
    private suspend fun rankBoardsV3(plugin: JsPlugin, source: String): List<PluginRankBoard> {
        val items = V3ProviderRegistry.chartsList(plugin.id, source) ?: return emptyList()
        val result = mutableListOf<PluginRankBoard>()
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index) ?: continue
            val ref = item.optJSONObject("ref")
            val id = ref?.optString("id").orEmpty().ifBlank { continue }
            val chart = item.optJSONObject("chart")
            result += PluginRankBoard(
                id = id,
                name = item.optString("title").ifBlank { item.optString("name").ifBlank { id } },
                description = chart?.optString("updateFrequency").orEmpty()
                    .ifBlank { item.optString("subtitle") },
                artworkUrl = chart?.optString("artworkUrl").orEmpty()
                    .ifBlank { item.optString("coverUrl") }
                    .takeIf { it.isNotBlank() },
                providerId = source,
                pluginId = plugin.id,
            )
        }
        return result
    }

    suspend fun rankList(context: Context, pluginId: String, providerId: String, boardId: String): List<Song> {
        val plugin = all(context).firstOrNull { it.id == pluginId && it.enabled }
            ?: return emptyList()
        val capability = discoveryFor(plugin) ?: return emptyList()
        return try {
            capability.rankList(context, plugin, providerId, boardId)
        } catch (e: Exception) {
            logPluginFailure(context, plugin.name, "获取榜单歌曲失败", e)
            emptyList()
        }
    }

    private suspend fun rankListOnce(
        context: Context,
        plugin: JsPlugin,
        source: String,
        boardId: String,
    ): List<Song> {
        return try {
            val root = V3ActionRegistry.invoke(
                plugin.id,
                "rank.list",
                JSONObject()
                    .put("source", source)
                    .put("id", boardId)
                    .put("page", 1),
            ) ?: return emptyList()
            val trackPage = V3TrackPage.fromJson(root, source)
            val songs = V3SongMapper.map(plugin, trackPage)
            SongRegistry.registerAll(songs)
            songs
        } catch (e: Exception) {
            logPluginFailure(context, plugin.name, "获取榜单歌曲失败，source=$source", e)
            emptyList()
        }
    }

    suspend fun hotPlaylists(
        context: Context,
        sourceId: String? = null,
        onlyPluginId: String? = null,
    ): List<PluginPlaylist> {
        val result = mutableListOf<PluginPlaylist>()
        val plugins = all(context).filter { it.enabled }
        val targets = if (onlyPluginId != null) plugins.filter { it.id == onlyPluginId } else plugins
        targets.forEach { plugin ->
            val capability = discoveryFor(plugin) ?: return@forEach
            try {
                result += capability.hotPlaylists(context, plugin, sourceId)
            } catch (e: Exception) {
                logPluginFailure(context, plugin.name, "获取热门歌单失败", e)
            }
        }
        return result.distinctBy { listOf(it.pluginId, it.providerId, it.id) }.take(30)
    }

    private fun parsePlaylistItems(root: JSONObject, source: String, plugin: JsPlugin): List<PluginPlaylist> {
        val items = root.optJSONArray("items") ?: return emptyList()
        val result = mutableListOf<PluginPlaylist>()
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index) ?: continue
            val id = item.optJSONObject("ref")?.optString("id").orEmpty()
                .ifBlank { item.optString("id") }
                .ifBlank { continue }
            val playlist = item.optJSONObject("playlist")
            val cover = playlist?.optString("artworkUrl").orEmpty()
                .ifBlank { item.optString("coverUrl") }
            val count = playlist?.opt("trackCount")?.toString().orEmpty()
            val description = playlist?.optString("description").orEmpty()
            val extensions = item.optJSONObject("extensions")
            val origin = extensions?.optString("linglan.origin").orEmpty()
                .ifBlank { item.optString("origin") }
            val originName = extensions?.optString("linglan.originName").orEmpty()
            result += PluginPlaylist(
                id = id,
                title = item.optString("title").ifBlank { item.optString("name") },
                author = playlist?.optString("author").orEmpty()
                    .ifBlank { item.optString("subtitle") },
                description = description,
                originLabel = originName.ifBlank { origin },
                originId = origin,
                coverUrl = cover.takeIf { it.isNotBlank() },
                trackCount = count,
                providerId = source,
                pluginId = plugin.id,
            )
        }
        return result
    }

    suspend fun playlistCategories(context: Context, sourceId: String? = null): List<PlaylistCategory> {
        val result = linkedMapOf<String, PlaylistCategory>()
        all(context).filter { it.enabled }.forEach { plugin ->
            val capability = discoveryFor(plugin) ?: return@forEach
            try {
                capability.playlistCategories(context, plugin, sourceId)
                    .forEach { result.putIfAbsent(it.id, it) }
            } catch (e: Exception) {
                logPluginFailure(context, plugin.name, "获取歌单分类失败", e)
            }
        }
        val byName = linkedMapOf<String, PlaylistCategory>()
        result.values.forEach { byName.putIfAbsent(it.name, it) }
        return byName.values.take(30)
    }

    private fun collectCategories(
        array: JSONArray?,
        out: MutableMap<String, PlaylistCategory>,
        flattenGroups: Boolean = false,
        forceHot: Boolean = false,
    ) {
        if (array == null) return
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            if (flattenGroups && item.has("list")) {
                if (item.optString("name") == "平台") continue
                collectCategories(item.optJSONArray("list"), out)
                continue
            }
            val id = item.optString("id").ifBlank { item.optString("name") }
            val name = item.optString("name").ifBlank { id }
            if (id.isBlank()) continue
            out.putIfAbsent(
                id,
                PlaylistCategory(id, name, hot = forceHot || item.optBoolean("hot")),
            )
        }
    }

    suspend fun categoryPlaylists(
        context: Context,
        sourceId: String?,
        categoryId: String?,
        page: Int = 1,
    ): List<PluginPlaylist> {
        val result = mutableListOf<PluginPlaylist>()
        all(context).filter { it.enabled }.forEach { plugin ->
            val capability = discoveryFor(plugin) ?: return@forEach
            try {
                result += capability.categoryPlaylists(context, plugin, sourceId, categoryId, page)
            } catch (e: Exception) {
                logPluginFailure(context, plugin.name, "按分类获取歌单失败", e)
            }
        }
        return result.distinctBy { listOf(it.pluginId, it.providerId, it.id) }
    }

    suspend fun playlistDetail(
        context: Context,
        pluginId: String,
        providerId: String,
        playlistId: String,
        page: Int = 1,
    ): PlaylistDetail? {
        val plugin = all(context).firstOrNull { it.id == pluginId && it.enabled } ?: return null
        val capability = discoveryFor(plugin) ?: return null
        return try {
            capability.playlistDetail(context, plugin, providerId, playlistId, page)
        } catch (e: Exception) {
            logPluginFailure(context, plugin.name, "获取歌单详情失败", e)
            null
        }
    }

    private val lyricCache = ConcurrentHashMap<String, PluginLyrics>()
    private val lyricInflight = ConcurrentHashMap<String, Deferred<PluginLyrics?>>()

    // 下载弹窗音质大小补查：10 档逐个 resolve 需数秒，不能绑定弹窗的 Compose 协程，
    // 否则用户提前关闭弹窗触发 LeftCompositionCancellationException，已查到的大小全部作废。
    // 独立作用域补查 + 按歌曲缓存，首次打开等结果，再次打开秒显。
    private val qualitySizeCache = object : LinkedHashMap<String, Map<String, SongQuality>>() {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, Map<String, SongQuality>>?,
        ): Boolean = size > 128
    }
    private val qualitySizeInflight = ConcurrentHashMap<String, CompletableDeferred<Map<String, SongQuality>>>()

    private fun qualitySizeKey(song: Song): String = listOf(
        song.pluginId,
        song.providerId,
        song.resourceRef.ifBlank { song.uri },
    ).joinToString("|")

    fun cachedQualitySizes(song: Song): Map<String, SongQuality>? =
        synchronized(qualitySizeCache) { qualitySizeCache[qualitySizeKey(song)] }

    private fun lyricKey(song: Song): String = listOf(
        song.pluginId,
        song.providerId,
        song.resourceRef.ifBlank { song.uri },
        song.id.toString(),
    ).joinToString("|")

    fun cachedLyrics(song: Song): PluginLyrics? = lyricCache[lyricKey(song)]

    /** 归一化 MusicFree 歌词文本：对象 JSON → 纯 LRC，并把字面 \n 还原成真实换行。 */
    internal fun normalizeMusicFreeLrc(lrc: String): String = runCatching {
        val trimmed = lrc.trim()
        if (trimmed.startsWith("{")) {
            val obj = JSONObject(trimmed)
            val payload = listOf("rawLrc", "lrc", "lyric", "content", "data")
                .firstNotNullOfOrNull { key -> obj.optString(key).takeIf { it.isNotBlank() } }
                ?: trimmed
            payload.replace("\\n", "\n").replace("\\r", "")
        } else {
            trimmed.replace("\\n", "\n").replace("\\r", "")
        }
    }.getOrDefault(lrc)

    /**
     * 从 MusicFree 插件搜索结果的 musicItem 提取可用音质档位。
     * 各脚本 qualities 结构不一：值为空对象（酷我）、{hash,bitrate}（酷狗）、{size,bitrate}（网易/QQ），
     * 也有直接用 quality/qualities 数组的。统一取键名作为 value，size 作为大小；按常用顺序排列。
     */
    private fun musicFreeQualities(rawItem: String): List<SongQuality> {
        if (rawItem.isBlank()) return emptyList()
        val obj = runCatching { JSONObject(rawItem) }.getOrNull() ?: return emptyList()
        val rank = listOf("128k", "192k", "256k", "320k", "flac", "flac24bit", "hires", "atmos", "atmos_plus", "master")
        val found = linkedMapOf<String, SongQuality>()
        fun add(value: String, size: Long = 0L) {
            val v = value.trim()
            if (v.isBlank()) return
            val existing = found[v]
            if (existing == null || (size > 0L && existing.sizeBytes <= 0L)) {
                found[v] = SongQuality(value = v, sizeBytes = size)
            }
        }
        fun readInfo(info: Any?) {
            val size = when (info) {
                is JSONObject -> info.optLong("size", 0L)
                is Number -> info.toLong()
                else -> 0L
            }
            // 有些脚本在 info 里直接给 value/type 字段
            if (info is JSONObject) {
                val nested = info.optString("value", "").ifBlank { info.optString("type", "") }
                if (nested.isNotBlank()) add(nested, size)
            }
        }
        when (val q = obj.opt("qualities")) {
            is JSONObject -> q.keys().forEach { key ->
                add(key)
                readInfo(q.opt(key))
            }
            is org.json.JSONArray -> (0 until q.length()).forEach { i ->
                when (val item = q.opt(i)) {
                    is String -> add(item)
                    is JSONObject -> {
                        val v = item.optString("value", "").ifBlank { item.optString("id", "") }
                        add(v, item.optLong("size", 0L))
                    }
                }
            }
        }
        // 单个 quality 字段（部分脚本只给一个）
        obj.optString("quality").takeIf { it.isNotBlank() }?.let { add(it) }
        return found.values.sortedBy { rank.indexOf(it.value.lowercase()).let { i -> if (i < 0) rank.size else i } }
    }

    /** 简易 LRC 解析：支持 [mm:ss.xx] 与 [mm:ss:xx] 时间戳，供 MusicFree 歌词使用。 */
    private fun parseSimpleLrc(lrc: String): List<PluginLyricLine> {
        val normalized = normalizeMusicFreeLrc(lrc)
        val timeTag = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?\]""")
        val out = mutableListOf<PluginLyricLine>()
        normalized.lines().forEach { line ->
            val matches = timeTag.findAll(line).toList()
            if (matches.isEmpty()) return@forEach
            val text = line.substring(matches.last().range.last + 1).trim()
            matches.forEach { m ->
                val min = m.groupValues[1].toLongOrNull() ?: return@forEach
                val sec = m.groupValues[2].toLongOrNull() ?: return@forEach
                val fracRaw = m.groupValues[3]
                val ms = when {
                    fracRaw.isBlank() -> 0L
                    fracRaw.length == 1 -> fracRaw.toLongOrNull()?.times(100) ?: 0L
                    fracRaw.length == 2 -> fracRaw.toLongOrNull()?.times(10) ?: 0L
                    else -> fracRaw.take(3).toLongOrNull() ?: 0L
                }
                out += PluginLyricLine(timeMs = min * 60_000 + sec * 1_000 + ms, text = text)
            }
        }
        return out.sortedBy { it.timeMs }
    }

    private fun hasLyricPayload(json: JSONObject): Boolean =
        (json.optJSONArray("lines")?.length() ?: 0) > 0 ||
            json.optString("lrc").isNotBlank() ||
            json.optString("content").isNotBlank() ||
            json.optJSONObject("rawLyrics")?.optString("data").orEmpty().isNotBlank()

    /**
     * 插件是否显式声明自行提供额外逐字歌词。
     * 在 provider manifest 中加 capabilities: ["wordLyrics"] 即视为声明；
     * 未声明的 kw provider 一律使用宿主内置 newlyric.lrc 客户端。
     */
    private fun providerDeclaresWordLyrics(
        context: Context,
        plugin: JsPlugin,
        providerId: String,
    ): Boolean {
        val descriptor = pluginDescriptor(context, plugin) ?: return false
        return descriptor.providers
            .firstOrNull { it.id.equals(providerId, ignoreCase = true) }
            ?.capabilities
            ?.any { it.equals("wordLyrics", ignoreCase = true) || it.equals("lyrics.word", ignoreCase = true) }
            ?: false
    }

    suspend fun prefetchLyrics(
        context: Context,
        song: Song,
        expectedDurationMs: Long = 0L,
    ): PluginLyrics? {
        cachedLyrics(song)?.let { return it }
        val key = lyricKey(song)
        lyricInflight[key]?.let { return it.await() }
        val deferred = CompletableDeferred<PluginLyrics?>()
        if (lyricInflight.putIfAbsent(key, deferred) != null) return deferred.await()
        try {
            val result = lyrics(context, song, expectedDurationMs)
            deferred.complete(result)
            return result
        } finally {
            if (!deferred.isCompleted) deferred.complete(null)
            lyricInflight.remove(key, deferred)
        }
    }

    // 下载弹窗按需补查音质大小：榜单/歌单/历史歌曲可能只有档位名没有 sizeBytes。
    // 档位数据由插件自己提供，具体协议差异（V3 action / MusicFree musicItem）关在能力适配器内部。
    suspend fun qualitySizesForSong(context: Context, song: Song): Map<String, SongQuality> {
        if (song.sourceType != SongSource.PLUGIN || song.pluginId.isBlank()) return emptyMap()
        val plugin = all(context).firstOrNull { it.id == song.pluginId && it.enabled }
            ?: return emptyMap()
        val key = qualitySizeKey(song)
        cachedQualitySizes(song)?.let { return it }
        val deferred = qualitySizeInflight.getOrPut(key) {
            CompletableDeferred<Map<String, SongQuality>>().also { pending ->
                // 脱离弹窗的 Compose 协程作用域：关闭弹窗不会取消补查，结果写入缓存供下次打开直接使用。
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    val result = runCatching {
                        discoveryFor(plugin)?.qualitySizes(context.applicationContext, plugin, song)
                            ?: emptyMap()
                    }.getOrDefault(emptyMap())
                    if (result.isNotEmpty()) {
                        synchronized(qualitySizeCache) { qualitySizeCache[key] = result }
                    }
                    pending.complete(result)
                    qualitySizeInflight.remove(key, pending)
                }
            }
        }
        val result = deferred.await()
        AppLogger.info(
            "QualitySizeProbe",
            "qualitySizesForSong song=${song.title} provider=${song.providerId} result=${result.map { "${it.key}=${it.value.sizeBytes}" }}",
        )
        return result
    }

    /**
     * 歌词能力契约：插件只负责产出歌词数据，运行时差异（V3 action / MusicFree WebView CommonJS）
     * 全部关在适配器内部，Repository 主流程与 UI 不再判断插件类型。
     */
    private interface LyricCapability {
        suspend fun fetch(context: Context, plugin: JsPlugin, song: Song): PluginLyrics?
    }

    /** V3 适配器：action 协议 + provider 新协议 + 酷我内置逐字 + 平台原文解码。 */
    private val v3Lyrics = object : LyricCapability {
        override suspend fun fetch(context: Context, plugin: JsPlugin, song: Song): PluginLyrics? {
        try {
            val baseRef = V3ResourceRef.fromJson(song.resourceRef, song.providerId)
            // 酷我逐字歌词下沉到宿主：所有 kw 歌曲默认直连 newlyric.lrc，
            // 插件不参与；只有插件在 manifest 声明 wordLyrics 能力时才优先走插件。
            if (song.providerId.equals("kw", ignoreCase = true) &&
                !providerDeclaresWordLyrics(context, plugin, song.providerId)
            ) {
                val ridFromData = runCatching { JSONObject(baseRef.data).optString("rid") }
                    .getOrDefault("")
                val builtinLines = KuwoLyricsClient.fetchLines(context, ridFromData.ifBlank { baseRef.id })
                    .map { PluginLyricLine(it.timeMs, it.text, it.translation, it.words) }
                if (builtinLines.isNotEmpty()) {
                    AppLogger.debug(
                        context,
                        TAG,
                        "酷我内置逐字歌词 rid=$ridFromData lines=${builtinLines.size}",
                    )
                    val result = PluginLyrics(
                        title = song.title,
                        artist = song.artist,
                        lines = builtinLines,
                        lrcText = buildLrcText(builtinLines),
                        wordText = buildWordText(builtinLines),
                    )
                    lyricCache[lyricKey(song)] = result
                    return result
                }
                AppLogger.warn(context, TAG, "酷我内置逐字歌词不可用，回退插件: ${song.title}")
            }
            if (V3SandboxManager.get(plugin.id) == null) activateV3(context, plugin)
            // 通用兼容：把标题/歌手补进 ref.data，让所有 V3 插件的 tracks.lyrics
            // 都能在 rid 不通用时按歌名匹配歌词（插件可能未把这些信息写进 ref）
            val dataObj = runCatching { JSONObject(baseRef.data) }.getOrDefault(JSONObject())
            if (dataObj.optString("title").isBlank() && song.title.isNotBlank()) dataObj.put("title", song.title)
            if (dataObj.optString("artist").isBlank() && song.artist.isNotBlank()) dataObj.put("artist", song.artist)
            if (dataObj.optString("name").isBlank() && song.title.isNotBlank()) dataObj.put("name", song.title)
            if (dataObj.optString("singer").isBlank() && song.artist.isNotBlank()) dataObj.put("singer", song.artist)
            val ref = baseRef.copy(
                pluginId = song.pluginId,
                providerId = song.providerId,
                data = dataObj.toString(),
            )
            val providerLyrics = runCatching { V3ProviderRegistry.lyrics(plugin.id, song.providerId, ref) }
                .getOrNull()
            if (providerLyrics != null) {
                val keys = mutableListOf<String>()
                val keyIterator = providerLyrics.keys()
                while (keyIterator.hasNext()) keys += keyIterator.next()
                AppLogger.debug(
                    context,
                    TAG,
                    "provider 歌词返回 provider=${song.providerId} keys=${keys.joinToString()} " +
                        "lines=${providerLyrics.optJSONArray("lines")?.length() ?: 0}",
                )
            }
            val root = providerLyrics
                ?.takeIf(::hasLyricPayload)
                ?: run {
                    // Apple Music 等新协议 provider 不实现旧 lyrics.get action，
                    // 继续回退只会得到「未知平台：am」并触发 PlaylistSheet 反复重试。
                    if (V3ProviderRegistry.isNewProtocolProvider(song.providerId)) {
                        AppLogger.warn(context, TAG, "新协议 provider 无歌词，不回退旧 action：${song.providerId}")
                        return null
                    }
                    if ("lyrics.get" !in V3RuntimeState.actions(plugin.id)) return null
                    val refId = runCatching { JSONObject(song.resourceRef).optString("id") }
                        .getOrNull()
                        .orEmpty()
                        .ifBlank { song.id.toString() }
                    val input = JSONObject()
                        .put("source", song.providerId)
                        .put("id", refId)
                        .put("name", song.title)
                        .put("singer", song.artist)
                    V3ActionRegistry.invoke(plugin.id, "lyrics.get", input)
                } ?: return null
            val offsetMs = root.optLong("offsetMs", 0L)
            // 平台原始歌词优先：插件回传 rawLyrics{platform,format,data} 时，
            // 由 App 通用解码器（PlatformLyricsDecoder）按平台解密出精确逐字。
            // 任何插件只要报同一平台即可复用；解码失败则回退到下面的 lines/lrc 路径。
            val decodedLines = root.optJSONObject("rawLyrics")?.let { raw ->
                val platform = raw.optString("platform").ifBlank { song.providerId }
                val format = raw.optString("format")
                val data = raw.optString("data")
                AppLogger.debug(context, TAG, "平台歌词解码: platform=$platform format=$format dataLen=${data.length}")
                PlatformLyricsDecoder.decode(platform, format, data)
                    .map { PluginLyricLine(it.timeMs, it.text, it.translation, it.words) }
            }?.takeIf { it.isNotEmpty() }.orEmpty()

            // 先解析插件自带的逐行歌词，用于兜底与"残缺解码"保护。
            val array = root.optJSONArray("lines")
            val lrcLines: List<PluginLyricLine> = if (array != null && array.length() > 0) {
                val parsed = mutableListOf<PluginLyricLine>()
                for (index in 0 until array.length()) {
                    val line = array.optJSONObject(index) ?: continue
                    val text = line.optString("text").ifBlank { line.optString("content") }
                    if (text.isBlank()) continue
                    val translation = line.optString("translation").ifBlank {
                        line.optJSONArray("translations")
                            ?.optJSONObject(0)
                            ?.optString("text")
                            .orEmpty()
                    }
                    val startTimeMs = line.optLong("startTimeMs", -1L)
                    val timeMs = if (startTimeMs >= 0) startTimeMs + offsetMs else -1L
                    val words = mutableListOf<LyricWord>()
                    val wordsArray = line.optJSONArray("words")
                    if (wordsArray != null) {
                        for (w in 0 until wordsArray.length()) {
                            val wordObj = wordsArray.optJSONObject(w) ?: continue
                            val wordText = wordObj.optString("text")
                            if (wordText.isEmpty()) continue
                            words += LyricWord(
                                text = wordText,
                                startTimeMs = wordObj.optLong("startTimeMs", -1L) + offsetMs,
                                endTimeMs = wordObj.optLong("endTimeMs", -1L) + offsetMs,
                            )
                        }
                    }
                    parsed += PluginLyricLine(timeMs, text, translation, words)
                }
                parsed
            } else {
                val rawLrc = root.optString("lrc").ifBlank { root.optString("content") }
                val plainText = root.optString("plainText").ifBlank { root.optString("content") }
                val rawContent = rawLrc.ifBlank { plainText }
                if (rawContent.isNotBlank()) {
                    // Detect XML-wrapped QRC, plain KRC, or LRC
                    val qrcContent = extractQrcContent(rawContent)
                    val parsedLines = when {
                        qrcContent != null -> LyricsParser.parseKrc(qrcContent).map { PluginLyricLine(it.timeMs, it.text, words = it.words) }
                        isKrcText(rawContent) -> LyricsParser.parseKrc(rawContent).map { PluginLyricLine(it.timeMs, it.text, words = it.words) }
                        else -> LyricsParser.parse(rawContent).map { PluginLyricLine(it.timeMs, it.text, words = it.words) }
                    }
                    if (parsedLines.isNotEmpty()) parsedLines
                    else if (plainText.isNotBlank()) {
                        plainText.lineSequence()
                            .map { it.trim() }
                            .filter { it.isNotBlank() }
                            .map { PluginLyricLine(-1L, it) }
                            .toList()
                    } else emptyList()
                } else {
                    emptyList()
                }
            }
            // 残缺解码保护：KRC 原文可能只含几行（插件选错歌词候选），
            // 解码结果若远少于插件自带 LRC，宁可回退到完整的逐行歌词，
            // 避免"6 行残缺逐字"覆盖"72 行完整歌词"。
            val lines = if (decodedLines.isNotEmpty() &&
                (lrcLines.isEmpty() || decodedLines.size * 5 >= lrcLines.size * 3)
            ) {
                decodedLines
            } else {
                lrcLines
            }
            if (lines.isEmpty()) return null
            val rawLrcText = root.optString("lrc").ifBlank { root.optString("content") }
            val rawQrcText = root.optString("qrc").ifBlank { root.optString("plainText") }
            val lrcPreview = if (rawLrcText.isNotBlank()) rawLrcText else buildLrcText(lines)
            val wordPreview = if (rawQrcText.isNotBlank()) rawQrcText else buildWordText(lines)
            val result = PluginLyrics(song.title, song.artist, lines, lrcPreview, wordPreview)
            lyricCache[lyricKey(song)] = result
            return result
        } catch (e: Exception) {
            if (isCompositionScopeException(e)) {
                AppLogger.debug(context, TAG, "插件 ${plugin.name} 歌词请求随界面销毁而取消，已忽略")
            } else {
                AppLogger.error(context, TAG, "插件 ${plugin.name} 获取歌词失败", e)
            }
            return null
        }
        }
    }

    /** MusicFree 适配器：CommonJS getLyric + WebView 运行时，聚合插件按 mf_N 选成员脚本。 */
    private val musicFreeLyrics = object : LyricCapability {
        override suspend fun fetch(context: Context, plugin: JsPlugin, song: Song): PluginLyrics? {
            try {
                val ref = V3ResourceRef.fromJson(song.resourceRef, song.providerId)
                val rawItem = ref.data.ifBlank { return null }
                val code = if (plugin.isAggregateMusicFree) {
                    val memberIndex = aggregateMemberIndex(plugin, song.providerId) ?: return null
                    aggregateMemberCode(context, plugin, memberIndex)
                } else {
                    withContext(Dispatchers.IO) {
                        File(pluginsDir(context), plugin.fileName).readText(Charsets.UTF_8)
                    }
                }
                val lrc = JsPluginRuntime.musicFreeLyric(context.applicationContext, code, rawItem)
                if (lrc.isBlank()) return null
                val lines = parseSimpleLrc(lrc)
                val result = PluginLyrics(song.title, song.artist, lines, lrcText = normalizeMusicFreeLrc(lrc))
                lyricCache[lyricKey(song)] = result
                return result
            } catch (e: Exception) {
                AppLogger.error(context.applicationContext, TAG, "MusicFree 歌词解析失败", e)
                return null
            }
        }
    }

    /**
     * 从歌曲 resourceRef 提取自带的酷我 rid（MUSICRID 去前缀）。
     * 兼容两种结构：V3 的 data.rid / data.id，MusicFree 的顶层 id + data.id。
     * 非酷我歌曲也会返回其平台 id，但 fetchLinesByRid 的相似度校验会拦下不匹配结果。
     */
    private fun songOwnKuwoRid(song: Song): String {
        val ref = V3ResourceRef.fromJson(song.resourceRef, song.providerId)
        val data = runCatching { JSONObject(ref.data) }.getOrDefault(JSONObject())
        return listOf(
            data.optString("rid"),
            data.optString("musicrid"),
            data.optString("MUSICRID"),
            data.optString("id"),
            ref.id,
        ).firstOrNull { it.isNotBlank() }
            .orEmpty()
            .removePrefix("MUSIC_")
    }

    /** 统一入口：插件类型 → 歌词能力适配器，Repository 主流程不再判断类型。 */
    private fun lyricCapabilityFor(plugin: JsPlugin): LyricCapability? = when {
        plugin.isV3 -> v3Lyrics
        plugin.sourceType == PluginSourceType.MUSICFREE -> musicFreeLyrics
        else -> null
    }

    /** 从歌曲 resourceRef 提取 QQ 音乐数字 songid 与字母 songmid。 */
    private fun songOwnQqIds(song: Song): Pair<String?, String?> {
        val ref = V3ResourceRef.fromJson(song.resourceRef, song.providerId)
        val data = runCatching { JSONObject(ref.data) }.getOrDefault(JSONObject())
        val songId = listOf(
            data.optString("songId"),
            data.optString("songid"),
            data.optString("id"),
            ref.id,
        ).firstOrNull { it.toLongOrNull()?.let { v -> v > 0L } == true }
        val songMid = listOf(
            data.optString("songmid"),
            data.optString("songMid"),
            data.optString("mid"),
            ref.id,
        ).firstOrNull { value -> value.isNotBlank() && value.any { it.isLetter() } }
        return songId to songMid
    }

    /** 从歌曲 resourceRef 提取网易云数字 id（rid），用于直取官方 YRC 逐字原文。 */
    private fun songOwnNeteaseRid(song: Song): String {
        val ref = V3ResourceRef.fromJson(song.resourceRef, song.providerId)
        val data = runCatching { JSONObject(ref.data) }.getOrDefault(JSONObject())
        return listOf(
            data.optString("rid"),
            data.optString("id"),
            data.optString("songid"),
            ref.id,
        ).firstOrNull { it.isNotBlank() && it.all(Char::isDigit) }.orEmpty()
    }

    suspend fun lyrics(
        context: Context,
        song: Song,
        expectedDurationMs: Long = 0L,
    ): PluginLyrics? {
        cachedLyrics(song)?.let { return it }
        val plugin = all(context).firstOrNull { it.id == song.pluginId && it.enabled }
            ?: return null
        val capability = lyricCapabilityFor(plugin) ?: return null
        var result = capability.fetch(context, plugin, song) ?: return null
        val durationMs = expectedDurationMs.takeIf { it > 0L } ?: song.durationMs
        // 通用逐字回退：插件歌词没有逐字数据时，先取同平台官方逐字，再补跨平台逐字。
        // 插件已提供逐字（words 非空）则完全用插件的，不覆盖。
        if (result.lines.none { it.words.isNotEmpty() }) {
            val reference = result.lines.map { it.text }
            val isNetease = song.providerId.equals("wy", ignoreCase = true) ||
                song.providerId.equals("netease", ignoreCase = true)
            var wordLines: List<LyricLine> = emptyList()
            // 网易云优先官方 YRC：rid 精确对应当前播放版本，从源头避免跨平台搜索错配。
            if (isNetease) {
                wordLines = NeteaseYrcClient.fetchLinesByRid(
                    context.applicationContext,
                    songOwnNeteaseRid(song),
                    reference,
                    durationMs,
                )
            }
            // QQ 音乐优先官方 QRC 逐字：数字 songid 或 songmid 直取，缺失时搜索校验。
            if (wordLines.isEmpty()) {
                val isQq = song.providerId.equals("tx", ignoreCase = true) ||
                    song.providerId.equals("qq", ignoreCase = true)
                if (isQq) {
                    val (qqSongId, qqSongMid) = songOwnQqIds(song)
                    wordLines = QqQrcClient.fetchLinesByRid(
                        context.applicationContext,
                        qqSongId,
                        qqSongMid,
                        reference,
                        durationMs,
                    )
                    if (wordLines.isEmpty()) {
                        wordLines = QqQrcClient.searchWordLyrics(
                            context.applicationContext, song.title, song.artist, reference, durationMs,
                        )
                    }
                }
            }
            // 优先用歌曲自带 rid 直连：MusicFree 酷我歌曲的 resourceRef.id 就是 MUSICRID 去前缀，
            // V3 酷我歌曲也来自同一 rid 体系。按歌名+歌手搜索常因版本差异搜错（DJ/小品/伴奏），
            // 自带 rid 精确指向用户正在播放的这一版，命中率远高于搜索。
            if (wordLines.isEmpty()) {
                val ownRid = songOwnKuwoRid(song)
                wordLines = KuwoLyricsClient.fetchLinesByRid(
                    context.applicationContext, ownRid, reference, durationMs,
                )
            }
            if (wordLines.isEmpty()) {
                wordLines = KuwoLyricsClient.searchWordLyrics(
                    context.applicationContext, song.title, song.artist, reference, durationMs,
                )
            }
            if (wordLines.isNotEmpty()) {
                val pluginLines = wordLines.map { PluginLyricLine(it.timeMs, it.text, it.translation, it.words) }
                result = result.copy(lines = pluginLines, wordText = buildWordText(pluginLines))
            }
        }
        lyricCache[lyricKey(song)] = result
        return result
    }

    suspend fun comments(
        context: Context,
        song: Song,
        page: Int = 1,
        hot: Boolean = false,
    ): PluginComments? {
        val plugin = all(context).firstOrNull { it.id == song.pluginId && it.enabled && it.isV3 }
            ?: return null
        try {
            if (V3SandboxManager.get(plugin.id) == null) activateV3(context, plugin)
            val actions = V3RuntimeState.actions(plugin.id)
            if ("comments.get" !in actions) return null
            val refJson = runCatching { JSONObject(song.resourceRef) }.getOrNull() ?: JSONObject()
            val refId = refJson.optString("id").ifBlank { song.id.toString() }
            val refData = runCatching { refJson.optJSONObject("data") }.getOrNull()
            val innerSong = refData?.optJSONObject("song") ?: refData
            val pluginResource = JSONObject(refJson.toString()).apply {
                put("pluginId", plugin.id)
                put("providerId", song.providerId)
                if (innerSong != null) {
                    put("data", JSONObject().put("song", innerSong))
                }
            }
            val songInput = JSONObject()
                .put("source", song.providerId)
                .put("name", song.title)
                .put("singer", song.artist)
                .put("songmid", refId)
                .put("pluginResource", pluginResource)
            val baseInput = JSONObject()
                .put("source", song.providerId)
                .put("id", refId)
                .put("name", song.title)
                .put("singer", song.artist)
                .put("song", songInput)

            if (hot && "comments.hot" in actions) {
                val hotInput = JSONObject(baseInput.toString()).put("page", 1).put("limit", 100)
                val hotResult = runCatching {
                    parseComments(V3ActionRegistry.invoke(plugin.id, "comments.hot", hotInput), 1)
                }.getOrNull()
                if (hotResult != null && hotResult.list.isNotEmpty()) {
                    AppLogger.info(context, TAG, "热门评论获取成功：${hotResult.list.size} 条")
                    return hotResult
                }
                AppLogger.warn(context, TAG, "热门评论接口失败，回退到最新评论按点赞排序")
            }

            val input = JSONObject(baseInput.toString()).put("page", page)
            val result = parseComments(V3ActionRegistry.invoke(plugin.id, "comments.get", input), page)
                ?: return null
            if (hot) {
                return result.copy(list = result.list.sortedByDescending { it.likedCount })
            }
            return result
        } catch (e: Exception) {
            logPluginFailure(context, plugin.name, "评论", e)
            return null
        }
    }

    private fun parseComments(root: JSONObject?, page: Int): PluginComments? {
        if (root == null) return null
        val array = root.optJSONArray("comments")
            ?: root.optJSONArray("list")
            ?: return null
        val comments = mutableListOf<PluginComment>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            comments += parseComment(item)
        }
        return PluginComments(
            list = comments,
            total = root.optInt("total", comments.size),
            page = root.optInt("page", page),
            maxPage = root.optInt("maxPage", 1).coerceAtLeast(1),
        )
    }

    private fun parseComment(item: JSONObject): PluginComment {
        val replies = item.optJSONArray("reply")
        val replyList = if (replies != null) {
            (0 until replies.length()).mapNotNull { index ->
                replies.optJSONObject(index)?.let(::parseComment)
            }
        } else emptyList()
        return PluginComment(
            id = item.optString("id"),
            text = item.optString("text"),
            userName = item.optString("userName").ifBlank { item.optString("nickname") },
            avatar = item.optString("avatar").ifBlank { item.optString("avatarUrl") },
            likedCount = item.optInt("likedCount", 0),
            timeStr = item.optString("timeStr"),
            location = item.optString("location"),
            reply = replyList,
        )
    }

    private fun isCompositionScopeException(error: Throwable): Boolean {
        val name = error.javaClass.name
        return name.contains("ForgottenCoroutineScopeException") ||
            name.contains("LeftCompositionCancellationException")
    }

    private fun logPluginFailure(
        context: Context,
        pluginName: String,
        action: String,
        error: Exception,
    ) {
        if (isCompositionScopeException(error)) {
            AppLogger.debug(context, TAG, "插件 $pluginName $action 随界面销毁而取消，已忽略")
        } else {
            AppLogger.error(context, TAG, "插件 $pluginName $action", error)
        }
    }

    suspend fun v3Resolve(
        context: Context,
        plugin: JsPlugin,
        providerId: String,
        ref: V3ResourceRef,
        quality: String? = null,
    ): V3ResolvedMedia {
        if (!plugin.enabled) {
            return V3ResolvedMedia(ok = false, failure = V3PlaybackFailure(code = "PLUGIN_DISABLED", message = "插件已停用"))
        }
        // MusicFree 插件（非 V3）：播放地址由插件的 getMediaSource(musicItem, quality) 动态给出。
        // musicItem 原始 JSON 存在 song.resourceRef —— 但 v3Resolve 收到的是 ref，
        // 这里通过 ref.data 传递（搜索时把 rawItem 写进 resourceRef）。
        if (!plugin.isV3 && plugin.sourceType == PluginSourceType.MUSICFREE) {
            val rawItem = ref.data.ifBlank { ref.id }
            if (rawItem.isBlank()) {
                return V3ResolvedMedia(ok = false, failure = V3PlaybackFailure(code = "NO_MUSIC_ITEM", message = "缺少歌曲信息，请重新搜索"))
            }
            return try {
                // 聚合插件：按 providerId（mf_N）选对应成员的脚本，否则用单插件主文件。
                val code = if (plugin.isAggregateMusicFree) {
                    val memberIndex = aggregateMemberIndex(plugin, providerId)
                        ?: return V3ResolvedMedia(
                            ok = false,
                            failure = V3PlaybackFailure(code = "MF_MEMBER_NOT_FOUND", message = "未找到对应平台的音源脚本"),
                        )
                    aggregateMemberCode(context, plugin, memberIndex)
                } else {
                    withContext(Dispatchers.IO) {
                        File(pluginsDir(context), plugin.fileName).readText(Charsets.UTF_8)
                    }
                }
                val result = JsPluginRuntime.musicFreeMediaSource(
                    context.applicationContext, code, rawItem, quality ?: "128k"
                )
                val url = result.optString("url").ifBlank {
                    result.optString("src")
                }
                if (url.isBlank()) {
                    V3ResolvedMedia(ok = false, failure = V3PlaybackFailure(code = "NO_URL", message = "插件未返回播放地址"))
                } else {
                    val headers = mutableMapOf<String, String>()
                    result.optJSONObject("headers")?.let { h ->
                        h.keys().forEach { key -> headers[key] = h.optString(key) }
                    }
                    V3ResolvedMedia(ok = true, url = url, requestHeaders = headers)
                }
            } catch (e: Exception) {
                AppLogger.error(context.applicationContext, TAG, "MusicFree 播放地址解析失败", e)
                V3ResolvedMedia(ok = false, failure = V3PlaybackFailure(code = "MF_RESOLVE_ERROR", message = e.message ?: "解析失败"))
            }
        }
        if (V3SandboxManager.get(plugin.id) == null) activateV3(context, plugin)
        return V3ProviderRegistry.resolve(plugin.id, providerId, ref, quality)
    }

    /** MusicFree 成员：聚合插件按 mf_N 拆开，单插件视作 mf_0（榜单/热搜词共用）。 */
    private data class MusicFreeMember(
        val plugin: JsPlugin,
        val providerId: String,
        val label: String,
        val code: String,
    )

    private suspend fun musicFreeMembers(
        context: Context,
        sourceId: String? = null,
    ): List<MusicFreeMember> {
        val out = mutableListOf<MusicFreeMember>()
        all(context).filter {
            it.enabled && !it.isV3 && it.sourceType == PluginSourceType.MUSICFREE
        }.forEach { plugin ->
            val indices = if (plugin.isAggregateMusicFree) {
                plugin.aggregateMembers.indices.toList()
            } else {
                listOf(0)
            }
            indices.forEach { idx ->
                val providerId = if (plugin.isAggregateMusicFree) {
                    aggregateProviderId(plugin, idx)
                } else {
                    "mf_0"
                }
                if (!sourceId.isNullOrBlank() && sourceId != providerId) return@forEach
                val label = plugin.sourceLabels.getOrNull(idx)
                    ?: plugin.sources.getOrNull(idx).orEmpty().ifBlank { plugin.name }
                val code = if (plugin.isAggregateMusicFree) {
                    aggregateMemberCode(context, plugin, idx)
                } else {
                    withContext(Dispatchers.IO) {
                        File(pluginsDir(context), plugin.fileName).readText(Charsets.UTF_8)
                    }
                }
                out += MusicFreeMember(plugin, providerId, label, code)
            }
        }
        return out
    }

    /** 聚合插件某成员对应的 providerId，与导入时 sources 的下标一致。 */
    private fun aggregateProviderId(plugin: JsPlugin, memberIndex: Int): String = "mf_$memberIndex"

    /** 从 providerId（mf_N）反解成员下标，越界返回 null。 */
    private fun aggregateMemberIndex(plugin: JsPlugin, providerId: String): Int? {
        val index = providerId.removePrefix("mf_").toIntOrNull() ?: return null
        return index.takeIf { it in plugin.aggregateMembers.indices }
    }

    /** 读取聚合插件某成员的脚本源码。 */
    private suspend fun aggregateMemberCode(context: Context, plugin: JsPlugin, memberIndex: Int): String =
        withContext(Dispatchers.IO) {
            File(pluginsDir(context), plugin.aggregateMembers[memberIndex]).readText(Charsets.UTF_8)
        }

    /**
     * 聚合插件搜索：并发遍历所有平台成员，各自跑 MusicFree search，结果合并去重。
     * @param providerFilter 为空表示全部平台；非空时只搜索下标落在集合内的成员。
     */
    private suspend fun musicFreeAggregateSearch(
        context: Context,
        plugin: JsPlugin,
        keyword: String,
        providerFilter: Set<String>,
    ): List<Song> = coroutineScope {
        plugin.aggregateMembers.indices.mapNotNull { memberIndex ->
            val providerId = aggregateProviderId(plugin, memberIndex)
            if (providerFilter.isNotEmpty() && providerId !in providerFilter) return@mapNotNull null
            memberIndex to providerId
        }.map { (memberIndex, providerId) ->
            async {
                val label = plugin.sourceLabels.getOrNull(memberIndex)
                    ?: plugin.sources.getOrNull(memberIndex).orEmpty().ifBlank { providerId }
                try {
                    val code = aggregateMemberCode(context, plugin, memberIndex)
                    val tracks = JsPluginRuntime.musicFreeSearch(context.applicationContext, code, keyword)
                    tracks.mapNotNull { track ->
                        val key = "${plugin.id}::$providerId::${track.id}"
                        Song(
                            id = -stableHash(key),
                            title = track.name,
                            artist = track.artist,
                            album = label,
                            albumId = 0L,
                            durationMs = 0L,
                            // uri 唯一化，避免 distinctBy{uri} 折叠；实际播放走 ceru-v3://queue/<id>。
                            uri = "ceru-v3://mf/${-stableHash(key)}",
                            filePath = "",
                            dateAdded = System.currentTimeMillis(),
                            coverUrl = track.cover,
                            sourceType = SongSource.PLUGIN,
                            pluginId = plugin.id,
                            providerId = providerId,
                            resourceRef = org.json.JSONObject().apply {
                                put("id", track.id)
                                put("data", runCatching { org.json.JSONObject(track.rawItem) }
                                    .getOrDefault(org.json.JSONObject()))
                            }.toString(),
                            availableQualities = musicFreeQualities(track.rawItem),
                        )
                    }
                } catch (e: Exception) {
                    logPluginFailure(context, "$label($providerId)", "聚合搜索失败", e)
                    emptyList()
                }
            }
        }.awaitAll().flatten()
            .distinctBy { it.uri }
    }

    suspend fun search(
        context: Context,
        keyword: String,
        providerIds: List<String> = emptyList(),
        maxPages: Int? = null,
    ): List<Song> {
        if (keyword.isBlank()) return emptyList()
        val providerFilter = providerIds.toSet()
        val enabled = all(context).filter { it.enabled }
        // 缓存键含关键词、平台集合、启用插件的版本——任一变化自动失效（对齐 buildSearchCacheKey）。
        val cacheKey = buildString {
            append(keyword.trim().lowercase())
            append("|")
            providerFilter.sorted().forEach { append(it).append(',') }
            append("|")
            enabled.forEach { append(it.id).append(':').append(it.version).append(',') }
        }
        val cached = searchCache[cacheKey]
        if (cached != null && System.currentTimeMillis() - cached.at < SEARCH_CACHE_TTL_MS) {
            AppLogger.debug(context, TAG, "搜索缓存命中 key=$cacheKey songs=${cached.songs.size}")
            return cached.songs
        }
        val tStart = System.currentTimeMillis()
        val result = mutableListOf<Song>()
        enabled.forEach { plugin ->
            try {
                if (plugin.isV3) {
                    val targets = if (providerFilter.isEmpty()) {
                        emptyList()
                    } else {
                        val available = V3ProviderRegistry.registeredProviders(plugin.id)
                            .ifEmpty { plugin.sources.toSet() }
                        available.filter {
                            it in providerFilter && SourceProviderStore.isProviderEnabled(context, plugin.id, it)
                        }.toList()
                    }
                    if (providerFilter.isNotEmpty() && targets.isEmpty()) return@forEach
                    v3Search(context, plugin, keyword, targets, maxPages).forEach { (providerId, page) ->
                        if (providerFilter.isNotEmpty() && providerId !in providerFilter) return@forEach
                        val songs = V3SongMapper.map(plugin, page)
                        SongRegistry.registerAll(songs)
                        result += songs
                    }
                } else if (plugin.isAggregateMusicFree) {
                    // 聚合插件：并发搜索所有平台成员，按成员下标过滤平台。
                    val songs = musicFreeAggregateSearch(context, plugin, keyword, providerFilter)
                    SongRegistry.registerAll(songs)
                    result += songs
                } else {
                    if (providerFilter.isNotEmpty()) return@forEach
                    val code = withContext(Dispatchers.IO) {
                        File(pluginsDir(context), plugin.fileName).readText(Charsets.UTF_8)
                    }
                    if (plugin.sourceType == PluginSourceType.MUSICFREE) {
                        // MusicFree：搜索结果无直链，保存 musicItem 原始 JSON，播放时按需 getMediaSource。
                        val tracks = JsPluginRuntime.musicFreeSearch(context.applicationContext, code, keyword)
                        tracks.forEach { track ->
                            val key = "${plugin.id}::${track.id}"
                            result += Song(
                                id = -stableHash(key),
                                title = track.name,
                                artist = track.artist,
                                album = plugin.name,
                                albumId = 0L,
                                durationMs = 0L,
                                // uri 必须唯一，否则末尾 distinctBy{uri} 会把所有结果压成一首。
                                uri = "ceru-v3://mf/${-stableHash(key)}",
                                filePath = "",
                                dateAdded = System.currentTimeMillis(),
                                coverUrl = track.cover,
                                sourceType = SongSource.PLUGIN,
                                pluginId = plugin.id,
                                // 与配置页单插件 MusicFree 的 providerId 一致（mf_0），
                                // 否则 SourceQualityStore 对空 providerId 拦截，配置音质存不进去。
                                providerId = "mf_0",
                                // 包成 V3ResourceRef 可识别的 data 字段，v3Resolve 的 MusicFree 分支从这里取 musicItem。
                                resourceRef = org.json.JSONObject().apply {
                                    put("id", track.id)
                                    put("data", runCatching { org.json.JSONObject(track.rawItem) }.getOrDefault(org.json.JSONObject()))
                                }.toString(),
                                availableQualities = musicFreeQualities(track.rawItem),
                            )
                        }
                    } else {
                        val tracks = JsPluginRuntime.search(context.applicationContext, code, keyword)
                        tracks.forEach { track ->
                            val key = "${plugin.id}::${track.id}"
                            result += Song(
                                id = -stableHash(key),
                                title = track.name,
                                artist = track.artist,
                                album = plugin.name,
                                albumId = 0L,
                                durationMs = 0L,
                                uri = track.url,
                                filePath = "",
                                dateAdded = System.currentTimeMillis(),
                                coverUrl = track.cover,
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                logPluginFailure(context, plugin.name, "搜索失败", e)
            }
        }
        val final = result.distinctBy { it.uri }
        val cost = System.currentTimeMillis() - tStart
        AppLogger.info(context, TAG, "搜索完成 key=$cacheKey cost=${cost}ms songs=${final.size}")
        // 只缓存非空结果，且限制缓存总量，避免无界增长。
        if (final.isNotEmpty()) {
            if (searchCache.size > 200) searchCache.clear()
            searchCache[cacheKey] = SearchCacheEntry(final, System.currentTimeMillis())
        }
        return final
    }

    /** 逐页搜索结果：本页歌曲 + 各线路下一页游标（null 表示该线路已到底）。 */
    data class SearchPageResult(
        val songs: List<Song>,
        val cursors: Map<String, String?>,
        val hasMore: Boolean,
    )

    /**
     * 聚合搜索逐页加载：每次只让各平台拉取一页，游标由调用方保存，
     * 上拉到底时带上上一页游标再拉下一页，直到达到「各线路最多加载页数」或所有线路到底。
     * 不走 searchCache（分页游标不同，缓存键会失效）。
     */
    suspend fun searchPage(
        context: Context,
        keyword: String,
        providerIds: List<String>,
        cursors: Map<String, String?> = emptyMap(),
    ): SearchPageResult {
        if (keyword.isBlank()) return SearchPageResult(emptyList(), emptyMap(), false)
        val providerFilter = providerIds.toSet()
        val enabled = all(context).filter { it.enabled }
        val tStart = System.currentTimeMillis()
        val result = mutableListOf<Song>()
        val nextCursors = linkedMapOf<String, String?>()
        enabled.forEach { plugin ->
            try {
                if (plugin.isV3) {
                    val prefix = "${plugin.id}::"
                    val available = V3ProviderRegistry.registeredProviders(plugin.id)
                        .ifEmpty { plugin.sources.toSet() }
                    val targets = available.filter {
                        (providerFilter.isEmpty() || it in providerFilter) &&
                            SourceProviderStore.isProviderEnabled(context, plugin.id, it)
                    }.toList()
                    if (targets.isEmpty()) return@forEach
                    val pluginCursors = if (cursors.isEmpty()) {
                        emptyMap()
                    } else {
                        cursors.filterKeys { it.startsWith(prefix) }
                            .mapKeys { it.key.removePrefix(prefix) }
                            .filterValues { !it.isNullOrBlank() }
                    }
                    // 后续页只请求上一页仍有 nextCursor 的线路。
                    val activeTargets = if (cursors.isEmpty()) {
                        targets
                    } else {
                        targets.filter { it in pluginCursors }
                    }
                    if (activeTargets.isEmpty()) return@forEach
                    v3Search(context, plugin, keyword, activeTargets, maxPages = 1, cursors = pluginCursors)
                        .forEach { (providerId, page) ->
                            val songs = V3SongMapper.map(plugin, page)
                            SongRegistry.registerAll(songs)
                            result += songs
                            val next = page.nextCursor?.takeIf { it.isNotBlank() && page.items.isNotEmpty() }
                            nextCursors["$prefix$providerId"] = next
                        }
                } else if (cursors.isEmpty()) {
                    // 非 V3 插件不支持游标，只在首页返回一次，之后不再续页。
                    if (plugin.isAggregateMusicFree) {
                        val songs = musicFreeAggregateSearch(context, plugin, keyword, providerFilter)
                        SongRegistry.registerAll(songs)
                        result += songs
                    } else if (providerFilter.isEmpty()) {
                        val code = withContext(Dispatchers.IO) {
                            File(pluginsDir(context), plugin.fileName).readText(Charsets.UTF_8)
                        }
                        if (plugin.sourceType == PluginSourceType.MUSICFREE) {
                            val tracks = JsPluginRuntime.musicFreeSearch(context.applicationContext, code, keyword)
                            tracks.forEach { track ->
                                val key = "${plugin.id}::${track.id}"
                                result += Song(
                                    id = -stableHash(key),
                                    title = track.name,
                                    artist = track.artist,
                                    album = plugin.name,
                                    albumId = 0L,
                                    durationMs = 0L,
                                    uri = "ceru-v3://mf/${-stableHash(key)}",
                                    filePath = "",
                                    dateAdded = System.currentTimeMillis(),
                                    coverUrl = track.cover,
                                    sourceType = SongSource.PLUGIN,
                                    pluginId = plugin.id,
                                    providerId = "mf_0",
                                    resourceRef = org.json.JSONObject().apply {
                                        put("id", track.id)
                                        put("data", runCatching { org.json.JSONObject(track.rawItem) }
                                            .getOrDefault(org.json.JSONObject()))
                                    }.toString(),
                                    availableQualities = musicFreeQualities(track.rawItem),
                                )
                            }
                        } else {
                            val tracks = JsPluginRuntime.search(context.applicationContext, code, keyword)
                            tracks.forEach { track ->
                                val key = "${plugin.id}::${track.id}"
                                result += Song(
                                    id = -stableHash(key),
                                    title = track.name,
                                    artist = track.artist,
                                    album = plugin.name,
                                    albumId = 0L,
                                    durationMs = 0L,
                                    uri = track.url,
                                    filePath = "",
                                    dateAdded = System.currentTimeMillis(),
                                    coverUrl = track.cover,
                                )
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                logPluginFailure(context, plugin.name, "分页搜索失败", e)
            }
        }
        val final = result.distinctBy { it.uri }
        val hasMore = nextCursors.values.any { !it.isNullOrBlank() }
        AppLogger.info(
            context, TAG,
            "分页搜索完成 keyword=$keyword cursorsIn=${cursors.size} songs=${final.size} " +
                "cursorsOut=${nextCursors.filterValues { !it.isNullOrBlank() }.size} hasMore=$hasMore " +
                "cost=${System.currentTimeMillis() - tStart}ms",
        )
        return SearchPageResult(final, nextCursors, hasMore)
    }

    @Synchronized
    private fun ensureLoaded(context: Context) {
        if (loaded) return
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PLUGINS, null).orEmpty()
        pluginsRef.set(parseStored(raw).map { migrateSourceLabels(context, it) })
        loaded = true
    }

    /** 备份恢复后重新读取插件元数据与源码文件，并清空相关缓存。 */
    @Synchronized
    fun reloadFromStorage(context: Context) {
        loaded = false
        searchCache.clear()
        lyricCache.clear()
        descriptorCache.clear()
        ensureLoaded(context)
        updated.postValue((updated.value ?: 0) + 1)
    }

    // UI 重组会反复调用 pluginDescriptor；缓存避免每次都在主线程重读/重解析 2MB 插件源码。
    // key 含文件修改时间，插件更新覆盖后自动失效。
    private data class DescriptorCacheKey(val fileName: String, val lastModified: Long, val length: Long)
    private val descriptorCache = ConcurrentHashMap<DescriptorCacheKey, com.cerulite.music.data.plugin.v3.PluginDescriptor?>()

    /** 读取插件的 V3 descriptor（配置项、来源声明等），失败返回 null。 */
    fun pluginDescriptor(context: Context, plugin: JsPlugin): com.cerulite.music.data.plugin.v3.PluginDescriptor? {
        if (!plugin.isV3) return null
        val file = File(pluginsDir(context), plugin.fileName)
        if (!file.exists()) return null
        // 轻量读取只解析 manifest/modules，跳过含 ~1.5MB wasm base64 的 resources，
        // 否则 HotSwan 解释器在主线程逐字符扫描会卡 20+ 秒触发 ANR。
        val key = DescriptorCacheKey(plugin.fileName, file.lastModified(), file.length())
        descriptorCache[key]?.let { return it }
        val result = try {
            val code = file.readText(Charsets.UTF_8)
            com.cerulite.music.data.plugin.v3.V3DescriptorProjector.project(
                com.cerulite.music.data.plugin.v3.V3StaticArtifactReader.readMetadata(code)
            )
        } catch (e: Exception) {
            AppLogger.error(context, TAG, "读取插件 ${plugin.name} descriptor 失败", e)
            null
        }
        descriptorCache[key] = result
        return result
    }

    private val musicFreeOptionsCache = ConcurrentHashMap<String, List<PluginQualityOption>>()

    /**
     * 音源配置页用：读取插件可选的平台与音质档位。
     * V3 插件走 descriptor；MusicFree（非 V3）从子脚本静态提取 SUPPORTED_QUALITIES，
     * 平台名用聚合订阅的 sourceLabels（单插件则用插件名）。
     */
    fun qualityOptionsFor(context: Context, plugin: JsPlugin): List<PluginQualityOption> {
        if (!plugin.isV3 && plugin.sourceType == PluginSourceType.MUSICFREE) {
            musicFreeOptionsCache[plugin.id]?.let { return it }
            val options = buildMusicFreeQualityOptions(context, plugin)
            musicFreeOptionsCache[plugin.id] = options
            return options
        }
        val descriptor = pluginDescriptor(context, plugin) ?: return emptyList()
        return descriptor.providers.map { provider ->
            PluginQualityOption(
                providerId = provider.id,
                name = provider.name.ifBlank { provider.id },
                qualities = provider.qualities,
                iconSvg = provider.icon.takeIf { it.kind.equals("asset", true) && it.resource.isNotBlank() }
                    ?.let { descriptor.resources[it.resource]?.value?.takeIf { v -> v.isNotBlank() } },
                hostIconName = provider.icon.takeIf { it.kind.equals("host", true) }
                    ?.let { it.name.lowercase().takeIf { n -> n in setOf("platform.tx", "platform.wy", "platform.kg", "platform.kw", "platform.mg") } },
            )
        }.distinctBy { it.providerId }
    }

    private fun buildMusicFreeQualityOptions(context: Context, plugin: JsPlugin): List<PluginQualityOption> {
        val dir = pluginsDir(context)
        val hostIconFor = { name: String ->
            when {
                name.contains("酷狗") -> "platform.kg"
                name.contains("酷我") -> "platform.kw"
                name.contains("QQ", true) || name.contains("腾讯") -> "platform.tx"
                name.contains("网易") -> "platform.wy"
                name.contains("咪咕") -> "platform.mg"
                else -> null
            }
        }
        if (plugin.isAggregateMusicFree && plugin.aggregateMembers.isNotEmpty()) {
            return plugin.aggregateMembers.indices.map { i ->
                val providerId = "mf_$i"
                val label = plugin.sourceLabels.getOrNull(i)
                    ?: plugin.sources.getOrNull(i).orEmpty().ifBlank { providerId }
                val code = runCatching { File(dir, plugin.aggregateMembers[i]).readText(Charsets.UTF_8) }.getOrDefault("")
                PluginQualityOption(providerId, label, extractMusicFreeQualities(code), hostIconName = hostIconFor(label))
            }
        }
        val code = runCatching { File(dir, plugin.fileName).readText(Charsets.UTF_8) }.getOrDefault("")
        val label = plugin.sourceLabels.firstOrNull()?.takeIf { it.isNotBlank() } ?: plugin.name
        return listOf(PluginQualityOption("mf_0", label, extractMusicFreeQualities(code), hostIconName = hostIconFor(label)))
    }

    /** 从 MusicFree 脚本源码静态提取 const SUPPORTED_QUALITIES = [...] 中的档位值。 */
    private val supportedQualitiesRegex = Regex("""SUPPORTED_QUALITIES\s*=\s*\[([^\]]*)\]""")
    private val quotedValueRegex = Regex("""["']([^"']+)["']""")
    private fun extractMusicFreeQualities(code: String): List<String> {
        val body = supportedQualitiesRegex.find(code)?.groupValues?.get(1) ?: return emptyList()
        val values = quotedValueRegex.findAll(body).map { it.groupValues[1] }.toList()
        if (values.isNotEmpty()) return values.distinct()
        // 兜底：常见档位全集（脚本未声明常量时仍给出可选档位）
        return listOf("128k", "320k", "flac", "flac24bit")
    }

    private fun migrateSourceLabels(context: Context, plugin: JsPlugin): JsPlugin {
        if (!plugin.isV3 || plugin.sourceLabels.isNotEmpty()) return plugin
        return try {
            val code = File(pluginsDir(context), plugin.fileName).readText(Charsets.UTF_8)
            val descriptor = V3DescriptorProjector.project(V3StaticArtifactReader.read(code))
            plugin.copy(sourceLabels = descriptor.providers.map { it.name.ifBlank { it.id } })
        } catch (_: Exception) {
            plugin
        }
    }

    @Synchronized
    private fun save(context: Context, plugins: List<JsPlugin>) {
        val json = JSONArray().apply {
            plugins.forEach { plugin ->
                put(JSONObject().apply {
                    put("id", plugin.id)
                    put("name", plugin.name)
                    put("version", plugin.version)
                    put("author", plugin.author)
                    put("description", plugin.description)
                    put("sources", JSONArray(plugin.sources))
                    put("sourceLabels", JSONArray(plugin.sourceLabels))
                    put("fileName", plugin.fileName)
                    put("enabled", plugin.enabled)
                    put("origin", plugin.origin)
                    put("isV3", plugin.isV3)
                    put("sourceType", plugin.sourceType.name)
                    put("aggregateMembers", JSONArray(plugin.aggregateMembers))
                })
            }
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_PLUGINS, json.toString()).apply()
        pluginsRef.set(plugins)
        updated.postValue((updated.value ?: 0) + 1)
    }

    private fun parseStored(raw: String): List<JsPlugin> {
        if (raw.isBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val obj = array.optJSONObject(index) ?: return@mapNotNull null
                JsPlugin(
                    id = obj.optString("id").ifBlank { return@mapNotNull null },
                    name = obj.optString("name").ifBlank { "未命名插件" },
                    version = obj.optString("version").ifBlank { "1.0.0" },
                    author = obj.optString("author"),
                    description = obj.optString("description"),
                    sources = obj.optJSONArray("sources")?.let { sourceArray ->
                        (0 until sourceArray.length()).mapNotNull { sourceArray.optString(it).takeIf { value -> value.isNotBlank() } }
                    } ?: emptyList(),
                    sourceLabels = obj.optJSONArray("sourceLabels")?.let { labelArray ->
                        (0 until labelArray.length()).mapNotNull { labelArray.optString(it).takeIf { value -> value.isNotBlank() } }
                    } ?: emptyList(),
                    fileName = obj.optString("fileName").ifBlank { return@mapNotNull null },
                    enabled = obj.optBoolean("enabled", true),
                    origin = obj.optString("origin"),
                    isV3 = obj.optBoolean("isV3", false),
                    sourceType = PluginSourceType.fromStored(obj.optString("sourceType")),
                    aggregateMembers = obj.optJSONArray("aggregateMembers")?.let { memberArray ->
                        (0 until memberArray.length()).mapNotNull { memberArray.optString(it).takeIf { value -> value.isNotBlank() } }
                    } ?: emptyList(),
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun pluginsDir(context: Context): File = File(context.filesDir, "js_plugins")

    private fun downloadText(url: String): String {
        val mobileUa = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36"
        val appUa = "CeruLiteMusic/${com.cerulite.music.BuildConfig.VERSION_NAME}"
        var lastError: Exception? = null
        for ((target, ua) in listOf(url to appUa, url to mobileUa)) {
            try {
                return downloadTextOnce(target, ua)
            } catch (e: Exception) {
                lastError = e
            }
        }
        val fallback = extractNestedUrl(url)
        if (fallback != null && fallback != url) {
            try {
                return downloadTextOnce(fallback, appUa)
            } catch (e: Exception) {
                lastError?.addSuppressed(e)
            }
        }
        throw lastError ?: IllegalStateException("插件下载失败")
    }

    private fun downloadTextOnce(url: String, userAgent: String): String {
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", userAgent)
            val status = connection.responseCode
            if (status !in 200..299) {
                throw IllegalStateException("插件下载失败：HTTP $status，URL=$url")
            }
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection?.disconnect()
        }
    }

    private fun extractNestedUrl(url: String): String? {
        val query = url.substringAfter('?', "")
        if (query.isBlank()) return null
        return query.split('&').firstOrNull { it.startsWith("key=", ignoreCase = true) }
            ?.removePrefix("key=")
            ?.removePrefix("key=")
            ?.let { value ->
                runCatching { java.net.URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
            }
            ?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
    }

    private fun stableHash(value: String): Long {
        var hash = 5351L
        value.forEach { hash = hash * 31 + it.code }
        return kotlin.math.abs(hash % 999_999_999L) + 1
    }

    private fun looksLikeV3(code: String): Boolean =
        code.contains("manifestVersion") && code.contains("hostApi")

    /**
     * 静态提取 v1 插件信息（不执行 JS）。v1 形如
     * `const pluginInfo = { name: "...", version: "...", ... }` + `const sources = {...}`，
     * 依赖全局 cerumusic 对象、无 manifest/activate，无法在 V3 沙箱执行，只做导入识别。
     * 返回 null 表示不是可识别的 v1 插件。
     */
    private fun parseLegacyV1(code: String): JsPluginManifest? {
        val infoObj = extractJsObjectLiteral(code, "pluginInfo") ?: return null
        fun field(key: String): String =
            Regex("""\b${Regex.escape(key)}\s*:\s*["']([^"']*)["']""").find(infoObj)?.groupValues?.get(1).orEmpty()
        val name = field("name")
        if (name.isBlank()) return null
        val sourceKeys = extractJsObjectLiteral(code, "sources")?.let { sources ->
            Regex("""["']([A-Za-z0-9_]+)["']\s*:\s*\{""").findAll(sources)
                .map { it.groupValues[1] }.distinct().toList()
        } ?: emptyList()
        return JsPluginManifest(
            id = "",
            name = name,
            version = field("version").ifBlank { "1.0.0" },
            author = field("author"),
            description = field("description"),
            sources = sourceKeys,
        )
    }

    /** 从 `marker = { ... }` 中提取配对的整段对象字面量文本（含首尾花括号）。 */
    private fun extractJsObjectLiteral(code: String, marker: String): String? {
        val match = Regex(Regex.escape(marker) + """\s*=\s*\{""").find(code) ?: return null
        var depth = 0
        var inString = false
        var quote = '\u0000'
        var escaped = false
        for (i in match.range.last until code.length) {
            val c = code[i]
            if (inString) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == quote) inString = false
                continue
            }
            when (c) {
                '"', '\'' -> { inString = true; quote = c }
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return code.substring(match.range.last, i + 1)
                }
            }
        }
        return null
    }
}
