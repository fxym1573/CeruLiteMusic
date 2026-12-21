package com.cerulite.music.data

import android.content.Context

object SourceQualityStore {
    private const val PREFS_NAME = "source_quality_config"
    private const val KEY_SELECTED_PROVIDER_PREFIX = "selected_provider:"
    private const val KEY_QUALITY_PREFIX = "quality:"
    private const val KEY_FALLBACK_QUALITY = "fallback_quality"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 每个音源（插件）单独记录选中的 provider，互不影响。返回 providerId。 */
    fun selectedProviderId(context: Context, pluginId: String): String =
        prefs(context).getString(KEY_SELECTED_PROVIDER_PREFIX + pluginId, "").orEmpty()

    fun setSelectedProviderId(context: Context, pluginId: String, providerId: String) {
        prefs(context).edit().putString(KEY_SELECTED_PROVIDER_PREFIX + pluginId, providerId).apply()
    }

    fun qualityFor(context: Context, pluginId: String, providerId: String): String? {
        if (pluginId.isBlank() || providerId.isBlank()) return null
        return prefs(context).getString(providerKey(pluginId, providerId), null)
    }

    fun setQualityFor(context: Context, pluginId: String, providerId: String, quality: String) {
        if (pluginId.isBlank() || providerId.isBlank() || quality.isBlank()) return
        prefs(context).edit()
            .putString(providerKey(pluginId, providerId), quality)
            .putString(KEY_FALLBACK_QUALITY, quality)
            .apply()
    }

    fun fallbackQuality(context: Context): String? =
        prefs(context).getString(KEY_FALLBACK_QUALITY, null)

    private fun providerKey(pluginId: String, providerId: String): String =
        KEY_QUALITY_PREFIX + pluginId + ":" + providerId
}
