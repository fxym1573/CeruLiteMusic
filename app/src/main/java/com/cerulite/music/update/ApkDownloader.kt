package com.cerulite.music.update

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

/**
 * 下载更新 APK 到公共 Downloads/CeruLiteMusic/Update 目录，返回可授予系统安装器的 content:// Uri。
 * - Android 10+ (API 29)：MediaStore.Downloads（分区存储）
 * - 更低版本：普通文件 + FileProvider
 * 对齐 ClashMeta 的 ApkDownloader，改用 HttpURLConnection。
 */
object ApkDownloader {
    private const val TAG = "ApkDownloader"
    private const val SUB_DIR = "CeruLiteMusic/Update"
    private const val APK_MIME = "application/vnd.android.package-archive"
    private const val USER_AGENT = "CeruLiteMusic/${com.cerulite.music.BuildConfig.VERSION_NAME}"
    private const val PREFS_NAME = "update_cleanup"
    private const val KEY_PENDING_URI = "pending_delete_uri"
    private const val KEY_PENDING_VERSION = "pending_delete_version"

    data class Progress(val downloaded: Long, val total: Long, val percent: Int)

    suspend fun download(
        context: Context,
        url: String,
        fileName: String,
        onProgress: suspend (Progress) -> Unit,
        isCancelled: () -> Boolean,
        expectedSha256: String = "",
    ): Uri = withContext(Dispatchers.IO) {
        require(url.isNotBlank()) { "Empty download URL" }
        val name = fileName.ifBlank { "cerulite-update.apk" }
        val expected = expectedSha256.trim().lowercase(Locale.ROOT)
        // 下载新包前先清理更新目录中的历史 APK，避免公共下载目录不断堆积旧安装包。
        cleanupOldApks(context)
        val target = createTarget(context, name)
        var connection: HttpURLConnection? = null
        try {
            val digest = if (expected.isNotEmpty()) MessageDigest.getInstance("SHA-256") else null
            target.outputStream.use { out ->
                val conn = URL(url).openConnection() as HttpURLConnection
                connection = conn
                conn.apply {
                    requestMethod = "GET"
                    connectTimeout = 20_000
                    readTimeout = 30_000
                    useCaches = false
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", USER_AGENT)
                }
                val code = conn.responseCode
                if (code !in 200..299) throw IOException("HTTP $code")
                val input = conn.inputStream ?: throw IOException("Empty response body")
                val total = conn.contentLengthLong
                val buffer = ByteArray(16 * 1024)
                var downloaded = 0L
                var lastEmit = 0L
                input.use { stream ->
                    while (true) {
                        if (isCancelled()) throw CancellationException()
                        val read = stream.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        digest?.update(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 100) {
                            onProgress(progress(downloaded, total))
                            lastEmit = now
                        }
                    }
                }
                out.flush()
                onProgress(progress(downloaded, total))
            }
            if (digest != null) {
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (actual != expected) {
                    AppLogger.error(context.applicationContext, TAG, "SHA-256 校验失败: expected=$expected actual=$actual")
                    throw IOException("APK 校验失败，与官方 SHA-256 不一致")
                }
                AppLogger.verbose(context.applicationContext, TAG, "SHA-256 校验通过: $actual")
            }
            finishTarget(context, target)
            AppLogger.verbose(context.applicationContext, TAG, "downloaded $name -> ${target.uri}")
            target.uri
        } catch (e: CancellationException) {
            discardTarget(context, target)
            throw e
        } catch (e: Exception) {
            discardTarget(context, target)
            throw e
        } finally {
            connection?.disconnect()
        }
    }

    private fun progress(downloaded: Long, total: Long): Progress {
        val percent = if (total > 0) (downloaded * 100 / total).toInt().coerceIn(0, 100) else -1
        return Progress(downloaded, total, percent)
    }

    private data class Target(val uri: Uri, val outputStream: java.io.OutputStream, val mediaStore: Boolean)

    private fun createTarget(context: Context, fileName: String): Target {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, APK_MIME)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$SUB_DIR")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Unable to create download entry")
            val stream = context.contentResolver.openOutputStream(uri)
                ?: throw IOException("Unable to open download stream")
            return Target(uri, stream, true)
        }

        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), SUB_DIR)
        if (!dir.exists() && !dir.mkdirs()) throw IOException("Unable to create $SUB_DIR directory")
        val file = File(dir, fileName)
        if (file.exists()) file.delete()
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Target(uri, FileOutputStream(file), false)
    }

    private fun finishTarget(context: Context, target: Target) {
        if (target.mediaStore && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            context.contentResolver.update(target.uri, values, null, null)
        }
    }

    private fun discardTarget(context: Context, target: Target) {
        try {
            if (target.mediaStore) {
                context.contentResolver.delete(target.uri, null, null)
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), SUB_DIR)
                File(dir, target.uri.lastPathSegment ?: "cerulite-update.apk").delete()
            }
        } catch (e: Exception) {
            AppLogger.verbose(context.applicationContext, TAG, "failed to discard partial download: ${e.message}")
        }
    }

    /** 清理更新目录中的全部历史 APK（MediaStore 与旧版公共目录）。 */
    fun cleanupOldApks(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val selection = "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE '%.apk'"
            val args = arrayOf("${Environment.DIRECTORY_DOWNLOADS}/$SUB_DIR/")
            runCatching {
                context.contentResolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.MediaColumns._ID),
                    selection,
                    args,
                    null,
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val uri = ContentUris.withAppendedId(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            cursor.getLong(0),
                        )
                        runCatching { context.contentResolver.delete(uri, null, null) }
                    }
                }
            }
        }
        legacyUpdateDir().listFiles()
            ?.filter { it.isFile && it.extension.equals("apk", ignoreCase = true) }
            ?.forEach { runCatching { it.delete() } }
    }

    /** 删除指定已下载 APK（安装成功后调用）。 */
    fun deleteApk(context: Context, uri: Uri) {
        val deleted = runCatching { context.contentResolver.delete(uri, null, null) }.getOrDefault(0) > 0
        if (!deleted) {
            val name = uri.lastPathSegment ?: return
            runCatching { File(legacyUpdateDir(), name).delete() }
        }
    }

    /** 拉起系统安装器前记录待清理的 APK 与目标版本，安装成功后在下次启动时删除。 */
    fun prepareInstallCleanup(context: Context, uri: Uri, targetVersion: String) {
        prefs(context).edit()
            .putString(KEY_PENDING_URI, uri.toString())
            .putString(KEY_PENDING_VERSION, targetVersion)
            .apply()
    }

    /** App 启动时检查：若已升级到目标版本，删除本次安装的 APK 并清除记录。 */
    fun cleanupAfterInstall(context: Context) {
        val p = prefs(context)
        val uriString = p.getString(KEY_PENDING_URI, null) ?: return
        val targetVersion = p.getString(KEY_PENDING_VERSION, null).orEmpty()
        val target = targetVersion.trim().removePrefix("v").removePrefix("V")
        val current = com.cerulite.music.BuildConfig.VERSION_NAME.trim().removePrefix("v").removePrefix("V")
        if (target.isEmpty() || !target.first().isDigit() || UpdateChecker.isNewer(target, current)) return
        runCatching { Uri.parse(uriString) }.getOrNull()?.let { deleteApk(context, it) }
        p.edit().remove(KEY_PENDING_URI).remove(KEY_PENDING_VERSION).apply()
        AppLogger.verbose(context.applicationContext, TAG, "cleaned installed apk for v$current")
    }

    private fun legacyUpdateDir(): File =
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), SUB_DIR)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
