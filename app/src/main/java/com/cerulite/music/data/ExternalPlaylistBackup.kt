package com.cerulite.music.data

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.zip.GZIPInputStream

/** 导入弹窗支持的备份文件类型。 */
enum class ExternalBackupKind {
    LIGHT,
    LX,
    MUSICFREE,
}

/** 从外部备份中解析出的歌单及其曲目。 */
data class ExternalBackupPlaylist(
    val index: Int,
    val name: String,
    val origin: String,
    val provider: String = "",
    val tracks: List<PlaylistImporter.ImportedTrack>,
) {
    val songCount: Int get() = tracks.size
}

/** 解析「轻澜备份 / LX 备份 / MusicFree 备份」中的歌单数据。 */
object ExternalPlaylistBackup {

    fun parse(kind: ExternalBackupKind, text: String): List<ExternalBackupPlaylist> = when (kind) {
        ExternalBackupKind.LIGHT -> parseLightBackup(text)
        ExternalBackupKind.LX -> parseLxBackup(text)
        ExternalBackupKind.MUSICFREE -> parseMusicFreeBackup(text)
    }

    // ---------- 轻澜备份（本软件 JSON） ----------

    private fun parseLightBackup(text: String): List<ExternalBackupPlaylist> {
        val root = JSONObject(text)
        val previews = BackupManager.parsePlaylistBackup(text)
        val playlists = root.optJSONArray("playlists") ?: return emptyList()
        val importedSongs = root.optJSONObject("importedSongs")
        return previews.mapNotNull { preview ->
            val item = playlists.optJSONObject(preview.index) ?: return@mapNotNull null
            val songs = item.optJSONArray("songs")
            val tracks = mutableListOf<PlaylistImporter.ImportedTrack>()
            for (i in 0 until (songs?.length() ?: 0)) {
                val songId = songs?.optLong(i) ?: continue
                val track = PlaylistImporter.parseTrack(importedSongs?.optString(songId.toString())) ?: continue
                tracks += track
            }
            ExternalBackupPlaylist(preview.index, preview.name, "轻澜备份", "", tracks)
        }
    }

    // ---------- LX 备份（.lxmc：Base64 + gzip JSON） ----------

    private fun parseLxBackup(text: String): List<ExternalBackupPlaylist> {
        val cleaned = text.trim().filter { !it.isWhitespace() && it != '\uFEFF' }
        require(cleaned.isNotEmpty()) { "LX 备份文件为空" }
        val bytes = try {
            Base64.decode(cleaned, Base64.NO_WRAP)
        } catch (error: IllegalArgumentException) {
            throw IllegalArgumentException("LX 备份文件不是有效的 Base64 数据", error)
        }
        val plain = if (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
            try {
                GZIPInputStream(bytes.inputStream()).use { it.readBytes() }
            } catch (error: Exception) {
                throw IllegalArgumentException("LX 备份解压失败，请确认文件完整", error)
            }
        } else bytes
        val root = try {
            JSONObject(String(plain, Charsets.UTF_8))
        } catch (error: Exception) {
            throw IllegalArgumentException("LX 备份内容不是有效的 JSON", error)
        }
        val list = when (root.optString("type")) {
            "allData_v3" -> root.optJSONObject("data")?.optJSONObject("lists")?.optJSONArray("userList")
            "playList_v2" -> root.optJSONArray("data")
            "playListPart_v2", "playListPart" -> root.optJSONObject("data")?.let { JSONArray().put(it) }
            else -> throw IllegalArgumentException("不是有效的 LX 备份文件")
        } ?: throw IllegalArgumentException("LX 备份中没有找到歌单数据")

        val result = mutableListOf<ExternalBackupPlaylist>()
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            val playlistSource = normalizeLxSource(item.optString("source"))
            val playlistId = item.optString("id").trim()
            // default / love 是 LX 内置特殊列表，mg（咪咕）暂不支持
            if (playlistId == "default" || playlistId == "love" || playlistSource == "mg") continue
            val sourceListId = item.optString("sourceListId").trim()
            val name = item.optString("name").trim().ifBlank { playlistId }
                .ifBlank { if (playlistSource.isNotBlank() && sourceListId.isNotBlank()) "$playlistSource:$sourceListId" else "" }
            if (name.isBlank()) continue
            val songs = readArray(item, "list", "songs", "songList")
            val tracks = songs.mapNotNull { song -> mapLxSong(song, playlistSource) }
            result += ExternalBackupPlaylist(result.size, name, "LX 备份", playlistSource, tracks)
        }
        return result
    }

    private fun normalizeLxSource(raw: String?): String {
        val value = raw.orEmpty().trim().lowercase(Locale.ROOT)
        return when (value) {
            "qq" -> "tx"
            "migu" -> "mg"
            else -> value
        }
    }

    private fun lxSourceFromId(id: String): String {
        val prefix = Regex("^([a-z]+)_", RegexOption.IGNORE_CASE).find(id)?.groupValues?.getOrNull(1).orEmpty()
        return normalizeLxSource(prefix)
    }

    private fun lxKgHash(song: JSONObject, meta: JSONObject?): String {
        val qualities = song.optJSONArray("qualitys")
        val qualityHash = (0 until (qualities?.length() ?: 0))
            .mapNotNull { qualities?.optJSONObject(it)?.optString("hash")?.trim()?.takeIf { v -> v.isNotEmpty() } }
            .firstOrNull()
        val rawHash = firstNonBlank(song.optString("hash"), meta?.optString("hash"), qualityHash).orEmpty()
        if (rawHash.isNotBlank()) return rawHash
        val parts = song.optString("id").split("_")
        return if (parts.size > 1) parts.drop(1).joinToString("_") else ""
    }

    private fun mapLxSong(song: JSONObject, defaultSource: String): PlaylistImporter.ImportedTrack? {
        val meta = song.optJSONObject("meta")
        var source = normalizeLxSource(
            firstNonBlank(
                song.optString("source"),
                meta?.optString("source"),
                lxSourceFromId(song.optString("id")),
            ),
        ).orEmpty()
        if (source.isBlank()) source = defaultSource
        val rid = if (source == "kg") {
            lxKgHash(song, meta)
        } else {
            firstNonBlank(
                meta?.optString("songId"),
                song.optString("songmid"),
                song.optString("songId"),
                song.optString("id").replace(Regex("^[a-zA-Z]+_"), ""),
            ).orEmpty()
        }.trim()
        if (rid.isBlank()) return null
        val name = firstNonBlank(song.optString("name"), song.optString("title"), meta?.optString("name"))
            ?: "未知歌曲"
        val artistList = song.optJSONArray("artists")?.let { array ->
            (0 until array.length()).mapNotNull { idx ->
                val entry = array.opt(idx)
                when (entry) {
                    is String -> entry.trim().takeIf { it.isNotEmpty() }
                    is JSONObject -> firstNonBlank(entry.optString("name"), entry.optString("title"))
                    else -> null
                }
            }.filter { it.isNotEmpty() }.joinToString("、")
        }.orEmpty()
        val artist = firstNonBlank(
            song.optString("singer"), song.optString("artist"), artistList, meta?.optString("artist"),
        ) ?: "未知歌手"
        val pic = firstNonBlank(meta?.optString("picUrl"), song.optString("img"), song.optString("pic")).orEmpty()
        val albumObj = song.optJSONObject("album")
        val album = firstNonBlank(
            meta?.optString("albumName"),
            song.optString("albumName"),
            albumObj?.optString("name"),
            song.optString("album"),
            song.optString("album_name"),
        ).orEmpty()
        val interval = formatDuration(
            firstNonBlank(song.optString("interval"), meta?.optString("duration"), song.optString("duration")).orEmpty(),
        )
        return trackOf(rid, name, artist, album, interval, pic, source)
    }

    // ---------- MusicFree 备份（v1 / v2 JSON） ----------

    private fun parseMusicFreeBackup(text: String): List<ExternalBackupPlaylist> {
        val trimmed = text.trimStart('\uFEFF').trim()
        require(trimmed.isNotEmpty()) { "MusicFree 备份文件为空" }
        val root = try {
            JSONObject(trimmed)
        } catch (error: Exception) {
            throw IllegalArgumentException("MusicFree 备份内容不是有效的 JSON", error)
        }
        val format = root.optString("format").trim().lowercase(Locale.ROOT)
        if (format.isNotBlank() && format != "musicfree-backup" && format != "musicfree") {
            throw IllegalArgumentException("不是有效的 MusicFree 备份文件")
        }
        val sections = root.optJSONObject("sections")
        val customSheets = arrayOrEmpty(sections?.optJSONArray("musicSheets") ?: root.optJSONArray("musicSheets"))
        val starred = arrayOrEmpty(sections?.optJSONArray("starredPlaylists"))
        require(customSheets.length() > 0 || starred.length() > 0) { "MusicFree 备份中没有找到歌单数据" }

        val result = mutableListOf<ExternalBackupPlaylist>()
        for (i in 0 until customSheets.length()) {
            val sheet = customSheets.optJSONObject(i) ?: continue
            val id = sheet.optString("id").trim()
            if (id.isBlank()) continue
            val name = firstNonBlank(sheet.optString("title"), sheet.optString("name"))
                ?: if (id == "favorite") "我喜欢" else "未命名歌单"
            val tracks = readArray(sheet, "musicList", "songs", "list", "songList")
                .mapNotNull { song -> mapMusicFreeSong(song, "") }
            result += ExternalBackupPlaylist(result.size, name, "MusicFree", "", tracks)
        }
        val seen = mutableSetOf<String>()
        for (i in 0 until starred.length()) {
            val item = starred.optJSONObject(i) ?: continue
            val platform = normalizeMfPlatform(firstNonBlank(item.optString("platform"), item.optString("source")))
                .orEmpty()
            val sourceId = firstNonBlank(
                item.optString("id"), item.optString("playlistId"), item.optString("sourceId"),
            )?.trim().orEmpty()
            if (sourceId.isBlank() || platform == "mg") continue
            val key = "$platform:$sourceId"
            if (!seen.add(key)) continue
            val name = firstNonBlank(item.optString("title"), item.optString("name")) ?: "未命名歌单"
            val tracks = readArray(item, "musicList", "songs", "list", "songList")
                .mapNotNull { song -> mapMusicFreeSong(song, platform) }
            result += ExternalBackupPlaylist(result.size, name, "MusicFree", platform, tracks)
        }
        return result
    }

    private fun normalizeMfPlatform(raw: String?): String? {
        val key = raw.orEmpty().trim().lowercase(Locale.ROOT).replace(Regex("[\\s_-]+"), "")
        if (key.isBlank()) return null
        return when (key) {
            "kw", "kuwo", "元力kw", "👖裤佬svip音源" -> "kw"
            "wy", "netease", "cloudmusic", "yesplaymusic", "元力wy", "小芸音乐" -> "wy"
            "tx", "qq", "qqmusic", "元力qq" -> "tx"
            "kg", "kugou", "元力kg" -> "kg"
            "qs", "qishui", "soda" -> "qs"
            "bili", "bilibili" -> "bili"
            "mg", "migu", "onemigu", "one咪咕" -> "mg"
            else -> key.takeIf { !(it == "local" || it == "musicfree" || it.startsWith("本地")) }
        }
    }

    private fun mfSongId(song: JSONObject, platform: String): String {
        if (platform == "bili") {
            val bvid = firstNonBlank(song.optString("bvid"), song.optString("bvId")).orEmpty()
            val cid = song.optString("cid").trim()
            if (bvid.isNotBlank() && cid.isNotBlank()) return "bili:$bvid:$cid"
        }
        if (platform == "tx") {
            val mid = firstNonBlank(song.optString("songmid"), song.optString("mid")).orEmpty()
            if (mid.isNotBlank()) return mid
        }
        if (platform == "kg") {
            val hash = firstNonBlank(
                song.optString("hash"),
                song.optJSONArray("qualitys")?.let { q ->
                    (0 until q.length()).mapNotNull { q.optJSONObject(it)?.optString("hash") }
                        .firstOrNull { it.isNotBlank() }
                },
            )
            if (!hash.isNullOrBlank()) return hash
        }
        return firstNonBlank(
            song.optString("rid"),
            song.optString("id"),
            song.optString("songmid"),
            song.optString("mid"),
            song.optString("mediaId"),
            song.optString("mediaMid"),
        ).orEmpty()
    }

    private fun mapMusicFreeSong(song: JSONObject, playlistPlatform: String): PlaylistImporter.ImportedTrack? {
        val platform = normalizeMfPlatform(firstNonBlank(song.optString("platform"), song.optString("source")))
            ?: playlistPlatform
        val rid = mfSongId(song, platform).trim()
        if (rid.isBlank()) return null
        val name = firstNonBlank(song.optString("title"), song.optString("name")) ?: "未知歌曲"
        val artistList = (song.optJSONArray("artists") ?: song.optJSONArray("singer")).let { array ->
            (0 until (array?.length() ?: 0)).mapNotNull { idx ->
                val entry = array?.opt(idx)
                when (entry) {
                    is String -> entry.trim().takeIf { it.isNotEmpty() }
                    is JSONObject -> firstNonBlank(entry.optString("name"), entry.optString("title"))
                    else -> null
                }
            }.filter { it.isNotEmpty() }.joinToString("、")
        }
        val artist = firstNonBlank(
            song.optString("artist"), song.optString("singer"), song.optString("author"), artistList,
        ) ?: "未知歌手"
        val album = firstNonBlank(
            song.optString("album"), song.optString("albumName"), song.optString("albumTitle"),
        ).orEmpty()
        val pic = firstNonBlank(
            song.optString("artwork"), song.optString("pic"), song.optString("cover"), song.optString("albumArt"),
        ).orEmpty()
        val durationRaw = firstNonBlank(
            song.optString("duration"), song.optString("durationSeconds"),
            song.optString("interval"), song.optString("durationMs"),
        ).orEmpty()
        val interval = formatDuration(durationRaw)
        return trackOf(rid, name, artist, album, interval, pic, platform.ifBlank { "musicfree" })
    }

    // ---------- 通用工具 ----------

    private fun trackOf(
        rid: String,
        name: String,
        artist: String,
        album: String,
        interval: String,
        pic: String,
        source: String,
    ): PlaylistImporter.ImportedTrack {
        val normalizedSource = source.ifBlank { "musicfree" }
        val imported = PlaylistImporter.ImportedTrack(
            songmid = rid,
            name = name,
            singer = artist,
            albumName = album,
            interval = interval,
            img = pic,
            source = normalizedSource,
            pluginId = "",
            providerId = normalizedSource,
            resourceId = rid,
            kind = "track",
            scope = "",
            connectionId = "",
            data = "",
        )
        return imported.copy(raw = PlaylistImporter.rawOf(imported))
    }

    private fun firstNonBlank(vararg values: String?): String? = values.firstOrNull { !it.isNullOrBlank() }?.trim()

    private fun arrayOrEmpty(array: JSONArray?): JSONArray = array ?: JSONArray()

    private fun readArray(obj: JSONObject, vararg keys: String): List<JSONObject> {
        val array = keys.firstNotNullOfOrNull { obj.optJSONArray(it) } ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
    }

    private fun formatDuration(raw: String): String {
        val value = raw.trim()
        if (Regex("^\\d{1,2}:\\d{2}(?::\\d{2})?$").matches(value)) return value
        val number = value.toDoubleOrNull()
        if (number == null || !number.isFinite() || number <= 0.0) return "00:00"
        val seconds = if (number > 1000.0) (number / 1000.0).toLong() else number.toLong()
        return "%02d:%02d".format(seconds / 60L, seconds % 60L)
    }
}
