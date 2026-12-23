package com.cerulite.music.data

/**
 * 逐字歌词候选与当前歌曲的匹配度校验。
 *
 * 跨平台回退（如网易云 → 酷我搜索）常见错配是「同歌名但不同版本/不同时长」：
 * 文本高度相似，逐字轴却比实际音频短一半，导致整首歌提前滚完、后段无歌词。
 * 因此除文本相似度和元数据外，必须校验候选歌词的时间跨度与播放时长是否一致。
 */
internal object LyricMatch {

    /** 合理区间：歌词末行通常比音频尾声早几秒到十几秒，过短版本直接淘汰。 */
    private const val MIN_DURATION_RATIO = 0.72
    private const val MAX_DURATION_RATIO = 1.18

    /** 归一化歌词文本：去标点空白、转小写，用于相似度比对。 */
    fun normalizeLyric(text: String): String =
        text.lowercase().replace(Regex("[^a-z0-9\u4e00-\u9fff]"), "")

    /** 候选逐字歌词与参考逐行歌词的综合相似度（0..1）。 */
    fun lyricScore(candidate: List<String>, refNorm: List<String>): Double =
        maxOf(similarity(candidate, refNorm), charCoverage(candidate, refNorm))

    /**
     * 行级相似度（严格整行）+ 候选行数过多的惩罚（串烧会含大量无关行）。
     */
    private fun similarity(candidate: List<String>, refNorm: List<String>): Double {
        val candNorm = candidate.map(::normalizeLyric).filter { it.length >= 2 }
        if (candNorm.isEmpty() || refNorm.isEmpty()) return 0.0
        var hits = 0
        for (ref in refNorm) {
            if (candNorm.any { c -> c == ref || (ref.length >= 4 && (ref in c || c in ref)) }) hits++
        }
        val coverage = hits.toDouble() / refNorm.size
        val ratio = candNorm.size.toDouble() / refNorm.size
        val penalty = if (ratio > 2.0) (ratio - 2.0) * 0.1 else 0.0
        return (coverage - penalty).coerceIn(0.0, 1.0)
    }

    /**
     * 参考歌词字集在候选歌词中的覆盖率（0..1），不受候选行数影响。
     * 同曲翻唱即使个别用词不同，字集覆盖仍很高；不同歌/播客解说覆盖率极低。
     */
    private fun charCoverage(candidate: List<String>, refNorm: List<String>): Double {
        val candChars = HashSet<Char>()
        candidate.forEach { line -> normalizeLyric(line).forEach { ch -> candChars.add(ch) } }
        if (candChars.isEmpty() || refNorm.isEmpty()) return 0.0
        val refChars = HashSet<Char>()
        refNorm.forEach { line -> line.forEach { ch -> refChars.add(ch) } }
        if (refChars.isEmpty()) return 0.0
        return refChars.count { it in candChars }.toDouble() / refChars.size
    }

    /** 候选歌词最末时间（优先取逐字结束时间，否则取行起点）。 */
    private fun lastTimeMs(lines: List<LyricLine>): Long =
        lines.maxOfOrNull { line ->
            line.words.maxOfOrNull { it.endTimeMs }?.takeIf { it > line.timeMs } ?: line.timeMs
        } ?: 0L

    /** 候选歌词末行时间与当前播放时长的比值；无时长信息时返回 0。 */
    fun durationRatio(lines: List<LyricLine>, expectedDurationMs: Long): Double {
        if (expectedDurationMs <= 0L || lines.isEmpty()) return 0.0
        return lastTimeMs(lines).toDouble() / expectedDurationMs.toDouble()
    }

    /** 时长校验：未拿到播放时长时放行（交由文本相似度把关），否则要求落在合理区间。 */
    fun durationMatches(lines: List<LyricLine>, expectedDurationMs: Long): Boolean {
        val ratio = durationRatio(lines, expectedDurationMs)
        return ratio <= 0.0 || ratio in MIN_DURATION_RATIO..MAX_DURATION_RATIO
    }
}
