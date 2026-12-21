package com.cerulite.music.data

import android.content.Context
import android.net.Uri

object DownloadSettings {
    private const val PREFS_NAME = "download_settings"
    private const val KEY_DIR_URI = "download_dir_uri"
    private const val KEY_DIR_LABEL = "download_dir_label"
    private const val KEY_EMBED_LYRIC = "embed_lyric"
    private const val KEY_EMBED_COVER = "embed_cover"
    private const val KEY_EXTRA_LYRIC = "extra_lyric"
    private const val KEY_LYRIC_TRANSLATION = "lyric_translation"
    private const val KEY_EXTRA_COVER = "extra_cover"
    private const val KEY_OVERWRITE = "overwrite_same_name"
    private const val KEY_RENAME_MODE = "rename_mode"

    const val RENAME_TITLE_ARTIST = 0
    const val RENAME_ARTIST_TITLE = 1
    const val DEFAULT_DIR_LABEL = "Download/CeruLiteMusic/music"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    data class Values(
        val dirUri: String,
        val dirLabel: String,
        val embedLyric: Boolean,
        val embedCover: Boolean,
        val extraLyric: Boolean,
        val lyricTranslation: Boolean,
        val extraCover: Boolean,
        val overwriteSameName: Boolean,
        val renameMode: Int,
    )

    fun get(context: Context): Values {
        val p = prefs(context)
        return Values(
            dirUri = p.getString(KEY_DIR_URI, "").orEmpty(),
            dirLabel = p.getString(KEY_DIR_LABEL, "").orEmpty().ifBlank { DEFAULT_DIR_LABEL },
            embedLyric = p.getBoolean(KEY_EMBED_LYRIC, true),
            embedCover = p.getBoolean(KEY_EMBED_COVER, true),
            extraLyric = p.getBoolean(KEY_EXTRA_LYRIC, false),
            lyricTranslation = p.getBoolean(KEY_LYRIC_TRANSLATION, true),
            extraCover = p.getBoolean(KEY_EXTRA_COVER, false),
            overwriteSameName = p.getBoolean(KEY_OVERWRITE, true),
            renameMode = p.getInt(KEY_RENAME_MODE, RENAME_TITLE_ARTIST),
        )
    }

    fun setDownloadDir(context: Context, uri: Uri) {
        prefs(context).edit()
            .putString(KEY_DIR_URI, uri.toString())
            .putString(KEY_DIR_LABEL, readableUri(uri))
            .apply()
    }

    fun resetDownloadDir(context: Context) {
        prefs(context).edit()
            .putString(KEY_DIR_URI, "")
            .putString(KEY_DIR_LABEL, DEFAULT_DIR_LABEL)
            .apply()
    }

    fun setEmbedLyric(context: Context, value: Boolean) = putBoolean(context, KEY_EMBED_LYRIC, value)
    fun setEmbedCover(context: Context, value: Boolean) = putBoolean(context, KEY_EMBED_COVER, value)
    fun setExtraLyric(context: Context, value: Boolean) = putBoolean(context, KEY_EXTRA_LYRIC, value)
    fun setLyricTranslation(context: Context, value: Boolean) = putBoolean(context, KEY_LYRIC_TRANSLATION, value)
    fun setExtraCover(context: Context, value: Boolean) = putBoolean(context, KEY_EXTRA_COVER, value)
    fun setOverwriteSameName(context: Context, value: Boolean) = putBoolean(context, KEY_OVERWRITE, value)

    fun setRenameMode(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_RENAME_MODE, value).apply()
    }

    private fun putBoolean(context: Context, key: String, value: Boolean) {
        prefs(context).edit().putBoolean(key, value).apply()
    }

    private fun readableUri(uri: Uri): String {
        val decoded = runCatching { Uri.decode(uri.toString()) }.getOrElse { uri.toString() }
        return decoded
            .removePrefix("content://com.android.externalstorage.documents/tree/")
            .replace(':', '/')
            .ifBlank { "已选择目录" }
    }
}
