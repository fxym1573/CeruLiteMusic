package com.cerulite.music.data.plugin.v3

import com.cerulite.music.data.JsPlugin
import com.cerulite.music.data.Song
import com.cerulite.music.data.SongQuality
import com.cerulite.music.data.SongSource
import org.json.JSONObject

object V3SongMapper {
    fun map(plugin: JsPlugin, page: V3TrackPage): List<Song> =
        page.items.mapNotNull { map(plugin, it) }

    fun map(plugin: JsPlugin, track: V3Track): Song? {
        val providerId = track.ref.providerId.ifBlank { return null }
        if (track.ref.id.isBlank()) return null
        val ref = track.ref.copy(pluginId = plugin.id, providerId = providerId)
        val key = listOf(plugin.id, providerId, ref.id).joinToString("::")
        val legacy = legacyQualityInfo(track.ref.data)
        val sizeBytes = legacy.first + track.qualitySizes.filterValues { it > 0L }
        val sizeLabels = legacy.second + track.qualitySizeLabels.filterValues { it.isNotBlank() }
        val qualityLabels = track.qualityLabels.filterValues { it.isNotBlank() }
        val qualityValues = (track.qualities + qualityLabels.keys + sizeLabels.keys + sizeBytes.keys).distinct()
        return Song(
            id = -stableHash(key),
            title = track.title,
            artist = track.subtitle.ifBlank {
                track.artists.joinToString("、").ifBlank { "网络音源" }
            },
            album = track.albumTitle.ifBlank { plugin.name },
            albumId = 0L,
            durationMs = track.durationMs,
            uri = "ceru-v3://" + token(plugin.id) + "/" + token(providerId) + "/" + token(ref.id),
            filePath = "",
            dateAdded = System.currentTimeMillis(),
            coverUrl = track.artworkUrl,
            sourceType = SongSource.PLUGIN,
            pluginId = plugin.id,
            providerId = providerId,
            resourceRef = ref.toJson().toString(),
            quality = "",
            availableQualities = qualityValues.map { value ->
                SongQuality(
                    value = value,
                    sizeBytes = sizeBytes[value] ?: 0L,
                    sizeLabel = sizeLabels[value].orEmpty(),
                    label = qualityLabels[value].orEmpty(),
                )
            },
        )
    }

    private fun legacyQualityInfo(data: String): Pair<Map<String, Long>, Map<String, String>> {
        if (data.isBlank()) return emptyMap<String, Long>() to emptyMap()
        val root = runCatching { JSONObject(data) }.getOrNull() ?: return emptyMap<String, Long>() to emptyMap()
        val song = root.optJSONObject("song") ?: root
        val details = song.optJSONObject("_types") ?: JSONObject()
        val types = song.optJSONArray("types")
        val sizeBytes = linkedMapOf<String, Long>()
        val sizeLabels = linkedMapOf<String, String>()

        val values = mutableListOf<Pair<String, JSONObject?>>()
        if (types != null) {
            for (index in 0 until types.length()) {
                val value = when (val entry = types.opt(index)) {
                    is String -> entry to null
                    is JSONObject -> entry.optString("type", "")
                        .ifBlank { entry.optString("value", "") } to entry
                    else -> "" to null
                }
                if (value.first.isNotBlank()) values += value
            }
        } else {
            details.keys().forEach { key -> values += key to null }
        }

        values.forEach { (type, entry) ->
            val detail = details.optJSONObject(type) ?: JSONObject()
            val label = cleanText(entry?.optString("size", "")) ?: cleanText(detail.optString("size", ""))
            val bytes = firstPositiveLong(entry, listOf("sizeBytes", "size_bytes", "fileSize", "filesize"))
                .takeIf { it > 0L }
                ?: firstPositiveLong(detail, listOf("sizeBytes", "size_bytes", "fileSize", "filesize"))
            if (label != null) sizeLabels[type] = label
            if (bytes > 0L) sizeBytes[type] = bytes
        }
        return sizeBytes to sizeLabels
    }

    private fun cleanText(value: String?): String? = value
        ?.trim()
        ?.takeIf { it.isNotBlank() && it != "null" }

    private fun firstPositiveLong(json: JSONObject?, keys: List<String>): Long {
        if (json == null) return 0L
        keys.forEach { key ->
            val value = json.opt(key) ?: return@forEach
            val number = when (value) {
                is Number -> value.toLong()
                is String -> value.toLongOrNull() ?: 0L
                else -> 0L
            }
            if (number > 0L) return number
        }
        return 0L
    }

    private fun token(value: String): String =
        value.replace(Regex("[^A-Za-z0-9_.-]"), "_")

    private fun stableHash(value: String): Long {
        var hash = 5351L
        value.forEach { hash = hash * 31 + it.code }
        return kotlin.math.abs(hash % 999_999_999L) + 1
    }
}
