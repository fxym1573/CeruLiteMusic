package com.cerulite.music.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream

/**
 * 内嵌封面规范化：Windows 资源管理器与系统媒体播放器无法解析内嵌封面超过 4MB（2^22）
 * 的 FLAC 文件（会直接报 0xC00D36C4 且文件夹不显示封面），即使该 FLAC 本身完全符合规范。
 * 这里在写回内嵌标签前把超大封面缩放到安全尺寸并转为 JPEG，保证系统播放器兼容。
 */
object CoverArtNormalizer {
    /** 留出充足余量，远低于 Windows 的 4MB 阈值。 */
    private const val MAX_EMBED_BYTES = 2 * 1024 * 1024
    private const val MAX_DIMENSION = 1000
    private const val KEEP_PNG_MAX_BYTES = 1024 * 1024

    fun normalize(bytes: ByteArray): ByteArray = runCatching {
        if (bytes.isEmpty()) return bytes
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        val isPng = isPng(bytes)
        // 体积和分辨率都在安全范围内时保持原图，避免不必要的重编码损失。
        val maxKeepBytes = if (isPng) KEEP_PNG_MAX_BYTES else MAX_EMBED_BYTES
        if (bytes.size <= maxKeepBytes && width <= 1500 && height <= 1500) {
            return bytes
        }
        if (width <= 0 || height <= 0) return bytes

        val qualities = intArrayOf(88, 80, 70, 60)
        val maxSides = intArrayOf(MAX_DIMENSION, 800, 600, 480)
        for (maxSide in maxSides) {
            val sampleSize = maxOf(1, minOf(width, height) / maxSide).coerceAtLeast(1)
            val decode = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decode) ?: continue
            val ratio = maxSide.toFloat() / maxOf(decoded.width, decoded.height).coerceAtLeast(1)
            val scaled = if (ratio < 1f) {
                Bitmap.createScaledBitmap(
                    decoded,
                    maxOf(1, (decoded.width * ratio).toInt()),
                    maxOf(1, (decoded.height * ratio).toInt()),
                    true,
                )
            } else {
                decoded
            }
            try {
                for (quality in qualities) {
                    val out = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                    val result = out.toByteArray()
                    if (result.size <= MAX_EMBED_BYTES) return result
                }
            } finally {
                if (scaled !== decoded) scaled.recycle()
                decoded.recycle()
            }
        }
        bytes
    }.getOrDefault(bytes)

    fun mimeType(bytes: ByteArray): String = if (isPng(bytes)) "image/png" else "image/jpeg"

    fun dimensions(bytes: ByteArray): Pair<Int, Int> {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        return runCatching {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            options.outWidth to options.outHeight
        }.getOrDefault(0 to 0)
    }

    private fun isPng(bytes: ByteArray): Boolean =
        bytes.size >= 8 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.toByte() &&
            bytes[2] == 'N'.toByte() && bytes[3] == 'G'.toByte()
}
