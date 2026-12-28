package com.cerulite.music.data

import android.content.Context
import androidx.lifecycle.MutableLiveData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    SUCCESS,
    FAILED,
}

data class DownloadTask(
    val id: String = UUID.randomUUID().toString(),
    val songId: Long,
    val title: String,
    val artist: String,
    val quality: String,
    val status: DownloadStatus,
    val displayName: String = "",
    val uri: String = "",
    val message: String = "",
    val speedBps: Long = 0L,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val progress: Int = 0,
    val isMv: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

object DownloadStore {
    val updated = MutableLiveData(0)
    val workScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private const val PREFS_NAME = "download_store"
    private const val KEY_TASKS = "tasks"
    private val lock = Any()
    private val tasks = mutableListOf<DownloadTask>()
    // 已请求删除的任务 id：拦截下载协程后续的 upsert，避免记录被写回来。
    private val cancelledIds = mutableSetOf<String>()
    private var loaded = false

    fun ensureLoaded(context: Context) {
        synchronized(lock) {
            if (loaded) return
            loaded = true
            val raw = context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_TASKS, null)
                ?: return
            runCatching {
                val array = JSONArray(raw)
                for (index in 0 until array.length()) {
                    tasks += taskFromJson(array.getJSONObject(index))
                }
            }
        }
    }

    fun tasks(context: Context): List<DownloadTask> {
        ensureLoaded(context)
        return synchronized(lock) { tasks.sortedByDescending { it.createdAt } }
    }

    fun upsert(context: Context, task: DownloadTask) {
        ensureLoaded(context)
        synchronized(lock) {
            // 任务已被用户删除：即使下载协程还在跑，也不允许把记录写回来。
            if (task.id in cancelledIds) return@synchronized
            val index = tasks.indexOfFirst { it.id == task.id }
            if (index >= 0) tasks[index] = task else tasks += task
            persist(context)
        }
        updated.postValue((updated.value ?: 0) + 1)
    }

    fun remove(context: Context, taskId: String) {
        ensureLoaded(context)
        synchronized(lock) {
            cancelledIds += taskId
            tasks.removeAll { it.id == taskId }
            persist(context)
        }
        updated.postValue((updated.value ?: 0) + 1)
    }

    /** 删除任务并标记取消：下载协程会在下一个检查点中止，不会继续写进度。 */
    fun cancelAndRemove(context: Context, taskId: String) = remove(context, taskId)

    fun isCancelled(taskId: String): Boolean = synchronized(lock) { taskId in cancelledIds }

    /** 新建任务时清掉可能残留的取消标记（同一 id 不会复用，主要为保险）。 */
    fun markStarted(taskId: String) {
        synchronized(lock) { cancelledIds -= taskId }
    }

    fun clear(context: Context) {
        ensureLoaded(context)
        synchronized(lock) {
            tasks.clear()
            persist(context)
        }
        updated.postValue((updated.value ?: 0) + 1)
    }

    private fun persist(context: Context) {
        val array = JSONArray()
        tasks.forEach { array.put(it.toJson()) }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TASKS, array.toString())
            .apply()
    }

    private fun DownloadTask.toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("songId", songId)
        .put("title", title)
        .put("artist", artist)
        .put("quality", quality)
        .put("status", status.name)
        .put("displayName", displayName)
        .put("uri", uri)
        .put("message", message)
        .put("speedBps", speedBps)
        .put("downloadedBytes", downloadedBytes)
        .put("totalBytes", totalBytes)
        .put("progress", progress)
        .put("isMv", isMv)
        .put("createdAt", createdAt)

    private fun taskFromJson(json: JSONObject): DownloadTask = DownloadTask(
        id = json.optString("id").ifBlank { UUID.randomUUID().toString() },
        songId = json.optLong("songId"),
        title = json.optString("title"),
        artist = json.optString("artist"),
        quality = json.optString("quality"),
        status = runCatching { DownloadStatus.valueOf(json.optString("status")) }
            .getOrDefault(DownloadStatus.FAILED),
        displayName = json.optString("displayName"),
        uri = json.optString("uri"),
        message = json.optString("message"),
        speedBps = json.optLong("speedBps"),
        downloadedBytes = json.optLong("downloadedBytes"),
        totalBytes = json.optLong("totalBytes"),
        progress = json.optInt("progress"),
        isMv = json.optBoolean("isMv", false),
        createdAt = json.optLong("createdAt").takeIf { it > 0L } ?: System.currentTimeMillis(),
    )
}
