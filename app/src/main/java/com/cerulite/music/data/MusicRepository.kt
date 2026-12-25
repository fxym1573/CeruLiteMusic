package com.cerulite.music.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import androidx.lifecycle.MutableLiveData
import com.cerulite.music.util.AppLogger
import java.io.File
import java.nio.charset.Charset
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

object MusicRepository {
    private const val UNKNOWN_ARTIST = "未知歌手"
    private const val UNKNOWN_ALBUM = "未知专辑"
    // v2 只保存元数据整理完成的最终列表，与早期保存未整理列表的缓存隔离。
    private const val CACHE_FILE_NAME = "local_songs_cache_v2.json"

    val updated = MutableLiveData(0)
    private val scanning = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor()

    private val cachedSongsRef = AtomicReference<List<Song>>(emptyList())
    private val lyricsCache = java.util.concurrent.ConcurrentHashMap<String, LyricsCacheEntry>()
    private val lrcIndexRef = AtomicReference<List<LrcIndexEntry>?>(null)

    private data class LyricsCacheEntry(val text: String?)
    private data class LrcIndexEntry(val id: Long, val name: String, val relative: String)

    fun all(): List<Song> = cachedSongsRef.get()

    fun scanAsync(context: Context) {
        if (!scanning.compareAndSet(false, true)) return
        executor.execute {
            try {
                scan(context)
            } finally {
                scanning.set(false)
            }
        }
    }

    fun find(id: Long): Song? = cachedSongsRef.get().firstOrNull { it.id == id }

    fun scanSelectedFoldersAsync(context: Context) {
        scanAsync(context)
    }

    private fun scanSelectedFolders(context: Context): List<Song> {
        val folders = ScanFoldersRepository.loadPaths(context)
        if (folders.isEmpty()) return emptyList()
        val result = mutableListOf<Song>()
        folders.forEach { folderPath ->
            val root = File(folderPath)
            if (!root.isDirectory) return@forEach
            runCatching {
                root.walkTopDown().filter { file ->
                    file.isFile && file.extension.lowercase(Locale.ROOT) in AUDIO_EXTENSIONS
                }.forEach { file ->
                    if (isExcludedAudio(context, file.absolutePath)) return@forEach
                    val name = file.name
                    val titleFromFile = name.substringBeforeLast('.')
                    val parsed = parseTitleArtist(titleFromFile)
                    val uri = Uri.fromFile(file)
                    AppLogger.verbose(context, "MusicRepository", "目录扫描到《$titleFromFile》路径=${file.absolutePath}")
                    result += Song(
                        id = file.absolutePath.hashCode().toLong(),
                        title = parsed.first.ifBlank { "未知歌曲" },
                        artist = parsed.second.ifBlank { UNKNOWN_ARTIST },
                        album = UNKNOWN_ALBUM,
                        albumId = 0L,
                        durationMs = 0L,
                        uri = uri.toString(),
                        filePath = file.absolutePath,
                        dateAdded = file.lastModified(),
                        fileName = name,
                        fileSize = file.length(),
                    )
                }
            }.onFailure {
                AppLogger.error(context, "MusicRepository", "目录扫描失败：$folderPath", it)
            }
        }
        return distinctByIdentity(result)
    }

    private val AUDIO_EXTENSIONS = setOf(
        "mp3", "flac", "m4a", "aac", "wav", "ogg", "opus", "wma",
        "ape", "dsf", "dff", "alac", "mka",
    )

    private fun isExcludedAudio(context: Context, path: String): Boolean {
        val lower = path.lowercase(Locale.ROOT)
        return lower.contains("call recordings") ||
            lower.contains("call%20recordings") ||
            lower.contains("/recordings/call") ||
            PlayerSettings.getLocalHiddenPaths(context).contains(lower)
    }

    /** 仅从本地列表移除单曲（不删除源文件），并持久化排除路径。 */
    fun removeLocalSong(context: Context, song: Song) {
        val identity = localFileIdentity(song)
        val hiddenKey = song.filePath.ifBlank { song.uri.substringAfterLast('/') }
        PlayerSettings.hideLocalPath(context, hiddenKey)
        val remaining = cachedSongsRef.get().filterNot {
            it.sourceType == SongSource.LOCAL &&
                (localFileIdentity(it) == identity ||
                    (it.filePath.isNotBlank() && it.filePath.equals(song.filePath, ignoreCase = true)))
        }
        publishSongs(context, remaining, "从列表移除《${song.title}》")
    }

    private fun scanFileSystem(context: Context, mediaStoreSongs: List<Song>): List<Song> {
        val knownFiles = mediaStoreSongs.mapNotNull { song ->
            song.filePath.takeIf { it.isNotBlank() }?.let { File(it).absolutePath.lowercase(Locale.ROOT) }
        }.toMutableSet()
        val root = Environment.getExternalStorageDirectory()
        val dirs = listOf(
            Environment.DIRECTORY_MUSIC,
            Environment.DIRECTORY_DOWNLOADS,
            Environment.DIRECTORY_RECORDINGS,
        ).map { File(root, it) }
        val result = mutableListOf<Song>()
        dirs.forEach { dir ->
            if (!dir.isDirectory) return@forEach
            runCatching {
                dir.walkTopDown().filter { file ->
                    file.isFile && file.extension.lowercase(Locale.ROOT) in AUDIO_EXTENSIONS
                }.forEach { file ->
                    if (isExcludedAudio(context, file.absolutePath)) return@forEach
                    val path = file.absolutePath.lowercase(Locale.ROOT)
                    if (!knownFiles.add(path)) return@forEach
                    val name = file.name
                    val titleFromFile = name.substringBeforeLast('.')
                    val parsed = parseTitleArtist(titleFromFile)
                    val uri = android.net.Uri.fromFile(file)
                    AppLogger.verbose(context, "MusicRepository", "文件补充扫描到《$titleFromFile》路径=${file.absolutePath}")
                    result += Song(
                        id = file.absolutePath.hashCode().toLong(),
                        title = parsed.first.ifBlank { "未知歌曲" },
                        artist = parsed.second.ifBlank { UNKNOWN_ARTIST },
                        album = UNKNOWN_ALBUM,
                        albumId = 0L,
                        durationMs = 0L,
                        uri = uri.toString(),
                        filePath = file.absolutePath,
                        dateAdded = file.lastModified(),
                        fileName = name,
                        fileSize = file.length(),
                    )
                }
            }.onFailure {
                AppLogger.error(context, "MusicRepository", "文件补充扫描失败：$dir", it)
            }
        }
        return result
    }

    fun scan(context: Context): List<Song> {
        val audioPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        val audioGranted = ContextCompat.checkSelfPermission(context, audioPermission) == PackageManager.PERMISSION_GRANTED
        val fullOrganize = PlayerSettings.getLocalScanMode(context) == PlayerSettings.SCAN_MODE_FULL
        AppLogger.verbose(
            context,
            "MusicRepository",
            "开始扫描 SDK=${Build.VERSION.SDK_INT} 音频权限=$audioGranted 目录=${ScanFoldersRepository.loadPaths(context).size} 整理模式=${if (fullOrganize) "完整整理" else "后台整理"}",
        )
        val hasCachedList = cachedSongsRef.get().isNotEmpty()
        val useLegacyPath = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
        val projection = mutableListOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.MediaColumns.SIZE,
        ).apply {
            if (useLegacyPath) {
                add(MediaStore.Audio.Media.DATA)
            } else {
                add(MediaStore.MediaColumns.DISPLAY_NAME)
                add(MediaStore.MediaColumns.RELATIVE_PATH)
            }
        }.toTypedArray()

        val selection = "${MediaStore.Audio.Media.DURATION} >= 0"
        val result = mutableListOf<Song>()
        val albumArtUri = Uri.parse("content://media/external/audio/albumart")
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            null,
            "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC",
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
            val sizeCol = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
            val dataCol = if (useLegacyPath) cursor.getColumnIndex(MediaStore.Audio.Media.DATA) else -1
            val nameCol = if (useLegacyPath) -1 else cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
            val relativeCol = if (useLegacyPath) -1 else cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val mediaUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                val title = cursor.getString(titleCol)?.takeIf { it.isNotBlank() } ?: "未知歌曲"
                val filePath = if (useLegacyPath && dataCol >= 0) {
                    cursor.getString(dataCol) ?: ""
                } else {
                    resolveMediaStorePath(cursor, nameCol, relativeCol)
                }
                if (isExcludedAudio(context, filePath)) continue
                if (useLegacyPath && filePath.isNotBlank() && !File(filePath).isFile) {
                    AppLogger.verbose(context, "MusicRepository", "跳过失效歌曲《$title》：$filePath")
                    continue
                }
                AppLogger.verbose(
                    context,
                    "MusicRepository",
                    "扫描到《$title》路径=${filePath.ifBlank { "未知" }}",
                )
                val storedArtist = cursor.getString(artistCol).cleanTagValue()
                val storedAlbum = cursor.getString(albumCol).cleanTagValue()
                val storedDuration = cursor.getLong(durationCol).takeIf { it > 0L } ?: 0L
                val songAlbumId = cursor.getLong(albumIdCol)
                val coverUrl = if (songAlbumId > 0L) {
                    ContentUris.withAppendedId(albumArtUri, songAlbumId).toString()
                } else {
                    null
                }
                result += Song(
                    id = id,
                    title = title,
                    artist = storedArtist ?: UNKNOWN_ARTIST,
                    album = storedAlbum ?: UNKNOWN_ALBUM,
                    albumId = songAlbumId,
                    durationMs = storedDuration,
                    uri = mediaUri.toString(),
                    filePath = filePath,
                    dateAdded = cursor.getLong(dateCol),
                    fileName = filePath.substringAfterLast('/').takeIf { it.isNotBlank() }
                        ?: if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else "",
                    fileSize = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L,
                    coverUrl = coverUrl,
                )
                if (!fullOrganize && !hasCachedList && result.size % 30 == 0) {
                    publishSongs(context, result.toList(), "扫描阶段性结果", saveToCache = false)
                }
            }
        }
        val scanned = result.toList()
        val supplemental = mutableListOf<Song>()
        if (scanned.isEmpty()) {
            supplemental += scanFileSystem(context, scanned)
        }
        supplemental += scanSelectedFolders(context)
        lyricsCache.clear()
        lrcIndexRef.set(null)
        val deduped = distinctByIdentity(scanned + supplemental)
        AppLogger.verbose(
            context,
            "MusicRepository",
            "扫描完成，共 ${deduped.size} 首歌曲（MediaStore ${scanned.size} + 文件/目录补充 ${supplemental.size}）",
        )
        return if (fullOrganize) {
            // 完整整理：等专辑、艺术家、时长全部补齐后才一次性发布，分类一次性显示。
            val organized = enrichMetadata(context, deduped)
            publishSongs(context, organized, "完整整理完成")
            organized
        } else {
            // 后台整理：首次扫描（无缓存）分批发布让用户尽快看到歌曲；
            // 已有缓存时保持上次整理好的列表不动，等最终整理完成后一次性发布并写入缓存，
            // 避免重启后数量重新走、歌曲信息回退成文件名。
            val publishProgress: ((List<Song>) -> Unit)? = if (hasCachedList) {
                null
            } else {
                { snapshot -> publishSongs(context, snapshot, "后台整理阶段性结果", saveToCache = false) }
            }
            val enriched = enrichMetadata(context, deduped, publishProgress)
            publishSongs(context, enriched, "后台整理完成")
            enriched
        }
    }

    /** 冷启动时同步恢复上次扫描的本地歌曲，避免重启后列表为空、必须手动重新扫描才显示。 */
    fun restoreCache(context: Context) {
        // 进程内重建 Activity 时内存里已有更新后的列表，不要用磁盘缓存覆盖。
        if (cachedSongsRef.get().isNotEmpty()) return
        runCatching { File(context.filesDir, "local_songs_cache.json").delete() }
        val file = File(context.filesDir, CACHE_FILE_NAME)
        if (!file.isFile) return
        val songs = runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            (0 until arr.length()).mapNotNull { i ->
                runCatching { arr.getJSONObject(i).toLocalSong() }.getOrNull()
            }
        }.getOrElse { emptyList() }
        if (songs.isEmpty()) return
        val visible = songs.filterNot { isExcludedAudio(context, it.filePath) }
        if (visible.size != songs.size) saveCache(context, visible)
        cachedSongsRef.set(visible)
        updated.postValue((updated.value ?: 0) + 1)
        AppLogger.verbose(context, "MusicRepository", "从缓存恢复 ${visible.size} 首本地歌曲")
    }

    private fun saveCache(context: Context, songs: List<Song>) {
        runCatching {
            val arr = JSONArray()
            songs.filter { it.sourceType == SongSource.LOCAL }.forEach { song ->
                arr.put(song.toJson())
            }
            val tmp = File(context.filesDir, "$CACHE_FILE_NAME.tmp")
            tmp.writeText(arr.toString(), Charsets.UTF_8)
            val target = File(context.filesDir, CACHE_FILE_NAME)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }.onFailure {
            AppLogger.error(context, "MusicRepository", "保存本地歌曲缓存失败", it)
        }
    }

    private fun Song.toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("artist", artist)
        put("album", album)
        put("albumId", albumId)
        put("durationMs", durationMs)
        put("uri", uri)
        put("filePath", filePath)
        put("dateAdded", dateAdded)
        put("coverUrl", coverUrl)
        put("sourceType", sourceType.name)
        put("pluginId", pluginId)
        put("providerId", providerId)
        put("resourceRef", resourceRef)
        put("quality", quality)
        put("actualQuality", actualQuality)
        put("resolvedUri", resolvedUri)
        put("requestHeaders", requestHeaders)
        put("decryptKey", decryptKey)
        put("decryptFormat", decryptFormat)
        put("expiresAt", expiresAt)
        put("fileName", fileName)
        put("fileSize", fileSize)
        put("playbackPath", playbackPath)
        put("availableQualities", JSONArray().apply {
            availableQualities.forEach { q ->
                put(JSONObject().apply {
                    put("value", q.value)
                    put("sizeBytes", q.sizeBytes)
                    put("sizeLabel", q.sizeLabel)
                    put("label", q.label)
                })
            }
        })
    }

    private fun JSONObject.toLocalSong(): Song {
        if (optString("sourceType", SongSource.LOCAL.name) != SongSource.LOCAL.name) {
            error("non-local song")
        }
        val qualities = optJSONArray("availableQualities")
        val available = if (qualities == null) emptyList() else (0 until qualities.length()).mapNotNull { i ->
            runCatching {
                qualities.getJSONObject(i).let { q ->
                    SongQuality(
                        value = q.optString("value"),
                        sizeBytes = q.optLong("sizeBytes"),
                        sizeLabel = q.optString("sizeLabel"),
                        label = q.optString("label"),
                    )
                }
            }.getOrNull()
        }
        return Song(
            id = optLong("id"),
            title = optString("title"),
            artist = optString("artist"),
            album = optString("album"),
            albumId = optLong("albumId"),
            durationMs = optLong("durationMs"),
            uri = optString("uri"),
            filePath = optString("filePath"),
            dateAdded = optLong("dateAdded"),
            coverUrl = if (isNull("coverUrl")) null else optString("coverUrl"),
            sourceType = SongSource.LOCAL,
            pluginId = optString("pluginId"),
            providerId = optString("providerId"),
            resourceRef = optString("resourceRef"),
            quality = optString("quality"),
            actualQuality = optString("actualQuality"),
            resolvedUri = if (isNull("resolvedUri")) null else optString("resolvedUri"),
            requestHeaders = optString("requestHeaders"),
            decryptKey = optString("decryptKey"),
            decryptFormat = optString("decryptFormat"),
            expiresAt = optLong("expiresAt"),
            availableQualities = available,
            fileName = optString("fileName"),
            fileSize = optLong("fileSize"),
            playbackPath = optString("playbackPath"),
        )
    }

    private fun publishSongs(context: Context, songs: List<Song>, reason: String, saveToCache: Boolean = true) {
        val unchanged = songs == cachedSongsRef.get()
        cachedSongsRef.set(songs)
        if (saveToCache) saveCache(context, songs)
        if (unchanged) {
            AppLogger.verbose(context, "MusicRepository", "$reason，与当前列表一致，跳过界面刷新")
            return
        }
        updated.postValue((updated.value ?: 0) + 1)
        AppLogger.verbose(context, "MusicRepository", "$reason，当前 ${songs.size} 首")
    }

    private fun isApeFile(song: Song): Boolean =
        song.filePath.substringAfterLast('.').equals("ape", ignoreCase = true)

    private fun needsMetadataEnrichment(song: Song): Boolean =
        isApeFile(song) ||
            song.artist.cleanTagValue() == null ||
            song.album.cleanTagValue() == null ||
            song.durationMs <= 0L ||
            isFilenameStyleTitle(song)

    private fun isFilenameStyleTitle(song: Song): Boolean {
        val title = song.title.trim()
        if (title.isBlank()) return true
        val fileBase = song.fileName.ifBlank { title }.substringBeforeLast('.')
        if (title.equals(fileBase, ignoreCase = true)) return true
        // MediaStore 对 APE 等格式常直接把带方括号的文件名当成标题
        return title.startsWith('[') || title.startsWith('【')
    }

    private fun enrichMetadata(
        context: Context,
        songs: List<Song>,
        publishProgress: ((List<Song>) -> Unit)? = null,
    ): List<Song> {
        val current = songs.toMutableList()
        var enrichedCount = 0
        current.forEachIndexed { index, song ->
            if (!needsMetadataEnrichment(song)) return@forEachIndexed
            val meta = readAudioMetadata(context, Uri.parse(song.uri), song.filePath)
            val fromName = parseTitleArtist(fileNameBase(song))
            val apeFile = isApeFile(song)
            val titleFromTag = meta.title.cleanTagValue()
            val titleFromName = fromName.first.takeIf { it.isNotBlank() }
            val resolvedTitle = titleFromTag
                ?: titleFromName.takeIf { apeFile || isFilenameStyleTitle(song) }
                ?: song.title.cleanTagValue()
                ?: "未知歌曲"
            val enriched = song.copy(
                title = resolvedTitle,
                artist = if (apeFile) {
                    meta.artist.cleanTagValue()
                        ?: fromName.second.takeIf { it.isNotBlank() }
                        ?: UNKNOWN_ARTIST
                } else {
                    song.artist.cleanTagValue()
                        ?: meta.artist.cleanTagValue()
                        ?: fromName.second.takeIf { it.isNotBlank() }
                        ?: UNKNOWN_ARTIST
                },
                album = if (apeFile) {
                    meta.album.cleanTagValue() ?: UNKNOWN_ALBUM
                } else {
                    song.album.cleanTagValue()
                        ?: meta.album.cleanTagValue()
                        ?: UNKNOWN_ALBUM
                },
                durationMs = when {
                    // APE 的 MAC 头直接给出精确采样数，优先级高于 MediaStore 的时长
                    apeFile && meta.durationMs > 0L -> meta.durationMs
                    else -> song.durationMs.takeIf { it > 0L } ?: meta.durationMs
                },
            )
            if (enriched != song) {
                current[index] = enriched
                enrichedCount++
                if (publishProgress != null && enrichedCount % 10 == 0) {
                    publishProgress(current.toList())
                }
            }
        }
        if (publishProgress != null && enrichedCount > 0 && enrichedCount % 10 != 0) {
            publishProgress(current.toList())
        }
        AppLogger.verbose(context, "MusicRepository", "歌曲信息整理完成，补齐 $enrichedCount 首")
        return current.toList()
    }

    private data class AudioMetadata(
        val title: String = "",
        val artist: String = "",
        val album: String = "",
        val durationMs: Long = 0L,
        val macHeader: ApeMacHeader? = null,
    )

    private fun readAudioMetadata(context: Context, uri: Uri, filePath: String = ""): AudioMetadata {
        val retriever = MediaMetadataRetriever()
        val meta = try {
            retriever.setDataSource(context, uri)
            AudioMetadata(
                title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty().trim(),
                artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty().trim(),
                album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty().trim(),
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L,
            )
        } catch (_: Exception) {
            AudioMetadata()
        } finally {
            runCatching { retriever.release() }
        }
        // Android 的 MediaMetadataRetriever 通常无法解析 APE 标签，且 MediaStore 可能留下乱码标题，
        // 对 .ape 文件直接以文件尾部的 APEv2 tag 为标签来源，以文件头 MAC 头为时长来源
        if (filePath.substringAfterLast('.').equals("ape", ignoreCase = true)) {
            val file = File(filePath)
            val macHeader = if (file.isFile) {
                ApeMacHeaderReader.read(file)
            } else {
                ApeMacHeaderReader.read(context, uri)
            }
            if (macHeader != null) {
                AppLogger.verbose(
                    context,
                    "ApeMacHeaderReader",
                    "解析 ${filePath.substringAfterLast('/')} MAC v${macHeader.versionLabel} 时长=${macHeader.durationMs}ms 采样率=${macHeader.sampleRateHz}Hz 位深=${macHeader.bitsPerSample}bit",
                )
            } else {
                AppLogger.verbose(context, "ApeMacHeaderReader", "解析 MAC 头失败：$filePath")
            }
            val ape = if (file.isFile) ApeTagReader.read(file) else ApeTags(null, null)
            return AudioMetadata(
                title = ape.title?.cleanTagValue().orEmpty(),
                artist = ape.artist?.cleanTagValue().orEmpty(),
                album = ape.album?.cleanTagValue().orEmpty(),
                durationMs = macHeader?.durationMs ?: meta.durationMs,
                macHeader = macHeader,
            )
        }
        return meta
    }

    private fun String?.cleanTagValue(): String? {
        val value = this?.trim().orEmpty()
        if (value.isEmpty()) return null
        if (value.equals("<unknown>", ignoreCase = true) ||
            value.equals("unknown", ignoreCase = true) ||
            value.equals("unknown artist", ignoreCase = true) ||
            value.equals("unknown album", ignoreCase = true) ||
            value.equals("未知", ignoreCase = true) ||
            value == UNKNOWN_ARTIST || value == UNKNOWN_ALBUM
        ) return null
        return value
    }

    private fun fileNameBase(song: Song): String {
        val name = song.fileName.ifBlank { song.title }.substringBeforeLast('.')
        return name.ifBlank { song.title.substringBeforeLast('.') }
    }

    private val BRACKET_PREFIX = Regex("^[\\[\\【\\(（]([^\\[\\]\\【\\】\\(（\\)）]{1,40})[\\]\\】\\)）]\\s*")
    private val TRACK_PREFIX = Regex("^\\d{1,3}[\\s._\\-]+")
    private val QUALITY_SUFFIX = Regex(
        "\\s*[\\[\\(（【][^\\]\\)）】]*(SQ|HQ|FLAC|APE|WAV|MP3|320K|128K|臻品|无损|Hi-Res|DSD|MQA|全景声|VIP)[^\\]\\)）】]*[\\]\\)）】]\\s*$",
        RegexOption.IGNORE_CASE,
    )
    private val NON_ARTIST_BRACKET = listOf(
        "SQ", "HQ", "FLAC", "APE", "WAV", "MP3", "320K", "128K", "HI-RES", "DSD", "MQA",
        "无损", "高清", "超清", "臻品", "全景声", "VIP", "LIVE", "MV", "EXPLICIT",
    )

    private fun isNonArtistBracket(value: String): Boolean {
        if (value.all { it.isDigit() }) return true
        val upper = value.uppercase(Locale.ROOT)
        return NON_ARTIST_BRACKET.any { upper.contains(it) }
    }

    private fun parseTitleArtist(raw: String): Pair<String, String> {
        var text = raw.trim().replace(QUALITY_SUFFIX, "").trim()
        if (text.isBlank()) return "" to ""
        text = text.replace(TRACK_PREFIX, "").trim()

        var bracketArtist: String? = null
        BRACKET_PREFIX.find(text)?.let { match ->
            val candidate = match.groupValues[1].trim()
            text = text.substringAfter(match.value).trim()
            if (!isNonArtistBracket(candidate)) bracketArtist = candidate
        }

        for (sep in listOf(" - ", " – ", " — ")) {
            val parts = text.split(sep, limit = 2)
            if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                return parts[1].trim() to (bracketArtist ?: parts[0].trim())
            }
        }
        val dash = text.indexOf('-')
        if (dash > 0 && dash < text.length - 1) {
            val left = text.substring(0, dash).trim()
            val right = text.substring(dash + 1).trim()
            if (left.isNotBlank() && right.isNotBlank()) return right to (bracketArtist ?: left)
        }

        // [梁静茹]梁静茹 会呼吸的痛：去掉方括号后，剩余标题仍以歌手名开头，需去掉重复前缀
        bracketArtist?.let { artist ->
            if (text.startsWith(artist, ignoreCase = true)) {
                val rest = text.substring(artist.length).trimStart('-', '–', '—', '_', ' ', '　')
                if (rest.isNotBlank()) return rest to artist
            }
            if (text.isNotBlank()) return text to artist
        }
        return text to ""
    }

    private fun mergeLocalSongs(existing: List<Song>, incoming: List<Song>): List<Song> {
        val result = linkedMapOf<String, Song>()
        (existing + incoming).forEach { song ->
            val key = localFileIdentity(song)
            val current = result[key]
            if (current == null || metadataScore(song) > metadataScore(current)) result[key] = song
        }
        return result.values.toList()
    }

    private fun metadataScore(song: Song): Int =
        (if (song.artist.isNotBlank() && song.artist != UNKNOWN_ARTIST) 4 else 0) +
            (if (song.album.isNotBlank() && song.album != UNKNOWN_ALBUM) 4 else 0) +
            (if (song.durationMs > 0L) 2 else 0) +
            (if (song.filePath.isNotBlank()) 1 else 0) +
            (if (song.fileSize > 0L) 1 else 0)

    private fun distinctByIdentity(songs: List<Song>): List<Song> {
        val seen = mutableSetOf<String>()
        return songs.filter { seen.add(localFileIdentity(it)) }
    }

    private fun sameLocalFile(left: Song, right: Song): Boolean =
        localFileIdentity(left) == localFileIdentity(right)

    private fun localFileIdentity(song: Song): String {
        val name = song.fileName.ifBlank { song.title }
            .trim()
            .lowercase(Locale.ROOT)
        if (name.isNotBlank()) {
            val size = if (song.fileSize > 0L) song.fileSize.toString() else "unknown"
            return "name:$name|size:$size"
        }
        if (song.filePath.isNotBlank()) {
            return "path:" + File(song.filePath).absolutePath.lowercase(Locale.ROOT)
        }
        return "uri:" + song.uri.lowercase(Locale.ROOT) + "|id:" + song.id
    }

    // 内嵌封面缓存：播放界面与迷你播放器共用，避免反复读取大封面文件
    private val coverCache = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, ByteArray?>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray?>?) = size > 24
        },
    )

    fun coverBytes(context: Context, song: Song): ByteArray? {
        val key = localFileIdentity(song)
        synchronized(coverCache) {
            if (coverCache.containsKey(key)) return coverCache[key]
        }
        val bytes = EmbeddedTagReader.read(context, song).cover
        rememberCover(song, bytes)
        return bytes
    }

    fun rememberCover(song: Song, bytes: ByteArray?) {
        synchronized(coverCache) { coverCache[localFileIdentity(song)] = bytes }
    }

    fun lyrics(context: Context, song: Song): String? =
        EmbeddedTagReader.read(context, song).lyrics?.takeIf { it.isNotBlank() }
            ?: sideCarLyrics(context, song)

    fun sideCarLyrics(context: Context, song: Song): String? {
        val cacheKey = localFileIdentity(song)
        lyricsCache[cacheKey]?.let { return it.text }
        val audioName = queryDisplayName(context, Uri.parse(song.uri))
            ?: song.filePath.substringAfterLast('/').takeIf { it.isNotBlank() }
            ?: song.title
        val audioBase = audioName.substringBeforeLast('.', audioName)
        val titleBase = song.title.substringBeforeLast('.', song.title)
        val bases = listOf(audioBase, titleBase).filter { it.isNotBlank() }.distinct()
        val lrcNames = bases.flatMap { base ->
            listOf("$base.lrc", "$base.LRC", "${base.uppercase()}.lrc")
        }.distinct()

        val found = readLrcFromPath(song.filePath, lrcNames, bases)
            ?: readLrcFromMediaStore(context, song.filePath, lrcNames, bases)

        AppLogger.verbose(
            context,
            "MusicRepository",
            "查找《${song.title}》同名歌词：${if (found.isNullOrBlank()) "失败，未找到 $lrcNames" else "成功(${found.length} 字符，${audioName})"}",
        )
        lyricsCache[cacheKey] = LyricsCacheEntry(found)
        return found
    }

    private fun isLrcCandidate(name: String, lrcNames: List<String>, bases: List<String>): Boolean {
        if (!name.endsWith(".lrc", ignoreCase = true)) return false
        if (lrcNames.any { it.equals(name, ignoreCase = true) }) return true
        val base = name.substringBeforeLast('.', name)
        if (base.isBlank()) return false
        return bases.any { candidate ->
            candidate.isNotBlank() &&
                (base.startsWith(candidate, ignoreCase = true) || candidate.startsWith(base, ignoreCase = true))
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveMediaStorePath(
        cursor: android.database.Cursor,
        nameCol: Int,
        relativeCol: Int,
    ): String {
        if (nameCol < 0) return ""
        val displayName = cursor.getString(nameCol)?.takeIf { it.isNotBlank() } ?: return ""
        val relativePath = if (relativeCol >= 0) {
            cursor.getString(relativeCol)?.trim()?.trim('/').orEmpty()
        } else {
            ""
        }
        val root = Environment.getExternalStorageDirectory()
        val candidates = mutableListOf<File>()
        if (relativePath.isNotBlank()) {
            candidates += File(root, "$relativePath/$displayName")
        }
        listOf(
            Environment.DIRECTORY_MUSIC,
            Environment.DIRECTORY_DOWNLOADS,
            Environment.DIRECTORY_RECORDINGS,
        ).forEach { dir ->
            candidates += File(File(root, dir), displayName)
        }
        return candidates.firstOrNull { it.isFile }?.absolutePath ?: ""
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        if (uri.scheme != "content") return null
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
            }
        } catch (e: Exception) {
            AppLogger.error(context, "MusicRepository", "查询文件名失败：$uri", e)
            null
        }
    }

    private fun readLrcFromPath(audioPath: String, lrcNames: List<String>, bases: List<String>): String? {
        if (audioPath.isBlank()) return null
        val parent = File(audioPath).parentFile ?: return null
        val candidates = lrcNames.map { File(parent, it) }
        val target = candidates.firstOrNull { it.isFile }
            ?: parent.listFiles()?.firstOrNull { file ->
                file.isFile && isLrcCandidate(file.name, lrcNames, bases)
            }
            ?: return null
        return decodeLrc(target.readBytes()).takeIf { it.isNotBlank() }
    }

    @Suppress("DEPRECATION")
    private fun readLrcFromMediaStore(
        context: Context,
        audioPath: String,
        lrcNames: List<String>,
        bases: List<String>,
    ): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val root = Environment.getExternalStorageDirectory().absolutePath.trimEnd('/')
        val expectedRelative = if (audioPath.isNotBlank()) {
            File(audioPath).parent?.removePrefix(root)?.trim('/')
        } else {
            null
        }
        val filesUri = MediaStore.Files.getContentUri("external")
        val index = lrcIndexRef.get() ?: buildLrcIndex(context, filesUri).also { lrcIndexRef.set(it) }
        for (entry in index) {
            if (!isLrcCandidate(entry.name, lrcNames, bases)) continue
            if (expectedRelative != null && entry.relative.isNotBlank() &&
                !entry.relative.equals(expectedRelative, ignoreCase = true)
            ) continue
            val uri = ContentUris.withAppendedId(filesUri, entry.id)
            val text = try {
                context.contentResolver.openInputStream(uri)?.use { decodeLrc(it.readBytes()) }
            } catch (e: Exception) {
                AppLogger.error(context, "MusicRepository", "读取歌词失败：$uri", e)
                null
            }
            if (!text.isNullOrBlank()) return text
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun buildLrcIndex(context: Context, filesUri: Uri): List<LrcIndexEntry> {
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH,
        )
        val result = mutableListOf<LrcIndexEntry>()
        try {
            context.contentResolver.query(
                filesUri,
                projection,
                "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
                arrayOf("%.lrc"),
                null,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.Files.FileColumns._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val relativeCol = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                if (idCol < 0) return@use
                while (cursor.moveToNext()) {
                    val name = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else ""
                    if (!name.endsWith(".lrc", ignoreCase = true)) continue
                    val relative = if (relativeCol >= 0) {
                        cursor.getString(relativeCol)?.trim()?.trim('/').orEmpty()
                    } else {
                        ""
                    }
                    result += LrcIndexEntry(cursor.getLong(idCol), name, relative)
                }
            }
        } catch (e: Exception) {
            AppLogger.error(context, "MusicRepository", "建立歌词索引失败", e)
        }
        return result
    }

    private fun decodeLrc(bytes: ByteArray): String {
        val utf8 = String(bytes, Charsets.UTF_8)
        if (!utf8.contains('\uFFFD')) return utf8.trimStart('\uFEFF')
        return try {
            String(bytes, Charset.forName("GBK")).trimStart('\uFEFF')
        } catch (_: Exception) {
            utf8.trimStart('\uFEFF')
        }
    }
}
