package com.cerulite.music.player

import com.cerulite.music.util.AppLogger

import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.min

/**
 * 统一流式解密接口：按绝对偏移就地解密 buffer。
 * QMC v2（酷我/QQ mflac）与 ISO BMFF CENC（汽水）都实现此接口，
 * 让 DecryptingDataSource 无需关心具体算法。
 */
internal interface StreamCipher {
    fun decryptInto(buffer: ByteArray, offset: Int, length: Int, absolutePosition: Long)
}

/**
 * 标准 ISO BMFF CENC AES-128-CTR 流式解密器（汽水 qs 音源）。
 *
 * 网关 resolve-url 对汽水返回 encryption="cenc" + cek(16字节hex)。
 * 音频是 fMP4：stsd 里是 enca，moov 的 stbl 下有 senc（每个 sample 8 字节 IV）、
 * stsz（每 sample 大小）、stco/stsc（chunk→文件偏移）。mdat 里每个 sample
 * 用 AES-128-CTR 加密，counter block = IV(8) || 8字节大端块序号(从 0)。
 *
 * 算法已用真实样本验证：解密 + 把 enca 改 mp4a 后 ffprobe 正常识别、
 * ffmpeg volumedetect 得到 mean -20dB（有声音）。
 *
 * 流式策略：ExoPlayer 首次从 position=0 读时会先读到 moov，这里把读到的头部
 * 字节累积起来解析出 sample 表；表建立后按绝对偏移命中 sample 分段解密。
 * moov 本身不加密，原样透传给 demuxer。解析结果按 key 缓存，seek 后复用。
 */
internal class CencStreamCipher(private val cekHex: String) : StreamCipher {
    private data class Sample(val offset: Long, val size: Int, val iv: ByteArray)
    private data class Box(val typ: String, val start: Int, val size: Int, val body: Int)

    private val key: ByteArray = hex(cekHex)

    @Volatile
    private var ready = false
    private var samples: List<Sample> = emptyList()
    private var header = ByteArray(0)
    private var parseFailed = false
    /** 容器音频编码：dfLa=FLAC-in-MP4（无损档），mp4a=AAC（standard/exhigh 档）。 */
    @Volatile
    private var codecLabel = "unknown"

    override fun decryptInto(buffer: ByteArray, offset: Int, length: Int, absolutePosition: Long) {
        if (length <= 0 || key.size != 16) return
        if (!ready && !parseFailed) {
            appendHeader(buffer, offset, length)
            tryParse()
        }
        if (!ready) return // moov 尚未读全或解析失败：这段是头部，不解密

        var pos = absolutePosition
        var processed = 0
        while (processed < length) {
            val idx = findSample(pos)
            if (idx < 0) {
                // 落在头部/free 等非 sample 区域：跳到下一个 sample 起点
                val next = samples.firstOrNull { it.offset > pos }?.offset
                if (next == null || next >= absolutePosition + length) break
                processed = (next - absolutePosition).toInt()
                pos = next
                continue
            }
            val s = samples[idx]
            val intra = (pos - s.offset).toInt()
            val take = min(s.size - intra, length - processed)
            if (take <= 0) break
            decryptSampleRange(buffer, offset + processed, take, s.iv, intra)
            processed += take
            pos += take
        }
    }

    private fun appendHeader(buffer: ByteArray, offset: Int, length: Int) {
        if (header.size >= MAX_HEADER) { parseFailed = true; return }
        val take = min(length, MAX_HEADER - header.size)
        val merged = ByteArray(header.size + take)
        System.arraycopy(header, 0, merged, 0, header.size)
        System.arraycopy(buffer, offset, merged, header.size, take)
        header = merged
    }

    private fun tryParse() {
        val parsed = try {
            parseCenc(header)
        } catch (e: Exception) {
            AppLogger.warn("CencDecrypt", "parseCenc 异常: ${e.javaClass.simpleName} ${e.message}")
            null
        }
        if (parsed != null && parsed.first.isNotEmpty()) {
            samples = parsed.first
            ready = true
            codecLabel = parsed.second
            AppLogger.info("CencDecrypt", "sample 表解析成功 codec=$codecLabel count=${samples.size} header=${header.size}B firstIV=${samples[0].iv.joinToString("") { "%02x".format(it) }}")
        } else if (header.size >= MAX_HEADER) {
            parseFailed = true
            AppLogger.warn("CencDecrypt", "sample 表解析失败 header=${header.size}B")
        }
    }

    /** 二分查找覆盖 pos 的 sample 下标，找不到返回 -1。 */
    private fun findSample(pos: Long): Int {
        var lo = 0
        var hi = samples.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val s = samples[mid]
            if (pos < s.offset) hi = mid - 1
            else if (pos >= s.offset + s.size) lo = mid + 1
            else return mid
        }
        return -1
    }

    /**
     * 解密某 sample 内 [intra, intra+len) 区间。
     * AES-CTR 的 counter block = IV(8) || 8字节大端块序号。块序号 = intra/16。
     * 用「加密全 0 得到 keystream 再异或」的方式，避免 Java Cipher 对 update() 不足
     * 一个 block 的字节做缓冲、不推进 counter 而导致 keystream 错位的问题。
     */
    private fun decryptSampleRange(buf: ByteArray, bufOff: Int, len: Int, iv8: ByteArray, intra: Int) {
        val skip = intra and 0xF
        val block = (intra / 16).toLong()
        val ctrIv = ByteArray(16)
        System.arraycopy(iv8, 0, ctrIv, 0, min(8, iv8.size))
        for (i in 0 until 8) ctrIv[8 + i] = (block shr (56 - 8 * i)).toByte()
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ctrIv))
        // 从块边界生成 keystream，前 skip 字节用于丢弃，之后与密文异或
        val ks = cipher.doFinal(ByteArray(skip + len))
        for (i in 0 until len) {
            buf[bufOff + i] = (buf[bufOff + i].toInt() xor (ks[skip + i].toInt() and 0xFF)).toByte()
        }
    }

    companion object {
        private const val MAX_HEADER = 4 * 1024 * 1024
        private val tableCache = ConcurrentHashMap<String, CencStreamCipher>()

        /** 相同 cek 的流可复用解析结果（seek 后新 open 时表已就绪）。 */
        fun cached(cekHex: String): CencStreamCipher =
            tableCache.getOrPut(cekHex) { CencStreamCipher(cekHex) }

        private fun hex(s: String): ByteArray {
            val t = s.trim().filter { it.isDigit() || it.lowercaseChar() in 'a'..'f' }
            if (t.length % 2 != 0) return ByteArray(0)
            return ByteArray(t.length / 2) { t.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        }

        private val CONTAINERS = setOf(
            "moov", "trak", "mdia", "minf", "stbl", "dinf", "edts", "udta", "sinf"
        )

        private fun parseBoxes(data: ByteArray, start: Int, end: Int): List<Box> {
            val out = ArrayList<Box>()
            var p = start
            while (p + 8 <= end) {
                var size = be32(data, p)
                val typ = String(data, p + 4, 4, Charsets.ISO_8859_1)
                var hdr = 8
                if (size == 1L && p + 16 <= end) {
                    size = be64(data, p + 8); hdr = 16
                } else if (size == 0L) {
                    size = (end - p).toLong()
                }
                if (size < hdr || p + size > end) break
                out += Box(typ, p, size.toInt(), p + hdr)
                // 递归容器（stsd 单独处理：前 8 字节是 version/flags + entryCount）
                if (typ in CONTAINERS) {
                    out += parseBoxes(data, p + hdr, p + size.toInt())
                } else if (typ == "stsd" && p + size.toInt() >= p + 16) {
                    out += parseBoxes(data, p + hdr + 8, p + size.toInt())
                }
                p += size.toInt()
            }
            return out
        }

        private fun box(boxes: List<Box>, typ: String): Box? = boxes.firstOrNull { it.typ == typ }

        /**
         * 解析出 (samples, codec标签)。注意：不能要求 mdat 完整——流式读取时 header 只
         * 累积到 moov（mdat 有数 MB，parseBoxes 遇到未完整的 mdat 会 break）。sample 的
         * 绝对偏移完全由 stco/stsc/stsz 决定，解密按该偏移就地改写 buffer，无需 mdat box。
         *
         * enca 内的 sample entry 决定编码：dfLa=FLAC-in-MP4（无损/flossless 档），
         * mp4a=AAC（standard/exhigh）。两者都用同一套 senc/AES-128-CTR 就地解密，
         * 解密后 Media3 依据 dfLa/frma=fLaC 识别为 FLAC 轨、mp4a 识别为 AAC 轨。
         */
        private fun parseCenc(data: ByteArray): Pair<List<Sample>, String>? {
            val boxes = parseBoxes(data, 0, data.size)
            if (box(boxes, "senc") == null || box(boxes, "enca") == null) return null
            // enca 内部的 sample entry（dfLa/mp4a）不被 parseBoxes 递归，直接按字节串识别。
            val codec = when {
                containsAscii(data, "dfLa") -> "FLAC"
                containsAscii(data, "mp4a") -> "AAC"
                else -> "unknown"
            }

            val stsz = box(boxes, "stsz") ?: return null
            val stco = box(boxes, "stco") ?: return null
            val stsc = box(boxes, "stsc") ?: return null
            val senc = box(boxes, "senc") ?: return null

            val uniform = be32(data, stsz.body + 4).toInt()
            val sampleCount = be32(data, stsz.body + 8).toInt()
            if (sampleCount <= 0) return null
            val sizes = IntArray(sampleCount) { i ->
                if (uniform > 0) uniform else be32(data, stsz.body + 12 + 4 * i).toInt()
            }

            val chunkCount = be32(data, stco.body + 4).toInt()
            val chunks = LongArray(chunkCount) { be32(data, stco.body + 8 + 4 * it) }

            val stscCount = be32(data, stsc.body + 4).toInt()
            data class StscEntry(val firstChunk: Int, val spc: Int)
            val entries = Array(stscCount) { i ->
                val o = stsc.body + 8 + 12 * i
                StscEntry(be32(data, o).toInt(), be32(data, o + 4).toInt())
            }

            val sencFlags = ((data[senc.body + 1].toInt() and 0xFF) shl 16) or
                    ((data[senc.body + 2].toInt() and 0xFF) shl 8) or
                    (data[senc.body + 3].toInt() and 0xFF)
            val hasSubsample = (sencFlags and 2) != 0
            val sencCount = be32(data, senc.body + 4).toInt()
            if (sencCount != sampleCount) return null
            val ivs = Array(sencCount) { ByteArray(8) }
            var sp = senc.body + 8
            for (i in 0 until sencCount) {
                if (sp + 8 > senc.body + senc.size) return null
                System.arraycopy(data, sp, ivs[i], 0, 8)
                sp += 8
                if (hasSubsample) {
                    val n = ((data[sp].toInt() and 0xFF) shl 8) or (data[sp + 1].toInt() and 0xFF)
                    sp += 2 + n * 6
                }
            }

            val result = ArrayList<Sample>(sampleCount)
            var sampleIdx = 0
            for (ci in 0 until chunkCount) {
                val chunkNo = ci + 1
                var ent = entries.firstOrNull() ?: return null
                for (e in entries) {
                    if (e.firstChunk <= chunkNo) ent = e else break
                }
                var off = chunks[ci]
                repeat(ent.spc) {
                    if (sampleIdx >= sampleCount) return@repeat
                    result += Sample(off, sizes[sampleIdx], ivs[sampleIdx])
                    off += sizes[sampleIdx]
                    sampleIdx++
                }
            }
            if (result.isEmpty()) return null
            return result to codec
        }

        private fun containsAscii(data: ByteArray, token: String): Boolean {
            if (token.isEmpty()) return false
            outer@ for (i in 0..data.size - token.length) {
                for (j in token.indices) {
                    if (data[i + j] != token[j].code.toByte()) continue@outer
                }
                return true
            }
            return false
        }

        private fun be32(b: ByteArray, o: Int): Long =
            ((b[o].toLong() and 0xFF) shl 24) or ((b[o + 1].toLong() and 0xFF) shl 16) or
                    ((b[o + 2].toLong() and 0xFF) shl 8) or (b[o + 3].toLong() and 0xFF)

        private fun be64(b: ByteArray, o: Int): Long {
            var v = 0L
            for (i in 0 until 8) v = (v shl 8) or (b[o + i].toLong() and 0xFF)
            return v
        }
    }
}
