package com.cerulite.music.player.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * 等功率声像，与 Web Audio StereoPannerNode 一致：
 * angle = (pan + 1) * pi / 4，gainL = cos(angle)，gainR = sin(angle)。
 */
class StereoPanner {
    @Volatile
    var targetPan: Float = 0f
    private var currentPan: Float = 0f

    fun reset() {
        currentPan = targetPan.coerceIn(-1f, 1f)
    }

    fun processInterleaved(data: FloatArray, frames: Int, blockDurationSec: Float) {
        val target = targetPan.coerceIn(-1f, 1f)
        if (abs(target) < 0.001f && abs(currentPan) < 0.001f) {
            currentPan = 0f
            return
        }
        // 约 20ms 平滑，避免拖动滑杆时产生 zipper noise
        val step = (blockDurationSec / 0.02f).coerceIn(0.05f, 1f)
        currentPan += (target - currentPan) * step
        if (abs(target - currentPan) < 0.001f) currentPan = target
        val angle = (currentPan + 1f) * (PI / 4f).toFloat()
        val gainL = cos(angle).toFloat()
        val gainR = sin(angle).toFloat()
        for (i in 0 until frames) {
            val base = i * 2
            data[base] *= gainL
            data[base + 1] *= gainR
        }
    }
}
