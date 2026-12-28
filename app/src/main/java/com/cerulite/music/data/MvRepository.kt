package com.cerulite.music.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import com.cerulite.music.util.AppLogger
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 在线 MV 数据源。对齐青听音乐的实现：通过公开聚合接口读取热门 MV、分平台搜索、
 * 画质列表与视频直链。MV 播放与音源插件无关，属于宿主侧功能。
 */
object MvRepository {
    private const val TAG = "MvRepository"
    private const val BASE = "https://music.haitangw.cc"
    private const val HOT_URL = "$BASE/MV/qqmv_new_hot.php"
    const val USER_AGENT = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36"

    enum class MvSource(
        val key: String,
        val label: String,
        val endpoint: String,
        val lineName: String,
    ) {
        KW("kw", "酷我", "$BASE/MV/KWMV.php", "小窝线路"),
        WY("wy", "网易云", "$BASE/MV/WYMV.php", "小云线路"),
        KG("kg", "酷狗", "$BASE/MV/KGMV.php", "小狗线路"),
        TX("tx", "QQ", "$BASE/qq/QQMV.php", "小绿线路");

        companion object {
            fun fromKey(key: String?): MvSource = entries.firstOrNull { it.key == key } ?: KW
        }
    }

    /** 青听使用的画质顺序（从高到低）。 */
    val QUALITY_ORDER = listOf("蓝光画质", "超清画质", "高清画质", "标清画质")

    data class MvItem(
        val id: String,
        val title: String,
        val artist: String?,
        val cover: String?,
        val durationMs: Long?,
        val playCount: Long?,
        val source: MvSource,
    ) {
        val key: String get() = "${source.key}:$id"
    }

    data class MvPage(
        val items: List<MvItem> = emptyList(),
        val hasMore: Boolean = false,
    )

    data class MvQualityInfo(
        val name: String,
        val sizeText: String? = null,
        val token: String? = null,
        val directUrl: String? = null,
    )

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private fun fetchText(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json, text/plain, */*")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("MV 接口返回 HTTP ${response.code}")
            return response.body?.string().orEmpty()
        }
    }

    /** 聚合接口偶尔在 JSON 前输出 PHP Warning，从首个 JSON 起始字符截取后解析。 */
    private fun parseJsonLenient(raw: String): Any? {
        val start = raw.indexOfFirst { it == '{' || it == '[' }
        if (start < 0) return null
        val text = raw.substring(start).trim()
        return runCatching {
            if (text.startsWith("{")) JSONObject(text) else JSONArray(text)
        }.getOrNull()
    }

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

    private fun normalizeCover(url: String?): String? = url?.trim()
        ?.takeIf { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }

    private fun normalizeDuration(raw: Long?, source: MvSource): Long? {
        val value = raw ?: return null
        // 酷我来路的 duration 单位为秒，其余平台为毫秒。
        return if (source == MvSource.KW && value < 10_000L) value * 1000L else value
    }

    private fun parseSearchItem(obj: JSONObject, source: MvSource): MvItem? {
        val id = optStringAny(obj, "id", "mvid", "vid") ?: return null
        val title = optStringAny(obj, "name", "title") ?: return null
        return MvItem(
            id = id,
            title = title,
            artist = optStringAny(obj, "artist", "singer", "author"),
            cover = normalizeCover(optStringAny(obj, "cover", "img", "pic")),
            durationMs = normalizeDuration(optLongAny(obj, "duration", "duration_ms"), source),
            playCount = optLongAny(obj, "playcount", "play_count"),
            source = source,
        )
    }

    private fun parseHotItem(obj: JSONObject): MvItem? {
        // 热门列表同时返回 mvid（数字）与 vid（QQ 视频 ID）；播放接口需要 vid，与青听一致。
        val id = optStringAny(obj, "vid", "mvid", "id") ?: return null
        val title = optStringAny(obj, "title", "subtitle", "name") ?: return null
        val singer = optStringAny(obj, "singer", "artist")
        val duration = optLongAny(obj, "duration")?.let { it * 1000L }
        return MvItem(
            id = id,
            title = title,
            artist = singer,
            cover = normalizeCover(optStringAny(obj, "cover", "img")),
            durationMs = duration,
            playCount = optLongAny(obj, "play_count", "playcount"),
            source = MvSource.TX,
        )
    }

    /** 热门 MV（QQ 线路，分页）。 */
    suspend fun fetchHot(page: Int = 1, size: Int = 20): MvPage = withContext(Dispatchers.IO) {
        val safePage = page.coerceAtLeast(1)
        val url = "$HOT_URL?type=hot&page=$safePage&size=$size"
        val root = parseJsonLenient(fetchText(url)) as? JSONObject ?: return@withContext MvPage()
        val data = root.optJSONObject("data") ?: return@withContext MvPage()
        val list = data.optJSONArray("list") ?: return@withContext MvPage()
        val items = (0 until list.length()).mapNotNull { index ->
            list.optJSONObject(index)?.let(::parseHotItem)
        }
        val hasMore = data.optBoolean("has_more", items.size >= size)
        MvPage(items, hasMore)
    }

    /**
     * 分平台 MV 搜索；传入多个来源时并发请求并按来源顺序合并去重。
     * 单个来源失败不影响其他来源，全部失败时返回空页。
     */
    suspend fun search(
        sources: List<MvSource>,
        keyword: String,
        page: Int = 1,
        size: Int = 20,
    ): MvPage = withContext(Dispatchers.IO) {
        val query = keyword.trim()
        if (query.isEmpty() || sources.isEmpty()) return@withContext MvPage()
        val encoded = URLEncoder.encode(query, "UTF-8")
        val safePage = page.coerceAtLeast(1)
        coroutineScope {
            val deferred = sources.map { source ->
                async(Dispatchers.IO) {
                    runCatching {
                        val url = "${source.endpoint}?name=$encoded&page=$safePage&size=$size"
                        val parsed = parseJsonLenient(fetchText(url))
                        val array = parsed as? JSONArray
                            ?: (parsed as? JSONObject)?.optJSONArray("list")
                            ?: (parsed as? JSONObject)?.optJSONArray("data")
                            ?: JSONArray()
                        val items = (0 until array.length()).mapNotNull { index ->
                            array.optJSONObject(index)?.let { parseSearchItem(it, source) }
                        }
                        source to items
                    }.getOrElse { error ->
                        AppLogger.error(TAG, "MV 搜索失败 source=${source.key} keyword=$query", error)
                        source to emptyList<MvItem>()
                    }
                }
            }
            val merged = LinkedHashMap<String, MvItem>()
            var anyHasMore = false
            deferred.forEach { pending ->
                val (_, items) = pending.await()
                if (items.size >= size) anyHasMore = true
                items.forEach { item -> merged.putIfAbsent(item.key, item) }
            }
            MvPage(merged.values.toList(), anyHasMore)
        }
    }

    /** 读取某个 MV 的可用画质与大小；QQ 线路直链与大小分别来自两个接口，需合并。 */
    suspend fun fetchQualities(source: MvSource, id: String): List<MvQualityInfo> = withContext(Dispatchers.IO) {
        val encodedId = URLEncoder.encode(id, "UTF-8")
        val root = parseJsonLenient(
            fetchText("${source.endpoint}?id=$encodedId${if (source == MvSource.TX) "" else "&action=info"}")
        ) as? JSONObject ?: return@withContext emptyList()
        // QQ 线路 ?id= 返回各画质直链，?id=&action=info 返回各画质文件大小。
        val sizeRoot = if (source == MvSource.TX) {
            runCatching {
                parseJsonLenient(fetchText("${source.endpoint}?id=$encodedId&action=info")) as? JSONObject
            }.getOrNull()
        } else null
        val parsed = QUALITY_ORDER.mapNotNull { name ->
            if (source == MvSource.TX) {
                val direct = normalizeVideoUrl(optStringAny(root, name))
                if (direct != null) {
                    MvQualityInfo(
                        name = name,
                        sizeText = sizeRoot?.optJSONObject(name)?.let { optStringAny(it, "size") },
                        directUrl = direct,
                    )
                } else null
            } else {
                val info = root.optJSONObject(name) ?: return@mapNotNull null
                MvQualityInfo(
                    name = name,
                    sizeText = optStringAny(info, "size"),
                    token = optStringAny(info, "quality"),
                )
            }
        }
        if (parsed.isEmpty()) {
            AppLogger.warn(TAG, "MV 画质列表为空 source=${source.key} id=$id")
        }
        parsed
    }

    /**
     * 解析 MV 播放直链。优先所选画质；失败时按画质顺序回退到任意可用画质。
     */
    suspend fun resolvePlayUrl(
        source: MvSource,
        id: String,
        preferredQuality: String? = null,
        qualities: List<MvQualityInfo>? = null,
    ): String? = withContext(Dispatchers.IO) {
        val available = qualities ?: fetchQualities(source, id)
        if (available.isEmpty()) return@withContext null
        val ordered = available.sortedBy { indexOfQuality(preferredQuality, it.name) }
        for (quality in ordered) {
            val direct = quality.directUrl
            if (direct != null) return@withContext direct
            val token = quality.token ?: continue
            val url = "${source.endpoint}?id=${URLEncoder.encode(id, "UTF-8")}" +
                "&quality=${URLEncoder.encode(token, "UTF-8")}"
            val resolved = runCatching {
                val root = parseJsonLenient(fetchText(url)) as? JSONObject
                normalizeVideoUrl(optStringAny(root ?: JSONObject(), "url"))
            }.getOrNull()
            if (resolved != null) return@withContext resolved
        }
        AppLogger.warn(TAG, "MV 播放地址解析失败 source=${source.key} id=$id preferred=$preferredQuality")
        null
    }

    /** 默认按「标清 → 高清 → 超清 → 蓝光」（低到高）尝试，避免一进入就拉高码率。 */
    private fun indexOfQuality(preferred: String?, name: String): Int {
        if (preferred == name) return -1
        val index = QUALITY_ORDER.indexOf(name)
        return if (index < 0) 99 else QUALITY_ORDER.size - 1 - index
    }

    /** 与青听 normalizeMVVideoUrl 一致：仅接受合法视频 URL，过滤 HTML/空值/控制字符。 */
    fun normalizeVideoUrl(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (trimmed.equals("null", ignoreCase = true) || trimmed.equals("undefined", ignoreCase = true)) return null
        if (trimmed.startsWith("<") || trimmed.contains(Regex("[\\u0000-\\u001f]"))) return null
        val regex = Regex("^(https?|rtsp|file|content)://([^/?#]+)", RegexOption.IGNORE_CASE)
        return if (regex.containsMatchIn(trimmed)) trimmed else null
    }
}
