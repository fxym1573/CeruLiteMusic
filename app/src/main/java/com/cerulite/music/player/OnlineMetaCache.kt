package com.cerulite.music.player

import android.content.Context
import com.cerulite.music.data.JsPluginRepository
import com.cerulite.music.data.PluginLyrics
import com.cerulite.music.data.Song
import com.cerulite.music.data.SongSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object OnlineMetaCache {
    private const val COVER_DIR = "online_cover"
    private const val LYRIC_DIR = "online_lyric"

    private fun coverDirRaw(context: Context): File =
        File(PlaybackCache.directory(context), COVER_DIR)

    private fun lyricDirRaw(context: Context): File =
        File(PlaybackCache.directory(context), LYRIC_DIR)

    fun coverDir(context: Context): File = coverDirRaw(context).apply { mkdirs() }

    fun lyricDir(context: Context): File = lyricDirRaw(context).apply { mkdirs() }

    fun metaKey(song: Song): String = md5(
        listOf(
            song.pluginId,
            song.providerId,
            song.resourceRef.ifBlank { song.uri },
            song.id.toString(),
        ).joinToString("|"),
    )

    fun coverFile(context: Context, song: Song): File? =
        File(coverDir(context), "${metaKey(song)}.jpg").takeIf { it.exists() && it.length() > 0L }

    fun lyricFile(context: Context, song: Song): File? =
        File(lyricDir(context), "${metaKey(song)}.lrc").takeIf { it.exists() && it.length() > 0L }

    suspend fun saveCover(context: Context, song: Song): File? = withContext(Dispatchers.IO) {
        if (song.sourceType != SongSource.PLUGIN) return@withContext null
        val url = song.coverUrl?.takeIf { it.isNotBlank() } ?: return@withContext null
        val key = metaKey(song)
        val target = File(coverDir(context), "$key.jpg")
        if (target.exists() && target.length() > 0L) return@withContext target
        val temporary = File(coverDir(context), "$key.jpg.tmp")
        runCatching {
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = true
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            parseHeaders(song.requestHeaders).forEach { (name, value) ->
                connection.setRequestProperty(name, value)
            }
            val bytes = connection.inputStream.use { it.readBytes() }
            connection.disconnect()
            if (bytes.isEmpty()) return@withContext null
            temporary.writeBytes(bytes)
            if (temporary.length() < 512L) {
                temporary.delete()
                return@withContext null
            }
            if (target.exists()) target.delete()
            if (temporary.renameTo(target)) target else null
        }.onFailure { temporary.delete() }.getOrNull()
    }

    fun saveLyrics(context: Context, song: Song, lyrics: PluginLyrics): File? {
        if (song.sourceType != SongSource.PLUGIN) return null
        val target = File(lyricDir(context), "${metaKey(song)}.lrc")
        if (target.exists() && target.length() > 0L) return target
        val text = buildLrc(lyrics)
        if (text.isBlank()) return null
        val temporary = File(lyricDir(context), "${metaKey(song)}.lrc.tmp")
        return runCatching {
            temporary.writeText(text, Charsets.UTF_8)
            if (target.exists()) target.delete()
            if (temporary.renameTo(target)) target else null
        }.onFailure { temporary.delete() }.getOrNull()
    }

    fun stats(context: Context): Pair<PlaybackCache.MinorStat, PlaybackCache.MinorStat> {
        val covers = coverDirRaw(context).listFiles { file -> file.isFile && file.extension.equals("jpg", true) }.orEmpty()
        val lyrics = lyricDirRaw(context).listFiles { file -> file.isFile && file.extension.equals("lrc", true) }.orEmpty()
        return PlaybackCache.MinorStat(covers.sumOf { it.length() }, covers.size) to
            PlaybackCache.MinorStat(lyrics.sumOf { it.length() }, lyrics.size)
    }

    fun clear(context: Context) {
        runCatching { coverDirRaw(context).deleteRecursively() }
        runCatching { lyricDirRaw(context).deleteRecursively() }
    }

    private fun parseHeaders(raw: String): Map<String, String> = runCatching {
        if (raw.isBlank()) {
            emptyMap()
        } else {
            val json = JSONObject(raw)
            json.keys().asSequence().associate { key -> key to json.optString(key) }
        }
    }.getOrDefault(emptyMap())

    private fun buildLrc(lyrics: PluginLyrics): String {
        val raw = lyrics.lrcText.trim()
        if (raw.isNotBlank()) return raw
        val formatter = SimpleDateFormat("mm:ss.SSS", Locale.US)
        return buildString {
            appendLine("[by:CeruMusic]")
            appendLine("[ti:${lyrics.title}]")
            appendLine("[ar:${lyrics.artist}]")
            lyrics.lines.forEach { line ->
                if (line.timeMs < 0L) {
                    appendLine(line.text)
                } else {
                    val stamp = formatter.format(Date(line.timeMs)).replace(',', '.')
                    append("[$stamp]").appendLine(line.text)
                    if (line.translation.isNotBlank()) {
                        append("[$stamp]").appendLine(line.translation)
                    }
                }
            }
        }
    }

    private fun md5(value: String): String =
        MessageDigest.getInstance("MD5")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
}
