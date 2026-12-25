package com.cerulite.music.data

import android.content.Context
import android.media.AudioFormat
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.lifecycle.MutableLiveData
import com.cerulite.music.player.FFmpegInstaller
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

data class AudioQualityInfo(
    val format: String = "",
    val qualityLabel: String = "未知",
    val bitrateKbps: Int = 0,
    val sampleRateHz: Int = 0,
    val channelCount: Int = 0,
    val bitDepth: Int = 0,
    val bitrateEstimated: Boolean = false,
    val source: String = "",
    val detail: String = "",
)

object AudioQualityStore {
    val updated = MutableLiveData(0)
    private val cache = ConcurrentHashMap<Long, AudioQualityInfo>()
    private const val CACHE_FILE_NAME = "audio_quality_cache.json"

    fun peek(song: Song): AudioQualityInfo? = cache[song.id]

    fun snapshot(): Map<Long, AudioQualityInfo> = HashMap(cache)

    /** 冷启动时同步恢复上次探测的音质信息，避免音质图标要等逐首探测后才出现。 */
    fun restoreCache(context: Context) {
        val file = File(context.filesDir, CACHE_FILE_NAME)
        if (!file.isFile) return
        var loaded = 0
        runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val id = obj.optLong("id")
                if (id == 0L) continue
                cache[id] = AudioQualityInfo(
                    format = obj.optString("format"),
                    qualityLabel = obj.optString("qualityLabel", "未知"),
                    bitrateKbps = obj.optInt("bitrateKbps"),
                    sampleRateHz = obj.optInt("sampleRateHz"),
                    channelCount = obj.optInt("channelCount"),
                    bitDepth = obj.optInt("bitDepth"),
                    bitrateEstimated = obj.optBoolean("bitrateEstimated"),
                    source = obj.optString("source"),
                    detail = obj.optString("detail"),
                )
                loaded++
            }
        }
        if (loaded > 0) updated.postValue((updated.value ?: 0) + 1)
    }

    private fun saveCache(context: Context) {
        runCatching {
            val arr = JSONArray()
            cache.forEach { (id, info) ->
                arr.put(JSONObject().apply {
                    put("id", id)
                    put("format", info.format)
                    put("qualityLabel", info.qualityLabel)
                    put("bitrateKbps", info.bitrateKbps)
                    put("sampleRateHz", info.sampleRateHz)
                    put("channelCount", info.channelCount)
                    put("bitDepth", info.bitDepth)
                    put("bitrateEstimated", info.bitrateEstimated)
                    put("source", info.source)
                    put("detail", info.detail)
                })
            }
            val tmp = File(context.filesDir, "$CACHE_FILE_NAME.tmp")
            tmp.writeText(arr.toString(), Charsets.UTF_8)
            val target = File(context.filesDir, CACHE_FILE_NAME)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    fun ensure(context: Context, songs: List<Song>) {
        var changed = false
        songs.forEach { song ->
            if (song.sourceType != SongSource.LOCAL) return@forEach
            val cached = cache[song.id]
            // 已有有效探测结果时直接复用；仅对缺失或上次文件不可读的项重新探测。
            if (cached != null && cached.source != "无本地文件") return@forEach
            cache[song.id] = AudioQualityInspector.inspect(context, song)
            changed = true
        }
        if (songs.isNotEmpty() && songs.all { it.sourceType == SongSource.LOCAL }) {
            val currentIds = songs.map { it.id }.toSet()
            val stale = cache.keys.filter { it !in currentIds }
            if (stale.isNotEmpty()) {
                stale.forEach { cache.remove(it) }
                changed = true
            }
        }
        if (changed) {
            saveCache(context)
            updated.postValue((updated.value ?: 0) + 1)
        }
    }
}

object AudioQualityInspector {
    fun inspect(context: Context, song: Song): AudioQualityInfo {
        val uri = dataSourceUri(song)
            ?: return AudioQualityInfo(qualityLabel = "未知", source = "无本地文件", detail = "无法定位本地文件")

        val isApe = extensionFormat(song) == "ape"
        val apeFile = if (isApe) {
            song.filePath.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.isFile }
        } else null
        val macHeader = if (isApe) {
            apeFile?.let { ApeMacHeaderReader.read(it) }
                ?: ApeMacHeaderReader.read(context, uri)
        } else null

        var format = extensionFormat(song)
        var mime = ""
        var bitrateKbps = 0
        var sampleRateHz = 0
        var channelCount = 0
        var bitDepth = 0

        val extractor = MediaExtractor()
        try {
            setExtractorDataSource(extractor, context, uri)
            for (index in 0 until extractor.trackCount) {
                val trackFormat = extractor.getTrackFormat(index)
                val trackMime = runCatching { trackFormat.getString(MediaFormat.KEY_MIME).orEmpty() }.getOrDefault("")
                if (!trackMime.startsWith("audio/")) continue

                mime = trackMime
                format = formatFromMime(trackMime, song).ifBlank { format }
                if (trackFormat.containsKey(MediaFormat.KEY_BIT_RATE)) {
                    bitrateKbps = trackFormat.getInteger(MediaFormat.KEY_BIT_RATE)
                }
                if (trackFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    sampleRateHz = trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                }
                if (trackFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    channelCount = trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                    trackFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)
                ) {
                    bitDepth = pcmBitDepth(trackFormat.getInteger(MediaFormat.KEY_PCM_ENCODING))
                }
                break
            }
        } catch (_: Exception) {
        } finally {
            runCatching { extractor.release() }
        }

        // APE 的 MAC 头直接包含采样率、声道、位深，优先于 MediaExtractor 与 FFmpeg 探测
        if (macHeader != null) {
            format = "ape"
            sampleRateHz = macHeader.sampleRateHz
            channelCount = macHeader.channels
            bitDepth = macHeader.bitsPerSample
        }

        var ffmpegUsed = false
        if (needsFfmpeg(song, format, sampleRateHz, bitDepth)) {
            val probe = probeWithFfmpeg(context, song)
            if (probe != null) {
                probe.format?.let { format = it }
                if (probe.sampleRateHz > 0) sampleRateHz = probe.sampleRateHz
                if (probe.channelCount > 0) channelCount = probe.channelCount
                if (probe.bitDepth > 0) bitDepth = probe.bitDepth
                if (probe.bitrateKbps > 0) bitrateKbps = probe.bitrateKbps
                ffmpegUsed = true
            }
        }

        var bitrateEstimated = false
        if (bitrateKbps <= 0) {
            val metadataBitrate = readBitrateFromMetadata(context, uri)
            if (metadataBitrate > 0) {
                bitrateKbps = metadataBitrate
            } else {
                val effectiveDurationMs = song.durationMs.takeIf { it > 0L } ?: macHeader?.durationMs ?: 0L
                bitrateKbps = estimateBitrate(song, effectiveDurationMs)
                bitrateEstimated = bitrateKbps > 0
            }
        }

        val normalizedFormat = normalizeFormat(format, mime, song)
        val label = qualityLabel(normalizedFormat, bitrateKbps, sampleRateHz, bitDepth)
        val detail = buildDetail(
            format = normalizedFormat,
            bitrateKbps = bitrateKbps,
            bitrateEstimated = bitrateEstimated,
            sampleRateHz = sampleRateHz,
            channelCount = channelCount,
            bitDepth = bitDepth,
        )

        return AudioQualityInfo(
            format = normalizedFormat,
            qualityLabel = label,
            bitrateKbps = bitrateKbps,
            sampleRateHz = sampleRateHz,
            channelCount = channelCount,
            bitDepth = bitDepth,
            bitrateEstimated = bitrateEstimated,
            source = when {
                macHeader != null && !ffmpegUsed -> "APE MAC 头"
                ffmpegUsed && mime.isNotBlank() -> "FFmpeg + Android MediaExtractor"
                ffmpegUsed -> "FFmpeg"
                mime.isNotBlank() -> "Android MediaExtractor"
                else -> "Android 媒体库估算"
            },
            detail = detail,
        )
    }

    private fun dataSourceUri(song: Song): Uri? {
        val parsed = runCatching { Uri.parse(song.uri) }.getOrNull()
        if (parsed?.scheme == "content" || parsed?.scheme == "file") return parsed
        val path = song.filePath
        if (path.isNotBlank()) {
            val file = File(path)
            if (file.isFile) return Uri.fromFile(file)
        }
        return null
    }

    private data class FfmpegProbe(
        val format: String? = null,
        val sampleRateHz: Int = 0,
        val channelCount: Int = 0,
        val bitDepth: Int = 0,
        val bitrateKbps: Int = 0,
    )

    private fun needsFfmpeg(song: Song, format: String, sampleRateHz: Int, bitDepth: Int): Boolean {
        val ext = extensionFormat(song)
        // MAC 头已提供完整 APE 参数时无需再启动 FFmpeg
        if (ext == "ape" && format.equals("ape", ignoreCase = true) &&
            sampleRateHz > 0 && bitDepth > 0
        ) return false
        return ext in setOf("ape", "wma", "dsf", "dff", "alac", "mka") ||
            sampleRateHz <= 0 || bitDepth <= 0 || format.isBlank() || format == "未知"
    }

    private fun probeWithFfmpeg(context: Context, song: Song): FfmpegProbe? {
        if (!PlayerSettings.isFFmpegEnabled(context) || !FFmpegInstaller.isInstalled(context)) return null
        val path = song.filePath.takeIf { it.isNotBlank() }
            ?.let { File(it) }
            ?.takeIf { it.isFile }
            ?.absolutePath
            ?: return null
        return runCatching {
            val process = ProcessBuilder(
                FFmpegInstaller.binary(context).absolutePath,
                "-hide_banner",
                "-i",
                path,
            ).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            process.waitFor()
            parseFfmpegOutput(output, song)
        }.getOrNull()
    }

    private fun parseFfmpegOutput(output: String, song: Song): FfmpegProbe? {
        val streamLine = output.lineSequence().firstOrNull { it.contains("Audio:", ignoreCase = true) }
            ?: return null
        val streamInfo = streamLine.substringAfter("Audio:", "").trim()
        val codec = streamInfo.substringBefore(',').trim().lowercase(Locale.ROOT)
        val bitrate = parseBitrate(streamInfo).takeIf { it > 0 } ?: parseDurationBitrate(output)
        return FfmpegProbe(
            format = normalizeFfmpegFormat(codec, song),
            sampleRateHz = Regex("(\\d+)\\s*Hz", RegexOption.IGNORE_CASE)
                .find(streamInfo)?.groupValues?.get(1)?.toIntOrNull() ?: 0,
            channelCount = parseChannels(streamInfo),
            bitDepth = parseSampleFormatBits(streamInfo),
            bitrateKbps = bitrate,
        )
    }

    private fun parseBitrate(text: String): Int =
        Regex("(\\d+(?:\\.\\d+)?)\\s*kb/s", RegexOption.IGNORE_CASE)
            .find(text)?.groupValues?.get(1)?.toDoubleOrNull()?.roundToInt() ?: 0

    private fun parseDurationBitrate(output: String): Int =
        Regex("Duration:[^\\n]*?bitrate:\\s*([\\d.]+)\\s*kb/s", RegexOption.IGNORE_CASE)
            .find(output)?.groupValues?.get(1)?.toDoubleOrNull()?.roundToInt() ?: 0

    private fun parseChannels(text: String): Int = when {
        text.contains("7.1", ignoreCase = true) -> 8
        text.contains("5.1", ignoreCase = true) -> 6
        text.contains("mono", ignoreCase = true) -> 1
        text.contains("stereo", ignoreCase = true) -> 2
        else -> Regex("(\\d+)\\s*channels?", RegexOption.IGNORE_CASE)
            .find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }

    private fun parseSampleFormatBits(text: String): Int {
        if (text.contains("fltp", ignoreCase = true)) return 32
        return Regex("\\b[su](8|16|24|32)p?\\b", RegexOption.IGNORE_CASE)
            .find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }

    private fun normalizeFfmpegFormat(codec: String, song: Song): String? = when {
        codec.contains("alac") -> "alac"
        codec.contains("flac") -> "flac"
        codec.contains("ape") || codec.contains("monkey") -> "ape"
        codec.contains("wma") -> "wma"
        codec.contains("mp3") -> "mp3"
        codec.contains("aac") -> "aac"
        codec.contains("opus") -> "opus"
        codec.contains("vorbis") -> "ogg"
        codec.contains("dsd") -> extensionFormat(song).ifBlank { "dsf" }
        codec.contains("pcm") -> extensionFormat(song).ifBlank { "wav" }
        else -> null
    }

    private fun setExtractorDataSource(extractor: MediaExtractor, context: Context, uri: Uri) {
        if (uri.scheme == "file") {
            val path = uri.path
            if (!path.isNullOrBlank()) {
                extractor.setDataSource(path)
                return
            }
        }
        val descriptor = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw IllegalArgumentException("无法打开音频文件")
        descriptor.use { extractor.setDataSource(it.fileDescriptor) }
    }

    private fun readBitrateFromMetadata(context: Context, uri: Uri): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return 0
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
                ?.let { (it / 1000L).toInt() }
                ?: 0
        } catch (_: Exception) {
            0
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun estimateBitrate(song: Song, durationMs: Long = song.durationMs): Int {
        val seconds = durationMs / 1000.0
        if (seconds <= 0.0 || song.fileSize <= 0L) return 0
        return (song.fileSize * 8.0 / seconds / 1000.0).roundToInt()
    }

    private fun extensionFormat(song: Song): String {
        val fromName = song.fileName.substringAfterLast('.', "")
        if (fromName.isNotBlank()) return fromName.lowercase(Locale.ROOT)
        return song.filePath.substringAfterLast('.', "").lowercase(Locale.ROOT)
    }

    private fun formatFromMime(mime: String, song: Song): String {
        val value = mime.lowercase(Locale.ROOT)
        val extension = extensionFormat(song)
        return when {
            value.contains("flac") -> "flac"
            value.contains("ape") -> "ape"
            value.contains("wav") -> "wav"
            value.contains("opus") -> "opus"
            value.contains("ogg") -> "ogg"
            value.contains("mpeg") || value.contains("mp3") -> "mp3"
            value.contains("mp4") -> if (extension == "alac") "alac" else "aac"
            value.contains("aac") -> "aac"
            value.contains("ac3") -> "ac3"
            value.contains("dts") -> "dts"
            else -> extension
        }
    }

    private fun normalizeFormat(format: String, mime: String, song: Song): String {
        val extension = extensionFormat(song)
        val value = format.lowercase(Locale.ROOT).ifBlank { extension }
        return when (value) {
            "mp3" -> "MP3"
            "flac" -> "FLAC"
            "ape" -> "APE"
            "wav" -> "WAV"
            "ogg" -> "OGG"
            "opus" -> "Opus"
            "aac" -> "AAC"
            "m4a" -> if (mime.contains("mp4", true)) "AAC" else "M4A"
            "alac" -> "ALAC"
            "wma" -> "WMA"
            "dsf" -> "DSF"
            "dff" -> "DFF"
            "mka" -> "MKA"
            "ac3" -> "AC3"
            "dts" -> "DTS"
            else -> value.uppercase(Locale.ROOT).ifBlank { "未知" }
        }
    }

    private fun isLossless(format: String): Boolean = when (format.uppercase(Locale.ROOT)) {
        "FLAC", "APE", "WAV", "ALAC", "DSF", "DFF", "MLP", "TRUEHD" -> true
        else -> false
    }

    private fun qualityLabel(format: String, bitrateKbps: Int, sampleRateHz: Int, bitDepth: Int): String {
        val upper = format.uppercase(Locale.ROOT)
        if (upper == "DSF" || upper == "DFF") {
            return when {
                sampleRateHz >= 5_644_800 -> "DSD128"
                sampleRateHz >= 2_822_400 -> "DSD64"
                else -> "DSD"
            }
        }
        if (isLossless(format)) {
            return when {
                bitDepth >= 24 && sampleRateHz >= 96_000 -> "Hi-Res"
                bitDepth >= 24 -> "24bit 无损"
                sampleRateHz >= 96_000 -> "高采样无损"
                else -> "无损"
            }
        }
        return when {
            bitrateKbps >= 320 -> "320kbps+"
            bitrateKbps >= 256 -> "高音质"
            bitrateKbps >= 192 -> "较高"
            bitrateKbps >= 128 -> "标准"
            bitrateKbps > 0 -> "低音质"
            else -> "未知"
        }
    }

    private fun buildDetail(
        format: String,
        bitrateKbps: Int,
        bitrateEstimated: Boolean,
        sampleRateHz: Int,
        channelCount: Int,
        bitDepth: Int,
    ): String {
        val parts = mutableListOf<String>()
        if (format.isNotBlank() && format != "未知") parts += format
        if (bitrateKbps > 0) {
            parts += if (bitrateEstimated) {
                "平均 ${bitrateKbps} kbps"
            } else {
                "${bitrateKbps} kbps"
            }
        }
        if (sampleRateHz > 0) parts += formatSampleRate(sampleRateHz)
        if (channelCount > 0) parts += formatChannels(channelCount)
        if (bitDepth > 0) parts += "$bitDepth bit"
        return parts.joinToString(" · ").ifBlank { "系统 API 未返回可用参数" }
    }

    private fun formatSampleRate(hz: Int): String = when {
        hz % 1000 == 0 -> "${hz / 1000} kHz"
        hz % 100 == 0 -> String.format(Locale.US, "%.1f kHz", hz / 1000.0)
        else -> "$hz Hz"
    }

    private fun formatChannels(count: Int): String = when (count) {
        1 -> "单声道"
        2 -> "立体声"
        6 -> "5.1"
        8 -> "7.1"
        else -> "$count 声道"
    }

    private fun pcmBitDepth(encoding: Int): Int = when (encoding) {
        AudioFormat.ENCODING_PCM_8BIT -> 8
        AudioFormat.ENCODING_PCM_16BIT -> 16
        21 -> 24
        AudioFormat.ENCODING_PCM_FLOAT -> 32
        else -> 0
    }
}
