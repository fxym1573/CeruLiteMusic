package com.cerulite.music.player

import android.content.Context
import com.cerulite.music.data.JsPluginRepository
import com.cerulite.music.data.PreferredSourceStore
import com.cerulite.music.data.Song
import com.cerulite.music.data.SongSource
import com.cerulite.music.util.AppLogger
import com.cerulite.music.util.PlatformNames
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 换源候选解析：为单曲生成两类可替换播放的候选，并逐个解析出可播放地址。
 *
 * - 跨源同平台（plugin）：同一平台换其他已启用音源，用同一平台资源 id 解析。
 * - 跨平台（source）：按「歌名 + 歌手」在其他平台搜索匹配歌曲，用搜到的资源解析。
 *
 * 候选只做生成与打分，真正的解析复用 [PlaybackResolver.resolve]，避免重复音质/缓存/解密逻辑。
 */
object CrossSourceResolver {
    const val STRATEGY_PLUGIN = "plugin"
    const val STRATEGY_SOURCE = "source"

    private const val TAG = "CrossSourceResolver"
    private const val MAX_PLUGIN_CANDIDATES = 8
    private const val MAX_SOURCE_PER_PLATFORM = 2
    private const val MAX_SOURCE_CANDIDATES = 12
    private const val MIN_SCORE = 0.6
    // 换源不是主搜索，限制范围+超时，避免用户点一次换源卡几十秒。
    private const val SEARCH_TIMEOUT_MS = 9_000L
    private val CROSS_PLATFORMS = listOf("wy", "tx", "kg", "kw", "mg", "bili", "qs")

    data class Candidate(
        val song: Song,
        val label: String,
        val strategy: String,
        val key: String,
        val score: Double = 1.0,
    )

    /**
     * 生成换源候选（不解析）。调用方在协程中执行。
     * [sourceSearch]=false 时只生成瞬时的跨源同平台候选，跳过较慢的跨平台搜索；
     * UI 可用它先解除 loading，再后台补全跨平台候选。
     */
    suspend fun buildCandidates(context: Context, song: Song, sourceSearch: Boolean = true): List<Candidate> {
        if (song.sourceType != SongSource.PLUGIN) return emptyList()
        val result = LinkedHashMap<String, Candidate>()
        val allPlugins = JsPluginRepository.all(context)
        val enabled = allPlugins.filter { it.enabled }
        val originProvider = song.providerId

        // ① 跨源同平台：其他也声明支持该平台的音源，沿用同一 resourceRef。
        // 关键：原音源可能已被用户禁用（不在 enabled 里），取平台名要用全量音源，
        // 否则整个同平台候选会被跳过，只剩跨平台搜索结果（换源后平台就乱跳）。
        if (originProvider.isNotBlank()) {
            val origin = allPlugins.firstOrNull { it.id == song.pluginId }
            val providerLabel = origin?.sourceLabels?.getOrNull(origin.sources.indexOf(originProvider))
                ?.takeIf { it.isNotBlank() }
                ?: PlatformNames.map(null, originProvider)
            // 候选只取仍启用的音源；被禁用的原音源不再作为候选。
            val preferredId = PreferredSourceStore.get(context, originProvider)
            enabled.filter { it.id != song.pluginId && it.sources.contains(originProvider) }
                // 该平台配置了首选音源时，把它排到最前，优先用它解析同平台歌曲。
                .sortedByDescending { it.id == preferredId }
                .take(MAX_PLUGIN_CANDIDATES)
                .forEach { plugin ->
                    // 清掉原解析结果，强制重新解析；providerId 不变，ref.id 是平台歌曲 id，通用。
                    val alt = song.copy(
                        pluginId = plugin.id,
                        providerId = originProvider,
                        quality = "",
                        actualQuality = "",
                        resolvedUri = null,
                        requestHeaders = "",
                        decryptKey = "",
                    )
                    val key = "$STRATEGY_PLUGIN:${plugin.id}:$originProvider"
                    result[key] = Candidate(
                        song = alt,
                        label = "${plugin.name} · $providerLabel",
                        strategy = STRATEGY_PLUGIN,
                        key = key,
                    )
                }
        }

        if (!sourceSearch) {
            // 只要瞬时的跨源同平台候选，跳过较慢的跨平台搜索。
            return result.values.toList()
        }

        // ② 跨平台：按歌名/歌手搜索其他平台，按匹配分排序后每个平台取前几条。
        // 换源是次要功能，限定主流平台 + 每平台1页 + 整体超时，避免用户点一次换源卡几十秒。
        val keywords = linkedSetOf("${song.title} ${song.artist}".trim(), song.title.trim())
            .filter { it.isNotBlank() }
            .toList()
        val scored = LinkedHashMap<String, Candidate>()
        try {
            withTimeout(SEARCH_TIMEOUT_MS) {
                for (keyword in keywords) {
                    val searched = try {
                        JsPluginRepository.search(
                            context, keyword,
                            providerIds = CROSS_PLATFORMS,
                            maxPages = 1,
                        )
                    } catch (e: Exception) {
                        AppLogger.error(context, TAG, "跨平台搜索失败 keyword=$keyword", e)
                        emptyList()
                    }
                    searched.forEach { item ->
                        if (item.providerId.isBlank() || item.providerId == originProvider) return@forEach
                        if (item.providerId == "all" || item.providerId == "mix") return@forEach
                        val score = scoreSong(song, item)
                        if (score <= MIN_SCORE) return@forEach
                        val key = "$STRATEGY_SOURCE:${item.providerId}:${item.pluginId}:${item.resourceRef}"
                        val existing = scored[key]
                        if (existing == null || score > existing.score) {
                            scored[key] = Candidate(
                                song = item,
                                label = "${PlatformNames.map(null, item.providerId)} · ${item.artist}",
                                strategy = STRATEGY_SOURCE,
                                key = key,
                                score = score,
                            )
                        }
                    }
                    if (scored.isNotEmpty()) break
                }
            }
        } catch (e: TimeoutCancellationException) {
            AppLogger.verbose(context, TAG, "跨平台搜索超时，使用已收集候选 count=${scored.size}")
        }
        val perPlatform = mutableMapOf<String, Int>()
        scored.values.sortedByDescending { it.score }.forEach { candidate ->
            val platform = candidate.song.providerId
            val used = perPlatform[platform] ?: 0
            if (used >= MAX_SOURCE_PER_PLATFORM || result.size >= MAX_PLUGIN_CANDIDATES + MAX_SOURCE_CANDIDATES) return@forEach
            perPlatform[platform] = used + 1
            result.putIfAbsent(candidate.key, candidate)
        }

        AppLogger.verbose(
            context, TAG,
            "生成换源候选 song=${song.title} platform=$originProvider " +
                "plugin=${result.values.count { it.strategy == STRATEGY_PLUGIN }} " +
                "source=${result.values.count { it.strategy == STRATEGY_SOURCE }}",
        )
        return result.values.toList()
    }

    /** 把候选解析为可播放 Song；失败返回 null。[trace] 非空时把换源后平台的解析步骤写入来源链路。 */
    suspend fun resolveCandidate(
        context: Context,
        candidate: Candidate,
        trace: PlaybackTrace? = null,
    ): Song? =
        try {
            PlaybackResolver.resolve(context, candidate.song, trace = trace).also {
                AppLogger.verbose(context, TAG, "换源解析成功 label=${candidate.label} url=${it.resolvedUri?.take(80)}")
            }
        } catch (e: Exception) {
            AppLogger.error(context, TAG, "换源解析失败 label=${candidate.label}", e)
            null
        }

    // ---- 匹配打分（对齐电脑端 scoreSong 的简化版）----

    private fun scoreSong(original: Song, candidate: Song): Double {
        val titleScore = similarity(matchTitle(candidate.title), matchTitle(original.title))
        if (titleScore <= 0.0) return 0.0
        var score = titleScore * 0.6 + similarity(candidate.artist, original.artist) * 0.4
        val a = parseMillis(original.durationMs)
        val b = parseMillis(candidate.durationMs)
        if (a > 0 && b > 0) {
            val delta = abs(a - b)
            score += when {
                delta <= 5_000 -> 0.2
                delta > 40_000 -> -0.3
                else -> 0.0
            }
        }
        return score
    }

    private fun matchTitle(title: String): String {
        val trimmed = title.trim()
        val match = Regex("[（(]([^()（）]+)[）)]$").find(trimmed) ?: return trimmed
        val suffix = match.groupValues[1].trim()
        if (suffix.length <= 1) return trimmed
        return trimmed.removeRange(match.range).trim()
    }

    private fun parseMillis(durationMs: Long): Long = durationMs

    /** 0~1 相似度：完全相等 1，包含 0.9，否则按编辑距离归一化。 */
    private fun similarity(a: String, b: String): Double {
        val x = a.trim().lowercase()
        val y = b.trim().lowercase()
        if (x.isEmpty() && y.isEmpty()) return 1.0
        if (x.isEmpty() || y.isEmpty()) return 0.0
        if (x == y) return 1.0
        if (x.contains(y) || y.contains(x)) return 0.9
        val distance = levenshtein(x, y)
        return 1.0 - distance.toDouble() / max(x.length, y.length)
    }

    private fun levenshtein(a: String, b: String): Int {
        val prev = IntArray(b.length + 1) { it }
        val cur = IntArray(b.length + 1)
        for (i in a.indices) {
            cur[0] = i + 1
            for (j in b.indices) {
                val cost = if (a[i] == b[j]) 0 else 1
                cur[j + 1] = min(min(cur[j] + 1, prev[j + 1] + 1), prev[j] + cost)
            }
            for (j in 0..b.length) prev[j] = cur[j]
        }
        return prev[b.length]
    }
}
