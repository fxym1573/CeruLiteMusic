package com.cerulite.music.data

import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.lifecycle.MutableLiveData
import com.cerulite.music.ui.theme.currentBrandArgb
import java.io.File

object PlayerSettings {
    private const val PREFS_NAME = "player_settings"
    private const val KEY_LYRIC_MODE = "lyric_display_mode"
    private const val KEY_PLAYBACK_CACHE_ENABLED = "playback_cache_enabled"
    private const val KEY_PLAYBACK_CACHE_LIMIT = "playback_cache_limit_bytes"
    private const val KEY_PLAYBACK_CACHE_LOCATION = "playback_cache_location"
    private const val KEY_PLAYBACK_CACHE_QUALITY = "playback_cache_quality_limit"
    private const val KEY_PLAYBACK_CACHE_DIR_URI = "playback_cache_dir_uri"
    private const val KEY_PLAYBACK_CACHE_DIR_LABEL = "playback_cache_dir_label"
    private const val KEY_PLAYBACK_CACHE_PATH = "playback_cache_path"
    private const val KEY_NEXT_SONG_PRELOAD = "next_song_preload"
    private const val KEY_LOCAL_SCAN_MODE = "local_scan_mode"
    private const val KEY_LOCAL_SONG_SORT_MODE = "local_song_sort_mode"
    private const val KEY_LOCAL_HIDDEN_PATHS = "local_hidden_paths"
    private const val KEY_FFMPEG_ENABLED = "ffmpeg_enabled"
    private const val KEY_SEARCH_MAX_PAGES = "search_max_pages"
    private const val KEY_DESKTOP_LYRIC_ENABLED = "desktop_lyric_enabled"
    private const val KEY_DESKTOP_LYRIC_UNLOCKED = "desktop_lyric_unlocked"
    private const val KEY_DESKTOP_LYRIC_OFFSET_X = "desktop_lyric_offset_x"
    private const val KEY_DESKTOP_LYRIC_OFFSET_Y = "desktop_lyric_offset_y"
    private const val KEY_DESKTOP_LYRIC_TRANSLATE = "desktop_lyric_translate"
    private const val KEY_DESKTOP_LYRIC_SIZE = "desktop_lyric_size"
    private const val KEY_DESKTOP_LYRIC_MAX_LINES = "desktop_lyric_max_lines"
    private const val KEY_DESKTOP_LYRIC_DELAY = "desktop_lyric_delay"
    private const val KEY_DESKTOP_LYRIC_ALPHA = "desktop_lyric_alpha"
    private const val KEY_DESKTOP_LYRIC_COLOR = "desktop_lyric_color"
    private const val KEY_DESKTOP_LYRIC_BG_COLOR = "desktop_lyric_bg_color"
    private const val KEY_FADE_ENABLED = "fade_enabled"
    private const val KEY_FADE_DURATION = "fade_duration_ms"
    private const val KEY_GAPLESS_ENABLED = "gapless_enabled"
    private const val KEY_PLAYER_LYRIC_SIZE = "player_lyric_size"
    private const val KEY_PLAYER_TRANSLATION_SIZE = "player_translation_size"
    private const val KEY_PLAYER_LYRIC_DELAY = "player_lyric_delay"
    private const val KEY_CUSTOM_COVER_ENABLED = "custom_cover_enabled"
    private const val KEY_CUSTOM_COVER_URI = "custom_cover_uri"
    private const val KEY_AUTO_PAUSE_ON_OTHER_AUDIO = "auto_pause_on_other_audio"
    const val LYRIC_MODE_WORD = "word"
    const val LYRIC_MODE_LINE = "line"
    const val CACHE_LOCATION_INTERNAL = "internal"
    const val CACHE_LOCATION_EXTERNAL = "external"
    const val PRELOAD_OFF = 0
    const val PRELOAD_WIFI_ONLY = 1
    const val PRELOAD_ALWAYS = 2
    const val SCAN_MODE_BACKGROUND = 0
    const val SCAN_MODE_FULL = 1
    const val CACHE_QUALITY_UNLIMITED = "unlimited"
    const val DEFAULT_PLAYBACK_CACHE_QUALITY = "flac"
    const val DEFAULT_PLAYBACK_CACHE_PATH = "Download/CeruLiteMusic/cache"
    const val DEFAULT_PLAYBACK_CACHE_LIMIT_BYTES = 3L * 1024L * 1024L * 1024L
    const val DEFAULT_SEARCH_MAX_PAGES = 3
    const val DEFAULT_DESKTOP_LYRIC_SIZE = 19f
    const val DEFAULT_DESKTOP_LYRIC_MAX_LINES = 1f
    const val DEFAULT_DESKTOP_LYRIC_DELAY = 0f
    const val DEFAULT_DESKTOP_LYRIC_ALPHA = 40f
    const val DEFAULT_DESKTOP_LYRIC_BG_COLOR = 0xFF000000.toInt()
    const val DEFAULT_FADE_DURATION_MS = 800
    const val MIN_FADE_DURATION_MS = 200
    const val MAX_FADE_DURATION_MS = 5_000
    const val DEFAULT_PLAYER_LYRIC_SIZE = 16f
    const val DEFAULT_PLAYER_TRANSLATION_SIZE = 15f
    const val DEFAULT_PLAYER_LYRIC_DELAY = 0f

    /** 文字颜色预设；null 表示跟随主题色。前 5 项同时用于桌面歌词卡片的快捷调色行。 */
    val DESKTOP_LYRIC_TEXT_COLOR_PRESETS: List<Int?> = listOf(
        null,
        0xFF02B02C.toInt(),
        0xFFFFFFFF.toInt(),
        0xFF111111.toInt(),
        0xFFFF5252.toInt(),
        0xFF3F7FE0.toInt(),
        0xFFFFC107.toInt(),
        0xFF9B59B6.toInt(),
        0xFF00BCD4.toInt(),
    )

    val lyricMode = MutableLiveData(LYRIC_MODE_WORD)
    val searchMaxPages = MutableLiveData(DEFAULT_SEARCH_MAX_PAGES)
    val desktopLyricEnabled = MutableLiveData(false)
    val desktopLyricUnlocked = MutableLiveData(true)
    val fadeEnabled = MutableLiveData(true)
    val gaplessEnabled = MutableLiveData(true)
    val playerLyricSize = MutableLiveData(DEFAULT_PLAYER_LYRIC_SIZE)
    val playerTranslationSize = MutableLiveData(DEFAULT_PLAYER_TRANSLATION_SIZE)
    val playerLyricDelay = MutableLiveData(DEFAULT_PLAYER_LYRIC_DELAY)
    val customCoverEnabled = MutableLiveData(false)
    val customCoverUri = MutableLiveData<String?>(null)
    private var loaded = false

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        lyricMode.value = prefs(context).getString(KEY_LYRIC_MODE, LYRIC_MODE_WORD) ?: LYRIC_MODE_WORD
        searchMaxPages.value = prefs(context).getInt(KEY_SEARCH_MAX_PAGES, DEFAULT_SEARCH_MAX_PAGES)
            .coerceIn(1, 100)
        desktopLyricEnabled.value = prefs(context).getBoolean(KEY_DESKTOP_LYRIC_ENABLED, false)
        desktopLyricUnlocked.value = prefs(context).getBoolean(KEY_DESKTOP_LYRIC_UNLOCKED, true)
        fadeEnabled.value = prefs(context).getBoolean(KEY_FADE_ENABLED, true)
        gaplessEnabled.value = prefs(context).getBoolean(KEY_GAPLESS_ENABLED, true)
        playerLyricSize.value = playerLyricSize(context)
        playerTranslationSize.value = playerTranslationSize(context)
        playerLyricDelay.value = playerLyricDelay(context)
        customCoverEnabled.value = prefs(context).getBoolean(KEY_CUSTOM_COVER_ENABLED, false)
        customCoverUri.value = prefs(context).getString(KEY_CUSTOM_COVER_URI, null)
    }

    fun getLyricMode(context: Context): String {
        ensureLoaded(context)
        return lyricMode.value ?: LYRIC_MODE_WORD
    }

    fun setLyricMode(context: Context, mode: String) {
        ensureLoaded(context)
        prefs(context).edit().putString(KEY_LYRIC_MODE, mode).apply()
        lyricMode.value = mode
    }

    fun getSearchMaxPages(context: Context): Int {
        ensureLoaded(context)
        return searchMaxPages.value ?: DEFAULT_SEARCH_MAX_PAGES
    }

    fun setSearchMaxPages(context: Context, pages: Int) {
        ensureLoaded(context)
        val value = pages.coerceIn(1, 100)
        prefs(context).edit().putInt(KEY_SEARCH_MAX_PAGES, value).apply()
        searchMaxPages.value = value
    }

    fun isWordMode(context: Context): Boolean = getLyricMode(context) == LYRIC_MODE_WORD

    fun isFFmpegEnabled(context: Context): Boolean = true

    fun setFFmpegEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_FFMPEG_ENABLED, enabled).apply()
    }

    fun isFadeEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_FADE_ENABLED, true)

    fun setFadeEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_FADE_ENABLED, enabled).apply()
        fadeEnabled.postValue(enabled)
    }

    fun fadeDurationMs(context: Context): Int =
        prefs(context).getInt(KEY_FADE_DURATION, DEFAULT_FADE_DURATION_MS)
            .coerceIn(MIN_FADE_DURATION_MS, MAX_FADE_DURATION_MS)

    fun setFadeDurationMs(context: Context, durationMs: Int) {
        prefs(context).edit()
            .putInt(KEY_FADE_DURATION, durationMs.coerceIn(MIN_FADE_DURATION_MS, MAX_FADE_DURATION_MS))
            .apply()
    }

    fun isGaplessEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_GAPLESS_ENABLED, true)

    fun setGaplessEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_GAPLESS_ENABLED, enabled).apply()
        gaplessEnabled.postValue(enabled)
    }

    fun playerLyricSize(context: Context): Float =
        prefs(context).getFloat(KEY_PLAYER_LYRIC_SIZE, DEFAULT_PLAYER_LYRIC_SIZE).coerceIn(10f, 30f)

    fun setPlayerLyricSize(context: Context, value: Float) {
        prefs(context).edit().putFloat(KEY_PLAYER_LYRIC_SIZE, value.coerceIn(10f, 30f)).apply()
        playerLyricSize.postValue(value)
    }

    fun playerTranslationSize(context: Context): Float =
        prefs(context).getFloat(KEY_PLAYER_TRANSLATION_SIZE, DEFAULT_PLAYER_TRANSLATION_SIZE).coerceIn(12f, 24f)

    fun setPlayerTranslationSize(context: Context, value: Float) {
        prefs(context).edit().putFloat(KEY_PLAYER_TRANSLATION_SIZE, value.coerceIn(12f, 24f)).apply()
        playerTranslationSize.postValue(value)
    }

    fun playerLyricDelay(context: Context): Float =
        prefs(context).getFloat(KEY_PLAYER_LYRIC_DELAY, DEFAULT_PLAYER_LYRIC_DELAY).coerceIn(-2f, 2f)

    fun setPlayerLyricDelay(context: Context, value: Float) {
        prefs(context).edit().putFloat(KEY_PLAYER_LYRIC_DELAY, value.coerceIn(-2f, 2f)).apply()
        playerLyricDelay.postValue(value)
    }

    fun isCustomCoverEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CUSTOM_COVER_ENABLED, false)

    fun setCustomCoverEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_CUSTOM_COVER_ENABLED, enabled).apply()
        customCoverEnabled.postValue(enabled)
    }

    fun customCoverUri(context: Context): String? =
        prefs(context).getString(KEY_CUSTOM_COVER_URI, null)

    fun setCustomCoverUri(context: Context, uri: String?) {
        prefs(context).edit().putString(KEY_CUSTOM_COVER_URI, uri).apply()
        customCoverUri.postValue(uri)
    }

    fun isAutoPauseOnOtherAudio(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_PAUSE_ON_OTHER_AUDIO, true)

    fun setAutoPauseOnOtherAudio(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_PAUSE_ON_OTHER_AUDIO, enabled).apply()
    }

    fun isPlaybackCacheEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PLAYBACK_CACHE_ENABLED, false)

    fun setPlaybackCacheEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_PLAYBACK_CACHE_ENABLED, enabled).apply()
    }

    fun getNextSongPreloadMode(context: Context): Int =
        prefs(context).getInt(KEY_NEXT_SONG_PRELOAD, PRELOAD_WIFI_ONLY)
            .coerceIn(PRELOAD_OFF, PRELOAD_ALWAYS)

    fun setNextSongPreloadMode(context: Context, mode: Int) {
        prefs(context).edit().putInt(KEY_NEXT_SONG_PRELOAD, mode.coerceIn(PRELOAD_OFF, PRELOAD_ALWAYS)).apply()
    }

    fun getLocalScanMode(context: Context): Int =
        prefs(context).getInt(KEY_LOCAL_SCAN_MODE, SCAN_MODE_BACKGROUND)
            .coerceIn(SCAN_MODE_BACKGROUND, SCAN_MODE_FULL)

    fun setLocalScanMode(context: Context, mode: Int) {
        prefs(context).edit().putInt(KEY_LOCAL_SCAN_MODE, mode.coerceIn(SCAN_MODE_BACKGROUND, SCAN_MODE_FULL)).apply()
    }

    fun getLocalSongSortMode(context: Context): SongSortMode {
        val name = prefs(context).getString(KEY_LOCAL_SONG_SORT_MODE, null) ?: return SongSortMode.DATE_DESC
        return runCatching { SongSortMode.valueOf(name) }.getOrNull()
            ?.takeIf { it in SongSort.LOCAL_MODES }
            ?: SongSortMode.DATE_DESC
    }

    fun setLocalSongSortMode(context: Context, mode: SongSortMode) {
        prefs(context).edit().putString(KEY_LOCAL_SONG_SORT_MODE, mode.name).apply()
    }

    /** 从本地列表移除（不删除源文件）时记录的路径，避免下次扫描重新出现。 */
    fun getLocalHiddenPaths(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_LOCAL_HIDDEN_PATHS, emptySet()).orEmpty()

    fun hideLocalPath(context: Context, path: String) {
        val key = path.trim().lowercase(java.util.Locale.ROOT)
        if (key.isBlank()) return
        prefs(context).edit().apply {
            val current = getLocalHiddenPaths(context).toMutableSet()
            current.add(key)
            putStringSet(KEY_LOCAL_HIDDEN_PATHS, current)
            apply()
        }
    }

    fun getPlaybackCacheLimitBytes(context: Context): Long =
        prefs(context).getLong(KEY_PLAYBACK_CACHE_LIMIT, DEFAULT_PLAYBACK_CACHE_LIMIT_BYTES)

    fun setPlaybackCacheLimitBytes(context: Context, bytes: Long) {
        prefs(context).edit().putLong(KEY_PLAYBACK_CACHE_LIMIT, bytes).apply()
    }

    fun getPlaybackCacheLocation(context: Context): String =
        prefs(context).getString(KEY_PLAYBACK_CACHE_LOCATION, CACHE_LOCATION_INTERNAL) ?: CACHE_LOCATION_INTERNAL

    fun setPlaybackCacheLocation(context: Context, location: String) {
        prefs(context).edit().putString(KEY_PLAYBACK_CACHE_LOCATION, location).apply()
    }

    fun getPlaybackCacheQualityLimit(context: Context): String =
        prefs(context).getString(KEY_PLAYBACK_CACHE_QUALITY, DEFAULT_PLAYBACK_CACHE_QUALITY)
            ?: DEFAULT_PLAYBACK_CACHE_QUALITY

    fun setPlaybackCacheQualityLimit(context: Context, quality: String) {
        prefs(context).edit().putString(KEY_PLAYBACK_CACHE_QUALITY, quality).apply()
    }

    fun getPlaybackCacheDirUri(context: Context): String =
        prefs(context).getString(KEY_PLAYBACK_CACHE_DIR_URI, "").orEmpty()

    fun getPlaybackCachePath(context: Context): String =
        prefs(context).getString(KEY_PLAYBACK_CACHE_PATH, "").orEmpty()

    fun defaultPlaybackCachePath(context: Context): String =
        File(Environment.getExternalStorageDirectory(), DEFAULT_PLAYBACK_CACHE_PATH).absolutePath

    fun getPlaybackCacheDirLabel(context: Context): String {
        val path = getPlaybackCachePath(context)
        if (path.isNotBlank()) return path
        return prefs(context).getString(KEY_PLAYBACK_CACHE_DIR_LABEL, "").orEmpty().ifBlank {
            defaultPlaybackCachePath(context)
        }
    }

    fun setPlaybackCachePath(context: Context, path: String) {
        prefs(context).edit()
            .putString(KEY_PLAYBACK_CACHE_PATH, path)
            .putString(KEY_PLAYBACK_CACHE_DIR_URI, "")
            .putString(KEY_PLAYBACK_CACHE_DIR_LABEL, path)
            .apply()
    }

    fun setPlaybackCacheDir(context: Context, uri: Uri) {
        prefs(context).edit()
            .putString(KEY_PLAYBACK_CACHE_PATH, "")
            .putString(KEY_PLAYBACK_CACHE_DIR_URI, uri.toString())
            .putString(KEY_PLAYBACK_CACHE_DIR_LABEL, readableDirUri(uri))
            .apply()
    }

    fun resetPlaybackCacheDir(context: Context) {
        prefs(context).edit()
            .putString(KEY_PLAYBACK_CACHE_PATH, "")
            .putString(KEY_PLAYBACK_CACHE_DIR_URI, "")
            .putString(KEY_PLAYBACK_CACHE_DIR_LABEL, "")
            .apply()
    }

    private fun readableDirUri(uri: Uri): String = runCatching {
        val decoded = Uri.decode(uri.toString())
        decoded
            .removePrefix("content://com.android.externalstorage.documents/tree/")
            .replace(':', '/')
            .ifBlank { "已选择目录" }
    }.getOrDefault("已选择目录")

    fun isDesktopLyricEnabled(context: Context): Boolean {
        ensureLoaded(context)
        return desktopLyricEnabled.value ?: false
    }

    fun setDesktopLyricEnabled(context: Context, enabled: Boolean) {
        ensureLoaded(context)
        prefs(context).edit().putBoolean(KEY_DESKTOP_LYRIC_ENABLED, enabled).apply()
        desktopLyricEnabled.value = enabled
    }

    fun isDesktopLyricUnlocked(context: Context): Boolean {
        ensureLoaded(context)
        return desktopLyricUnlocked.value ?: true
    }

    fun setDesktopLyricUnlocked(context: Context, unlocked: Boolean) {
        ensureLoaded(context)
        prefs(context).edit().putBoolean(KEY_DESKTOP_LYRIC_UNLOCKED, unlocked).apply()
        desktopLyricUnlocked.value = unlocked
    }

    /** 桌面歌词悬浮窗拖动位置（单位 dp，相对 Gravity.BOTTOM|CENTER_HORIZONTAL）。 */
    fun desktopLyricOffsetX(context: Context): Float =
        prefs(context).getFloat(KEY_DESKTOP_LYRIC_OFFSET_X, 0f)

    fun desktopLyricOffsetY(context: Context): Float =
        prefs(context).getFloat(KEY_DESKTOP_LYRIC_OFFSET_Y, 108f)

    fun setDesktopLyricOffset(context: Context, offsetXDp: Float, offsetYDp: Float) {
        prefs(context).edit()
            .putFloat(KEY_DESKTOP_LYRIC_OFFSET_X, offsetXDp)
            .putFloat(KEY_DESKTOP_LYRIC_OFFSET_Y, offsetYDp)
            .apply()
    }

    fun isDesktopLyricTranslate(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DESKTOP_LYRIC_TRANSLATE, true)

    fun setDesktopLyricTranslate(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_DESKTOP_LYRIC_TRANSLATE, enabled).apply()
    }

    fun desktopLyricSize(context: Context): Float =
        prefs(context).getFloat(KEY_DESKTOP_LYRIC_SIZE, DEFAULT_DESKTOP_LYRIC_SIZE)

    fun setDesktopLyricSize(context: Context, value: Float) {
        prefs(context).edit().putFloat(KEY_DESKTOP_LYRIC_SIZE, value.coerceIn(desktopLyricSizeRange)).apply()
    }

    fun desktopLyricMaxLines(context: Context): Int =
        prefs(context).getFloat(KEY_DESKTOP_LYRIC_MAX_LINES, DEFAULT_DESKTOP_LYRIC_MAX_LINES).toInt().coerceIn(1, 20)

    fun setDesktopLyricMaxLines(context: Context, value: Float) {
        prefs(context).edit().putFloat(KEY_DESKTOP_LYRIC_MAX_LINES, value.coerceIn(1f, 20f)).apply()
    }

    fun desktopLyricDelay(context: Context): Float =
        prefs(context).getFloat(KEY_DESKTOP_LYRIC_DELAY, DEFAULT_DESKTOP_LYRIC_DELAY)

    fun setDesktopLyricDelay(context: Context, value: Float) {
        prefs(context).edit().putFloat(KEY_DESKTOP_LYRIC_DELAY, value).apply()
    }

    fun desktopLyricAlpha(context: Context): Float =
        prefs(context).getFloat(KEY_DESKTOP_LYRIC_ALPHA, DEFAULT_DESKTOP_LYRIC_ALPHA)

    fun setDesktopLyricAlpha(context: Context, value: Float) {
        prefs(context).edit().putFloat(KEY_DESKTOP_LYRIC_ALPHA, value).apply()
    }

    /** 未自定义文字颜色时跟随当前 App 主题色，切换主题后自动同步。 */
    fun desktopLyricColor(context: Context): Int {
        val p = prefs(context)
        return if (p.contains(KEY_DESKTOP_LYRIC_COLOR)) {
            p.getInt(KEY_DESKTOP_LYRIC_COLOR, currentBrandArgb(context))
        } else {
            currentBrandArgb(context)
        }
    }

    fun setDesktopLyricColor(context: Context, color: Int) {
        prefs(context).edit().putInt(KEY_DESKTOP_LYRIC_COLOR, color).apply()
    }

    /** 恢复「跟随主题色」。 */
    fun resetDesktopLyricColor(context: Context) {
        prefs(context).edit().remove(KEY_DESKTOP_LYRIC_COLOR).apply()
    }

    /** 当前文字颜色对应的预设下标；-1 表示自定义颜色。 */
    fun desktopLyricColorPresetIndex(context: Context): Int {
        val p = prefs(context)
        if (!p.contains(KEY_DESKTOP_LYRIC_COLOR)) return 0
        val current = p.getInt(KEY_DESKTOP_LYRIC_COLOR, currentBrandArgb(context))
        return DESKTOP_LYRIC_TEXT_COLOR_PRESETS.indexOfFirst { it == current }
    }

    /** 应用文字颜色预设（含「跟随主题色」），与设置页颜色选择器共用数据源。 */
    fun applyDesktopLyricColorPreset(context: Context, index: Int) {
        if (index !in DESKTOP_LYRIC_TEXT_COLOR_PRESETS.indices) return
        val preset = DESKTOP_LYRIC_TEXT_COLOR_PRESETS[index]
        if (preset == null) resetDesktopLyricColor(context) else setDesktopLyricColor(context, preset)
    }

    /** 桌面歌词卡片上的 A+ / A- 与设置页字号滑块共用同一范围。 */
    val desktopLyricSizeRange: ClosedFloatingPointRange<Float> = 4f..60f

    fun adjustDesktopLyricSize(context: Context, delta: Float) {
        val next = (desktopLyricSize(context) + delta).coerceIn(desktopLyricSizeRange)
        setDesktopLyricSize(context, next)
    }

    fun desktopLyricBgColor(context: Context): Int =
        prefs(context).getInt(KEY_DESKTOP_LYRIC_BG_COLOR, DEFAULT_DESKTOP_LYRIC_BG_COLOR)

    fun setDesktopLyricBgColor(context: Context, color: Int) {
        prefs(context).edit().putInt(KEY_DESKTOP_LYRIC_BG_COLOR, color).apply()
    }

    fun qualityRank(value: String?): Int = when (value?.lowercase()) {
        "32k" -> 1
        "64k", "aac_164" -> 2
        "128k", "standard" -> 3
        "192k", "bili192" -> 4
        "256k" -> 5
        "320k", "exhigh", "hq", "aac_224", "mp3_32" -> 6
        "flac", "lossless", "ape", "wav", "clear" -> 7
        "flac24bit", "flac32bit" -> 8
        "hires" -> 9
        "atmos", "atmos_plus", "dolby", "sur", "sky", "jyeffect", "jyeffect_sur" -> 10
        "master", "jymaster", "vinyl" -> 11
        else -> 0
    }
}
