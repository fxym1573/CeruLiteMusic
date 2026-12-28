package com.cerulite.music.data

import android.content.Context
import android.net.Uri
import com.cerulite.music.data.mv.MvContract
import com.cerulite.music.data.mv.MvItem
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** 在线 MV 视频文件下载：复用歌曲下载目录/命名设置，输出落到 Download/CeruLiteMusic/mv。 */
object MvDownloadExecutor {
    private const val TAG = "MvDownloadExecutor"
    private const val SUB_DIR = "mv"

    data class MvDownloadResult(
        val displayName: String,
        val uri: Uri?,
        val bytes: Long,
    )

    suspend fun download(
        context: Context,
        item: MvItem,
        qualityName: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        onProgress: DownloadProgressListener = { _, _, _ -> },
        isCancelled: () -> Boolean = { false },
    ): MvDownloadResult = withContext(Dispatchers.IO) {
        if (isCancelled()) throw DownloadCancelledException()
        val extension = extensionFor(url)
        val settings = DownloadSettings.get(context)
        val title = DownloadExecutor.sanitize(item.title.ifBlank { "未知 MV" })
        val artist = DownloadExecutor.sanitize(item.artist.orEmpty().trim())
        val baseName = if (artist.isEmpty()) {
            "$title ($qualityName)"
        } else if (settings.renameMode == DownloadSettings.RENAME_ARTIST_TITLE) {
            "$artist - $title ($qualityName)"
        } else {
            "$title - $artist ($qualityName)"
        }
        val tempDir = File(context.cacheDir, "mv_download_tmp").apply { mkdirs() }
        val tempFile = File(tempDir, "mv_${System.currentTimeMillis()}.$extension")
        try {
            val bytes = downloadToFile(tempFile, url, headers, onProgress, isCancelled)
            if (bytes <= 0L) throw IllegalStateException("下载文件为空")
            val displayName = DownloadExecutor.uniqueName(context, settings, baseName, extension, SUB_DIR)
            val outputUri = DownloadExecutor.openOutput(
                context = context,
                settings = settings,
                displayName = displayName,
                mime = DownloadExecutor.mimeFor(extension),
                deleteIfExists = settings.overwriteSameName,
                subDir = SUB_DIR,
            ) ?: throw IllegalStateException("无法创建 MV 下载文件")
            context.contentResolver.openOutputStream(outputUri, "wt")?.use { output ->
                FileInputStream(tempFile).use { input -> input.copyTo(output, 64 * 1024) }
            } ?: throw IllegalStateException("无法写入 MV 下载文件")
            AppLogger.info(context.applicationContext, TAG, "MV 下载完成：$displayName ($bytes bytes)")
            MvDownloadResult(displayName, outputUri, bytes)
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    private fun extensionFor(url: String): String {
        val lower = url.lowercase()
        return when {
            lower.contains(".flv") -> "flv"
            lower.contains(".webm") -> "webm"
            else -> "mp4"
        }
    }

    private fun downloadToFile(
        target: File,
        url: String,
        headers: Map<String, String>,
        onProgress: DownloadProgressListener,
        isCancelled: () -> Boolean,
    ): Long {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = true
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("User-Agent", MvContract.DEFAULT_USER_AGENT)
        headers.forEach { (key, value) ->
            if (key.isNotBlank() && value.isNotBlank()) connection.setRequestProperty(key, value)
        }
        val total = connection.contentLengthLong.takeIf { it > 0L } ?: -1L
        var downloaded = 0L
        var lastBytes = 0L
        var lastReport = System.currentTimeMillis()
        FileOutputStream(target).use { output ->
            BufferedInputStream(connection.inputStream).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    if (isCancelled()) {
                        runCatching { target.delete() }
                        throw DownloadCancelledException()
                    }
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    downloaded += count
                    val now = System.currentTimeMillis()
                    if (now - lastReport >= 200L) {
                        val speed = (downloaded - lastBytes) * 1000L / (now - lastReport).coerceAtLeast(1L)
                        onProgress(downloaded, total, speed)
                        lastBytes = downloaded
                        lastReport = now
                    }
                }
            }
        }
        val finishedAt = System.currentTimeMillis()
        val finalSpeed = (downloaded - lastBytes) * 1000L / (finishedAt - lastReport).coerceAtLeast(1L)
        onProgress(downloaded, total, finalSpeed)
        connection.disconnect()
        return downloaded
    }
}
