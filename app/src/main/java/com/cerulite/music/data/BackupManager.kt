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
    val favoritePlaylists: Int = 0,
    val settings: Int = 0,
    val sources: Int = 0,
)

/** 备份文件中的歌单摘要，用于单独恢复歌单时的选择列表。 */
data class BackupPlaylistPreview(
    val index: Int,
    val name: String,
    val origin: String,
    val songCount: Int,
)

object BackupManager {
    val changed = MutableLiveData(0)

    private const val VERSION = 2
    private const val PREFIX = "cerumusic_backup_"
    const val SAFETY_PREFIX = "cerumusic_safety_"
    private const val PLUGINS_PREFS = "js_plugins"
    private const val PLUGINS_KEY = "plugins"
    private const val PLUGIN_FILES_DIR = "js_plugins"
    private const val PRIVATE_TOKEN_PREFS = "private_template_token"
    private const val PRIVATE_TOKEN_KEY = "pat"

    /** 需要随「设置」一起备份的偏好设置；凭据与备份路径等环境相关项单独处理或排除。 */
    private val SETTINGS_PREFS = listOf(
        "cerulite_appearance",
        "player_settings",
        "download_settings",
        "cerulite_discover",
        "scan_folders",
        "app_logger",
    )

    /** 与音源启用状态、音质、首选音源、更新检测相关的设置。 */
    private val SOURCE_PREFS = listOf(
        "source_provider_state",
        "source_quality_config",
        "preferred_source_config",
        "source_update_settings",
    )

    fun backupDir(context: Context): File {
        val configured = BackupSettings.path(context)
        return if (configured.startsWith("/")) {
            File(configured)
        } else {
            File(Environment.getExternalStorageDirectory(), configured)
        }
    }

    fun listBackups(context: Context): List<BackupFileInfo> {
        val dir = backupDir(context)
        pruneSafetyBackups(dir)
        val files = dir
            .listFiles { file ->
                file.isFile &&
                    file.name.endsWith(".json", ignoreCase = true) &&
                    file.name.contains("backup", ignoreCase = true) &&
                    !file.name.startsWith(SAFETY_PREFIX)
            }
            .orEmpty()
        return files.map { file ->
            BackupFileInfo(file, parseTimestamp(file.name), file.length())
        }.sortedByDescending { it.createdAt }
    }

    fun categoryCounts(context: Context): BackupCategoryCounts {
        val store = PlaylistStore(context)
        var custom = 0
        var platform = 0
        store.playlists().forEach { playlist ->
            if (playlist.id == PlaylistStore.FAVORITES_ID) return@forEach
            if (playlist.origin.startsWith(PlaylistStore.ORIGIN_IMPORTED_PREFIX)) platform++ else custom++
        }
        val settingsCount = SETTINGS_PREFS.count { name ->
            context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE).all.isNotEmpty()
        }
        val sourcesCount = JsPluginRepository.all(context).size
        val likedPlaylistIds = FavoritePlaylistStore.get(context)
        val favoritePlaylistCount = store.playlists().count { it.id in likedPlaylistIds }
        return BackupCategoryCounts(
            custom,
            platform,
            store.songs(PlaylistStore.FAVORITES_ID).size,
            favoritePlaylistCount,
            settingsCount,
            sourcesCount,
        )
    }

    fun createBackup(
        context: Context,
        includeCustom: Boolean,
        includePlatform: Boolean,
        includeFavorites: Boolean,
        includeSettings: Boolean = false,
        includeSources: Boolean = false,
        auto: Boolean = false,
        safety: Boolean = false,
    ): File? {
        val saveSettings = includeSettings || safety
        val saveSources = includeSources || safety
        val store = PlaylistStore(context)
        val imported = store.importedSongs()
        val usedSongIds = mutableSetOf<Long>()
        val playlists = JSONArray()

        store.playlists().forEach { playlist ->
            if (playlist.id == PlaylistStore.FAVORITES_ID) return@forEach
            val songIds = store.songs(playlist.id)
            val isPlatform = playlist.origin.startsWith(PlaylistStore.ORIGIN_IMPORTED_PREFIX)
            if (isPlatform && !includePlatform) return@forEach
            if (!isPlatform && !includeCustom) return@forEach
            usedSongIds += songIds
            playlists.put(
                JSONObject().apply {
                    put("id", playlist.id)
                    put("name", playlist.name)
                    put("createdAt", store.playlistCreatedAt(playlist.id))
                    put("origin", playlist.origin)
                    val songs = JSONArray()
                    songIds.forEach { songs.put(it) }
                    put("songs", songs)
                },
            )
        }

        val favorites = JSONArray()
        val favoritePlaylists = JSONArray()
        if (includeFavorites) {
            store.songs(PlaylistStore.FAVORITES_ID).forEach { id ->
                favorites.put(id)
                usedSongIds += id
            }
            FavoritePlaylistStore.get(context).sorted().forEach { id -> favoritePlaylists.put(id) }
        }

        val importedSongs = JSONObject()
        imported.filterKeys { it in usedSongIds }.forEach { (id, raw) -> importedSongs.put(id.toString(), raw) }

        val root = JSONObject().apply {
            put("version", VERSION)
            put("createdAt", System.currentTimeMillis())
            put("favorites", favorites)
            put("favoritePlaylists", favoritePlaylists)
            put("playlists", playlists)
            put("importedSongs", importedSongs)
            if (saveSettings) put("settings", capturePrefs(context, SETTINGS_PREFS))
            if (saveSources) {
                put(
                    "sources",
                    JSONObject().apply {
                        put(
                            "meta",
                            context.applicationContext.getSharedPreferences(PLUGINS_PREFS, Context.MODE_PRIVATE)
                                .getString(PLUGINS_KEY, "").orEmpty(),
                        )
                        put("files", capturePluginFiles(context))
                        put("settings", capturePrefs(context, SOURCE_PREFS))
                        put("token", capturePrivateToken(context))
                    },
                )
            }
        }

        val dir = backupDir(context)
        if (!dir.exists() && !dir.mkdirs()) return null
        val file = if (safety) {
            // 恢复前安全备份只保留最新一份，避免每次恢复都堆积新的 safety 文件
            dir.listFiles { candidate ->
                candidate.isFile && candidate.name.startsWith(SAFETY_PREFIX) && candidate.name.endsWith(".json", ignoreCase = true)
            }?.forEach { runCatching { it.delete() } }
            File(dir, SAFETY_PREFIX + timestampSuffix(System.currentTimeMillis()) + ".json")
        } else {
            File(dir, PREFIX + timestampSuffix(System.currentTimeMillis()) + ".json")
        }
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

        createBackup(context, true, true, true, includeSettings = true, includeSources = true, safety = true)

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

        val playlistIdMap = mutableMapOf<Long, Long>()
        val playlists = root.optJSONArray("playlists")
        if (playlists != null) {
            for (index in 0 until playlists.length()) {
                val item = playlists.optJSONObject(index) ?: continue
                val name = item.optString("name").ifBlank { "导入歌单" }
                val origin = item.optString("origin")
                val oldId = item.optLong("id")
                // 不覆盖时复用同名同归属的歌单，并合并此前重复生成的同名歌单
                val playlistId = if (replace) {
                    store.create(name, origin)
                } else {
                    val existing = store.findPlaylists(name, origin)
                    if (existing.isEmpty()) {
                        store.create(name, origin)
                    } else {
                        val target = existing.first()
                        existing.drop(1).forEach { duplicateId ->
                            store.songs(duplicateId).forEach { songId -> store.add(target, songId) }
                            store.delete(duplicateId)
                        }
                        target
                    }
                }
                if (oldId != 0L) playlistIdMap[oldId] = playlistId
                val songs = item.optJSONArray("songs") ?: continue
                for (songIndex in 0 until songs.length()) {
                    val songId = songs.optLong(songIndex)
                    // 在线歌曲 ID 可能是负数哈希，0 才是无效值
                    if (songId != 0L) store.add(playlistId, songId)
                }
            }
        }

        val favorites = root.optJSONArray("favorites")
        if (favorites != null) {
            for (index in 0 until favorites.length()) {
                val songId = favorites.optLong(index)
                if (songId != 0L) store.add(PlaylistStore.FAVORITES_ID, songId)
            }
        }

        // 喜欢歌单：覆盖恢复时先清空原集合，非覆盖恢复时与现有集合取并集
        val favoritePlaylists = root.optJSONArray("favoritePlaylists")
        if (favoritePlaylists != null) {
            val likedIds = if (replace) mutableSetOf() else FavoritePlaylistStore.get(context).toMutableSet()
            for (index in 0 until favoritePlaylists.length()) {
                val id = favoritePlaylists.optLong(index)
                if (id == 0L) continue
                // 自建歌单恢复时 ID 会重新生成，按原 ID 映射到新 ID
                likedIds += playlistIdMap[id] ?: id
            }
            FavoritePlaylistStore.setAll(context, likedIds)
        }

        var restoredCount = (playlists?.length() ?: 0) + (favorites?.length() ?: 0) + (favoritePlaylists?.length() ?: 0)

        root.optJSONObject("settings")?.let { settings ->
            applyPrefs(context, settings)
            AppStyleStore.refresh(context)
            restoredCount += settings.length()
        }

        root.optJSONObject("sources")?.let { sources ->
            restoredCount += restoreSources(context, sources)
        }

        changed.postValue((changed.value ?: 0) + 1)
        restoredCount
    }

    /** 解析本软件备份文件中的歌单列表，不改动任何本地数据。 */
    fun parsePlaylistBackup(json: String): List<BackupPlaylistPreview> {
        val root = JSONObject(json)
        require(root.optInt("version") in 1..VERSION) { "备份版本不兼容" }
        val playlists = root.optJSONArray("playlists") ?: return emptyList()
        return (0 until playlists.length()).mapNotNull { index ->
            val item = playlists.optJSONObject(index) ?: return@mapNotNull null
            BackupPlaylistPreview(
                index = index,
                name = item.optString("name").ifBlank { "导入歌单" },
                origin = item.optString("origin").ifBlank { PlaylistStore.ORIGIN_SELF },
                songCount = item.optJSONArray("songs")?.length() ?: 0,
            )
        }
    }

    /**
     * 仅从本软件备份文件恢复选中的歌单：写入歌单、歌曲及所依赖的导入歌曲元数据，
     * 不恢复收藏、喜欢歌单、设置或音源，也不清空现有歌单。
     */
    fun restorePlaylistsOnly(context: Context, json: String, selectedIndices: Set<Int>): Int {
        val root = JSONObject(json)
        require(root.optInt("version") in 1..VERSION) { "备份版本不兼容" }
        val playlists = root.optJSONArray("playlists") ?: return 0
        val selected = selectedIndices.mapNotNull { playlists.optJSONObject(it) }
        if (selected.isEmpty()) return 0

        val store = PlaylistStore(context)
        val usedSongIds = mutableSetOf<Long>()
        selected.forEach { item ->
            val name = item.optString("name").ifBlank { "导入歌单" }
            val origin = item.optString("origin").ifBlank { PlaylistStore.ORIGIN_SELF }
            val targetId = store.findPlaylists(name, origin).firstOrNull() ?: store.create(name, origin)
            val songs = item.optJSONArray("songs") ?: return@forEach
            for (index in 0 until songs.length()) {
                val songId = songs.optLong(index)
                if (songId == 0L) continue
                usedSongIds += songId
                store.add(targetId, songId)
            }
        }
        root.optJSONObject("importedSongs")?.let { imported ->
            usedSongIds.forEach { songId ->
                val raw = imported.optString(songId.toString())
                if (raw.isNotBlank()) store.saveImportedSong(songId, raw)
            }
        }
        changed.postValue((changed.value ?: 0) + 1)
        return selected.size
    }

    fun delete(file: File): Boolean {
        val deleted = runCatching { file.delete() }.getOrDefault(false)
        if (deleted) changed.postValue((changed.value ?: 0) + 1)
        return deleted
    }

    /** 清理历史恢复留下的多余 safety 备份，仅保留最新一份作兜底。 */
    private fun pruneSafetyBackups(dir: File) {
        val safetyFiles = dir.listFiles { file ->
            file.isFile && file.name.startsWith(SAFETY_PREFIX) && file.name.endsWith(".json", ignoreCase = true)
        }?.sortedByDescending { it.lastModified() } ?: return
        safetyFiles.drop(1).forEach { runCatching { it.delete() } }
    }

    /** 已知以 StringSet 形式存储的偏好键，用于兼容旧备份及修复误写成字符串的数据。 */
    private val STRING_SET_KEYS = mapOf(
        "scan_folders" to setOf("folders"),
        "source_update_settings" to setOf("ignored_versions"),
        "search_history" to setOf("items"),
    )

    /** 在应用启动早期调用，修复历史备份恢复误写成 String 的 StringSet 偏好，避免 getStringSet 崩溃。 */
    fun repairStringSetPrefs(context: Context) {
        STRING_SET_KEYS.forEach { (prefsName, keys) ->
            val prefs = context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
            keys.forEach { key ->
                val current = prefs.all[key]
                if (current is String) {
                    prefs.edit().putStringSet(key, parseStringSet(current)).apply()
                }
            }
        }
    }

    private fun parseStringSet(raw: String): Set<String> {
        val trimmed = raw.trim()
        return runCatching {
            val array = JSONArray(trimmed)
            (0 until array.length()).mapNotNull { array.opt(it)?.toString() }.toSet()
        }.getOrElse {
            trimmed.removePrefix("[").removeSuffix("]")
                .split(',')
                .map { it.trim().trim('"') }
                .filter { it.isNotEmpty() }
                .toSet()
        }
    }

    private fun capturePrefs(context: Context, names: List<String>): JSONObject = JSONObject().apply {
        names.forEach { name ->
            val all = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE).all
            if (all.isNotEmpty()) {
                put(name, JSONObject().apply {
                    all.forEach { (key, value) ->
                        // JSONObject.put 对 Set 会调用 toString() 变成普通字符串，必须显式转成 JSONArray
                        if (value is Set<*>) put(key, JSONArray(value)) else put(key, value)
                    }
                })
            }
        }
    }

    private fun applyPrefs(context: Context, data: JSONObject) {
        data.keys().asSequence().forEach { name ->
            val obj = data.optJSONObject(name) ?: return@forEach
            val prefs = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)
            val editor = prefs.edit()
            obj.keys().asSequence().forEach { key ->
                val value = obj.opt(key)
                val expectSet = STRING_SET_KEYS[name]?.contains(key) == true || prefs.all[key] is Set<*>
                when {
                    value is JSONArray -> editor.putStringSet(
                        key,
                        (0 until value.length()).mapNotNull { value.opt(it)?.toString() }.toSet(),
                    )
                    value is String && expectSet -> editor.putStringSet(key, parseStringSet(value))
                    value is String -> editor.putString(key, value)
                    value is Boolean -> editor.putBoolean(key, value)
                    value is Int -> editor.putInt(key, value)
                    value is Long -> editor.putLong(key, value)
                    value is Double -> editor.putFloat(key, value.toFloat())
                    value is Float -> editor.putFloat(key, value)
                }
            }
            editor.apply()
        }
    }

    private fun capturePluginFiles(context: Context): JSONObject = JSONObject().apply {
        val dir = File(context.filesDir, PLUGIN_FILES_DIR)
        dir.listFiles { file -> file.isFile && file.name.endsWith(".js", ignoreCase = true) }
            ?.forEach { file ->
                runCatching { put(file.name, file.readText(Charsets.UTF_8)) }
            }
    }

    private fun capturePrivateToken(context: Context): String =
        context.applicationContext.getSharedPreferences(PRIVATE_TOKEN_PREFS, Context.MODE_PRIVATE)
            .getString(PRIVATE_TOKEN_KEY, "").orEmpty().trim()

    private fun restoreSources(context: Context, sources: JSONObject): Int {
        var count = 0
        val files = sources.optJSONObject("files")
        if (files != null) {
            val dir = File(context.filesDir, PLUGIN_FILES_DIR)
            if (!dir.exists()) dir.mkdirs()
            files.keys().asSequence().forEach { name ->
                val safeName = File(name).name
                if (safeName == name && safeName.isNotBlank()) {
                    runCatching {
                        File(dir, safeName).writeText(files.optString(name), Charsets.UTF_8)
                        count++
                    }
                }
            }
        }
        val meta = sources.optString("meta")
        if (meta.isNotBlank()) {
            context.applicationContext.getSharedPreferences(PLUGINS_PREFS, Context.MODE_PRIVATE)
                .edit().putString(PLUGINS_KEY, meta).apply()
            count++
        }
        applyPrefs(context, sources.optJSONObject("settings") ?: JSONObject())
        val token = sources.optString("token")
        if (token.isNotBlank()) {
            context.applicationContext.getSharedPreferences(PRIVATE_TOKEN_PREFS, Context.MODE_PRIVATE)
                .edit().putString(PRIVATE_TOKEN_KEY, token).apply()
            PrivateTemplateSource.initialize(context.applicationContext)
            PrivateTemplateSource.setSessionPat(token)
        }
        JsPluginRepository.reloadFromStorage(context)
        return count
    }

    private fun parseTimestamp(name: String): Long {
        val raw = name.removePrefix(PREFIX).removePrefix(SAFETY_PREFIX).removeSuffix(".json")
        return runCatching { SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).parse(raw)?.time ?: 0L }
            .getOrDefault(0L)
    }

    private fun timestampSuffix(timestamp: Long): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(java.util.Date(timestamp))
}
