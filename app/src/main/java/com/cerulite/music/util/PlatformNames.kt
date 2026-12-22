package com.cerulite.music.util

object PlatformNames {
    private val byId = mapOf(
        "tx" to "小Q",
        "wy" to "小易",
        "kg" to "小酷",
        "kw" to "小窝",
        "mg" to "小咪",
        "qs" to "汽水",
    )

    private val byLabel = mapOf(
        "QQ音乐" to "小Q",
        "网易云音乐" to "小易",
        "酷狗音乐" to "小酷",
        "酷我音乐" to "小窝",
        "咪咕音乐" to "小咪",
        "汽水音乐" to "汽水",
    )

    /** 平台 id -> 用于标签展示的完整名称。 */
    private val fullNamesById = mapOf(
        "wy" to "网易云",
        "tx" to "QQ音乐",
        "kg" to "酷狗",
        "kw" to "酷我",
        "mg" to "咪咕",
        "bili" to "哔哩哔哩",
        "qs" to "汽水",
    )

    /** 平台 id -> 标签背景色（ARGB 长整型），对齐各平台品牌色。 */
    private val tagColorsById = mapOf(
        "wy" to 0xFFE60026L,
        "tx" to 0xFF31C27CL,
        "kg" to 0xFF2A7FF4L,
        "kw" to 0xFF3D7EFFL,
        "mg" to 0xFFFF6A00L,
        "bili" to 0xFFFB7299L,
        "qs" to 0xFFFF8A00L,
    )

    /** 平台 id 对应的完整名称，未知平台回退到简短昵称。 */
    fun fullName(id: String?): String {
        if (id.isNullOrBlank()) return ""
        return fullNamesById[id.lowercase()] ?: map(null, id)
    }

    /** 平台 id 对应的展示全称（与「歌曲来源链路」弹窗一致）。 */
    fun displayName(id: String?): String = when (id?.lowercase()) {
        "local" -> "本地音乐"
        "wy", "netease" -> "网易云音乐"
        "tx", "qq" -> "QQ音乐"
        "kg", "kugou" -> "酷狗音乐"
        "kw", "kuwo" -> "酷我音乐"
        "mg", "migu" -> "咪咕音乐"
        "bili", "bilibili" -> "哔哩哔哩"
        "qs", "qishui" -> "汽水音乐"
        else -> fullName(id)
    }

    /** 平台 id 对应的标签背景色（ARGB），未知平台用中性灰。 */
    fun tagColor(id: String?): Long =
        tagColorsById[id?.lowercase().orEmpty()] ?: 0xFF8A9099L

    /** 把平台 label / id 映射为简短昵称（小Q、小易…）。 */
    fun map(label: String?, id: String? = null): String {
        val value = label.orEmpty().trim()
        byLabel[value]?.let { return it }
        if (!id.isNullOrBlank()) {
            byId[id.lowercase()]?.let { return it }
        }
        byId[value.lowercase()]?.let { return it }
        return value.removeSuffix("音乐").ifBlank { value }
    }
}
