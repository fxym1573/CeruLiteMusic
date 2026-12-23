package com.cerulite.music.data

import android.content.Context
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

private const val TAG = "NeteaseYrcClient"

/**
 * 网易云官方 YRC 逐字歌词内置客户端。
 *
 * 与酷我内置客户端同思路：宿主用歌曲自带的网易云 rid 直取官方逐字原文，
 * 不依赖插件是否实现 yrc，也不经过跨平台搜索匹配（避免同歌名不同版本的时间轴错配）。
 *
 * 请求 https://music.163.com/api/song/lyric/v1?id=<rid>&lv=-1&yv=-1
 * 取 yrc.lyric 明文，由 PlatformLyricsDecoder.decode("wy", "yrc", ...) 解析，
 * 再用参考逐行歌词做文本相似度、用播放时长做跨度校验。
 */
object NeteaseYrcClient {

    private const val ENDPOINT = "https://music.163.com/api/song/lyric/v1"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/113.0.0.0 Safari/537.36"

    suspend fun fetchLinesByRid(
        context: Context,
        rid: String?,
        referenceLines: List<String>,
        expectedDurationMs: Long = 0L,
    ): List<LyricLine> = withContext(Dispatchers.IO) {
        val normalized = rid?.trim().orEmpty().removePrefix("MUSIC_")
        if (normalized.isEmpty() || referenceLines.isEmpty()) return@withContext emptyList()
        val refNorm = referenceLines.map(LyricMatch::normalizeLyric).filter { it.length >= 2 }
        if (refNorm.isEmpty()) return@withContext emptyList()
        try {
            val url = URL("$ENDPOINT?id=$normalized&lv=-1&yv=-1")
            var connection: HttpURLConnection? = null
            val body = try {
                connection = url.openConnection() as HttpURLConnection
                connection.requestMethod = "GET"
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                connection.useCaches = false
                connection.setRequestProperty("User-Agent", USER_AGENT)
                connection.setRequestProperty("Referer", "https://music.163.com")
                val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
                stream?.use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(8 * 1024)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > 2 * 1024 * 1024) break
                        output.write(buffer, 0, count)
                    }
                    output.toString("UTF-8")
                }.orEmpty()
            } finally {
                connection?.disconnect()
            }
            if (body.isBlank()) return@withContext emptyList()
            val root = runCatching { JSONObject(body) }.getOrNull() ?: return@withContext emptyList()
            if (root.optInt("code", -1) != 200) return@withContext emptyList()
            val yrcText = root.optJSONObject("yrc")?.optString("lyric").orEmpty()
            if (yrcText.isBlank()) {
                AppLogger.verbose(context.applicationContext, TAG, "官方 YRC 为空 rid=$normalized")
                return@withContext emptyList()
            }
            val lines = PlatformLyricsDecoder.decode("wy", "yrc", yrcText)
            if (lines.size < 3 || lines.none { it.words.isNotEmpty() }) {
                AppLogger.verbose(context.applicationContext, TAG, "官方 YRC 解析为空 rid=$normalized len=${yrcText.length}")
                return@withContext emptyList()
            }
            val ratio = LyricMatch.durationRatio(lines, expectedDurationMs)
            if (!LyricMatch.durationMatches(lines, expectedDurationMs)) {
                AppLogger.verbose(
                    context.applicationContext, TAG,
                    "官方 YRC 时长不匹配 rid=$normalized ratio=${"%.2f".format(ratio)} " +
                        "expected=${expectedDurationMs}ms lines=${lines.size}",
                )
                return@withContext emptyList()
            }
            val score = LyricMatch.lyricScore(lines.map { it.text }, refNorm)
            if (score >= 0.35) {
                AppLogger.verbose(
                    context.applicationContext, TAG,
                    "官方 YRC 逐字命中 rid=$normalized score=${"%.2f".format(score)} " +
                        "ratio=${"%.2f".format(ratio)} lines=${lines.size}",
                )
                lines
            } else {
                AppLogger.verbose(
                    context.applicationContext, TAG,
                    "官方 YRC 文本不匹配 rid=$normalized score=${"%.2f".format(score)}",
                )
                emptyList()
            }
        } catch (e: Exception) {
            AppLogger.verbose(
                context.applicationContext, TAG,
                "官方 YRC 获取失败 rid=$normalized: ${e.message}",
            )
            emptyList()
        }
    }
}
