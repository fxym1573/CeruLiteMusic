package com.cerulite.music.data.mv

/**
 * 通用在线 MV 数据契约。
 *
 * 宿主只认识下列模型，不绑定任何具体站点或接口。任何 V3 插件只要在 activate 中调用
 * `ctx.mv.register({...})` 并按相同 JSON 结构返回数据，即可自动出现在 MV 发现页、播放页与下载流程里。
 *
 * JS 插件契约：
 * ```
 * ctx.mv.register({
 *   channels: [
 *     { key: 'kg', label: '酷狗', lineName: '小狗线路', hot: false }
 *   ],
 *   hot: async ({ page, size }) => ({
 *     items: [{ id, title, artist, cover, durationMs, playCount, channel }],
 *     hasMore: true
 *   }),
 *   search: async ({ channel, keyword, page, size }) => ({
 *     items: [{ id, title, artist, cover, durationMs, playCount, channel }],
 *     hasMore: true
 *   }),
 *   qualities: async ({ channel, id }) => [
 *     { name: '蓝光画质', sizeText: '10.44MB', url: 'https://...（可选）' }
 *   ],
 *   resolve: async ({ channel, id, quality }) => ({
 *     url: 'https://...',
 *     headers: { Referer: 'https://...' }   // 可选，播放与下载自动带上
 *   })
 * })
 * ```
 * 所有方法均可选：未提供 hot 的插件不展示热门；resolve 未实现时要求 qualities 返回 url。
 */
object MvContract {
    /** 通用画质推荐顺序（从高到低）；打开时按低到高回退，避免一进来就拉高码率。 */
    val QUALITY_ORDER = listOf("蓝光画质", "超清画质", "高清画质", "标清画质")

    const val DEFAULT_QUALITY = "标清画质"
    const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36"
}

/** 插件注册的 MV 线路/来源。 */
data class MvChannel(
    val key: String,
    val label: String,
    val lineName: String = label,
    val pluginId: String = "",
    val hasHot: Boolean = false,
)

/** 通用 MV 条目；key 与旧版收藏/历史保持一致（sourceKey:id）。 */
data class MvItem(
    val id: String,
    val title: String,
    val artist: String? = null,
    val cover: String? = null,
    val durationMs: Long? = null,
    val playCount: Long? = null,
    val sourceKey: String = "",
    val pluginId: String = "",
) {
    val key: String get() = "$sourceKey:$id"
}

data class MvPage(
    val items: List<MvItem> = emptyList(),
    val hasMore: Boolean = false,
)

/** 通用画质信息，url 可选；缺省时由插件 resolve 按 name 解析直链。 */
data class MvQuality(
    val name: String,
    val sizeText: String? = null,
    val url: String? = null,
)

/** 通用播放/下载流，headers 用于防盗链等请求头。 */
data class MvStream(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
)

/** 插件 MV 能力 provider；宿主通过它读取所有数据，不感知接口细节。 */
interface MvDataProvider {
    val pluginId: String
    fun channels(): List<MvChannel>

    suspend fun hot(page: Int, size: Int): MvPage
    suspend fun search(channelKey: String, keyword: String, page: Int, size: Int): MvPage
    suspend fun qualities(channelKey: String, id: String): List<MvQuality>
    suspend fun resolve(
        channelKey: String,
        id: String,
        quality: String?,
        qualities: List<MvQuality>,
    ): MvStream?
}
