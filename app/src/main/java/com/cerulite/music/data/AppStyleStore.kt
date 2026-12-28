package com.cerulite.music.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 全 App 界面风格。默认风格为原项目外观，另外两套来自 Ardot 视觉方案。 */
enum class AppStyle(
    val key: String,
    val title: String,
    val subtitle: String,
    val isDefault: Boolean = false,
) {
    ORIGINAL("original", "默认", "清爽天蓝 · 经典外观", true),
    VIBRANT("vibrant", "活力渐变风", "橙粉紫渐变 · 明亮活力"),
    GLASS("glass", "玻璃拟态风", "深紫蓝磨砂 · 通透层次");

    companion object {
        fun fromKey(key: String?): AppStyle = entries.firstOrNull { it.key == key } ?: ORIGINAL
    }
}

object AppStyleStore {
    private const val PREF_NAME = "cerulite_appearance"
    private const val KEY_STYLE = "app_style"
    private const val KEY_THEME_MODE = "theme_mode"

    const val THEME_AUTO = 0
    const val THEME_LIGHT = 1
    const val THEME_DARK = 2

    private val _style = MutableStateFlow(AppStyle.ORIGINAL)
    private val _themeMode = MutableStateFlow(THEME_AUTO)
    @Volatile private var initialized = false

    fun state(context: Context): StateFlow<AppStyle> {
        if (!initialized) {
            synchronized(this) {
                if (!initialized) {
                    _style.value = AppStyle.fromKey(prefs(context).getString(KEY_STYLE, null))
                    _themeMode.value = readThemeMode(context)
                    initialized = true
                }
            }
        }
        return _style.asStateFlow()
    }

    fun themeModeState(context: Context): StateFlow<Int> {
        state(context)
        return _themeMode.asStateFlow()
    }

    fun get(context: Context): AppStyle = state(context).value

    fun set(context: Context, style: AppStyle) {
        prefs(context).edit().putString(KEY_STYLE, style.key).apply()
        _style.value = style
    }

    fun getThemeMode(context: Context): Int {
        state(context)
        return _themeMode.value
    }

    fun setThemeMode(context: Context, mode: Int) {
        val value = mode.coerceIn(THEME_AUTO, THEME_DARK)
        prefs(context).edit().putInt(KEY_THEME_MODE, value).apply()
        _themeMode.value = value
    }

    /** 备份恢复后同步当前进程中的界面风格与主题模式。 */
    fun refresh(context: Context) {
        _style.value = AppStyle.fromKey(prefs(context).getString(KEY_STYLE, null))
        _themeMode.value = readThemeMode(context)
    }

    private fun readThemeMode(context: Context): Int =
        prefs(context).getInt(KEY_THEME_MODE, THEME_AUTO).coerceIn(THEME_AUTO, THEME_DARK)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
}
