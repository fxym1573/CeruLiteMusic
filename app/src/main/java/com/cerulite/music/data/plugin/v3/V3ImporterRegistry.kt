package com.cerulite.music.data.plugin.v3

import org.json.JSONArray
import org.json.JSONObject

object V3ImporterRegistry {
    data class ImportPage(
        val name: String = "",
        val items: List<V3Track> = emptyList(),
        val nextCursor: String? = null,
        val totalEstimate: Int? = null,
        val raw: JSONObject = JSONObject(),
    )

    data class ImportResult(
        val name: String,
        val tracks: List<V3Track>,
    )

    suspend fun getPage(
        pluginId: String,
        importerId: String,
        value: String,
        cursor: String? = null,
        limit: Int = 100,
        providerId: String = "",
    ): ImportPage {
        val sandbox = V3SandboxManager.get(pluginId)
            ?: throw IllegalStateException("插件 $pluginId 尚未激活")
        if (importerId !in V3RuntimeState.importers(pluginId)) {
            throw IllegalStateException("导入器未注册：$pluginId/$importerId")
        }
        val request = JSONObject().apply {
            put("value", value)
            put("limit", limit.coerceIn(1, 500))
            if (!cursor.isNullOrBlank()) put("cursor", cursor)
        }
        val args = JSONArray()
            .put(request)
            .put(V3ProviderRegistry.operation("playlist.import"))
            .toString()
        val response = sandbox.callImporter(importerId, "getTracks", args)
        val root = runCatching { JSONObject(response) }.getOrElse {
            throw IllegalStateException("导入器返回格式不正确：$response")
        }
        val error = root.optJSONObject("error")
        if (error != null && error.optString("message").isNotBlank()) {
            throw IllegalStateException(error.optString("message"))
        }
        val tracks = (root.optJSONArray("items") ?: JSONArray())
            .let { array -> (0 until array.length()).mapNotNull { array.optJSONObject(it) } }
            .mapNotNull { V3Track.fromJson(it, providerId) }
        val next = root.opt("nextCursor")
        return ImportPage(
            name = root.optString("name", ""),
            items = tracks,
            nextCursor = when (next) {
                null, JSONObject.NULL -> null
                else -> next.toString().takeIf { it.isNotBlank() }
            },
            totalEstimate = root.opt("totalEstimate")?.toString()?.toIntOrNull(),
            raw = root,
        )
    }

    suspend fun collect(
        pluginId: String,
        importerId: String,
        value: String,
        providerId: String = "",
        maxPages: Int = 1000,
    ): ImportResult {
        var cursor: String? = null
        val seen = LinkedHashSet<String>()
        val tracks = mutableListOf<V3Track>()
        var playlistName = ""
        var pageIndex = 0
        while (pageIndex < maxPages) {
            val page = getPage(pluginId, importerId, value, cursor, 100, providerId)
            if (pageIndex == 0) playlistName = page.name
            page.items.forEach { track ->
                val key = listOf(track.ref.pluginId, track.ref.providerId, track.ref.kind, track.ref.id).joinToString("::")
                if (seen.add(key)) tracks += track
            }
            cursor = page.nextCursor
            if (cursor.isNullOrBlank()) break
            pageIndex++
        }
        return ImportResult(name = playlistName, tracks = tracks.toList())
    }
}
