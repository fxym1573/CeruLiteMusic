package com.cerulite.music.data

import android.content.Context
import android.net.Uri
import android.util.Base64
import com.cerulite.music.util.AppLogger
import java.io.File
import java.io.InputStream
import java.nio.charset.Charset

data class EmbeddedTags(
    val cover: ByteArray?,
    val lyrics: String?,
)

object EmbeddedTagReader {
    private const val TAG = "EmbeddedTagReader"
    private const val MAX_TAG_SIZE = 8 * 1024 * 1024
    private const val MAX_FLAC_BLOCK_SIZE = 16 * 1024 * 1024
    private const val RAW_SCAN_LIMIT = 2 * 1024 * 1024

    fun read(context: Context, song: Song): EmbeddedTags {
        val original = readOriginal(context, song)
        if (original.cover != null || !original.lyrics.isNullOrBlank()) return original
        if (song.playbackPath.isNotBlank()) {
            val file = File(song.playbackPath)
            if (file.exists()) {
                return try {
                    parseHead(context, file.readHead())
                } catch (e: Exception) {
                    AppLogger.error(context, TAG, "读取内嵌标签失败: ${song.playbackPath}", e)
                    original
                }
            }
        }
        return original
    }

    private fun readOriginal(context: Context, song: Song): EmbeddedTags {
        val apeFile = File(song.filePath)
        if (apeFile.exists() && apeFile.extension.equals("ape", ignoreCase = true)) {
            val ape = ApeTagReader.read(apeFile)
            if (ape.cover != null || !ape.lyrics.isNullOrBlank()) return EmbeddedTags(ape.cover, ape.lyrics)
        }
        if (song.filePath.isNotBlank()) {
            val file = File(song.filePath)
            if (file.exists()) {
                return try {
                    parseHead(context, file.readHead())
                } catch (e: Exception) {
                    AppLogger.error(context, TAG, "读取内嵌标签失败: ${song.filePath}", e)
                    EmbeddedTags(null, null)
                }
            }
        }
        if (song.uri.isNotBlank()) {
            val readable = try {
                context.contentResolver.openAssetFileDescriptor(Uri.parse(song.uri), "r")?.use { true } ?: false
            } catch (_: Exception) {
                false
            }
            if (!readable) return EmbeddedTags(null, null)
            return read(context, song.uri)
        }
        return EmbeddedTags(null, null)
    }

    fun read(context: Context, uriString: String): EmbeddedTags = try {
        val bytes = context.contentResolver.openInputStream(Uri.parse(uriString))?.use { it.readHead() }
        if (bytes == null) {
            EmbeddedTags(null, null)
        } else {
            parseHead(context, bytes)
        }
    } catch (e: Exception) {
        AppLogger.error(context, TAG, "读取内嵌标签失败: $uriString", e)
        EmbeddedTags(null, null)
    }

    private fun parseHead(context: Context, bytes: ByteArray): EmbeddedTags {
        val tags = bytes.inputStream().use { parse(it) }
        val lyrics = tags.lyrics?.takeIf { it.isNotBlank() } ?: scanRawVorbisLyrics(bytes)
        AppLogger.verbose(
            context,
            TAG,
            "解析内嵌标签：strict=${tags.lyrics?.length ?: -1} fallback=${lyrics?.length ?: -1}",
        )
        return tags.copy(lyrics = lyrics)
    }

    private fun File.readHead(): ByteArray = inputStream().use { it.readHead() }

    private fun InputStream.readHead(): ByteArray {
        val buffer = ByteArray(RAW_SCAN_LIMIT)
        var read = 0
        while (read < buffer.size) {
            val count = read(buffer, read, buffer.size - read)
            if (count <= 0) break
            read += count
        }
        return buffer.copyOf(read)
    }

    private fun scanRawVorbisLyrics(bytes: ByteArray): String? {
        val keys = listOf("LYRICS=", "LYRIC=", "LYRICS_TEXT=", "UNSYNCEDLYRICS=")
        for (key in keys) {
            val needle = key.toByteArray(Charsets.US_ASCII)
            var index = indexOf(bytes, needle, 0)
            while (index >= 0) {
                if (index >= 4) {
                    val itemLength = le32(bytes, index - 4)
                    val itemEnd = (index - 4 + 4 + itemLength).coerceAtMost(bytes.size.toLong()).toInt()
                    if (itemLength >= key.length && itemLength <= RAW_SCAN_LIMIT && itemEnd > index + key.length) {
                        val value = String(bytes, index + key.length, itemEnd - index - key.length, Charsets.UTF_8)
                        if (value.isNotBlank()) return value
                    }
                }
                index = indexOf(bytes, needle, index + 1)
            }
        }
        return null
    }

    private fun indexOf(source: ByteArray, needle: ByteArray, from: Int): Int {
        if (from > source.size - needle.size) return -1
        for (index in from..source.size - needle.size) {
            var matched = true
            for (offset in needle.indices) {
                val value = source[index + offset].toInt() and 0xFF
                val expected = needle[offset].toInt() and 0xFF
                if (value == expected || value == expected + 32) continue
                matched = false
                break
            }
            if (matched) return index
        }
        return -1
    }

    private fun parse(input: InputStream): EmbeddedTags {
        val magic = ByteArray(4)
        if (!readFully(input, magic)) return EmbeddedTags(null, null)
        return when {
            magic.contentEquals("ID3".toByteArray(Charsets.US_ASCII)) -> readId3(input)
            magic.contentEquals("fLaC".toByteArray(Charsets.US_ASCII)) -> parseFlac(input)
            else -> EmbeddedTags(null, null)
        }
    }

    private fun readId3(input: InputStream): EmbeddedTags {
        val header = ByteArray(7)
        if (!readFully(input, header)) return EmbeddedTags(null, null)

        val version = header[0].toInt() and 0xFF
        val flags = header[2].toInt() and 0xFF
        val tagSize = syncSafeInt(header[3], header[4], header[5], header[6])
        if (version !in 2..4 || tagSize <= 0 || tagSize > MAX_TAG_SIZE) return EmbeddedTags(null, null)

        val data = ByteArray(tagSize)
        if (!readFully(input, data)) return EmbeddedTags(null, null)

        var frameOffset = 0
        if (flags and 0x40 != 0 && data.size >= 4) {
            val extSize = if (version == 4) {
                syncSafeInt(data[0], data[1], data[2], data[3]).toLong()
            } else {
                u32be(data, 0)
            }
            if (extSize >= 0 && extSize < data.size) {
                frameOffset = (if (version == 4) extSize else extSize + 4).toInt().coerceAtMost(data.size)
            }
        }
        val id3Tags = parseId3Frames(data, version, frameOffset)
        if (id3Tags.cover != null && !id3Tags.lyrics.isNullOrBlank()) return id3Tags

        val nextMagic = ByteArray(4)
        if (!readFully(input, nextMagic) || !nextMagic.contentEquals("fLaC".toByteArray(Charsets.US_ASCII))) {
            return id3Tags
        }
        val flacTags = parseFlac(input)
        return EmbeddedTags(
            cover = id3Tags.cover ?: flacTags.cover,
            lyrics = id3Tags.lyrics?.takeIf { it.isNotBlank() } ?: flacTags.lyrics,
        )
    }

    private fun parseId3Frames(data: ByteArray, version: Int, startOffset: Int): EmbeddedTags {
        var cover: ByteArray? = null
        var lyrics: String? = null
        val headerSize = if (version == 2) 6 else 10
        var offset = startOffset
        while (offset + headerSize <= data.size) {
            val id = if (version == 2) {
                String(data, offset, 3, Charsets.ISO_8859_1)
            } else {
                String(data, offset, 4, Charsets.ISO_8859_1)
            }
            if (id.trim('\u0000').isEmpty()) break

            val frameSize = if (version == 2) {
                ((data[offset + 3].toInt() and 0xFF) shl 16) or
                    ((data[offset + 4].toInt() and 0xFF) shl 8) or
                    (data[offset + 5].toInt() and 0xFF)
            } else if (version == 4) {
                syncSafeInt(data[offset + 4], data[offset + 5], data[offset + 6], data[offset + 7])
            } else {
                ((data[offset + 4].toInt() and 0xFF) shl 24) or
                    ((data[offset + 5].toInt() and 0xFF) shl 16) or
                    ((data[offset + 6].toInt() and 0xFF) shl 8) or
                    (data[offset + 7].toInt() and 0xFF)
            }
            if (frameSize <= 0 || offset + headerSize + frameSize > data.size) break

            val bodyStart = offset + headerSize
            val bodyEnd = bodyStart + frameSize
            when (id) {
                "APIC", "PIC" -> if (cover == null) cover = parsePicture(data, bodyStart, bodyEnd)
                "USLT", "ULT" -> if (lyrics == null) lyrics = parseLyrics(data, bodyStart, bodyEnd)
            }
            offset = bodyEnd
        }
        return EmbeddedTags(cover, lyrics)
    }

    private fun parsePicture(data: ByteArray, start: Int, end: Int): ByteArray? {
        if (start >= end) return null
        var pos = start
        val encoding = data[pos++].toInt()
        if (pos >= end) return null
        pos += 3
        if (pos >= end) return null
        pos++
        if (pos >= end) return null
        pos = skipTerminator(data, pos, end, charset(encoding))
        if (pos >= end) return null
        return data.copyOfRange(pos, end)
    }

    private fun parseLyrics(data: ByteArray, start: Int, end: Int): String? {
        if (start >= end) return null
        var pos = start
        val encoding = data[pos++].toInt()
        if (pos + 3 > end) return null
        pos += 3
        pos = skipTerminator(data, pos, end, charset(encoding))
        if (pos >= end) return null
        return String(data, pos, end - pos, charset(encoding)).trim('\u0000').takeIf { it.isNotBlank() }
    }

    private fun parseFlac(input: InputStream): EmbeddedTags {
        var cover: ByteArray? = null
        var lyrics: String? = null
        while (true) {
            val header = ByteArray(4)
            if (!readFully(input, header)) break
            val last = header[0].toInt() and 0x80 != 0
            val type = header[0].toInt() and 0x7F
            val length = ((header[1].toLong() and 0xFF) shl 16) or
                ((header[2].toLong() and 0xFF) shl 8) or
                (header[3].toLong() and 0xFF)
            if (length <= 0 || length > MAX_FLAC_BLOCK_SIZE) break

            val block = ByteArray(length.toInt())
            if (!readFully(input, block)) break
            when (type) {
                4 -> {
                    val comment = parseVorbisComment(block)
                    cover = cover ?: comment.cover
                    lyrics = lyrics?.takeIf { it.isNotBlank() } ?: comment.lyrics
                }
                6 -> cover = cover ?: parseFlacPictureBlock(block)
            }
            if (last) break
        }
        return EmbeddedTags(cover, lyrics)
    }

    private fun parseVorbisComment(data: ByteArray): EmbeddedTags {
        var cover: ByteArray? = null
        var lyrics: String? = null
        var pos = 0

        val vendorLength = le32(data, pos)
        if (vendorLength < 0 || pos + 4 + vendorLength > data.size) return EmbeddedTags(null, null)
        pos += 4 + vendorLength.toInt()

        val count = le32(data, pos)
        if (count < 0) return EmbeddedTags(null, null)
        pos += 4

        for (i in 0 until count.toInt().coerceAtMost(10_000)) {
            val length = le32(data, pos)
            if (length < 0 || pos + 4 + length > data.size) break
            pos += 4
            val text = String(data, pos, length.toInt(), Charsets.UTF_8)
            pos += length.toInt()

            val separator = text.indexOf('=')
            if (separator <= 0) continue
            val key = text.substring(0, separator).uppercase()
            val value = text.substring(separator + 1)
            when (key) {
                "LYRICS", "LYRIC", "LYRICS_TEXT", "UNSYNCEDLYRICS" -> {
                    if (lyrics.isNullOrBlank() && value.isNotBlank()) lyrics = value
                }
                "METADATA_BLOCK_PICTURE", "COVERART" -> {
                    if (cover == null && value.isNotBlank()) {
                        cover = try {
                            val bytes = Base64.decode(value, Base64.DEFAULT)
                            if (key == "COVERART") bytes else parseFlacPictureBlock(bytes)
                        } catch (_: IllegalArgumentException) {
                            null
                        }
                    }
                }
            }
        }
        return EmbeddedTags(cover, lyrics)
    }

    private fun parseFlacPictureBlock(data: ByteArray): ByteArray? {
        var pos = 0
        if (pos + 4 > data.size) return null
        pos += 4

        val mimeLength = u32be(data, pos)
        if (mimeLength < 0 || pos + 4 + mimeLength > data.size) return null
        pos += 4 + mimeLength.toInt()

        val descriptionLength = u32be(data, pos)
        if (descriptionLength < 0 || pos + 4 + descriptionLength + 16 + 4 > data.size) return null
        pos += 4 + descriptionLength.toInt() + 16

        val imageLength = u32be(data, pos)
        if (imageLength <= 0 || imageLength > MAX_FLAC_BLOCK_SIZE || pos + 4 + imageLength > data.size) return null
        pos += 4
        return data.copyOfRange(pos, pos + imageLength.toInt())
    }

    private fun skipTerminator(data: ByteArray, from: Int, end: Int, charset: Charset): Int {
        if (charset == Charsets.UTF_16 || charset == Charsets.UTF_16BE || charset == Charsets.UTF_16LE) {
            var i = from
            while (i + 1 < end) {
                if (data[i] == 0.toByte() && data[i + 1] == 0.toByte()) return i + 2
                i += 2
            }
            return end
        }
        var i = from
        while (i < end && data[i] != 0.toByte()) i++
        return (i + 1).coerceAtMost(end)
    }

    private fun charset(encoding: Int): Charset = when (encoding) {
        1 -> Charsets.UTF_16
        2 -> Charsets.UTF_16BE
        3 -> Charsets.UTF_8
        else -> Charsets.ISO_8859_1
    }

    private fun readFully(input: InputStream, target: ByteArray): Boolean {
        var read = 0
        while (read < target.size) {
            val count = input.read(target, read, target.size - read)
            if (count < 0) return false
            read += count
        }
        return true
    }

    private fun le32(data: ByteArray, pos: Int): Long =
        if (pos + 4 > data.size) {
            -1
        } else {
            (data[pos].toLong() and 0xFF) or
                ((data[pos + 1].toLong() and 0xFF) shl 8) or
                ((data[pos + 2].toLong() and 0xFF) shl 16) or
                ((data[pos + 3].toLong() and 0xFF) shl 24)
        }

    private fun u32be(data: ByteArray, pos: Int): Long =
        if (pos + 4 > data.size) {
            -1
        } else {
            ((data[pos].toLong() and 0xFF) shl 24) or
                ((data[pos + 1].toLong() and 0xFF) shl 16) or
                ((data[pos + 2].toLong() and 0xFF) shl 8) or
                (data[pos + 3].toLong() and 0xFF)
        }

    private fun syncSafeInt(b1: Byte, b2: Byte, b3: Byte, b4: Byte): Int =
        ((b1.toInt() and 0x7F) shl 21) or
            ((b2.toInt() and 0x7F) shl 14) or
            ((b3.toInt() and 0x7F) shl 7) or
            (b4.toInt() and 0x7F)
}
