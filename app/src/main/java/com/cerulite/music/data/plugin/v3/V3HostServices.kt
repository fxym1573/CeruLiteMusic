package com.cerulite.music.data.plugin.v3

import android.content.Context
import android.util.Base64
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "V3HostServices"
private const val MAX_RESPONSE_BYTES = 16 * 1024 * 1024

object V3ConfigStore {
    private val configs = ConcurrentHashMap<String, MutableMap<String, String>>()

    fun initialize(pluginId: String, descriptor: PluginDescriptor) {
        configs.getOrPut(pluginId) { descriptor.configDefaults.toMutableMap() }
    }

    fun get(pluginId: String): JSONObject = JSONObject(configs[pluginId] ?: emptyMap<String, String>())

    fun set(pluginId: String, patch: JSONObject): JSONObject {
        val current = configs.getOrPut(pluginId) { mutableMapOf() }
        patch.keys().forEach { key ->
            val value = patch.opt(key)
            if (value == null || value == JSONObject.NULL) {
                current.remove(key)
            } else {
                current[key] = value.toString()
            }
        }
        return JSONObject(current)
    }
}

object V3PermissionManager {
    private val declared = ConcurrentHashMap<String, Set<String>>()
    private val grants = ConcurrentHashMap<String, MutableSet<String>>()

    fun initialize(pluginId: String, descriptor: PluginDescriptor) {
        declared[pluginId] = descriptor.permissions.map { it.key }.toSet()
        grants.getOrPut(pluginId) { mutableSetOf() }
    }

    fun query(pluginId: String, key: String): String =
        if (grants[pluginId]?.contains(key) == true) "granted" else "prompt"

    fun request(pluginId: String, key: String): String {
        if (declared[pluginId]?.contains(key) != true) return "denied"
        grants.getOrPut(pluginId) { mutableSetOf() }.add(key)
        return "granted"
    }

    fun revoke(pluginId: String, key: String) {
        grants[pluginId]?.remove(key)
    }
}

object V3PluginStorage {
    /** 用户点「稍后更新」后记录的版本，低于/等于该版本不再弹更新窗。 */
    const val IGNORED_UPDATE_VERSION_KEY = "ignoredUpdateVersion"

    private val keyPattern = Regex("^[A-Za-z0-9_.:-]{1,128}$")

    private fun prefs(context: Context, pluginId: String) =
        context.getSharedPreferences("v3_plugin_storage_${pluginId.hashCode()}", Context.MODE_PRIVATE)

    fun get(context: Context, pluginId: String, key: String): String? {
        if (!keyPattern.matches(key)) return null
        return prefs(context, pluginId).getString(key, null)
    }

    fun set(context: Context, pluginId: String, key: String, value: String): Boolean {
        if (!keyPattern.matches(key)) return false
        prefs(context, pluginId).edit().putString(key, value).apply()
        return true
    }

    fun remove(context: Context, pluginId: String, key: String): Boolean {
        if (!keyPattern.matches(key)) return false
        prefs(context, pluginId).edit().remove(key).apply()
        return true
    }
}

object V3HttpClient {
    suspend fun request(context: Context, pluginId: String, params: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val urlText = params.optString("url", "").ifBlank { throw IllegalArgumentException("HTTP 请求缺少 url") }
        val url = URL(urlText)
        if (url.protocol !in setOf("http", "https")) {
            throw IllegalArgumentException("不支持的 HTTP 协议：${url.protocol}")
        }
        if (isPrivateHost(url.host)) {
            throw IllegalArgumentException("插件不允许访问内网地址：${url.host}")
        }

        val method = params.optString("method", "GET").ifBlank { "GET" }.uppercase()
        val timeoutMs = params.optLong("timeoutMs", 20_000L).coerceIn(1_000L, 60_000L).toInt()
        var connection: HttpURLConnection? = null
        try {
            connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = method
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            connection.instanceFollowRedirects = true
            connection.useCaches = false
            connection.setRequestProperty("User-Agent", params.optString("userAgent", "CeruMusic-V3/${com.cerulite.music.BuildConfig.VERSION_NAME}"))

            params.optJSONObject("headers")?.let { headers ->
                val iterator = headers.keys()
                while (iterator.hasNext()) {
                    val name = iterator.next()
                    val value = headers.opt(name)?.toString() ?: continue
                    connection.setRequestProperty(name, value)
                }
            }

            val body = params.optString("body", "")
            if (body.isNotEmpty() && method !in setOf("GET", "HEAD")) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }

            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val rawBytes = stream?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_RESPONSE_BYTES) break
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: ByteArray(0)
            // 二进制响应回传为 base64，供 JS 侧还原 ArrayBuffer：
            // - responseEncoding=base64：旧约定（酷我 newlyric.lrc zlib 压缩体等）
            // - responseType=arraybuffer：v9.1.6 插件的 Apple Music / QQ 音乐 Range 请求，
            //   插件严格要求 body instanceof ArrayBuffer，UTF-8 解码会破坏字节数据。
            val binaryMode = params.optString("responseEncoding", "").equals("base64", ignoreCase = true) ||
                params.optString("responseType", "").equals("arraybuffer", ignoreCase = true)
            val bodyText = if (binaryMode) {
                Base64.encodeToString(rawBytes, Base64.NO_WRAP)
            } else {
                String(rawBytes, Charsets.UTF_8)
            }
            val headers = JSONObject()
            connection.headerFields.forEach { (name, values) ->
                if (!name.isNullOrBlank() && values.isNotEmpty()) {
                    headers.put(name, if (values.size == 1) values.first() else values.joinToString(","))
                }
            }

            val parsedBody = try {
                val trimmed = bodyText.trim()
                if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
                    JSONTokener(trimmed).nextValue()
                } else {
                    bodyText
                }
            } catch (_: Exception) {
                AppLogger.verbose(context.applicationContext, TAG, "HTTP 响应不是 JSON：${url.host}")
                bodyText
            }
            JSONObject().apply {
                put("status", status)
                put("headers", headers)
                put("body", parsedBody)
                put("url", connection.url?.toString() ?: urlText)
                // 告知 JS 侧 body 是字节的 base64，需还原为 ArrayBuffer。
                // 对 responseType=arraybuffer 的请求，插件严格要求 body instanceof ArrayBuffer。
                if (binaryMode) put("bodyEncoding", "base64")
            }
        } finally {
            connection?.disconnect()
        }
    }

    private fun isPrivateHost(host: String): Boolean {
        if (host.equals("localhost", ignoreCase = true)) return true
        val parts = host.split('.')
        if (parts.size == 4 && parts.all { it.toIntOrNull() != null }) {
            val a = parts[0].toInt()
            val b = parts[1].toInt()
            if (a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b in 16..31)) return true
        }
        return try {
            val address = InetAddress.getByName(host)
            address.isAnyLocalAddress || address.isLoopbackAddress || address.isSiteLocalAddress
        } catch (_: Exception) {
            false
        }
    }
}
