package com.cerulite.music.data.mv

import android.content.Context
import com.cerulite.music.data.JsPluginRepository
import com.cerulite.music.data.plugin.v3.V3RuntimeState
import com.cerulite.music.data.plugin.v3.V3SandboxManager
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val TAG = "MvManager"

/**
 * 通用 MV 分发器：UI 与下载器只依赖这里，不感知任何具体 MV 网站。
 * 所有数据源由 V3 插件按 [MvContract] 注册，多个插件可同时贡献线路。
 */
object MvManager {

    /** 激活已启用的 V3 插件，汇总当前已启用且已注册的 MV provider。 */
    suspend fun providers(context: Context): List<MvDataProvider> = withContext(Dispatchers.IO) {
        val enabled = JsPluginRepository.all(context).filter { it.enabled && it.isV3 }
        val enabledIds = enabled.map { it.id }.toSet()
        enabled.forEach { plugin ->
            if (V3SandboxManager.get(plugin.id) == null) {
                runCatching { JsPluginRepository.activateV3(context, plugin) }
                    .onFailure { AppLogger.warn(TAG, "激活插件 ${plugin.name} 失败：${it.message}") }
            }
        }
        // ctx.mv.register 的注册 RPC 是激活后异步送达，极少数情况下需要短暂等待。
        if (V3RuntimeState.mvPlugins().none { it in enabledIds } && enabled.isNotEmpty()) delay(120)
        V3RuntimeState.mvPlugins()
            .filter { it in enabledIds }
            .map { pluginId -> V3MvProvider(pluginId) }
    }

    suspend fun channels(context: Context): List<MvChannel> =
        providers(context).flatMap { it.channels() }.distinctBy { "${it.pluginId}::${it.key}" }

    suspend fun hot(context: Context, page: Int = 1, size: Int = 20): MvPage {
        val provider = providers(context).firstOrNull { p -> p.channels().any { it.hasHot } }
            ?: return MvPage()
        return runCatching { provider.hot(page, size) }
            .onFailure { V3MvProvider.error("hot", it) }
            .getOrDefault(MvPage())
    }

    suspend fun search(
        context: Context,
        channel: MvChannel,
        keyword: String,
        page: Int = 1,
        size: Int = 20,
    ): MvPage {
        val provider = providers(context).firstOrNull { it.pluginId == channel.pluginId } ?: return MvPage()
        return runCatching { provider.search(channel.key, keyword, page, size) }
            .onFailure { V3MvProvider.error("search", it) }
            .getOrDefault(MvPage())
    }

    suspend fun qualities(context: Context, item: MvItem): List<MvQuality> {
        val provider = providers(context).firstOrNull { it.pluginId == item.pluginId } ?: return emptyList()
        return runCatching { provider.qualities(item.sourceKey, item.id) }
            .onFailure { V3MvProvider.error("qualities", it) }
            .getOrDefault(emptyList())
    }

    /**
     * 解析播放/下载直链。优先所选画质，依次按低到高回退；失败时返回 null。
     * 请求头（如 Referer）由插件随直链一并返回，宿主不再写死任何站点信息。
     */
    suspend fun resolve(
        context: Context,
        item: MvItem,
        preferredQuality: String?,
        qualities: List<MvQuality>,
    ): MvStream? {
        val provider = providers(context).firstOrNull { it.pluginId == item.pluginId } ?: return null
        val ordered = qualities.sortedBy { qualityRank(preferredQuality, it.name) }
        for (quality in ordered) {
            val direct = quality.url
            if (direct != null) return MvStream(direct)
            val resolved = runCatching {
                provider.resolve(item.sourceKey, item.id, quality.name, qualities)
            }.onFailure { V3MvProvider.error("resolve", it) }.getOrNull()
            if (resolved != null) return resolved
        }
        AppLogger.warn(TAG, "MV 播放地址解析失败 plugin=${item.pluginId} channel=${item.sourceKey} id=${item.id}")
        return null
    }

    /** 默认按「标清 → 高清 → 超清 → 蓝光」（低到高）尝试，避免一进入就拉高码率。 */
    private fun qualityRank(preferred: String?, name: String): Int {
        if (preferred == name) return -1
        val index = MvContract.QUALITY_ORDER.indexOf(name)
        return if (index < 0) 99 else MvContract.QUALITY_ORDER.size - 1 - index
    }

    /** 通用视频 URL 校验：仅接受合法视频 URL，过滤 HTML/空值/控制字符。 */
    fun normalizeVideoUrl(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (trimmed.equals("null", ignoreCase = true) || trimmed.equals("undefined", ignoreCase = true)) return null
        if (trimmed.startsWith("<") || trimmed.contains(Regex("[\\u0000-\\u001f]"))) return null
        val regex = Regex("^(https?|rtsp|file|content)://([^/?#]+)", RegexOption.IGNORE_CASE)
        return if (regex.containsMatchIn(trimmed)) trimmed else null
    }
}
