package com.cerulite.music.player

import android.content.Context
import android.net.Uri
import com.cerulite.music.data.JsPluginRepository
import com.cerulite.music.data.Song
import com.cerulite.music.data.SongRegistry
import com.cerulite.music.data.SongSource
import com.cerulite.music.data.PlayerSettings
import com.cerulite.music.data.QualityLabel
import com.cerulite.music.data.SourceQualityStore
import com.cerulite.music.data.plugin.v3.V3PlaybackFailure
import com.cerulite.music.data.plugin.v3.V3ResourceRef
import com.cerulite.music.util.AppLogger
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

class PlaybackResolveException(val failure: V3PlaybackFailure) : Exception(failure.message)

object PlaybackResolver {
    private data class CachedMedia(
        val url: String,
        val requestHeaders: String,
        val expiresAt: Long,
        val decryptKey: String = "",
        val actualQuality: String = "",
        val decryptFormat: String = "",
    )

    private val cache = ConcurrentHashMap<String, CachedMedia>()

    suspend fun resolve(
        context: Context,
        song: Song,
        qualityOverride: String? = null,
        trace: PlaybackTrace? = null,
        ignoreQualityLimit: Boolean = false,
    ): Song {
        val start = System.currentTimeMillis()
        fun step(title: String, type: String = "info", detail: String = "", quality: String = "") {
            if (trace == null) return
            PlaybackTraceStore.step(
                trace, title, type, detail,
                source = song.providerId,
                pluginId = song.pluginId,
                quality = quality,
                elapsedMs = System.currentTimeMillis() - start,
            )
        }
        if (song.sourceType != SongSource.PLUGIN) {
            step("本地音乐无需解析", "success", song.filePath.ifBlank { song.title })
            return song
        }

        val requested = qualityOverride ?: configuredQuality(context, song)
        // 配置页对该插件+平台明确选择的音质（非全局 fallback）视为用户意图：
        // 作为首选尝试，且不受播放缓存质量上限过滤，否则选定的 Hi-Res/母带会被降级。
        val explicitConfigured: String? = if (qualityOverride == null) {
            SourceQualityStore.qualityFor(context, song.pluginId, song.providerId)?.takeIf { it.isNotBlank() }
        } else null
        step("开始解析", "info", "目标音质：${requested ?: "默认"}")
        AppLogger.error(
            context.applicationContext,
            "PlaybackResolver",
            "播放解析请求 song=${song.title} plugin=${song.pluginId} provider=${song.providerId} " +
                "songQuality=${song.quality.ifBlank { "<空>" }} " +
                "configuredQuality=${requested?.let { "$it(${QualityLabel.of(it)})" } ?: "<空>"}",
        )

        val plugin = JsPluginRepository.all(context).firstOrNull { it.id == song.pluginId }
            ?: run {
                step("插件未安装", "error", song.pluginId)
                throw PlaybackResolveException(V3PlaybackFailure("PLUGIN_NOT_FOUND", "插件未安装"))
            }
        step("插件已就绪", "success", plugin.name)
        if (!plugin.enabled) {
            step("插件已停用", "error", plugin.name)
            throw PlaybackResolveException(V3PlaybackFailure("PLUGIN_DISABLED", "插件已停用"))
        }
        val ref = V3ResourceRef.fromJson(song.resourceRef, song.providerId)
            .copy(pluginId = song.pluginId, providerId = song.providerId)

        // 音质降级必须逐级往下降（如 无损 → 超高 → 高音质 → … → 低音质），
        // 不能一上来就跳到最低档；候选只保留不高于目标档位的档位，并按 rank 降序排列。
        val candidates = LinkedHashSet<String>()
        requested?.takeIf { it.isNotBlank() }?.let { candidates += it }
        val requestedRank = requested?.let { PlayerSettings.qualityRank(it) } ?: 0
        song.availableQualities.map { it.value }
            .filter { it.isNotBlank() }
            .distinct()
            .filter { rank ->
                requestedRank == 0 || PlayerSettings.qualityRank(rank) == 0 ||
                    PlayerSettings.qualityRank(rank) <= requestedRank
            }
            .sortedByDescending { PlayerSettings.qualityRank(it) }
            .forEach { candidates += it }
        if (candidates.isEmpty()) candidates += "128k"

        // 播放缓存质量上限只用于限制「边播边缓存」的体积，不应作用于主动下载：
        // 用户在下载弹窗里明确选择母带/Hi-Res 时，必须按所选档位解析，
        // 否则 master(rank 11) 会被默认 flac(rank 7) 上限过滤，降级成 128k 下到 mp3。
        val qualityLimit = PlayerSettings.getPlaybackCacheQualityLimit(context)
        if (PlayerSettings.isPlaybackCacheEnabled(context) &&
            !ignoreQualityLimit && qualityLimit != PlayerSettings.CACHE_QUALITY_UNLIMITED
        ) {
            val maxRank = PlayerSettings.qualityRank(qualityLimit)
            val allowed = candidates.filter {
                it == explicitConfigured || PlayerSettings.qualityRank(it) <= maxRank
            }
            if (allowed.isNotEmpty()) {
                candidates.clear()
                candidates.addAll(allowed)
            }
        }

        step("音质候选", "info", candidates.joinToString(" → ") { QualityLabel.of(it) })
        var lastFailure: V3PlaybackFailure? = null
        for (candidate in candidates) {
            val key = cacheKey(song, candidate)
            val cached = cache[key]
            val resolved = if (cached != null && !isExpired(cached.expiresAt)) {
                step("命中播放地址缓存", "success", "音质 $candidate", candidate)
                song.withResolved(cached.url, cached.requestHeaders, cached.expiresAt, candidate, cached.decryptKey, cached.actualQuality, cached.decryptFormat)
                    .also { SongRegistry.register(it); registerDecryptKey(cached.url, cached.decryptKey, cached.decryptFormat) }
            } else {
                val result = JsPluginRepository.v3Resolve(
                    context = context,
                    plugin = plugin,
                    providerId = song.providerId,
                    ref = ref,
                    quality = candidate,
                )
                if (!result.ok || result.url.isBlank()) {
                    lastFailure = result.failure
                    step("解析失败", "error", "${QualityLabel.of(candidate)}：${result.failure?.message.orEmpty()}", candidate)
                    continue
                }
                step("插件解析成功", "success", QualityLabel.of(candidate), candidate)
                val headers = JSONObject().apply {
                    result.requestHeaders.forEach { (name, value) -> put(name, value) }
                }.toString()
                val value = song.withResolved(result.url, headers, result.expiresAt, candidate, result.decryptKey, result.actualQuality, result.decryptFormat)
                cache[key] = CachedMedia(result.url, headers, result.expiresAt, result.decryptKey, result.actualQuality, result.decryptFormat)
                SongRegistry.register(value)
                registerDecryptKey(result.url, result.decryptKey, result.decryptFormat)
                if (result.decryptKey.isNotBlank()) {
                    val label = if (result.decryptFormat.equals("cenc", ignoreCase = true)) "CENC" else "QMC v2"
                    step("检测到加密音频", "info", "$label 密钥已载入，将流式解密", candidate)
                }
                value
            }
            if (!usableUrl(resolved.resolvedUri)) {
                AppLogger.error(
                    context.applicationContext,
                    "PlaybackResolver",
                    "音质 ${candidate} 返回无效播放地址：${resolved.resolvedUri}，尝试下一个音质",
                )
                step("播放地址无效", "warning", QualityLabel.of(candidate), candidate)
                lastFailure = V3PlaybackFailure("INVALID_URL", "播放地址无效")
                continue
            }
            if (trace != null) {
                PlaybackTraceStore.target(
                    trace,
                    source = song.providerId,
                    pluginId = song.pluginId,
                    quality = QualityLabel.of(candidate),
                )
                PlaybackTraceStore.step(
                    trace, "音频就绪", "success", QualityLabel.of(candidate),
                    source = song.providerId, pluginId = song.pluginId, quality = QualityLabel.of(candidate),
                    elapsedMs = System.currentTimeMillis() - start,
                )
            }
            return resolved
        }
        step("无可用音质", "error", lastFailure?.message.orEmpty())
        throw PlaybackResolveException(lastFailure ?: V3PlaybackFailure("NO_PLAYABLE_QUALITY", "没有可用音质"))
    }

    fun configuredQuality(context: Context, song: Song): String? =
        SourceQualityStore.qualityFor(context, song.pluginId, song.providerId)
            ?: SourceQualityStore.fallbackQuality(context)
            ?: song.quality.takeIf { it.isNotBlank() }

    fun clearCache() {
        cache.clear()
    }

    private fun Song.withResolved(
        url: String,
        requestHeaders: String,
        expiresAt: Long,
        quality: String,
        decryptKey: String = "",
        actualQuality: String = "",
        decryptFormat: String = "",
    ): Song = copy(
        quality = quality,
        actualQuality = actualQuality,
        resolvedUri = url,
        requestHeaders = requestHeaders,
        decryptKey = decryptKey,
        decryptFormat = decryptFormat,
        expiresAt = expiresAt,
    )

    private fun registerDecryptKey(url: String, ekey: String, format: String = "") {
        if (ekey.isBlank()) return
        DecryptKeyRegistry.register(url, ekey, format)
    }

    private fun usableUrl(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        val uri = runCatching { Uri.parse(value) }.getOrNull() ?: return false
        val path = uri.path.orEmpty()
        return path.isNotBlank() && path != "/"
    }

    private fun cacheKey(song: Song, quality: String?): String =
        listOf(song.pluginId, song.providerId, song.resourceRef, quality.orEmpty()).joinToString("|")

    private fun isExpired(expiresAt: Long): Boolean =
        expiresAt > 0L && System.currentTimeMillis() >= expiresAt
}
