package com.cerulite.music.data

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

data class ApeTags(
    val cover: ByteArray?,
    val lyrics: String?,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
)

object ApeTagReader {
    private const val TAG = "ApeTagReader"
    private const val HEADER = "APETAGEX"
    private const val HEADER_SIZE = 32
    private const val MAX_TAG_SIZE = 32 * 1024 * 1024

    fun read(file: File): ApeTags = try {
        RandomAccessFile(file, "r").use { raf ->
            val length = raf.length()
            if (length < HEADER_SIZE * 2) return ApeTags(null, null)

            raf.seek(length - HEADER_SIZE)
            val footer = ByteArray(HEADER_SIZE)
            raf.readFully(footer)
            if (!footer.startsWithAscii(HEADER)) return ApeTags(null, null)

            val version = u32le(footer, 8)
            val tagSize = u32le(footer, 12)
            val itemCount = u32le(footer, 16)
            if (version < 2000 || tagSize <= 0L || tagSize > MAX_TAG_SIZE) return ApeTags(null, null)

            var itemsStart = length - tagSize
            if (itemsStart < 0) return ApeTags(null, null)
            raf.seek(itemsStart)
            val maybeHeader = ByteArray(8)
            if (raf.read(maybeHeader) == 8 && maybeHeader.startsWithAscii(HEADER)) {
                itemsStart += HEADER_SIZE
            }

            if (itemsStart < 0 || itemsStart >= length) return ApeTags(null, null)
            raf.seek(itemsStart)

            var cover: ByteArray? = null
            var lyrics: String? = null
            var title: String? = null
            var artist: String? = null
            var album: String? = null
            repeat(itemCount.coerceAtMost(1000).toInt()) {
                val itemSize = u32le(readFully(raf, 4) ?: return@repeat, 0)
                val flags = u32le(readFully(raf, 4) ?: return@repeat, 0)
                val keyBytes = mutableListOf<Byte>()
                while (true) {
                    val b = raf.read()
                    if (b <= 0 || keyBytes.size >= 256) break
                    if (b == 0) break
                    keyBytes += b.toByte()
                }
                val key = String(keyBytes.toByteArray(), Charsets.US_ASCII)
                if (itemSize <= 0L || itemSize > MAX_TAG_SIZE) return@repeat
                val value = ByteArray(itemSize.toInt())
                raf.readFully(value)

                when (key.lowercase()) {
                    "cover art (front)", "cover art (back)", "cover" -> {
                        if (cover == null) cover = parseApeCover(value)
                    }
                    "title", "songtitle" -> {
                        if (title.isNullOrBlank()) title = decodeApeText(value, flags)
                    }
                    "artist", "album artist" -> {
                        if (artist.isNullOrBlank()) artist = decodeApeText(value, flags)
                    }
                    "album" -> {
                        if (album.isNullOrBlank()) album = decodeApeText(value, flags)
                    }
                    "lyrics", "unsyncedlyrics", "lyric" -> {
                        if (lyrics.isNullOrBlank()) lyrics = decodeApeText(value, flags)
                    }
                }
            }
            return ApeTags(cover, lyrics, title, artist, album)
        }
    } catch (_: Exception) {
        ApeTags(null, null)
    }

    // APEv2 flags 低 2 位声明编码（0=UTF-16LE，1=UTF-8），但部分工具写入 UTF-8 时误标为 0，
    // 直接按 flags 解码会把 UTF-8 中文解成方块/生僻字乱码。这里用严格解码 + 文本质量评分择优。
    private fun decodeApeText(value: ByteArray, flags: Long): String? {
        if (value.isEmpty()) return null
        val utf8Bytes = value.dropLastWhile { it == 0.toByte() }.toByteArray()
        if (utf8Bytes.isEmpty()) return null

        val utf8 = decodeStrict(utf8Bytes, Charsets.UTF_8)
        // UTF-8 严格解码成功且文本质量正常时直接采用（兼容误标 flags=0 的 UTF-8 标签）
        if (utf8 != null && textQuality(utf8) >= 0) {
            return utf8.trim().takeIf { it.isNotBlank() }
        }

        val gb18030 = decodeStrict(utf8Bytes, Charset.forName("GB18030"))
        val utf16le = if ((flags and 0x3L) == 0L || findsLikeUtf16(value)) {
            decodeStrict(value, Charsets.UTF_16LE)?.trim('\u0000')
        } else {
            null
        }
        return listOfNotNull(utf8, gb18030, utf16le)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .maxByOrNull { textQuality(it) }
            ?.takeIf { textQuality(it) > 0 }
    }

    private fun findsLikeUtf16(value: ByteArray): Boolean =
        value.size % 2 == 0 && value.size >= 4 &&
            (value[1] == 0.toByte() || value[3] == 0.toByte() ||
                (value[value.size - 1] == 0.toByte() && value[value.size - 2] == 0.toByte()))

    private fun decodeStrict(bytes: ByteArray, charset: Charset): String? = try {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }

    private fun textQuality(text: String): Int {
        var score = 0
        for (ch in text) {
            when {
                ch == '\uFFFD' -> score -= 100
                ch.code < 0x20 && ch != '\n' && ch != '\r' && ch != '\t' -> score -= 40
                ch in '\uE000'..'\uF8FF' -> score -= 40
                ch.code in 0x4E00..0x9FFF || ch in 'a'..'z' || ch in 'A'..'Z' ||
                    ch in '0'..'9' || ch == ' ' || ch in "，。！？、：；（）《》【】·-_." -> score += 2
                else -> score -= 3
            }
        }
        return score
    }

    private fun parseApeCover(value: ByteArray): ByteArray? {
        var pos = 0
        while (pos < value.size && value[pos] != 0.toByte()) pos++
        if (pos >= value.size) return null
        pos++
        if (pos >= value.size) return null
        return value.copyOfRange(pos, value.size)
    }

    private fun readFully(raf: RandomAccessFile, size: Int): ByteArray? {
        val bytes = ByteArray(size)
        var read = 0
        while (read < size) {
            val count = raf.read(bytes, read, size - read)
            if (count <= 0) return null
            read += count
        }
        return bytes
    }

    private fun ByteArray.startsWithAscii(value: String): Boolean {
        if (size < value.length) return false
        for (index in value.indices) {
            if (this[index] != value[index].code.toByte()) return false
        }
        return true
    }

    private fun u32le(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFF) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFF) shl 24)
}
