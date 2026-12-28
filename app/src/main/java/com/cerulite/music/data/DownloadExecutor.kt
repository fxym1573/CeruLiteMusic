package com.cerulite.music.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import com.cerulite.music.player.QmcDecryptor
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.jaudiotagger.audio.AudioFile
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.audio.flac.metadatablock.MetadataBlockDataPicture
import org.jaudiotagger.audio.generic.GenericAudioHeader
import org.jaudiotagger.audio.mp4.Mp4TagReader
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.images.Artwork
import java.io.RandomAccessFile

data class DownloadResult(
    val displayName: String,
    val uri: Uri?,
)

typealias DownloadProgressListener = (downloaded: Long, total: Long, speedBps: Long) -> Unit
typealias DownloadFormatConfirm = suspend (requestedQuality: String, actualExtension: String, actualKbps: Int) -> Boolean

class DownloadCancelledException : Exception("用户取消下载")

private class ByteArrayArtwork(
    bytes: ByteArray,
    private val mime: String,
    private val widthPx: Int = 0,
    private val heightPx: Int = 0,
) : Artwork {
    private var binary = bytes

    override fun getBinaryData(): ByteArray = binary
    override fun setBinaryData(data: ByteArray) { binary = data }
    override fun getMimeType(): String = mime
    override fun setMimeType(mimeType: String) = Unit
    override fun getDescription(): String = ""
    override fun setDescription(description: String) = Unit
    override fun getHeight(): Int = heightPx
    override fun setHeight(height: Int) = Unit
    override fun getWidth(): Int = widthPx
    override fun setWidth(width: Int) = Unit
    override fun setImageFromData(): Boolean = true
    override fun getImage(): Any = binary
    override fun isLinked(): Boolean = false
    override fun setLinked(linked: Boolean) = Unit
    override fun getImageUrl(): String = ""
    override fun setImageUrl(url: String) = Unit
    override fun getPictureType(): Int = 3
    override fun setPictureType(pictureType: Int) = Unit
    override fun setFromFile(file: File) = Unit
    override fun setFromMetadataBlockDataPicture(data: MetadataBlockDataPicture?) = Unit
}

object DownloadExecutor {
    suspend fun download(
        context: Context,
        resolved: Song,
        quality: String,
        onProgress: DownloadProgressListener = { _, _, _ -> },
        onFormatConfirm: DownloadFormatConfirm = { _, _, _ -> true },
        isCancelled: () -> Boolean = { false },
    ): DownloadResult = withContext(Dispatchers.IO) {
        if (isCancelled()) throw DownloadCancelledException()
        require(!resolved.resolvedUri.isNullOrBlank()) { "播放地址为空" }
        val settings = DownloadSettings.get(context)
        val baseName = buildBaseName(resolved, settings.renameMode)
        val predictedExtension = extensionFor(quality, resolved.resolvedUri.orEmpty())
        val tempDir = File(context.cacheDir, "download_tmp").apply { mkdirs() }
        var tempAudio = File(tempDir, "audio_${System.currentTimeMillis()}.$predictedExtension")

        try {
            val contentType = downloadToFile(tempAudio, resolved, onProgress, isCancelled)
            val actualExtension = sniffAudioExtension(tempAudio, contentType, predictedExtension)
            val actualKbps = if (resolved.durationMs > 0L && tempAudio.length() > 0L) {
                (tempAudio.length() * 8L / resolved.durationMs / 1000L).toInt()
            } else {
                0
            }
            if (isFormatMismatch(quality, actualExtension, actualKbps)) {
                val proceed = onFormatConfirm(quality, actualExtension, actualKbps)
                if (!proceed) {
                    runCatching { tempAudio.delete() }
                    throw DownloadCancelledException()
                }
            }
            if (!actualExtension.equals(predictedExtension, ignoreCase = true)) {
                val corrected = File(tempDir, "audio_${System.currentTimeMillis()}_real.$actualExtension")
                if (!tempAudio.renameTo(corrected)) {
                    corrected.writeBytes(tempAudio.readBytes())
                    runCatching { tempAudio.delete() }
                }
                tempAudio = corrected
                AppLogger.debug(
                    context.applicationContext,
                    "DownloadExecutor",
                    "请求音质 ${QualityLabel.of(quality)}，实际文件类型为 .$actualExtension，已按真实格式保存",
                )
            }
            val audioName = uniqueName(context, settings, baseName, actualExtension)

            val needLyrics = settings.embedLyric || settings.extraLyric
            val lyrics = if (needLyrics) JsPluginRepository.lyrics(context, resolved) else null
            val lrc = lyrics?.let { buildLrc(it, settings.lyricTranslation) }.orEmpty()

            val needCover = (settings.embedCover || settings.extraCover) && !resolved.coverUrl.isNullOrBlank()
            val coverBytes: ByteArray? = if (needCover) {
                runCatching { downloadBytes(resolved.coverUrl!!) }.getOrNull()
            } else {
                null
            }
            applyTags(
                context = context,
                file = tempAudio,
                song = resolved,
                lrc = lrc.takeIf { settings.embedLyric && it.isNotBlank() },
                coverBytes = coverBytes?.takeIf { it.isNotEmpty() }?.takeIf { settings.embedCover },
                audioExtension = actualExtension,
            )

            val audioUri = writeTempToOutput(context, settings, audioName, tempAudio)

            if (settings.extraLyric && lrc.isNotBlank()) {
                val name = uniqueName(context, settings, baseName, "lrc")
                writeText(context, settings, name, "text/plain", lrc)
            }
            if (settings.extraCover && coverBytes != null && coverBytes.isNotEmpty()) {
                val coverMime = CoverArtNormalizer.mimeType(coverBytes)
                val coverExt = if (coverMime == "image/png") "png" else "jpg"
                val name = uniqueName(context, settings, baseName, coverExt)
                writeBytes(context, settings, name, coverMime, coverBytes)
            }

            DownloadResult(audioName, audioUri)
        } finally {
            runCatching { tempAudio.delete() }
        }
    }

    private fun buildBaseName(song: Song, renameMode: Int): String {
        val title = sanitize(song.title.ifBlank { "未知歌曲" })
        val artist = sanitize(song.artist.ifBlank { "未知歌手" })
        return if (renameMode == DownloadSettings.RENAME_ARTIST_TITLE) {
            "$artist - $title"
        } else {
            "$title - $artist"
        }
    }

    internal fun sanitize(value: String): String =
        value.replace(Regex("""[\\/:*?"<>|\r\n\t]"""), "_").trim().take(120)

    private fun extensionFor(quality: String, url: String): String {
        val q = quality.lowercase()
        return when {
            q.contains("flac") || q.contains("hires") || q.contains("24bit") || q.contains("master") -> "flac"
            q.contains("m4a") || q.contains("atmos") || q.contains("alac") -> "m4a"
            q.contains("mp3") -> "mp3"
            else -> runCatching {
                val path = URL(url).path
                val raw = path.substringAfterLast('/').substringAfterLast('.', "")
                raw.takeIf { it.length in 2..4 }?.lowercase()
            }.getOrNull() ?: "mp3"
        }
    }

    internal fun uniqueName(
        context: Context,
        settings: DownloadSettings.Values,
        base: String,
        extension: String,
        subDir: String = "music",
    ): String {
        var candidate = "$base.$extension"
        if (settings.overwriteSameName) return candidate
        var index = 1
        while (exists(context, settings, candidate, subDir)) {
            candidate = "$base ($index).$extension"
            index++
        }
        return candidate
    }

    internal fun exists(
        context: Context,
        settings: DownloadSettings.Values,
        displayName: String,
        subDir: String = "music",
    ): Boolean {
        if (settings.dirUri.isNotBlank()) {
            val root = runCatching { Uri.parse(settings.dirUri) }.getOrNull() ?: return false
            val file = DocumentFile.fromTreeUri(context, root) ?: return false
            return file.findFile(displayName)?.exists() == true
        }
        val resolver = context.contentResolver
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME}=?"
        val args = arrayOf(displayName)
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Downloads.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }
        return resolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), selection, args, null)?.use {
            it.count > 0
        } ?: false
    }

    private fun downloadToFile(
        target: File,
        song: Song,
        onProgress: DownloadProgressListener,
        isCancelled: () -> Boolean,
    ): String? {
        val headers = runCatching { JSONObject(song.requestHeaders) }.getOrNull()
        val connection = URL(song.resolvedUri!!).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = true
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        headers?.keys()?.forEach { key -> connection.setRequestProperty(key, headers.optString(key)) }
        val contentType = connection.contentType
        val total = connection.contentLengthLong.takeIf { it > 0L } ?: -1L
        // 加密流下载：整文件顺序写入，按绝对偏移流式解密后落盘为明文，
        // 这样下载后的文件任何播放器都能播放，且能正确打标签/识别格式。
        // - QMC v2（酷我/QQ mflac）：QmcDecryptor（RC4 变体）
        // - CENC（汽水 qs）：CencStreamCipher（ISO BMFF AES-128-CTR，按 sample IV 解密）
        // 非加密音源 cipher 为 null，行为与原来完全一致。
        val cipher: com.cerulite.music.player.StreamCipher? = when {
            song.decryptKey.isBlank() -> null
            song.decryptFormat.equals("cenc", ignoreCase = true) -> {
                // 用独立实例而非 cached()：避免与播放共用全局 cipher 的 header/sample 解析状态。
                com.cerulite.music.player.CencStreamCipher(song.decryptKey)
            }
            else -> QmcDecryptor.cipher(song.decryptKey)
        }
        var downloaded = 0L
        var lastBytes = 0L
        var lastReport = System.currentTimeMillis()
        FileOutputStream(target).use { output ->
            BufferedInputStream(connection.inputStream).use { input ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    if (isCancelled()) {
                        runCatching { target.delete() }
                        throw DownloadCancelledException()
                    }
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (cipher != null && count > 0) {
                        cipher.decryptInto(buffer, 0, count, downloaded)
                    }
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
        return contentType
    }

    private fun isFormatMismatch(
        requestedQuality: String,
        actualExtension: String,
        actualKbps: Int,
    ): Boolean {
        val quality = requestedQuality.lowercase()
        val ext = actualExtension.lowercase()
        val losslessQualities = setOf("flac", "flac24bit", "hires", "atmos", "atmos_plus", "master")
        val losslessExtensions = setOf("flac", "wav", "ape", "m4a", "alac", "dsf", "dff", "mka")
        val lossyQualities = setOf("32k", "64k", "128k", "192k", "256k", "320k")
        val losslessReturned = ext in losslessExtensions
        if (quality in losslessQualities) return !losslessReturned
        if (quality in lossyQualities && losslessReturned) return true
        val requestedKbps = Regex("(\\d+)k").find(quality)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        if (requestedKbps > 0 && actualKbps > 0) {
            if (actualKbps < requestedKbps * 0.8 || actualKbps > requestedKbps * 1.25) return true
        }
        return false
    }

    private fun sniffAudioExtension(file: File, contentType: String?, fallback: String): String {
        val header = ByteArray(16)
        val read = file.inputStream().use { it.read(header) }
        val bytes = if (read > 0) header.copyOf(read) else ByteArray(0)
        return when {
            bytes.startsWithAscii("fLaC") -> "flac"
            bytes.size >= 12 && bytes.copyOfRange(4, 8).startsWithAscii("ftyp") -> "m4a"
            bytes.startsWithAscii("OggS") -> "ogg"
            bytes.startsWithAscii("RIFF") && bytes.size >= 12 && bytes.copyOfRange(8, 12).startsWithAscii("WAVE") -> "wav"
            bytes.startsWithAscii("ID3") -> "mp3"
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && (bytes[1].toInt() and 0xE0) == 0xE0 -> "mp3"
            !contentType.isNullOrBlank() && contentType.contains("flac", true) -> "flac"
            !contentType.isNullOrBlank() && (contentType.contains("mp4", true) || contentType.contains("m4a", true)) -> "m4a"
            !contentType.isNullOrBlank() && (contentType.contains("mpeg", true) || contentType.contains("mp3", true)) -> "mp3"
            else -> fallback
        }
    }

    private fun ByteArray.startsWithAscii(value: String): Boolean {
        if (size < value.length) return false
        for (index in value.indices) {
            if (this[index] != value[index].code.toByte()) return false
        }
        return true
    }

    private fun downloadBytes(url: String): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = true
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        return connection.inputStream.use { it.readBytes() }.also { connection.disconnect() }
    }

    private fun applyTags(
        context: Context,
        file: File,
        song: Song,
        lrc: String?,
        coverBytes: ByteArray?,
        audioExtension: String,
    ) {
        // 标题/歌手/专辑属于基础标签，无论是否嵌入歌词/封面都应写入。
        runCatching {
            val audioFile = readAudioFile(file, audioExtension, context)
            val tag = audioFile.tag ?: audioFile.createDefaultTag()
            setField(tag, FieldKey.TITLE, song.title)
            setField(tag, FieldKey.ARTIST, song.artist)
            setField(tag, FieldKey.ALBUM, song.album)
            if (!lrc.isNullOrBlank()) setField(tag, FieldKey.LYRICS, lrc)
            if (coverBytes != null && coverBytes.isNotEmpty()) {
                val embedBytes = CoverArtNormalizer.normalize(coverBytes)
                if (embedBytes.size != coverBytes.size) {
                    AppLogger.debug(
                        context.applicationContext,
                        "DownloadExecutor",
                        "内嵌封面已压缩以兼容系统播放器：${coverBytes.size} → ${embedBytes.size} 字节",
                    )
                }
                val (width, height) = CoverArtNormalizer.dimensions(embedBytes)
                runCatching {
                    tag.deleteArtworkField()
                    tag.setField(
                        ByteArrayArtwork(embedBytes, CoverArtNormalizer.mimeType(embedBytes), width, height)
                    )
                }.onFailure {
                    AppLogger.error(context.applicationContext, "DownloadExecutor", "写入内嵌封面失败", it)
                }
            }
            audioFile.commit()
        }.onFailure {
            AppLogger.error(context.applicationContext, "DownloadExecutor", "写入音频标签失败", it)
        }
    }

    private fun readAudioFile(file: File, extension: String, context: Context): AudioFile {
        val ext = extension.lowercase()
        // 汽水等 CENC 加密音频落盘后仍是 enca sample entry，jaudiotagger 的
        // AudioFileIO.readAs 会先解析音频头，Mp4InfoReader 因不认识 enca 而 NPE，
        // 导致连标签一起读不出来。改为只用 Mp4TagReader 读标签 + 伪造音频头，
        // commit 时 Mp4TagWriter 只改 ilst/meta/udta，不触碰音频 stream，故安全。
        if (ext == "m4a" || ext == "mp4") {
            val bypass = runCatching {
                RandomAccessFile(file, "r").use { raf ->
                    val tag = Mp4TagReader().read(raf) ?: throw IllegalStateException("MP4 tag 为空")
                    AudioFile(file, GenericAudioHeader(), tag).apply { setExt("m4a") }
                }
            }
            if (bypass.isSuccess) return bypass.getOrThrow()
            AppLogger.error(
                context.applicationContext,
                "DownloadExecutor",
                "Mp4TagReader 读取标签失败，回退标准读取",
                bypass.exceptionOrNull(),
            )
            return AudioFileIO.readAs(file, "m4a")
        }
        return when (ext) {
            "ogg" -> AudioFileIO.readAs(file, "ogg")
            "wav" -> AudioFileIO.readAs(file, "wav")
            "flac" -> AudioFileIO.readAs(file, "flac")
            else -> AudioFileIO.readAs(file, "mp3")
        }
    }

    private fun setField(tag: Tag, key: FieldKey, value: String) {
        if (value.isBlank()) return
        runCatching { tag.setField(key, value) }
    }

    private fun writeTempToOutput(
        context: Context,
        settings: DownloadSettings.Values,
        displayName: String,
        source: File,
    ): Uri? {
        val mime = mimeFor(displayName.substringAfterLast('.', "mp3"))
        val outputUri = openOutput(context, settings, displayName, mime, deleteIfExists = settings.overwriteSameName)
            ?: throw IllegalStateException("无法创建下载文件")
        context.contentResolver.openOutputStream(outputUri, "wt")?.use { output ->
            FileInputStream(source).use { input -> input.copyTo(output, 32 * 1024) }
        } ?: throw IllegalStateException("无法写入下载文件")
        return outputUri
    }

    private fun writeText(
        context: Context,
        settings: DownloadSettings.Values,
        displayName: String,
        mime: String,
        text: String,
    ) {
        val uri = openOutput(context, settings, displayName, mime, deleteIfExists = settings.overwriteSameName) ?: return
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
    }

    private fun writeBytes(
        context: Context,
        settings: DownloadSettings.Values,
        displayName: String,
        mime: String,
        bytes: ByteArray,
    ) {
        val uri = openOutput(context, settings, displayName, mime, deleteIfExists = settings.overwriteSameName) ?: return
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }
    }

    internal fun openOutput(
        context: Context,
        settings: DownloadSettings.Values,
        displayName: String,
        mime: String,
        deleteIfExists: Boolean,
        subDir: String = "music",
    ): Uri? {
        if (settings.dirUri.isNotBlank()) {
            val root = Uri.parse(settings.dirUri)
            val dir = DocumentFile.fromTreeUri(context, root) ?: return null
            val existing = dir.findFile(displayName)
            if (existing?.exists() == true) {
                if (!deleteIfExists) return null
                existing.delete()
            }
            return dir.createFile(mime, displayName)?.uri
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            if (deleteIfExists) {
                resolver.delete(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
                    arrayOf(displayName),
                )
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/CeruLiteMusic/$subDir")
            }
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "CeruLiteMusic/$subDir")
            dir.mkdirs()
            val file = File(dir, displayName)
            if (file.exists() && deleteIfExists) file.delete()
            FileOutputStream(file).close()
            Uri.fromFile(file)
        }
    }

    internal fun mimeFor(extension: String): String = when (extension.lowercase()) {
        "flac" -> "audio/flac"
        "m4a" -> "audio/mp4"
        "ogg" -> "audio/ogg"
        "wav" -> "audio/wav"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "lrc", "txt" -> "text/plain"
        "mp4" -> "video/mp4"
        "flv" -> "video/x-flv"
        "webm" -> "video/webm"
        else -> "audio/mpeg"
    }

    private fun buildLrc(lyrics: PluginLyrics, includeTranslation: Boolean): String {
        val timeFormat = SimpleDateFormat("mm:ss.SSS", Locale.US)
        return buildString {
            appendLine("[by:CeruMusic]")
            appendLine("[ti:${lyrics.title}]")
            appendLine("[ar:${lyrics.artist}]")
            lyrics.lines.forEach { line ->
                if (line.timeMs < 0L) {
                    appendLine(line.text)
                } else {
                    val stamp = timeFormat.format(Date(line.timeMs)).replace(',', '.')
                    append("[$stamp]").appendLine(line.text)
                    if (includeTranslation && line.translation.isNotBlank()) {
                        append("[$stamp]").appendLine(line.translation)
                    }
                }
            }
        }
    }
}
