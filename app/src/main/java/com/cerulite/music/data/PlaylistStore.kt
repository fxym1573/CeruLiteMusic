package com.cerulite.music.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class PlaylistStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "cerumusic.db", null, 3) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE playlists (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, created_at INTEGER NOT NULL, origin TEXT NOT NULL DEFAULT '')")
        db.execSQL("CREATE TABLE playlist_songs (playlist_id INTEGER NOT NULL, song_id INTEGER NOT NULL, position INTEGER NOT NULL, PRIMARY KEY (playlist_id, song_id))")
        db.execSQL("CREATE TABLE imported_songs (id INTEGER PRIMARY KEY, data TEXT NOT NULL)")
        db.execSQL("INSERT INTO playlists (id, name, created_at, origin) VALUES (?, ?, ?, ?)", arrayOf(FAVORITES_ID.toString(), "我喜欢的音乐", System.currentTimeMillis().toString(), ORIGIN_SELF))
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("CREATE TABLE IF NOT EXISTS imported_songs (id INTEGER PRIMARY KEY, data TEXT NOT NULL)")
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE playlists ADD COLUMN origin TEXT NOT NULL DEFAULT ''")
        }
    }

    fun saveImportedSong(id: Long, data: String) {
        writableDatabase.execSQL(
            "INSERT OR REPLACE INTO imported_songs (id, data) VALUES (?, ?)",
            arrayOf(id.toString(), data),
        )
    }

    fun importedSong(id: Long): String? =
        readableDatabase.rawQuery("SELECT data FROM imported_songs WHERE id = ?", arrayOf(id.toString())).use { cursor ->
            if (cursor.moveToNext()) cursor.getString(0) else null
        }

    fun importedSongs(): Map<Long, String> =
        readableDatabase.rawQuery("SELECT id, data FROM imported_songs", null).use { cursor ->
            val result = mutableMapOf<Long, String>()
            while (cursor.moveToNext()) result[cursor.getLong(0)] = cursor.getString(1)
            result
        }

    fun playlistCreatedAt(id: Long): Long =
        readableDatabase.rawQuery("SELECT created_at FROM playlists WHERE id = ?", arrayOf(id.toString())).use { cursor ->
            if (cursor.moveToNext()) cursor.getLong(0) else System.currentTimeMillis()
        }

    fun clearPlaylistsExceptFavorites() {
        writableDatabase.delete("playlist_songs", "playlist_id != ?", arrayOf(FAVORITES_ID.toString()))
        writableDatabase.delete("playlists", "id != ?", arrayOf(FAVORITES_ID.toString()))
    }

    fun clearFavorites() {
        writableDatabase.delete("playlist_songs", "playlist_id = ?", arrayOf(FAVORITES_ID.toString()))
    }

    fun playlists(): List<Playlist> {
        val sql = "SELECT p.id, p.name, COUNT(s.song_id), p.origin FROM playlists p " +
            "LEFT JOIN playlist_songs s ON s.playlist_id = p.id " +
            "GROUP BY p.id ORDER BY (p.id = ?) DESC, p.id ASC"
        return readableDatabase.rawQuery(sql, arrayOf(FAVORITES_ID.toString())).use { cursor ->
            val result = mutableListOf<Playlist>()
            while (cursor.moveToNext()) {
                result += Playlist(
                    id = cursor.getLong(0),
                    name = cursor.getString(1),
                    count = cursor.getInt(2),
                    origin = cursor.getString(3).orEmpty(),
                )
            }
            result
        }
    }

    fun findPlaylists(name: String, origin: String): List<Long> =
        readableDatabase.rawQuery(
            "SELECT id FROM playlists WHERE name = ? AND origin = ? ORDER BY id ASC",
            arrayOf(name, origin),
        ).use { cursor ->
            val result = mutableListOf<Long>()
            while (cursor.moveToNext()) result += cursor.getLong(0)
            result
        }

    fun create(name: String, origin: String = ""): Long {
        val values = android.content.ContentValues().apply {
            put("name", name)
            put("created_at", System.currentTimeMillis())
            put("origin", origin)
        }
        return writableDatabase.insert("playlists", null, values)
    }

    fun rename(id: Long, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        writableDatabase.execSQL(
            "UPDATE playlists SET name = ? WHERE id = ?",
            arrayOf(trimmed, id.toString()),
        )
    }

    fun delete(id: Long) {
        if (id == FAVORITES_ID) return
        writableDatabase.delete("playlists", "id = ?", arrayOf(id.toString()))
        writableDatabase.delete("playlist_songs", "playlist_id = ?", arrayOf(id.toString()))
    }

    fun songs(playlistId: Long): List<Long> {
        return readableDatabase.rawQuery(
            "SELECT song_id FROM playlist_songs WHERE playlist_id = ? ORDER BY position ASC",
            arrayOf(playlistId.toString()),
        ).use { cursor ->
            val result = mutableListOf<Long>()
            while (cursor.moveToNext()) result += cursor.getLong(0)
            result
        }
    }

    fun add(playlistId: Long, songId: Long) {
        val next = readableDatabase.rawQuery(
            "SELECT COALESCE(MAX(position) + 1, 0) FROM playlist_songs WHERE playlist_id = ?",
            arrayOf(playlistId.toString()),
        ).use { if (it.moveToNext()) it.getInt(0) else 0 }
        writableDatabase.execSQL(
            "INSERT OR IGNORE INTO playlist_songs (playlist_id, song_id, position) VALUES (?, ?, ?)",
            arrayOf(playlistId.toString(), songId.toString(), next.toString()),
        )
    }

    fun remove(playlistId: Long, songId: Long) {
        writableDatabase.delete("playlist_songs", "playlist_id = ? AND song_id = ?", arrayOf(playlistId.toString(), songId.toString()))
    }

    fun contains(playlistId: Long, songId: Long): Boolean {
        return readableDatabase.rawQuery(
            "SELECT 1 FROM playlist_songs WHERE playlist_id = ? AND song_id = ?",
            arrayOf(playlistId.toString(), songId.toString()),
        ).use { it.moveToNext() }
    }

    companion object {
        const val FAVORITES_ID = 1L
        // 手动新建/队列导入的歌单标记为 self，平台导入的歌单标记为 imported:<provider1,provider2>
        const val ORIGIN_SELF = "self"
        const val ORIGIN_IMPORTED_PREFIX = "imported:"
    }
}
