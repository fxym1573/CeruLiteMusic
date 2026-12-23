package com.cerulite.music.data

import android.content.Context

/** 已喜欢歌单的 ID 集合，仅本机保存。 */
object FavoritePlaylistStore {
    private const val PREFS_NAME = "favorite_playlists"
    private const val KEY_IDS = "ids"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun get(context: Context): Set<Long> =
        prefs(context).getStringSet(KEY_IDS, emptySet())?.mapNotNull { it.toLongOrNull() }?.toSet()
            ?: emptySet()

    fun contains(context: Context, id: Long): Boolean = get(context).contains(id)

    fun set(context: Context, id: Long, favorite: Boolean) {
        val current = get(context).toMutableSet()
        if (favorite) current += id else current -= id
        prefs(context).edit().putStringSet(KEY_IDS, current.map(Long::toString).toSet()).apply()
    }

    fun toggle(context: Context, id: Long): Boolean {
        val favorite = !contains(context, id)
        set(context, id, favorite)
        return favorite
    }

    fun setAll(context: Context, ids: Set<Long>) {
        prefs(context).edit().putStringSet(KEY_IDS, ids.map(Long::toString).toSet()).apply()
    }

    fun clear(context: Context) = setAll(context, emptySet())
}
