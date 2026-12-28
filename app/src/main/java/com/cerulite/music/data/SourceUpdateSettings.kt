package com.cerulite.music.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger
import com.cerulite.music.util.AppLogger

/** 音源管理设置：自动检查开关、间隔、上次检查时间与待确认更新。 */
object SourceUpdateSettings {
    private const val TAG = "SourceUpdateSettings"
    private const val PREFS_NAME = "source_update_settings"
    private const val KEY_AUTO_CHECK = "auto_check"
    private const val KEY_INTERVAL_INDEX = "interval_index"
    private const val KEY_LAST_CHECK_MS = "last_check_ms"
    private const val KEY_PENDING = "pending_updates"
    private const val KEY_IGNORED = "ignored_versions"

    /** 与界面 6 个胶囊一一对应：每次进入 / 1 / 3 / 6 / 12 / 24 小时。 */
    val INTERVALS_MS = listOf(0L, 1L, 3L, 6L, 12L, 24L).map { it * 60 * 60 * 1000L }
    const val DEFAULT_INTERVAL_INDEX = 3 // 6 小时

    data class PendingUpdate(
        val pluginId: String,
        val name: String,
        val currentVersion: String,
        val newVersion: String,
        val origin: String,
        val sourceType: String,
    )

    data class CheckResult(val pendingCount: Int, val failureCount: Int, val networkSourceCount: Int)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isAutoCheckEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_CHECK, true)

    fun setAutoCheckEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_CHECK, enabled).apply()
    }

    fun intervalIndex(context: Context): Int =
        prefs(context).getInt(KEY_INTERVAL_INDEX, DEFAULT_INTERVAL_INDEX)
            .coerceIn(0, INTERVALS_MS.lastIndex)

    fun setIntervalIndex(context: Context, index: Int) {
        prefs(context).edit().putInt(KEY_INTERVAL_INDEX, index.coerceIn(0, INTERVALS_MS.lastIndex)).apply()
    }

    fun lastCheckTime(context: Context): Long =
        prefs(context).getLong(KEY_LAST_CHECK_MS, 0L)

    fun noteChecked(context: Context, now: Long = System.currentTimeMillis()) {
        prefs(context).edit().putLong(KEY_LAST_CHECK_MS, now).apply()
    }

    /** 是否应在进入音源管理页时自动检查：开关打开且距离上次检查已超过所选间隔。 */
    fun shouldAutoCheck(context: Context, now: Long = System.currentTimeMillis()): Boolean {
        if (!isAutoCheckEnabled(context)) return false
        val last = lastCheckTime(context)
        if (last <= 0L) return true // 从未检查过
        val interval = INTERVALS_MS[intervalIndex(context)]
        return interval == 0L || now - last >= interval
    }

    fun getPending(context: Context): List<PendingUpdate> {
        val raw = prefs(context).getString(KEY_PENDING, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val obj = array.optJSONObject(i) ?: return@mapNotNull null
                PendingUpdate(
                    pluginId = obj.optString("pluginId"),
                    name = obj.optString("name"),
                    currentVersion = obj.optString("currentVersion"),
                    newVersion = obj.optString("newVersion"),
                    origin = obj.optString("origin"),
                    sourceType = obj.optString("sourceType"),
                ).takeIf { it.pluginId.isNotBlank() && it.origin.isNotBlank() }
            }
        } catch (e: Exception) {
            AppLogger.error(context, TAG, "读取待确认更新失败", e)
            emptyList()
        }
    }

    private fun setPending(context: Context, items: List<PendingUpdate>) {
        val json = JSONArray().apply {
            items.forEach { item ->
                put(JSONObject().apply {
                    put("pluginId", item.pluginId)
                    put("name", item.name)
                    put("currentVersion", item.currentVersion)
                    put("newVersion", item.newVersion)
                    put("origin", item.origin)
                    put("sourceType", item.sourceType)
                })
            }
        }
        prefs(context).edit().putString(KEY_PENDING, json.toString()).apply()
    }

    fun removePending(context: Context, pluginId: String) {
        setPending(context, getPending(context).filterNot { it.pluginId == pluginId })
    }

    private fun isIgnored(context: Context, pluginId: String, version: String): Boolean =
        prefs(context).getStringSet(KEY_IGNORED, emptySet())?.contains("$pluginId@$version") == true

    fun ignoreUpdate(context: Context, item: PendingUpdate) {
        removePending(context, item.pluginId)
        val set = prefs(context).getStringSet(KEY_IGNORED, emptySet())?.toMutableSet() ?: mutableSetOf()
        set.add("${item.pluginId}@${item.newVersion}")
        // 限制忽略记录数量，避免偏好无限增长
        val trimmed = if (set.size > 80) set.sorted().takeLast(80).toSet() else set
        prefs(context).edit().putStringSet(KEY_IGNORED, trimmed).apply()
    }

    fun isNetworkOrigin(origin: String): Boolean =
        origin.startsWith("http://", ignoreCase = true) ||
            origin.startsWith("https://", ignoreCase = true) ||
            PrivateTemplateSource.isTemplateOrigin(origin)

    /** 仅按数字版本号比较；无法解析或版本相同时返回 false。 */
    fun isNewerVersion(remote: String, current: String): Boolean {
        val r = Regex("\\d+").findAll(remote).map { it.value.toIntOrNull() ?: 0 }.toList()
        val c = Regex("\\d+").findAll(current).map { it.value.toIntOrNull() ?: 0 }.toList()
        if (r.isEmpty() || c.isEmpty()) return false
        val max = maxOf(r.size, c.size)
        for (i in 0 until max) {
            val rv = r.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }
        return false
    }

    /**
     * 检查所有已导入的网络音源是否有新版本。
     * 本地文件音源不参与；发现更新时只记录为「待确认」，不自动覆盖安装。
     */
    suspend fun checkUpdates(context: Context): CheckResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        noteChecked(appContext)
        val networkPlugins = JsPluginRepository.all(appContext).filter { isNetworkOrigin(it.origin) }
        if (networkPlugins.isEmpty()) {
            setPending(appContext, emptyList())
            return@withContext CheckResult(0, 0, 0)
        }
        val pending = getPending(appContext).associateBy { it.pluginId }.toMutableMap()
        val failures = AtomicInteger(0)
        networkPlugins.chunked(3).forEach { batch ->
            coroutineScope {
                batch.map { plugin ->
                    async(Dispatchers.IO) {
                        try {
                            // 私有模板源的版本号取自模板内置 manifest.version；
                            // 未输入 PAT 时不生成待确认更新，避免用户确认后无法应用。
                            val remoteVersion = if (
                                PrivateTemplateSource.isTemplateOrigin(plugin.origin) &&
                                PrivateTemplateSource.getSessionPat() == null
                            ) {
                                null
                            } else {
                                val code = JsPluginRepository.fetchCode(plugin.origin)
                                JsPluginRepository.peekVersion(appContext, code, plugin.sourceType)
                            }
                            if (remoteVersion != null &&
                                isNewerVersion(remoteVersion, plugin.version) &&
                                !isIgnored(appContext, plugin.id, remoteVersion)
                            ) {
                                pending[plugin.id] = PendingUpdate(
                                    pluginId = plugin.id,
                                    name = plugin.name,
                                    currentVersion = plugin.version,
                                    newVersion = remoteVersion,
                                    origin = plugin.origin,
                                    sourceType = plugin.sourceType.name,
                                )
                            } else {
                                pending.remove(plugin.id)
                            }
                        } catch (e: Exception) {
                            failures.incrementAndGet()
                            AppLogger.error(appContext, TAG, "检查音源更新失败：${plugin.name}", e)
                        }
                    }
                }.awaitAll()
            }
        }
        val list = pending.values.toList()
        setPending(appContext, list)
        CheckResult(list.size, failures.get(), networkPlugins.size)
    }

    /** 用户确认后重新下载并覆盖安装该音源。 */
    suspend fun applyUpdate(context: Context, item: PendingUpdate) {
        withContext(Dispatchers.IO) {
            val appContext = context.applicationContext
            val beforeOrder = JsPluginRepository.all(appContext).map { it.id }
            JsPluginRepository.importUrlResult(
                appContext,
                item.origin,
                PluginSourceType.fromStored(item.sourceType),
            )
            // 覆盖安装会把插件移到列表末尾，更新后恢复用户原有排序
            JsPluginRepository.reorder(appContext, beforeOrder)
            removePending(appContext, item.pluginId)
        }
    }
}
