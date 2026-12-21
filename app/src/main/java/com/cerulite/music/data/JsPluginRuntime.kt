package com.cerulite.music.data

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class JsPluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val sources: List<String>,
)

data class JsTrack(
    val id: String,
    val name: String,
    val artist: String,
    val cover: String?,
    val url: String,
    /** MusicFree 插件的原始 musicItem JSON，供 getMediaSource/getLyric 复用。 */
    val rawItem: String = "",
)

object JsPluginRuntime {
    private const val TAG = "JsPluginRuntime"
    private const val BRIDGE = "CeruMusicJs"
    private const val TIMEOUT_SECONDS = 20L

    // 插件脚本常用 Promise.all 并发发起大量请求（酷我榜单详情 80 首 × 2 = 160 个）。
    // 同步 @JavascriptInterface 会让这些请求在 WebView 主线程串行执行、累计超时；
    // 改用后台线程池真正并发，完成后回调 JS，避免阻塞主线程。
    private val HTTP_POOL = Executors.newFixedThreadPool(16)

    // UMD 库按文件名缓存（assets/js-libs/），避免每次搜索都重复读磁盘。
    private val libCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private fun loadLib(context: Context, name: String): String =
        libCache.getOrPut(name) {
            try {
                context.applicationContext.assets.open("js-libs/$name").bufferedReader(Charsets.UTF_8).use { it.readText() }
            } catch (e: Exception) {
                AppLogger.error(context.applicationContext, TAG, "加载 js 库失败: $name", e)
                ""
            }
        }

    /** 注入到 WebView 全局的库脚本（UMD），供 require() 映射使用。 */
    internal fun libraryPrelude(context: Context): String = buildString {
        append(loadLib(context, "crypto-js.min.js")).append('\n')
        append(loadLib(context, "he.min.js")).append('\n')
        append(loadLib(context, "dayjs.min.js")).append('\n')
        append(loadLib(context, "qs.min.js")).append('\n')
        append(loadLib(context, "big-integer.min.js")).append('\n')
    }

    suspend fun parseManifest(context: Context, code: String): JsPluginManifest = withContext(Dispatchers.Main) {
        val bridge = Bridge(context)
        val webView = createWebView(context, bridge)
        try {
            val tail = """
                const m = (typeof module !== 'undefined' && module.exports) || (typeof plugin !== 'undefined' ? plugin : {});
                const mf = m.manifest || m.meta || {};
                JSON.stringify({
                  id: String(mf.id || m.id || ''),
                  name: String(mf.name || m.title || ''),
                  version: String(mf.version || '1.0.0'),
                  author: String(mf.author || ''),
                  description: String(mf.description || ''),
                  sources: Array.isArray(mf.sources) ? mf.sources.map(String) : []
                });
            """.trimIndent()
            val result = evaluate(webView, wrap(code, tail))
            val obj = JSONObject(result)
            JsPluginManifest(
                id = obj.optString("id"),
                name = obj.optString("name"),
                version = obj.optString("version").ifBlank { "1.0.0" },
                author = obj.optString("author"),
                description = obj.optString("description"),
                sources = obj.optJSONArray("sources")?.let { array ->
                    (0 until array.length()).mapNotNull { array.optString(it).takeIf { value -> value.isNotBlank() } }
                } ?: emptyList(),
            )
        } finally {
            destroyWebView(webView)
        }
    }

    // ===================== MusicFree 插件运行时 =====================

    /** 在注入依赖库的 WebView 里执行一段脚本，并等待 Bridge 结果（不阻塞主线程）。 */
    private suspend fun runMusicFreeScript(
        context: Context, code: String, tail: String, timeoutSeconds: Long = TIMEOUT_SECONDS,
    ): String = withContext(Dispatchers.Main) {
        val bridge = Bridge(context)
        val webView = createWebView(context, bridge)
        try {
            awaitBridgeResult(webView, wrapWithLibs(context, code, tail), bridge, timeoutSeconds)
        } finally {
            bridge.markDestroyed()
            destroyWebView(webView)
        }
    }

    /** 读取 MusicFree 插件的 manifest（platform/version/author），不执行搜索。 */
    suspend fun musicFreeManifest(context: Context, code: String): JsPluginManifest {
        val tail = """
            __BRIDGE__.resolve(JSON.stringify({
              id: String(module.exports.platform || ''),
              name: String(module.exports.platform || ''),
              version: String(module.exports.version || '1.0.0'),
              author: String(module.exports.author || ''),
              description: '',
              sources: []
            }));
        """.trimIndent().replace("__BRIDGE__", BRIDGE)
        val raw = runMusicFreeScript(context, code, tail)
        val obj = JSONObject(raw)
        return JsPluginManifest(
            id = obj.optString("id"),
            name = obj.optString("name"),
            version = obj.optString("version").ifBlank { "1.0.0" },
            author = obj.optString("author"),
            description = obj.optString("description"),
            sources = obj.optJSONArray("sources")?.let { a ->
                (0 until a.length()).mapNotNull { a.optString(it).takeIf { v -> v.isNotBlank() } }
            } ?: emptyList(),
        )
    }

    /** MusicFree 搜索：调用 module.exports.search(keyword, page, 'music')，返回 {list,isEnd}。 */
    suspend fun musicFreeSearch(context: Context, code: String, keyword: String, page: Int = 1): List<JsTrack> {
        val tail = """
            Promise.resolve(typeof module.exports.search === 'function'
              ? module.exports.search(${JSONObject.quote(keyword)}, $page, 'music')
              : { list: [] })
              .then(function (r) {
                var list = [];
                if (Array.isArray(r)) list = r;
                else if (r && Array.isArray(r.data)) list = r.data;
                else if (r && Array.isArray(r.list)) list = r.list;
                else if (r && r.data && Array.isArray(r.data.list)) list = r.data.list;
                __BRIDGE__.resolve(JSON.stringify(list));
              })
              .catch(function (e) { __BRIDGE__.reject(String((e && e.stack) || e)); });
        """.trimIndent().replace("__BRIDGE__", BRIDGE)
        val raw = runMusicFreeScript(context, code, tail)
        return parseMusicFreeTracks(JSONArray(raw))
    }

    /** 把 musicItem 数组解析成 JsTrack（搜索、榜单、歌单详情共用）。 */
    fun parseMusicFreeTracks(array: JSONArray): List<JsTrack> =
        (0 until array.length()).mapNotNull { i ->
            val obj = array.optJSONObject(i) ?: return@mapNotNull null
            val rawItem = obj.toString()
            val id = listOf("id", "songId", "songid", "mid", "hash", "sid")
                .firstNotNullOfOrNull { k -> obj.optString(k).takeIf { v -> v.isNotBlank() } }
                ?: return@mapNotNull null
            val title = listOf("title", "name", "song")
                .firstNotNullOfOrNull { k -> obj.optString(k).takeIf { v -> v.isNotBlank() } }
                ?: return@mapNotNull null
            val artist = obj.opt("artist").let { a ->
                when (a) {
                    is org.json.JSONArray -> (0 until a.length()).joinToString(", ") { a.optString(it) }
                    is String -> a
                    else -> obj.optString("artist")
                }
            }.ifBlank { "网络音源" }
            val cover = obj.opt("artwork").let { c ->
                when (c) {
                    is org.json.JSONArray -> c.optString(0)
                    is String -> c
                    else -> obj.optString("cover")
                }
            }.takeIf { it.isNotBlank() }
            JsTrack(
                id = id,
                name = title,
                artist = artist,
                cover = cover,
                url = "", // MusicFree 的播放地址需 getMediaSource 动态获取
                rawItem = rawItem,
            )
        }

    /** 榜单条目；raw 是原始 item JSON，调用 getTopListDetail 时原样回传。 */
    data class MusicFreeBoard(
        val id: String,
        val title: String,
        val description: String,
        val cover: String?,
        val raw: String,
    )

    /** 榜单分组：{title, data:[board...]}。 */
    data class MusicFreeTopGroup(val title: String, val boards: List<MusicFreeBoard>)

    /** MusicFree 榜单列表：调用 module.exports.getTopLists()。 */
    suspend fun musicFreeTopLists(context: Context, code: String): List<MusicFreeTopGroup> {
        val tail = """
            Promise.resolve(typeof module.exports.getTopLists === 'function'
              ? module.exports.getTopLists()
              : [])
              .then(function (r) { __BRIDGE__.resolve(JSON.stringify(r || [])); })
              .catch(function (e) { __BRIDGE__.reject(String((e && e.stack) || e)); });
        """.trimIndent().replace("__BRIDGE__", BRIDGE)
        val raw = runMusicFreeScript(context, code, tail)
        val groups = JSONArray(raw)
        return (0 until groups.length()).mapNotNull { i ->
            val group = groups.optJSONObject(i) ?: return@mapNotNull null
            val items = group.optJSONArray("data") ?: group.optJSONArray("list") ?: return@mapNotNull null
            val boards = (0 until items.length()).mapNotNull { j ->
                val item = items.optJSONObject(j) ?: return@mapNotNull null
                val id = item.optString("id").ifBlank { item.optString("bangid") }
                if (id.isBlank()) return@mapNotNull null
                val cover = item.optString("coverImg")
                    .ifBlank { item.optString("cover") }
                    .ifBlank { item.optString("pic") }
                    .takeIf { it.isNotBlank() }
                MusicFreeBoard(
                    id = id,
                    title = item.optString("title")
                        .ifBlank { item.optString("name") }
                        .ifBlank { item.optString("rankname") }
                        .ifBlank { id },
                    description = item.optString("description")
                        .ifBlank { item.optString("intro") },
                    cover = cover,
                    raw = item.toString(),
                )
            }
            if (boards.isEmpty()) return@mapNotNull null
            MusicFreeTopGroup(
                title = group.optString("title").ifBlank { group.optString("name") },
                boards = boards,
            )
        }
    }

    /** MusicFree 榜单歌曲：调用 module.exports.getTopListDetail(boardItem)。 */
    suspend fun musicFreeTopListDetail(context: Context, code: String, boardRaw: String): List<JsTrack> {
        val tail = """
            Promise.resolve(typeof module.exports.getTopListDetail === 'function'
              ? module.exports.getTopListDetail($boardRaw)
              : null)
              .then(function (r) {
                var list = [];
                if (r && Array.isArray(r.musicList)) list = r.musicList;
                else if (r && Array.isArray(r.list)) list = r.list;
                else if (Array.isArray(r)) list = r;
                __BRIDGE__.resolve(JSON.stringify(list));
              })
              .catch(function (e) { __BRIDGE__.reject(String((e && e.stack) || e)); });
        """.trimIndent().replace("__BRIDGE__", BRIDGE)
        // 榜单详情（如酷我）会为每首歌并发请求封面/音质，耗时远超普通调用，放宽超时。
        val raw = runMusicFreeScript(context, code, tail, timeoutSeconds = 90L)
        return parseMusicFreeTracks(JSONArray(raw))
    }

    /** 调用任意 MusicFree 导出方法并把结果序列化为 JSON 字符串。 */
    suspend fun musicFreeCall(context: Context, code: String, expression: String): String {
        val tail = """
            Promise.resolve($expression)
              .then(function (r) { __BRIDGE__.resolve(JSON.stringify(r == null ? [] : r)); })
              .catch(function (e) { __BRIDGE__.reject(String((e && e.stack) || e)); });
        """.trimIndent().replace("__BRIDGE__", BRIDGE)
        return runMusicFreeScript(context, code, tail)
    }

    /**
     * MusicFree 获取播放地址：调用 module.exports.getMediaSource(musicItem, quality)。
     * 返回 JSON：{url, headers}（headers 可能为空）。
     */
    suspend fun musicFreeMediaSource(context: Context, code: String, rawItem: String, quality: String): JSONObject {
        val tail = """
            Promise.resolve(typeof module.exports.getMediaSource === 'function'
              ? module.exports.getMediaSource($rawItem, ${JSONObject.quote(quality)})
              : null)
              .then(function (r) {
                if (!r) { __BRIDGE__.resolve('{}'); return; }
                if (typeof r === 'string') { __BRIDGE__.resolve(JSON.stringify({ url: r })); return; }
                __BRIDGE__.resolve(JSON.stringify(r));
              })
              .catch(function (e) { __BRIDGE__.reject(String((e && e.stack) || e)); });
        """.trimIndent().replace("__BRIDGE__", BRIDGE)
        val raw = runMusicFreeScript(context, code, tail)
        return try { JSONObject(raw) } catch (e: Exception) { JSONObject() }
    }

    /** MusicFree 获取歌词：调用 module.exports.getLyric(musicItem)。 */
    suspend fun musicFreeLyric(context: Context, code: String, rawItem: String): String {
        // getLyric 返回的是对象（如 {rawLrc} / {lrc, rawLrc} / {lrc, lrcT}），不能直接
        // JSON.stringify——那样换行会变成字面 \n，Kotlin 侧分不出行。这里在 JS 侧
        // 按优先级提取纯 LRC 文本字段；只有都不是带时间戳的文本时才回退 JSON.stringify。
        val tail = """
            Promise.resolve(typeof module.exports.getLyric === 'function'
              ? module.exports.getLyric($rawItem)
              : null)
              .then(function (r) {
                if (r == null) { __BRIDGE__.resolve(''); return; }
                if (typeof r === 'string') {
                  var s = r.trim();
                  if (s.charAt(0) === '{') {
                    try { r = JSON.parse(s); } catch (e) { __BRIDGE__.resolve(r); return; }
                  } else { __BRIDGE__.resolve(r); return; }
                }
                var pick = function (v) {
                  if (typeof v === 'string' && /\d{1,3}:\d{2}/.test(v)) return v;
                  if (v && typeof v === 'object' && typeof v.lyric === 'string' && /\d{1,3}:\d{2}/.test(v.lyric)) return v.lyric;
                  return null;
                };
                if (r && typeof r === 'object') {
                  var keys = ['rawLrc', 'lrc', 'lyric', 'content', 'data', 'lrcText'];
                  for (var i = 0; i < keys.length; i++) {
                    var got = pick(r[keys[i]]);
                    if (got) { __BRIDGE__.resolve(got); return; }
                  }
                  for (var k in r) {
                    var got2 = pick(r[k]);
                    if (got2) { __BRIDGE__.resolve(got2); return; }
                  }
                }
                __BRIDGE__.resolve('');
              })
              .catch(function (e) { __BRIDGE__.reject(String((e && e.stack) || e)); });
        """.trimIndent().replace("__BRIDGE__", BRIDGE)
        return try { runMusicFreeScript(context, code, tail) } catch (e: Exception) { "" }
    }

    suspend fun evaluateArtifact(context: Context, code: String): String = withContext(Dispatchers.Main) {
        val bridge = Bridge(context)
        val webView = createWebView(context, bridge)
        try {
            val tail = """
                const m = (typeof module !== 'undefined' && module.exports) || (typeof plugin !== 'undefined' ? plugin : {});
                const mf = m.manifest || m.meta || {};
                JSON.stringify({
                  manifest: mf,
                  resources: Object.keys(m.resources || {}),
                  modules: Object.keys(m.modules || {})
                });
            """.trimIndent()
            evaluate(webView, wrap(code, tail))
        } finally {
            destroyWebView(webView)
        }
    }

    suspend fun search(context: Context, code: String, keyword: String): List<JsTrack> = withContext(Dispatchers.Main) {
        val bridge = Bridge(context)
        val webView = createWebView(context, bridge)
        try {
            val tail = """
                const p = (typeof module !== 'undefined' && module.exports) || (typeof plugin !== 'undefined' ? plugin : {});
                Promise.resolve(typeof p.search === 'function' ? p.search(${JSONObject.quote(keyword)}) : [])
                    .then(function(r) { $BRIDGE.resolve(JSON.stringify(r || [])); })
                    .catch(function(e) { $BRIDGE.reject(String((e && e.message) || e)); });
            """.trimIndent()
            val raw = awaitBridgeResult(webView, wrap(code, tail), bridge)
            bridge.error()?.let { throw IllegalStateException(it) }
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val obj = array.optJSONObject(index) ?: return@mapNotNull null
                val url = listOf("url", "src", "link", "playUrl")
                    .firstNotNullOfOrNull { key -> obj.optString(key).takeIf { it.isNotBlank() } }
                    ?: return@mapNotNull null
                if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return@mapNotNull null
                JsTrack(
                    id = listOf("id", "songid", "songId", "mid").firstNotNullOfOrNull { key ->
                        obj.optString(key).takeIf { it.isNotBlank() }
                    } ?: url,
                    name = listOf("name", "title", "song").firstNotNullOfOrNull { key ->
                        obj.optString(key).takeIf { it.isNotBlank() }
                    } ?: url.substringAfterLast('/'),
                    artist = listOf("artist", "singer", "author").firstNotNullOfOrNull { key ->
                        obj.optString(key).takeIf { it.isNotBlank() }
                    } ?: "网络音源",
                    cover = listOf("cover", "coverUrl", "img", "image", "artwork").firstNotNullOfOrNull { key ->
                        obj.optString(key).takeIf { it.isNotBlank() }
                    },
                    url = url,
                )
            }
        } finally {
            destroyWebView(webView)
        }
    }

    private fun wrap(code: String, tail: String): String = TEMPLATE
        .replace("__BRIDGE__", BRIDGE)
        .replace("__CODE__", code)
        .replace("__TAIL__", tail)

    /** 注入 UMD 库 + require 映射后的 MusicFree 脚本。 */
    private fun wrapWithLibs(context: Context, code: String, tail: String): String =
        MF_TEMPLATE
            .replace("__LIBS__", libraryPrelude(context))
            .replace("__BRIDGE__", BRIDGE)
            .replace("__CODE__", code)
            .replace("__TAIL__", tail)

    private fun createWebView(context: Context, bridge: Bridge): WebView =
        WebView(context.applicationContext).apply {
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.databaseEnabled = false
            settings.domStorageEnabled = false
            addJavascriptInterface(bridge, BRIDGE)
            loadUrl("about:blank")
            bridge.attach(this)
        }

    /**
     * 在 WebView 求值脚本并挂起等待结果，全程不阻塞主线程。
     * evaluateJavascript 的回调发生在主线程，直接 resume 协程即可；
     * 之前的 latch.await() 放在 Dispatchers.Main 上会自我死锁，是导入卡死的根因。
     */
    private suspend fun evaluate(webView: WebView, script: String): String =
        suspendCancellableCoroutine { cont ->
            val handler = Handler(Looper.getMainLooper())
            var done = false
            val timeout = Runnable {
                if (!done) {
                    done = true
                    cont.resumeWithException(IllegalStateException("插件执行超时"))
                }
            }
            handler.postDelayed(timeout, TIMEOUT_SECONDS * 1000)
            try {
                webView.evaluateJavascript(script) { value ->
                    if (!done) {
                        done = true
                        handler.removeCallbacks(timeout)
                        cont.resume(value ?: "{}")
                    }
                }
            } catch (e: Exception) {
                if (!done) {
                    done = true
                    handler.removeCallbacks(timeout)
                    cont.resumeWithException(e)
                }
            }
            cont.invokeOnCancellation {
                done = true
                handler.removeCallbacks(timeout)
            }
        }

    private fun destroyWebView(webView: WebView) {
        try {
            webView.stopLoading()
            webView.destroy()
        } catch (_: Exception) {
        }
    }

    /** 挂起等待 bridge.resolve/reject，同样不阻塞主线程。 */
    private suspend fun awaitBridgeResult(
        webView: WebView, script: String, bridge: Bridge, timeoutSeconds: Long = TIMEOUT_SECONDS,
    ): String = suspendCancellableCoroutine { cont ->
            val handler = Handler(Looper.getMainLooper())
            val timeoutRef = AtomicReference<Runnable?>(null)
            var done = false
            val finish: (String?, String?) -> Unit = { json, err ->
                if (!done) {
                    done = true
                    timeoutRef.get()?.let { handler.removeCallbacks(it) }
                    if (err != null) cont.resumeWithException(IllegalStateException(err))
                    else cont.resume(json ?: "[]")
                }
            }
            val timeout = Runnable { finish(null, "插件执行超时") }
            timeoutRef.set(timeout)
            handler.postDelayed(timeout, timeoutSeconds * 1000)
            bridge.bind(finish)
            try {
                webView.evaluateJavascript(script, null)
            } catch (e: Exception) {
                finish(null, e.message)
            }
            cont.invokeOnCancellation {
                done = true
                timeoutRef.get()?.let { handler.removeCallbacks(it) }
            }
        }

    private class Bridge(private val context: Context) {
        private val resultRef = AtomicReference<String?>(null)
        private val errorRef = AtomicReference<String?>(null)
        private val callbackRef = AtomicReference<((String?, String?) -> Unit)?>(null)
        private val webViewRef = AtomicReference<WebView?>(null)
        private val httpCallbackSeq = AtomicInteger(0)
        private val mainHandler = Handler(Looper.getMainLooper())
        @Volatile private var destroyed = false

        fun attach(webView: WebView) { webViewRef.set(webView); destroyed = false }
        fun markDestroyed() { destroyed = true }

        fun bind(callback: (String?, String?) -> Unit) {
            callbackRef.set(callback)
            resultRef.set(null)
            errorRef.set(null)
        }

        fun result(): String? = resultRef.get()
        fun error(): String? = errorRef.get()

        @JavascriptInterface
        fun resolve(json: String?) {
            resultRef.set(json)
            callbackRef.getAndSet(null)?.invoke(json, null)
        }

        @JavascriptInterface
        fun reject(message: String?) {
            val msg = message ?: "插件执行失败"
            errorRef.set(msg)
            callbackRef.getAndSet(null)?.invoke(null, msg)
        }

        @JavascriptInterface
        fun log(message: String?) {
            message?.let { AppLogger.verbose(context.applicationContext, TAG, it) }
        }

        /** 兼容旧插件的简单 GET：返回响应体字符串。 */
        @JavascriptInterface
        fun http(url: String?): String {
            if (url.isNullOrBlank()) return ""
            val req = JSONObject().apply { put("url", url); put("method", "GET") }
            val res = httpRequest(req.toString())
            return try { JSONObject(res).optString("data") } catch (e: Exception) { "" }
        }

        /**
         * MusicFree 插件的完整 HTTP 请求。
         * @param reqJson {url, method, headers:{}, body, timeout?}
         * @return {status:int, data:string, headers:{}, ok:boolean} 的 JSON 字面量
         */
        @JavascriptInterface
        fun httpRequest(reqJson: String?): String {
            if (reqJson.isNullOrBlank()) return """{"status":0,"data":"","headers":{},"ok":false}"""
            try {
                val req = JSONObject(reqJson)
                val url = req.optString("url")
                if (url.isBlank()) return """{"status":0,"data":"","headers":{},"ok":false}"""
                val method = req.optString("method", "GET").uppercase()
                val timeout = req.optInt("timeout", 20_000).coerceIn(1_000, 60_000)
                var connection: HttpURLConnection? = null
                try {
                    connection = URL(url).openConnection() as HttpURLConnection
                    connection.connectTimeout = timeout
                    connection.readTimeout = timeout
                    connection.requestMethod = method
                    connection.instanceFollowRedirects = true
                    if (!connection.requestProperties.containsKey("User-Agent")) {
                        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36")
                    }
                    req.optJSONObject("headers")?.let { headers ->
                        headers.keys().forEach { key -> connection.setRequestProperty(key, headers.optString(key)) }
                    }
                    val body = req.optString("body")
                    if (body.isNotEmpty() && method != "GET" && method != "HEAD") {
                        connection.doOutput = true
                        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    }
                    val status = connection.responseCode
                    val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                    // 部分脚本（如酷狗）显式带 Accept-Encoding: gzip，HttpURLConnection 不会自动解压，
                    // 需按 Content-Encoding 手动解开，否则拿到的是乱码导致 JSON 解析失败。
                    val encoding = connection.contentEncoding.orEmpty().lowercase()
                    val data = stream?.let { raw ->
                        val decoded = when {
                            encoding.contains("gzip") -> java.util.zip.GZIPInputStream(raw)
                            encoding.contains("deflate") -> java.util.zip.InflaterInputStream(raw)
                            else -> raw
                        }
                        decoded.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    } ?: ""
                    val respHeaders = JSONObject()
                    connection.headerFields.forEach { (k, v) ->
                        if (k != null && v.isNotEmpty()) respHeaders.put(k, v.joinToString(", "))
                    }
                    val out = JSONObject()
                    out.put("status", status)
                    out.put("data", data)
                    out.put("headers", respHeaders)
                    out.put("ok", status in 200..299)
                    return out.toString()
                } finally {
                    connection?.disconnect()
                }
            } catch (e: Exception) {
                AppLogger.error(context.applicationContext, TAG, "插件 HTTP 请求失败", e)
                return JSONObject().apply {
                    put("status", 0); put("data", ""); put("headers", JSONObject()); put("ok", false)
                    put("error", e.message.orEmpty())
                }.toString()
            }
        }

        /**
         * 异步 HTTP：交给后台线程池执行，完成后切回主线程调用 JS 全局分发器。
         * 让脚本的 Promise.all 真正并发（酷我榜单详情需并发 160 个请求，同步桥接会串行超时）。
         * @param reqJson 与 httpRequest 相同的请求 JSON
         * @param callbackId JS 侧分配，用于匹配 Promise 的 resolve
         */
        @JavascriptInterface
        fun httpRequestAsync(reqJson: String?, callbackId: Int) {
            HTTP_POOL.execute {
                val result = httpRequest(reqJson)
                mainHandler.post {
                    if (destroyed) return@post
                    val webView = webViewRef.get() ?: return@post
                    val quoted = JSONObject.quote(result)
                    try {
                        webView.evaluateJavascript(
                            "window.__ceruHttpResolve && window.__ceruHttpResolve($callbackId, $quoted);",
                            null,
                        )
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    private const val TEMPLATE = """
(function () {
  const module = { exports: {} };
  const exports = module.exports;
  const noop = function () { return null; };
  const sdk = new Proxy({}, { get: function () { return noop; } });
  const require = function (name) { return sdk; };
  const console = {
    log: function () { __BRIDGE__.log(Array.from(arguments).join(' ')); },
    error: function () { __BRIDGE__.log(Array.from(arguments).join(' ')); }
  };
  const ceru = {
    http: function (url) { return __BRIDGE__.http(String(url)); },
    log: function (message) { __BRIDGE__.log(String(message)); }
  };
  try {
__CODE__
__TAIL__
  } catch (e) {
    __BRIDGE__.reject(String((e && e.stack) || e));
  }
})();
"""

    /**
     * MusicFree 插件专用模板：注入 UMD 库并映射 require。
     * 关键点：所有网络请求走 Bridge（WebView about:blank 有 CORS 限制，不能直接 fetch）。
     */
    private const val MF_TEMPLATE = """
__LIBS__
(function () {
  const module = { exports: {} };
  const exports = module.exports;
  const __BRIDGE__REF = __BRIDGE__;
  const console = {
    log: function () { __BRIDGE__REF.log(Array.from(arguments).map(String).join(' ')); },
    error: function () { __BRIDGE__REF.log(Array.from(arguments).map(String).join(' ')); },
    warn: function () { __BRIDGE__REF.log(Array.from(arguments).map(String).join(' ')); },
    info: function () { __BRIDGE__REF.log(Array.from(arguments).map(String).join(' ')); }
  };

  // ---- axios polyfill（走原生网络栈，支持 params/headers/body，返回 Promise）----
  function __appendParams(url, params) {
    if (!params) return url;
    var parts = [];
    Object.keys(params).forEach(function (k) {
      var v = params[k];
      if (v === undefined || v === null) return;
      if (Array.isArray(v)) { v.forEach(function (x) { parts.push(encodeURIComponent(k) + '=' + encodeURIComponent(x)); }); }
      else parts.push(encodeURIComponent(k) + '=' + encodeURIComponent(v));
    });
    if (!parts.length) return url;
    return url + (url.indexOf('?') >= 0 ? '&' : '?') + parts.join('&');
  }
  function __parseData(text) {
    try { return JSON.parse(text); } catch (e) { return text; }
  }
  // 异步 HTTP 回调分发：Kotlin 后台线程执行完请求后调用 window.__ceruHttpResolve(id, raw)。
  // 用 id 匹配 Promise，使 Promise.all 真正并发（同步桥接会串行导致榜单详情超时）。
  var __httpCallbacks = {};
  var __httpSeq = 0;
  window.__ceruHttpResolve = function (id, raw) {
    var cb = __httpCallbacks[id];
    if (!cb) return;
    delete __httpCallbacks[id];
    cb(raw);
  };
  function __doRequest(method, url, data, config) {
    config = config || {};
    var finalUrl = __appendParams(url, config.params);
    var req = { url: finalUrl, method: method, headers: config.headers || {}, timeout: config.timeout || 20000 };
    if (data !== undefined && data !== null) {
      if (typeof data === 'string') req.body = data;
      else { req.body = JSON.stringify(data); req.headers = Object.assign({ 'Content-Type': 'application/json' }, req.headers); }
    }
    return new Promise(function (resolve, reject) {
      var id = ++__httpSeq;
      __httpCallbacks[id] = function (raw) {
        var res;
        try { res = JSON.parse(raw || '{}'); } catch (e) { res = { status: 0, data: '', ok: false }; }
        var result = {
          data: __parseData(res.data == null ? '' : res.data),
          status: res.status || 0,
          statusText: res.ok ? 'OK' : 'Error',
          headers: res.headers || {},
          config: config
        };
        if (!res.ok) {
          var err = new Error('HTTP ' + result.status);
          err.response = result;
          reject(err);
        } else resolve(result);
      };
      try { __BRIDGE__REF.httpRequestAsync(JSON.stringify(req), id); }
      catch (e) { delete __httpCallbacks[id]; reject(e); }
    });
  }
  function __request(method, url, data, config) {
    return __doRequest(method, url, data, config);
  }
  // axios 本身是函数：axios({method,url,params,data,headers})，同时挂 .get/.post 等
  var axios = function (config) {
    config = config || {};
    return __request((config.method || 'GET').toUpperCase(), config.url, config.data, config);
  };
  axios.get = function (url, config) { return __request('GET', url, undefined, config); };
  axios.delete = function (url, config) { return __request('DELETE', url, undefined, config); };
  axios.head = function (url, config) { return __request('HEAD', url, undefined, config); };
  axios.post = function (url, data, config) { return __request('POST', url, data, config); };
  axios.put = function (url, data, config) { return __request('PUT', url, data, config); };
  axios.patch = function (url, data, config) { return __request('PATCH', url, data, config); };
  axios.request = function (config) { return axios(config); };
  axios.create = function () { return axios; };
  axios.defaults = {};
  axios.interceptors = { request: { use: function () {} }, response: { use: function () {} } };
  axios.default = axios;
  axios.all = function (arr) { return Promise.all(arr); };
  axios.spread = function (fn) { return function (arr) { return fn.apply(null, arr); }; };

  // ---- cheerio polyfill（基于 DOMParser，覆盖 load/选择器/children/text/attr/find/each/get/map）----
  function __cheerioLoad(html) {
    var doc = new DOMParser().parseFromString(String(html), 'text/html');
    // cheerio 的元素 tagName 是小写；DOMParser 对 HTML 文档返大写（H2/UL/LI）。
    // 部分脚本（如网易云榜单）用 c.tagName == 'h2' 判断分组，需遮蔽为小写。
    try {
      var all = doc.querySelectorAll('*');
      for (var ti = 0; ti < all.length; ti++) {
        (function (el) {
          try { Object.defineProperty(el, 'tagName', { get: function () { return el.localName; }, configurable: true }); }
          catch (e) {}
        })(all[ti]);
      }
    } catch (e) {}
    function wrap(nodes) {
      var api = {
        length: nodes.length,
        each: function (fn) { nodes.forEach(function (n, i) { fn.call(n, i, n); }); return api; },
        // cheerio 的 map 返回对象带 .toArray()；网易云榜单脚本依赖它。
        map: function (fn) {
          var arr = nodes.map(function (n, i) { return fn.call(n, i, n); });
          arr.toArray = function () { return arr; };
          return arr;
        },
        toArray: function () { return nodes.slice(); },
        get: function (i) { return i === undefined ? nodes : nodes[i]; },
        text: function () { return nodes.map(function (n) { return n.textContent || ''; }).join(''); },
        html: function () { return nodes.map(function (n) { return n.innerHTML || ''; }).join(''); },
        attr: function (name, value) {
          if (value === undefined) return nodes.length ? nodes[0].getAttribute(name) : undefined;
          nodes.forEach(function (n) { n.setAttribute(name, value); }); return api;
        },
        children: function (sel) {
          var out = [];
          nodes.forEach(function (n) {
            Array.from(n.children).forEach(function (c) { if (!sel || c.matches && c.matches(sel)) out.push(c); });
          });
          return wrap(out);
        },
        find: function (sel) {
          var out = [];
          nodes.forEach(function (n) { Array.from(n.querySelectorAll(sel)).forEach(function (c) { out.push(c); }); });
          return wrap(out);
        },
        parent: function () {
          var out = [];
          nodes.forEach(function (n) { if (n.parentElement) out.push(n.parentElement); });
          return wrap(out);
        },
        first: function () { return wrap(nodes.length ? [nodes[0]] : []); },
        last: function () { return wrap(nodes.length ? [nodes[nodes.length - 1]] : []); },
        eq: function (i) { return wrap(i >= 0 && i < nodes.length ? [nodes[i]] : []); },
        contents: function () {
          var out = [];
          nodes.forEach(function (n) { Array.from(n.childNodes).forEach(function (c) { out.push(c); }); });
          return wrap(out);
        }
      };
      // cheerio 包装对象可迭代：脚本常用 `for (let c of $(sel).children())`。
      // 缺失时 for...of 抛 "not iterable"，导致 getTopLists 等整段解析失败（网易云榜单即此因）。
      api[Symbol.iterator] = function () {
        var i = 0;
        return {
          next: function () {
            return i < nodes.length
              ? { value: nodes[i++], done: false }
              : { value: undefined, done: true };
          }
        };
      };
      return api;
    }
    return function (selector, ctx) {
      if (typeof selector === 'string') {
        try { return wrap(Array.from((ctx && ctx.querySelectorAll ? ctx : doc).querySelectorAll(selector))); }
        catch (e) { return wrap([]); }
      }
      if (selector && selector.nodeType) return wrap([selector]);
      return wrap([]);
    };
  }
  var cheerio = {
    load: __cheerioLoad,
    html: function (html) { return __cheerioLoad(html)('html'); }
  };

  // ---- require 映射 ----
  function __require(name) {
    switch (name) {
      case 'axios': return axios;
      case 'cheerio': return cheerio;
      case 'crypto-js': return (typeof CryptoJS !== 'undefined') ? CryptoJS : sdk;
      case 'he': return (typeof he !== 'undefined') ? he : sdk;
      case 'dayjs': return (typeof dayjs !== 'undefined') ? dayjs : sdk;
      case 'qs': return (typeof Qs !== 'undefined') ? Qs : sdk;
      case 'big-integer': return (typeof bigInt !== 'undefined') ? bigInt : sdk;
      default: return sdk;
    }
  }
  var noop = function () { return null; };
  var sdk = new Proxy({}, { get: function () { return noop; } });
  var require = __require;
  var ceru = {
    http: function (url) { return __BRIDGE__REF.http(String(url)); },
    log: function (message) { __BRIDGE__REF.log(String(message)); }
  };
  try {
__CODE__
__TAIL__
  } catch (e) {
    __BRIDGE__REF.reject(String((e && e.stack) || e));
  }
})();
"""
}
