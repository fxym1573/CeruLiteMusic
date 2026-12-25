package com.cerulite.music.update

import android.content.Context
import android.util.Base64
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * MirrorHub（https://github.com/mihsian77/MirrorHub）动态节点源。
 *
 * - 拉取 active-nodes.json + active-nodes.sig，用内置纯 Kotlin Ed25519 验签后使用（无第三方依赖、全 API 兼容）；
 *   优先直连，失败时用 bootstrap 节点代理拉取；验签失败一律拒绝，回退缓存或内置快照。
 * - 缓存验签通过的清单 6 小时（一个巡检周期以上），避免每次更新都请求远端。
 */
object MirrorHubSource {
    private const val TAG = "MirrorHubSource"
    private const val SCHEMA_VERSION = "1"
    private const val CACHE_MAX_AGE_MS = 6L * 60 * 60 * 1000
    private const val FETCH_TIMEOUT_MS = 4500L
    private const val TOTAL_TIMEOUT_MS = 10_000L
    private const val CACHE_FILE = "mirrorhub_active_nodes.json"
    private const val USER_AGENT = "CeruLiteMusic/${com.cerulite.music.BuildConfig.VERSION_NAME}"

    private const val MANIFEST_URL =
        "https://raw.githubusercontent.com/mihsian77/MirrorHub/main/active-nodes.json"
    private const val PUBLIC_KEY_BASE64 = "AZa3BeVVwumqkH5UztaF26bBNubH02t4SBAdMef3HYg="

    /** MirrorHub 要求的来源声明，必须在用户可见 UI 中展示。 */
    const val ATTRIBUTION_TEXT = "节点由 MirrorHub 提供"
    const val ATTRIBUTION_URL = "https://github.com/mihsian77/MirrorHub"

    /** bootstrap 节点：仅用于直连 raw.githubusercontent.com 失败时拉取清单，不作为下载节点池。 */
    private val BOOTSTRAP_NODES = listOf(
        "hk.gh-proxy.org",
        "gp.871201.xyz",
        "github.788787.xyz",
        "proxy.baguoyuyan.com",
        "hub.ddayh.com",
        "gh.404cafe.fun",
        "github.boringhex.top",
        "gh.shiina-rimo.cafe",
    )

    /** 发版时内置的 MirrorHub 在线节点快照（远端不可用时兜底）。 */
    private val BUILTIN_MIRRORS = listOf(
        "https://hk.gh-proxy.org/",
        "https://gp.871201.xyz/",
        "https://github.788787.xyz/",
        "https://proxy.baguoyuyan.com/",
        "https://hub.ddayh.com/",
        "https://github.880824.xyz/",
        "https://cdn.gh-proxy.com/",
        "https://gh.996986.xyz/",
        "https://github.ihnic.com/",
        "https://git.951959483.xyz/",
        "https://git.820828.xyz/",
        "https://gh.404cafe.fun/",
        "https://github.boringhex.top/",
        "https://v4.gh-proxy.org/",
        "https://gh-proxy.com/",
    )

    suspend fun load(context: Context): List<String> = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val cache = cacheFile(appContext)
        if (cache.isFile && System.currentTimeMillis() - cache.lastModified() < CACHE_MAX_AGE_MS) {
            val cached = runCatching { parseManifest(cache.readBytes()) }.getOrDefault(emptyList())
            if (cached.isNotEmpty()) {
                AppLogger.debug(appContext, TAG, "使用缓存节点 ${cached.size} 条")
                return@withContext cached
            }
        }

        val started = System.currentTimeMillis()
        val verified = fetchVerifiedManifest(appContext)
        AppLogger.debug(TAG, "load fetch=${System.currentTimeMillis() - started}ms verified=${verified != null}")
        if (verified != null) {
            val nodes = runCatching { parseManifest(verified) }.getOrDefault(emptyList())
            if (nodes.isNotEmpty()) {
                runCatching { cache.writeBytes(verified) }
                AppLogger.debug(appContext, TAG, "拉取并验签 MirrorHub 节点 ${nodes.size} 条")
                return@withContext nodes
            }
        }

        val stale = if (cache.isFile) runCatching { parseManifest(cache.readBytes()) }.getOrDefault(emptyList()) else emptyList()
        if (stale.isNotEmpty()) {
            AppLogger.warn(appContext, TAG, "远端不可用，回退缓存节点 ${stale.size} 条")
            return@withContext stale
        }
        AppLogger.warn(appContext, TAG, "回退内置快照 ${BUILTIN_MIRRORS.size} 条")
        BUILTIN_MIRRORS
    }

    /** 并发尝试直连与 bootstrap 代理拉取清单，只对先到的清单做 Ed25519 验签，避免多路并发验签占满 CPU。 */
    private suspend fun fetchVerifiedManifest(context: Context): ByteArray? = coroutineScope {
        val started = System.currentTimeMillis()
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TOTAL_TIMEOUT_MS)
        val entries = listOf("" to MANIFEST_URL) + BOOTSTRAP_NODES.map { node ->
            node to "https://$node/$MANIFEST_URL"
        }
        val channel = Channel<Triple<String, ByteArray, ByteArray>>(Channel.UNLIMITED)
        for ((node, baseUrl) in entries) {
            launch {
                val sigUrl = baseUrl.replace("active-nodes.json", "active-nodes.sig")
                val manifest = fetchBytes(baseUrl, deadline)
                val sig = manifest?.let { fetchBytes(sigUrl, deadline) }
                if (manifest != null && sig != null) channel.send(Triple(node, manifest, sig))
            }
        }
        try {
            withTimeout(TOTAL_TIMEOUT_MS) {
                repeat(entries.size) {
                    val (node, manifest, sig) = channel.receive()
                    val verifyStarted = System.currentTimeMillis()
                    if (verifyEd25519(manifest, sig)) {
                        AppLogger.debug(
                            TAG,
                            "清单拉取成功 via ${node.ifEmpty { "direct" }} total=${System.currentTimeMillis() - started}ms verify=${System.currentTimeMillis() - verifyStarted}ms",
                        )
                        if (node.isNotEmpty()) AppLogger.debug(context, TAG, "经代理 $node 拉取清单成功")
                        return@withTimeout manifest
                    }
                    AppLogger.warn(TAG, "清单验签失败: ${node.ifEmpty { "direct" }}")
                    AppLogger.error(context, TAG, "清单验签失败，拒绝使用: $MANIFEST_URL")
                }
                null
            }
        } catch (_: TimeoutCancellationException) {
            AppLogger.debug(TAG, "清单拉取超时 +${System.currentTimeMillis() - started}ms")
            null
        }
    }

    private fun verifyEd25519(manifest: ByteArray, signature: ByteArray): Boolean = try {
        val rawKey = Base64.decode(PUBLIC_KEY_BASE64, Base64.DEFAULT)
        val sigBytes = Base64.decode(String(signature, Charsets.UTF_8).trim(), Base64.DEFAULT)
        Ed25519Verifier.verify(rawKey, sigBytes, manifest)
    } catch (e: Exception) {
        AppLogger.warn(TAG, "verifyEd25519 exception: ${e.javaClass.name}: ${e.message}", e)
        false
    }

    private fun parseManifest(bytes: ByteArray): List<String> {
        val json = JSONObject(String(bytes, Charsets.UTF_8))
        if (json.optString("schema_version") != SCHEMA_VERSION) return emptyList()
        val arr = json.optJSONArray("nodes") ?: return emptyList()
        val result = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val node = arr.optJSONObject(i) ?: continue
            if (!node.optBoolean("verified", false)) continue
            val caps = node.optJSONArray("capabilities") ?: continue
            var supportsRelease = false
            for (c in 0 until caps.length()) {
                if (caps.optString(c).lowercase(Locale.ROOT) == "release") {
                    supportsRelease = true
                    break
                }
            }
            if (!supportsRelease) continue
            val domain = node.optString("domain").trim().trim('/')
            if (domain.isBlank() || !domain.contains('.')) continue
            result.add("https://$domain/")
        }
        return result.distinct()
    }

    private fun fetchBytes(url: String, deadlineNanos: Long): ByteArray? {
        val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime())
        if (remainingMs <= 0L) return null
        val timeout = minOf(FETCH_TIMEOUT_MS, remainingMs).toInt().coerceAtLeast(1)
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(url).openConnection() as HttpURLConnection
            connection.apply {
                requestMethod = "GET"
                connectTimeout = timeout
                readTimeout = timeout
                useCaches = false
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", USER_AGENT)
            }
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.use { it.readBytes() }
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun cacheFile(context: Context) = java.io.File(context.filesDir, CACHE_FILE)
}
