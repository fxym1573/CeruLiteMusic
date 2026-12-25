package com.cerulite.music.data

import com.cerulite.music.util.AppLogger

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.PushbackInputStream
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Monkey's Audio (APE) MAC 文件头解析器。
 *
 * APE 的时长、采样率、声道、位深都写在文件头里，无需解码或转码：
 * 总采样数 = (totalFrames - 1) * blocksPerFrame + finalFrameBlocks
 * 时长 = 总采样数 / sampleRate
 */
data class ApeMacHeader(
    val version: Int,
    val blocksPerFrame: Long,
    val finalFrameBlocks: Long,
    val totalFrames: Long,
    val sampleRateHz: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val totalSamples: Long,
    val durationMs: Long,
) {
    val versionLabel: String
        get() = String.format(Locale.US, "%.2f", version / 1000.0)
}

object ApeMacHeaderReader {
    private const val TAG = "ApeMacHeaderReader"
    private const val MAC_ID = "MAC "
    private const val ID3_ID = "ID3"
    private const val MAX_ID3_SKIP_BYTES = 64L * 1024 * 1024
    private const val MIN_VERSION = 3800
    private const val MAX_VERSION = 3990

    // 3.98+ 标志位（用于老格式推导位深与可选字段）
    private const val FLAG_8_BIT = 1
    private const val FLAG_HAS_PEAK_LEVEL = 4
    private const val FLAG_24_BIT = 8
    private const val FLAG_HAS_SEEK_ELEMENTS = 16

    fun read(file: File): ApeMacHeader? = try {
        FileInputStream(file).use { read(it) }
    } catch (_: Exception) {
        null
    }

    fun read(context: Context, uri: Uri): ApeMacHeader? = try {
        if (uri.scheme == "file") {
            uri.path?.let { read(File(it)) }
        } else {
            context.contentResolver.openInputStream(uri)?.use { read(it) }
        }
    } catch (_: Exception) {
        null
    }

    fun read(input: InputStream): ApeMacHeader? = try {
        val stream = PushbackInputStream(input, 16)
        val prefix = readFully(stream, 10) ?: return null
        // 部分 APE 文件前面带有 ID3v2 标签，需先跳过
        if (prefix.startsWithAscii(ID3_ID)) {
            val flags = prefix[5].toInt() and 0xFF
            val tagSize = ((prefix[6].toInt() and 0x7F) shl 21) or
                ((prefix[7].toInt() and 0x7F) shl 14) or
                ((prefix[8].toInt() and 0x7F) shl 7) or
                (prefix[9].toInt() and 0x7F)
            val totalSkip = 10L + tagSize + if (flags and 0x10 != 0) 10L else 0L
            if (totalSkip > MAX_ID3_SKIP_BYTES || !skipFully(stream, totalSkip)) return null
        } else {
            stream.unread(prefix)
        }

        val magic = readFully(stream, 4) ?: return null
        if (!magic.startsWithAscii(MAC_ID)) return null
        val version = u16le(readFully(stream, 2) ?: return null, 0)
        if (version < MIN_VERSION || version > MAX_VERSION) return null

        val blocksPerFrame: Long
        val finalFrameBlocks: Long
        val totalFrames: Long
        val bitsPerSample: Int
        val channels: Int
        val sampleRateHz: Int

        if (version >= 3980) {
            // descriptorLength 计入文件开头的 "MAC "(4) + version(2)，因此 version 之后的
            // Descriptor block 为 padding(2) + 7*u32(28) + md5(16) = 46 字节，
            // 紧随其后才是 24 字节的 Header block。
            val descriptor = readFully(stream, 46) ?: return null
            val descriptorLength = u32le(descriptor, 2)
            if (descriptorLength < 52L || descriptorLength > 4096L) return null
            if (descriptorLength > 52L && !skipFully(stream, descriptorLength - 52L)) return null

            // Header block：compressionType(2) + formatFlags(2) + blocksPerFrame(4) +
            // finalFrameBlocks(4) + totalFrames(4) + bps(2) + channels(2) + sampleRate(4)
            val header = readFully(stream, 24) ?: return null
            blocksPerFrame = u32le(header, 4)
            finalFrameBlocks = u32le(header, 8)
            totalFrames = u32le(header, 12)
            bitsPerSample = u16le(header, 16)
            channels = u16le(header, 18)
            sampleRateHz = u32le(header, 20).toInt()
        } else {
            // 3.97 及更早：compressionType(2) + formatFlags(2) + channels(2) +
            // sampleRate(4) + wavHeaderLength(4) + wavTailLength(4) +
            // totalFrames(4) + finalFrameBlocks(4) = 26 字节
            val header = readFully(stream, 26) ?: return null
            val compressionType = u16le(header, 0)
            val formatFlags = u16le(header, 2)
            channels = u16le(header, 4)
            sampleRateHz = u32le(header, 6).toInt()
            totalFrames = u32le(header, 18)
            finalFrameBlocks = u32le(header, 22)

            if (formatFlags and FLAG_HAS_PEAK_LEVEL != 0 && !skipFully(stream, 4)) return null
            if (formatFlags and FLAG_HAS_SEEK_ELEMENTS != 0) {
                val seekElements = readFully(stream, 4) ?: return null
                if (u32le(seekElements, 0) > 1_000_000L) return null
            }
            bitsPerSample = when {
                formatFlags and FLAG_8_BIT != 0 -> 8
                formatFlags and FLAG_24_BIT != 0 -> 24
                else -> 16
            }
            blocksPerFrame = when {
                version >= 3950 -> 73728L * 4
                version >= 3900 || (version >= 3800 && compressionType >= 4000) -> 73728L
                else -> 9216L
            }
        }

        if (totalFrames <= 0L || blocksPerFrame <= 0L ||
            finalFrameBlocks <= 0L || finalFrameBlocks > blocksPerFrame
        ) return null
        if (sampleRateHz !in 8_000..384_000 || channels !in 1..8 || bitsPerSample !in 8..32) return null

        val totalSamples = (totalFrames - 1L) * blocksPerFrame + finalFrameBlocks
        if (totalSamples <= 0L) return null
        val durationMs = (totalSamples * 1000.0 / sampleRateHz).roundToLong()
        if (durationMs <= 0L) return null

        ApeMacHeader(
            version = version,
            blocksPerFrame = blocksPerFrame,
            finalFrameBlocks = finalFrameBlocks,
            totalFrames = totalFrames,
            sampleRateHz = sampleRateHz,
            channels = channels,
            bitsPerSample = bitsPerSample,
            totalSamples = totalSamples,
            durationMs = durationMs,
        )
    } catch (e: Exception) {
        AppLogger.warn(TAG, "解析 MAC 头异常", e)
        null
    }

    private fun readFully(input: InputStream, size: Int): ByteArray? {
        val bytes = ByteArray(size)
        var read = 0
        while (read < size) {
            val count = input.read(bytes, read, size - read)
            if (count <= 0) return null
            read += count
        }
        return bytes
    }

    private fun skipFully(input: InputStream, count: Long): Boolean {
        var remaining = count
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
                continue
            }
            if (input.read() == -1) return false
            remaining--
        }
        return true
    }

    private fun ByteArray.startsWithAscii(value: String): Boolean {
        if (size < value.length) return false
        for (index in value.indices) {
            if (this[index] != value[index].code.toByte()) return false
        }
        return true
    }

    private fun u16le(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun u32le(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFF) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFF) shl 24)
}
