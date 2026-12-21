package com.cerulite.music.data

import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.Charset

data class ApeTags(
    val cover: ByteArray?,
    val lyrics: String?,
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
                    "lyrics", "unsyncedlyrics", "lyric" -> {
                        if (lyrics.isNullOrBlank()) {
                            lyrics = String(value, Charsets.UTF_8).trim('\u0000').takeIf { it.isNotBlank() }
                        }
                    }
                }
            }
            return ApeTags(cover, lyrics)
        }
    } catch (_: Exception) {
        ApeTags(null, null)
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
