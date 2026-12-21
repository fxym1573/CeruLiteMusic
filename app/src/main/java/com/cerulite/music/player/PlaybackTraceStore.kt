package com.cerulite.music.player

import android.content.Context
import androidx.lifecycle.MutableLiveData

data class TraceStep(
    val title: String,
    val type: String,
    val elapsedMs: Long,
    val detail: String = "",
    val source: String = "",
    val pluginId: String = "",
    val quality: String = "",
)

data class PlaybackTrace(
    val id: Long,
    val songName: String,
    val source: String,
    var status: String,
    var targetSource: String = "",
    var targetPluginId: String = "",
    var targetQuality: String = "",
    var elapsedMs: Long = 0L,
    val steps: MutableList<TraceStep> = mutableListOf(),
    var omitted: Int = 0,
)

object PlaybackTraceStore {
    enum class Status { RESOLVING, READY, PLAYING, FAILED, CANCELLED }

    private const val MAX_TRACES = 12
    private const val MAX_STEPS = 64
    private var sequence = 0L
    val traces = MutableLiveData<List<PlaybackTrace>>(emptyList())
    private val history = mutableListOf<PlaybackTrace>()

    private var appContextRef: Context? = null

    fun init(context: Context) {
        appContextRef = context.applicationContext
    }

    fun begin(songName: String, source: String): PlaybackTrace {
        val trace = PlaybackTrace(
            id = ++sequence,
            songName = songName.take(160),
            source = source,
            status = Status.RESOLVING.name.lowercase(),
        )
        history.add(0, trace)
        if (history.size > MAX_TRACES) history.removeAt(history.size - 1)
        publish()
        appContextRef?.let {
            com.cerulite.music.util.AppLogger.verbose(
                it,
                "PlaybackTraceStore",
                "begin id=${trace.id} song=${trace.songName} source=${trace.source} history=${history.size}",
            )
        }
        return trace
    }

    fun step(
        trace: PlaybackTrace,
        title: String,
        type: String = "info",
        detail: String = "",
        source: String = "",
        pluginId: String = "",
        quality: String = "",
        elapsedMs: Long = 0L,
    ) {
        val step = TraceStep(title, type, elapsedMs, detail, source, pluginId, quality)
        if (trace.steps.size >= MAX_STEPS) {
            if (trace.steps.size > 1) trace.steps.removeAt(1)
            trace.omitted += 1
        }
        trace.steps.add(step)
        trace.elapsedMs = elapsedMs
        publish()
    }

    fun status(trace: PlaybackTrace, status: Status, elapsedMs: Long) {
        trace.status = status.name.lowercase()
        trace.elapsedMs = elapsedMs
        publish()
    }

    fun target(trace: PlaybackTrace, source: String, pluginId: String, quality: String) {
        trace.targetSource = source
        trace.targetPluginId = pluginId
        trace.targetQuality = quality
        publish()
    }

    private fun publish() {
        traces.postValue(history.toList())
    }

    fun snapshot(): List<PlaybackTrace> = history.toList()

    fun clear() {
        history.clear()
        publish()
        appContextRef = null
    }
}
