package com.cerulite.music.data

import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import java.io.ByteArrayInputStream
import java.nio.charset.Charset
import kotlin.math.abs

/**
 * 平台歌词通用解码器。
 *
 * 目标：把「平台专有的歌词格式解密/解析」收敛到 App 一处，
 * 任何音源插件只要回传 (platform, format, 原始歌词)，即可复用。
 * 同一平台（如酷狗 kg）换音源插件时无需各写一套解密逻辑。
 *
 * 已支持：
 *  - format = "krc" 酷狗 KRC：krc1 头 → 16字节固定key XOR → zlib inflate → 逐字文本
 *  - format = "kwkrc" 酷我新版 KRC：明文头 + zlib → base64 → "yeelion" XOR → GB18030
 *  - format = "yrc" 网易云 YRC：[行起始,行时长](字绝对起始,字时长,0)字 …
 *  - format = "qrc"/"lxlrc"/"lrc"：纯文本解析
 *
 * 逐字标记同时兼容三种（圆括号是 QQ QRC / 其他插件在用，不能破坏）：
 *  - <relStart,dur,flag>字   酷狗 KRC，时间相对行起点
 *  - 字(absStart,dur)        QRC 风格，绝对毫秒
 *  - (absStart,dur,0)字      网易云 YRC，绝对毫秒
 */
object PlatformLyricsDecoder {

    private const val TAG = "PlatformLyricsDecoder"

    /** 酷狗 KRC 固定 16 字节 XOR key（ASCII: @GAw^t2GQ61- + 4 字节） */
    private val KRC_KEY = byteArrayOf(
        64, 71, 97, 119, 94, 50, 116, 71,
        81, 54, 49, 45, 206.toByte(), 210.toByte(), 110, 105,
    )

    // [startMs,lineDur]<...> 或 [startMs,lineDur]字(...)  —— 两种都用同一行头
    private val krcLineTag = Regex("""^\[(\d+),(\d+)\](.*)$""")
    private val offsetTag = Regex("""\[offset:\s*([+-]?\d+)\]""", RegexOption.IGNORE_CASE)
    // 酷狗尖括号逐字：<相对起始ms,持续ms,标志>字
    private val krcWordTag = Regex("""<(\d+),(\d+),(?:\d+)>([^<]*)""")
    // QRC 圆括号逐字：字(绝对起始ms,持续ms) —— 其他插件在用
    private val qrcWordTag = Regex("""(.*?)\((\d+),(\d+)\)""")
    // LRC 逐行时间 [mm:ss.xx]
    private val lrcTimeTag = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]""")
    // 网易云 YRC 行头 [行起始ms,行时长ms] 与逐字时间戳 (字绝对起始ms,字时长ms,0)
    private val yrcLineTag = Regex("""^\[(-?\d+),(\d+)\](.*)$""")
    private val yrcWordStamp = Regex("""\((\d+),(\d+),\d+\)""")

    /**
     * 通用入口。platform/format 均大小写不敏感。
     * 返回带 words[] 的逐字行；解密或解析失败返回空列表，调用方回退到逐行歌词。
     */
    fun decode(platform: String?, format: String?, raw: String?): List<LyricLine> {
        if (raw.isNullOrBlank()) return emptyList()
        return when (format?.trim()?.lowercase()) {
            "krc" -> decodeKrc(raw)
            "kwkrc" -> decodeKuwoKrc(raw)
            "yrc" -> decodeYrc(raw)
            "qrc" -> decodeQrcLike(raw) // 已解密的 QRC 明文（XML 由上层剥离）
            "lxlrc" -> decodeLrcLike(raw) // 网易 lxlrc 预留：当前按逐行，逐字待补
            "lrc" -> decodeLrcLike(raw)
            else -> {
                // 未标注格式：尝试识别，失败再按 LRC
                when {
                    isYrcPayload(raw) -> decodeYrc(raw)
                    isKrcPayload(raw) -> decodeKrc(raw)
                    else -> decodeLrcLike(raw)
                }
            }
        }
    }

    /** 网易云官方 YRC 明文（含 JSON 制作名单行 + `[start,dur](abs,dur,0)字` 逐字行）。 */
    fun decodeYrc(raw: String): List<LyricLine> {
        if (raw.isBlank()) return emptyList()
        val offsetMs = offsetTag.find(raw)?.groupValues?.get(1)?.toLongOrNull()?.let { it * 10L } ?: 0L
        val result = mutableListOf<LyricLine>()
        raw.lineSequence().forEach { rawLine ->
            val line = rawLine.trim('\uFEFF').trimEnd()
            if (line.isBlank()) return@forEach
            if (line.startsWith("{")) {
                // 制作名单 JSON 行：{"t":0,"c":[{"tx":"作词: "},...]}。
                // 新版 YRC 的 JSON 行可能自带 tr:[相对偏移,字时长]，有完整逐字才保留。
                val obj = runCatching { JSONObject(line) }.getOrNull() ?: return@forEach
                val t = obj.optLong("t", -1L)
                val cells = obj.optJSONArray("c") ?: return@forEach
                val words = mutableListOf<LyricWord>()
                for (i in 0 until cells.length()) {
                    val cell = cells.optJSONObject(i) ?: continue
                    val tx = cell.optString("tx")
                    if (tx.isEmpty()) continue
                    val tr = cell.optJSONArray("tr")
                    if (t >= 0 && tr != null && tr.length() >= 2) {
                        val rel = tr.optLong(0, 0L)
                        val dur = tr.optLong(1, 0L)
                        val start = (t + rel - offsetMs).coerceAtLeast(0L)
                        words += LyricWord(tx, start, (start + dur).coerceAtLeast(start))
                    } else {
                        words += LyricWord(tx, 0L, 0L)
                    }
                }
                if (t >= 0 && words.isNotEmpty() && words.all { it.endTimeMs > it.startTimeMs }) {
                    result += LyricLine((t - offsetMs).coerceAtLeast(0L), words.joinToString("") { it.text }, words)
                }
                return@forEach
            }
            val m = yrcLineTag.find(line) ?: return@forEach
            val startMs = m.groupValues[1].toLongOrNull() ?: return@forEach
            val body = m.groupValues[3]
            if (body.isBlank()) return@forEach
            val stamps = yrcWordStamp.findAll(body).toList()
            if (stamps.isEmpty()) return@forEach
            val words = mutableListOf<LyricWord>()
            stamps.forEachIndexed { index, stamp ->
                val abs = stamp.groupValues[1].toLongOrNull() ?: 0L
                val dur = stamp.groupValues[2].toLongOrNull() ?: 0L
                val from = stamp.range.endInclusive + 1
                val to = if (index + 1 < stamps.size) stamps[index + 1].range.first else body.length
                val wordText = body.substring(from, to)
                if (wordText.isEmpty()) return@forEachIndexed
                val s = (abs - offsetMs).coerceAtLeast(0L)
                words += LyricWord(wordText, s, (s + dur).coerceAtLeast(s))
            }
            if (words.isEmpty()) return@forEach
            result += LyricLine((startMs - offsetMs).coerceAtLeast(0L), words.joinToString("") { it.text }, words)
        }
        return result.sortedBy { it.timeMs }
    }

    /**
     * 酷狗 KRC：base64 → 校验 krc1 头 → 去头后 16 字节循环 XOR → zlib inflate → 逐字文本。
     * 兼容 raw 已经是明文 KRC 文本的情况（某些插件可能自行解密）。
     */
    fun decodeKrc(raw: String): List<LyricLine> {
        val text = try {
            val compact = raw.replace(Regex("""\s"""), "")
            val decoded = Base64.decode(compact, Base64.DEFAULT)
            if (decoded.size <= 4) return parseKrcLike(raw)
            val magic = String(decoded.copyOfRange(0, 4), Charsets.US_ASCII)
            if (magic != "krc1") return parseKrcLike(raw) // 非 KRC 容器，当作明文
            val body = decoded.copyOfRange(4, decoded.size)
            for (i in body.indices) {
                body[i] = (body[i].toInt() xor (KRC_KEY[i % KRC_KEY.size].toInt() and 0xFF)).toByte()
            }
            val inflated = inflate(body)
            String(inflated, Charsets.UTF_8)
        } catch (e: Exception) {
            // base64/inflate 任一失败：当作明文 KRC 再试一次
            return parseKrcLike(raw)
        }
        return parseKrcLike(text)
    }

    /**
     * 酷我新版逐字歌词（newlyric.kuwo.cn/newlyric.lrc）：
     * 响应体 = 明文元信息(tp=content...) + \r\n\r\n + zlib压缩(base64字符串)
     * base64 → XOR("yeelion") → GB18030 得到 KRC 明文，形如
     *   [kuwo:127]\n[00:00.000]<1589,-1589>卜<3405,227>卦...
     * 尖括号两值是酷我专有的 (a,b)，换算成相对毫秒：
     *   start = abs(a+b)/(k1*2)，dur = abs(a-b)/(k2*2)
     *   k1/k2 来自 [kuwo:N]（八进制解析后 /10 与 %10）。
     * 这里转换回通用 KRC 文本，交给 parseKrcLike 统一解析为逐字行。
     */
    fun decodeKuwoKrc(raw: String): List<LyricLine> {
        val text = try {
            val compact = raw.replace(Regex("""\s"""), "")
            val decoded = Base64.decode(compact, Base64.DEFAULT)
            // 找 \r\n\r\n 分隔：元信息之后是 zlib 数据
            var sep = -1
            for (i in 0 until decoded.size - 3) {
                if (decoded[i] == 13.toByte() && decoded[i + 1] == 10.toByte() &&
                    decoded[i + 2] == 13.toByte() && decoded[i + 3] == 10.toByte()) { sep = i; break }
            }
            if (sep < 0) return parseKuwoKrcText(raw)
            val zipped = decoded.copyOfRange(sep + 4, decoded.size)
            val inflated = inflate(zipped)
            val b64Text = String(inflated, Charsets.US_ASCII).trim()
            val cipher = Base64.decode(b64Text, Base64.DEFAULT)
            val key = KW_KRC_KEY
            for (i in cipher.indices) {
                cipher[i] = (cipher[i].toInt() xor (key[i % key.size].toInt() and 0xFF)).toByte()
            }
            String(cipher, Charset.forName("GB18030"))
        } catch (e: Exception) {
            return parseKuwoKrcText(raw)
        }
        return parseKuwoKrcText(text)
    }

    private val KW_KRC_KEY = "yeelion".toByteArray(Charsets.US_ASCII)
    private val kuwoMetaTag = Regex("""\[kuwo:(\d+)\]""", RegexOption.IGNORE_CASE)
    private val kuwoLineTag = Regex("""^\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\](.*)$""")
    private val kuwoWordTag = Regex("""<(-?\d+),(-?\d+)>([^<]*)""")

    /** 把酷我 KRC 明文换算成通用 KRC 逐字文本，再走统一解析器 */
    private fun parseKuwoKrcText(text: String): List<LyricLine> {
        if (text.isBlank()) return emptyList()
        val kv = kuwoMetaTag.find(text)?.groupValues?.get(1)
        val value = if (kv != null) (kv.toIntOrNull(8) ?: 87) else 87
        val k1 = (value / 10).coerceAtLeast(1)
        val k2 = (value % 10).coerceAtLeast(1)

        val converted = StringBuilder()
        text.lineSequence().forEach { line ->
            val m = kuwoLineTag.find(line.trimStart('\uFEFF')) ?: return@forEach
            val mins = m.groupValues[1].toLongOrNull() ?: 0L
            val secs = m.groupValues[2].toLongOrNull() ?: 0L
            val frac = m.groupValues[3]
            val ms = when {
                frac.isEmpty() -> 0L
                frac.length == 1 -> frac.toLong() * 100
                frac.length == 2 -> frac.toLong() * 10
                else -> frac.take(3).toLong()
            }
            val startMs = mins * 60_000 + secs * 1_000 + ms
            val body = m.groupValues[4]
            var out = ""
            kuwoWordTag.findAll(body).forEach { wm ->
                val a = wm.groupValues[1].toLongOrNull() ?: 0L
                val b = wm.groupValues[2].toLongOrNull() ?: 0L
                val rel = abs(a + b) / (k1 * 2L)
                val dur = abs(a - b) / (k2 * 2L)
                out += "<$rel,$dur,0>${wm.groupValues[3]}"
            }
            if (out.isEmpty()) {
                // 无逐字标记：整行作为一个字（时间落在行起点）
                val plain = body.replace(kuwoWordTag, "").trim()
                if (plain.isEmpty()) return@forEach
                out = "<0,0,0>$plain"
            }
            converted.append("[$startMs,3000]$out\n")
        }
        return parseKrcLike(converted.toString())
    }

    /** zlib inflate（KRC 使用带 2 字节头的标准 zlib 流） */
    private fun inflate(data: ByteArray): ByteArray {
        return try {
            InflaterInputStream(ByteArrayInputStream(data)).use { stream ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                var n = stream.read(buf)
                while (n > 0) {
                    out.write(buf, 0, n)
                    n = stream.read(buf)
                }
                out.toByteArray()
            }
        } catch (e: Exception) {
            // 少数响应跳过了 zlib 头，回退到 raw deflate
            val inflater = Inflater(true)
            try {
                inflater.setInput(data)
                val out = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                while (!inflater.finished()) {
                    val count = inflater.inflate(buf)
                    if (count == 0) break
                    out.write(buf, 0, count)
                }
                out.toByteArray()
            } finally {
                inflater.end()
            }
        }
    }

    private fun isKrcPayload(raw: String): Boolean {
        val compact = raw.replace(Regex("""\s"""), "")
        if (compact.startsWith("a3Jj")) return true // base64 的 "krc1"
        return krcWordTag.containsMatchIn(raw) || krcLineTag.containsMatchIn(raw)
    }

    private fun isYrcPayload(raw: String): Boolean =
        yrcWordStamp.containsMatchIn(raw) &&
            (yrcLineTag.containsMatchIn(raw.lineSequence().firstOrNull { it.startsWith("[") }.orEmpty()) ||
                raw.contains("\"t\":"))

    /**
     * 解析 KRC/QRC 明文为逐字行。
     * 同时兼容 <rel,dur,flag>字（相对行起点）与 字(abs,dur)（绝对毫秒）。
     * 若一行同时出现两种，以先出现者为准，避免混用造成时间错乱。
     */
    private fun parseKrcLike(text: String): List<LyricLine> {
        if (text.isBlank()) return emptyList()
        val offsetMs = offsetTag.find(text)?.groupValues?.get(1)?.toLongOrNull()?.let { it * 10L } ?: 0L
        val result = mutableListOf<LyricLine>()

        // 先看是否含酷狗尖括号标记
        val hasKrcWords = krcWordTag.containsMatchIn(text)
        val hasQrcWords = qrcWordTag.containsMatchIn(text)

        text.lineSequence().forEach { rawLine ->
            val line = rawLine.trim('\uFEFF').trimEnd()
            val m = krcLineTag.find(line) ?: return@forEach
            val startMs = m.groupValues[1].toLongOrNull() ?: return@forEach
            val body = m.groupValues[3]
            if (body.isBlank()) return@forEach

            val words = mutableListOf<LyricWord>()
            when {
                hasKrcWords && krcWordTag.containsMatchIn(body) -> {
                    // 酷狗：<相对起始,持续,标志>字 —— 时间相对本行起点
                    var cursor = 0
                    krcWordTag.findAll(body).forEach { wm ->
                        if (wm.range.first > cursor) {
                            val prefix = body.substring(cursor, wm.range.first).trim()
                            if (prefix.isNotEmpty()) {
                                val s = (startMs - offsetMs).coerceAtLeast(0L)
                                words += LyricWord(prefix, s, s)
                            }
                        }
                        val rel = wm.groupValues[1].toLongOrNull() ?: 0L
                        val dur = wm.groupValues[2].toLongOrNull() ?: 0L
                        val wordText = wm.groupValues[3]
                        if (wordText.isNotEmpty()) {
                            val s = (startMs + rel - offsetMs).coerceAtLeast(0L)
                            words += LyricWord(wordText, s, (s + dur).coerceAtLeast(s))
                        }
                        cursor = wm.range.endInclusive + 1
                    }
                    if (cursor < body.length) {
                        val tail = body.substring(cursor).trim()
                        if (tail.isNotEmpty()) {
                            val s = (startMs - offsetMs).coerceAtLeast(0L)
                            words += LyricWord(tail, s, s)
                        }
                    }
                }
                hasQrcWords && qrcWordTag.containsMatchIn(body) -> {
                    // QRC 风格：字(绝对起始,持续) —— 与 LyricsParser.parseKrc 语义一致
                    var cursor = 0
                    qrcWordTag.findAll(body).forEach { wm ->
                        val before = wm.groupValues[1]
                        val abs = wm.groupValues[2].toLongOrNull() ?: 0L
                        val dur = wm.groupValues[3].toLongOrNull() ?: 0L
                        if (before.isNotEmpty()) {
                            words += LyricWord(before, (abs - offsetMs).coerceAtLeast(0L), (abs + dur - offsetMs).coerceAtLeast(0L))
                        }
                        cursor = wm.range.endInclusive + 1
                    }
                    if (cursor < body.length) {
                        val tail = body.substring(cursor).trim()
                        if (tail.isNotEmpty()) {
                            val s = (startMs - offsetMs).coerceAtLeast(0L)
                            words += LyricWord(tail, s, s)
                        }
                    }
                }
                else -> {
                    // 无逐字标记：不生成字级数据，整行按逐行歌词显示
                }
            }

            val cleanText = words.joinToString("") { it.text }.trim()
            if (cleanText.isEmpty()) return@forEach
            result += LyricLine((startMs - offsetMs).coerceAtLeast(0L), cleanText, words)
        }
        return result.sortedBy { it.timeMs }
    }

    /**
     * 已解密的 QRC 明文（形如 [0,6190]字(0,1031)…），直接复用 KRC/QRC 解析。
     */
    private fun decodeQrcLike(raw: String): List<LyricLine> = parseKrcLike(raw)

    /**
     * LRC / lxlrc 逐行解析。lxlrc 的逐字（若有）也由 parseKrcLike 兼容。
     */
    private fun decodeLrcLike(raw: String): List<LyricLine> {
        if (isYrcPayload(raw)) return decodeYrc(raw)
        if (raw.contains("[") && krcLineTag.containsMatchIn(raw)) {
            return parseKrcLike(raw)
        }
        val offsetMs = offsetTag.find(raw)?.groupValues?.get(1)?.toLongOrNull()?.let { it * 10L } ?: 0L
        val result = mutableListOf<LyricLine>()
        raw.lineSequence().forEach { line ->
            val tags = lrcTimeTag.findAll(line).toList()
            if (tags.isEmpty()) return@forEach
            val text = line.substring(tags.last().range.endInclusive + 1).trim().trim('\uFEFF')
            if (text.isEmpty()) return@forEach
            tags.forEach { tag ->
                val mins = tag.groupValues[1].toLongOrNull() ?: 0L
                val secs = tag.groupValues[2].toLongOrNull() ?: 0L
                val frac = tag.groupValues[3]
                val ms = when {
                    frac.isEmpty() -> 0L
                    frac.length == 1 -> frac.toLong() * 100
                    frac.length == 2 -> frac.toLong() * 10
                    else -> frac.take(3).toLong()
                }
                val timeMs = (mins * 60_000 + secs * 1_000 + ms - offsetMs).coerceAtLeast(0L)
                result += LyricLine(timeMs, text)
            }
        }
        return result.sortedBy { it.timeMs }
    }
}
