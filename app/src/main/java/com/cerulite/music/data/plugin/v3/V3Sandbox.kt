package com.cerulite.music.data.plugin.v3

import android.content.Context
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

private const val TAG = "V3Sandbox"
private const val BRIDGE = "CeruV3Bridge"
// tracks.resolve（Apple Music）内部多个 CDN 请求累计可达 60s，RPC 总超时需留足余量。
private const val TIMEOUT_MS = 75_000L

// 本机 HTTP 服务单次响应的上限。插件的 server handler 会把 ReadableStream 全部读进
// arrayBuffer 再 btoa 回传；如果不限制 Range，整首无损曲目可达 80MB+，base64/JSON
// 字符串会直接把进程堆打爆（实测 JSONObject 解析 114MB 字符串触发 OOM）。
// 播放器会自动按 Content-Range 继续请求下一段，所以这里裁成 512KB 分块是安全的。
// 单块放大到 4MB：512KB 时块间隔（跨 WebView 往返 + wasm 解码）常达数秒，
// 超过该块音频本身的播放时长（约 1.5s），导致播放器 buffer 抽干、进度回退、声音断续。
// 4MB 音频约可播 11s，足以扛住偶发的解码停顿；base64 约 5.6MB 字符，配合下方 8MB JSON 上限安全。
private const val MAX_SERVER_RANGE_BYTES = 4 * 1024 * 1024
private const val MAX_SERVER_RESPONSE_JSON_CHARS = 8 * 1024 * 1024

// 插件源码内嵌了大体积 base64 资源（wasm 等，合计约 1.49MB 字符）。
// 若原样注入 evaluateJavascript，WebView 主线程解析这 200 万字符脚本需要数十秒，直接触发 ANR。
// 宿主在 V3ArtifactReader.read() 阶段已从完整 code 解析出 resources 并保存到 sandbox.resources，
// JS 侧 ctx.wasm.instantiate() 通过 __bridge.wasmResource() 按需取用，故注入前可安全清空这些 value。
// 仅剥离 resources 内 "value":"<超长 base64>"（>=1000 字符且字符集为 base64），不影响插件逻辑。
private val LARGE_RESOURCE_VALUE = Regex("\"value\"\\s*:\\s*\"[A-Za-z0-9+/=]{1000,}\"")

class V3Sandbox(private val appContext: Context) : V3RpcCallback {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val providerCallbacks = ConcurrentHashMap<String, CompletableDeferred<String>>()
    // 桥接耗时定位：记录每次 provider 调用发起时刻，回调到达时算出 JS 侧真实执行耗时。
    private val providerCallStart = ConcurrentHashMap<String, Long>()
    private val actionCallbacks = ConcurrentHashMap<String, CompletableDeferred<String>>()
    private val importerCallbacks = ConcurrentHashMap<String, CompletableDeferred<String>>()
    private val mvCallbacks = ConcurrentHashMap<String, CompletableDeferred<String>>()
    private val serverCallbacks = ConcurrentHashMap<String, CompletableDeferred<String>>()
    private var localServer: V3LocalServer? = null
    private var webView: WebView? = null
    private var dispatcher: V3RpcDispatcher? = null
    private var activation: CompletableDeferred<Unit>? = null
    private var currentActivationId: String? = null
    private var pluginId: String? = null
    private var resources: Map<String, V3ResourceDescriptor> = emptyMap()
    private var destroyed = false
    private val rangeLimitLogCount = AtomicInteger()

    suspend fun activate(descriptor: PluginDescriptor, code: String) {
        check(!destroyed) { "V3Sandbox 已销毁" }
        pluginId = descriptor.id
        resources = descriptor.resources
        V3RuntimeState.clear(descriptor.id)
        V3ConfigStore.initialize(descriptor.id, descriptor)
        V3PermissionManager.initialize(descriptor.id, descriptor)

        val activationId = "activate_" + UUID.randomUUID().toString().replace("-", "")
        val deferred = CompletableDeferred<Unit>()
        activation = deferred
        currentActivationId = activationId

        // buildScript 含大字符串的正则替换/拼接，显式放 IO 线程，主线程只做 WebView 注入。
        val t0 = System.currentTimeMillis()
        val script = withContext(Dispatchers.IO) { buildScript(descriptor, code, activationId) }
        AppLogger.debug(appContext, "V3Timing", "  ├ buildScript(正则剥离 base64+拼接) +${System.currentTimeMillis() - t0}ms len=${script.length}")
        withContext(Dispatchers.Main) {
            val tW = System.currentTimeMillis()
            val bridge = JsBridge()
            val web = WebView(appContext.applicationContext).apply {
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                @Suppress("DEPRECATION")
                settings.databaseEnabled = false
                settings.domStorageEnabled = false
                addJavascriptInterface(bridge, BRIDGE)
                loadUrl("about:blank")
            }
            webView = web
            dispatcher = V3RpcDispatcher(appContext, this@V3Sandbox, descriptor.id, descriptor)
            AppLogger.debug(appContext, "V3Timing", "  ├ WebView 创建 +${System.currentTimeMillis() - tW}ms")
            val tE = System.currentTimeMillis()
            web.evaluateJavascript(script, null)
            AppLogger.debug(appContext, "V3Timing", "  └ evaluateJavascript 注入返回 +${System.currentTimeMillis() - tE}ms")
        }

        withTimeout(TIMEOUT_MS) { deferred.await() }
        AppLogger.debug(appContext, TAG, "插件 ${descriptor.name} activate 完成")
    }

    suspend fun callProvider(providerId: String, path: String, argsJson: String = "[]"): String {
        val bridgeStart = System.currentTimeMillis()
        val currentWebView = webView ?: throw IllegalStateException("V3Sandbox 未启动")
        val callId = "provider_" + UUID.randomUUID().toString().replace("-", "")
        val deferred = CompletableDeferred<String>()
        providerCallbacks[callId] = deferred
        providerCallStart[callId] = bridgeStart
        val script = "window.__ceruCallProvider(" +
            q(callId) + ", " + q(providerId) + ", " + q(path) + ", " + q(argsJson) + ")"
        val evalStart = System.currentTimeMillis()
        withContext(Dispatchers.Main) {
            currentWebView.evaluateJavascript(script, null)
        }
        val evalCost = System.currentTimeMillis() - evalStart
        val response = try {
            withTimeout(TIMEOUT_MS) { deferred.await() }
        } finally {
            providerCallbacks.remove(callId)
            providerCallStart.remove(callId)
        }
        AppLogger.debug(
            appContext, "V3BridgeTiming",
            "callProvider path=$path provider=$providerId " +
                "evalMain=${evalCost}ms roundTrip=${System.currentTimeMillis() - bridgeStart}ms " +
                "respLen=${response.length}",
        )
        return response
    }

    suspend fun callAction(actionId: String, argsJson: String = "[]"): String {
        val currentWebView = webView ?: throw IllegalStateException("V3Sandbox 未启动")
        val callId = "action_" + UUID.randomUUID().toString().replace("-", "")
        val deferred = CompletableDeferred<String>()
        actionCallbacks[callId] = deferred
        val script = "window.__ceruCallAction(" +
            q(callId) + ", " + q(actionId) + ", " + q(argsJson) + ")"
        withContext(Dispatchers.Main) {
            currentWebView.evaluateJavascript(script, null)
        }
        return try {
            withTimeout(TIMEOUT_MS) { deferred.await() }
        } finally {
            actionCallbacks.remove(callId)
        }
    }

    suspend fun callImporter(importerId: String, path: String, argsJson: String = "[]"): String {
        val currentWebView = webView ?: throw IllegalStateException("V3Sandbox 未启动")
        val callId = "importer_" + UUID.randomUUID().toString().replace("-", "")
        val deferred = CompletableDeferred<String>()
        importerCallbacks[callId] = deferred
        val script = "window.__ceruCallImporter(" +
            q(callId) + ", " + q(importerId) + ", " + q(path) + ", " + q(argsJson) + ")"
        withContext(Dispatchers.Main) {
            currentWebView.evaluateJavascript(script, null)
        }
        return try {
            withTimeout(TIMEOUT_MS) { deferred.await() }
        } finally {
            importerCallbacks.remove(callId)
        }
    }

    /** 调用插件通过 ctx.mv.register 注册的通用 MV 数据方法。 */
    suspend fun callMv(method: String, argsJson: String = "[]"): String {
        val currentWebView = webView ?: throw IllegalStateException("V3Sandbox 未启动")
        val callId = "mv_" + UUID.randomUUID().toString().replace("-", "")
        val deferred = CompletableDeferred<String>()
        mvCallbacks[callId] = deferred
        val script = "window.__ceruCallMv(" +
            q(callId) + ", " + q(method) + ", " + q(argsJson) + ")"
        withContext(Dispatchers.Main) {
            currentWebView.evaluateJavascript(script, null)
        }
        return try {
            withTimeout(TIMEOUT_MS) { deferred.await() }
        } finally {
            mvCallbacks.remove(callId)
        }
    }

    /** 由 RPC server.serve 调用，启动本机 HTTP 服务并把 URL 返回给插件。 */
    fun startLocalServer(): String {
        localServer?.let { return it.url }
        val server = V3LocalServer(appContext) { request ->
            dispatchServerRequest(request)
        }
        val url = server.start()
        localServer = server
        AppLogger.debug(appContext, TAG, "本机服务已启动 url=$url")
        return url
    }

    fun stopLocalServer() {
        localServer?.close()
        localServer = null
    }

    /**
     * 插件 handler 会把整个 Response 读进数组再 base64 回传，不能让它一次性返回整首歌。
     * 播放器按 Content-Range 续请求，所以把 GET 的 Range 裁成固定分块即可。
     */
    private fun cappedRequestHeaders(request: V3ServerRequest): Map<String, String> {
        if (!request.method.equals("GET", ignoreCase = true)) return request.headers
        val rangeEntry = request.headers.entries.firstOrNull { it.key.equals("range", ignoreCase = true) }
        val original = rangeEntry?.value
        if (original.isNullOrBlank()) {
            return request.headers + ("Range" to "bytes=0-${MAX_SERVER_RANGE_BYTES - 1}")
        }
        val trimmed = original.trim()
        // bytes=-N（末尾 N 字节）在不知道文件总长时保持原样；N 过大时才收缩。
        val suffix = Regex("""^bytes=-(\d+)$""", RegexOption.IGNORE_CASE).find(trimmed)
        if (suffix != null) {
            val length = suffix.groupValues[1].toLongOrNull() ?: return request.headers
            if (length <= MAX_SERVER_RANGE_BYTES) return request.headers
            return request.headers.toMutableMap().also {
                it[rangeEntry.key] = "bytes=-$MAX_SERVER_RANGE_BYTES"
            }
        }
        val range = Regex("""^bytes=(\d+)-(\d*)$""", RegexOption.IGNORE_CASE).find(trimmed)
            ?: return request.headers
        val start = range.groupValues[1].toLongOrNull() ?: return request.headers
        val endText = range.groupValues[2]
        val end = if (endText.isBlank()) Long.MAX_VALUE else endText.toLongOrNull() ?: return request.headers
        if (end < start) return request.headers
        val last = start + MAX_SERVER_RANGE_BYTES - 1
        if (end <= last) return request.headers
        return request.headers.toMutableMap().also {
            it[rangeEntry.key] = "bytes=$start-$last"
        }
    }

    /** 诊断：从响应体头部解析 WAV data chunk size（字节）。 */
    private fun wavDataSize(body: ByteArray): Long {
        if (body.size < 44) return -1
        fun u32(off: Int) = (
            (body[off].toLong() and 0xFF) or
                ((body[off + 1].toLong() and 0xFF) shl 8) or
                ((body[off + 2].toLong() and 0xFF) shl 16) or
                ((body[off + 3].toLong() and 0xFF) shl 24)
            )
        if (body[0] != 'R'.code.toByte() || body[1] != 'I'.code.toByte() ||
            body[2] != 'F'.code.toByte() || body[3] != 'F'.code.toByte()
        ) return -1
        return u32(40)
    }

    /** 把 HTTP 请求交给 WebView 内的 JS handler，并同步等待其 Response。 */
    private fun dispatchServerRequest(request: V3ServerRequest): V3ServerResponse {
        val web = webView ?: return V3ServerResponse(500, emptyMap(), ByteArray(0))
        val callId = "server_" + UUID.randomUUID().toString().replace("-", "")
        val deferred = CompletableDeferred<String>()
        serverCallbacks[callId] = deferred
        val cappedHeaders = cappedRequestHeaders(request)
        val originalRange = request.headers.entries.firstOrNull { it.key.equals("range", true) }?.value
        val cappedRange = cappedHeaders.entries.firstOrNull { it.key.equals("range", true) }?.value
        if (originalRange != cappedRange && rangeLimitLogCount.getAndIncrement() < 5) {
            AppLogger.debug(
                appContext,
                TAG,
                "本机服务 Range 限流：${request.method} ${request.path} $originalRange → $cappedRange",
            )
        }
        val headersJson = JSONObject()
        cappedHeaders.forEach { (k, v) -> headersJson.put(k, v) }
        val reqJson = JSONObject()
            .put("method", request.method)
            .put("path", request.path)
            .put("query", request.query)
            .put("headers", headersJson)
            .toString()
        val script = "window.__ceruServerRequest(" + q(callId) + ", " + q(reqJson) + ")"
        try {
            runCatching {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (!destroyed) web.evaluateJavascript(script, null)
                }
            }
            val resultJson = runBlocking {
                kotlinx.coroutines.withTimeout(TIMEOUT_MS) { deferred.await() }
            }
            if (resultJson.isBlank()) {
                AppLogger.debug(appContext, TAG, "本机服务 handler 返回空响应：${request.path}")
                return V3ServerResponse(500, emptyMap(), ByteArray(0))
            }
            if (resultJson.length > MAX_SERVER_RESPONSE_JSON_CHARS) {
                AppLogger.error(
                    appContext,
                    TAG,
                    "本机服务响应过大，已拒绝：${request.method} ${request.path} chars=${resultJson.length} " +
                        "head=${resultJson.take(160)}",
                )
                return V3ServerResponse(500, emptyMap(), ByteArray(0))
            }
            val result = JSONObject(resultJson)
            val status = result.optInt("status", 200)
            val bodyBase64 = result.optString("body", "")
            val body = if (bodyBase64.isEmpty()) ByteArray(0) else
                Base64.decode(bodyBase64, Base64.DEFAULT)
            val headers = linkedMapOf<String, String>()
            result.optJSONObject("headers")?.let { h ->
                h.keys().forEach { key -> headers[key] = h.opt(key)?.toString().orEmpty() }
            }
            AppLogger.debug(
                appContext, TAG,
                "本机服务响应：${request.method} ${request.path} status=$status bodyBytes=${body.size} " +
                    "origRange=${request.headers.entries.firstOrNull { it.key.equals("range", true) }?.value} " +
                    "CR=${headers.entries.firstOrNull { it.key.equals("content-range", true) }?.value} " +
                    "wavDataSize=${wavDataSize(body)}",
            )
            return V3ServerResponse(status, headers, body)
        } catch (e: Exception) {
            AppLogger.warn(appContext, TAG, "server request 失败: ${e.message}")
            return V3ServerResponse(500, emptyMap(), ByteArray(0))
        } finally {
            serverCallbacks.remove(callId)
        }
    }

    override fun callback(callId: String, resultJson: String?, errorJson: String?) {
        if (destroyed) return
        val result = resultJson?.let { q(it) } ?: "null"
        val error = errorJson?.let { q(it) } ?: "null"
        val script = "window.__ceruInvokeCallback(" + q(callId) + ", " + result + ", " + error + ")"
        scope.launch {
            withContext(Dispatchers.Main) {
                if (!destroyed) webView?.evaluateJavascript(script, null)
            }
        }
    }

    suspend fun destroy() {
        if (destroyed) return
        destroyed = true
        pluginId?.let { V3RuntimeState.clear(it) }
        resources = emptyMap()
        stopLocalServer()
        scope.cancel()
        withContext(Dispatchers.Main) {
            webView?.stopLoading()
            webView?.destroy()
            webView = null
        }
    }

    private fun completeActivation(callId: String, paramsJson: String?) {
        if (callId != currentActivationId) return
        val deferred = activation ?: return
        val params = runCatching { JSONObject(paramsJson.orEmpty()) }.getOrDefault(JSONObject())
        if (params.optBoolean("ok", false)) {
            deferred.complete(Unit)
        } else {
            deferred.completeExceptionally(
                IllegalStateException(params.optString("error", "插件 activate 失败")),
            )
        }
    }

    private fun buildScript(descriptor: PluginDescriptor, code: String, activationId: String): String {
        // 关键：源码里的 exports.resources 含约 1.49MB base64（wasm）。宿主已从完整 code
        // 解析出 resources 并保存到 sandbox.resources，JS 侧经 __bridge.wasmResource() 按需读取。
        // 注入前清空这些超长 value，脚本从 ~203 万字符降到 ~54 万，避免 WebView 主线程注入时 ANR。
        val injectionCode = LARGE_RESOURCE_VALUE.replace(code) { "\"value\":\"\"" }
            // v9.1.6 的 ALAC 解码器把 librempeg.wasm 的 module 缓存在 Ia 里，后续每首都用
            // new WebAssembly.Instance(Ia, a) 复用同一实例。电脑端每次都是全新实例没问题，
            // 但 Android WebView 的 token 代理会让复用命中同一份内存，_initialize() 被反复
            // 调用、堆状态被重置，从第二首起 wasm 抛 unreachable。改为每次都走异步
            // instantiate 拿全新实例（Module 编译只做一次，见 ctx.wasm.instantiate）。
            // 注意：目标串以 else 块的 '}' 结尾，替换串必须补一个 ';' 收尾，否则会与
            // 后面的 't=o.exports' 粘成 'o=b.instancet=o.exports'，o 未赋值导致崩溃。
            .replace(
                "if(Ia)o=new WebAssembly.Instance(Ia,a);else{const b=await e.wasm.instantiate(\"librempeg.wasm\",a);Ia=b.module,o=b.instance}",
                "const b=await e.wasm.instantiate(\"librempeg.wasm\",a);o=b.instance;",
            )
        val pluginJson = JSONObject()
            .put("id", descriptor.id)
            .put("name", descriptor.name)
            .put("version", descriptor.version)
            .put("manifest", runCatching { JSONObject(descriptor.rawManifest) }.getOrDefault(JSONObject()))
            .toString()
        return TEMPLATE
            .replace("__BRIDGE__", BRIDGE)
            .replace("__ACTIVATION_ID_VALUE__", q(activationId))
            .replace("__PLUGIN_JSON_VALUE__", q(pluginJson))
            .replace("__CODE__", injectionCode)
    }

    private fun q(value: String): String = JSONObject.quote(value)

    private inner class JsBridge {
        @JavascriptInterface
        fun invoke(callId: String?, namespace: String?, method: String?, params: String?) {
            if (callId.isNullOrBlank() || namespace.isNullOrBlank() || method.isNullOrBlank()) return
            if (namespace == "host" && method == "activationComplete") {
                completeActivation(callId, params)
                return
            }
            val activeDispatcher = dispatcher ?: return
            scope.launch {
                try {
                    activeDispatcher.handle(callId, namespace, method, params.orEmpty())
                } catch (e: Exception) {
                    AppLogger.error(appContext, TAG, "RPC 处理失败：$namespace.$method", e)
                }
            }
        }

        @JavascriptInterface
        fun providerResult(callId: String?, resultJson: String?, errorJson: String?) {
            if (callId.isNullOrBlank()) return
            val deferred = providerCallbacks[callId] ?: return
            val start = providerCallStart[callId]
            if (start != null) {
                AppLogger.debug(
                    appContext, "V3BridgeTiming",
                    "providerResult callId=${callId.take(18)} jsExec=${System.currentTimeMillis() - start}ms err=${!errorJson.isNullOrBlank()}",
                )
            }
            if (!errorJson.isNullOrBlank()) {
                deferred.completeExceptionally(IllegalStateException(errorJson))
            } else {
                deferred.complete(resultJson.orEmpty())
            }
        }

        @JavascriptInterface
        fun actionResult(callId: String?, resultJson: String?, errorJson: String?) {
            if (callId.isNullOrBlank()) return
            val deferred = actionCallbacks[callId] ?: return
            if (!errorJson.isNullOrBlank()) {
                deferred.completeExceptionally(IllegalStateException(errorJson))
            } else {
                deferred.complete(resultJson.orEmpty())
            }
        }

        @JavascriptInterface
        fun importerResult(callId: String?, resultJson: String?, errorJson: String?) {
            if (callId.isNullOrBlank()) return
            val deferred = importerCallbacks[callId] ?: return
            if (!errorJson.isNullOrBlank()) {
                deferred.completeExceptionally(IllegalStateException(errorJson))
            } else {
                deferred.complete(resultJson.orEmpty())
            }
        }

        @JavascriptInterface
        fun mvResult(callId: String?, resultJson: String?, errorJson: String?) {
            if (callId.isNullOrBlank()) return
            val deferred = mvCallbacks[callId] ?: return
            if (!errorJson.isNullOrBlank()) {
                deferred.completeExceptionally(IllegalStateException(errorJson))
            } else {
                deferred.complete(resultJson.orEmpty())
            }
        }

        @JavascriptInterface
        fun serverResponse(callId: String?, resultJson: String?) {
            if (callId.isNullOrBlank()) return
            val deferred = serverCallbacks[callId] ?: return
            deferred.complete(resultJson.orEmpty())
        }

        /** 按需读取插件资源，避免把大体积 wasm base64 注入 activate 脚本。 */
        @JavascriptInterface
        fun wasmResource(resourceId: String?): String? {
            if (resourceId.isNullOrBlank()) return null
            val resource = resources[resourceId] ?: return null
            return if (resource.type.equals("base64", ignoreCase = true)) resource.value else null
        }

        /** 本机服务 handler 抛错时由 JS 主动上报，避免 500 只剩空 body。 */
        @JavascriptInterface
        fun serverError(callId: String?, message: String?) {
            if (callId.isNullOrBlank()) return
            AppLogger.warn(appContext, TAG, "本机服务请求失败 callId=$callId message=${message.orEmpty()}")
        }

        @JavascriptInterface
        fun cryptoAes(
            algorithm: String?,
            keyBase64: String?,
            ivBase64: String?,
            inputBase64: String?,
            encrypt: Boolean,
        ): String {
            val name = algorithm.orEmpty().lowercase()
            val transformation = when {
                name.contains("ecb") -> "AES/ECB/PKCS5Padding"
                name.contains("ctr") -> "AES/CTR/NoPadding"
                else -> "AES/CBC/PKCS5Padding"
            }
            val key = SecretKeySpec(Base64.decode(keyBase64.orEmpty(), Base64.DEFAULT), "AES")
            val input = Base64.decode(inputBase64.orEmpty(), Base64.DEFAULT)
            val cipher = Cipher.getInstance(transformation)
            val mode = if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE
            if (transformation.contains("/ECB/")) {
                cipher.init(mode, key)
            } else {
                cipher.init(mode, key, IvParameterSpec(Base64.decode(ivBase64.orEmpty(), Base64.DEFAULT)))
            }
            return Base64.encodeToString(cipher.doFinal(input), Base64.NO_WRAP)
        }

        @JavascriptInterface
        fun cryptoRsaPublic(pem: String?, inputBase64: String?): String {
            val keyText = pem.orEmpty()
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replace(Regex("\\s"), "")
            val key = KeyFactory.getInstance("RSA")
                .generatePublic(X509EncodedKeySpec(Base64.decode(keyText, Base64.DEFAULT)))
            var cipher: Cipher? = null
            for (transformation in arrayOf("RSA/ECB/NoPadding", "RSA/None/NoPadding")) {
                try {
                    cipher = Cipher.getInstance(transformation)
                    break
                } catch (_: Exception) {
                }
            }
            val activeCipher = cipher ?: throw IllegalStateException("设备不支持 RSA_NO_PADDING")
            activeCipher.init(Cipher.ENCRYPT_MODE, key)
            return Base64.encodeToString(
                activeCipher.doFinal(Base64.decode(inputBase64.orEmpty(), Base64.DEFAULT)),
                Base64.NO_WRAP,
            )
        }

        @JavascriptInterface
        fun zlibInflate(inputBase64: String?): String {
            val input = Base64.decode(inputBase64.orEmpty(), Base64.DEFAULT)
            val inflater = java.util.zip.Inflater()
            try {
                inflater.setInput(input)
                val chunks = ArrayList<ByteArray>()
                var totalSize = 0
                val buffer = ByteArray(8192)
                while (!inflater.finished()) {
                    val count = inflater.inflate(buffer)
                    if (count == 0 && inflater.needsInput()) break
                    if (count > 0) {
                        chunks.add(buffer.copyOf(count))
                        totalSize += count
                    }
                }
                val output = ByteArray(totalSize)
                var offset = 0
                for (chunk in chunks) {
                    System.arraycopy(chunk, 0, output, offset, chunk.size)
                    offset += chunk.size
                }
                return Base64.encodeToString(output, Base64.NO_WRAP)
            } catch (e: Exception) {
                throw IllegalStateException("zlib inflate 失败: ${e.message}")
            } finally {
                inflater.end()
            }
        }

        @JavascriptInterface
        fun zlibDeflate(inputBase64: String?, level: Int = -1): String {
            val input = Base64.decode(inputBase64.orEmpty(), Base64.DEFAULT)
            val deflater = java.util.zip.Deflater(level.takeIf { it >= 0 } ?: java.util.zip.Deflater.DEFAULT_COMPRESSION)
            try {
                deflater.setInput(input)
                deflater.finish()
                val chunks = ArrayList<ByteArray>()
                val buffer = ByteArray(8192)
                while (!deflater.finished()) {
                    val count = deflater.deflate(buffer)
                    if (count > 0) chunks.add(buffer.copyOf(count))
                }
                val totalSize = chunks.sumOf { it.size }
                val output = ByteArray(totalSize)
                var offset = 0
                for (chunk in chunks) {
                    System.arraycopy(chunk, 0, output, offset, chunk.size)
                    offset += chunk.size
                }
                return Base64.encodeToString(output, Base64.NO_WRAP)
            } catch (e: Exception) {
                throw IllegalStateException("zlib deflate 失败: ${e.message}")
            } finally {
                deflater.end()
            }
        }
    }

    private companion object {
        val TEMPLATE = """
(function () {
  var __bridge = __BRIDGE__;

  // 部分 WebView 的 crypto 对象缺少 randomUUID（v9.1.6 用它生成音频流 ID）。
  // 用 getRandomValues 兜底实现符合 RFC4122 v4 的 UUID。
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID !== 'function') {
    try {
      crypto.randomUUID = function () {
        var b = new Uint8Array(16);
        if (crypto.getRandomValues) crypto.getRandomValues(b);
        else for (var i = 0; i < 16; i++) b[i] = Math.floor(Math.random() * 256);
        b[6] = (b[6] & 0x0f) | 0x40;
        b[8] = (b[8] & 0x3f) | 0x80;
        var h = [];
        for (var j = 0; j < 16; j++) h.push(('0' + b[j].toString(16)).slice(-2));
        return h.slice(0, 4).join('') + '-' + h.slice(4, 6).join('') + '-' +
          h.slice(6, 8).join('') + '-' + h.slice(8, 10).join('') + '-' + h.slice(10, 16).join('');
      };
    } catch (e) {}
  }
  if (typeof globalThis !== 'undefined' && !globalThis.crypto) {
    globalThis.crypto = { getRandomValues: function (a) {
      for (var i = 0; i < a.length; i++) a[i] = Math.floor(Math.random() * 256);
      return a;
    } };
    if (typeof globalThis.crypto.randomUUID !== 'function') {
      globalThis.crypto.randomUUID = function () {
        var b = new Uint8Array(16); globalThis.crypto.getRandomValues(b);
        b[6] = (b[6] & 0x0f) | 0x40; b[8] = (b[8] & 0x3f) | 0x80;
        var h = []; for (var j = 0; j < 16; j++) h.push(('0' + b[j].toString(16)).slice(-2));
        return h.slice(0,4).join('')+'-'+h.slice(4,6).join('')+'-'+h.slice(6,8).join('')+'-'+h.slice(8,10).join('')+'-'+h.slice(10,16).join('');
      };
    }
  }

  // WebView 主线程禁止对 >4KB 的 WebAssembly.Module 执行同步 new WebAssembly.Instance()。
  // v9.1.6 对 temari.wasm 和 librempeg.wasm 都先取 module、再同步构造；宿主改为异步
  // instantiate 后返回 module token，这里把 new WebAssembly.Instance(token) 重定向到已建实例。
  var __wasmInstances = Object.create(null);
  var __wasmTokenSeq = 0;
  try {
    var __RealWebAssemblyInstance = WebAssembly.Instance;
    function __CeruWebAssemblyInstance(moduleLike) {
      if (moduleLike && moduleLike.__ceruWasmToken) {
        var inst = __wasmInstances[moduleLike.__ceruWasmToken];
        if (inst) return inst;
        throw new Error('wasm 实例尚未就绪：' + moduleLike.__ceruWasmToken);
      }
      return new __RealWebAssemblyInstance(moduleLike, arguments[1]);
    }
    __CeruWebAssemblyInstance.prototype = __RealWebAssemblyInstance.prototype;
    WebAssembly.Instance = __CeruWebAssemblyInstance;
  } catch (e) {}

  var __activationId = __ACTIVATION_ID_VALUE__;
  var __plugin = JSON.parse(__PLUGIN_JSON_VALUE__);
  var __seq = 0;
  var __pending = Object.create(null);
  var __providerImpls = Object.create(null);
  var __actionImpls = Object.create(null);
  var __importerImpls = Object.create(null);
  var __mvImpl = null;
  var __effects = [];
  var __lifecycleHandlers = Object.create(null);

  function clean(value) {
    var seen = new WeakSet();
    var source = value == null ? {} : value;
    return JSON.parse(JSON.stringify(source, function (key, val) {
      if (key === 'signal' || key === 'abortSignal') return undefined;
      if (typeof val === 'function') return undefined;
      if (typeof val === 'object' && val !== null) {
        if (seen.has(val)) return undefined;
        seen.add(val);
      }
      return val;
    }));
  }

  function rpc(namespace, method, params) {
    var callId = 'rpc_' + (++__seq);
    return new Promise(function (resolve, reject) {
      __pending[callId] = { resolve: resolve, reject: reject };
      try {
        __bridge.invoke(callId, namespace, method, JSON.stringify(clean(params || {})));
      } catch (error) {
        delete __pending[callId];
        reject(error);
      }
    });
  }

  window.__ceruInvokeCallback = function (callId, resultJson, errorJson) {
    var entry = __pending[callId];
    if (!entry) return;
    delete __pending[callId];
    if (errorJson) {
      var message = errorJson;
      try { message = JSON.parse(errorJson).message || errorJson; } catch (e) {}
      entry.reject(new Error(message));
      return;
    }
    var value = null;
    if (resultJson != null) {
      try { value = JSON.parse(resultJson); } catch (e) { value = resultJson; }
    }
    entry.resolve(value);
  };

  window.__ceruCallProvider = function (callId, providerId, path, argsJson) {
    try {
      var parts = String(path || '').split('.');
      var target = __providerImpls[providerId];
      for (var i = 0; i < parts.length; i++) {
        if (!target) throw new Error('provider 未注册：' + providerId);
        target = target[parts[i]];
      }
      if (typeof target !== 'function') throw new Error('provider 方法不存在：' + path);
      var args = JSON.parse(argsJson || '[]');
      for (var index = 0; index < args.length; index++) {
        var arg = args[index];
        if (arg && typeof arg === 'object' && (arg.id || arg.deadlineAt || arg.userIntent)) {
          if (!arg.signal) arg.signal = new AbortController().signal;
          if (!arg.signal.throwIfAborted && AbortSignal.prototype.throwIfAborted) {
            arg.signal.throwIfAborted = AbortSignal.prototype.throwIfAborted;
          }
        }
      }
      Promise.resolve(target.apply(target, args)).then(function (result) {
        var text = null;
        try { text = JSON.stringify(result === undefined ? null : result); } catch (e) { text = 'null'; }
        __bridge.providerResult(callId, text, null);
      }, function (error) {
        __bridge.providerResult(callId, null, String((error && error.stack) || error));
      });
    } catch (error) {
      __bridge.providerResult(callId, null, String((error && error.stack) || error));
    }
  };

  window.__ceruCallImporter = function (callId, importerId, path, argsJson) {
    try {
      var parts = String(path || '').split('.');
      var target = __importerImpls[importerId];
      for (var i = 0; i < parts.length; i++) {
        if (!target) throw new Error('导入器未注册：' + importerId);
        target = target[parts[i]];
      }
      if (typeof target !== 'function') throw new Error('导入器方法不存在：' + path);
      var args = JSON.parse(argsJson || '[]');
      for (var index = 0; index < args.length; index++) {
        var arg = args[index];
        if (arg && typeof arg === 'object' && (arg.id || arg.deadlineAt || arg.userIntent)) {
          if (!arg.signal) arg.signal = new AbortController().signal;
          if (!arg.signal.throwIfAborted && AbortSignal.prototype.throwIfAborted) {
            arg.signal.throwIfAborted = AbortSignal.prototype.throwIfAborted;
          }
        }
      }
      Promise.resolve(target.apply(target, args)).then(function (result) {
        var text = null;
        try { text = JSON.stringify(result === undefined ? null : result); } catch (e) { text = 'null'; }
        __bridge.importerResult(callId, text, null);
      }, function (error) {
        __bridge.importerResult(callId, null, String((error && error.stack) || error));
      });
    } catch (error) {
      __bridge.importerResult(callId, null, String((error && error.stack) || error));
    }
  };

  window.__ceruCallMv = function (callId, method, argsJson) {
    try {
      var impl = __mvImpl;
      if (!impl) throw new Error('插件未注册 MV 能力');
      var handler = impl[method];
      if (typeof handler !== 'function') throw new Error('MV 方法不存在：' + method);
      var args = JSON.parse(argsJson || '{}');
      Promise.resolve(handler.call(impl, args)).then(function (result) {
        var text = null;
        try { text = JSON.stringify(result === undefined ? null : result); } catch (e) { text = 'null'; }
        __bridge.mvResult(callId, text, null);
      }, function (error) {
        __bridge.mvResult(callId, null, String((error && error.stack) || error));
      });
    } catch (error) {
      __bridge.mvResult(callId, null, String((error && error.stack) || error));
    }
  };

  window.__ceruCallAction = function (callId, actionId, argsJson) {
    try {
      var handler = __actionImpls[actionId];
      if (typeof handler !== 'function') throw new Error('action 未注册：' + actionId);
      var args = JSON.parse(argsJson || '[]');
      for (var index = 0; index < args.length; index++) {
        var arg = args[index];
        if (arg && typeof arg === 'object' && (arg.id || arg.deadlineAt || arg.userIntent)) {
          if (!arg.signal) arg.signal = new AbortController().signal;
          if (!arg.signal.throwIfAborted && AbortSignal.prototype.throwIfAborted) {
            arg.signal.throwIfAborted = AbortSignal.prototype.throwIfAborted;
          }
        }
      }
      Promise.resolve(handler.apply(handler, args)).then(function (result) {
        var text = null;
        try { text = JSON.stringify(result === undefined ? null : result); } catch (e) { text = 'null'; }
        __bridge.actionResult(callId, text, null);
      }, function (error) {
        __bridge.actionResult(callId, null, String((error && error.stack) || error));
      });
    } catch (error) {
      __bridge.actionResult(callId, null, String((error && error.stack) || error));
    }
  };

  if (typeof AbortSignal !== 'undefined' && !AbortSignal.prototype.throwIfAborted) {
    AbortSignal.prototype.throwIfAborted = function () {
      if (this.aborted) throw new Error('操作已取消');
    };
  }
  if (typeof AbortController === 'undefined') {
    window.AbortController = function () {
      var listeners = [];
      var signal = {
        aborted: false,
        addEventListener: function (type, fn) { if (type === 'abort') listeners.push(fn); },
        removeEventListener: function (type, fn) {
          if (type === 'abort') listeners = listeners.filter(function (item) { return item !== fn; });
        },
        throwIfAborted: function () { if (this.aborted) throw new Error('操作已取消'); }
      };
      this.signal = signal;
      this.abort = function () {
        if (signal.aborted) return;
        signal.aborted = true;
        listeners.forEach(function (fn) { try { fn(); } catch (e) {} });
      };
    };
  }
  if (typeof TextEncoder === 'undefined') {
    window.TextEncoder = function () {
      this.encode = function (input) {
        var text = unescape(encodeURIComponent(String(input == null ? '' : input)));
        var bytes = new Uint8Array(text.length);
        for (var i = 0; i < text.length; i++) bytes[i] = text.charCodeAt(i);
        return bytes;
      };
    };
  }

  const module = { exports: {} };
  const exports = module.exports;
  const require = function () { return {}; };
  function noop() { return null; }
  function log(level) {
    try {
      var parts = Array.prototype.slice.call(arguments, 1).map(function (value) {
        if (value && typeof value === 'object') {
          try { return JSON.stringify(value); } catch (e) { return String(value); }
        }
        return String(value);
      });
      __bridge.invoke('log_' + level, 'log', level, JSON.stringify({ message: parts.join(' ') }));
    } catch (e) {}
  }
  const console = {
    debug: function () { log('debug', Array.from(arguments).join(' ')); },
    info: function () { log('info', Array.from(arguments).join(' ')); },
    log: function () { log('info', Array.from(arguments).join(' ')); },
    warn: function () { log('warn', Array.from(arguments).join(' ')); },
    error: function () { log('error', Array.from(arguments).join(' ')); }
  };

  function hasHeader(headers, name) {
    return Object.keys(headers || {}).some(function (key) { return key.toLowerCase() === name.toLowerCase(); });
  }

  function base64ToArrayBuffer(text) {
    if (typeof text !== 'string') return text;
    try {
      var bin = atob(text);
      var bytes = new Uint8Array(bin.length);
      for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i) & 255;
      return bytes.buffer;
    } catch (e) {
      return text;
    }
  }

  function resultOfHttp(result) {
    var body = result && result.body;
    // Kotlin 以 base64 回传二进制响应（responseType=arraybuffer / responseEncoding=base64），
    // 这里还原成 ArrayBuffer，满足插件的 body instanceof ArrayBuffer 校验。
    if (result && result.bodyEncoding === 'base64') {
      body = base64ToArrayBuffer(body);
    }
    // 汽水 CENC：music/encrypt/url 返回 {url, ekey(32位hex cek)}，
    // 插件会把它转成内部 qs.cenc 变换的 stream.info.id，宿主无法从 resolve 结果拿到 cek。
    // 这里在网络响应层截获原始 cek，按播放 URL 缓存供 DecryptingDataSource 流式解密。
    // 宿主对 JSON 响应会把 body 解析成对象而非字符串，两种形态都要兼容。
    try {
      var __enc = null;
      if (typeof body === 'string' && body.indexOf('ekey') >= 0) {
        __enc = JSON.parse(body);
      } else if (body && typeof body === 'object' && !(body instanceof ArrayBuffer)) {
        __enc = body;
      }
      if (__enc) {
        var __url = __enc.url || (__enc.data && __enc.data.url);
        var __cek = __enc.ekey || (__enc.data && __enc.data.ekey);
        if (typeof __url === 'string' && typeof __cek === 'string' && /^[a-f\d]{32}$/i.test(__cek.trim())) {
          var __cekHex = __cek.trim();
          rpc('streams', 'cacheCencKey', { url: __url, cek: __cekHex }).catch(noop);
          // 插件 resolve 会经 new URL() 规范化地址，缓存规范化形式以匹配后续解析结果。
          try {
            var __canonical = new URL(__url).href;
            if (__canonical !== __url) {
              rpc('streams', 'cacheCencKey', { url: __canonical, cek: __cekHex }).catch(noop);
            }
          } catch (e) {}
        }
      }
    } catch (e) {}
    return {
      status: result && result.status,
      headers: (result && result.headers) || {},
      data: body,
      body: body,
      url: result && result.url
    };
  }

  const ctx = {
    plugin: {
      id: __plugin.id,
      name: __plugin.name,
      version: __plugin.version,
      manifest: __plugin.manifest,
      reportVersion: function (version) { return rpc('plugin', 'version.report', { version: version }); }
    },
    host: { name: 'CeruMusicAndroid', version: '3.0.0' },
    lifecycleOnly: false,
    config: {
      get: function () { return rpc('config', 'get', {}); },
      set: function (patch) { return rpc('config', 'set', { patch: patch }); }
    },
    log: {
      debug: function () { return log.apply(null, ['debug'].concat(Array.prototype.slice.call(arguments))); },
      info: function () { return log.apply(null, ['info'].concat(Array.prototype.slice.call(arguments))); },
      warn: function () { return log.apply(null, ['warn'].concat(Array.prototype.slice.call(arguments))); },
      error: function () { return log.apply(null, ['error'].concat(Array.prototype.slice.call(arguments))); }
    },
    permissions: {
      query: function (request) { return rpc('permissions', 'query', request); },
      request: function (request) { return rpc('permissions', 'request', request); }
    },
    http: {
      request: function (request) { return rpc('http', 'request', request).then(resultOfHttp); },
      authorize: function (key, origin, operation) {
        return rpc('http', 'authorize', { permissionKey: key, origin: origin, operation: clean(operation || {}) });
      },
      create: function (options) {
        options = options || {};
        function authorize(key, origin, operation) {
          return rpc('http', 'authorize', { permissionKey: key, origin: origin, operation: clean(operation || {}) });
        }
        function request(address, input) {
          input = input || {};
          var url = new URL(String(address || ''), options.baseURL || undefined);
          Object.keys(input.query || {}).forEach(function (name) {
            var values = Array.isArray(input.query[name]) ? input.query[name] : [input.query[name]];
            url.searchParams.delete(name);
            values.forEach(function (value) { if (value != null) url.searchParams.append(name, String(value)); });
          });
          var headers = Object.assign({}, options.headers || {}, input.headers || {});
          var body = input.body;
          if (input.json !== undefined) {
            body = JSON.stringify(input.json);
            if (!hasHeader(headers, 'content-type')) headers['Content-Type'] = 'application/json';
          }
          if (input.form) {
            body = new URLSearchParams(Object.keys(input.form).map(function (key) {
              return [key, String(input.form[key] == null ? '' : input.form[key])];
            })).toString();
            if (!hasHeader(headers, 'content-type')) headers['Content-Type'] = 'application/x-www-form-urlencoded';
          }
          var permissionKey = input.permissionKey ||
            (typeof options.permissionKey === 'function' ? options.permissionKey(url.href) : options.permissionKey) ||
            'network';
          return authorize(permissionKey, url.origin, input.operation).then(function (auth) {
            if (auth && auth.status && auth.status !== 'granted') {
              throw new Error('网络权限未授予：' + auth.status);
            }
            return rpc('http', 'request', {
              permissionKey: permissionKey,
              url: url.href,
              method: (input.method || 'GET').toUpperCase(),
              headers: headers,
              body: body,
              timeoutMs: input.timeoutMs || options.timeoutMs,
              responseEncoding: input.responseEncoding,
              responseType: input.responseType,
              operation: clean(input.operation || {})
            });
          }).then(resultOfHttp);
        }
        return {
          request: request,
          authorize: authorize,
          get: function (address, input) {
            var options2 = Object.assign({}, input || {}, { method: 'GET' });
            return request(address, options2).then(function (response) { return response.data; });
          },
          post: function (address, input) {
            var options2 = Object.assign({}, input || {}, { method: 'POST' });
            return request(address, options2).then(function (response) { return response.data; });
          }
        };
      }
    },
    effects: {
      add: function (dispose) {
        if (typeof dispose === 'function') __effects.push(dispose);
        return function () {};
      }
    },
    lifecycle: {
      onAppReady: function (fn) { (__lifecycleHandlers.onAppReady || (__lifecycleHandlers.onAppReady = [])).push(fn); return function () {}; },
      onInstall: function (fn) { return function () {}; },
      onUninstall: function (fn) { return function () {}; },
      onEnable: function (fn) { return function () {}; },
      onDisable: function (fn) { return function () {}; },
      onUpdate: function (fn) { return function () {}; },
      onOnline: function (fn) { return function () {}; },
      onOffline: function (fn) { return function () {}; },
      onLocaleChange: function (fn) { return function () {}; },
      onBeforeQuit: function (fn) { return function () {}; },
      onWindowShow: function (fn) { return function () {}; },
      onWindowHide: function (fn) { return function () {}; },
      onWindowFocus: function (fn) { return function () {}; },
      onWindowBlur: function (fn) { return function () {}; },
      onSuspend: function (fn) { return function () {}; },
      onResume: function (fn) { return function () {}; },
      onLock: function (fn) { return function () {}; },
      onUnlock: function (fn) { return function () {}; },
      onThemeChange: function (fn) { return function () {}; },
      onConfigChange: function (fn) { return function () {}; },
      onPermissionChange: function (fn) { return function () {}; },
      onIdle: function (ms, fn) { return function () {}; }
    },
    providers: {
      register: function (providerId, implementation) {
        var id = String(providerId || '');
        if (!id) throw new Error('providerId 不能为空');
        __providerImpls[id] = implementation || {};
        var methods = [];
        var tracks = implementation && implementation.tracks ? Object.keys(implementation.tracks) : [];
        var playlists = implementation && implementation.playlists ? Object.keys(implementation.playlists) : [];
        var charts = implementation && implementation.charts ? Object.keys(implementation.charts) : [];
        var sharing = implementation && implementation.sharing ? Object.keys(implementation.sharing) : [];
        methods = methods.concat(
          tracks.map(function (name) { return 'tracks.' + name; }),
          playlists.map(function (name) { return 'playlists.' + name; }),
          charts.map(function (name) { return 'charts.' + name; }),
          sharing.map(function (name) { return 'sharing.' + name; })
        );
        rpc('providers', 'register', { providerId: id, methods: methods }).catch(noop);
        return function () { delete __providerImpls[id]; };
      }
    },
    actions: {
      register: function (actionId, handler) {
        var id = String(actionId || '');
        if (!id) throw new Error('actionId 不能为空');
        __actionImpls[id] = handler;
        rpc('actions', 'register', { id: id }).catch(noop);
        return function () { delete __actionImpls[id]; };
      },
      invoke: function (actionId, args) {
        var handler = __actionImpls[actionId];
        if (typeof handler !== 'function') return Promise.reject(new Error('action 未注册：' + actionId));
        return Promise.resolve(handler.apply(handler, args || []));
      }
    },
    lyricConverters: {
      register: function (id, implementation) {
        rpc('lyricConverters', 'register', { id: String(id || '') }).catch(noop);
        return function () {};
      }
    },
    playlistImporters: {
      register: function (id, implementation) {
        var importerId = String(id || '');
        if (!importerId) throw new Error('importerId 不能为空');
        __importerImpls[importerId] = implementation || {};
        rpc('playlistImporters', 'register', { id: importerId }).catch(noop);
        return function () { delete __importerImpls[importerId]; };
      }
    },
    mv: {
      register: function (implementation) {
        __mvImpl = implementation || {};
        var channels = [];
        if (Array.isArray(__mvImpl.channels)) {
          channels = __mvImpl.channels.map(function (c) {
            var key = String((c && c.key) || '');
            var label = String((c && c.label) || key);
            return {
              key: key,
              label: label,
              lineName: String((c && (c.lineName || c.label)) || label),
              hot: !!(c && c.hot)
            };
          }).filter(function (c) { return c.key.length > 0; });
        }
        rpc('mv', 'register', { channels: channels }).catch(noop);
        return function () { if (__mvImpl === implementation) __mvImpl = null; };
      }
    },
    ui: {
      toast: function (request) { return rpc('ui', 'toast', request); },
      pluginUpdate: { request: function (request) { return rpc('ui', 'pluginUpdate.request', request); } },
      playlistImport: { open: function (request) { return rpc('ui', 'playlistImport.open', request); } }
    },
    playback: {
      failure: function (failure) {
        return Promise.resolve(failure || { ok: false, code: 'UNKNOWN_ERROR' });
      }
    },
    storage: {
      get: function (key) { return rpc('storage', 'get', { key: String(key || '') }); },
      set: function (key, value) { return rpc('storage', 'set', { key: String(key || ''), value: value }); },
      remove: function (key) { return rpc('storage', 'remove', { key: String(key || '') }); }
    },
    capabilities: {
      has: function () { return false; },
      list: function () { return []; }
    }
  };

  ctx.sharing = { describe: function () { return Promise.resolve(null); } };
  ctx.services = new Proxy({}, { get: function () { return function () { return Promise.resolve(null); }; } });
  ctx.events = { on: function () { return function () {}; }, emit: function () {} };
  ctx.hooks = new Proxy({}, { get: function () { return function () { return function () {}; }; } });

  // 宿主能力补齐：effects 清理句柄、wasm 实例化、streams 流变换注册。
  // 兼容 v9.1.x 插件在 activate 阶段对这些 API 的依赖。
  var __effectDisposers = [];
  ctx.effects = {
    add: function (disposer) {
      if (typeof disposer === 'function') __effectDisposers.push(disposer);
      else if (disposer && typeof disposer.dispose === 'function') __effectDisposers.push(function () { disposer.dispose(); });
      return function () {};
    }
  };
  function __disposeEffects() {
    var fns = __effectDisposers.slice().reverse();
    __effectDisposers = [];
    for (var i = 0; i < fns.length; i++) { try { fns[i](); } catch (e) {} }
  }
  ctx.__disposeEffects = __disposeEffects;

  var __streamTransforms = {};
  ctx.streams = {
    registerTransform: function (id, config) {
      var key = String(id || '');
      if (!key) throw new Error('transform id 不能为空');
      __streamTransforms[key] = config || {};
      // 通知宿主登记的变换 id，供播放链路识别（不依赖变换在 JS 侧执行）。
      rpc('streams', 'registerTransform', { id: key, seekable: !!(config && config.seekable) }).catch(noop);
      return function () { delete __streamTransforms[key]; };
    },
    get: function (id) { return __streamTransforms[String(id || '')] || null; }
  };

  // 每次都从原始 bytes 异步实例化，拿到全新实例（全新线性内存 + 全新 wasi imports），
  // 等价电脑端每次 new WebAssembly.Instance。之前把实例缓存进 token 表复用，正是
  // librempeg 从第二首起 unreachable 的根因。
  // 注意：必须用 WebAssembly.instantiate(bytes, imports) 这一形式。这个 WebView 环境
  // 对 instantiate(Module, imports) 返回的结构与标准不同，会拿到 undefined instance
  // （"Cannot read properties of undefined (reading 'exports')"）。bytes 形式返回
  // {module, instance}，是此前唯一验证可用的路径。
  var __wasmBytes = Object.create(null);
  ctx.wasm = {
    instantiate: function (resourceId, imports) {
      return Promise.resolve().then(function () {
        // 按需从宿主取 base64，避免把 ~1.17MB 的 wasm 字符串塞进 activate 脚本。
        var base64 = null;
        try { base64 = __bridge.wasmResource && __bridge.wasmResource(resourceId); } catch (e) {}
        if (!base64) {
          var resources = (__plugin.resources || (__plugin.manifest && __plugin.manifest.resources) || {});
          var res = resources[resourceId];
          if (res && res.type === 'base64' && typeof res.value === 'string') base64 = res.value;
        }
        if (!base64) throw new Error('wasm 资源不存在：' + resourceId);
        var bytes = __wasmBytes[resourceId];
        if (!bytes) {
          var bin = atob(base64);
          bytes = new Uint8Array(bin.length);
          for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i) & 255;
          __wasmBytes[resourceId] = bytes;
        }
        return WebAssembly.instantiate(bytes, imports || {}).then(function (out) {
          var inst = out && out.instance;
          // librempeg 的调用方已被 patch 成每次取 b.instance，不用 module；这里不写
          // token 表，让旧实例在 decoder.close() 后能被 GC，避免每首歌堆积 ~878KB。
          if (resourceId === 'librempeg.wasm') return { module: null, instance: inst };
          // temari 仍缓存 module token：它只在 Up() 里 instantiate 一次，随后同步
          // new WebAssembly.Instance(token) 复用，保持原行为不变。
          var token = '__ceru_wasm_' + (++__wasmTokenSeq);
          __wasmInstances[token] = inst;
          return { module: { __ceruWasmToken: token }, instance: inst };
        });
      });
    }
  };

  // 本机 HTTP 服务：serve 让宿主监听本机端口，handler 处理请求并返回 Response。
  var __serverHandler = null;
  ctx.server = {
    serve: function (handler, options) {
      __serverHandler = typeof handler === 'function' ? handler : null;
      return rpc('server', 'serve', options || {}).then(function (result) {
        ctx.server.url = (result && result.url) || undefined;
        return {
          url: ctx.server.url,
          close: function () { ctx.server.url = undefined; __serverHandler = null; return rpc('server', 'close', {}); }
        };
      });
    },
    close: function () { ctx.server.url = undefined; __serverHandler = null; return rpc('server', 'close', {}); }
  };
  window.__ceruServerRequest = function (callId, requestJson) {
    var bridge = __bridge;
    var fail = function (e) {
      try {
        var message = e && (e.stack || e.message) ? (e.stack || e.message) : String(e);
        bridge.serverError && bridge.serverError(callId, message);
        bridge.serverResponse(callId, JSON.stringify({
          status: 500,
          headers: { 'X-Ceru-Error': '1' },
          body: ''
        }));
      } catch (x) {}
    };
    try {
      var req = JSON.parse(requestJson);
      var handler = __serverHandler;
      if (!handler) { fail('no handler'); return; }
      var url = (ctx.server.url || 'http://localhost/') + String(req.path || '').replace(/^\//, '') + (req.query ? ('?' + req.query) : '');
      var init = { method: req.method || 'GET', headers: req.headers || {} };
      var request = new Request(url, init);
      Promise.resolve(handler(request)).then(function (response) {
        if (!response || typeof response.arrayBuffer !== 'function') throw new Error('handler 未返回 Response');
        return response.arrayBuffer().then(function (buf) {
          var bytes = new Uint8Array(buf);
          var binary = '';
          var chunk = 0x8000;
          for (var i = 0; i < bytes.length; i += chunk) {
            binary += String.fromCharCode.apply(null, bytes.subarray(i, i + chunk));
          }
          var headers = {};
          if (response.headers && typeof response.headers.forEach === 'function') {
            response.headers.forEach(function (v, k) { headers[k] = v; });
          }
          bridge.serverResponse(callId, JSON.stringify({
            status: response.status || 200,
            headers: headers,
            body: btoa(binary)
          }));
        });
      }).catch(fail);
    } catch (e) { fail(e); }
  };

  function ceruHexByte(value) {
    return ('0' + (value & 255).toString(16)).slice(-2);
  }
  function ceruHex32(value) {
    value = value >>> 0;
    var text = value.toString(16);
    while (text.length < 8) text = '0' + text;
    return text;
  }
  function ceruHex32Le(value) {
    value = value >>> 0;
    return ceruHexByte(value) + ceruHexByte(value >>> 8) + ceruHexByte(value >>> 16) + ceruHexByte(value >>> 24);
  }
  function ceruBytes(value) {
    var bytes = [];
    if (typeof value === 'string') {
      var encoded = unescape(encodeURIComponent(value));
      for (var i = 0; i < encoded.length; i++) bytes.push(encoded.charCodeAt(i) & 255);
      return bytes;
    }
    if (value && typeof value.length === 'number') {
      for (var j = 0; j < value.length; j++) bytes.push(value[j] & 255);
    }
    return bytes;
  }
  function ceruRotl(value, shift) {
    value = value >>> 0;
    return ((value << shift) | (value >>> (32 - shift))) >>> 0;
  }
  function ceruSha1(bytes) {
    var data = bytes.slice();
    var length = bytes.length * 8;
    data.push(128);
    while (data.length % 64 !== 56) data.push(0);
    var high = Math.floor(length / 4294967296);
    var low = length >>> 0;
    data.push((high >>> 24) & 255, (high >>> 16) & 255, (high >>> 8) & 255, high & 255,
      (low >>> 24) & 255, (low >>> 16) & 255, (low >>> 8) & 255, low & 255);
    var h0 = 0x67452301, h1 = 0xefcdab89, h2 = 0x98badcfe, h3 = 0x10325476, h4 = 0xc3d2e1f0;
    var words = new Array(80);
    for (var offset = 0; offset < data.length; offset += 64) {
      for (var i = 0; i < 16; i++) {
        words[i] = ((data[offset + i * 4] << 24) | (data[offset + i * 4 + 1] << 16) | (data[offset + i * 4 + 2] << 8) | data[offset + i * 4 + 3]) >>> 0;
      }
      for (var t = 16; t < 80; t++) {
        words[t] = ceruRotl(words[t - 3] ^ words[t - 8] ^ words[t - 14] ^ words[t - 16], 1);
      }
      var a = h0, b = h1, c = h2, d = h3, e = h4;
      for (var step = 0; step < 80; step++) {
        var f, k;
        if (step < 20) { f = (b & c) | ((~b) & d); k = 0x5a827999; }
        else if (step < 40) { f = b ^ c ^ d; k = 0x6ed9eba1; }
        else if (step < 60) { f = (b & c) | (b & d) | (c & d); k = 0x8f1bbcdc; }
        else { f = b ^ c ^ d; k = 0xca62c1d6; }
        var temp = (ceruRotl(a, 5) + f + e + k + words[step]) >>> 0;
        e = d; d = c; c = ceruRotl(b, 30); b = a; a = temp;
      }
      h0 = (h0 + a) >>> 0; h1 = (h1 + b) >>> 0; h2 = (h2 + c) >>> 0; h3 = (h3 + d) >>> 0; h4 = (h4 + e) >>> 0;
    }
    return ceruHex32(h0) + ceruHex32(h1) + ceruHex32(h2) + ceruHex32(h3) + ceruHex32(h4);
  }
  var ceruMd5Shift = [7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22,
    5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20,
    4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23,
    6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21];
  var ceruMd5K = [];
  for (var kIndex = 0; kIndex < 64; kIndex++) {
    ceruMd5K[kIndex] = Math.floor(Math.abs(Math.sin(kIndex + 1)) * 4294967296) >>> 0;
  }
  function ceruMd5(bytes) {
    var data = bytes.slice();
    var low = (bytes.length * 8) >>> 0;
    var high = Math.floor(bytes.length / 0x20000000);
    data.push(128);
    while (data.length % 64 !== 56) data.push(0);
    data.push(low & 255, (low >>> 8) & 255, (low >>> 16) & 255, (low >>> 24) & 255,
      high & 255, (high >>> 8) & 255, (high >>> 16) & 255, (high >>> 24) & 255);
    var a0 = 0x67452301, b0 = 0xefcdab89, c0 = 0x98badcfe, d0 = 0x10325476;
    for (var offset = 0; offset < data.length; offset += 64) {
      var words = [];
      for (var i = 0; i < 16; i++) {
        words[i] = (data[offset + i * 4] | (data[offset + i * 4 + 1] << 8) | (data[offset + i * 4 + 2] << 16) | (data[offset + i * 4 + 3] << 24)) >>> 0;
      }
      var a = a0, b = b0, c = c0, d = d0;
      for (var step = 0; step < 64; step++) {
        var f, g;
        if (step < 16) { f = (b & c) | ((~b) & d); g = step; }
        else if (step < 32) { f = (d & b) | ((~d) & c); g = (5 * step + 1) % 16; }
        else if (step < 48) { f = b ^ c ^ d; g = (3 * step + 5) % 16; }
        else { f = c ^ (b | (~d)); g = (7 * step) % 16; }
        var next = d;
        d = c;
        c = b;
        b = (b + ceruRotl((a + f + ceruMd5K[step] + words[g]) >>> 0, ceruMd5Shift[step])) >>> 0;
        a = next;
      }
      a0 = (a0 + a) >>> 0; b0 = (b0 + b) >>> 0; c0 = (c0 + c) >>> 0; d0 = (d0 + d) >>> 0;
    }
    return ceruHex32Le(a0) + ceruHex32Le(b0) + ceruHex32Le(c0) + ceruHex32Le(d0);
  }
  function ceruCreateHash(algorithm) {
    var kind = String(algorithm || 'sha1').toLowerCase();
    var chunks = [];
    return {
      update: function (data) {
        chunks = chunks.concat(ceruBytes(data));
        return this;
      },
      digest: function () {
        var bytes = chunks;
        return kind === 'md5' ? ceruMd5(bytes) : ceruSha1(bytes);
      }
    };
  }
  function ceruRandomUuid() {
    var part = function () {
      var value = Math.floor(Math.random() * 4294967296).toString(16);
      while (value.length < 8) value = '0' + value;
      return value;
    };
    return part() + '-' + part().slice(0, 4) + '-4' + part().slice(1, 4) + '-8' + part().slice(1, 4) + '-' + part() + part();
  }
  function ceruBytesToBase64(value) {
    var bytes = ceruBytes(value);
    var text = '';
    for (var i = 0; i < bytes.length; i++) text += String.fromCharCode(bytes[i] & 255);
    return btoa(text);
  }
  function ceruBase64ToBytes(value) {
    var text = atob(String(value || ''));
    var bytes = new Uint8Array(text.length);
    for (var i = 0; i < text.length; i++) bytes[i] = text.charCodeAt(i) & 255;
    bytes.toString = function (radix) {
      if (radix !== 'hex') return Array.prototype.join.call(this, ',');
      var hex = '';
      for (var i = 0; i < this.length; i++) {
        var part = this[i].toString(16);
        hex += part.length === 1 ? '0' + part : part;
      }
      return hex;
    };
    return bytes;
  }
  function ceruRandomBytes(size) {
    var total = Math.max(0, Number(size) || 0);
    var bytes = new Uint8Array(total);
    for (var i = 0; i < total; i++) bytes[i] = Math.floor(Math.random() * 256);
    return bytes;
  }
  function ceruCipher(algorithm, key, iv, encrypt) {
    var chunks = [];
    return {
      update: function (data) {
        chunks.push(ceruBytes(data));
        return new Uint8Array(0);
      },
      final: function () {
        var input = [];
        for (var i = 0; i < chunks.length; i++) input = input.concat(chunks[i]);
        var result = __bridge.cryptoAes(
          String(algorithm || ''),
          ceruBytesToBase64(key),
          iv == null ? '' : ceruBytesToBase64(iv),
          ceruBytesToBase64(input),
          encrypt
        );
        return ceruBase64ToBytes(result);
      }
    };
  }
  window.__ceruRequire = function (name) {
    // 澜音 v2 插件用 @ceru/legacy-http 发请求（LX 风格 { promise, cancelHttp }）。
    // 把 V3 的 ctx.http.request 适配成该契约，使 v2 能复用 V3 沙箱，无需另起运行时。
    if (name === '@ceru/legacy-http') {
      return {
        createLegacyHttpBridge: function (bridgeCtx) {
          function httpFetch(url, options) {
            options = options || {};
            var headers = Object.assign({}, options.headers || {});
            var body = options.body;
            if (body !== undefined && body !== null && typeof body === 'object') {
              body = JSON.stringify(body);
              if (!hasHeader(headers, 'content-type')) headers['Content-Type'] = 'application/json';
            }
            var request = {
              url: String(url || ''),
              method: (options.method || 'GET').toUpperCase(),
              headers: headers,
              body: body,
              timeoutMs: options.timeout || options.timeoutMs,
              operation: clean(options.operation || {})
            };
            var promise = bridgeCtx.http.request(request).then(function (res) {
              return {
                body: res.body,
                statusCode: res.status,
                headers: res.headers || {},
                url: res.url
              };
            });
            return { promise: promise, cancelHttp: function () {} };
          }
          function withOperation(operation, work) {
            return typeof work === 'function' ? work() : work;
          }
          return { httpFetch: httpFetch, withOperation: withOperation };
        }
      };
    }
    if (name === '@ceru/crypto') {
      return {
        createHash: ceruCreateHash,
        randomUUID: ceruRandomUuid,
        randomBytes: ceruRandomBytes,
        createCipheriv: function (algorithm, key, iv) { return ceruCipher(algorithm, key, iv, true); },
        createDecipheriv: function (algorithm, key, iv) { return ceruCipher(algorithm, key, iv, false); },
        publicEncrypt: function (options, buffer) {
          var key = options && options.key ? String(options.key) : '';
          return ceruBase64ToBytes(__bridge.cryptoRsaPublic(key, ceruBytesToBase64(buffer)));
        },
        constants: { RSA_NO_PADDING: 3, RSA_PKCS1_PADDING: 1 },
      };
    }
    if (name === '@ceru/compression') {
      function toBase64(bytes) {
        var binary = '';
        for (var i = 0; i < bytes.length; i++) binary += String.fromCharCode(bytes[i]);
        return btoa(binary);
      }
      function fromBase64(text) {
        var binary = atob(String(text || ''));
        var bytes = new Uint8Array(binary.length);
        for (var i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
        bytes.toString = function (encoding) {
          if (!encoding || encoding === 'utf-8' || encoding === 'utf8') {
            return new TextDecoder('utf-8').decode(this);
          }
          return Array.prototype.toString.call(this);
        };
        return bytes;
      }
      return {
        inflate: function (data, callback) {
          try {
            var input = typeof data === 'string' ? data : toBase64(ceruBytes(data));
            var result = __bridge.zlibInflate(input);
            var bytes = fromBase64(result);
            if (typeof callback === 'function') callback(null, bytes);
          } catch (e) {
            if (typeof callback === 'function') callback(e, null);
          }
        },
        deflate: function (data, callback) {
          try {
            var input = typeof data === 'string' ? data : toBase64(ceruBytes(data));
            var result = __bridge.zlibDeflate(input);
            var bytes = fromBase64(result);
            if (typeof callback === 'function') callback(null, bytes);
          } catch (e) {
            if (typeof callback === 'function') callback(e, null);
          }
        },
        unzipSync: function (data) {
          var input = typeof data === 'string' ? data : toBase64(ceruBytes(data));
          var result = __bridge.zlibInflate(input);
          return fromBase64(result);
        },
        zipSync: function (data) {
          var input = typeof data === 'string' ? data : toBase64(ceruBytes(data));
          var result = __bridge.zlibDeflate(input);
          return fromBase64(result);
        },
      };
    }
    if (name === '@ceru/encoding') {
      return {
        decode: function (value) {
          if (typeof value === 'string') return value;
          var bytes = ceruBytes(value);
          var text = '';
          for (var i = 0; i < bytes.length; i++) text += String.fromCharCode(bytes[i]);
          return text;
        },
      };
    }
    return {};
  };

  try {
__CODE__
    var activate = null;
    if (exports.activate && typeof exports.activate === 'function') activate = exports.activate;
    else if (module.exports.activate && typeof module.exports.activate === 'function') activate = module.exports.activate;
    if (typeof activate !== 'function') throw new Error('v3 插件缺少 exports.activate');
    Promise.resolve(activate(ctx)).then(function () {
      __bridge.invoke(__activationId, 'host', 'activationComplete', JSON.stringify({ ok: true }));
    }, function (error) {
      __bridge.invoke(__activationId, 'host', 'activationComplete', JSON.stringify({ ok: false, error: String((error && error.stack) || error) }));
    });
  } catch (error) {
    __bridge.invoke(__activationId, 'host', 'activationComplete', JSON.stringify({ ok: false, error: String((error && error.stack) || error) }));
  }
})();
""".trimIndent()
    }
}
