package com.cerulite.music.update

import android.content.Context
import android.os.Build
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * 检查 GitHub Releases 是否有更新版本（对齐 ClashMeta 的 UpdateChecker，改用 HttpURLConnection）。
 *
 * 使用 GitHub REST API (/releases/latest) 获取最新非预发布版本，tag 形如 "vX.Y.Z"。
 * 仓库：fxym1573/CeruLiteMusic（release 由 CI 上传 APK asset）。
 */
object UpdateChecker {
    private const val TAG = "UpdateChecker"
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/fxym1573/CeruLiteMusic/releases/latest"
    private const val USER_AGENT = "CeruLiteMusic/${com.cerulite.music.BuildConfig.VERSION_NAME}"

    data class Result(
        val tag: String,
        val version: String,
        val url: String,
        val publishedAt: String,
        val body: String,
        val changes: String,
        val downloadUrl: String,
        val downloadName: String,
    )

    suspend fun checkLatest(context: Context): Result = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            connection = URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection
            connection.apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 20_000
                useCaches = false
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", USER_AGENT)
            }
            val code = connection.responseCode
            if (code !in 200..299) throw Exception("HTTP $code")
            val stream = connection.inputStream ?: throw Exception("Empty response")
            val text = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (text.isBlank()) throw Exception("Empty response")

            val json = JSONObject(text)
            val tag = json.optString("tag_name").orEmpty()
            if (tag.isEmpty()) throw Exception("Missing tag_name")

            val rawBody = json.optString("body").orEmpty()
            val cleaned = cleanBody(rawBody)
            val changes = extractChanges(rawBody).ifBlank { cleaned }
            val apk = pickApk(json.optJSONArray("assets"))
            val publishedAt = formatPublishedAt(json.optString("published_at").orEmpty())

            Result(
                tag = tag,
                version = tag.removePrefix("v").removePrefix("V"),
                url = json.optString("html_url").orEmpty(),
                publishedAt = publishedAt,
                body = cleaned,
                changes = changes,
                downloadUrl = apk?.first.orEmpty(),
                downloadName = apk?.second.orEmpty(),
            ).also {
                AppLogger.verbose(context.applicationContext, TAG, "latest=${it.tag} apk=${it.downloadName}")
            }
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * 比较两个点分数字版本（如 1.0 vs 1.1），仅当 [remote] 严格新于 [local] 时返回 true。
     * 忽略非数字后缀（.Meta / -rc1 / .debug 等）；无法解析时返回 false 避免误报。
     */
    fun isNewer(remote: String, local: String): Boolean {
        val r = parse(remote) ?: return false
        val l = parse(local) ?: return false
        for (i in 0 until maxOf(r.size, l.size)) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv > lv) return true
            if (rv < lv) return false
        }
        return false
    }

    /**
     * 把 GitHub 的 ISO 8601 发布时间（如 2025-01-15T10:30:00Z）格式化为 yyyy-MM-dd HH:mm。
     * 用本地时区展示；解析失败时退回原始字符串，避免显示成版本号或空白。
     */
    private fun formatPublishedAt(raw: String): String {
        if (raw.isBlank()) return "未知"
        return try {
            val normalized = if (raw.length >= 20) raw.substring(0, 19) + "Z" else raw
            val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val date = parser.parse(normalized) ?: return raw
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(date)
        } catch (e: Exception) {
            raw
        }
    }

    /** 去掉 GitHub 自动生成的 "**Full Changelog**: <url>" 行。 */
    private fun cleanBody(body: String): String = body.lineSequence()
        .filterNot { it.trimStart().startsWith("**Full Changelog**") }
        .joinToString("\n")
        .trim()

    /** 只取 "What's Changed" / "发生了什么变化" 段落，去掉 markdown 标题与作者/链接尾巴。 */
    private fun extractChanges(body: String): String {
        val result = mutableListOf<String>()
        var inSection = false
        for (rawLine in body.lineSequence()) {
            val line = rawLine.trim()
            if (line.startsWith("## ")) {
                if (inSection) break
                val heading = line.removePrefix("## ").trim()
                inSection = heading.equals("What's Changed", ignoreCase = true) || heading == "发生了什么变化"
                continue
            }
            if (!inSection || line.isEmpty()) continue
            val text = if (line.startsWith("* ")) line.removePrefix("* ").trim() else line
            val title = text.substringBefore("作者：")
                .substringBefore(" by @")
                .trim()
                .trimEnd('，', ',')
            result.add("• $title")
        }
        return result.joinToString("\n").trim()
    }

    /** 按设备 ABI 选择 release 中的 APK asset：精确 ABI -> universal -> 任意非 v7a。 */
    private fun pickApk(assets: JSONArray?): Pair<String, String>? {
        if (assets == null) return null
        val apks = mutableListOf<Pair<String, String>>()
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name").orEmpty()
            val url = asset.optString("browser_download_url").orEmpty()
            if (name.endsWith(".apk", ignoreCase = true) && url.isNotEmpty()) apks.add(url to name)
        }
        if (apks.isEmpty()) return null
        for (abi in Build.SUPPORTED_ABIS) {
            apks.firstOrNull { it.second.contains(abi, ignoreCase = true) }?.let { return it }
        }
        apks.firstOrNull { it.second.contains("universal", ignoreCase = true) }?.let { return it }
        return apks.firstOrNull { !it.second.contains("armeabi-v7a", ignoreCase = true) } ?: apks.first()
    }

    /** 取版本字符串开头的数字段，遇第一个非数字段停止。 */
    private fun parse(version: String): List<Int>? {
        val core = version.trim().substringBefore('-')
        if (core.isEmpty()) return null
        val parts = mutableListOf<Int>()
        for (segment in core.split('.')) {
            val number = segment.toIntOrNull() ?: break
            parts.add(number)
        }
        return if (parts.isEmpty()) null else parts
    }
}
