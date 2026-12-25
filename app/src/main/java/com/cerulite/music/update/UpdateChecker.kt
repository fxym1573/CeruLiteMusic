package com.cerulite.music.update

import android.content.Context
import android.os.Build
import android.util.Log
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * 检查 GitHub Releases 是否有更新版本（对齐 ClashMeta 的 UpdateChecker，改用 HttpURLConnection）。
 *
 * 使用 GitHub REST API (/releases/latest) 获取最新非预发布版本，tag 形如 "vX.Y.Z"。
 * 仓库：fxym1573/CeruLiteMusic（release 由 CI 上传 APK asset）。
 *
 * 国内网络兼容策略：
 * - 直连 api.github.com 立即发起，不与代理抢启动；动态清单加载后只并发少量代理（上次成功线路优先），
 *   任一成功即取消其余请求；全部失败再短超时重试一轮。
 * - 代理返回的结果必须经过严格校验：tag 合法、APK 下载地址属于 GitHub 官方域、且带官方 sha256 digest。
 * - 成功结果缓存 7 天；全网失败时回退缓存并标记 [Result.fromCache]，避免直接报错。
 */
object UpdateChecker {
    private const val TAG = "UpdateChecker"
    private const val RELEASE_API_PATH = "repos/fxym1573/CeruLiteMusic/releases/latest"
    private const val LATEST_RELEASE_API = "https://api.github.com/$RELEASE_API_PATH"
    private const val USER_AGENT = "CeruLiteMusic/${com.cerulite.music.BuildConfig.VERSION_NAME}"
    private const val FIRST_REQUEST_TIMEOUT_MS = 6_000L
    private const val FIRST_TOTAL_TIMEOUT_MS = 9_000L
    private const val RETRY_REQUEST_TIMEOUT_MS = 4_000L
    private const val RETRY_TOTAL_TIMEOUT_MS = 6_000L
    private const val MAX_API_PROXIES = 6
    private const val CACHE_FILE = "update_latest_release.json"
    private const val CACHE_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
    private const val PREFS_NAME = "update_api_proxy"
    private const val KEY_LAST_PROXY = "last_proxy"

    private val TAG_NAME = Regex("^v?\\d+(\\.\\d+)*$")
    private val SHA256_HEX = Regex("^[0-9a-fA-F]{64}$")
    private val TRUSTED_DOWNLOAD_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
    )

    data class Result(
        val tag: String,
        val version: String,
        val url: String,
        val publishedAt: String,
        val body: String,
        val changes: String,
        val downloadUrl: String,
        val downloadName: String,
        /** GitHub Release asset 官方 SHA-256（小写十六进制，空串表示未提供）。 */
        val sha256: String = "",
        /** 是否为网络不可用时回退的缓存结果。 */
        val fromCache: Boolean = false,
    )

    suspend fun checkLatest(context: Context): Result = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val cache = cacheFile(appContext)
        val cached = if (cache.isFile && System.currentTimeMillis() - cache.lastModified() < CACHE_MAX_AGE_MS) {
            runCatching { parseRelease(String(cache.readBytes(), Charsets.UTF_8)).copy(fromCache = true) }.getOrNull()
        } else {
            null
        }

        val started = System.currentTimeMillis()
        var fresh = raceFresh(appContext, FIRST_REQUEST_TIMEOUT_MS, FIRST_TOTAL_TIMEOUT_MS, MAX_API_PROXIES)
        if (fresh == null) {
            AppLogger.verbose(appContext, TAG, "首轮检查更新全部失败，短超时重试")
            fresh = raceFresh(appContext, RETRY_REQUEST_TIMEOUT_MS, RETRY_TOTAL_TIMEOUT_MS, 3)
        }
        Log.d(TAG, "checkLatest ${System.currentTimeMillis() - started}ms ok=${fresh != null} cached=${cached != null}")

        if (fresh != null) {
            // 只缓存经过校验的规范化字段，不落盘代理的原始响应
            runCatching { cache.writeText(serializeResult(fresh), Charsets.UTF_8) }
            fresh
        } else {
            cached ?: throw Exception("无法连接 GitHub，且无可用缓存")
        }
    }

    private fun serializeResult(r: Result): String = JSONObject().apply {
        put("tag_name", r.tag)
        put("html_url", r.url)
        put("published_at", r.publishedAt)
        put("body", r.body)
        put(
            "assets",
            JSONArray().put(
                JSONObject().apply {
                    put("name", r.downloadName)
                    put("browser_download_url", r.downloadUrl)
                    put("digest", "sha256:${r.sha256}")
                },
            ),
        )
    }.toString()

    /**
     * 直连立即发起，不等动态清单；清单加载后只并发少量代理（上次成功的线路优先）。
     * 任一结果通过校验即返回并取消其余请求，保证直连可用时没有额外延迟。
     */
    private suspend fun raceFresh(
        context: Context,
        requestTimeoutMs: Long,
        totalTimeoutMs: Long,
        proxyLimit: Int,
    ): Result? = coroutineScope {
        val appContext = context.applicationContext
        val channel = Channel<Pair<String, String>>(Channel.UNLIMITED)
        val directDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(requestTimeoutMs)
        launch {
            val text = fetchJson(LATEST_RELEASE_API, directDeadline)
            if (text != null) channel.send("" to text)
        }
        launch {
            val nodes = runCatching { MirrorHubSource.load(appContext) }.getOrDefault(emptyList())
            val proxies = orderProxies(appContext, nodes).take(proxyLimit)
            val proxyDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(requestTimeoutMs)
            for (node in proxies) {
                launch {
                    val text = fetchJson(MirrorSelector.buildUrl(node, LATEST_RELEASE_API), proxyDeadline)
                    if (text != null) channel.send(node to text)
                }
            }
        }
        try {
            withTimeout(totalTimeoutMs) {
                for (i in 0..proxyLimit) {
                    val (source, text) = channel.receive()
                    val parsed = runCatching { parseRelease(text) }.getOrNull()
                    if (parsed == null) {
                        AppLogger.verbose(appContext, TAG, "忽略无效 Release 响应: ${source.ifEmpty { "direct" }}")
                        continue
                    }
                    if (source.isNotEmpty()) {
                        AppLogger.verbose(appContext, TAG, "经代理 $source 获取 Release 元数据成功")
                        rememberApiProxy(appContext, source)
                    }
                    return@withTimeout parsed
                }
                null
            }
        } catch (_: TimeoutCancellationException) {
            null
        } finally {
            coroutineContext.cancelChildren()
        }
    }

    /** 把上次成功代理 API 的节点排到最前，其余保持动态清单顺序。 */
    private fun orderProxies(context: Context, nodes: List<String>): List<String> {
        val last = apiProxyPrefs(context).getString(KEY_LAST_PROXY, null).orEmpty()
        val distinct = nodes.distinct().filter { it.isNotBlank() }
        return distinct.sortedByDescending { it == last }
    }

    private fun rememberApiProxy(context: Context, node: String) {
        apiProxyPrefs(context).edit().putString(KEY_LAST_PROXY, node).apply()
    }

    private fun apiProxyPrefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun fetchJson(url: String, requestDeadlineNanos: Long): String? {
        val remainingMs = TimeUnit.NANOSECONDS.toMillis(requestDeadlineNanos - System.nanoTime())
        if (remainingMs <= 0L) return null
        val timeout = remainingMs.toInt().coerceAtLeast(1)
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(url).openConnection() as HttpURLConnection
            connection.apply {
                requestMethod = "GET"
                connectTimeout = timeout
                readTimeout = timeout
                useCaches = false
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", USER_AGENT)
            }
            if (connection.responseCode !in 200..299) return null
            val text = connection.inputStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            if (text.isNullOrBlank()) null else text
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    /** 校验下载 URL 是否属于 GitHub 官方域，防止代理篡改 APK 地址指向外部站点。 */
    internal fun isTrustedDownloadUrl(url: String): Boolean = try {
        val parsed = URL(url)
        parsed.protocol.equals("https", ignoreCase = true) &&
            parsed.host.lowercase(Locale.ROOT) in TRUSTED_DOWNLOAD_HOSTS
    } catch (_: Exception) {
        false
    }

    private fun parseRelease(text: String): Result {
        val json = JSONObject(text)
        val tag = json.optString("tag_name").orEmpty()
        if (!TAG_NAME.matches(tag)) throw IllegalArgumentException("Invalid tag_name")
        val rawBody = json.optString("body").orEmpty()
        val cleaned = cleanBody(rawBody)
        val changes = extractChanges(rawBody).ifBlank { cleaned }
        val apk = pickVerifiedApk(json.optJSONArray("assets"))
            ?: throw IllegalArgumentException("No verified APK asset")
        return Result(
            tag = tag,
            version = tag.removePrefix("v").removePrefix("V"),
            url = json.optString("html_url").orEmpty(),
            publishedAt = formatPublishedAt(json.optString("published_at").orEmpty()),
            body = cleaned,
            changes = changes,
            downloadUrl = apk.first,
            downloadName = apk.second,
            sha256 = apk.third,
        )
    }

    /**
     * 按设备 ABI 选择 release 中的 APK asset：精确 ABI -> universal -> 任意非 v7a。
     * 只接受 GitHub 官方域 URL 且带合法 sha256 digest 的 asset，避免不可信代理注入下载源。
     */
    private fun pickVerifiedApk(assets: JSONArray?): Triple<String, String, String>? {
        if (assets == null) return null
        val apks = mutableListOf<Triple<String, String, String>>()
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name").orEmpty()
            val url = asset.optString("browser_download_url").orEmpty()
            if (!name.endsWith(".apk", ignoreCase = true) || !isTrustedDownloadUrl(url)) continue
            val sha = asset.optString("digest").orEmpty()
                .removePrefix("sha256:")
                .lowercase(Locale.ROOT)
            if (!SHA256_HEX.matches(sha)) continue
            apks.add(Triple(url, name, sha))
        }
        if (apks.isEmpty()) return null
        for (abi in Build.SUPPORTED_ABIS) {
            apks.firstOrNull { it.second.contains(abi, ignoreCase = true) }?.let { return it }
        }
        apks.firstOrNull { it.second.contains("universal", ignoreCase = true) }?.let { return it }
        return apks.firstOrNull { !it.second.contains("armeabi-v7a", ignoreCase = true) } ?: apks.first()
    }

    /**
     * 比较两个点分数字版本（如 1.0 vs 1.1），仅当 [remote] 严格新于 [local] 时返回 true。
     * 忽略非数字后缀（.Meta / -rc1 / .debug 等）；无法解析时返回 false 避免误报。
     */
    fun isNewer(remote: String, local: String): Boolean {
        val r = parse(remote) ?: return false
        val l = parse(local) ?: return false
        for (i in 0 until maxOf(r.size, l.size)) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv > lv) return true
            if (rv < lv) return false
        }
        return false
    }

    /** 把 GitHub 的 ISO 8601 发布时间（如 2025-01-15T10:30:00Z）格式化为 yyyy-MM-dd HH:mm。 */
    private fun formatPublishedAt(raw: String): String {
        if (raw.isBlank()) return "未知"
        return try {
            val normalized = if (raw.length >= 20) raw.substring(0, 19) + "Z" else raw
            val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val date = parser.parse(normalized) ?: return raw
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(date)
        } catch (e: Exception) {
            raw
        }
    }

    /** 去掉 GitHub 自动生成的 "**Full Changelog**: <url>" 行。 */
    private fun cleanBody(body: String): String = body.lineSequence()
        .filterNot { it.trimStart().startsWith("**Full Changelog**") }
        .joinToString("\n")
        .trim()

    /** 只取 "What's Changed" / "发生了什么变化" 段落，去掉 markdown 标题与作者/链接尾巴。 */
    private fun extractChanges(body: String): String {
        val result = mutableListOf<String>()
        var inSection = false
        for (rawLine in body.lineSequence()) {
            val line = rawLine.trim()
            if (line.startsWith("## ")) {
                if (inSection) break
                val heading = line.removePrefix("## ").trim()
                inSection = heading.equals("What's Changed", ignoreCase = true) || heading == "发生了什么变化"
                continue
            }
            if (!inSection || line.isEmpty()) continue
            val text = if (line.startsWith("* ")) line.removePrefix("* ").trim() else line
            val title = text.substringBefore("作者：")
                .substringBefore(" by @")
                .trim()
                .trimEnd('，', ',')
            result.add("• $title")
        }
        return result.joinToString("\n").trim()
    }

    /** 取版本字符串开头的数字段，遇第一个非数字段停止。 */
    private fun parse(version: String): List<Int>? {
        val core = version.trim().substringBefore('-')
        if (core.isEmpty()) return null
        val parts = mutableListOf<Int>()
        for (segment in core.split('.')) {
            val number = segment.toIntOrNull() ?: break
            parts.add(number)
        }
        return if (parts.isEmpty()) null else parts
    }

    private fun cacheFile(context: Context) = File(context.filesDir, CACHE_FILE)
}
