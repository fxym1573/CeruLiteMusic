package com.cerulite.music.player.dsp

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * 软膝动态压缩器 + makeup gain，对齐 Web Audio DynamicsCompressorNode 的 RMS 包络检测。
 * attack 3ms / release 250ms，逐帧计算各声道样本平方均值并做一阶平滑后开方得到 RMS 电平；
 * 压缩器内部不再做软限幅，输出超 0dBFS 保护由处理器写出级统一负责。
 */
class DynamicsCompressor {
    private var smoothedPower = 0f
    private var attackCoeff = 0f
    private var releaseCoeff = 0f

    fun configure(sampleRate: Float) {
        val sr = sampleRate.coerceAtLeast(8_000f)
        attackCoeff = exp(-1f / (0.003f * sr)).toFloat()
        releaseCoeff = exp(-1f / (0.25f * sr)).toFloat()
    }

    fun reset() {
        smoothedPower = 0f
    }

    fun processInterleaved(
        data: FloatArray,
        frames: Int,
        channels: Int,
        thresholdDb: Float,
        ratio: Float,
        kneeDb: Float,
        makeup: Float,
    ) {
        val bypass = thresholdDb >= 0f && ratio <= 1.01f && abs(makeup - 1f) < 0.001f
        val invRatio = 1f / ratio.coerceAtLeast(1.01f)
        val knee = kneeDb.coerceAtLeast(0.001f)
        val halfKnee = knee / 2f
        val invChannels = 1f / channels.coerceAtLeast(1)
        for (i in 0 until frames) {
            val base = i * channels
            var power = 0f
            for (c in 0 until channels) {
                val v = data[base + c]
                power += v * v
            }
            power *= invChannels
            // 一阶 RMS 检测器：电平上升用 3ms attack、下降用 250ms release，
            // 不再用 max(peak, ...) 强制瞬时跟随，避免鼓点一来立刻压到底。
            val coeff = if (power > smoothedPower) attackCoeff else releaseCoeff
            smoothedPower = coeff * smoothedPower + (1f - coeff) * power
            if (bypass) continue

            val envDb = 10f * log10(smoothedPower.coerceAtLeast(1e-12f))
            val over = envDb - thresholdDb
            val attenuationDb = when {
                over <= -halfKnee -> 0f
                over >= halfKnee -> (1f - invRatio) * over
                else -> {
                    val t = over + halfKnee
                    (1f - invRatio) * t * t / (2f * knee)
                }
            }
            val gain = makeup * 10f.pow(-attenuationDb / 20f)
            for (c in 0 until channels) {
                data[base + c] *= gain
            }
        }
    }
}
