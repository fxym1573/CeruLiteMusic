package com.cerulite.music.data

import android.content.Context
import com.cerulite.music.data.plugin.v3.V3ResourceRef
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

private const val TAG = "QqQrcClient"

/**
 * QQ 音乐逐字 QRC 歌词内置客户端。
 *
 * 宿主直连官方 QRC 歌词接口，不依赖音源插件是否实现逐字：
 *   POST https://c.y.qq.com/qqmusic/fcgi-bin/lyric_download.fcg
 *        version=15&miniversion=100&lrctype=4&musicid=<数字 songid>
 *   响应 <content><![CDATA[<hex>]]></content> 为 QQ 专用 3DES 密文，
 *   经 hex → QQ 3DES(ECB) → raw deflate → QRC XML 提取 LyricContent，
 *   最后由 PlatformLyricsDecoder.decode("tx", "qrc", ...) 解析为逐字行。
 *
 * 与酷我内置客户端一致：优先用歌曲自带的 songid/songmid 精确对应当前播放版本，
 * 缺失时按歌名+歌手搜索并用 LyricMatch 做时长/文本相似度校验。
 */
object QqQrcClient {

    private const val LYRIC_ENDPOINT = "https://c.y.qq.com/qqmusic/fcgi-bin/lyric_download.fcg"
    private const val SONG_DETAIL_ENDPOINT = "https://c.y.qq.com/v8/fcg-bin/fcg_play_single_song.fcg"
    private const val SEARCH_ENDPOINT = "https://c.y.qq.com/soso/fcgi-bin/search_for_qq_cp"
    private const val REFERER = "https://y.qq.com/"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/113.0.0.0 Safari/537.36"

    private val cdataRegex = Regex("""<content[^>]*>\s*<!\[CDATA\[([\s\S]*?)\]\]>""", RegexOption.IGNORE_CASE)
    private val lyricContentCdataRegex =
        Regex("""<LyricContent[^>]*>\s*<!\[CDATA\[([\s\S]*?)\]\]>""", RegexOption.IGNORE_CASE)
    private val lyricContentAttrRegex =
        Regex("""LyricContent\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE)
    private val qrcLineTag = Regex("""^\[\d+,\d+\]""")

    /** 用歌曲自带的 songid / songmid 直取官方 QRC 逐字歌词。 */
    suspend fun fetchLinesByRid(
        context: Context,
        songId: String?,
        songMid: String?,
        referenceLines: List<String>,
        expectedDurationMs: Long = 0L,
    ): List<LyricLine> = withContext(Dispatchers.IO) {
        if (referenceLines.isEmpty()) return@withContext emptyList()
        var id = normalizeSongId(songId)
        if (id.isNullOrEmpty() && !songMid.isNullOrBlank()) {
            id = resolveSongIdFromMid(context, songMid.trim())
        }
        if (id.isNullOrEmpty()) return@withContext emptyList()
        val lines = fetchBySongId(context, id)
        if (lines.size < 3 || lines.none { it.words.isNotEmpty() }) return@withContext emptyList()
        val ratio = LyricMatch.durationRatio(lines, expectedDurationMs)
        if (!LyricMatch.durationMatches(lines, expectedDurationMs)) {
            AppLogger.verbose(
                context.applicationContext, TAG,
                "QQ自带songid逐字时长不匹配 songid=$id ratio=${"%.2f".format(ratio)} expected=${expectedDurationMs}ms",
            )
            return@withContext emptyList()
        }
        val refNorm = referenceLines.map(LyricMatch::normalizeLyric).filter { it.length >= 2 }
        if (refNorm.isEmpty()) return@withContext emptyList()
        val score = LyricMatch.lyricScore(lines.map { it.text }, refNorm)
        if (score >= 0.4) {
            AppLogger.verbose(
                context.applicationContext, TAG,
                "QQ自带songid逐字命中 songid=$id score=${"%.2f".format(score)} " +
                    "ratio=${"%.2f".format(ratio)} lines=${lines.size}",
            )
            lines
        } else {
            AppLogger.verbose(
                context.applicationContext, TAG,
                "QQ自带songid逐字未命中 songid=$id score=${"%.2f".format(score)}",
            )
            emptyList()
        }
    }

    /** 按歌名+歌手搜索同曲 QRC 逐字歌词（通用回退口）。 */
    suspend fun searchWordLyrics(
        context: Context,
        title: String,
        artist: String,
        referenceLines: List<String>,
        expectedDurationMs: Long = 0L,
    ): List<LyricLine> = withContext(Dispatchers.IO) {
        if (title.isBlank() || referenceLines.isEmpty()) return@withContext emptyList()
        val refNorm = referenceLines.map(LyricMatch::normalizeLyric).filter { it.length >= 2 }
        if (refNorm.isEmpty()) return@withContext emptyList()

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
                if (item.songId.isNotBlank() && !candidates.containsKey(item.songId)) {
                    candidates[item.songId] = item
                }
            }
        }
        if (candidates.isEmpty()) {
            AppLogger.verbose(context.applicationContext, TAG, "QQ逐字回退无候选 title=$title artist=$artist")
            return@withContext emptyList()
        }

        val scored = coroutineScope {
            candidates.values.map { cand ->
                async(Dispatchers.IO) {
                    val lines = fetchBySongId(context, cand.songId)
                    if (lines.size < 3 || lines.none { it.words.isNotEmpty() }) return@async null
                    if (!LyricMatch.durationMatches(lines, expectedDurationMs)) {
                        AppLogger.verbose(
                            context.applicationContext, TAG,
                            "QQ逐字候选时长不符淘汰 songid=${cand.songId} name=${cand.name} " +
                                "expected=${expectedDurationMs}ms",
                        )
                        return@async null
                    }
                    val lyricScore = LyricMatch.lyricScore(lines.map { it.text }, refNorm)
                    val meta = metadataScore(cand, title, artist)
                    ScoredCandidate(cand, lines, lyricScore, meta, lyricScore * 0.45 + meta * 0.55)
                }
            }.awaitAll().filterNotNull()
        }
        if (scored.isEmpty()) {
            AppLogger.verbose(
                context.applicationContext, TAG,
                "QQ逐字回退无逐字候选 title=$title artist=$artist candidates=${candidates.size}",
            )
            return@withContext emptyList()
        }
        val best = scored.maxByOrNull { it.total }!!
        return@withContext if (best.lyricScore >= 0.4 && best.total >= 0.45) {
            AppLogger.verbose(
                context.applicationContext, TAG,
                "QQ逐字回退命中 songid=${best.cand.songId} name=${best.cand.name} " +
                    "artist=${best.cand.artist} lyric=${"%.2f".format(best.lyricScore)} " +
                    "meta=${"%.2f".format(best.meta)} total=${"%.2f".format(best.total)} lines=${best.lines.size}",
            )
            best.lines
        } else {
            AppLogger.verbose(
                context.applicationContext, TAG,
                "QQ逐字回退未命中 title=$title artist=$artist bestLyric=${"%.2f".format(best.lyricScore)}",
            )
            emptyList()
        }
    }

    private data class SearchCandidate(val songId: String, val name: String, val artist: String)
    private data class ScoredCandidate(
        val cand: SearchCandidate,
        val lines: List<LyricLine>,
        val lyricScore: Double,
        val meta: Double,
        val total: Double,
    )

    private fun fetchBySongId(context: Context, songId: String): List<LyricLine> {
        val body = "version=15&miniversion=100&lrctype=4&musicid=$songId"
        val response = httpPost(context, LYRIC_ENDPOINT, body) ?: return emptyList()
        val cipher = cdataRegex.find(response)?.groupValues?.get(1)?.trim().orEmpty()
        if (cipher.isEmpty()) return emptyList()
        val qrcRaw = QqDes3.decrypt(cipher) ?: return emptyList()
        val qrcText = extractLyricContent(qrcRaw)
        if (qrcText.isBlank() || qrcText.lines().none { qrcLineTag.containsMatchIn(it) }) return emptyList()
        val lines = PlatformLyricsDecoder.decode("tx", "qrc", qrcText)
        if (lines.isEmpty() || lines.none { it.words.isNotEmpty() }) return emptyList()
        return lines
    }

    /** 从 QRC XML（<QrcInfos><LyricContent><![CDATA[...]]></QrcInfos>）中剥离逐字正文。 */
    private fun extractLyricContent(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("<")) return unescapeXml(trimmed)
        val cdata = lyricContentCdataRegex.find(trimmed)?.groupValues?.get(1)
            ?: lyricContentAttrRegex.find(trimmed)?.groupValues?.get(1)
        val text = (cdata ?: trimmed).trim()
        return unescapeXml(text)
    }

    private fun unescapeXml(text: String): String = text
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")

    /** 字母 songmid → 数字 songid（歌词接口只认数字 musicid）。 */
    private fun resolveSongIdFromMid(context: Context, mid: String): String? {
        val body = listOf(
            "songmid" to mid,
            "tpl" to "yqq_song_detail",
            "format" to "jsonp",
            "callback" to "getOneSongInfoCallback",
            "jsonpCallback" to "getOneSongInfoCallback",
            "g_tk" to "5381",
            "loginUin" to "0",
            "hostUin" to "0",
            "inCharset" to "utf8",
            "outCharset" to "utf-8",
            "notice" to "0",
            "platform" to "yqq",
            "needNewCode" to "0",
        ).joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
        val raw = httpPost(context, SONG_DETAIL_ENDPOINT, body) ?: return null
        val jsonText = stripJsonp(raw)
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        val first = root.optJSONArray("data")?.optJSONObject(0) ?: return null
        val returnedMid = first.optString("mid").ifBlank { first.optString("songmid") }
        if (returnedMid.isNotBlank() && !returnedMid.equals(mid, ignoreCase = true)) return null
        return normalizeSongId(first.optString("songid").ifBlank { first.optString("id") })
    }

    private fun stripJsonp(raw: String): String {
        val text = raw.trim()
        val start = text.indexOf('(')
        val end = text.lastIndexOf(')')
        return if (start > 0 && end > start) text.substring(start + 1, end) else text
    }

    private fun searchCandidates(context: Context, keyword: String): List<SearchCandidate> {
        val query = listOf(
            "w" to keyword,
            "format" to "json",
            "n" to "10",
            "p" to "1",
            "t" to "0",
            "remoteplace" to "txt.yqq.song",
            "platform" to "yqq.json",
        ).joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
        val body = httpGet(context, "$SEARCH_ENDPOINT?$query") ?: return emptyList()
        val songList = runCatching {
            JSONObject(body).optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list")
        }.getOrNull() ?: return emptyList()
        val result = ArrayList<SearchCandidate>(songList.length())
        for (i in 0 until songList.length()) {
            val item = songList.optJSONObject(i) ?: continue
            val songId = normalizeSongId(item.optString("songid").ifBlank { item.optString("id") })
                ?: continue
            val singerArray = item.optJSONArray("singer")
            val singers = buildString {
                if (singerArray != null) {
                    for (s in 0 until singerArray.length()) {
                        val name = singerArray.optJSONObject(s)?.optString("name").orEmpty()
                        if (name.isNotBlank()) {
                            if (isNotEmpty()) append('、')
                            append(name)
                        }
                    }
                }
            }
            result.add(SearchCandidate(songId, item.optString("songname"), singers))
        }
        return result
    }

    private fun normalizeSongId(value: String?): String? {
        val id = value?.trim().orEmpty()
        val parsed = id.toLongOrNull() ?: return null
        return if (parsed > 0L) parsed.toString() else null
    }

    private fun metadataScore(cand: SearchCandidate, title: String, artist: String): Double {
        val wantTitle = LyricMatch.normalizeLyric(title)
        val wantCore = LyricMatch.normalizeLyric(stripVersionSuffix(title))
        val candName = LyricMatch.normalizeLyric(cand.name)
        val titleScore = when {
            candName == wantTitle -> 1.0
            candName == wantCore -> 0.8
            (wantTitle.length >= 2 && wantTitle in candName) ||
                (wantCore.length >= 2 && wantCore in candName) -> 0.55
            else -> 0.0
        }
        val wantArtist = LyricMatch.normalizeLyric(artist)
        val candArtist = LyricMatch.normalizeLyric(cand.artist)
        val artistScore = when {
            wantArtist.isEmpty() -> 0.5
            candArtist == wantArtist -> 1.0
            (wantArtist.length >= 2 && wantArtist in candArtist) ||
                (candArtist.length >= 2 && candArtist in wantArtist) -> 0.6
            else -> 0.0
        }
        return titleScore * 0.6 + artistScore * 0.4
    }

    private fun stripVersionSuffix(text: String): String =
        text.replace(Regex("[（(][^）)]*[）)]"), "").trim()

    private fun httpGet(context: Context, url: String): String? = request(context, url, null)

    private fun httpPost(context: Context, url: String, body: String): String? =
        request(context, url, body)

    private fun request(context: Context, url: String, body: String?): String? {
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(url).openConnection() as HttpURLConnection
            connection.requestMethod = if (body == null) "GET" else "POST"
            connection.connectTimeout = 12_000
            connection.readTimeout = 12_000
            connection.useCaches = false
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Referer", REFERER)
            if (body != null) {
                val bytes = body.toByteArray(Charsets.UTF_8)
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                connection.setRequestProperty("Content-Length", bytes.size.toString())
                connection.outputStream.use { it.write(bytes) }
            }
            val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
            stream?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val count = input.read(buf)
                    if (count < 0) break
                    total += count
                    if (total > 2 * 1024 * 1024) break
                    out.write(buf, 0, count)
                }
                out.toString("UTF-8")
            }
        } catch (e: Exception) {
            AppLogger.verbose(context.applicationContext, TAG, "QQ逐字歌词请求失败 url=$url: ${e.message}")
            null
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * QQ 音乐专用 3DES（DES-EDE3 / ECB，无 IV）。
     * 与 JCE 标准 DESede 不通用：S 盒/置换与密钥编排按 QQ 客户端自实现，
     * 参考 TaskbarLyrics 的公开实现逐函数移植。
     */
    private object QqDes3 {
        private const val ENCRYPT = 1
        private const val DECRYPT = 0
        private val QQ_KEY = "!@#)(*$%123ZXC!@!@#)(NHL".toByteArray(Charsets.US_ASCII)

        private val BOX1 = intArrayOf(
            14, 4, 13, 1, 2, 15, 11, 8, 3, 10, 6, 12, 5, 9, 0, 7,
            0, 15, 7, 4, 14, 2, 13, 1, 10, 6, 12, 11, 9, 5, 3, 8,
            4, 1, 14, 8, 13, 6, 2, 11, 15, 12, 9, 7, 3, 10, 5, 0,
            15, 12, 8, 2, 4, 9, 1, 7, 5, 11, 3, 14, 10, 0, 6, 13,
        )
        private val BOX2 = intArrayOf(
            15, 1, 8, 14, 6, 11, 3, 4, 9, 7, 2, 13, 12, 0, 5, 10,
            3, 13, 4, 7, 15, 2, 8, 15, 12, 0, 1, 10, 6, 9, 11, 5,
            0, 14, 7, 11, 10, 4, 13, 1, 5, 8, 12, 6, 9, 3, 2, 15,
            13, 8, 10, 1, 3, 15, 4, 2, 11, 6, 7, 12, 0, 5, 14, 9,
        )
        private val BOX3 = intArrayOf(
            10, 0, 9, 14, 6, 3, 15, 5, 1, 13, 12, 7, 11, 4, 2, 8,
            13, 7, 0, 9, 3, 4, 6, 10, 2, 8, 5, 14, 12, 11, 15, 1,
            13, 6, 4, 9, 8, 15, 3, 0, 11, 1, 2, 12, 5, 10, 14, 7,
            1, 10, 13, 0, 6, 9, 8, 7, 4, 15, 14, 3, 11, 5, 2, 12,
        )
        private val BOX4 = intArrayOf(
            7, 13, 14, 3, 0, 6, 9, 10, 1, 2, 8, 5, 11, 12, 4, 15,
            13, 8, 11, 5, 6, 15, 0, 3, 4, 7, 2, 12, 1, 10, 14, 9,
            10, 6, 9, 0, 12, 11, 7, 13, 15, 1, 3, 14, 5, 2, 8, 4,
            3, 15, 0, 6, 10, 10, 13, 8, 9, 4, 5, 11, 12, 7, 2, 14,
        )
        private val BOX5 = intArrayOf(
            2, 12, 4, 1, 7, 10, 11, 6, 8, 5, 3, 15, 13, 0, 14, 9,
            14, 11, 2, 12, 4, 7, 13, 1, 5, 0, 15, 10, 3, 9, 8, 6,
            4, 2, 1, 11, 10, 13, 7, 8, 15, 9, 12, 5, 6, 3, 0, 14,
            11, 8, 12, 7, 1, 14, 2, 13, 6, 15, 0, 9, 10, 4, 5, 3,
        )
        private val BOX6 = intArrayOf(
            12, 1, 10, 15, 9, 2, 6, 8, 0, 13, 3, 4, 14, 7, 5, 11,
            10, 15, 4, 2, 7, 12, 9, 5, 6, 1, 13, 14, 0, 11, 3, 8,
            9, 14, 15, 5, 2, 8, 12, 3, 7, 0, 4, 10, 1, 13, 11, 6,
            4, 3, 2, 12, 9, 5, 15, 10, 11, 14, 1, 7, 6, 0, 8, 13,
        )
        private val BOX7 = intArrayOf(
            4, 11, 2, 14, 15, 0, 8, 13, 3, 12, 9, 7, 5, 10, 6, 1,
            13, 0, 11, 7, 4, 9, 1, 10, 14, 3, 5, 12, 2, 15, 8, 6,
            1, 4, 11, 13, 12, 3, 7, 14, 10, 15, 6, 8, 0, 5, 9, 2,
            6, 11, 13, 8, 1, 4, 10, 7, 9, 5, 0, 15, 14, 2, 3, 12,
        )
        private val BOX8 = intArrayOf(
            13, 2, 8, 4, 6, 15, 11, 1, 10, 9, 3, 14, 5, 0, 12, 7,
            1, 15, 13, 8, 10, 3, 7, 4, 12, 5, 6, 11, 0, 14, 9, 2,
            7, 11, 4, 1, 9, 12, 14, 2, 0, 6, 10, 13, 15, 3, 5, 8,
            2, 1, 14, 7, 4, 10, 8, 13, 15, 12, 9, 0, 3, 5, 6, 11,
        )
        private val KEY_RND_SHIFT = intArrayOf(1, 1, 2, 2, 2, 2, 2, 2, 1, 2, 2, 2, 2, 2, 2, 1)
        private val KEY_PERM_C = intArrayOf(
            56, 48, 40, 32, 24, 16, 8, 0, 57, 49, 41, 33, 25, 17, 9, 1,
            58, 50, 42, 34, 26, 18, 10, 2, 59, 51, 43, 35,
        )
        private val KEY_PERM_D = intArrayOf(
            62, 54, 46, 38, 30, 22, 14, 6, 61, 53, 45, 37, 29, 21, 13, 5,
            60, 52, 44, 36, 28, 20, 12, 4, 27, 19, 11, 3,
        )
        private val KEY_COMPRESSION = intArrayOf(
            13, 16, 10, 23, 0, 4, 2, 27, 14, 5, 20, 9, 22, 18, 11, 3,
            25, 7, 15, 6, 26, 19, 12, 1, 40, 51, 30, 36, 46, 54, 29, 39,
            50, 44, 32, 47, 43, 48, 38, 55, 33, 52, 45, 41, 49, 35, 28, 31,
        )
        private val SCHEDULE = Array(3) { Array(16) { IntArray(6) } }

        init {
            tripleDesKeySetup(QQ_KEY, SCHEDULE, DECRYPT)
        }

        /** hex → 3DES → raw deflate → UTF-8；非 hex 明文原样返回。 */
        fun decrypt(input: String): String? {
            val text = input.trim()
            if (text.isEmpty()) return null
            if (!isHex(text)) return text
            val enc = hexToBytes(text)
            if (enc.size % 8 != 0) return null
            val out = ByteArray(enc.size)
            val inp = ByteArray(8)
            val tmp = ByteArray(8)
            var i = 0
            while (i < enc.size) {
                val bs = minOf(8, enc.size - i)
                inp.fill(0)
                for (j in 0 until bs) inp[j] = enc[i + j]
                tripleDesCrypt(inp, tmp, SCHEDULE)
                for (j in 0 until bs) out[i + j] = tmp[j]
                i += 8
            }
            return inflateRaw(out).toString(Charsets.UTF_8)
        }

        private fun isHex(s: String): Boolean =
            s.length % 2 == 0 && s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

        private fun hexToBytes(s: String): ByteArray {
            val out = ByteArray(s.length / 2)
            for (i in out.indices) {
                out[i] = ((hexVal(s[i * 2]) shl 4) or hexVal(s[i * 2 + 1])).toByte()
            }
            return out
        }

        private fun hexVal(c: Char): Int = when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> 0
        }

        private fun inflateRaw(data: ByteArray): ByteArray {
            val inflater = Inflater(true)
            return try {
                inflater.setInput(data)
                val out = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                while (!inflater.finished()) {
                    val count = inflater.inflate(buf)
                    if (count == 0) break
                    out.write(buf, 0, count)
                }
                out.toByteArray()
            } catch (_: Exception) {
                // 少数响应使用标准 zlib 头，回退一次
                InflaterInputStream(ByteArrayInputStream(data)).use { stream ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(4096)
                    while (true) {
                        val n = stream.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                }
            } finally {
                inflater.end()
            }
        }

        private fun gba(a: ByteArray, b: Int, c: Int): Int =
            ((a[(b / 32) * 4 + 3 - ((b % 32) / 8)].toInt() and 0xFF) ushr (7 - (b % 8)) and 1) shl c

        private fun gbR(a: Int, b: Int, c: Int): Int = ((a ushr (31 - b)) and 1) shl c

        private fun gbL(a: Int, b: Int, c: Int): Int = ((a shl b) and Int.MIN_VALUE) ushr c

        private fun fsb(a: Int): Int = (a and 0x20) or ((a and 0x1f) ushr 1) or ((a and 0x01) shl 4)

        private fun keySchedule(key: ByteArray, offset: Int, schedule: Array<IntArray>, mode: Int) {
            var c = 0
            var d = 0
            for (i in 0 until 28) {
                c = c or gba(key, KEY_PERM_C[i] + offset * 8, 31 - i)
                d = d or gba(key, KEY_PERM_D[i] + offset * 8, 31 - i)
            }
            for (i in 0 until 16) {
                val shift = KEY_RND_SHIFT[i]
                c = ((c shl shift) or (c ushr (28 - shift))) and -0x10
                d = ((d shl shift) or (d ushr (28 - shift))) and -0x10
                val toGen = if (mode == DECRYPT) 15 - i else i
                for (k in 0 until 6) schedule[toGen][k] = 0
                for (k in 0 until 24) {
                    schedule[toGen][k / 8] =
                        (schedule[toGen][k / 8] or gbR(c, KEY_COMPRESSION[k], 7 - (k % 8))) and 0xFF
                }
                for (k in 24 until 48) {
                    schedule[toGen][k / 8] =
                        (schedule[toGen][k / 8] or gbR(d, KEY_COMPRESSION[k] - 27, 7 - (k % 8))) and 0xFF
                }
            }
        }

        private fun tripleDesKeySetup(key: ByteArray, schedule: Array<Array<IntArray>>, mode: Int) {
            if (mode == ENCRYPT) {
                keySchedule(key, 0, schedule[0], ENCRYPT)
                keySchedule(key, 8, schedule[1], DECRYPT)
                keySchedule(key, 16, schedule[2], ENCRYPT)
            } else {
                keySchedule(key, 0, schedule[2], DECRYPT)
                keySchedule(key, 8, schedule[1], ENCRYPT)
                keySchedule(key, 16, schedule[0], DECRYPT)
            }
        }

        private fun initialPermutation(state: IntArray, input: ByteArray) {
            state[0] = gba(input, 57, 31) or gba(input, 49, 30) or gba(input, 41, 29) or
                gba(input, 33, 28) or gba(input, 25, 27) or gba(input, 17, 26) or
                gba(input, 9, 25) or gba(input, 1, 24) or gba(input, 59, 23) or
                gba(input, 51, 22) or gba(input, 43, 21) or gba(input, 35, 20) or
                gba(input, 27, 19) or gba(input, 19, 18) or gba(input, 11, 17) or
                gba(input, 3, 16) or gba(input, 61, 15) or gba(input, 53, 14) or
                gba(input, 45, 13) or gba(input, 37, 12) or gba(input, 29, 11) or
                gba(input, 21, 10) or gba(input, 13, 9) or gba(input, 5, 8) or
                gba(input, 63, 7) or gba(input, 55, 6) or gba(input, 47, 5) or
                gba(input, 39, 4) or gba(input, 31, 3) or gba(input, 23, 2) or
                gba(input, 15, 1) or gba(input, 7, 0)
            state[1] = gba(input, 56, 31) or gba(input, 48, 30) or gba(input, 40, 29) or
                gba(input, 32, 28) or gba(input, 24, 27) or gba(input, 16, 26) or
                gba(input, 8, 25) or gba(input, 0, 24) or gba(input, 58, 23) or
                gba(input, 50, 22) or gba(input, 42, 21) or gba(input, 34, 20) or
                gba(input, 26, 19) or gba(input, 18, 18) or gba(input, 10, 17) or
                gba(input, 2, 16) or gba(input, 60, 15) or gba(input, 52, 14) or
                gba(input, 44, 13) or gba(input, 36, 12) or gba(input, 28, 11) or
                gba(input, 20, 10) or gba(input, 12, 9) or gba(input, 4, 8) or
                gba(input, 62, 7) or gba(input, 54, 6) or gba(input, 46, 5) or
                gba(input, 38, 4) or gba(input, 30, 3) or gba(input, 22, 2) or
                gba(input, 14, 1) or gba(input, 6, 0)
        }

        private fun inverseInitialPermutation(state: IntArray, output: ByteArray) {
            val oi = intArrayOf(3, 2, 1, 0, 7, 6, 5, 4)
            val bo = intArrayOf(7, 6, 5, 4, 3, 2, 1, 0)
            for (i in 0 until 8) {
                output[oi[i]] = (
                    gbR(state[1], bo[i], 7) or gbR(state[0], bo[i], 6) or
                        gbR(state[1], bo[i] + 8, 5) or gbR(state[0], bo[i] + 8, 4) or
                        gbR(state[1], bo[i] + 16, 3) or gbR(state[0], bo[i] + 16, 2) or
                        gbR(state[1], bo[i] + 24, 1) or gbR(state[0], bo[i] + 24, 0)
                    ).toByte()
            }
        }

        private fun f(stateIn: Int, key: IntArray): Int {
            val t1 = gbL(stateIn, 31, 0) or ((stateIn and -0x10000000) ushr 1) or
                gbL(stateIn, 4, 5) or gbL(stateIn, 3, 6) or
                ((stateIn and 0x0f000000) ushr 3) or
                gbL(stateIn, 8, 11) or gbL(stateIn, 7, 12) or
                ((stateIn and 0x00f00000) ushr 5) or
                gbL(stateIn, 12, 17) or gbL(stateIn, 11, 18) or
                ((stateIn and 0x000f0000) ushr 7) or
                gbL(stateIn, 16, 23)
            val t2 = gbL(stateIn, 15, 0) or ((stateIn and 0x0000f000) shl 15) or
                gbL(stateIn, 20, 5) or gbL(stateIn, 19, 6) or
                ((stateIn and 0x00000f00) shl 13) or
                gbL(stateIn, 24, 11) or gbL(stateIn, 23, 12) or
                ((stateIn and 0x000000f0) shl 11) or
                gbL(stateIn, 28, 17) or gbL(stateIn, 27, 18) or
                ((stateIn and 0x0000000f) shl 9) or
                gbL(stateIn, 0, 23)
            val x0 = ((t1 ushr 24) and 0xFF) xor (key[0] and 0xFF)
            val x1 = ((t1 ushr 16) and 0xFF) xor (key[1] and 0xFF)
            val x2 = ((t1 ushr 8) and 0xFF) xor (key[2] and 0xFF)
            val x3 = ((t2 ushr 24) and 0xFF) xor (key[3] and 0xFF)
            val x4 = ((t2 ushr 16) and 0xFF) xor (key[4] and 0xFF)
            val x5 = ((t2 ushr 8) and 0xFF) xor (key[5] and 0xFF)
            val s = (BOX1[fsb(x0 ushr 2)] shl 28) or
                (BOX2[fsb(((x0 and 3) shl 4) or (x1 ushr 4))] shl 24) or
                (BOX3[fsb(((x1 and 0x0f) shl 2) or (x2 ushr 6))] shl 20) or
                (BOX4[fsb(x2 and 0x3f)] shl 16) or
                (BOX5[fsb(x3 ushr 2)] shl 12) or
                (BOX6[fsb(((x3 and 3) shl 4) or (x4 ushr 4))] shl 8) or
                (BOX7[fsb(((x4 and 0x0f) shl 2) or (x5 ushr 6))] shl 4) or
                BOX8[fsb(x5 and 0x3f)]
            return gbL(s, 15, 0) or gbL(s, 6, 1) or gbL(s, 19, 2) or gbL(s, 20, 3) or
                gbL(s, 28, 4) or gbL(s, 11, 5) or gbL(s, 27, 6) or gbL(s, 16, 7) or
                gbL(s, 0, 8) or gbL(s, 14, 9) or gbL(s, 22, 10) or gbL(s, 25, 11) or
                gbL(s, 4, 12) or gbL(s, 17, 13) or gbL(s, 30, 14) or gbL(s, 9, 15) or
                gbL(s, 1, 16) or gbL(s, 7, 17) or gbL(s, 23, 18) or gbL(s, 13, 19) or
                gbL(s, 31, 20) or gbL(s, 26, 21) or gbL(s, 2, 22) or gbL(s, 8, 23) or
                gbL(s, 18, 24) or gbL(s, 12, 25) or gbL(s, 29, 26) or gbL(s, 5, 27) or
                gbL(s, 21, 28) or gbL(s, 10, 29) or gbL(s, 3, 30) or gbL(s, 24, 31)
        }

        private fun crypt(input: ByteArray, output: ByteArray, key: Array<IntArray>) {
            val state = IntArray(2)
            initialPermutation(state, input)
            for (i in 0 until 15) {
                val t = state[1]
                state[1] = f(state[1], key[i]) xor state[0]
                state[0] = t
            }
            state[0] = f(state[1], key[15]) xor state[0]
            inverseInitialPermutation(state, output)
        }

        private fun tripleDesCrypt(input: ByteArray, output: ByteArray, key: Array<Array<IntArray>>) {
            crypt(input, output, key[0])
            crypt(output, output, key[1])
            crypt(output, output, key[2])
        }
    }
}
