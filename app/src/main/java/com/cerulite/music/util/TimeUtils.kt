package com.cerulite.music.util

object TimeUtils {
    fun format(durationMs: Long): String {
        if (durationMs <= 0) return "00:00"
        val totalSeconds = durationMs / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        val secondText = seconds.toString().padStart(2, '0')
        return if (hours > 0) {
            "$hours:${minutes.toString().padStart(2, '0')}:$secondText"
        } else {
            "${minutes.toString().padStart(2, '0')}:$secondText"
        }
    }
}
