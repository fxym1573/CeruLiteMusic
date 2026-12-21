package com.cerulite.music.data.plugin.v3

import android.content.Context
import android.net.Uri
import com.cerulite.music.data.PlayerSettings
import com.cerulite.music.util.AppLogger
import java.io.File
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "V3AudioCache"
private const val CACHE_DIR = "v3-audio-cache"

/**
 * 本机解码音频的落盘缓存（B2：边下边播 + 后台落盘）。
 *
 * 行为对齐电脑端 musicCacheService：
 * - 聚合 GET 时逐块写 .part，播放器断开后仍由后台线程把整首歌拉完落盘
 * - 写满后 rename 成 .wav；下次 resolve 命中直接返回 file:// URI，
 *   走标准本地 Range，duration/seek 都由本地文件提供，不再经过 wasm 解码
 * - 缓存 key = 歌曲 id + 音质，与该曲解析结果一一对应
 */
object V3AudioCache {
    /** 本机音频 path -> cacheKey，由 resolve 成功后登记，供聚合落盘查找。 */
    private val pathKeys = ConcurrentHashMap<String, String>()
    /** 同一首歌同时只允许一个落盘任务，避免多个 GET 写同一个 .part。 */
    private val writing = ConcurrentHashMap.newKeySet<String>()

    private fun dir(context: Context): File {
        val directory = File(context.applicationContext.cacheDir, CACHE_DIR)
        if (!directory.exists()) directory.mkdirs()
        return directory
    }

    fun key(songId: Long, quality: String?): String =
        "${songId}_${(quality ?: "default").replace(Regex("[^A-Za-z0-9]"), "")}"

    fun cachedFile(context: Context, cacheKey: String): File? {
        val file = File(dir(context), "$cacheKey.wav")
        return if (file.exists() && file.length() > 44) file else null
    }

    fun cachedUri(context: Context, cacheKey: String): Uri? =
        cachedFile(context, cacheKey)?.let { Uri.fromFile(it) }

    fun partFile(context: Context, cacheKey: String): File =
        File(dir(context), "$cacheKey.part")

    fun isComplete(context: Context, cacheKey: String): Boolean =
        cachedFile(context, cacheKey) != null

    fun registerPath(path: String, cacheKey: String) {
        pathKeys[path] = cacheKey
    }

    fun keyForPath(path: String): String? = pathKeys[path]

    fun acquireWrite(cacheKey: String): Boolean = writing.add(cacheKey)

    fun releaseWrite(cacheKey: String) {
        writing.remove(cacheKey)
    }

    /** 把写满的 .part 提交为正式缓存；不完整则丢弃。 */
    fun commit(context: Context, cacheKey: String, expectedBytes: Long) {
        val part = partFile(context, cacheKey)
        val final = File(dir(context), "$cacheKey.wav")
        if (!part.exists()) return
        if (part.length() < expectedBytes || part.length() <= 44) {
            AppLogger.verbose(
                context.applicationContext, TAG,
                "落盘不完整已丢弃 key=$cacheKey bytes=${part.length()} expect=$expectedBytes",
            )
            part.delete()
            return
        }
        if (final.exists()) final.delete()
        if (part.renameTo(final)) {
            AppLogger.verbose(
                context.applicationContext, TAG,
                "落盘完成 key=$cacheKey bytes=${final.length()}",
            )
            trim(context)
        } else {
            part.delete()
        }
    }

    /** 落盘缓存统计：字节数 + 文件数（含未完成的 .part 不计入）。 */
    data class Stats(val usedBytes: Long, val fileCount: Int)

    fun stats(context: Context): Stats {
        val files = dir(context).listFiles { file -> file.name.endsWith(".wav") }?.toList()
            ?: return Stats(0L, 0)
        return Stats(files.sumOf { it.length() }, files.size)
    }

    /** 清除全部落盘音频缓存（含未完成的 .part）。 */
    fun clear(context: Context) {
        runCatching {
            dir(context).listFiles()?.forEach { file -> runCatching { file.delete() } }
        }
        writing.clear()
        pathKeys.clear()
    }

    /** 按「边听边缓存」容量上限裁剪落盘缓存，返回释放的字节数。 */
    fun enforceLimit(context: Context): Long {
        val limit = PlayerSettings.getPlaybackCacheLimitBytes(context.applicationContext)
        val files = dir(context).listFiles { file -> file.name.endsWith(".wav") }?.toList()
            ?: return 0L
        var total = files.sumOf { it.length() }
        val before = total
        if (total <= limit) return 0L
        files.sortedBy { it.lastModified() }.forEach { file ->
            if (total <= limit) return@forEach
            val length = file.length()
            if (runCatching { file.delete() }.isSuccess) total -= length
        }
        return (before - total).coerceAtLeast(0L)
    }

    private fun trim(context: Context) {
        enforceLimit(context)
    }
}
