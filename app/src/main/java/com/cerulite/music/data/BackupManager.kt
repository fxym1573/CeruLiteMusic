package com.cerulite.music.data

import android.content.Context
import android.os.Environment
import androidx.lifecycle.MutableLiveData
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

data class BackupFileInfo(
    val file: File,
    val createdAt: Long,
    val size: Long,
)

data class BackupCategoryCounts(
    val customPlaylists: Int = 0,
    val platformPlaylists: Int = 0,
    val favorites: Int = 0,
)

object BackupManager {
    val changed = MutableLiveData(0)

    private const val VERSION = 1
    private const val PREFIX = "cerumusic_backup_"
    private const val SAFETY_PREFIX = "cerumusic_safety_"

    fun backupDir(context: Context): File {
        val configured = BackupSettings.path(context)
        return if (configured.startsWith("/")) {
            File(configured)
        } else {
            File(Environment.getExternalStorageDirectory(), configured)
        }
    }

    fun listBackups(context: Context): List<BackupFileInfo> {
        val files = backupDir(context)
            .listFiles { file -> file.isFile && file.name.endsWith(".json", ignoreCase = true) }
            .orEmpty()
        return files.map { file ->
            BackupFileInfo(file, parseTimestamp(file.name), file.length())
        }.sortedByDescending { it.createdAt }
    }

    fun categoryCounts(context: Context): BackupCategoryCounts {
        val store = PlaylistStore(context)
        val imported = store.importedSongs()
        var custom = 0
        var platform = 0
        store.playlists().forEach { playlist ->
            if (playlist.id == PlaylistStore.FAVORITES_ID) return@forEach
            val hasImported = store.songs(playlist.id).any { imported.containsKey(it) }
            if (hasImported) platform++ else custom++
        }
        return BackupCategoryCounts(custom, platform, store.songs(PlaylistStore.FAVORITES_ID).size)
    }

    fun createBackup(
        context: Context,
        includeCustom: Boolean,
        includePlatform: Boolean,
        includeFavorites: Boolean,
        auto: Boolean = false,
        safety: Boolean = false,
    ): File? {
        val store = PlaylistStore(context)
        val imported = store.importedSongs()
        val usedSongIds = mutableSetOf<Long>()
        val playlists = JSONArray()

        store.playlists().forEach { playlist ->
            if (playlist.id == PlaylistStore.FAVORITES_ID) return@forEach
            val songIds = store.songs(playlist.id)
            val hasImported = songIds.any { imported.containsKey(it) }
            if (hasImported && !includePlatform) return@forEach
            if (!hasImported && !includeCustom) return@forEach
            usedSongIds += songIds
            playlists.put(
                JSONObject().apply {
                    put("id", playlist.id)
                    put("name", playlist.name)
                    put("createdAt", store.playlistCreatedAt(playlist.id))
                    val songs = JSONArray()
                    songIds.forEach { songs.put(it) }
                    put("songs", songs)
                },
            )
        }

        val favorites = JSONArray()
        if (includeFavorites) {
            store.songs(PlaylistStore.FAVORITES_ID).forEach { id ->
                favorites.put(id)
                usedSongIds += id
            }
        }

        val importedSongs = JSONObject()
        imported.filterKeys { it in usedSongIds }.forEach { (id, raw) -> importedSongs.put(id.toString(), raw) }

        val root = JSONObject().apply {
            put("version", VERSION)
            put("createdAt", System.currentTimeMillis())
            put("favorites", favorites)
            put("playlists", playlists)
            put("importedSongs", importedSongs)
        }

        val dir = backupDir(context)
        if (!dir.exists() && !dir.mkdirs()) return null
        val prefix = if (safety) SAFETY_PREFIX else PREFIX
        val file = File(dir, prefix + timestampSuffix(System.currentTimeMillis()) + ".json")
        return try {
            file.writeText(root.toString(2), Charsets.UTF_8)
            if (auto) BackupSettings.setLastAutoBackupAt(context, System.currentTimeMillis())
            changed.postValue((changed.value ?: 0) + 1)
            file
        } catch (_: Exception) {
            null
        }
    }

    fun restore(context: Context, file: File, replace: Boolean): Result<Int> = runCatching {
        val root = JSONObject(file.readText(Charsets.UTF_8))
        val version = root.optInt("version")
        require(version in 1..VERSION) { "备份版本不兼容" }

        createBackup(context, true, true, true, safety = true)

        val store = PlaylistStore(context)
        val imported = root.optJSONObject("importedSongs")
        if (imported != null) {
            imported.keys().asSequence().forEach { key ->
                val songId = key.toLongOrNull() ?: return@forEach
                val raw = imported.optString(key)
                if (raw.isNotBlank()) store.saveImportedSong(songId, raw)
            }
        }

        if (replace) {
            store.clearPlaylistsExceptFavorites()
            store.clearFavorites()
        }

        val playlists = root.optJSONArray("playlists")
        if (playlists != null) {
            for (index in 0 until playlists.length()) {
                val item = playlists.optJSONObject(index) ?: continue
                val name = item.optString("name").ifBlank { "导入歌单" }
                val playlistId = store.create(name)
                val songs = item.optJSONArray("songs") ?: continue
                for (songIndex in 0 until songs.length()) {
                    val songId = songs.optLong(songIndex)
                    if (songId > 0L) store.add(playlistId, songId)
                }
            }
        }

        val favorites = root.optJSONArray("favorites")
        if (favorites != null) {
            for (index in 0 until favorites.length()) {
                val songId = favorites.optLong(index)
                if (songId > 0L) store.add(PlaylistStore.FAVORITES_ID, songId)
            }
        }

        changed.postValue((changed.value ?: 0) + 1)
        (playlists?.length() ?: 0) + (favorites?.length() ?: 0)
    }

    fun delete(file: File): Boolean {
        val deleted = runCatching { file.delete() }.getOrDefault(false)
        if (deleted) changed.postValue((changed.value ?: 0) + 1)
        return deleted
    }

    private fun parseTimestamp(name: String): Long {
        val raw = name.removePrefix(PREFIX).removePrefix(SAFETY_PREFIX).removeSuffix(".json")
        return runCatching { SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).parse(raw)?.time ?: 0L }
            .getOrDefault(0L)
    }

    private fun timestampSuffix(timestamp: Long): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(java.util.Date(timestamp))
}
