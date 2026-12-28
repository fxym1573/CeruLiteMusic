package com.cerulite.music.data.plugin.v3

import android.content.Context
import com.cerulite.music.data.JsPluginRepository
import com.cerulite.music.data.mv.MvChannel
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "V3RpcDispatcher"

interface V3RpcCallback {
    fun callback(callId: String, resultJson: String?, errorJson: String?)
}

data class V3PlaylistImportRequest(
    val pluginId: String,
    val importerId: String,
    val title: String,
    val initialValue: String,
)

data class V3PluginUpdateRequest(
    val pluginId: String,
    val version: String,
    val url: String,
    val notes: String,
)

object V3RuntimeState {
    private val providerIds = ConcurrentHashMap<String, MutableSet<String>>()
    private val actionIds = ConcurrentHashMap<String, MutableSet<String>>()
    private val importerIds = ConcurrentHashMap<String, MutableSet<String>>()
    private val transformIds = ConcurrentHashMap<String, MutableSet<String>>()
    /** 已注册通用 MV 能力的插件及其线路（key -> label/lineName）。 */
    private val mvChannels = ConcurrentHashMap<String, List<MvChannel>>()
    /** 汽水 CENC：播放地址 -> 16 字节 cek（32 位 hex），由沙箱 HTTP 响应层截获。 */
    private val cencKeys = ConcurrentHashMap<String, String>()

    fun cacheCencKey(url: String, cek: String) {
        val trimmed = cek.trim().lowercase()
        if (url.isBlank() || !trimmed.matches(Regex("^[a-f0-9]{32}$"))) return
        if (cencKeys.size >= 64) cencKeys.clear()
        cencKeys[url] = trimmed
        AppLogger.info("V3RpcDispatcher", "汽水 CENC 密钥已缓存 url=${url.take(80)}")
    }

    fun cencKeyFor(url: String): String? = cencKeys[url]?.takeIf { it.isNotBlank() }

    /** 进程内去重：与电脑端 seenUpdates 一致，重启 APP 后清空，同一版本可再次提示。 */
    private val seenPluginUpdates = ConcurrentHashMap<String, Boolean>()

    fun tryMarkPluginUpdateSeen(pluginId: String, version: String): Boolean =
        seenPluginUpdates.putIfAbsent("$pluginId|$version", true) == null
    private val _playlistImportRequests = MutableSharedFlow<V3PlaylistImportRequest>(extraBufferCapacity = 8)
    val playlistImportRequests: SharedFlow<V3PlaylistImportRequest> = _playlistImportRequests
    private val _pluginUpdateRequests = MutableSharedFlow<V3PluginUpdateRequest>(replay = 1, extraBufferCapacity = 8)
    val pluginUpdateRequests: SharedFlow<V3PluginUpdateRequest> = _pluginUpdateRequests

    fun registerProvider(pluginId: String, providerId: String, methods: List<String>) {
        providerIds.getOrPut(pluginId) { mutableSetOf() }.add(providerId)
    }

    fun registerAction(pluginId: String, actionId: String) {
        actionIds.getOrPut(pluginId) { mutableSetOf() }.add(actionId)
    }

    fun registerImporter(pluginId: String, importerId: String) {
        importerIds.getOrPut(pluginId) { mutableSetOf() }.add(importerId)
    }

    fun registerTransform(pluginId: String, transformId: String) {
        transformIds.getOrPut(pluginId) { mutableSetOf() }.add(transformId)
    }

    fun registerMv(pluginId: String, channels: List<MvChannel>) {
        mvChannels[pluginId] = channels
    }

    fun mvChannels(pluginId: String): List<MvChannel> = mvChannels[pluginId].orEmpty()

    fun mvPlugins(): Set<String> = mvChannels.keys.toSet()

    fun transforms(pluginId: String): Set<String> = transformIds[pluginId]?.toSet() ?: emptySet()

    fun providers(pluginId: String): Set<String> = providerIds[pluginId]?.toSet() ?: emptySet()

    fun actions(pluginId: String): Set<String> = actionIds[pluginId]?.toSet() ?: emptySet()

    fun importers(pluginId: String): Set<String> = importerIds[pluginId]?.toSet() ?: emptySet()

    fun emitPlaylistImportRequest(request: V3PlaylistImportRequest) {
        _playlistImportRequests.tryEmit(request)
    }

    fun emitPluginUpdateRequest(request: V3PluginUpdateRequest) {
        _pluginUpdateRequests.tryEmit(request)
    }

    fun clear(pluginId: String) {
        providerIds.remove(pluginId)
        actionIds.remove(pluginId)
        importerIds.remove(pluginId)
        transformIds.remove(pluginId)
        mvChannels.remove(pluginId)
    }
}

class V3RpcDispatcher(
    private val context: Context,
    private val callback: V3RpcCallback,
    private val pluginId: String,
    private val descriptor: PluginDescriptor,
) {
    suspend fun handle(callId: String, namespace: String, method: String, paramsJson: String) {
        try {
            val params = runCatching { JSONObject(paramsJson) }.getOrDefault(JSONObject())
            val result = dispatch(namespace, method, params)
            callback.callback(callId, result.toString(), null)
        } catch (e: Exception) {
            val error = JSONObject()
                .put("code", "HOST_RPC_ERROR")
                .put("message", e.message ?: "宿主调用失败")
            callback.callback(callId, null, error.toString())
        }
    }

    private suspend fun dispatch(namespace: String, method: String, params: JSONObject): Any =
        when ("$namespace.$method") {
            "config.get" -> V3ConfigStore.get(pluginId)
            "config.set" -> V3ConfigStore.set(pluginId, params.optJSONObject("patch") ?: JSONObject())

            "permissions.query" -> permissionResult(
                V3PermissionManager.query(pluginId, params.optString("key", "network"))
            )
            "permissions.request" -> permissionResult(
                V3PermissionManager.request(pluginId, params.optString("key", "network"))
            )
            "http.authorize" -> {
                val key = params.optString("permissionKey", "network")
                val status = V3PermissionManager.query(pluginId, key)
                permissionResult(if (status == "granted") status else V3PermissionManager.request(pluginId, key))
            }
            "http.request" -> V3HttpClient.request(context.applicationContext, pluginId, params)

            "storage.get" -> JSONObject().apply {
                put(
                    "value",
                    V3PluginStorage.get(context.applicationContext, pluginId, params.optString("key", "")),
                )
            }
            "storage.set" -> JSONObject().apply {
                val ok = V3PluginStorage.set(
                    context.applicationContext,
                    pluginId,
                    params.optString("key", ""),
                    params.optString("value", ""),
                )
                put("ok", ok)
            }
            "storage.remove" -> JSONObject().apply {
                put(
                    "ok",
                    V3PluginStorage.remove(context.applicationContext, pluginId, params.optString("key", "")),
                )
            }

            "log.debug", "log.info", "log.warn", "log.error" -> {
                AppLogger.debug(context.applicationContext, TAG, params.optString("message", ""))
                JSONObject().put("ok", true)
            }
            "plugin.version.report" -> {
                val version = params.optString("version", "")
                JsPluginRepository.onRuntimeVersionReported(context.applicationContext, pluginId, version)
                JSONObject().put("ok", true)
            }
            "ui.toast" -> {
                AppLogger.debug(context.applicationContext, TAG, "插件提示：${params.optString("message", "")}")
                JSONObject().put("ok", true)
            }
            "ui.pluginUpdate.request" -> {
                val version = params.optString("version", "")
                val url = params.optString("url", "")
                val notes = params.optString("notes", "")
                if (version.isBlank() || url.isBlank()) {
                    JSONObject().put("ok", false).put("accepted", false)
                        .put("message", "更新请求缺少版本或下载地址")
                } else {
                    val safeUrl = runCatching { java.net.URL(url) }.getOrNull()
                        ?.takeIf { it.protocol in setOf("http", "https") }
                    if (safeUrl == null) {
                        JSONObject().put("ok", false).put("accepted", false)
                            .put("message", "更新地址不是有效的 http/https URL")
                    } else {
                        if (!V3RuntimeState.tryMarkPluginUpdateSeen(pluginId, version)) {
                            JSONObject().put("ok", true).put("accepted", false).put("queued", false)
                        } else {
                            V3RuntimeState.emitPluginUpdateRequest(
                                V3PluginUpdateRequest(
                                    pluginId = pluginId,
                                    version = version,
                                    url = url,
                                    notes = notes,
                                )
                            )
                            AppLogger.debug(
                                context.applicationContext,
                                TAG,
                                "插件 ${descriptor.name} 请求更新到 v$version",
                            )
                            JSONObject().put("ok", true).put("accepted", true).put("queued", true)
                        }
                    }
                }
            }
            "ui.playlistImport.open" -> {
                val requestedId = params.optString("importerId", "").ifBlank {
                    V3RuntimeState.importers(pluginId).firstOrNull().orEmpty()
                }
                val targetId = requestedId.ifBlank {
                    descriptor.importers.firstOrNull()?.id.orEmpty()
                }
                if (targetId.isBlank()) throw IllegalArgumentException("插件未声明可导入的歌单平台")
                V3RuntimeState.emitPlaylistImportRequest(
                    V3PlaylistImportRequest(
                        pluginId = pluginId,
                        importerId = targetId,
                        title = params.optString("title", "").ifBlank { descriptor.name },
                        initialValue = params.optString("initialValue", ""),
                    ),
                )
                JSONObject().put("ok", true).put("accepted", true).put("queued", false)
            }

            "providers.register" -> {
                val providerId = params.optString("providerId", "")
                val methods = params.optJSONArray("methods")?.let { array ->
                    (0 until array.length()).mapNotNull { array.optString(it).takeIf { value -> value.isNotBlank() } }
                }.orEmpty()
                if (providerId.isBlank()) throw IllegalArgumentException("providerId 不能为空")
                V3RuntimeState.registerProvider(pluginId, providerId, methods)
                AppLogger.debug(context.applicationContext, TAG, "插件 ${descriptor.name} 注册 provider=$providerId methods=$methods")
                JSONObject().put("ok", true)
            }
            "actions.register" -> {
                val actionId = params.optString("id", "")
                if (actionId.isBlank()) throw IllegalArgumentException("actionId 不能为空")
                V3RuntimeState.registerAction(pluginId, actionId)
                JSONObject().put("ok", true)
            }
            "lyricConverters.register" -> JSONObject().put("ok", true)
            "streams.registerTransform" -> {
                val transformId = params.optString("id", "")
                if (transformId.isNotBlank()) {
                    V3RuntimeState.registerTransform(pluginId, transformId)
                    AppLogger.debug(
                        context.applicationContext,
                        TAG,
                        "插件 ${descriptor.name} 注册流变换 $transformId",
                    )
                }
                JSONObject().put("ok", true)
            }
            "streams.cacheCencKey" -> {
                V3RuntimeState.cacheCencKey(params.optString("url", ""), params.optString("cek", ""))
                JSONObject().put("ok", true)
            }
            "server.serve", "server.close" -> {
                // 本机服务由沙箱实例管理；此处返回状态，实际的 handler 注册在 JS 侧。
                val sandbox = V3SandboxManager.get(pluginId)
                val url = if (method == "serve") sandbox?.startLocalServer().orEmpty() else run {
                    sandbox?.stopLocalServer()
                    ""
                }
                JSONObject().put("ok", true).put("url", url)
            }
            "playlistImporters.register" -> {
                val importerId = params.optString("id", "")
                if (importerId.isBlank()) throw IllegalArgumentException("importerId 不能为空")
                V3RuntimeState.registerImporter(pluginId, importerId)
                AppLogger.debug(context.applicationContext, TAG, "插件 ${descriptor.name} 注册 importer=$importerId")
                JSONObject().put("ok", true)
            }
            "mv.register" -> {
                val array = params.optJSONArray("channels") ?: JSONArray()
                val channels = (0 until array.length()).mapNotNull { index ->
                    val obj = array.optJSONObject(index) ?: return@mapNotNull null
                    val key = obj.optString("key", "").trim()
                    if (key.isBlank()) return@mapNotNull null
                    val label = obj.optString("label", "").ifBlank { key }
                    MvChannel(
                        key = key,
                        label = label,
                        lineName = obj.optString("lineName", "").ifBlank { label },
                        pluginId = pluginId,
                        hasHot = obj.optBoolean("hot", false),
                    )
                }
                V3RuntimeState.registerMv(pluginId, channels)
                AppLogger.debug(
                    context.applicationContext, TAG,
                    "插件 ${descriptor.name} 注册 MV 能力 lines=${channels.map { it.key }}",
                )
                JSONObject().put("ok", true)
            }

            else -> throw IllegalArgumentException("宿主暂不支持 RPC：$namespace.$method")
        }

    private fun permissionResult(status: String): JSONObject = JSONObject().put("status", status)
}
