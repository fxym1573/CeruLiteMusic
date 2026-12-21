package com.cerulite.music.data

import android.util.Base64
import com.cerulite.music.data.plugin.v3.V3ResourceRef
import com.cerulite.music.data.plugin.v3.V3Track
import org.json.JSONArray
import com.cerulite.music.data.Song
import com.cerulite.music.data.SongSource
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

object PlaylistImporter {
    private const val SECRET_KEY = "CeruMusic-PlaylistSecretKey"
    private const val SALTED_HEADER = "Salted__"

    data class ImportedTrack(
        val songmid: String,
        val name: String,
        val singer: String,
        val albumName: String,
        val interval: String,
        val img: String,
        val source: String,
        val pluginId: String,
        val providerId: String,
        val resourceId: String,
        val kind: String,
        val scope: String,
        val connectionId: String,
        val data: String,
        val raw: String = "",
    )

    fun decrypt(encrypted: String): List<ImportedTrack> {
        val cleaned = encrypted.trim().filter { !it.isWhitespace() && it != '\uFEFF' }
        require(cleaned.startsWith("U2FsdGVkX1")) { "内容不是 CeruMusic 加密歌单" }
        val raw = try {
            Base64.decode(cleaned, Base64.NO_WRAP)
        } catch (error: IllegalArgumentException) {
            throw IllegalArgumentException("密文不是有效的 Base64 文本", error)
        }
        return decryptBytes(raw)
    }

    fun parse(raw: ByteArray): List<ImportedTrack> {
        val compressed = raw.size >= 2 && raw[0] == 0x1f.toByte() && raw[1] == 0x8b.toByte()
        val bytes = try {
            if (compressed) GZIPInputStream(raw.inputStream()).use { it.readBytes() } else raw
        } catch (error: Exception) {
            throw IllegalArgumentException("无法解压歌单文件", error)
        }
        val text = String(bytes, Charsets.UTF_8).trim()
        return if (text.startsWith("U2FsdGVkX1") && !text.contains('\uFFFD')) {
            decrypt(text)
        } else {
            decryptBytes(bytes)
        }
    }

    private fun decryptBytes(raw: ByteArray): List<ImportedTrack> {
        require(raw.size > 16 && String(raw.copyOfRange(0, 8), Charsets.US_ASCII) == SALTED_HEADER) {
            "不是有效的 CeruMusic 加密歌单"
        }
        val salt = raw.copyOfRange(8, 16)
        val (key, iv) = evpBytesToKey(SECRET_KEY.toByteArray(Charsets.UTF_8), salt, 32, 16)
        val cipher = Cipher.getInstance("AES/CBC/PKCS7Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        val plain = try {
            cipher.doFinal(raw.copyOfRange(16, raw.size))
        } catch (error: Exception) {
            throw IllegalArgumentException("解密失败，文件可能已损坏或密钥不匹配", error)
        }
        val json = String(plain, Charsets.UTF_8).trimStart('\uFEFF').trim()
        val array = try {
            JSONArray(json)
        } catch (error: Exception) {
            throw IllegalArgumentException("歌单数据格式不正确", error)
        }
        return (0 until array.length()).map { index -> parse(array.getJSONObject(index)) }
    }

    fun fromV3Track(pluginId: String, track: V3Track): ImportedTrack {
        val ref = track.ref.copy(pluginId = track.ref.pluginId.ifBlank { pluginId })
        val raw = JSONObject().apply {
            put("songmid", ref.id)
            put("name", track.title)
            put("singer", track.subtitle)
            put("albumName", track.albumTitle)
            put("interval", formatInterval(track.durationMs))
            put("img", track.artworkUrl.orEmpty())
            put("source", ref.providerId)
            put("pluginId", ref.pluginId)
            put("providerId", ref.providerId)
            put("resourceId", ref.id)
            put("kind", ref.kind)
            put("scope", ref.scope)
            put("connectionId", ref.connectionId)
            put("data", ref.data)
        }.toString()
        return ImportedTrack(
            songmid = ref.id,
            name = track.title,
            singer = track.subtitle,
            albumName = track.albumTitle,
            interval = formatInterval(track.durationMs),
            img = track.artworkUrl.orEmpty(),
            source = ref.providerId,
            pluginId = ref.pluginId,
            providerId = ref.providerId,
            resourceId = ref.id,
            kind = ref.kind,
            scope = ref.scope,
            connectionId = ref.connectionId,
            data = ref.data,
            raw = raw,
        )
    }

    fun fromSong(song: Song): ImportedTrack? {
        if (song.sourceType != SongSource.PLUGIN || song.resourceRef.isBlank()) return null
        val ref = runCatching { V3ResourceRef.fromJson(song.resourceRef, song.providerId) }.getOrNull() ?: return null
        val resourceId = ref.id.ifBlank { return null }
        val pluginId = song.pluginId.ifBlank { ref.pluginId }
        val providerId = song.providerId.ifBlank { ref.providerId }
        if (pluginId.isBlank() || providerId.isBlank()) return null
        val resolvedRef = ref.copy(pluginId = pluginId, providerId = providerId, id = resourceId)
        val raw = JSONObject().apply {
            put("songmid", resourceId)
            put("name", song.title)
            put("singer", song.artist)
            put("albumName", song.album)
            put("interval", formatInterval(song.durationMs))
            put("img", song.coverUrl.orEmpty())
            put("source", providerId)
            put("pluginId", pluginId)
            put("providerId", providerId)
            put("resourceId", resourceId)
            put("kind", resolvedRef.kind)
            put("scope", resolvedRef.scope)
            put("connectionId", resolvedRef.connectionId)
            put("data", resolvedRef.data)
        }.toString()
        return ImportedTrack(
            songmid = resourceId,
            name = song.title,
            singer = song.artist,
            albumName = song.album,
            interval = formatInterval(song.durationMs),
            img = song.coverUrl.orEmpty(),
            source = providerId,
            pluginId = pluginId,
            providerId = providerId,
            resourceId = resourceId,
            kind = resolvedRef.kind,
            scope = resolvedRef.scope,
            connectionId = resolvedRef.connectionId,
            data = resolvedRef.data,
            raw = raw,
        )
    }

    private fun formatInterval(durationMs: Long): String {
        if (durationMs <= 0L) return "00:00"
        val total = durationMs / 1000L
        val minutes = total / 60L
        val seconds = total % 60L
        return "%02d:%02d".format(minutes, seconds)
    }

    fun validate(tracks: List<ImportedTrack>) {
        require(tracks.isNotEmpty()) { "歌单数据为空" }
        tracks.forEach { track ->
            require(track.songmid.isNotBlank() && track.name.isNotBlank()) { "歌曲数据缺少 ID 或名称" }
            require(track.source.isNotBlank() || track.providerId.isNotBlank()) { "歌曲数据缺少来源" }
        }
    }

    fun stableId(track: ImportedTrack): Long {
        val key = listOf(track.pluginId, track.providerId, track.resourceId).joinToString("::")
        var hash = 5351L
        key.forEach { hash = hash * 31 + it.code }
        return -(kotlin.math.abs(hash % 999_999_999L) + 1)
    }

    fun toSong(track: ImportedTrack): Song {
        val ref = V3ResourceRef(
            pluginId = track.pluginId,
            providerId = track.providerId,
            kind = track.kind.ifBlank { "track" },
            id = track.resourceId,
            scope = track.scope,
            connectionId = track.connectionId,
            data = track.data,
        )
        val token = { value: String -> value.replace(Regex("[^A-Za-z0-9_.-]"), "_") }
        return Song(
            id = stableId(track),
            title = track.name.ifBlank { "未知歌曲" },
            artist = track.singer.ifBlank { "未知歌手" },
            album = track.albumName.ifBlank { "未知专辑" },
            albumId = 0L,
            durationMs = parseInterval(track.interval),
            uri = "ceru-v3://imported/${token(track.pluginId)}/${token(track.providerId)}/${token(track.resourceId)}",
            filePath = "",
            dateAdded = System.currentTimeMillis(),
            coverUrl = track.img.takeIf { it.isNotBlank() && !it.startsWith("blob:") },
            sourceType = SongSource.PLUGIN,
            pluginId = track.pluginId,
            providerId = track.providerId,
            resourceRef = ref.toJson().toString(),
        )
    }

    fun restore(raw: String): Song {
        val json = JSONObject(raw)
        return toSong(
            ImportedTrack(
                songmid = json.optString("songmid", ""),
                name = json.optString("name", ""),
                singer = json.optString("singer", ""),
                albumName = json.optString("albumName", ""),
                interval = json.optString("interval", ""),
                img = json.optString("img", ""),
                source = json.optString("source", ""),
                pluginId = json.optString("pluginId", ""),
                providerId = json.optString("providerId", ""),
                resourceId = json.optString("resourceId", ""),
                kind = json.optString("kind", "track"),
                scope = json.optString("scope", ""),
                connectionId = json.optString("connectionId", ""),
                data = json.optString("data", ""),
            )
        )
    }

    private fun parse(json: JSONObject): ImportedTrack {
        val source = json.opt("source")?.toString().orEmpty()
        val songmid = json.opt("songmid")?.toString().orEmpty()
        val ref = json.optJSONObject("pluginResource")
        return ImportedTrack(
            songmid = songmid,
            name = json.optString("name", ""),
            singer = json.optString("singer", ""),
            albumName = json.optString("albumName", ""),
            interval = json.optString("interval", "00:00"),
            img = json.optString("img", ""),
            source = source,
            pluginId = ref?.optString("pluginId", "").orEmpty(),
            providerId = ref?.optString("providerId", "").takeUnless { it.isNullOrBlank() } ?: source,
            resourceId = ref?.optString("id", "").takeUnless { it.isNullOrBlank() } ?: songmid,
            kind = ref?.optString("kind", "track")?.takeIf { it.isNotBlank() } ?: "track",
            scope = ref?.optString("scope", "").orEmpty(),
            connectionId = ref?.optString("connectionId", "").orEmpty(),
            data = ref?.optJSONObject("data")?.toString().orEmpty(),
            raw = json.toString(),
            )
    }

    private fun parseInterval(value: String): Long {
        val parts = value.split(':')
        if (parts.isEmpty() || parts.any { it.toLongOrNull() == null }) return 0L
        return parts.fold(0L) { acc, part -> acc * 60 + (part.toLongOrNull() ?: 0L) } * 1000L
    }

    private fun evpBytesToKey(
        password: ByteArray,
        salt: ByteArray,
        keyLength: Int,
        ivLength: Int,
    ): Pair<ByteArray, ByteArray> {
        val digest = MessageDigest.getInstance("MD5")
        val output = ByteArrayOutputStream()
        var block = ByteArray(0)
        while (output.size() < keyLength + ivLength) {
            digest.reset()
            digest.update(block)
            digest.update(password)
            digest.update(salt)
            block = digest.digest()
            output.write(block)
        }
        val bytes = output.toByteArray()
        return bytes.copyOfRange(0, keyLength) to bytes.copyOfRange(keyLength, keyLength + ivLength)
    }
}
