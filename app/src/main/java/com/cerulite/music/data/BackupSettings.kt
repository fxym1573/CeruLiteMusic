package com.cerulite.music.data

import android.content.Context
import androidx.lifecycle.MutableLiveData

object BackupSettings {
    val updated = MutableLiveData(0)

    const val DEFAULT_PATH = "Download/CeruLiteMusic/backup"
    private const val LEGACY_DEFAULT_PATH = "Download/CeruLiteMusic/歌单数据备份"
    const val INTERVAL_DAILY = 1
    const val INTERVAL_3_DAYS = 3
    const val INTERVAL_7_DAYS = 7

    private const val PREFS_NAME = "backup_settings"
    private const val KEY_AUTO_ENABLED = "auto_enabled"
    private const val KEY_INTERVAL_DAYS = "interval_days"
    private const val KEY_PATH = "path"
    private const val KEY_LAST_AUTO = "last_auto"
    private const val KEY_SCOPE_CUSTOM = "scope_custom"
    private const val KEY_SCOPE_PLATFORM = "scope_platform"
    private const val KEY_SCOPE_FAVORITES = "scope_favorites"
    private const val KEY_SCOPE_SETTINGS = "scope_settings"
    private const val KEY_SCOPE_SOURCES = "scope_sources"
    private const val KEY_WEBDAV_URL = "webdav_url"
    private const val KEY_WEBDAV_USERNAME = "webdav_username"
    private const val KEY_WEBDAV_PASSWORD = "webdav_password"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isAutoEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO_ENABLED, false)

    fun setAutoEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_ENABLED, enabled).apply()
        notifyUpdated()
    }

    fun intervalDays(context: Context): Int = prefs(context).getInt(KEY_INTERVAL_DAYS, INTERVAL_3_DAYS)

    fun setIntervalDays(context: Context, days: Int) {
        prefs(context).edit().putInt(KEY_INTERVAL_DAYS, days.coerceIn(1, 7)).apply()
        notifyUpdated()
    }

    fun path(context: Context): String {
        val saved = prefs(context).getString(KEY_PATH, null)?.takeIf { it.isNotBlank() } ?: return DEFAULT_PATH
        return if (saved == LEGACY_DEFAULT_PATH) DEFAULT_PATH else saved
    }

    fun setPath(context: Context, path: String) {
        prefs(context).edit().putString(KEY_PATH, path.trim().ifBlank { DEFAULT_PATH }).apply()
        notifyUpdated()
    }

    fun lastAutoBackupAt(context: Context): Long = prefs(context).getLong(KEY_LAST_AUTO, 0L)

    fun setLastAutoBackupAt(context: Context, timestamp: Long) {
        prefs(context).edit().putLong(KEY_LAST_AUTO, timestamp).apply()
        notifyUpdated()
    }

    fun scopeCustom(context: Context): Boolean = prefs(context).getBoolean(KEY_SCOPE_CUSTOM, true)

    fun setScopeCustom(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SCOPE_CUSTOM, enabled).apply()
        notifyUpdated()
    }

    fun scopePlatform(context: Context): Boolean = prefs(context).getBoolean(KEY_SCOPE_PLATFORM, true)

    fun setScopePlatform(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SCOPE_PLATFORM, enabled).apply()
        notifyUpdated()
    }

    fun scopeFavorites(context: Context): Boolean = prefs(context).getBoolean(KEY_SCOPE_FAVORITES, true)

    fun setScopeFavorites(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SCOPE_FAVORITES, enabled).apply()
        notifyUpdated()
    }

    fun scopeSettings(context: Context): Boolean = prefs(context).getBoolean(KEY_SCOPE_SETTINGS, true)

    fun setScopeSettings(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SCOPE_SETTINGS, enabled).apply()
        notifyUpdated()
    }

    fun scopeSources(context: Context): Boolean = prefs(context).getBoolean(KEY_SCOPE_SOURCES, true)

    fun setScopeSources(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SCOPE_SOURCES, enabled).apply()
        notifyUpdated()
    }

    fun webdavUrl(context: Context): String = prefs(context).getString(KEY_WEBDAV_URL, "").orEmpty()

    fun webdavUsername(context: Context): String = prefs(context).getString(KEY_WEBDAV_USERNAME, "").orEmpty()

    fun webdavPassword(context: Context): String = prefs(context).getString(KEY_WEBDAV_PASSWORD, "").orEmpty()

    fun setWebdav(context: Context, url: String, username: String, password: String) {
        prefs(context).edit()
            .putString(KEY_WEBDAV_URL, url)
            .putString(KEY_WEBDAV_USERNAME, username)
            .putString(KEY_WEBDAV_PASSWORD, password)
            .apply()
        notifyUpdated()
    }

    fun shouldAutoBackup(context: Context): Boolean {
        if (!isAutoEnabled(context)) return false
        val last = lastAutoBackupAt(context)
        val intervalMs = intervalDays(context) * 24L * 60L * 60L * 1000L
        return System.currentTimeMillis() - last >= intervalMs
    }

    private fun notifyUpdated() {
        updated.postValue((updated.value ?: 0) + 1)
    }
}
