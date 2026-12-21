package com.cerulite.music.data

import android.content.Context
import android.util.Base64
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

private const val TAG = "KuwoLyricsClient"

/**
 * 酷我逐字歌词内置客户端。
 *
 * 宿主直接请求 newlyric.lrc，不依赖任何音源插件实现：
 *   plain   = user=12345,web,web,web&requester=localhost&req=1&rid=MUSIC_<rid>&lrcx=1
 *   request = base64(plain XOR "yeelion")
 *   response = base64(原始响应字节)，再由 PlatformLyricsDecoder 解密为逐字行。
 *
 * 插件只有在 manifest 中显式声明 wordLyrics 能力时才优先于本客户端。
 */
object KuwoLyricsClient {

    private const val ENDPOINT = "http://newlyric.kuwo.cn/newlyric.lrc"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/113.0.0.0 Safari/537.36"
    private val KEY = "yeelion".toByteArray(Charsets.US_ASCII)

    suspend fun fetchLines(context: Context, rid: String?): List<LyricLine> = withContext(Dispatchers.IO) {
        val normalized = normalizeRid(rid)
        if (normalized.isEmpty()) return@withContext emptyList()
        try {
            val cipher = encryptParams(normalized)
            val token = Base64.encodeToString(cipher, Base64.NO_WRAP)
            val url = URL("$ENDPOINT?$token")
            var connection: HttpURLConnection? = null
            val rawBytes = try {
                connection = url.openConnection() as HttpURLConnection
                connection.requestMethod = "GET"
                connection.connectTimeout = 15_000
                connection.readTimeout = 15_000
                connection.instanceFollowRedirects = true
                connection.useCaches = false
                connection.setRequestProperty("User-Agent", USER_AGENT)
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                stream?.use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(8 * 1024)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > 8 * 1024 * 1024) break
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                } ?: ByteArray(0)
            } finally {
                connection?.disconnect()
            }
            if (rawBytes.isEmpty()) return@withContext emptyList()
            // 保持与插件 rawLyrics 相同的形态：整段响应字节的 base64。
            val raw = Base64.encodeToString(rawBytes, Base64.NO_WRAP)
            val lines = PlatformLyricsDecoder.decode("kw", "kwkrc", raw)
            if (lines.isEmpty()) {
                AppLogger.verbose(context.applicationContext, TAG, "酷我逐字歌词解析为空 rid=$normalized")
            }
            lines
        } catch (e: Exception) {
            AppLogger.verbose(
                context.applicationContext,
                TAG,
                "酷我逐字歌词获取失败 rid=$normalized: ${e.message}",
            )
            emptyList()
        }
    }

    /**
     * 用歌曲自带的酷我 rid 直连逐字歌词（优先回退口）。
     *
     * MusicFree 酷我歌曲的 resourceRef.id 就是 MUSICRID 去前缀（见 mf_2.formatMusicItem），
     * V3 酷我歌曲也来自同一 rid 体系。按歌名+歌手搜索常因版本差异（DJ/小品/伴奏）搜错，
     * 而自带 rid 精确指向用户实际播放的这一版，命中率远高于搜索。
     *
     * 用 [referenceLines]（插件逐行歌词）做文本相似度校验，避免 rid 与歌曲不匹配时张冠李戴。
     *
     * @return 命中阈值（0.4）的逐字行；rid 无效或歌词不匹配时返回空列表。
     */
    suspend fun fetchLinesByRid(
        context: Context,
        rid: String?,
        referenceLines: List<String>,
    ): List<LyricLine> = withContext(Dispatchers.IO) {
        val normalized = normalizeRid(rid)
        if (normalized.isEmpty() || referenceLines.isEmpty()) return@withContext emptyList()
        val lines = fetchLines(context, normalized)
        if (lines.size < 3) return@withContext emptyList()
        val refNorm = referenceLines.map(::normalizeLyric).filter { it.length >= 2 }
        if (refNorm.isEmpty()) return@withContext emptyList()
        val score = maxOf(similarity(lines.map { it.text }, refNorm), charCoverage(lines.map { it.text }, refNorm))
        if (score >= 0.4) {
            AppLogger.verbose(
                context.applicationContext, TAG,
                "酷我自带rid逐字命中 rid=$normalized score=${"%.2f".format(score)} lines=${lines.size}",
            )
            lines
        } else {
            AppLogger.verbose(
                context.applicationContext, TAG,
                "酷我自带rid逐字未命中 rid=$normalized score=${"%.2f".format(score)}",
            )
            emptyList()
        }
    }

    /**
     * 按歌名+歌手搜索同曲逐字歌词（通用回退口）。
     *
     * 搜索质量的关键不在歌词接口，而在「选对是哪一首」：酷我搜索对带括号版本名
     * （如「慌啥子嘛(赵本山版)」）常做分词归一化，第一条往往是原唱/伴奏/解说，
     * rid 却精确指向用户正在播放的版本。因此这里不取第一条，而是：
     *   1) 多关键词拉取候选（完整标题+歌手、去括号核心标题+歌手、纯标题），合并去重；
     *   2) 逐条并发拉逐字歌词，先过「确实有逐字」硬门槛（无逐字的演唱会/伴奏直接淘汰）；
     *   3) 用候选的 NAME/ARTIST 与请求的标题/歌手做元数据匹配：
     *      标题完全匹配（含括号版本）最高优先，歌手精确匹配次之；
     *   4) 元数据匹配与 [referenceLines] 文本相似度共同打分，避免张冠李戴。
     *
     * @return 命中阈值的逐字行；搜不到或都不匹配时返回空列表。
     */
    suspend fun searchWordLyrics(
        context: Context,
        title: String,
        artist: String,
        referenceLines: List<String>,
    ): List<LyricLine> = withContext(Dispatchers.IO) {
        if (title.isBlank() || referenceLines.isEmpty()) return@withContext emptyList()
        val refNorm = referenceLines.map(::normalizeLyric).filter { it.length >= 2 }
        if (refNorm.isEmpty()) return@withContext emptyList()

        // 1) 多关键词候选：完整标题+歌手、去括号核心标题+歌手、纯标题（歌手为空时兜底）。
        val keywords = LinkedHashSet<String>()
        keywords.add(if (artist.isBlank()) title else "$title $artist")
        val coreTitle = stripVersionSuffix(title)
        if (coreTitle != title && coreTitle.isNotBlank()) {
            keywords.add(if (artist.isBlank()) coreTitle else "$coreTitle $artist")
        }
        if (artist.isNotBlank()) keywords.add(title)

        val candidates = LinkedHashMap<String, SearchCandidate>()
        for (keyword in keywords) {
            for (item in searchCandidates(context, keyword)) {
                if (item.rid.isNotBlank() && !candidates.containsKey(item.rid)) {
                    candidates[item.rid] = item
                }
            }
        }
        if (candidates.isEmpty()) {
            AppLogger.verbose(context.applicationContext, TAG, "酷我逐字回退无候选 title=$title artist=$artist")
            return@withContext emptyList()
        }

        // 2)+3)+4) 并发拉逐字并打分。
        val scored = coroutineScope {
            candidates.values.map { cand ->
                async(Dispatchers.IO) {
                    val lines = fetchLines(context, cand.rid)
                    // 硬门槛：必须有逐字数据（普通逐行 LRC 的演唱会/伴奏版在此淘汰）。
                    if (lines.size < 3 || lines.none { it.words.isNotEmpty() }) return@async null
                    val candTexts = lines.map { it.text }
                    // 行级相似度（严格整行）+ 字级重合率（宽松：同曲翻唱个别字不同）。
                    val lyricScore = maxOf(similarity(candTexts, refNorm), charCoverage(candTexts, refNorm))
                    // 元数据匹配：标题完全匹配（含括号版本）最高，歌手精确匹配加权。
                    val meta = metadataScore(cand, title, artist)
                    // 歌词文本是底线（不匹配直接不给分），元数据决定同曲多版本里选哪一版。
                    val total = lyricScore * 0.45 + meta * 0.55
                    ScoredCandidate(cand, lines, lyricScore, meta, total)
                }
            }.awaitAll().filterNotNull()
        }
        if (scored.isEmpty()) {
            AppLogger.verbose(
                context.applicationContext, TAG,
                "酷我逐字回退无逐字候选 title=$title artist=$artist candidates=${candidates.size}",
            )
            return@withContext emptyList()
        }

        val best = scored.maxByOrNull { it.total }!!
        if (best.lyricScore >= 0.4 && best.total >= 0.45) {
            AppLogger.verbose(
                context.applicationContext, TAG,
                "酷我逐字回退命中 rid=${best.cand.rid} name=${best.cand.name} artist=${best.cand.artist} " +
                    "title=$title artist=$artist lyric=${"%.2f".format(best.lyricScore)} " +
                    "meta=${"%.2f".format(best.meta)} total=${"%.2f".format(best.total)} lines=${best.lines.size}",
            )
            best.lines
        } else {
            AppLogger.verbose(
                context.applicationContext, TAG,
                "酷我逐字回退未命中 title=$title artist=$artist " +
                    "bestLyric=${"%.2f".format(best.lyricScore)} bestMeta=${"%.2f".format(best.meta)} " +
                    "bestTotal=${"%.2f".format(best.total)} candidates=${candidates.size}",
            )
            emptyList()
        }
    }

    private data class SearchCandidate(val rid: String, val name: String, val artist: String)
    private data class ScoredCandidate(
        val cand: SearchCandidate,
        val lines: List<LyricLine>,
        val lyricScore: Double,
        val meta: Double,
        val total: Double,
    )

    /** 单次酷我搜索，返回候选（rid/歌名/歌手），供多关键词合并去重。 */
    private fun searchCandidates(context: Context, keyword: String): List<SearchCandidate> {
        var connection: HttpURLConnection? = null
        try {
            val query = listOf(
                "client" to "kt", "all" to keyword, "pn" to "0", "rn" to "15", "ft" to "music",
                "cluster" to "0", "strategy" to "2012", "encoding" to "utf8", "rformat" to "json",
                "vermerge" to "1", "mobi" to "1",
            ).joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
            connection = URL("http://search.kuwo.cn/r.s?$query").openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.connectTimeout = 12_000
            connection.readTimeout = 12_000
            connection.useCaches = false
            connection.setRequestProperty("User-Agent", USER_AGENT)
            val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { it.bufferedReader(Charsets.UTF_8).readText() }.orEmpty()
            if (body.isBlank()) return emptyList()
            val absList = JSONObject(body).optJSONArray("abslist") ?: return emptyList()
            val result = ArrayList<SearchCandidate>(absList.length())
            for (i in 0 until absList.length()) {
                val item = absList.optJSONObject(i) ?: continue
                val rid = item.optString("MUSICRID")
                    .removePrefix("MUSIC_")
                    .ifBlank { item.optString("rid").removePrefix("MUSIC_") }
                if (rid.isBlank()) continue
                result.add(
                    SearchCandidate(
                        rid,
                        item.optString("NAME"),
                        item.optString("ARTIST"),
                    ),
                )
            }
            return result
        } catch (e: Exception) {
            AppLogger.verbose(context.applicationContext, TAG, "酷我逐字候选搜索失败 keyword=$keyword: ${e.message}")
            return emptyList()
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * 元数据匹配分（0..1）：标题匹配权重 0.6，歌手匹配权重 0.4。
     * 标题「完全匹配含括号版本」给满分，只匹配去括号核心标题降一档，包含关系再降一档。
     * 歌手精确匹配给满分，包含关系降一档；请求未带歌手时给中性 0.5。
     */
    private fun metadataScore(cand: SearchCandidate, title: String, artist: String): Double {
        val wantTitle = normalizeLyric(title)
        val wantCore = normalizeLyric(stripVersionSuffix(title))
        val candName = normalizeLyric(cand.name)
        val titleScore = when {
            candName == wantTitle -> 1.0
            candName == wantCore -> 0.8
            (wantTitle.length >= 2 && wantTitle in candName) ||
                (wantCore.length >= 2 && wantCore in candName) -> 0.55
            else -> 0.0
        }
        val wantArtist = normalizeLyric(artist)
        val candArtist = normalizeLyric(cand.artist)
        val artistScore = when {
            wantArtist.isEmpty() -> 0.5
            candArtist == wantArtist -> 1.0
            (wantArtist.length >= 2 && wantArtist in candArtist) ||
                (candArtist.length >= 2 && candArtist in wantArtist) -> 0.6
            else -> 0.0
        }
        return titleScore * 0.6 + artistScore * 0.4
    }

    /** 去掉版本后缀括号，如「慌啥子嘛(赵本山版)」→「慌啥子嘛」，用于兜底搜索与降档匹配。 */
    private fun stripVersionSuffix(text: String): String =
        text.replace(Regex("[（(][^）)]*[）)]"), "").trim()

    /** 归一化歌词文本：去标点空白、转小写，用于相似度比对。 */
    private fun normalizeLyric(text: String): String =
        text.lowercase().replace(Regex("[^a-z0-9\u4e00-\u9fff]"), "")

    /**
     * 候选逐字歌词与参考逐行歌词的相似度（0..1）。
     * 参考行命中率 - 候选行数过多的惩罚（串烧会含大量无关行）。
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
     * 把歌词拆成汉字/字母数字集合，看参考歌词的字有多少出现在候选里。
     * 同曲翻唱即使个别用词不同（"太阳落坡"vs"太阳下山"），字集覆盖仍很高；
     * 而不同歌/播客解说覆盖率极低。实测：同曲 0.73、不同歌 0.05、播客 0.09。
     */
    private fun charCoverage(candidate: List<String>, refNorm: List<String>): Double {
        // normalizeLyric 已去掉标点和空白，只剩汉字/字母/数字，直接按字符去重即可。
        val candChars = HashSet<Char>()
        candidate.forEach { line -> normalizeLyric(line).forEach { ch -> candChars.add(ch) } }
        if (candChars.isEmpty() || refNorm.isEmpty()) return 0.0
        val refChars = HashSet<Char>()
        refNorm.forEach { line -> line.forEach { ch -> refChars.add(ch) } }
        if (refChars.isEmpty()) return 0.0
        return refChars.count { it in candChars }.toDouble() / refChars.size
    }

    private fun normalizeRid(rid: String?): String {
        var value = rid?.trim().orEmpty()
        if (value.startsWith("MUSIC_", ignoreCase = true)) value = value.substring(6)
        return value
    }

    private fun encryptParams(rid: String): ByteArray {
        val plain = "user=12345,web,web,web&requester=localhost&req=1&rid=MUSIC_$rid&lrcx=1"
        val bytes = plain.toByteArray(Charsets.UTF_8)
        for (index in bytes.indices) {
            bytes[index] = (bytes[index].toInt() xor (KEY[index % KEY.size].toInt() and 0xFF)).toByte()
        }
        return bytes
    }
}
