package com.cerulite.music.player

import androidx.lifecycle.MutableLiveData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object SleepTimer {
    val active = MutableLiveData(false)
    val endAtMs = MutableLiveData(0L)
    val remainingMs = MutableLiveData(0L)
    val totalMs = MutableLiveData(0L)

    private var job: Job? = null
    private var scope = newScope()

    private fun newScope() = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun start(minutes: Int) {
        cancel()
        val duration = (minutes.coerceAtLeast(1) * 60_000L)
        val end = System.currentTimeMillis() + duration
        totalMs.postValue(duration)
        endAtMs.postValue(end)
        remainingMs.postValue(duration)
        active.postValue(true)
        job = scope.launch {
            while (true) {
                val remaining = end - System.currentTimeMillis()
                if (remaining <= 0L) {
                    withContext(Dispatchers.Main) {
                        PlayerRepository.pause()
                    }
                    cancel()
                    break
                }
                remainingMs.postValue(remaining)
                delay(1000L)
            }
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        active.postValue(false)
        endAtMs.postValue(0L)
        remainingMs.postValue(0L)
        totalMs.postValue(0L)
    }

    fun release() {
        cancel()
        scope.cancel()
        scope = newScope()
    }
}
