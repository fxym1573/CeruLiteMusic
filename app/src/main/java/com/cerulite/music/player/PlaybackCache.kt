package com.cerulite.music.player

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import android.os.Environment
import com.cerulite.music.data.PlayerSettings
import com.cerulite.music.data.QualityLabel
import com.cerulite.music.data.SongRegistry
import com.cerulite.music.data.plugin.v3.V3AudioCache
import java.io.File

@UnstableApi
object PlaybackCache {
    private const val CACHE_DIR = "playback_cache"
    private const val SONG_URI_PREFIX = "ceru-v3://queue/"

    data class QualityStat(
        val label: String,
        val count: Int,
        val bytes: Long,
    )

    data class Stats(
        val usedBytes: Long,
        val fileCount: Int,
        val qualityStats: List<QualityStat>,
    )

    data class MinorStat(
        val sizeBytes: Long,
        val count: Int,
    )

    private var cache: SimpleCache? = null

    @Synchronized
    fun get(context: Context): SimpleCache {
        cache?.let { return it }
        val appContext = context.applicationContext
        val created = SimpleCache(
            directory(appContext),
            LeastRecentlyUsedCacheEvictor(PlayerSettings.getPlaybackCacheLimitBytes(appContext)),
            StandaloneDatabaseProvider(appContext),
        )
        cache = created
        return created
    }

    fun directory(context: Context): File {
        val appContext = context.applicationContext
        val customPath = PlayerSettings.getPlaybackCachePath(appContext)
        if (customPath.isNotBlank()) {
            val directory = File(customPath)
            if ((directory.exists() || directory.mkdirs()) && directory.canWrite()) return directory
        }
        val customUri = PlayerSettings.getPlaybackCacheDirUri(appContext)
        if (customUri.isNotBlank()) {
            treeDirectory(appContext, customUri)?.let { return it }
        }
        val defaultDirectory = File(PlayerSettings.defaultPlaybackCachePath(appContext))
        if ((defaultDirectory.exists() || defaultDirectory.mkdirs()) && defaultDirectory.canWrite()) {
            return defaultDirectory
        }
        val external = PlayerSettings.getPlaybackCacheLocation(appContext) == PlayerSettings.CACHE_LOCATION_EXTERNAL
        return if (external) {
            appContext.getExternalFilesDir(CACHE_DIR)?.takeIf { it.exists() || it.mkdirs() }
                ?: File(appContext.filesDir, CACHE_DIR)
        } else {
            File(appContext.filesDir, CACHE_DIR)
        }
    }

    private fun treeDirectory(context: Context, uriString: String): File? {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
        val documentId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return null
        val directory = when {
            documentId.startsWith("raw:") -> File(documentId.removePrefix("raw:"))
            else -> {
                val parts = documentId.split(":", limit = 2)
                val root = if (parts.firstOrNull() == "primary") {
                    Environment.getExternalStorageDirectory()
                } else {
                    File("/storage/${parts.firstOrNull().orEmpty()}")
                }
                val relative = parts.getOrNull(1).orEmpty()
                if (relative.isBlank()) root else File(root, relative)
            }
        }
        return directory.takeIf { (it.exists() || it.mkdirs()) && it.canWrite() }
    }

    fun usedBytes(context: Context): Long = runCatching { get(context).cacheSpace }.getOrDefault(0L)

    fun stats(context: Context): Stats = runCatching {
        val instance = get(context)
        val keys = instance.keys.toList()
        val grouped = LinkedHashMap<String, QualityStat>()
        keys.forEach { key ->
            val bytes = cachedBytes(instance, key)
            val quality = qualityFromKey(key)
                ?: songIdFromKey(key)?.let { SongRegistry.find(it)?.quality?.takeIf { value -> value.isNotBlank() } }
            val label = QualityLabel.of(quality).ifBlank { "未知" }
            val previous = grouped[label]
            grouped[label] = QualityStat(
                label = label,
                count = (previous?.count ?: 0) + 1,
                bytes = (previous?.bytes ?: 0L) + bytes,
            )
        }
        // Apple Music 的 wasm 落盘缓存（V3AudioCache）也计入「边听边缓存」统计。
        val v3 = V3AudioCache.stats(context)
        if (v3.fileCount > 0) {
            grouped["Apple Music"] = QualityStat(
                label = "Apple Music",
                count = v3.fileCount,
                bytes = v3.usedBytes,
            )
        }
        Stats(
            usedBytes = instance.cacheSpace + v3.usedBytes,
            fileCount = keys.size + v3.fileCount,
            qualityStats = grouped.values.sortedByDescending { it.bytes },
        )
    }.getOrDefault(Stats(0L, 0, emptyList()))

    fun minorStats(context: Context): Pair<MinorStat, MinorStat> {
        val coverDir = File(context.cacheDir, "audio_decode")
        val covers = coverDir.listFiles { file -> isCoverCacheFile(file) }.orEmpty()
        val lyrics = context.cacheDir.walkTopDown().filter { file ->
            file.isFile && file.extension.equals("lrc", ignoreCase = true)
        }.toList()
        val online = OnlineMetaCache.stats(context)
        return MinorStat(
            covers.sumOf { it.length() } + online.first.sizeBytes,
            covers.size + online.first.count,
        ) to MinorStat(
            lyrics.sumOf { it.length() } + online.second.sizeBytes,
            lyrics.size + online.second.count,
        )
    }

    fun clear(context: Context) {
        val instance = get(context)
        instance.keys.toList().forEach { key -> runCatching { instance.removeResource(key) } }
        runCatching { V3AudioCache.clear(context) }
        runCatching {
            directory(context).walkTopDown()
                .filter { file -> file.isFile && file.name.endsWith(".v3.exo") }
                .forEach { file -> runCatching { file.delete() } }
        }
        runCatching {
            File(context.cacheDir, "audio_decode").listFiles { file -> isCoverCacheFile(file) }
                ?.forEach { file -> runCatching { file.delete() } }
        }
        runCatching {
            context.cacheDir.walkTopDown()
                .filter { file -> file.isFile && file.extension.equals("lrc", ignoreCase = true) }
                .forEach { file -> runCatching { file.delete() } }
        }
        OnlineMetaCache.clear(context)
        runCatching {
            directory(context).listFiles { file -> file.isDirectory && file.name.length == 1 && file.name[0] in '0'..'9' }
                ?.forEach { dir ->
                    if (dir.listFiles().isNullOrEmpty()) runCatching { dir.delete() }
                }
        }
    }

    fun enforceLimit(context: Context): Long {
        val instance = get(context)
        val limit = PlayerSettings.getPlaybackCacheLimitBytes(context.applicationContext)
        val before = instance.cacheSpace
        if (before <= limit) return 0L
        val spans = instance.keys.flatMap { key ->
            runCatching { instance.getCachedSpans(key).toList() }.getOrDefault(emptyList())
        }.sortedBy { it.lastTouchTimestamp }
        var current = before
        for (span in spans) {
            if (current <= limit) break
            val length = span.length
            if (runCatching { instance.removeSpan(span) }.isSuccess) {
                current -= length
            }
        }
        val freedMedia = (before - current).coerceAtLeast(0L)
        // Apple Music 的落盘缓存同样受「最大缓存容量」约束。
        val freedV3 = runCatching { V3AudioCache.enforceLimit(context) }.getOrDefault(0L)
        return freedMedia + freedV3
    }

    fun completedSongCount(context: Context): Int = runCatching {
        val instance = get(context)
        instance.keys
            .mapNotNull(::songIdFromKey)
            .distinct()
            .count { songId -> isComplete(instance, songId) }
    }.getOrDefault(0)

    private fun isComplete(cache: SimpleCache, songId: Long): Boolean {
        val prefix = "$SONG_URI_PREFIX$songId"
        val keys = cache.keys.filter { key ->
            key.startsWith(prefix) &&
                (key.length == prefix.length || key[prefix.length] == '?' || key[prefix.length] == '/')
        }
        if (keys.isEmpty()) return false
        return keys.any { key ->
            val unset = C.LENGTH_UNSET.toLong()
            val contentLength = runCatching {
                cache.getContentMetadata(key).get(ContentMetadata.KEY_CONTENT_LENGTH, unset)
            }.getOrDefault(unset)
            if (contentLength <= 0L) return@any false
            cachedBytes(cache, key) >= contentLength
        }
    }

    private fun isCoverCacheFile(file: File): Boolean =
        file.isFile && file.name.endsWith("_cover.jpg", ignoreCase = true)

    private fun cachedBytes(cache: SimpleCache, key: String): Long =
        runCatching { cache.getCachedSpans(key).sumOf { it.length } }.getOrDefault(0L)

    private fun songIdFromKey(key: String): Long? {
        if (!key.startsWith(SONG_URI_PREFIX)) return null
        return key.removePrefix(SONG_URI_PREFIX).substringBefore('?').toLongOrNull()
    }

    private fun qualityFromKey(key: String): String? {
        val query = key.substringAfter('?', "")
        if (query.isBlank()) return null
        return query.split('&')
            .firstOrNull { it.startsWith("q=") }
            ?.removePrefix("q=")
            ?.takeIf { it.isNotBlank() }
    }
}
