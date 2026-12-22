package com.cerulite.music.data

import android.content.Context

/** 发现页偏好：持久化平台下拉框选中的平台 ID。 */
object DiscoverPrefs {
    private const val PREF_NAME = "cerulite_discover"
    private const val KEY_SELECTED_PLATFORM = "selected_platform_id"

    fun selectedPlatform(context: Context): String? =
        prefs(context).getString(KEY_SELECTED_PLATFORM, null)

    fun setSelectedPlatform(context: Context, platformId: String?) {
        prefs(context).edit().putString(KEY_SELECTED_PLATFORM, platformId).apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
}
