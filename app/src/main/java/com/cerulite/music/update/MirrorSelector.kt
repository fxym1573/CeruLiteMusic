package com.cerulite.music.update

import android.content.Context
import android.util.Log
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * GitHub 下载加速镜像的选择与测速。
 * - 节点池 = MirrorHub 动态清单（验签后全量使用，失败回退内置快照）+ 少量长期兜底镜像，去重合并
 * - 直连固定第一，其余可用镜像按 RTT 升序，超时的放末尾
 * - GET + Range 读取首块并校验内容不是 HTML 落地页，过滤「假活」节点
 * - 所有探测共享同一个 2.5 秒绝对截止时间，不限制节点条数，清单变大也不会拖长测速
 * - 下载时把选中的镜像前缀拼到原始 Release URL 前（通用前缀代理）
 */
object MirrorSelector {
    private const val TAG = "MirrorSelector"
    private const val PROBE_TIMEOUT_MS = 2500L
    private const val PROBE_CONCURRENCY = 24
    private const val USER_AGENT = "CeruLiteMusic/${com.cerulite.music.BuildConfig.VERSION_NAME}"

    /** 长期兜底镜像：MirrorHub 动态清单不可用时使用，或与动态节点去重合并。 */
    private val FALLBACK_MIRRORS = listOf(
        "https://v4.gh-proxy.org/",
        "https://hk.gh-proxy.org/",
        "https://gh-proxy.com/",
        "https://gh-proxy.org/",
    )

    /** 探测目标：GitHub 上的一个小文本文件，拼接方式与真实 APK 下载一致。 */
    private const val PROBE_TARGET =
        "https://raw.githubusercontent.com/MetaCubeX/ClashMetaForAndroid/main/README.md"

    data class Mirror(
        val url: String,       // 镜像前缀，空串 = GitHub 直连
        val latencyMs: Long?,  // null = 超时/不可用
    ) {
        val isDirect: Boolean get() = url.isEmpty()
    }

    private val probeLimiter = Semaphore(PROBE_CONCURRENCY)

    /** 把镜像前缀与原始下载 URL 拼成可直接下载的地址。 */
    fun buildUrl(mirror: String, originalUrl: String): String {
        if (mirror.isBlank()) return originalUrl
        val base = if (mirror.endsWith("/")) mirror else "$mirror/"
        return base + originalUrl
    }

    /** 并发探测直连 + 节点池的 RTT。第一个固定是直连，其余可用镜像按 RTT 升序，超时的放末尾。 */
    suspend fun probeAll(context: Context): List<Mirror> = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val appContext = context.applicationContext
        val dynamic = MirrorHubSource.load(appContext)
        val loadMs = System.currentTimeMillis() - started
        val hosts = HashSet<String>()
        val candidates = ArrayList<String>()
        for (mirror in dynamic + FALLBACK_MIRRORS) {
            val host = mirror.trim().trimEnd('/').lowercase(Locale.ROOT)
            if (hosts.add(host)) candidates.add(mirror)
        }
        AppLogger.verbose(appContext, TAG, "candidates=${candidates.size} (dynamic=${dynamic.size})")

        val probeDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(PROBE_TIMEOUT_MS)
        val all = listOf("") + candidates
        val results = all.map { mirror ->
            async { probeLimiter.withPermit { probe(mirror, probeDeadline) } }
        }.awaitAll()

        val direct = results.first()
        val others = results.drop(1)
        val sorted = listOf(direct) +
            others.filter { it.latencyMs != null }.sortedBy { it.latencyMs!! } +
            others.filter { it.latencyMs == null }

        Log.d(
            TAG,
            "probeAll total=${System.currentTimeMillis() - started}ms load=${loadMs}ms probe=${System.currentTimeMillis() - started - loadMs}ms candidates=${candidates.size} ok=${sorted.count { it.latencyMs != null }}",
        )
        AppLogger.verbose(
            appContext, TAG,
            "probe done -> ${sorted.joinToString { "${it.url.ifEmpty { "direct" }}=${it.latencyMs ?: "timeout"}ms" }}",
        )
        sorted
    }

    /** 探测单个镜像：GET + Range 读取首块，非 2xx 或返回 HTML 落地页均判不可用。 */
    private fun probe(mirror: String, deadlineNanos: Long): Mirror {
        val url = buildUrl(mirror, PROBE_TARGET)
        val started = System.currentTimeMillis()
        var connection: HttpURLConnection? = null
        return try {
            val request = openConnection(url, "GET", deadlineNanos)
            connection = request
            request.setRequestProperty("Range", "bytes=0-255")
            if (request.responseCode !in 200..299) return Mirror(mirror, null)
            val buffer = ByteArray(256)
            val read = try { request.inputStream.use { it.read(buffer) } } catch (_: Exception) { -1 }
            if (read <= 0) return Mirror(mirror, null)
            val head = String(buffer, 0, read, Charsets.UTF_8).lowercase(Locale.ROOT)
            if (head.contains("<!doctype html") || head.contains("<html") || head.contains("<head")) {
                return Mirror(mirror, null)
            }
            Mirror(mirror, System.currentTimeMillis() - started)
        } catch (_: Exception) {
            Mirror(mirror, null)
        } finally {
            connection?.disconnect()
        }
    }

    /** 建立连接并用剩余绝对时间设置 connect/read 超时。 */
    private fun openConnection(url: String, method: String, deadlineNanos: Long): HttpURLConnection {
        val remainingMs = maxOf(1L, TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime()))
        return (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = remainingMs.toInt().coerceAtLeast(1)
            readTimeout = remainingMs.toInt().coerceAtLeast(1)
            useCaches = false
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
        }
    }
}
