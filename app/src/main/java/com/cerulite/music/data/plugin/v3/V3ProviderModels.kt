package com.cerulite.music.data.plugin.v3

import org.json.JSONArray
import org.json.JSONObject

data class V3ResourceRef(
    val pluginId: String = "",
    val providerId: String,
    val kind: String = "track",
    val id: String,
    val scope: String = "",
    val connectionId: String = "",
    val data: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        if (pluginId.isNotBlank()) put("pluginId", pluginId)
        put("providerId", providerId)
        put("kind", kind)
        put("id", id)
        if (scope.isNotBlank()) put("scope", scope)
        if (connectionId.isNotBlank()) put("connectionId", connectionId)
        if (data.isNotBlank()) put("data", JSONObject(data))
    }

    companion object {
        fun fromJson(value: Any?, fallbackProviderId: String): V3ResourceRef {
            val json = when (value) {
                is JSONObject -> value
                is String -> runCatching { JSONObject(value) }.getOrDefault(JSONObject())
                else -> JSONObject()
            }
            return V3ResourceRef(
                pluginId = json.optString("pluginId", "").orEmpty(),
                providerId = json.optString("providerId", "").ifBlank { fallbackProviderId },
                kind = json.optString("kind", "track").ifBlank { "track" },
                id = json.optString("id", "").orEmpty(),
                scope = json.optString("scope", "").orEmpty(),
                connectionId = json.optString("connectionId", "").orEmpty(),
                data = json.optJSONObject("data")?.toString().orEmpty(),
            )
        }
    }
}

data class V3Track(
    val ref: V3ResourceRef,
    val title: String,
    val subtitle: String = "",
    val playable: Boolean = true,
    val capabilities: List<String> = emptyList(),
    val artworkUrl: String? = null,
    val qualities: List<String> = emptyList(),
    val qualitySizes: Map<String, Long> = emptyMap(),
    val qualitySizeLabels: Map<String, String> = emptyMap(),
    val qualityLabels: Map<String, String> = emptyMap(),
    val artists: List<String> = emptyList(),
    val albumTitle: String = "",
    val durationMs: Long = 0L,
    val raw: String = "{}",
) {
    companion object {
        fun fromJson(json: JSONObject, fallbackProviderId: String): V3Track? {
            val refValue = json.opt("ref")
            val ref = V3ResourceRef.fromJson(refValue, fallbackProviderId)
            if (ref.id.isBlank()) return null
            val metadata = json.optJSONObject("metadata") ?: JSONObject()
            return V3Track(
                ref = ref,
                title = json.optString("title", "").ifBlank { ref.id },
                subtitle = json.optString("subtitle", "").orEmpty(),
                playable = json.optBoolean("playable", true),
                capabilities = stringArray(json.optJSONArray("capabilities")),
                artworkUrl = metadata.optString("artworkUrl", "").takeIf { it.isNotBlank() },
                qualities = stringArray(metadata.optJSONArray("qualities")),
                qualitySizes = longMap(metadata.optJSONObject("qualitySizes")),
                qualitySizeLabels = stringMap(metadata.optJSONObject("qualitySizeLabels")),
                qualityLabels = stringMap(metadata.optJSONObject("qualityLabels")),
                artists = stringArray(metadata.optJSONArray("artists")),
                albumTitle = metadata.optJSONObject("album")?.optString("title", "").orEmpty(),
                durationMs = metadata.optLong("durationMs", 0L),
                raw = json.toString(),
            )
        }

        private fun stringArray(array: JSONArray?): List<String> {
            if (array == null) return emptyList()
            return (0 until array.length()).mapNotNull { array.optString(it).takeIf { value -> value.isNotBlank() } }
        }

        private fun stringMap(json: JSONObject?): Map<String, String> {
            if (json == null) return emptyMap()
            val result = linkedMapOf<String, String>()
            json.keys().forEach { key ->
                val value = json.optString(key, "").orEmpty()
                if (value.isNotBlank()) result[key] = value
            }
            return result
        }

        private fun longMap(json: JSONObject?): Map<String, Long> {
            if (json == null) return emptyMap()
            val result = linkedMapOf<String, Long>()
            json.keys().forEach { key ->
                val value = json.optLong(key, 0L)
                if (value > 0L) result[key] = value
            }
            return result
        }
    }
}

data class V3TrackPage(
    val items: List<V3Track> = emptyList(),
    val nextCursor: String? = null,
    val totalEstimate: Int? = null,
) {
    companion object {
        fun fromJson(value: Any?, fallbackProviderId: String): V3TrackPage {
            val json = value as? JSONObject ?: return V3TrackPage()
            val items = (json.optJSONArray("items") ?: JSONArray()).let { array ->
                (0 until array.length()).mapNotNull { array.optJSONObject(it) }
                    .mapNotNull { V3Track.fromJson(it, fallbackProviderId) }
            }
            val next = json.opt("nextCursor")
            val total = json.opt("totalEstimate")
            return V3TrackPage(
                items = items,
                nextCursor = when (next) {
                    null, JSONObject.NULL -> null
                    else -> next.toString().takeIf { it.isNotBlank() }
                },
                totalEstimate = total?.toString()?.toIntOrNull(),
            )
        }
    }
}

data class V3PlaybackFailure(
    val code: String = "UNKNOWN_ERROR",
    val message: String = "播放解析失败",
    val retryable: Boolean = false,
    val retryAfterMs: Long = 0L,
    val recoveryMode: String = "",
)

data class V3ResolvedMedia(
    val ok: Boolean,
    val url: String = "",
    val requestHeaders: Map<String, String> = emptyMap(),
    val expiresAt: Long = 0L,
    val stream: Boolean = false,
    // 加密音频（QMC v2 mflac）的解密密钥与格式。为空表示普通直链，宿主无需解密。
    // 仅当插件明确返回 decryptKey 时启用，对其它插件/音源完全透明。
    val decryptKey: String = "",
    val decryptFormat: String = "",
    // 插件从实际播放地址反推的真实档位；为空表示插件未提供，宿主回退到请求档位。
    val actualQuality: String = "",
    // 音频流总字节数（如汽水 qs.cenc 探测出的 contentLength），用于下载弹窗补查档位大小。
    val contentLength: Long = 0L,
    val failure: V3PlaybackFailure? = null,
    val raw: String = "{}",
) {
    companion object {
        fun fromJson(value: Any?): V3ResolvedMedia {
            val json = value as? JSONObject ?: return V3ResolvedMedia(
                ok = false,
                failure = V3PlaybackFailure(),
            )
            val ok = json.optBoolean("ok", false) && json.optString("url", "").isNotBlank()
            if (ok) {
                val headers = linkedMapOf<String, String>()
                json.optJSONObject("requestHeaders")?.let { headerJson ->
                    val iterator = headerJson.keys()
                    while (iterator.hasNext()) {
                        val key = iterator.next()
                        headers[key] = headerJson.opt(key)?.toString().orEmpty()
                    }
                }
                // 兼容新版 streams.transform 协议：加密密钥从 stream.info.ekey 提取，
                // 映射到宿主已有的 QMC 解密链路（decryptKey/decryptFormat）。
                val streamJson = json.optJSONObject("stream")
                val streamTransform = streamJson?.optString("transform", "").orEmpty()
                val decryptKey = json.optString("decryptKey", "")
                    .ifBlank { streamJson?.optJSONObject("info")?.optString("ekey", "").orEmpty() }
                val decryptFormat = json.optString("decryptFormat", "")
                    .ifBlank {
                        // 新版汽水使用 qs.cenc 流变换，contentType 是 audio/mp4 而非 "cenc"，
                        // 不能映射成 m4a 误入 QMC v2 分支。
                        if (streamTransform.equals("qs.cenc", ignoreCase = true)) "cenc"
                        else contentTypeToFormat(streamJson?.optString("contentType", "").orEmpty())
                    }
                return V3ResolvedMedia(
                    ok = true,
                    url = json.optString("url"),
                    requestHeaders = headers,
                    expiresAt = json.optLong("expiresAt", 0L),
                    stream = json.optBoolean("stream", false) || streamJson != null,
                    decryptKey = decryptKey,
                    decryptFormat = decryptFormat,
                    actualQuality = json.optString("actualQuality", ""),
                    contentLength = json.optLong("contentLength", 0L)
                        .takeIf { it > 0L }
                        ?: (streamJson?.optLong("contentLength", 0L) ?: 0L),
                    raw = json.toString(),
                )
            }
            val failureJson = json.optJSONObject("failure") ?: json
            return V3ResolvedMedia(
                ok = false,
                failure = V3PlaybackFailure(
                    code = failureJson.optString("code", "UNKNOWN_ERROR").ifBlank { "UNKNOWN_ERROR" },
                    message = failureJson.optString("message", "播放解析失败"),
                    retryable = failureJson.optBoolean("retryable", false),
                    retryAfterMs = failureJson.optLong("retryAfterMs", 0L),
                    recoveryMode = failureJson.optJSONObject("recovery")?.optString("mode", "").orEmpty(),
                ),
                raw = json.toString(),
            )
        }

        /** 把插件返回的 contentType 映射为宿主解密/播放识别的格式标记。 */
        private fun contentTypeToFormat(contentType: String): String = when {
            contentType.isBlank() -> ""
            contentType.contains("flac", ignoreCase = true) -> "flac"
            contentType.contains("mp4", ignoreCase = true) || contentType.contains("m4a", ignoreCase = true) -> "m4a"
            contentType.contains("mpeg", ignoreCase = true) || contentType.contains("mp3", ignoreCase = true) -> "mp3"
            contentType.contains("ogg", ignoreCase = true) -> "ogg"
            contentType.contains("wav", ignoreCase = true) -> "wav"
            else -> ""
        }
    }
}
