package com.cerulite.music.util

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log as AndroidLog
import android.provider.OpenableColumns
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AppLogger {
    const val LEVEL_OFF = 0
    const val LEVEL_ERROR = 1
    const val LEVEL_INFO = 2
    const val LEVEL_DEBUG = 3

    private const val PREFS_NAME = "app_logger"
    /** 仅在用户手动选择非「关闭」档位时写入；不存在即默认关闭。 */
    private const val KEY_LEVEL = "level"
    private const val KEY_LEVEL_MIGRATED = "level_v4_migrated"
    private const val KEY_LEVEL_MIGRATED_V3 = "level_v3_migrated"
    private val LEVEL_LABELS = listOf("关闭", "错误", "信息", "调试")
    private const val LOG_SUBDIR = "CeruLiteMusic/log"
    private const val LOG_FILE_NAME = "log.txt"
    private val LOG_FRAGMENT_NAME = Regex("""log \(\d+\)\.txt""")

    private val ioLock = Any()
    private var appContext: Context? = null
    private var activeLogUri: Uri? = null

    /** 在 Application/Activity 启动时绑定全局上下文，供没有 Context 的调用点使用。 */
    fun attach(context: Context) {
        appContext = context.applicationContext
    }
    private val logRelativePath = "${Environment.DIRECTORY_DOWNLOADS}/$LOG_SUBDIR/"
    private val logDisplayPath: String by lazy {
        File(environmentDownloadsDir(), "$LOG_SUBDIR/$LOG_FILE_NAME").absolutePath
    }

    fun level(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        // 旧版自动迁移写入的级别不算用户手动选择，一律回到默认「关闭」
        if (prefs.contains(KEY_LEVEL_MIGRATED) || prefs.contains(KEY_LEVEL_MIGRATED_V3)) {
            prefs.edit()
                .remove(KEY_LEVEL)
                .remove(KEY_LEVEL_MIGRATED)
                .remove(KEY_LEVEL_MIGRATED_V3)
                .apply()
            return LEVEL_OFF
        }
        return prefs.getInt(KEY_LEVEL, LEVEL_OFF).coerceIn(LEVEL_OFF, LEVEL_DEBUG)
    }

    fun setLevel(context: Context, value: Int) {
        val chosen = value.coerceIn(LEVEL_OFF, LEVEL_DEBUG)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .remove(KEY_LEVEL_MIGRATED)
            .remove(KEY_LEVEL_MIGRATED_V3)
            .also { editor ->
                // 选「关闭」不落盘，回到默认状态；只有手动选了其他档位才持久化
                if (chosen == LEVEL_OFF) editor.remove(KEY_LEVEL)
                else editor.putInt(KEY_LEVEL, chosen)
            }
            .apply()
    }

    fun levelLabel(value: Int): String = LEVEL_LABELS.getOrElse(value) { LEVEL_LABELS[0] }

    fun debug(context: Context, tag: String, message: String) {
        log(context, LEVEL_DEBUG, "D", AndroidLog.DEBUG, tag, message)
    }

    fun info(context: Context, tag: String, message: String) {
        log(context, LEVEL_INFO, "I", AndroidLog.INFO, tag, message)
    }

    fun warn(context: Context, tag: String, message: String, throwable: Throwable? = null) {
        // 取消独立警告档后，W 级日志随「错误」档一起输出，文件内仍保留 W 标记便于区分
        log(context, LEVEL_ERROR, "W", AndroidLog.WARN, tag, message, throwable)
    }

    fun error(context: Context, tag: String, message: String, throwable: Throwable? = null) {
        log(context, LEVEL_ERROR, "E", AndroidLog.ERROR, tag, message, throwable)
    }

    fun debug(tag: String, message: String) = appContext?.let { debug(it, tag, message) }
    fun info(tag: String, message: String) = appContext?.let { info(it, tag, message) }
    fun warn(tag: String, message: String, throwable: Throwable? = null) =
        appContext?.let { warn(it, tag, message, throwable) }

    fun error(tag: String, message: String, throwable: Throwable? = null) =
        appContext?.let { error(it, tag, message, throwable) }

    private fun log(
        context: Context,
        minLevel: Int,
        label: String,
        priority: Int,
        tag: String,
        message: String,
        throwable: Throwable? = null,
    ) {
        if (level(context) < minLevel) return
        val full = message + (throwable?.let { "\n${it.stackTraceToString()}" } ?: "")
        AndroidLog.println(priority, tag, full)
        write(context, label, tag, full)
    }

    fun logFilePath(): String = logDisplayPath

    /** 返回可直接用于分享的日志 URI：Q+ 用 MediaStore URI，低版本用 FileProvider。 */
    fun logShareUri(context: Context): Uri? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            currentLogUri(context)
        } else {
            legacyLogFile().takeIf { it.isFile }?.let {
                androidx.core.content.FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    it,
                )
            }
        }
    } catch (_: Exception) {
        null
    }

    fun logFileSize(context: Context): Long = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val uri = currentLogUri(context) ?: return 0L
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
            val uri = currentLogUri(context) ?: return ""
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
                    val uri = activeLogUri ?: findLogUri(context)
                    if (uri != null && writeToUri(context, uri, "", "wt")) {
                        activeLogUri = uri
                        return@synchronized
                    }
                    // 现有记录不可写：清理孤儿记录与历史碎片后重建唯一的 log.txt
                    activeLogUri = null
                    cleanupStaleLogEntries(context)
                    createLogUri(context)?.let { activeLogUri = it }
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
                    val existing = activeLogUri ?: findLogUri(context)
                    if (existing != null && writeToUri(context, existing, line)) {
                        activeLogUri = existing
                        return@synchronized
                    }
                    // 记录存在但磁盘文件丢失/不可写时，MediaStore 会把新插入的 log.txt
                    // 自动改名成 log (1).txt 等副本；先清掉孤儿与历史碎片，再写回唯一文件。
                    activeLogUri = null
                    val recovered = cleanupStaleLogEntries(context)
                    val created = createLogUri(context)
                    if (created != null && writeToUri(context, created, recovered + line)) {
                        activeLogUri = created
                        return@synchronized
                    }
                    // 极端情况下名称仍被占用：复用已有文件追加，绝不逐行新建
                    val fallback = findLatestUsableLogUri(context)
                    if (fallback != null && writeToUri(context, fallback, line)) activeLogUri = fallback
                } else {
                    val file = legacyLogFile()
                    file.parentFile?.mkdirs()
                    file.appendText(line, Charsets.UTF_8)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun writeToUri(
        context: Context,
        uri: Uri,
        text: String,
        mode: String = "wa",
    ): Boolean = try {
        context.contentResolver.openOutputStream(uri, mode)?.use {
            it.write(text.toByteArray(Charsets.UTF_8))
            true
        } ?: false
    } catch (_: Exception) {
        false
    }

    /**
     * 清理日志目录里的孤儿条目（MediaStore 有记录但磁盘文件已丢失）以及本应用
     * 之前因重名自动生成的 log (n).txt 碎片，返回碎片中已有的日志内容以便合并写回。
     */
    private fun cleanupStaleLogEntries(context: Context): String {
        val resolver = context.contentResolver
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.OWNER_PACKAGE_NAME,
        )
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE 'log%'"
        val stale = ArrayList<Pair<Uri, String>>()
        val recovered = StringBuilder()
        resolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            arrayOf(logRelativePath),
            null,
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val ownerIndex = cursor.getColumnIndex(MediaStore.MediaColumns.OWNER_PACKAGE_NAME)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameIndex) ?: continue
                val isMain = name == LOG_FILE_NAME
                val isFragment = LOG_FRAGMENT_NAME.matches(name)
                if (!isMain && !isFragment) continue
                val owner = if (ownerIndex >= 0) cursor.getString(ownerIndex) else null
                val uri = ContentUris.withAppendedId(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    cursor.getLong(idIndex),
                )
                val diskFile = File(environmentDownloadsDir(), "$LOG_SUBDIR/$name")
                // 仅保留属于本应用且真实存在的主日志文件；其余一律视为孤儿/碎片
                if (isMain && owner == context.packageName && diskFile.exists()) continue
                if (isFragment && owner != context.packageName) continue
                stale += uri to name
                runCatching {
                    resolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                }.getOrNull()?.takeIf { it.isNotBlank() }?.let { recovered.append(it) }
            }
        }
        for ((uri, _) in stale) runCatching { resolver.delete(uri, null, null) }
        return recovered.toString()
    }

    private fun findLogUri(context: Context): Uri? {
        val resolver = context.contentResolver
        val projection = arrayOf(MediaStore.MediaColumns._ID)
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?" +
            " AND ${MediaStore.MediaColumns.OWNER_PACKAGE_NAME}=?"
        val selectionArgs = arrayOf(LOG_FILE_NAME, logRelativePath, context.packageName)
        resolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            "${MediaStore.MediaColumns._ID} DESC",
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

    private fun currentLogUri(context: Context): Uri? =
        synchronized(ioLock) { activeLogUri ?: findLogUri(context) ?: findLatestUsableLogUri(context) }

    /** 主日志不可用时的兜底：复用本应用已有的 log / log (n).txt，避免反复插入新碎片。 */
    private fun findLatestUsableLogUri(context: Context): Uri? {
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.OWNER_PACKAGE_NAME,
        )
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE 'log%'"
        context.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            arrayOf(logRelativePath),
            "${MediaStore.MediaColumns._ID} DESC",
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val ownerIndex = cursor.getColumnIndex(MediaStore.MediaColumns.OWNER_PACKAGE_NAME)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameIndex) ?: continue
                val owner = if (ownerIndex >= 0) cursor.getString(ownerIndex) else null
                if (owner != context.packageName) continue
                if (name == LOG_FILE_NAME || LOG_FRAGMENT_NAME.matches(name)) {
                    return ContentUris.withAppendedId(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        cursor.getLong(idIndex),
                    )
                }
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
