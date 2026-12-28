package com.cerulite.music.data

import android.content.Context
import android.util.Base64
import com.cerulite.music.BuildConfig
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/**
 * 私有模板源：公共 APK 只内置私有仓库路径，不含任何凭据。
 * 用户在网络导入框输入中文私有口令「私有」或「私有模板」时输入自己的 GitHub PAT，成功后记住令牌；
 * 仅在令牌缺失或失效（GitHub 返回 401/403/404）时抛 [AuthRequiredException] 请求重新输入。
 */
object PrivateTemplateSource {
    private const val TRIGGER_PHRASE = "私有"
    private const val TRIGGER_PHRASE_ALT = "私有模板"
    const val TEMPLATE_ORIGIN = "私有模板"
    private const val TEMPLATE_API = "https://api.github.com/repos/fxym1573/Library/contents/Music/music-v3-plugin.js"
    private const val PREFS_NAME = "private_template_token"
    private const val KEY_PAT = "pat"

    /** 需要用户输入或重新输入 GitHub PAT 才能继续导入。 */
    class AuthRequiredException(message: String) : IllegalStateException(message)

    @Volatile
    private var appContext: Context? = null

    /** 内存缓存；持久化在应用私有 SharedPreferences，不写日志、不上传。 */
    @Volatile
    private var sessionPat: String? = null

    fun initialize(context: Context) {
        appContext = context.applicationContext
        if (sessionPat == null) sessionPat = readStoredPat()
    }

    private fun prefs() = appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun readStoredPat(): String? =
        prefs()?.getString(KEY_PAT, null)?.trim()?.takeIf { it.isNotEmpty() }

    fun getSessionPat(): String? {
        if (sessionPat == null) sessionPat = readStoredPat()
        return sessionPat
    }

    fun setSessionPat(pat: String?) {
        val normalized = pat?.trim()?.takeIf { it.isNotEmpty() }
        sessionPat = normalized
        val prefs = prefs() ?: return
        if (normalized == null) {
            prefs.edit().remove(KEY_PAT).apply()
        } else {
            prefs.edit().putString(KEY_PAT, normalized).apply()
        }
    }

    fun clearPat() = setSessionPat(null)

    /** 判断异常链中是否包含令牌失效/缺失错误。 */
    fun isAuthRequired(error: Throwable?): Boolean {
        var current = error
        repeat(6) {
            if (current == null) return false
            if (current is AuthRequiredException) return true
            current = current.cause
        }
        return false
    }

    /** 取出令牌错误的用户可读提示。 */
    fun authMessage(error: Throwable?): String? {
        var current = error
        repeat(6) {
            if (current == null) return null
            if (current is AuthRequiredException) return current.message
            current = current.cause
        }
        return null
    }

    /** 判断网络导入输入是否为中文私有口令。 */
    fun isTriggerInput(input: String): Boolean {
        val normalized = input.trim()
        return normalized == TRIGGER_PHRASE || normalized == TRIGGER_PHRASE_ALT
    }

    /** 判断已导入插件的 origin 是否来自私有模板。 */
    fun isTemplateOrigin(origin: String): Boolean = origin.trim() == TEMPLATE_ORIGIN

    /**
     * 读取私有模板代码（APP_VERSION 与 manifest.version 均取自模板内置值）。
     * 非私有口令返回 null，由调用方走原导入流程。
     * 命中口令但令牌缺失或无效时抛 [AuthRequiredException]，并清除已保存的旧令牌。
     */
    fun resolveTemplate(input: String, pat: String? = getSessionPat()): String? {
        if (!isTriggerInput(input)) return null
        val token = pat?.trim().takeUnless { it.isNullOrBlank() }
            ?: throw AuthRequiredException("需要输入 GitHub 私有仓库访问令牌")
        val json = try {
            requestJson(TEMPLATE_API, token, treat404AsAuth = true)
        } catch (e: AuthRequiredException) {
            clearPat()
            throw e
        }
        val encoded = json.optString("content").replace("\r", "").replace("\n", "")
        if (encoded.isBlank()) throw IllegalStateException("私有模板内容为空")
        return String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8)
    }

    private fun requestJson(url: String, pat: String? = null, treat404AsAuth: Boolean = false): JSONObject {
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(url).openConnection() as HttpsURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", "CeruLiteMusic/${BuildConfig.VERSION_NAME}")
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            if (pat != null) connection.setRequestProperty("Authorization", "Bearer $pat")
            val status = connection.responseCode
            if (status !in 200..299) {
                val errorBody = runCatching {
                    connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                }.getOrNull().orEmpty()
                if (errorBody.contains("rate limit", ignoreCase = true)) {
                    throw IllegalStateException("GitHub API 请求过于频繁，请稍后再试")
                }
                if (status == 401 || status == 403 ||
                    (status == 404 && treat404AsAuth)
                ) {
                    throw AuthRequiredException("GitHub 令牌无效、已过期或无权限访问 Library（HTTP $status），请重新输入")
                }
                throw IllegalStateException("拉取私有模板失败：HTTP $status ${errorBody.take(160)}")
            }
            JSONObject(connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
        } catch (e: AuthRequiredException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException("拉取私有模板失败：${e.message}", e)
        } finally {
            connection?.disconnect()
        }
    }
}
