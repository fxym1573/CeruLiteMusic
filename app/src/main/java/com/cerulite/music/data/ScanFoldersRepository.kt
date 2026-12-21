package com.cerulite.music.data

import android.content.Context
import android.content.Intent
import android.net.Uri

object ScanFoldersRepository {
    private const val PREFS_NAME = "scan_folders"
    private const val KEY_FOLDERS = "folders"

    fun load(context: Context): Set<String> =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getStringSet(KEY_FOLDERS, emptySet()) ?: emptySet()

    fun save(context: Context, folders: Set<String>) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_FOLDERS, folders)
            .apply()
    }

    fun add(context: Context, uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(uri, flags)
        save(context, load(context) + uri.toString())
    }

    fun remove(context: Context, uriString: String) {
        save(context, load(context) - uriString)
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                Uri.parse(uriString),
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
    }
}
