package com.cerulite.music.data.plugin.v3

import android.content.Context
import com.cerulite.music.data.PlayerSettings
import com.cerulite.music.util.AppLogger
import java.io.BufferedReader
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

private const val TAG = "V3LocalServer"

data class V3ServerRequest(
    val method: String,
    val path: String,
    val query: String,
    val headers: Map<String, String>,
)

data class V3ServerResponse(
    val status: Int,
    val headers: Map<String, String>,
    val body: ByteArray,
)

/**
 * 插件本机 HTTP 服务：监听 127.0.0.1 随机端口，把请求转交给沙箱内的 JS handler，
 * 再把 JS 返回的 Response（含 Range/206）写回 HTTP。仅本机可访问。
 *
 * 首次无 Range 的 GET 走「聚合」路径：JS handler 每次只能回传一小块（见 V3Sandbox
 * 的 MAX_SERVER_RANGE_BYTES），这里按 Content-Range 声明的总长度逐块拉取并拼成一个
 * 完整的 200 响应流。这样播放器拿到的是正确的 Content-Length / WAV 时长，不会把
 * 单个 512KB 分块误当成整首歌（此前表现为播放 1.5 秒即自动切歌）。
 */
internal class V3LocalServer(
    private val context: Context,
    private val dispatch: (V3ServerRequest) -> V3ServerResponse,
) {
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    @Volatile
    private var running = false
    @Volatile
    var url: String = ""
        private set

    // 聚合整个音频文件时需跨 WebView 拉取数十~数百次，不能阻塞 accept 循环。
    private val workers = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "v3-local-worker-" + WORKER_SEQ.incrementAndGet()).apply { isDaemon = true }
    }

    fun start(): String {
        val socket = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
        serverSocket = socket
        val port = socket.localPort
        url = "http://127.0.0.1:$port/"
        running = true
        acceptThread = Thread({
            while (running && !socket.isClosed) {
                try {
                    val client = socket.accept()
                    client.soTimeout = 60_000
                    workers.execute { handleClient(client) }
                } catch (e: Exception) {
                    if (running) AppLogger.verbose(context.applicationContext, TAG, "accept: ${e.message}")
                }
            }
        }, "v3-local-server-$port").apply {
            isDaemon = true
            start()
        }
        return url
    }

    private fun handleClient(client: Socket) {
        try {
            val input = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.ISO_8859_1))
            val output = client.getOutputStream()

            val requestLine = input.readLine() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val target = parts[1]

            val headers = LinkedHashMap<String, String>()
            while (true) {
                val line = input.readLine() ?: break
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) {
                    headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                }
            }

            val urlPart = target.split("?", limit = 2)
            val rawPath = urlPart[0]
            val query = if (urlPart.size > 1) urlPart[1] else ""
            val path = runCatching { URLDecoder.decode(rawPath, "UTF-8") }.getOrDefault(rawPath)

            val rangeHeader = headers.entries.firstOrNull { it.key.equals("range", true) }?.value
            val request = V3ServerRequest(method, path, query, headers)
            if (method == "GET" && rangeHeader.isNullOrBlank()) {
                writeAggregatedResponse(output, request)
            } else {
                writeResponse(output, dispatch(request))
            }
        } catch (e: Exception) {
            AppLogger.verbose(context.applicationContext, TAG, "handleClient: ${e.message}")
            runCatching {
                val error = "HTTP/1.1 500 Internal Server Error\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                client.getOutputStream().write(error.toByteArray(Charsets.ISO_8859_1))
            }
        } finally {
            runCatching { client.close() }
        }
    }

    /**
     * 播放器首次 GET 不带 Range。JS handler 受桥接限制一次只能返回一块，这里按
     * Content-Range 里的总长度循环拉取后续块，向播放器输出一个完整的 200 流。
     *
     * 同时把每块写入 .part 做后台落盘（B2）：播放器 seek/断开导致 socket 失效后
     * 不再写 socket，但仍继续把整首歌拉完写盘，下次播放即可走本地文件 Range。
     */
    private fun writeAggregatedResponse(output: OutputStream, request: V3ServerRequest) {
        val first = dispatch(request)
        val total = contentRangeTotal(first.headers)
        if (total == null || total <= first.body.size || first.status !in 200..299 || first.body.isEmpty()) {
            // 单块即可覆盖（小文件）或响应不支持 Range：退化为普通响应。
            writeResponse(output, first)
            return
        }
        val chunk = first.body.size.toLong()
        val contentType = first.headers.entries
            .firstOrNull { it.key.equals("content-type", true) }?.value
            ?: "application/octet-stream"

        val cacheKey = V3AudioCache.keyForPath(request.path)
        val wantCache = PlayerSettings.isPlaybackCacheEnabled(context.applicationContext) &&
            cacheKey != null &&
            !V3AudioCache.isComplete(context.applicationContext, cacheKey) &&
            V3AudioCache.acquireWrite(cacheKey)
        var partOut: FileOutputStream? = null
        if (wantCache && cacheKey != null) {
            try {
                partOut = FileOutputStream(V3AudioCache.partFile(context.applicationContext, cacheKey), false)
                AppLogger.verbose(context.applicationContext, TAG, "后台落盘开始 key=$cacheKey total=$total")
            } catch (e: Exception) {
                partOut = null
                V3AudioCache.releaseWrite(cacheKey)
                AppLogger.verbose(context.applicationContext, TAG, "后台落盘无法创建文件: ${e.message}")
            }
        }

        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Connection: close\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: $total\r\n\r\n")
        }
        var socketAlive = writeSocket(output, header.toByteArray(Charsets.ISO_8859_1), true)
        socketAlive = writeSocket(output, first.body, socketAlive)
        partOut?.write(first.body)

        var pos = first.body.size.toLong()
        var rounds = 0
        var completed = false
        try {
            while (pos < total) {
                val end = minOf(pos + chunk - 1, total - 1)
                val blockHeaders = LinkedHashMap(request.headers).apply {
                    this["Range"] = "bytes=$pos-$end"
                }
                val response = dispatch(request.copy(headers = blockHeaders))
                if (response.body.isEmpty()) {
                    AppLogger.verbose(
                        context.applicationContext, TAG,
                        "聚合响应提前结束 path=${request.path} pos=$pos total=$total",
                    )
                    break
                }
                partOut?.write(response.body)
                socketAlive = writeSocket(output, response.body, socketAlive)
                pos += response.body.size
                if (++rounds > 20_000) break
            }
        } finally {
            try {
                partOut?.flush()
                partOut?.close()
                if (cacheKey != null && wantCache && pos >= total) {
                    V3AudioCache.commit(context.applicationContext, cacheKey, total)
                    completed = true
                }
            } catch (e: Exception) {
                AppLogger.verbose(context.applicationContext, TAG, "后台落盘写入失败: ${e.message}")
            } finally {
                if (cacheKey != null && wantCache && !completed) {
                    runCatching { V3AudioCache.partFile(context.applicationContext, cacheKey).delete() }
                    V3AudioCache.releaseWrite(cacheKey)
                }
            }
        }
        AppLogger.verbose(
            context.applicationContext, TAG,
            "聚合响应完成 path=${request.path} total=$total written=$pos rounds=$rounds socketAlive=$socketAlive cached=$completed",
        )
    }

    /** 写 socket；播放器已断开时直接跳过，但落盘循环仍继续。 */
    private fun writeSocket(output: OutputStream, bytes: ByteArray, alive: Boolean): Boolean {
        if (!alive) return false
        return try {
            output.write(bytes)
            output.flush()
            true
        } catch (e: Exception) {
            AppLogger.verbose(context.applicationContext, TAG, "播放器已断开，继续后台落盘: ${e.message}")
            false
        }
    }

    private fun contentRangeTotal(headers: Map<String, String>): Long? {
        val value = headers.entries.firstOrNull { it.key.equals("content-range", true) }?.value
            ?: return null
        val slash = value.lastIndexOf('/')
        if (slash < 0) return null
        return value.substring(slash + 1).trim().toLongOrNull()
    }

    private fun writeResponse(output: OutputStream, response: V3ServerResponse) {
        val statusText = when (response.status) {
            200 -> "OK"
            206 -> "Partial Content"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            416 -> "Range Not Satisfiable"
            500 -> "Internal Server Error"
            else -> "OK"
        }
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ${response.status} $statusText\r\n")
        sb.append("Connection: close\r\n")
        sb.append("Access-Control-Allow-Origin: *\r\n")
        val hasContentType = response.headers.keys.any { it.equals("content-type", ignoreCase = true) }
        val hasContentLength = response.headers.keys.any { it.equals("content-length", ignoreCase = true) }
        response.headers.forEach { (name, value) ->
            if (!name.equals("connection", ignoreCase = true) &&
                !name.equals("transfer-encoding", ignoreCase = true)
            ) {
                sb.append("$name: $value\r\n")
            }
        }
        if (!hasContentType) sb.append("Content-Type: application/octet-stream\r\n")
        if (!hasContentLength) sb.append("Content-Length: ${response.body.size}\r\n")
        sb.append("\r\n")
        output.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
        output.write(response.body)
        output.flush()
    }

    fun close() {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread = null
        runCatching { workers.shutdownNow() }
    }

    private companion object {
        val WORKER_SEQ = AtomicInteger()
    }
}
