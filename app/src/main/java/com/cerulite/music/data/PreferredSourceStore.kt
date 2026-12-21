package com.cerulite.music.data

import android.content.Context

/**
 * 线路首选音源：为每个平台指定优先使用的音源插件。
 * key = 平台 id（如 wy / tx），value = 音源 pluginId；空字符串 = 默认（自动）。
 */
object PreferredSourceStore {
    private const val PREFS_NAME = "preferred_source_config"
    private const val KEY_PREFIX = "prefer:"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 返回该平台指定的音源 pluginId，未指定返回空串。 */
    fun get(context: Context, platformId: String): String =
        prefs(context).getString(KEY_PREFIX + platformId, "").orEmpty()

    fun set(context: Context, platformId: String, pluginId: String) {
        prefs(context).edit().putString(KEY_PREFIX + platformId, pluginId).apply()
    }

    /** 清掉指向已卸载/禁用音源的失效配置。 */
    fun prune(context: Context, validPluginIds: Set<String>) {
        val editor = prefs(context).edit()
        var changed = false
        prefs(context).all.forEach { (key, value) ->
            if (key.startsWith(KEY_PREFIX) && value is String && value.isNotBlank() && value !in validPluginIds) {
                editor.remove(key)
                changed = true
            }
        }
        if (changed) editor.apply()
    }
}
