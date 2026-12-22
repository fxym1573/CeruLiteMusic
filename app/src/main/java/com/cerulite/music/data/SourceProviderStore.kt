package com.cerulite.music.data

import android.content.Context

/** 单个音源内各平台（provider）的启用状态与线路检测结果。 */
object SourceProviderStore {
    private const val PREFS_NAME = "source_provider_state"
    private const val KEY_ENABLED_PREFIX = "enabled:"
    private const val KEY_PROBE_PREFIX = "probe:"
    private const val KEY_PROBE_DETAIL_PREFIX = "probe_detail:"
    private const val KEY_LAST_PROBE_PREFIX = "last_probe:"

    /** 线路状态：0=未检测，1=正常，2=异常，3=检测中，4=超时。 */
    const val PROBE_NONE = 0
    const val PROBE_OK = 1
    const val PROBE_FAIL = 2
    const val PROBE_PROBING = 3
    const val PROBE_TIMEOUT = 4

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isProviderEnabled(context: Context, pluginId: String, providerId: String): Boolean =
        prefs(context).getBoolean(key(KEY_ENABLED_PREFIX, pluginId, providerId), true)

    fun setProviderEnabled(context: Context, pluginId: String, providerId: String, enabled: Boolean) {
        prefs(context).edit().putBoolean(key(KEY_ENABLED_PREFIX, pluginId, providerId), enabled).apply()
    }

    fun enabledCount(context: Context, plugin: JsPlugin): Int =
        plugin.sources.count { isProviderEnabled(context, plugin.id, it) }

    fun probeStatus(context: Context, pluginId: String, providerId: String): Int =
        prefs(context).getInt(key(KEY_PROBE_PREFIX, pluginId, providerId), PROBE_NONE)

    fun setProbeStatus(context: Context, pluginId: String, providerId: String, status: Int) {
        prefs(context).edit().putInt(key(KEY_PROBE_PREFIX, pluginId, providerId), status).apply()
    }

    /** 检测详情文案，多行以 \n 分隔（例如「解析失败\n播放地址解析失败」）。 */
    fun probeDetail(context: Context, pluginId: String, providerId: String): String =
        prefs(context).getString(key(KEY_PROBE_DETAIL_PREFIX, pluginId, providerId), "").orEmpty()

    fun setProbeDetail(context: Context, pluginId: String, providerId: String, detail: String) {
        prefs(context).edit().putString(key(KEY_PROBE_DETAIL_PREFIX, pluginId, providerId), detail).apply()
    }

    fun lastProbeTime(context: Context, pluginId: String): Long =
        prefs(context).getLong(KEY_LAST_PROBE_PREFIX + pluginId, 0L)

    fun noteProbe(context: Context, pluginId: String, at: Long = System.currentTimeMillis()) {
        prefs(context).edit().putLong(KEY_LAST_PROBE_PREFIX + pluginId, at).apply()
    }

    private fun key(prefix: String, pluginId: String, providerId: String): String =
        prefix + pluginId + ":" + providerId
}
