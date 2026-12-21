package com.cerulite.music.player

import android.content.Context
import android.os.Build
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

object FFmpegInstaller {
    private const val TAG = "FFmpegInstaller"
    const val VERSION = "9.0"
    private const val STATIC_ARM64_URL =
        "https://raw.githubusercontent.com/hzw1199/Android-FFmpeg-Prebuilt/main/ffmpeg-9.0/bin/ffmpeg"
    private const val FALLBACK_VERSION = "9.1"
    private const val FALLBACK_BASE_URL = "https://github.com/Tyrrrz/FFmpegBin/releases/download/$FALLBACK_VERSION"
    private const val BIN_NAME = "ffmpeg"

    fun binary(context: Context): File {
        val packaged = File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")
        if (packaged.exists() && packaged.length() > 0L) return packaged
        return File(context.filesDir, "ffmpeg_bin/$BIN_NAME")
    }

    fun isInstalled(context: Context): Boolean {
        val file = binary(context)
        return file.exists() && file.length() > 0L && file.canExecute()
    }

    fun version(context: Context): String? {
        if (!isInstalled(context)) return null
        return runCatching {
            val process = ProcessBuilder(binary(context).absolutePath, "-version")
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val code = process.waitFor()
            AppLogger.verbose(context, TAG, "version exit=$code output=${output.lineSequence().take(2).joinToString(" | ")}")
            val regex = Regex("ffmpeg version\\s+([^\\s]+)", RegexOption.IGNORE_CASE)
            regex.find(output)?.groupValues?.get(1)
                ?.trim()
                ?.takeIf { it.isNotBlank() }
        }.onFailure {
            AppLogger.error(context, TAG, "读取 FFmpeg 版本失败", it)
        }.getOrNull()
    }

    suspend fun install(context: Context, onProgress: (Int) -> Unit = {}): Boolean = withContext(Dispatchers.IO) {
        val abi = abiName()
        if (abi == null) {
            AppLogger.error(context, TAG, "不支持的 ABI：${Build.SUPPORTED_ABIS.joinToString()}")
            return@withContext false
        }
        val dir = binary(context).parentFile ?: return@withContext false
        if (!dir.exists() && !dir.mkdirs()) {
            AppLogger.error(context, TAG, "创建目录失败：$dir")
            return@withContext false
        }
        val temp = File(context.cacheDir, "ffmpeg_download_${VERSION}_$abi")
        val installed = binary(context)
        runCatching { temp.delete() }
        try {
            onProgress(5)
            val url: String
            if (abi == "arm64") {
                url = STATIC_ARM64_URL
                download(url, temp, onProgress)
            } else {
                url = "$FALLBACK_BASE_URL/ffmpeg-android-$abi.zip"
                download(url, temp, onProgress)
                if (!unzipExecutable(temp, dir, BIN_NAME)) {
                    AppLogger.error(context, TAG, "解压失败：$temp")
                    return@withContext false
                }
            }
            onProgress(88)
            if (!temp.renameTo(installed) && temp.copyTo(installed, overwrite = true).length() <= 0L) {
                AppLogger.error(context, TAG, "保存二进制失败")
                return@withContext false
            }
            if (!installed.setExecutable(true, false)) {
                AppLogger.error(context, TAG, "设置可执行权限失败")
                return@withContext false
            }
            onProgress(100)
            AppLogger.verbose(context, TAG, "安装完成 version=$VERSION abi=$abi path=${installed.absolutePath}")
            true
        } catch (e: Exception) {
            AppLogger.error(context, TAG, "安装失败 abi=$abi", e)
            false
        } finally {
            runCatching { temp.delete() }
        }
    }

    fun uninstall(context: Context) {
        runCatching { binary(context).parentFile?.deleteRecursively() }
    }

    private fun abiName(): String? = when (Build.CPU_ABI.lowercase()) {
        "arm64-v8a" -> "arm64"
        "armeabi-v7a", "armeabi" -> "arm"
        "x86_64" -> "x64"
        "x86" -> "x86"
        else -> null
    }

    private fun download(urlText: String, target: File, onProgress: (Int) -> Unit) {
        val url = URL(urlText)
        val connection = url.openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = true
        connection.connectTimeout = 20_000
        connection.readTimeout = 60_000
        connection.setRequestProperty("User-Agent", "CeruLiteMusic/${com.cerulite.music.BuildConfig.VERSION_NAME}")
        try {
            val status = connection.responseCode
            if (status !in 200..299) error("下载失败：HTTP $status")
            val total = connection.contentLengthLong.coerceAtLeast(0L)
            BufferedInputStream(connection.inputStream).use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var read: Int
                    var written = 0L
                    while (input.read(buffer).also { read = it } >= 0) {
                        output.write(buffer, 0, read)
                        written += read
                        if (total > 0L) onProgress((5 + written * 80 / total).toInt().coerceIn(5, 85))
                    }
                }
            }
        } finally {
            runCatching { connection.disconnect() }
        }
    }

    private fun unzipExecutable(zip: File, targetDir: File, name: String): Boolean {
        if (!targetDir.exists() && !targetDir.mkdirs()) return false
        ZipInputStream(zip.inputStream().buffered()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && entry.name.substringAfterLast('/') == name) {
                    val out = File(targetDir, name)
                    FileOutputStream(out).use { fos ->
                        val buffer = ByteArray(64 * 1024)
                        var read: Int
                        while (zis.read(buffer).also { read = it } > 0) fos.write(buffer, 0, read)
                    }
                    zis.closeEntry()
                    return true
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return false
    }
}
