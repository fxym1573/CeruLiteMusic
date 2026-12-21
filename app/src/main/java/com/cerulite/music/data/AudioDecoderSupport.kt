package com.cerulite.music.data

import android.content.Context
import android.net.Uri
import com.cerulite.music.player.FFmpegInstaller
import com.cerulite.music.util.AppLogger
import java.io.File
import java.security.MessageDigest

object AudioDecoderSupport {
    private const val TAG = "AudioDecoderSupport"

    fun cachedPlayable(context: Context, song: Song): Song {
        val cachedPath = cachedPlaybackPath(context, song) ?: return song
        val cover = File(context.cacheDir, "audio_decode/${cacheKey(song)}_cover.jpg")
        return song.copy(
            playbackPath = cachedPath,
            coverUrl = cover.takeIf { it.exists() && it.length() > 0L }?.let { Uri.fromFile(it).toString() }
                ?: song.coverUrl,
        )
    }

    fun cachedPlaybackPath(context: Context, song: Song): String? {
        if (song.sourceType != SongSource.LOCAL) return null
        if (!PlayerSettings.isFFmpegEnabled(context)) return null
        val cached = File(context.cacheDir, "audio_decode/${cacheKey(song)}.flac")
        return cached.takeIf { it.exists() && it.length() > 0L }?.absolutePath
    }

    fun ensurePlayable(context: Context, song: Song): Song {
        val cachedHit = cachedPlayable(context, song)
        AppLogger.verbose(
            context, TAG,
            "ensurePlayable 开始 title=${song.title} id=${song.id} src=${song.sourceType} " +
                "enabled=${PlayerSettings.isFFmpegEnabled(context)} installed=${FFmpegInstaller.isInstalled(context)} " +
                "bin=${FFmpegInstaller.binary(context).absolutePath} cachedHit=${cachedHit.playbackPath} " +
                "songPlayback=${song.playbackPath}",
        )
        cachedHit.takeIf { it.playbackPath != song.playbackPath }?.let { return it }
        if (song.sourceType != SongSource.LOCAL) return song
        if (!PlayerSettings.isFFmpegEnabled(context)) return song

        val key = cacheKey(song)
        val cached = File(context.cacheDir, "audio_decode/$key.flac")
        val cover = File(context.cacheDir, "audio_decode/${key}_cover.jpg")
        val input = resolveInput(context, song) ?: run {
            AppLogger.error(context, TAG, "ensurePlayable resolveInput 失败 title=${song.title} path=${song.filePath} uri=${song.uri}")
            return song
        }
        AppLogger.verbose(context, TAG, "ensurePlayable input=${input.absolutePath} ext=${input.extension}")
        if (!needsTranscode(context, input)) {
            AppLogger.verbose(context, TAG, "ensurePlayable 无需转码：${song.title}")
            return song
        }

        cached.parentFile?.mkdirs()
        val args = listOf(
            "-y", "-i", input.absolutePath,
            "-map", "0:a:0", "-vn",
            "-map_metadata", "0",
            "-c:a", "flac",
            "-compression_level", "5",
            cached.absolutePath,
        )
        val result = runFFmpeg(context, args)
        if (!result.success || !cached.exists() || cached.length() <= 0L) {
            AppLogger.error(
                context, TAG,
                "转码失败：${song.title} ext=${input.extension} code=${result.exitCode} msg=${result.output.takeLast(300)}",
            )
            return song
        }
        AppLogger.verbose(context, TAG, "转码完成：${song.title} -> ${input.extension} 转 flac")
        extractCover(context, input, song, cover)
        return song.copy(
            playbackPath = cached.absolutePath,
            coverUrl = cover.takeIf { it.exists() && it.length() > 0L }?.let { Uri.fromFile(it).toString() }
                ?: song.coverUrl,
        )
    }

    private fun extractCover(context: Context, input: File, song: Song, cover: File) {
        if (cover.exists() && cover.length() > 0L) return

        if (input.extension.equals("ape", ignoreCase = true)) {
            val bytes = ApeTagReader.read(input).cover
            if (bytes != null && bytes.isNotEmpty()) {
                cover.writeBytes(bytes)
                AppLogger.verbose(context, TAG, "提取 APEv2 封面：${song.title} bytes=${bytes.size}")
                return
            }
            return
        }

        val args = listOf(
            "-y", "-i", input.absolutePath,
            "-map", "0:v:0", "-frames:v", "1",
            "-c:v", "mjpeg", "-q:v", "2",
            cover.absolutePath,
        )
        val result = runFFmpeg(context, args)
        if (!result.success || !cover.exists() || cover.length() <= 0L) cover.delete()
    }

    private fun needsTranscode(context: Context, file: File): Boolean {
        val extension = file.extension.lowercase()
        if (extension == "ape" || extension == "wma" || extension == "dsf" ||
            extension == "dff" || extension == "alac" || extension == "mka"
        ) {
            return true
        }
        if (extension != "m4a" && extension != "mp4") return false

        val result = runFFmpeg(context, listOf("-i", file.absolutePath, "-f", "null", "-"))
        return result.output.contains("alac", ignoreCase = true)
    }

    private fun runFFmpeg(context: Context, args: List<String>): Result {
        val bin = FFmpegInstaller.binary(context)
        if (!bin.exists()) return Result(false, -1, "FFmpeg 不存在")
        return try {
            val command = mutableListOf(bin.absolutePath) + args
            val process = ProcessBuilder(command)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val code = process.waitFor()
            Result(code == 0, code, output)
        } catch (e: Exception) {
            AppLogger.error(context, TAG, "FFmpeg 执行失败", e)
            Result(false, -1, e.message.orEmpty())
        }
    }

    private data class Result(val success: Boolean, val exitCode: Int, val output: String)

    private fun resolveInput(context: Context, song: Song): File? {
        val path = song.filePath
        if (path.isNotBlank()) {
            val file = File(path)
            if (file.exists()) return file
        }
        val uri = Uri.parse(song.uri)
        if (uri.scheme == "file") {
            val pathFromUri = uri.path
            if (!pathFromUri.isNullOrBlank()) {
                val file = File(pathFromUri)
                if (file.exists()) return file
            }
            return null
        }
        if (uri.scheme != "content") return null

        val extension = song.fileName.substringAfterLast('.', "").ifBlank { "audio" }
        val temporary = File(context.cacheDir, "audio_decode_input/${cacheKey(song)}.$extension")
        if (temporary.exists() && temporary.length() > 0L) return temporary
        temporary.parentFile?.mkdirs()
        val input = context.contentResolver.openInputStream(uri) ?: return null
        input.use { source ->
            temporary.outputStream().use { target -> source.copyTo(target, 32 * 1024) }
        }
        return temporary
    }

    private fun cacheKey(song: Song): String {
        val raw = listOf(song.id.toString(), song.uri, song.filePath, song.fileName, song.fileSize.toString())
            .joinToString("|")
        val digest = MessageDigest.getInstance("MD5").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
