package com.cerulite.music.util

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AppLogger {
    const val LEVEL_OFF = 0
    const val LEVEL_ERROR = 1
    const val LEVEL_VERBOSE = 2

    private const val PREFS_NAME = "app_logger"
    private const val KEY_LEVEL = "level"
    private const val LOG_SUBDIR = "CeruLiteMusic/log"
    private const val LOG_FILE_NAME = "log.txt"

    private val ioLock = Any()
    private val logRelativePath = "${Environment.DIRECTORY_DOWNLOADS}/$LOG_SUBDIR/"
    private val logDisplayPath: String by lazy {
        File(environmentDownloadsDir(), "$LOG_SUBDIR/$LOG_FILE_NAME").absolutePath
    }

    fun level(context: Context): Int =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(KEY_LEVEL, LEVEL_OFF)

    fun setLevel(context: Context, value: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putInt(KEY_LEVEL, value).apply()
    }

    fun verbose(context: Context, tag: String, message: String) {
        if (level(context) >= LEVEL_VERBOSE) write(context, "V", tag, message)
    }

    fun error(context: Context, tag: String, message: String, throwable: Throwable? = null) {
        if (level(context) >= LEVEL_ERROR) {
            write(context, "E", tag, message + (throwable?.let { "\n${it.stackTraceToString()}" } ?: ""))
        }
    }

    fun logFilePath(): String = logDisplayPath

    fun logFileSize(context: Context): Long = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val uri = findLogUri(context) ?: return 0L
            val projection = arrayOf(OpenableColumns.SIZE)
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIndex >= 0 && cursor.moveToFirst() && !cursor.isNull(sizeIndex)) {
                    cursor.getLong(sizeIndex)
                } else {
                    0L
                }
            } ?: 0L
        } else {
            legacyLogFile().length()
        }
    } catch (_: Exception) {
        0L
    }

    fun readLog(context: Context): String = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val uri = findLogUri(context) ?: return ""
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        } else {
            val file = legacyLogFile()
            if (file.exists()) file.readText(Charsets.UTF_8) else ""
        }
    } catch (_: Exception) {
        ""
    }

    fun clearLog(context: Context) {
        try {
            synchronized(ioLock) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val resolver = context.contentResolver
                    val uri = findLogUri(context)
                    if (uri == null) {
                        createLogUri(context)
                        return@synchronized
                    }
                    val deleted = try {
                        resolver.delete(uri, null, null) > 0
                    } catch (_: Exception) {
                        false
                    }
                    if (deleted) {
                        createLogUri(context)
                    } else {
                        try {
                            resolver.openOutputStream(uri, "wt")?.use { it.write(ByteArray(0)) }
                        } catch (_: Exception) {
                        }
                        if (readLog(context).isNotBlank()) {
                            try {
                                resolver.delete(uri, null, null)
                            } catch (_: Exception) {
                            }
                            createLogUri(context)
                        }
                    }
                } else {
                    val file = legacyLogFile()
                    file.parentFile?.mkdirs()
                    file.writeText("", Charsets.UTF_8)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun write(context: Context, level: String, tag: String, message: String) {
        try {
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault()).format(Date())
            val line = "[$time] [$level/$tag] $message\n"
            synchronized(ioLock) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val uri = getOrCreateLogUri(context) ?: return@synchronized
                    context.contentResolver.openOutputStream(uri, "wa")?.use {
                        it.write(line.toByteArray(Charsets.UTF_8))
                    }
                } else {
                    val file = legacyLogFile()
                    file.parentFile?.mkdirs()
                    file.appendText(line, Charsets.UTF_8)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun getOrCreateLogUri(context: Context): Uri? = findLogUri(context) ?: createLogUri(context)

    private fun findLogUri(context: Context): Uri? {
        val resolver = context.contentResolver
        val projection = arrayOf(MediaStore.MediaColumns._ID)
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?"
        val selectionArgs = arrayOf(LOG_FILE_NAME, logRelativePath)
        resolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            null,
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            if (cursor.moveToFirst()) {
                return ContentUris.withAppendedId(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    cursor.getLong(idIndex),
                )
            }
        }
        return null
    }

    private fun createLogUri(context: Context): Uri? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, LOG_FILE_NAME)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, logRelativePath)
        }
        return resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
    }

    @Suppress("DEPRECATION")
    private fun environmentDownloadsDir(): File =
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)

    @Suppress("DEPRECATION")
    private fun legacyLogFile(): File =
        File(environmentDownloadsDir(), "$LOG_SUBDIR/$LOG_FILE_NAME")
}
