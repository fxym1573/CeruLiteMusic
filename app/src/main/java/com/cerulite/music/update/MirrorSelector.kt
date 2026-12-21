package com.cerulite.music.update

import android.content.Context
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * GitHub 下载加速镜像的选择与测速（对齐 ClashMeta / CeruMusic 的 autoUpdate.ts）。
 * - 直连固定第一，其余可用镜像按 RTT 升序，超时的放末尾
 * - HEAD 优先（省流量），非 2xx 才降级 GET + Range: bytes=0-0 取首字节
 * - 拿到任意 HTTP 响应即视为链路可达（404/403 说明代理服务本身活着）
 * - HEAD 与降级 GET 共享同一个 6 秒绝对截止时间，降级不会让耗时翻倍
 * - 下载时把选中的镜像前缀拼到原始 Release URL 前（gh-proxy 风格）
 */
object MirrorSelector {
    private const val TAG = "MirrorSelector"
    private const val PROBE_TIMEOUT_MS = 6000L
    private const val PROBE_CONCURRENCY = 12
    private const val USER_AGENT = "CeruLiteMusic/${com.cerulite.music.BuildConfig.VERSION_NAME}"

    /** 镜像池（gh-proxy 风格：前缀 + 原始 URL），来自 CeruMusic update-server 权威列表。 */
    private val MIRRORS = listOf(
        "https://v4.gh-proxy.org/",
        "https://github.cnxiaobai.com/",
        "https://ghproxy.mirror.skybyte.me/",
        "https://30006000.xyz/",
        "https://gh.39.al/",
        "https://git.40609891.xyz/",
        "https://gh.noki.icu/",
        "https://gh.nxnow.top/",
        "https://github.chenc.dev/",
        "https://ghproxy.cn/",
        "https://g.blfrp.cn/",
        "https://ghproxy.monkeyray.net/",
        "https://gh.aaa.team/",
        "https://gh-proxy.com/",
    )

    /** 探测目标：GitHub 上的一个小文件，拼接方式与真实下载一致。 */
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

    /** 并发探测直连 + 镜像的 RTT。第一个固定是直连，其余可用镜像按 RTT 升序，超时的放末尾。 */
    suspend fun probeAll(context: Context): List<Mirror> = withContext(Dispatchers.IO) {
        val all = listOf("") + MIRRORS
        val results = all.map { mirror ->
            async { probeLimiter.withPermit { probe(mirror) } }
        }.awaitAll()

        val direct = results.first()
        val others = results.drop(1)
        val sorted = listOf(direct) +
            others.filter { it.latencyMs != null }.sortedBy { it.latencyMs!! } +
            others.filter { it.latencyMs == null }

        AppLogger.verbose(
            context.applicationContext, TAG,
            "probe done -> ${sorted.joinToString { "${it.url.ifEmpty { "direct" }}=${it.latencyMs ?: "timeout"}ms" }}",
        )
        sorted
    }

    /** 探测单个镜像：HEAD 优先，非 2xx 降级 GET + Range 首字节，共享同一绝对截止时间。 */
    private fun probe(mirror: String): Mirror {
        val url = buildUrl(mirror, PROBE_TARGET)
        val started = System.currentTimeMillis()
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(PROBE_TIMEOUT_MS)
        var connection: HttpURLConnection? = null
        return try {
            var request = openConnection(url, "HEAD", deadline)
            connection = request
            if (request.responseCode !in 200..299) {
                connection.disconnect()
                request = openConnection(url, "GET", deadline)
                connection = request
                request.setRequestProperty("Range", "bytes=0-0")
                // 触发请求
                request.responseCode
            }
            // 读到首字节即可，有的代理忽略 Range 返回整文件，不读完。
            try { connection.inputStream?.read() } catch (_: Exception) {}
            Mirror(mirror, System.currentTimeMillis() - started)
        } catch (e: Exception) {
            Mirror(mirror, null)
        } finally {
            connection?.disconnect()
        }
    }

    /** 建立连接并用剩余绝对时间设置 connect/read 超时，保证 HEAD+GET 共享总时限。 */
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
